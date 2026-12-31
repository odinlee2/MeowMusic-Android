package com.lenomusic.engine

import com.lenomusic.engine.discovery.*
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class DiscoveryPolicyTest {
    private val ample = Lane.entries.flatMap { lane ->
        (1..120).map { Suggestion(lane, lane, "$lane-$it", "$lane-$it") }
    }

    @Test fun allModesMatchTargetsWithEnoughChoices() {
        for (mode in Exploration.entries) {
            val chosen = DiscoveryPlan(mode).pick(ample, 100, Random(13))
            assertEquals(mode.weights, Lane.entries.map { lane -> chosen.count { it == lane } })
        }
    }

    @Test fun newContentWinsAcrossBatchesEvenWhenItsLaneIsLessLikely() {
        val pool = (1..60).map { Suggestion(it, if (it < 20) Lane.FAVORITE else Lane.EXPLORE, "$it", "$it") }
        val first = DiscoveryPlan().pick(pool, 18, Random(8))
        val next = DiscoveryPlan(recent = first.map { "$it" }.toSet()).pick(pool, 18, Random(8))
        assertTrue(first.intersect(next.toSet()).isEmpty())
        assertEquals(18, next.size)
    }

    @Test fun avoidLastPageEvenAfterExhaustingThePool() {
        val pool = (1..36).map { Suggestion(it, Lane.EXPLORE, "$it", "$it") }
        val policy = DiscoveryPlan(recent = pool.map { it.key }.toSet(), previous = pool.take(18).map { it.key }.toSet())
        assertEquals((19..36).toSet(), policy.pick(pool, 18).toSet())
    }

    @Test fun hardBlocksSurviveShortageAndDuplicates() {
        val pool = (1..5).map { Suggestion(it, Lane.EXPLORE, "$it", "same") }
        val plan = DiscoveryPlan(recent = setOf("1", "3"), blocked = setOf("2", "3"))
        val result = plan.pick(pool + pool, 12, Random(42))
        assertEquals(setOf(1, 4, 5), result.toSet())
        assertEquals(3, result.size)
        assertEquals(1, result.last())
    }

    @Test fun artistCapAppliesBeforeFillingGaps() {
        val options = (1..20).map { Suggestion(it, Lane.FAVORITE, "$it", "same") } +
            (21..40).map { Suggestion(it, Lane.EXPLORE, "$it", "$it") }
        assertEquals(2, DiscoveryPlan().pick(options, 12).count { it <= 20 })
    }

    @Test fun lowerRankedSongsCanSeedRadioButBlockedOnesCannot() {
        val pool = (1..30).map { TasteSeed("Song $it", "Artist $it", weight = it) }
        val plan = DiscoveryPlan(blocked = setOf(songKey("Song 30", "Artist 30")))
        val chosen = (1..40).flatMap { plan.seeds(pool, 4, Random(it)) }
        assertTrue(chosen.any { it.weight < 20 })
        assertTrue(chosen.none { it.weight == 30 })
        assertTrue(DiscoveryPlan(Exploration.RANDOM).seeds(pool, 4).isEmpty())
    }

    @Test fun sparseLibraryStillGetsExplorationAndDaypartVariety() {
        val plan = DiscoveryPlan(hour = 23)
        assertEquals(12, plan.pick(ample.filter { it.lane == Lane.EXPLORE }, 12).size)
        val tags = (1..60).map { plan.categories(Random(it)).first() }
        assertTrue(tags.distinct().size > 4)
        assertTrue(tags.count { it in setOf("夜晚", "轻音乐", "后摇") } >= 25)
    }
}
