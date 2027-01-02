package com.lenomusic.android

import com.lenomusic.android.data.AppStyle
import com.lenomusic.android.ui.theme.advanceReel
import com.lenomusic.android.ui.screens.LibrarySort
import com.lenomusic.android.ui.screens.Workspace
import com.lenomusic.android.ui.screens.workspaceFor
import com.lenomusic.android.ui.screens.albumColumns
import com.lenomusic.android.ui.screens.libraryResults
import com.lenomusic.android.ui.screens.wallIndex
import com.lenomusic.android.ui.screens.wallTarget
import com.lenomusic.android.ui.screens.wallReleaseSpeed
import com.lenomusic.android.ui.screens.wallTravel
import com.lenomusic.android.ui.screens.wallSlot
import com.lenomusic.android.ui.screens.wordProgress
import com.lenomusic.engine.model.SongTrack
import org.junit.Assert.*
import org.junit.Test

class PlayerAndLibraryTest {
    private val a = SongTrack("1", "River", "Summer", album = "Ocean", ext = "mp3", durationSec = 250, sizeBytes = 10)
    private val b = SongTrack("2", "River", "Winter", album = "Night", ext = "flac", durationSec = 150, sizeBytes = 20)
    private val c = SongTrack("3", "Coast", "Summer", album = "Ocean", ext = "wav", durationSec = 200, sizeBytes = 30)
    private val tracks = listOf(a, b, c)

    @Test fun aFullReelTurnsSlowerAndSpeedIsIndependentOfFrameRate() {
        val full = advanceReel(0f, 64L, 1f)
        val empty = advanceReel(0f, 64L, 0f)
        assertTrue(full > 0f && empty > full)
        assertEquals(full, advanceReel(advanceReel(0f, 32L, 1f), 32L, 1f), .001f)
    }

    @Test fun reelWrapsAndBoundsCatchUpAfterStalls() {
        assertEquals(1f, advanceReel(359f, 10L, 0f), .001f)
        assertEquals(30f, advanceReel(30f, -1L, .5f), 0f)
        assertEquals(advanceReel(30f, 80L, .5f), advanceReel(30f, 20000L, .5f), 0f)
    }

    @Test fun tabletLayoutKeepsNarrowWindowsSinglePane() {
        assertEquals(Workspace.Rail, workspaceFor(692, 1105))
        assertEquals(Workspace.Dual, workspaceFor(1105, 692))
        assertEquals(Workspace.Phone, workspaceFor(1105, 412))
        assertEquals(Workspace.Phone, workspaceFor(510, 692))
        assertEquals(Workspace.Rail, workspaceFor(850, 620))
    }

    @Test fun albumGridFitsTheBrowserAfterRailAndPlayer() {
        assertEquals(2, albumColumns(390))
        assertEquals(3, albumColumns(692 - 89))
        assertEquals(3, albumColumns(1105 - 90 - 431))
        assertEquals(5, albumColumns(1105 - 89))
    }

    @Test fun oldThemePreferenceSurvivesUpgrade() {
        assertEquals(AppStyle.CLASSIC, AppStyle.fromPreference(null, true))
        assertEquals(AppStyle.MODERN, AppStyle.fromPreference(null, false))
        assertEquals(AppStyle.MODERN, AppStyle.fromPreference(null, null))
        assertEquals(AppStyle.CLASSIC, AppStyle.fromPreference("unknown", true))
    }

    @Test fun explicitStyleOverridesOldSwitch() {
        for (style in AppStyle.entries) {
            assertEquals(style, AppStyle.fromPreference(style.key, true))
            assertEquals(style, AppStyle.fromPreference(style.key, false))
        }
    }

    @Test fun coverWallWrapsInBothDirections() {
        assertEquals(11, wallIndex(-1, 12))
        assertEquals(0, wallIndex(12, 12))
        assertEquals(2, wallIndex(-10, 3))
        assertEquals(0, wallIndex(5, 1))
    }

    @Test fun reusedSleevesWrapWithoutLosingTheCentreOrDuplicatingSlots() {
        for (pool in 3..19) for (mid in -42..42) {
            val slots = (0 until pool).map { wallSlot(it, mid, pool) }
            assertEquals(pool, slots.toSet().size)
            assertEquals(mid, slots[wallIndex(mid, pool)])
            assertTrue(slots.all { kotlin.math.abs(it - mid) <= pool / 2 })
            assertEquals(1, slots.indices.count { slots[it] != wallSlot(it, mid + 1, pool) })
        }
        assertEquals(0, wallSlot(0, 1, 2))
        assertEquals(1, wallSlot(1, 0, 2))
    }

    @Test fun dragSettlesToNearestCoverAndBoundsFastFlings() {
        assertEquals(1, wallTarget(0.65f, 0f, 8))
        assertEquals(-1, wallTarget(-0.8f, 0f, 8))
        assertEquals(0, wallTarget(0f, -1000f, 2))
        assertEquals(1, wallTarget(0f, 1000f, 2))
        assertTrue(wallTarget(0f, 5000f, 24) in 1..4)
    }

    @Test fun releaseKeepsMomentumWithinTheSnapDistance() {
        assertEquals(5f, wallReleaseSpeed(.8f, 5f), .001f)
        assertEquals(-5f, wallReleaseSpeed(-.8f, -5f), .001f)
        assertEquals(0f, wallReleaseSpeed(0f, 400f), 0f)
        assertEquals(0f, wallReleaseSpeed(-.25f, 1f), 0f)
        assertTrue(wallReleaseSpeed(.1f, 500f) in .1f..1.11f)
    }

    @Test fun sleeveTravelStaysContinuousAndMonotoneForEverySkin() {
        for ((spacing, step) in listOf(.742f to .29f, .64f to .49f, .73f to .51f, .91f to .52f, .742f to .52f)) {
            fun x(distance: Float) = wallTravel(distance, spacing, step)
            assertEquals(0f, x(0f), 0f)
            assertEquals(spacing, x(1f), 0f)
            assertEquals(spacing + step, x(2f), .0001f)
            assertEquals(step, (x(1f) - x(.999f)) * 1000f, .001f)
            assertTrue((1..200).all { x(it / 100f) > x((it - 1) / 100f) })
        }
    }

    @Test fun wordHighlightHandlesSeekingGapsAndMissingDuration() {
        assertEquals(0f, wordProgress(100, 200, 0))
        assertEquals(1f, wordProgress(200, 200, 0))
        assertEquals(0.5f, wordProgress(400, 200, 400))
        assertEquals(1f, wordProgress(900, 200, 400))
    }

    @Test fun librarySearchRequiresEveryTermAndKeepsNamesakes() {
        assertEquals(listOf(a, b), libraryResults(tracks, "  river ", LibrarySort.RECENT, false))
        assertEquals(listOf(b), libraryResults(tracks, "winter  RIVER", LibrarySort.RECENT, false))
        assertEquals(listOf(c), libraryResults(tracks, "ocean", LibrarySort.RECENT, true))
        assertEquals(listOf(b), libraryResults(tracks, "FLAC", LibrarySort.RECENT, true))
    }

    @Test fun sortIsStableAndDoesNotModifySource() {
        assertEquals(listOf(c, b, a), libraryResults(tracks, "", LibrarySort.SIZE, false))
        assertEquals(listOf(a, c, b), libraryResults(tracks, "", LibrarySort.LENGTH, false))
        assertEquals(listOf(c, a, b), libraryResults(tracks, "", LibrarySort.TITLE, false))
        assertEquals(listOf(a, b, c), tracks)
    }
}
