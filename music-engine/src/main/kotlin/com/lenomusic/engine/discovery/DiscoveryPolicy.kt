package com.lenomusic.engine.discovery

import com.lenomusic.engine.matching.TrackMatchScorer
import kotlin.math.ln
import kotlin.random.Random

enum class Exploration(val label: String, val weights: List<Int>) {
    COMFORT("熟悉旋律", listOf(85, 10, 5)),
    BALANCED("均衡推荐", listOf(60, 25, 15)),
    BOLD("大胆探索", listOf(25, 35, 40)),
    RANDOM("完全随机", listOf(0, 0, 100))
}

enum class Lane { FAVORITE, RELATED, EXPLORE }

data class Suggestion<T>(val value: T, val lane: Lane, val key: String, val group: String)

fun songKey(title: String, artist: String) =
    TrackMatchScorer.coreTitle(title) + "|" + TrackMatchScorer.artistTokens(artist).firstOrNull().orEmpty()

fun artistKey(artist: String) = TrackMatchScorer.artistTokens(artist).firstOrNull().orEmpty()

data class DiscoveryPlan(
    val mode: Exploration = Exploration.BALANCED,
    val recent: Set<String> = emptySet(),
    val blocked: Set<String> = emptySet(),
    val hour: Int = 12,
    val previous: Set<String> = emptySet(),
    val excludedLists: Set<String> = emptySet()
) {
    fun categories(random: Random = Random.Default): List<String> {
        val timely = when (hour) {
            in 6..8 -> listOf("华语", "欧美")
            in 9..11 -> listOf("轻音乐", "古典")
            in 12..13 -> listOf("爵士", "民谣")
            in 14..16 -> listOf("独立", "电子")
            in 17..19 -> listOf("摇滚", "电子")
            in 20..22 -> listOf("日语", "粤语", "华语")
            else -> listOf("夜晚", "轻音乐", "后摇")
        }
        val all = DiscoveryEngine.CURATED_CATEGORIES.drop(1).shuffled(random)
        return if (mode != Exploration.RANDOM && random.nextBoolean())
            (listOf(timely.random(random)) + all).distinct() else all
    }

    // An exponential race gives every eligible song a chance without repeating a seed.
    fun seeds(pool: List<TasteSeed>, count: Int, random: Random = Random.Default): List<TasteSeed> {
        if (mode == Exploration.RANDOM) return emptyList()
        val ranked = pool.filter { it.weight > 0 && songKey(it.title, it.artist) !in blocked }
            .distinctBy { songKey(it.title, it.artist) }
            .map { it to -ln(1.0 - random.nextDouble()) / it.weight }
            .sortedBy { it.second }.map { it.first }
        return (ranked.distinctBy { artistKey(it.artist) }.take(count) + ranked).distinct().take(count)
    }

    // Prefer new material before relaxing the artist cap, then reuse cooled candidates only as a last resort.
    fun <T> pick(pool: List<Suggestion<T>>, count: Int, random: Random = Random.Default): List<T> {
        val selected = mutableListOf<T>()
        val used = blocked.toMutableSet()
        val groups = mutableMapOf<String, Int>()
        val counts = IntArray(3)
        val candidates = pool.shuffled(random).filter { mode.weights[it.lane.ordinal] > 0 }
        // When all pages have been seen, still avoid repeating the immediately preceding batch.
        val tiers = candidates.groupBy { when (it.key) {
            in previous -> 2
            in recent -> 1
            else -> 0
        } }
        for (tier in 0..2) {
            val batch = tiers[tier] ?: continue
            for (cap in listOf(2, Int.MAX_VALUE)) {
                while (selected.size < count) {
                    val next = batch.asSequence().filter {
                        it.key !in used && (it.group.isEmpty() || groups.getOrDefault(it.group, 0) < cap)
                    }.maxByOrNull {
                        val index = it.lane.ordinal
                        mode.weights[index] * (selected.size + 1) - counts[index] * 100
                    } ?: break
                    selected += next.value
                    used += next.key
                    groups[next.group] = groups.getOrDefault(next.group, 0) + 1
                    counts[next.lane.ordinal]++
                }
                if (selected.size == count) return selected
            }
        }
        return selected
    }
}
