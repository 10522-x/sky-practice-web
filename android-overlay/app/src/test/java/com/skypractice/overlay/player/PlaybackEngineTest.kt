package com.skypractice.overlay.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackEngineTest {
    private val events = listOf(
        NoteEvent(0.0, 200.0, setOf(0, 2)),
        NoteEvent(500.0, 200.0, setOf(4))
    )

    @Test
    fun exposesChordAtCurrentTime() {
        val engine = PlaybackEngine(events)
        assertEquals(setOf(0, 2), engine.frame().activeKeys)
    }

    @Test
    fun prelightsNextEventWithoutActivatingIt() {
        val engine = PlaybackEngine(events, prelightMs = 300.0)
        engine.toggle()
        val frame = engine.advance(250.0)
        assertTrue(frame.activeKeys.isEmpty())
        assertEquals(setOf(4), frame.upcomingKeys)
    }

    @Test
    fun clampsSpeedAndCanRestart() {
        val engine = PlaybackEngine(events)
        repeat(20) { engine.changeSpeed(0.1) }
        assertEquals(1.5, engine.speed, 0.001)
        engine.restart()
        assertTrue(engine.playing)
        engine.pause()
        assertFalse(engine.playing)
    }

    @Test
    fun seekToClampsToTimeline() {
        val engine = PlaybackEngine(events)
        engine.seekTo(500.0)
        assertEquals(500.0, engine.positionMs, 0.001)
        engine.seekTo(Double.MAX_VALUE)
        assertEquals(engine.durationMs, engine.positionMs, 0.001)
    }

    @Test
    fun supportsQuarterSpeedClamp() {
        val engine = PlaybackEngine(events)
        repeat(20) { engine.changeSpeed(-0.1) }
        assertEquals(0.25, engine.speed, 0.001)
    }

    @Test
    fun loopsBetweenAAndBAndCanClearLoop() {
        val longEvents = listOf(
            NoteEvent(0.0, 200.0, setOf(0)),
            NoteEvent(1000.0, 200.0, setOf(4)),
            NoteEvent(2000.0, 200.0, setOf(7)),
            NoteEvent(3000.0, 200.0, setOf(14))
        )
        val engine = PlaybackEngine(longEvents)
        engine.seekTo(1000.0)
        engine.setLoopA()
        engine.seekTo(2200.0)
        engine.setLoopB()
        engine.seekTo(1800.0)
        engine.toggle()

        val wrapped = engine.advance(500.0) // 1800 + 500 = 2300 >= 2200 -> wraps to 1000
        assertEquals(1000.0, wrapped.positionMs, 0.01)
        assertEquals(1000.0, wrapped.loopStartMs!!, 0.01)
        assertEquals(2200.0, wrapped.loopEndMs!!, 0.01)

        engine.clearLoop()
        val afterClear = engine.advance(1500.0)
        assertEquals(2500.0, afterClear.positionMs, 0.01)
    }

    @Test
    fun countsDownThreeTwoOneBeforeAdvancingTimeline() {
        val engine = PlaybackEngine(events)
        engine.startWithCountdown(1800.0)

        val f3 = engine.advance(100.0)
        assertEquals(0.0, f3.positionMs, 0.001)
        assertEquals(3, f3.countdownBeat)
        assertTrue(f3.countdownRemainingMs > 1200.0)

        val f2 = engine.advance(600.0)
        assertEquals(0.0, f2.positionMs, 0.001)
        assertEquals(2, f2.countdownBeat)

        val f1 = engine.advance(600.0)
        assertEquals(0.0, f1.positionMs, 0.001)
        assertEquals(1, f1.countdownBeat)

        val finished = engine.advance(500.0)
        assertEquals(0.0, finished.countdownRemainingMs, 0.001)
        assertEquals(0, finished.countdownBeat)
        assertEquals(setOf(0, 2), finished.triggeredKeys)

        val moved = engine.advance(200.0)
        assertEquals(200.0, moved.positionMs, 0.001)
    }

    @Test
    fun simplifiesEventsInRealTimeAcrossDifficultyModes() {
        val complex = listOf(
            NoteEvent(0.0, 200.0, setOf(0, 4, 7, 14)),
            NoteEvent(50.0, 200.0, setOf(12)), // within 80ms ornament
            NoteEvent(400.0, 200.0, setOf(2, 6, 9))
        )
        val engine = PlaybackEngine(complex)
        assertEquals(setOf(0, 4, 7, 14), engine.frame().activeKeys)

        engine.setDifficultyMode(DifficultyMode.TWO_HAND)
        assertEquals(setOf(0, 14), engine.frame().activeKeys)
        assertEquals(setOf(2, 9), engine.events.last().keys)

        engine.setDifficultyMode(DifficultyMode.MELODY_ONLY)
        assertEquals(2, engine.events.size) // 0ms and 50ms merged
        assertEquals(setOf(14), engine.events[0].keys)
        assertEquals(setOf(9), engine.events[1].keys)
    }

    @Test
    fun binarySearchWindowAndApproachProgressWorkOnLargeTimeline() {
        val tenThousand = List(10_000) { i ->
            NoteEvent(i * 250.0, 180.0, setOf(i % 15))
        }
        val engine = PlaybackEngine(tenThousand, prelightMs = 500.0)
        engine.seekTo(1_250_000.0) // exact index 5000

        val frame = engine.frame()
        assertEquals(5000, frame.currentIndex)
        assertEquals(setOf(5000 % 15), frame.activeKeys)
        val nextKey = 5001 % 15
        val progress = frame.upcomingWithProgress[nextKey]!!
        // 250ms away within 500ms prelight -> 0.5 progress
        assertEquals(0.5f, progress, 0.02f)

        val slice = engine.eventsInWindow(1_250_000.0, 1_251_000.0)
        assertEquals(5, slice.size)
        assertEquals(1_250_000.0, slice.first().timeMs, 0.01)
        assertEquals(1_251_000.0, slice.last().timeMs, 0.01)

        // Difficulty stars sanity check
        val easy = List(10) { i -> NoteEvent(i * 1000.0, 250.0, setOf(i % 7)) }
        val hard = List(40) { i -> NoteEvent(i * 120.0, 100.0, setOf(0, 4, 7, 11, 14)) }
        assertEquals(1, SongImportParser.difficultyStars(easy))
        assertEquals(5, SongImportParser.difficultyStars(hard))
    }

    @Test
    fun hidingPrelightClearsUpcomingWithoutAffectingActiveKeys() {
        val engine = PlaybackEngine(events, prelightMs = 600.0)
        val rawFrame = engine.frame()
        assertEquals(setOf(0, 2), rawFrame.activeKeys)
        assertEquals(setOf(4), rawFrame.upcomingKeys)
        assertTrue(rawFrame.upcomingWithProgress.containsKey(4))

        val noPrelightFrame = rawFrame.copy(upcomingKeys = emptySet(), upcomingWithProgress = emptyMap())
        assertEquals(setOf(0, 2), noPrelightFrame.activeKeys)
        assertTrue(noPrelightFrame.upcomingKeys.isEmpty())
        assertTrue(noPrelightFrame.upcomingWithProgress.isEmpty())
    }
}
