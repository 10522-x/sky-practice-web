package com.skypractice.overlay.player

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

enum class SkyInstrument(val label: String, val shortLabel: String) {
    OFF("静音", "静音"),
    PIANO("高音钢琴", "钢琴"),
    HARP("空灵竖琴", "竖琴"),
    KALIMBA("木质卡林巴", "卡林巴")
}

/**
 * Zero-asset pure-Kotlin polyphonic synthesizer using a single streaming AudioTrack.
 * Automatically sleeps when silent (zero idle CPU) and guards all audio calls against headless/muted errors.
 */
class SkyAudioSynth(
    initialInstrument: SkyInstrument = SkyInstrument.PIANO,
    initialTranspose: Int = 0
) {
    companion object {
        private const val SAMPLE_RATE = 24_000
        private const val CHUNK_FRAMES = 480 // 20ms low-latency mix chunk
        private const val MAX_VOICES = 24
        private val SKY_SEMITONES = intArrayOf(0, 2, 4, 5, 7, 9, 11, 12, 14, 16, 17, 19, 21, 23, 24)
        val KEY_NAMES = arrayOf("C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B")
    }

    private data class ActiveVoice(
        val wave: FloatArray,
        var cursor: Int = 0,
        val gain: Float = 1f
    )

    private val lock = Object()
    private val voices = ArrayList<ActiveVoice>(MAX_VOICES)
    private val previewHandler = Handler(Looper.getMainLooper())
    private val previewRunnables = mutableListOf<Runnable>()

    @Volatile
    var instrument: SkyInstrument = initialInstrument
        private set

    @Volatile
    var transpose: Int = initialTranspose.coerceIn(0, 11)
        private set

    @Volatile
    private var released = false

    @Volatile
    private var bank: Array<FloatArray> = emptyArray()
    private val clickAccent: FloatArray = synthesizeClick(1240.0)
    private val clickNormal: FloatArray = synthesizeClick(860.0)

    private var audioThread: Thread? = null

    init {
        if (instrument != SkyInstrument.OFF) {
            bank = buildBank(instrument, transpose)
        }
    }

    fun setInstrument(newInstrument: SkyInstrument) {
        if (instrument == newInstrument) return
        instrument = newInstrument
        synchronized(lock) {
            if (newInstrument == SkyInstrument.OFF) {
                voices.clear()
                bank = emptyArray()
            } else {
                bank = buildBank(newInstrument, transpose)
            }
        }
    }

    fun setTranspose(semitones: Int) {
        val clamped = ((semitones % 12) + 12) % 12
        if (transpose == clamped) return
        transpose = clamped
        if (instrument != SkyInstrument.OFF) {
            val rebuilt = buildBank(instrument, clamped)
            synchronized(lock) { bank = rebuilt }
        }
    }

    fun cycleInstrument(includeOff: Boolean = true): SkyInstrument {
        val order = if (includeOff) {
            listOf(SkyInstrument.OFF, SkyInstrument.PIANO, SkyInstrument.HARP, SkyInstrument.KALIMBA)
        } else {
            listOf(SkyInstrument.PIANO, SkyInstrument.HARP, SkyInstrument.KALIMBA)
        }
        val next = order[(order.indexOf(instrument) + 1) % order.size]
        setInstrument(next)
        return next
    }

    fun playKey(key: Int, gain: Float = 0.85f) {
        if (released || key !in 0..14) return
        if (instrument == SkyInstrument.OFF) return
        val currentBank = bank
        if (currentBank.size != 15) return
        enqueueVoice(currentBank[key], gain)
    }

    fun playKeys(keys: Collection<Int>, gain: Float = 0.85f) {
        if (released || keys.isEmpty() || instrument == SkyInstrument.OFF) return
        val currentBank = bank
        if (currentBank.size != 15) return
        val scaledGain = when {
            keys.size >= 4 -> gain * 0.68f
            keys.size == 3 -> gain * 0.78f
            keys.size == 2 -> gain * 0.88f
            else -> gain
        }
        synchronized(lock) {
            for (k in keys) {
                if (k in 0..14) {
                    if (voices.size >= MAX_VOICES) voices.removeAt(0)
                    voices.add(ActiveVoice(currentBank[k], 0, scaledGain))
                }
            }
            ensureAudioThreadLocked()
            lock.notifyAll()
        }
    }

    fun playMetronome(accent: Boolean) {
        if (released) return
        enqueueVoice(if (accent) clickAccent else clickNormal, 0.75f)
    }

    /**
     * Quick non-blocking audition of the first [maxMs] milliseconds of a song.
     */
    fun previewSong(events: List<NoteEvent>, maxMs: Long = 4200L, onFinished: (() -> Unit)? = null) {
        stopPreview()
        if (released || events.isEmpty()) {
            onFinished?.invoke()
            return
        }
        if (instrument == SkyInstrument.OFF) {
            setInstrument(SkyInstrument.PIANO)
        }
        val sorted = events.sortedBy { it.timeMs }
        val baseTime = sorted.first().timeMs
        var lastDelay = 0L
        for (event in sorted) {
            val delay = (event.timeMs - baseTime).toLong().coerceAtLeast(0L)
            if (delay > maxMs) break
            lastDelay = delay
            val r = Runnable {
                if (!released) playKeys(event.keys)
            }
            previewRunnables.add(r)
            previewHandler.postDelayed(r, delay)
        }
        if (onFinished != null) {
            val done = Runnable { onFinished() }
            previewRunnables.add(done)
            previewHandler.postDelayed(done, lastDelay + 600L)
        }
    }

    fun stopPreview() {
        for (r in previewRunnables) {
            previewHandler.removeCallbacks(r)
        }
        previewRunnables.clear()
    }

    fun release() {
        released = true
        stopPreview()
        synchronized(lock) {
            voices.clear()
            lock.notifyAll()
        }
        audioThread = null
    }

    private fun enqueueVoice(wave: FloatArray, gain: Float) {
        synchronized(lock) {
            if (voices.size >= MAX_VOICES) voices.removeAt(0)
            voices.add(ActiveVoice(wave, 0, gain))
            ensureAudioThreadLocked()
            lock.notifyAll()
        }
    }

    private fun ensureAudioThreadLocked() {
        if (audioThread != null || released) return
        val thread = Thread({ runAudioLoop() }, "SkyAudioSynth").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY - 1
        }
        audioThread = thread
        thread.start()
    }

    private fun runAudioLoop() {
        var track: AudioTrack? = null
        val mixFloat = FloatArray(CHUNK_FRAMES)
        val outShort = ShortArray(CHUNK_FRAMES)
        var playingTrack = false

        try {
            val minBuf = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(CHUNK_FRAMES * 4)

            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            while (!released) {
                var hasVoices = false
                synchronized(lock) {
                    while (!released && voices.isEmpty()) {
                        if (playingTrack) {
                            try {
                                track.pause()
                                track.flush()
                            } catch (_: Throwable) { }
                            playingTrack = false
                        }
                        try {
                            lock.wait(1000L)
                        } catch (_: InterruptedException) {
                            return
                        }
                    }
                    if (!released && voices.isNotEmpty()) {
                        mixFloat.fill(0f)
                        var idx = 0
                        while (idx < voices.size) {
                            val v = voices[idx]
                            val wave = v.wave
                            val remaining = wave.size - v.cursor
                            val count = minOf(CHUNK_FRAMES, remaining)
                            val g = v.gain
                            val base = v.cursor
                            for (i in 0 until count) {
                                mixFloat[i] += wave[base + i] * g
                            }
                            v.cursor += count
                            if (v.cursor >= wave.size) {
                                voices.removeAt(idx)
                            } else {
                                idx++
                            }
                        }
                        hasVoices = true
                    }
                }

                if (hasVoices) {
                    if (!playingTrack) {
                        track.play()
                        playingTrack = true
                    }
                    for (i in 0 until CHUNK_FRAMES) {
                        val shaped = tanh((mixFloat[i] * 0.62f).toDouble()).toFloat()
                        outShort[i] = (shaped * 32000f).toInt().coerceIn(-32767, 32767).toShort()
                    }
                    track.write(outShort, 0, CHUNK_FRAMES)
                }
            }
        } catch (_: Throwable) {
            // Gracefully degrade on headless/muted/restricted audio environments
        } finally {
            try {
                track?.pause()
                track?.flush()
                track?.release()
            } catch (_: Throwable) { }
        }
    }

    private fun buildBank(inst: SkyInstrument, transposeSemitones: Int): Array<FloatArray> {
        return Array(15) { key ->
            val semitone = SKY_SEMITONES[key] + transposeSemitones
            val freq = 261.625565 * 2.0.pow(semitone / 12.0)
            when (inst) {
                SkyInstrument.PIANO -> synthesizePiano(freq)
                SkyInstrument.HARP -> synthesizeHarp(freq)
                SkyInstrument.KALIMBA -> synthesizeKalimba(freq)
                SkyInstrument.OFF -> FloatArray(0)
            }
        }
    }

    private fun synthesizePiano(freq: Double): FloatArray {
        val len = (SAMPLE_RATE * 1.25).toInt()
        val out = FloatArray(len)
        val twoPi = 2.0 * PI
        val attackSamples = (SAMPLE_RATE * 0.005).toInt().coerceAtLeast(1)
        val releaseStart = (len * 0.85).toInt()
        for (i in 0 until len) {
            val t = i.toDouble() / SAMPLE_RATE
            val attack = if (i < attackSamples) i.toDouble() / attackSamples else 1.0
            val env1 = exp(-t * 2.8)
            val env2 = exp(-t * 4.8)
            val env3 = exp(-t * 8.2)
            val tail = if (i > releaseStart) 1.0 - (i - releaseStart).toDouble() / (len - releaseStart) else 1.0
            val s = 0.62 * sin(twoPi * freq * t) * env1 +
                0.26 * sin(twoPi * freq * 2.0 * t) * env2 +
                0.10 * sin(twoPi * freq * 3.0 * t) * env3 +
                0.04 * sin(twoPi * freq * 4.0 * t) * exp(-t * 13.0)
            out[i] = (s * attack * tail).toFloat()
        }
        return out
    }

    private fun synthesizeHarp(freq: Double): FloatArray {
        val len = (SAMPLE_RATE * 1.45).toInt()
        val out = FloatArray(len)
        val twoPi = 2.0 * PI
        val attackSamples = (SAMPLE_RATE * 0.003).toInt().coerceAtLeast(1)
        val releaseStart = (len * 0.86).toInt()
        for (i in 0 until len) {
            val t = i.toDouble() / SAMPLE_RATE
            val attack = if (i < attackSamples) i.toDouble() / attackSamples else 1.0
            val tail = if (i > releaseStart) 1.0 - (i - releaseStart).toDouble() / (len - releaseStart) else 1.0
            // Subtle dual-string celestial shimmer
            val fund = 0.50 * (sin(twoPi * freq * t) + 0.45 * sin(twoPi * freq * 1.0028 * t)) * exp(-t * 2.1)
            val h2 = 0.24 * sin(twoPi * freq * 2.0 * t) * exp(-t * 3.8)
            val h3 = 0.14 * sin(twoPi * freq * 3.0 * t) * exp(-t * 6.5)
            val h5 = 0.05 * sin(twoPi * freq * 5.0 * t) * exp(-t * 11.0)
            out[i] = ((fund + h2 + h3 + h5) * attack * tail * 0.85).toFloat()
        }
        return out
    }

    private fun synthesizeKalimba(freq: Double): FloatArray {
        val len = (SAMPLE_RATE * 1.05).toInt()
        val out = FloatArray(len)
        val twoPi = 2.0 * PI
        val attackSamples = (SAMPLE_RATE * 0.002).toInt().coerceAtLeast(1)
        val releaseStart = (len * 0.82).toInt()
        for (i in 0 until len) {
            val t = i.toDouble() / SAMPLE_RATE
            val attack = if (i < attackSamples) i.toDouble() / attackSamples else 1.0
            val tail = if (i > releaseStart) 1.0 - (i - releaseStart).toDouble() / (len - releaseStart) else 1.0
            val body = 0.72 * sin(twoPi * freq * t) * exp(-t * 3.4)
            val warm2 = 0.14 * sin(twoPi * freq * 2.0 * t) * exp(-t * 7.5)
            // Signature metallic kalimba tine pluck transient
            val tine = 0.22 * sin(twoPi * freq * 2.92 * t) * exp(-t * 26.0)
            out[i] = ((body + warm2 + tine) * attack * tail).toFloat()
        }
        return out
    }

    private fun synthesizeClick(freq: Double): FloatArray {
        val len = (SAMPLE_RATE * 0.045).toInt()
        val out = FloatArray(len)
        val twoPi = 2.0 * PI
        for (i in 0 until len) {
            val t = i.toDouble() / SAMPLE_RATE
            val env = exp(-t * 85.0)
            out[i] = (0.75 * sin(twoPi * freq * t) * env).toFloat()
        }
        return out
    }
}
