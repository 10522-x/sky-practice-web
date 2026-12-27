package com.skypractice.overlay.player

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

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
    val speed: Double,
    val activeEvents: List<NoteEvent> = emptyList(),
    val upcomingWithProgress: Map<Int, Float> = emptyMap(),
    val triggeredKeys: Set<Int> = emptySet(),
    val countdownRemainingMs: Double = 0.0,
    val countdownBeat: Int = 0,
    val loopStartMs: Double? = null,
    val loopEndMs: Double? = null,
    val difficultyMode: DifficultyMode = DifficultyMode.FULL
)

class PlaybackEngine(
    rawEvents: List<NoteEvent>,
    var prelightMs: Double = 280.0
) {
    private val baseEvents: List<NoteEvent> = rawEvents.sortedBy { it.timeMs }
    private var activeEventList: List<NoteEvent> = baseEvents
    private var maxEventDurationMs: Double = baseEvents.maxOfOrNull { it.durationMs } ?: 0.0

    val events: List<NoteEvent>
        get() = activeEventList

    var positionMs = 0.0
        private set
    var speed = 1.0
        private set
    var playing = false
        private set
    var loopEnabled = true
    var countdownEnabled = false
    var countdownDurationMs = 1800.0
    var countdownRemainingMs = 0.0
        private set
    var loopStartMs: Double? = null
        private set
    var loopEndMs: Double? = null
        private set
    var difficultyMode: DifficultyMode = DifficultyMode.FULL
        private set

    val durationMs: Double = max(1.0, (baseEvents.maxOfOrNull { it.timeMs + it.durationMs } ?: 1.0) + 900.0)

    private var lastTriggeredIndex = -1
    private var hasArmedTrigger = false

    fun toggle() {
        if (playing) {
            pause()
        } else if (countdownEnabled) {
            startWithCountdown()
        } else {
            playing = true
            armTriggerAtCurrentPosition()
        }
    }

    fun startWithCountdown(durationMs: Double = countdownDurationMs) {
        countdownDurationMs = durationMs.coerceAtLeast(300.0)
        countdownRemainingMs = countdownDurationMs
        playing = true
        hasArmedTrigger = false
        lastTriggeredIndex = -1
    }

    fun pause() {
        playing = false
        countdownRemainingMs = 0.0
        hasArmedTrigger = false
    }

    fun restart() {
        positionMs = loopStartMs ?: 0.0
        countdownRemainingMs = 0.0
        playing = true
        armTriggerAtCurrentPosition()
    }

    fun seekBy(deltaMs: Double) {
        seekTo(positionMs + deltaMs)
    }

    fun seekTo(targetMs: Double) {
        positionMs = targetMs.coerceIn(0.0, durationMs)
        countdownRemainingMs = 0.0
        syncTriggerCursorToCurrentPosition()
    }

    fun changeSpeed(delta: Double) {
        setSpeed(speed + delta)
    }

    fun setSpeed(value: Double) {
        val clamped = value.coerceIn(0.25, 1.5)
        speed = (clamped * 100.0).roundToInt() / 100.0
    }

    fun setLoopA(ms: Double = positionMs) {
        val a = ms.coerceIn(0.0, durationMs)
        loopStartMs = a
        val b = loopEndMs
        if (b != null && b <= a + 50.0) {
            loopEndMs = null
        }
    }

    fun setLoopB(ms: Double = positionMs) {
        val a = loopStartMs ?: 0.0
        val b = ms.coerceIn(0.0, durationMs)
        if (b <= a + 50.0) {
            loopStartMs = b
            loopEndMs = null
            return
        }
        if (loopStartMs == null) loopStartMs = a
        loopEndMs = b
        if (positionMs > b || positionMs < a) {
            seekTo(a)
        }
    }

    fun clearLoop() {
        loopStartMs = null
        loopEndMs = null
    }

    fun setDifficultyMode(mode: DifficultyMode) {
        if (difficultyMode == mode) return
        difficultyMode = mode
        activeEventList = SongImportParser.simplifyEvents(baseEvents, mode)
        maxEventDurationMs = activeEventList.maxOfOrNull { it.durationMs } ?: 0.0
        syncTriggerCursorToCurrentPosition()
    }

    fun restoreState(
        positionMs: Double,
        speed: Double,
        playing: Boolean,
        difficultyMode: DifficultyMode,
        loopStartMs: Double?,
        loopEndMs: Double?
    ) {
        setDifficultyMode(difficultyMode)
        setSpeed(speed)
        this.loopStartMs = loopStartMs?.coerceIn(0.0, durationMs)
        this.loopEndMs = loopEndMs?.takeIf { it > (this.loopStartMs ?: 0.0) + 50.0 }?.coerceIn(0.0, durationMs)
        this.positionMs = positionMs.coerceIn(0.0, durationMs)
        this.playing = playing
        this.countdownRemainingMs = 0.0
        syncTriggerCursorToCurrentPosition()
    }

    fun advance(realDeltaMs: Double): PlaybackFrame {
        val dt = realDeltaMs.coerceAtLeast(0.0)
        var triggered = emptySet<Int>()

        if (playing) {
            if (countdownRemainingMs > 0.0) {
                countdownRemainingMs = (countdownRemainingMs - dt).coerceAtLeast(0.0)
                if (countdownRemainingMs == 0.0) {
                    armTriggerAtCurrentPosition()
                    triggered = collectTriggeredUpTo(positionMs)
                }
            } else {
                if (!hasArmedTrigger) {
                    armTriggerAtCurrentPosition()
                }
                val startLoop = loopStartMs
                val endLoop = loopEndMs
                val nextPos = positionMs + dt * speed

                if (startLoop != null && endLoop != null && endLoop > startLoop + 50.0 && nextPos >= endLoop) {
                    val beforeWrap = collectTriggeredUpTo(endLoop - 0.001)
                    positionMs = startLoop
                    armTriggerAtCurrentPosition()
                    val atLoopStart = collectTriggeredUpTo(positionMs)
                    triggered = if (beforeWrap.isEmpty()) atLoopStart else beforeWrap + atLoopStart
                } else if (nextPos >= durationMs) {
                    val tail = collectTriggeredUpTo(durationMs)
                    if (loopEnabled) {
                        positionMs = 0.0
                        armTriggerAtCurrentPosition()
                        val head = collectTriggeredUpTo(0.0)
                        triggered = if (tail.isEmpty()) head else tail + head
                    } else {
                        positionMs = durationMs
                        playing = false
                        triggered = tail
                    }
                } else {
                    positionMs = nextPos
                    triggered = collectTriggeredUpTo(positionMs)
                }
            }
        }
        return frame(triggeredKeys = triggered)
    }

    fun frame(triggeredKeys: Set<Int> = emptySet()): PlaybackFrame {
        val list = activeEventList
        if (list.isEmpty()) {
            return PlaybackFrame(
                positionMs = positionMs,
                durationMs = durationMs,
                currentIndex = 0,
                activeKeys = emptySet(),
                upcomingKeys = emptySet(),
                playing = playing,
                speed = speed,
                activeEvents = emptyList(),
                upcomingWithProgress = emptyMap(),
                triggeredKeys = triggeredKeys,
                countdownRemainingMs = countdownRemainingMs,
                countdownBeat = currentCountdownBeat(),
                loopStartMs = loopStartMs,
                loopEndMs = loopEndMs,
                difficultyMode = difficultyMode
            )
        }

        // O(log N) binary search for first event with timeMs > positionMs
        val firstAfter = upperBound(list, positionMs)
        val currentIndex = (firstAfter - 1).coerceAtLeast(0)

        // O(log N + K) scan for currently active events
        val activeStart = lowerBound(list, positionMs - maxEventDurationMs)
        val activeEvents = ArrayList<NoteEvent>(4)
        val activeKeys = LinkedHashSet<Int>(8)
        for (i in activeStart until firstAfter) {
            val ev = list[i]
            if (positionMs >= ev.timeMs && positionMs < ev.timeMs + ev.durationMs) {
                activeEvents.add(ev)
                activeKeys.addAll(ev.keys)
            }
        }

        // O(K) forward scan for upcoming events within prelightMs
        val effectivePrelight = prelightMs.coerceAtLeast(1.0)
        var firstUpcomingKeys: Set<Int> = emptySet()
        val upcomingProgress = LinkedHashMap<Int, Float>(8)
        var i = firstAfter
        while (i < list.size) {
            val ev = list[i]
            val remaining = ev.timeMs - positionMs
            if (remaining > effectivePrelight) break
            if (remaining > 0.0) {
                if (firstUpcomingKeys.isEmpty()) {
                    firstUpcomingKeys = ev.keys
                }
                val progress = (1.0 - remaining / effectivePrelight).toFloat().coerceIn(0f, 1f)
                for (key in ev.keys) {
                    val existing = upcomingProgress[key]
                    if (existing == null || progress > existing) {
                        upcomingProgress[key] = progress
                    }
                }
            }
            i++
        }

        return PlaybackFrame(
            positionMs = positionMs,
            durationMs = durationMs,
            currentIndex = currentIndex,
            activeKeys = activeKeys,
            upcomingKeys = firstUpcomingKeys,
            playing = playing,
            speed = speed,
            activeEvents = activeEvents,
            upcomingWithProgress = upcomingProgress,
            triggeredKeys = triggeredKeys,
            countdownRemainingMs = countdownRemainingMs,
            countdownBeat = currentCountdownBeat(),
            loopStartMs = loopStartMs,
            loopEndMs = loopEndMs,
            difficultyMode = difficultyMode
        )
    }

    /**
     * O(log N + K) range query for waterfall & rhythmic score ribbon rendering.
     */
    fun eventsInWindow(fromMs: Double, toMs: Double): List<NoteEvent> {
        val list = activeEventList
        if (list.isEmpty() || toMs < fromMs) return emptyList()
        val start = lowerBound(list, fromMs - maxEventDurationMs)
        val end = upperBound(list, toMs)
        val result = ArrayList<NoteEvent>((end - start).coerceAtLeast(0))
        for (i in start until end) {
            val ev = list[i]
            if (ev.timeMs + ev.durationMs >= fromMs && ev.timeMs <= toMs) {
                result.add(ev)
            }
        }
        return result
    }

    private fun currentCountdownBeat(): Int {
        if (countdownRemainingMs <= 0.0) return 0
        val beatLen = (countdownDurationMs / 3.0).coerceAtLeast(100.0)
        return ceil(countdownRemainingMs / beatLen).toInt().coerceIn(1, 3)
    }

    private fun armTriggerAtCurrentPosition() {
        val idx = lowerBound(activeEventList, positionMs)
        lastTriggeredIndex = idx - 1
        hasArmedTrigger = true
    }

    private fun syncTriggerCursorToCurrentPosition() {
        val idx = upperBound(activeEventList, positionMs)
        lastTriggeredIndex = idx - 1
        hasArmedTrigger = playing
    }

    private fun collectTriggeredUpTo(targetMs: Double): Set<Int> {
        val list = activeEventList
        if (list.isEmpty()) return emptySet()
        val nextStart = (lastTriggeredIndex + 1).coerceAtLeast(0)
        if (nextStart >= list.size) return emptySet()
        var triggered: MutableSet<Int>? = null
        var idx = nextStart
        while (idx < list.size && list[idx].timeMs <= targetMs) {
            if (triggered == null) triggered = LinkedHashSet(4)
            triggered.addAll(list[idx].keys)
            lastTriggeredIndex = idx
            idx++
        }
        return triggered ?: emptySet()
    }

    private fun lowerBound(list: List<NoteEvent>, targetMs: Double): Int {
        var lo = 0
        var hi = list.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (list[mid].timeMs < targetMs) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun upperBound(list: List<NoteEvent>, targetMs: Double): Int {
        var lo = 0
        var hi = list.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (list[mid].timeMs <= targetMs) lo = mid + 1 else hi = mid
        }
        return lo
    }
}
