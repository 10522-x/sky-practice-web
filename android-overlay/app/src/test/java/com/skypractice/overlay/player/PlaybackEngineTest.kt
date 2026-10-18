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
}
