package com.lenomusic.engine.sources

import com.lenomusic.engine.model.SourceId

object SourceRegistry {
    private val adapters: Map<SourceId, MusicSourceAdapter> = mapOf(
        SourceId.KUWO to KuwoSource,
        SourceId.NETEASE to NeteaseSource,
        SourceId.KUGOU to KugouSource,
        SourceId.QQ to QqSource,
        SourceId.YINYUEKU to YinyuekuSource
    )

    fun get(sourceId: SourceId): MusicSourceAdapter =
        adapters[sourceId] ?: error("Unsupported source: $sourceId")

    fun all(): List<MusicSourceAdapter> = SourceId.searchable.map { get(it) }
}
