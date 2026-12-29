package com.lenomusic.engine.sources

import com.lenomusic.engine.model.SongTrack
import com.lenomusic.engine.model.SourceId
import com.lenomusic.engine.net.EngineHttpClient

interface MusicSourceAdapter {
    val sourceId: SourceId
    fun search(http: EngineHttpClient, keyword: String, limit: Int): List<SongTrack>
    fun probeTrack(http: EngineHttpClient, track: SongTrack): SongTrack = track
    fun resolveDirectUrl(http: EngineHttpClient, track: SongTrack): SongTrack
    fun fetchCoverUrl(http: EngineHttpClient, track: SongTrack): String = track.coverUrl
    fun findAlbumId(http: EngineHttpClient, albumName: String, artistName: String): String = ""
    fun fetchAlbumTracks(
        http: EngineHttpClient,
        albumId: String,
        albumNameHint: String = "",
        artistHint: String = ""
    ): List<SongTrack> = emptyList()
    fun downloadHeaders(): Map<String, String> = emptyMap()
}
