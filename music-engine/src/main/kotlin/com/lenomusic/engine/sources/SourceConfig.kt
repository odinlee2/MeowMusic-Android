package com.lenomusic.engine.sources

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** Read only named data constants from a single LenoMusicSources revision. Never execute plugins. */
@Serializable
data class SourceConfig(val version: String, val values: Map<String, String>) {
    operator fun get(key: String) = values.getValue(key)

    fun validated(): SourceConfig {
        require(version.matches(Regex("""[0-9]{1,5}\.[0-9]{1,5}\.[0-9]{1,5}""")))
        require(values.keys == builtin.values.keys)
        for ((key, value) in values) {
            val original = builtin[key]
            when {
                key == "qq.CV" -> require(value.matches(Regex("[1-9][0-9]{1,8}")))
                else -> {
                    // Pin each origin. Only paths and simple query parameters can change.
                    val origin = if (original.startsWith("/")) "" else
                        original.substringBefore("://") + "://" + original.substringAfter("://").substringBefore("/")
                    require(value.startsWith(origin + "/"))
                    val path = value.removePrefix(origin)
                    require(path.matches(Regex("""/[A-Za-z0-9_./-]+(\?[A-Za-z0-9_=&-]*)?""")))
                    require(path.length <= 256 && ".." !in path && "//" !in path)
                    if (original.endsWith("?")) require(value.endsWith("?"))
                    if ('?' !in original) require('?' !in value)
                    if ('?' in original && !original.endsWith("?")) require('?' in value)
                }
            }
        }
        return this
    }

    companion object {
        val builtin = SourceConfig("0.3.3", mapOf(
            "kuwo.SEARCH_BASE" to "http://www.kuwo.cn/search/searchMusicBykeyWord",
            "kuwo.SIGNED_URL" to "http://nmobi.kuwo.cn/mobi.s?f=web&type=convert_url_with_sign",
            "netease.SEARCH_PATH" to "/weapi/search/get?csrf_token=",
            "netease.URL_PATH" to "/weapi/song/enhance/player/url/v1?csrf_token=",
            "netease_lyric.LYRIC_PATH" to "/weapi/song/lyric?csrf_token=",
            "kugou.SEARCH_API" to "https://mobilecdn.kugou.com/api/v3/search/song?",
            "kugou.WEB_SEARCH_API" to "https://songsearch.kugou.com/song_search_v2?",
            "kugou.CDN_API" to "https://trackercdn.kugou.com/i/v2/",
            "qq.API" to "https://u.y.qq.com/cgi-bin/musicu.fcg",
            "qq.CV" to "13020508",
            "yinyueku.API" to "http://yinyueku.cn/api.php"
        ))
        @Volatile var current = builtin
            private set

        fun activate(config: SourceConfig) {
            current = config.copy(values = config.values.toMap()).validated()
        }

        val files = builtin.values.keys.map { it.substringBefore('.') }.distinct().associateWith {
            if (it.endsWith("_lyric")) "$it.leno" else "$it" + "_core.leno"
        }

        fun fromUpstream(manifest: String, modules: Map<String, String>): SourceConfig {
            val meta = Json.parseToJsonElement(manifest).jsonObject
            require(meta["protocol"]?.jsonPrimitive?.content == "1")
            require(meta.getValue("sources").jsonArray.map { it.jsonPrimitive.content }.containsAll(
                files.keys.filterNot { it.endsWith("_lyric") }))
            val values = builtin.values.keys.associateWith { key ->
                val module = modules.getValue(files.getValue(key.substringBefore('.')))
                val name = key.substringAfter('.')
                val pattern = Regex("""^const[ \t]+$name[ \t]*=[ \t]*"([^"\r\n]+)"[ \t]*(?://.*)?$""", RegexOption.MULTILINE)
                pattern.findAll(module).single().groupValues[1]
            }
            return SourceConfig(meta.getValue("version").jsonPrimitive.content, values).validated()
        }
    }
}
