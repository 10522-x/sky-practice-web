package com.skypractice.overlay.player

import kotlin.math.max

data class NoteEvent(
    val timeMs: Double,
    val durationMs: Double = 260.0,
    val keys: Set<Int>
)

data class PlaybackFrame(
    val positionMs: Double,
    val durationMs: Double,
    val currentIndex: Int,
    val activeKeys: Set<Int>,
    val upcomingKeys: Set<Int>,
    val playing: Boolean,
    val speed: Double
)

class PlaybackEngine(
    val events: List<NoteEvent>,
    private val prelightMs: Double = 280.0
) {
    var positionMs = 0.0
        private set
    var speed = 1.0
        private set
    var playing = false
        private set

    val durationMs: Double = max(1.0, (events.maxOfOrNull { it.timeMs + it.durationMs } ?: 1.0) + 900.0)

    fun toggle() {
        playing = !playing
    }

    fun pause() {
        playing = false
    }

    fun restart() {
        positionMs = 0.0
        playing = true
    }

    fun seekBy(deltaMs: Double) {
        positionMs = (positionMs + deltaMs).coerceIn(0.0, durationMs)
    }

    fun seekTo(targetMs: Double) {
        positionMs = targetMs.coerceIn(0.0, durationMs)
    }

    fun changeSpeed(delta: Double) {
        speed = (speed + delta).coerceIn(0.5, 1.5)
    }

    fun advance(realDeltaMs: Double): PlaybackFrame {
        if (playing) {
            positionMs += realDeltaMs.coerceAtLeast(0.0) * speed
            if (positionMs >= durationMs) positionMs = 0.0
        }
        return frame()
    }

    fun frame(): PlaybackFrame {
        var currentIndex = events.indexOfLast { it.timeMs <= positionMs }
        if (currentIndex < 0) currentIndex = 0
        val active = events.asSequence()
            .filter { positionMs >= it.timeMs && positionMs < it.timeMs + it.durationMs }
            .flatMap { it.keys.asSequence() }
            .toSet()
        val upcoming = events.firstOrNull {
            it.timeMs > positionMs && it.timeMs - positionMs <= prelightMs
        }?.keys.orEmpty()
        return PlaybackFrame(positionMs, durationMs, currentIndex, active, upcoming, playing, speed)
    }
}
