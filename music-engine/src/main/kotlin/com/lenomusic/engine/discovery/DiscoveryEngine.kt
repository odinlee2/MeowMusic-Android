package com.lenomusic.engine.discovery

import com.lenomusic.engine.crypto.NeteaseCrypto
import com.lenomusic.engine.matching.TrackMatchScorer
import com.lenomusic.engine.model.FormatUtils
import com.lenomusic.engine.model.ProbeState
import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.SourceId
import com.lenomusic.engine.net.EngineHttpClient
import com.lenomusic.engine.playlist.ImportTrackItem
import com.lenomusic.engine.playlist.PlaylistLinkFetcher
import com.lenomusic.engine.playlist.PlaylistLinkResult
import com.lenomusic.engine.playlist.PlaylistMatcher
import com.lenomusic.engine.sources.NeteaseSource
import com.lenomusic.engine.sources.SourceRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

data class TasteSeed(
    val title: String,
    val artist: String,
    val source: SourceId = SourceId.NETEASE,
    val songId: String = "",
    val weight: Int = 1
)

data class RadioTrackItem(
    val track: SongTrack,
    val reason: String
)

@kotlinx.serialization.Serializable
data class DiscoverPlaylistCard(
    val id: String,
    val name: String,
    val coverUrl: String,
    val creator: String = "",
    val trackCount: Int = 0,
    val playCount: Long = 0L,
    val tag: String = "",
    val reason: String = "",
    val platform: String = "netease"
) {
    val bookmarkKey: String get() = "$platform:$id"

    val shareUrl: String
        get() = when (platform) {
            "netease" -> "https://music.163.com/#/playlist?id=$id"
            else -> ""
        }

    val playCountText: String
        get() = when {
            playCount >= 100_000_000L -> "%.1f亿".format(playCount / 100_000_000.0)
            playCount >= 10_000L -> "%.1f万".format(playCount / 10_000.0)
            playCount > 0L -> playCount.toString()
            else -> ""
        }
}

/**
 * Unauthenticated local-taste discovery engine:
 * - Personal Radio FM built from local favorites, high-completion tracks, and top artists
 *   via Netease similar-song & artist-curated playlists + multi-source lossless link resolution
 * - Personalized "For You" playlists based on local artists & favorite tracks
 * - Curated genre playlist wall (Post-Rock, Jazz, Instrumental, C-Pop, Indie, ACG, Classical, etc.)
 * - Full playlist track inspection powered by Netease v6 API
 */
class DiscoveryEngine(
    private val http: EngineHttpClient = EngineHttpClient()
) {
    companion object {
        private const val BASE = "https://music.163.com"
        private val HEADERS = mapOf(
            "Referer" to "$BASE/",
            "Origin" to BASE
        )
        private val json = Json { ignoreUnknownKeys = true }

        val CURATED_CATEGORIES: List<String> = listOf(
            "精品", "后摇", "华语", "轻音乐", "欧美", "爵士",
            "摇滚", "独立", "粤语", "日语", "古典", "ACG", "民谣", "电子", "夜晚"
        )

        fun parseSimiSongsBody(body: String): List<ImportTrackItem> {
            val out = mutableListOf<ImportTrackItem>()
            runCatching {
                val root = json.parseToJsonElement(body).jsonObject
                if (root["code"]?.jsonPrimitive?.intOrNull != 200) return out
                val songs = root["songs"] as? JsonArray ?: return out
                for (elem in songs) {
                    val s = elem as? JsonObject ?: continue
                    val sid = s["id"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0L }?.toString() ?: continue
                    val title = s["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (title.isBlank()) continue
                    val artist = ((s["artists"] as? JsonArray) ?: (s["ar"] as? JsonArray))
                        ?.mapNotNull { (it as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull }
                        ?.filter { it.isNotBlank() }
                        ?.joinToString("/")
                        .orEmpty()
                    val albumObj = (s["album"] as? JsonObject) ?: (s["al"] as? JsonObject)
                    val album = albumObj?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
                    val durMs = s["duration"]?.jsonPrimitive?.longOrNull ?: s["dt"]?.jsonPrimitive?.longOrNull ?: 0L
                    out += ImportTrackItem(
                        title = title,
                        artist = artist,
                        album = album,
                        durationSec = (durMs / 1000L).toInt(),
                        platform = "netease",
                        platformId = sid
                    )
                }
            }
            return out
        }

        fun parsePlaylistCards(body: String, defaultTag: String = "", defaultReason: String = ""): List<DiscoverPlaylistCard> {
            val out = mutableListOf<DiscoverPlaylistCard>()
            runCatching {
                val root = json.parseToJsonElement(body).jsonObject
                if (root["code"]?.jsonPrimitive?.intOrNull != 200) return out
                val arr = (root["playlists"] as? JsonArray)
                    ?: ((root["result"] as? JsonObject)?.get("playlists") as? JsonArray)
                    ?: (root["result"] as? JsonArray)
                    ?: return out
                for (elem in arr) {
                    val p = elem as? JsonObject ?: continue
                    val id = p["id"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0L }?.toString() ?: continue
                    val name = p["name"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                    if (name.isBlank()) continue
                    val rawCover = p["coverImgUrl"]?.jsonPrimitive?.contentOrNull
                        ?.ifBlank { p["picUrl"]?.jsonPrimitive?.contentOrNull.orEmpty() }
                        .orEmpty()
                    val cover = NeteaseSource.coverWithSize(rawCover, 400)
                    val creator = (p["creator"] as? JsonObject)?.get("nickname")?.jsonPrimitive?.contentOrNull.orEmpty()
                    val trackCount = p["trackCount"]?.jsonPrimitive?.intOrNull ?: 0
                    val playCount = p["playCount"]?.jsonPrimitive?.longOrNull ?: 0L
                    val firstTag = (p["tags"] as? JsonArray)?.firstOrNull()?.jsonPrimitive?.contentOrNull
                        ?.ifBlank { defaultTag } ?: defaultTag
                    out += DiscoverPlaylistCard(
                        id = id,
                        name = name,
                        coverUrl = cover,
                        creator = creator,
                        trackCount = trackCount,
                        playCount = playCount,
                        tag = firstTag,
                        reason = defaultReason,
                        platform = "netease"
                    )
                }
            }
            return out
        }
    }

    private fun resolveNeteaseSongId(seed: TasteSeed): String {
        if (seed.source == SourceId.NETEASE && seed.songId.all { it.isDigit() } && seed.songId.isNotBlank()) {
            return seed.songId
        }
        val kw = listOf(seed.title, seed.artist).filter { it.isNotBlank() }.joinToString(" ")
        if (kw.isBlank()) return ""
        val payload = buildJsonObject {
            put("s", kw)
            put("type", "1")
            put("limit", "3")
            put("offset", "0")
        }.toString()
        val resp = http.postForm("$BASE/weapi/search/get?csrf_token=", NeteaseCrypto.weapiBody(payload), HEADERS)
        if (!resp.isOk) return ""
        return runCatching {
            val root = json.parseToJsonElement(resp.bodyText).jsonObject
            val songs = (root["result"] as? JsonObject)?.get("songs") as? JsonArray ?: return ""
            songs.firstNotNullOfOrNull { elem ->
                val s = elem as? JsonObject ?: return@firstNotNullOfOrNull null
                val sid = s["id"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0L }?.toString() ?: return@firstNotNullOfOrNull null
                val name = s["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (TrackMatchScorer.similarTitle(name, seed.title)) sid else null
            } ?: (songs.firstOrNull() as? JsonObject)?.get("id")?.jsonPrimitive?.longOrNull?.toString().orEmpty()
        }.getOrDefault("")
    }

    fun fetchSimilarSongsByNeteaseId(neteaseSongId: String, limit: Int = 10): List<ImportTrackItem> {
        if (neteaseSongId.isBlank()) return emptyList()
        val resp = http.postForm(
            url = "$BASE/api/v1/discovery/simiSong",
            formBody = "songid=$neteaseSongId&limit=$limit&offset=0",
            headers = HEADERS
        )
        if (!resp.isOk) return emptyList()
        return parseSimiSongsBody(resp.bodyText)
    }

    fun fetchSimilarPlaylistsByNeteaseId(neteaseSongId: String, reason: String = "相似歌单"): List<DiscoverPlaylistCard> {
        if (neteaseSongId.isBlank()) return emptyList()
        val resp = http.postForm(
            url = "$BASE/api/discovery/simiPlaylist",
            formBody = "songid=$neteaseSongId&limit=6&offset=0",
            headers = HEADERS
        )
        if (!resp.isOk) return emptyList()
        return parsePlaylistCards(resp.bodyText, defaultReason = reason)
    }

    fun searchPlaylists(keyword: String, limit: Int = 8, reason: String = ""): List<DiscoverPlaylistCard> {
        val kw = keyword.trim()
        if (kw.isEmpty()) return emptyList()
        val url = "$BASE/api/search/get?s=${EngineHttpClient.urlEncode(kw)}&type=1000&limit=$limit&offset=0"
        val resp = http.get(url, HEADERS)
        if (!resp.isOk) return emptyList()
        return parsePlaylistCards(resp.bodyText, defaultReason = reason)
            .filter { it.trackCount in 6..500 }
    }

    fun fetchCategoryPlaylists(category: String, limit: Int = 18, page: Int = 0): List<DiscoverPlaylistCard> {
        val url = if (category == "精品" || category.isBlank()) {
            "$BASE/api/playlist/highquality/list?cat=${EngineHttpClient.urlEncode("全部")}&limit=$limit"
        } else {
            "$BASE/api/playlist/list?cat=${EngineHttpClient.urlEncode(category)}&order=hot&limit=$limit&offset=${page * limit}"
        }
        val resp = http.get(url, HEADERS)
        if (!resp.isOk) return emptyList()
        return parsePlaylistCards(resp.bodyText, defaultTag = category)
    }

    fun fetchPlaylistDetail(playlistId: String): PlaylistLinkResult =
        PlaylistLinkFetcher.fetch(http, "https://music.163.com/#/playlist?id=$playlistId")

    private suspend fun <T> source(block: suspend () -> List<T>): List<T> = try {
        withTimeoutOrNull(8_000L) { block() }.orEmpty()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        emptyList()
    }

    fun categoryPool(category: String): List<DiscoverPlaylistCard> {
        // The high-quality endpoint ignores offset. Sample a larger set locally instead.
        if (category == "精品") return fetchCategoryPlaylists(category, limit = 72)
        val page = (0..5).random()
        val cards = fetchCategoryPlaylists(category, 30, page)
        return if (page != 0 && cards.size < 18)
            (cards + fetchCategoryPlaylists(category, 30)).distinctBy { it.id } else cards
    }

    suspend fun fetchForYouPlaylists(
        topArtists: List<String>, seedTracks: List<TasteSeed>, plan: DiscoveryPlan
    ): List<DiscoverPlaylistCard> = coroutineScope {
        val tasks = mutableListOf<kotlinx.coroutines.Deferred<List<Suggestion<DiscoverPlaylistCard>>>>()
        fun add(lane: Lane, fetch: () -> List<DiscoverPlaylistCard>) {
            tasks += async(Dispatchers.IO) {
                source { fetch().map { Suggestion(it, lane, it.id, it.creator) } }
            }
        }
        plan.seeds(seedTracks, 2).forEach { seed ->
            add(Lane.RELATED) {
                val id = resolveNeteaseSongId(seed)
                if (id.isBlank()) emptyList() else fetchSimilarPlaylistsByNeteaseId(id, "与《${seed.title}》相似")
            }
        }
        if (plan.mode != Exploration.RANDOM) topArtists.distinct().shuffled().take(3).forEach { artist ->
            add(Lane.FAVORITE) { searchPlaylists(artist, 8, "围绕 $artist 的精选") }
        }
        plan.categories().take(if (tasks.isEmpty()) 3 else 2).forEach { tag ->
            add(Lane.EXPLORE) { categoryPool(tag).map { it.copy(reason = "探索 · $tag") } }
        }
        val pool = tasks.awaitAll().flatten().ifEmpty {
            source { categoryPool("精品").map { Suggestion(it, Lane.EXPLORE, it.id, it.creator) } }
        }
        plan.pick(pool, 14)
    }

    suspend fun buildPersonalRadio(
        seeds: List<TasteSeed>,
        topArtists: List<String>,
        excludeKeys: Set<String>,
        enabledSources: Set<SourceId>,
        plan: DiscoveryPlan,
        targetCount: Int = 12
    ): List<RadioTrackItem> = coroutineScope {
        val tasks = mutableListOf<kotlinx.coroutines.Deferred<List<Suggestion<Pair<ImportTrackItem, String>>>>>()
        fun add(lane: Lane, fetch: () -> List<Pair<ImportTrackItem, String>>) {
            tasks += async(Dispatchers.IO) {
                source {
                    fetch().mapNotNull { (item, reason) ->
                        val key = songKey(item.title, item.artist)
                        if (key.startsWith("|") || key in excludeKeys) null
                        else Suggestion(item to reason, lane, key, artistKey(item.artist))
                    }
                }
            }
        }
        plan.seeds(seeds, 4).forEach { seed ->
            add(Lane.RELATED) {
                val nid = resolveNeteaseSongId(seed)
                if (nid.isBlank()) emptyList() else fetchSimilarSongsByNeteaseId(nid, 8)
                    .map { it to "与《${seed.title}》相似" }
            }
        }
        if (plan.mode != Exploration.RANDOM) topArtists.take(8).randomOrNull()?.let { artist ->
            add(Lane.FAVORITE) {
                searchPlaylists(artist, 8).filterNot { it.id in plan.excludedLists }.randomOrNull()?.let { card ->
                    fetchPlaylistDetail(card.id).items.shuffled().take(40)
                        .map { it to "$artist 相关歌单" }
                }.orEmpty()
            }
        }
        plan.categories().take(if (tasks.isEmpty()) 3 else 2).forEach { tag ->
            add(Lane.EXPLORE) {
                categoryPool(tag).filterNot { it.id in plan.excludedLists }.randomOrNull()?.let { card ->
                    fetchPlaylistDetail(card.id).items.shuffled().take(35)
                        .map { it to "探索 · $tag" }
                }.orEmpty()
            }
        }
        val candidates = tasks.awaitAll().flatten().ifEmpty {
            source {
                categoryPool("精品").filterNot { it.id in plan.excludedLists }.randomOrNull()?.let { card ->
                    fetchPlaylistDetail(card.id).items.shuffled().take(50).map {
                        Suggestion(it to "精选漫游", Lane.EXPLORE, songKey(it.title, it.artist), artistKey(it.artist))
                    }
                }.orEmpty()
            }
        }
        ensureActive()
        val filteredItems = plan.copy(blocked = plan.blocked + excludeKeys).pick(candidates, targetCount + 4)

        // 3. Resolve playable lossless tracks in parallel (prefer fast Kuwo + direct Netease ID)
        val resolveSources = buildList {
            if (SourceId.KUWO in enabledSources) add(SourceId.KUWO)
            if (SourceId.NETEASE in enabledSources) add(SourceId.NETEASE)
            if (SourceId.QQ in enabledSources) add(SourceId.QQ)
            if (isEmpty()) {
                add(SourceId.KUWO)
                add(SourceId.NETEASE)
            }
        }
        val semaphore = Semaphore(6)
        val resolved = filteredItems.map { (item, reason) ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    val track = source { listOfNotNull(resolvePlayableRadioTrack(item, resolveSources)) }.firstOrNull()
                    if (track != null) RadioTrackItem(track = track, reason = reason) else null
                }
            }
        }.awaitAll().filterNotNull().distinctBy { songKey(it.track.name, it.track.artist) }
            .filter { songKey(it.track.name, it.track.artist) !in excludeKeys && songKey(it.track.name, it.track.artist) !in plan.blocked }
            .take(targetCount)

        resolved
    }

    /**
     * Fast single-track resolver for playing any Discover / Playlist / Radio item on demand.
     */
    suspend fun resolvePlayableRadioTrack(
        item: ImportTrackItem,
        preferredSources: List<SourceId>
    ): SongTrack? = coroutineScope {
        val kw = if (item.artist.isNotBlank()) "${item.title} ${item.artist}" else item.title
        // Fast path 1: Try Kuwo search (usually returns ready lossless FLAC in ~250ms with zero Stage B!)
        if (SourceId.KUWO in preferredSources) {
            val kuwoHit = withTimeoutOrNull(4_500L) {
                val hits = runCatching { SourceRegistry.get(SourceId.KUWO).search(http, kw, 5) }.getOrDefault(emptyList())
                hits.map { t ->
                    val score = TrackMatchScorer.score(item.title, item.artist, item.album, item.durationSec, t.name, t.artist, t.album, t.durationSec)
                    score to t
                }.filter { (score, t) ->
                    score >= 70 && t.isDownloadable && !FormatUtils.isTrialClip(t.durationSec, t.sizeBytes, t.ext)
                }.maxByOrNull { (score, t) ->
                    score * 100 + PlaylistMatcher.extRank(t.ext) * 10
                }?.second
            }
            if (kuwoHit != null && kuwoHit.isLossless) return@coroutineScope kuwoHit
            // Keep MP3 kuwoHit as fallback while checking direct Netease ID for FLAC
            if (item.platform == "netease" && item.platformId.isNotBlank() && SourceId.NETEASE in preferredSources) {
                val neTrack = probeNeteaseDirect(item)
                if (neTrack != null && (kuwoHit == null || neTrack.isLossless)) return@coroutineScope neTrack
            }
            if (kuwoHit != null) return@coroutineScope kuwoHit
        }

        // Fast path 2: Direct Netease platformId probe
        if (item.platform == "netease" && item.platformId.isNotBlank() && SourceId.NETEASE in preferredSources) {
            val neTrack = probeNeteaseDirect(item)
            if (neTrack != null) return@coroutineScope neTrack
        }

        // Fallback: PlaylistMatcher across preferred sources
        val matcher = PlaylistMatcher(http)
        val row = withTimeoutOrNull(8_000L) {
            matcher.matchSingleItem(item, preferredSources, limitPerSource = 5)
        }
        row?.selectedCandidate?.track
    }

    private suspend fun probeNeteaseDirect(item: ImportTrackItem): SongTrack? {
        return withTimeoutOrNull(6_000L) {
            val seed = SongTrack(
                id = item.platformId,
                name = item.title,
                artist = item.artist,
                album = item.album,
                durationSec = item.durationSec,
                source = SourceId.NETEASE,
                probeState = ProbeState.PROBING
            )
            val probed = runCatching { NeteaseSource.probeTrack(http, seed) }.getOrNull() ?: return@withTimeoutOrNull null
            if (!probed.isDownloadable || FormatUtils.isTrialClip(probed.durationSec, probed.sizeBytes, probed.ext)) {
                return@withTimeoutOrNull null
            }
            val cov = if (probed.coverUrl.isBlank()) {
                runCatching { NeteaseSource.fetchCoverUrl(http, probed) }.getOrDefault("")
            } else probed.coverUrl
            probed.copy(coverUrl = cov)
        }
    }
}
