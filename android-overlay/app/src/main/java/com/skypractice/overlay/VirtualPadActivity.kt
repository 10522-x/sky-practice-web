package com.skypractice.overlay

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.skypractice.overlay.overlay.KeyLabelMode
import com.skypractice.overlay.overlay.OverlaySkin
import com.skypractice.overlay.overlay.OverlayStyle
import com.skypractice.overlay.overlay.ScoreView
import com.skypractice.overlay.overlay.VisualMode
import com.skypractice.overlay.player.DifficultyMode
import com.skypractice.overlay.player.NoteEvent
import com.skypractice.overlay.player.PlaybackEngine
import com.skypractice.overlay.player.PlaybackFrame
import com.skypractice.overlay.player.PracticeSong
import com.skypractice.overlay.player.SkyAudioSynth
import com.skypractice.overlay.player.SkyInstrument
import com.skypractice.overlay.player.SongRepository
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Standalone offline 15-key playable Sky instrument pad with real SkyAudioSynth sound,
 * Approach/Waterfall visual cues, rhythmic score ribbon, and 0ms Wait-Mode ("弹对才走").
 */
@SuppressLint("SetTextI18n")
class VirtualPadActivity : Activity() {
    companion object {
        const val EXTRA_SONG_ID = "song_id"
        private const val PRELIGHT_MS = 750.0
    }

    private lateinit var repository: SongRepository
    private lateinit var audioSynth: SkyAudioSynth
    private lateinit var songs: List<PracticeSong>
    private lateinit var engine: PlaybackEngine
    private val preferences by lazy { getSharedPreferences("overlay_layout", MODE_PRIVATE) }

    private lateinit var rootLayout: LinearLayout
    private lateinit var scoreView: ScoreView
    private lateinit var padView: PlayablePadView
    private lateinit var songBtn: TextView
    private lateinit var playBtn: TextView
    private lateinit var waitModeBtn: TextView
    private lateinit var prelightBtn: TextView
    private lateinit var speedBtn: TextView
    private lateinit var difficultyBtn: TextView
    private lateinit var visualBtn: TextView
    private lateinit var instrumentBtn: TextView
    private lateinit var transposeBtn: TextView
    private lateinit var skinBtn: TextView
    private lateinit var statusLabel: TextView

    private var currentSong: PracticeSong? = null
    private var waitMode = true
    private var showPrelight = false
    private var visualMode = VisualMode.APPROACH
    private var skin = OverlaySkin.STARLIGHT
    private var labelMode = KeyLabelMode.SOLFEGE
    private var difficultyMode = DifficultyMode.FULL

    // Wait-mode tracking (0ms direct touch detection on the 15 keys!)
    private var nextWaitIndex = 0
    private var waitingEventIndex = -1
    private val satisfiedWaitKeys = mutableSetOf<Int>()
    private var comboCount = 0
    private var hitEventCount = 0

    private var tickerRunning = false
    private var lastFrameNanos = 0L

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!tickerRunning) return
            val deltaMs = if (lastFrameNanos == 0L) 0.0 else (frameTimeNanos - lastFrameNanos) / 1_000_000.0
            lastFrameNanos = frameTimeNanos

            stepPlayback(deltaMs.coerceAtMost(80.0))

            if (engine.playing) {
                Choreographer.getInstance().postFrameCallback(this)
            } else {
                tickerRunning = false
                lastFrameNanos = 0L
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = SongRepository(this)
        songs = repository.visibleSongs()
        showPrelight = preferences.getBoolean("show_prelight", false)
        audioSynth = SkyAudioSynth(initialInstrument = SkyInstrument.PIANO, initialTranspose = 0)

        val requestedId = intent.getStringExtra(EXTRA_SONG_ID)
        currentSong = songs.firstOrNull { it.id == requestedId } ?: songs.firstOrNull()
        engine = createEngine(currentSong?.events.orEmpty())

        setContentView(buildContent())
        syncSongUI()
        applyTheme()
        renderViews(engine.frame())
    }

    override fun onPause() {
        super.onPause()
        pausePlayback()
    }

    override fun onDestroy() {
        stopTicker()
        audioSynth.release()
        super.onDestroy()
    }

    private fun createEngine(events: List<NoteEvent>): PlaybackEngine {
        return PlaybackEngine(events, prelightMs = PRELIGHT_MS).apply {
            setDifficultyMode(this@VirtualPadActivity.difficultyMode)
            loopEnabled = true
        }
    }

    private fun buildContent(): View {
        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }

        // Top compact control bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topBar.addView(barChip("← 返回") { finish() }, chipParams(dp(60)))
        songBtn = barChip("选择曲目", bold = true) { openSongPickerDialog() }
        topBar.addView(songBtn, LinearLayout.LayoutParams(0, dp(36), 1.4f).apply { marginEnd = dp(5) })

        topBar.addView(barChip("−2s") {
            engine.seekBy(-2000.0)
            resyncWaitCursor()
            renderViews(engine.frame())
        }, chipParams(dp(42)))

        playBtn = barChip("▶ 练琴", accent = true, bold = true) { togglePlayback() }
        topBar.addView(playBtn, chipParams(dp(66)))

        waitModeBtn = barChip("弹对才走:开") {
            waitMode = !waitMode
            waitingEventIndex = -1
            satisfiedWaitKeys.clear()
            resyncWaitCursor()
            applyTheme()
            renderViews(engine.frame())
        }
        topBar.addView(waitModeBtn, chipParams(dp(78)))

        prelightBtn = barChip("黄色预告:关") {
            showPrelight = !showPrelight
            preferences.edit().putBoolean("show_prelight", showPrelight).apply()
            applyTheme()
            renderViews(engine.frame())
        }
        topBar.addView(prelightBtn, chipParams(dp(74)))

        speedBtn = barChip("1.0x") {
            val presets = listOf(0.5, 0.75, 1.0, 1.25, 1.5, 0.25)
            val idx = presets.indexOfFirst { kotlin.math.abs(it - engine.speed) < 0.04 }
            engine.setSpeed(presets[(idx + 1) % presets.size])
            speedBtn.text = String.format(Locale.US, "%.2gx", engine.speed)
            renderViews(engine.frame())
        }
        topBar.addView(speedBtn, chipParams(dp(48)))

        difficultyBtn = barChip(difficultyMode.label) {
            val modes = DifficultyMode.values()
            difficultyMode = modes[(modes.indexOf(difficultyMode) + 1) % modes.size]
            engine.setDifficultyMode(difficultyMode)
            resyncWaitCursor()
            scoreView.setSong(engine.events, currentSong?.title ?: "自由弹奏")
            difficultyBtn.text = difficultyMode.label
            renderViews(engine.frame())
        }
        topBar.addView(difficultyBtn, chipParams(dp(46)))

        visualBtn = barChip(visualMode.shortLabel) {
            visualMode = if (visualMode == VisualMode.APPROACH) VisualMode.WATERFALL else VisualMode.APPROACH
            visualBtn.text = visualMode.shortLabel
            padView.setStyle(visualMode, skin, labelMode, showPrelight)
            renderViews(engine.frame())
        }
        topBar.addView(visualBtn, chipParams(dp(46)))

        instrumentBtn = barChip(audioSynth.instrument.shortLabel) {
            val next = audioSynth.cycleInstrument(includeOff = false)
            instrumentBtn.text = next.shortLabel
        }
        topBar.addView(instrumentBtn, chipParams(dp(50)))

        transposeBtn = barChip("C调") {
            val next = (audioSynth.transpose + 1) % 12
            audioSynth.setTranspose(next)
            transposeBtn.text = "${SkyAudioSynth.KEY_NAMES[next]}调"
        }
        topBar.addView(transposeBtn, chipParams(dp(44)))

        skinBtn = barChip(skin.shortLabel) {
            skin = if (skin == OverlaySkin.STARLIGHT) OverlaySkin.DUSK else OverlaySkin.STARLIGHT
            skinBtn.text = skin.shortLabel
            applyTheme()
            renderViews(engine.frame())
        }
        topBar.addView(skinBtn, LinearLayout.LayoutParams(dp(44), dp(36)))

        rootLayout.addView(topBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)))

        // Middle rhythmic score ribbon + live combo status
        val ribbonRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        scoreView = ScoreView(
            this,
            engine.events,
            onMove = { _, _, _ -> },
            onResize = { _, _, _ -> },
            onClose = {}
        ).apply {
            setEditing(false)
        }
        ribbonRow.addView(scoreView, LinearLayout.LayoutParams(0, dp(74), 1f).apply { marginEnd = dp(8) })

        statusLabel = TextView(this).apply {
            text = "自由弹奏\n连击 0"
            textSize = 12f
            gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        ribbonRow.addView(statusLabel, LinearLayout.LayoutParams(dp(106), dp(74)))
        rootLayout.addView(
            ribbonRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(76)).apply {
                topMargin = dp(6)
                bottomMargin = dp(6)
            }
        )

        // Main playable 3×5 multi-touch instrument pad
        padView = PlayablePadView(this) { pressedKey -> onUserPressedKey(pressedKey) }
        rootLayout.addView(padView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        return rootLayout
    }

    private fun togglePlayback() {
        if (engine.playing) {
            pausePlayback()
        } else {
            if (engine.events.isEmpty()) return
            if (engine.positionMs >= engine.durationMs - 100.0) {
                engine.seekTo(0.0)
                comboCount = 0
                hitEventCount = 0
            }
            engine.toggle()
            resyncWaitCursor()
            playBtn.text = "Ⅱ 暂停"
            startTicker()
            renderViews(engine.frame())
        }
    }

    private fun pausePlayback() {
        engine.pause()
        waitingEventIndex = -1
        satisfiedWaitKeys.clear()
        stopTicker()
        if (::playBtn.isInitialized) playBtn.text = "▶ 练琴"
        if (::padView.isInitialized) renderViews(engine.frame())
    }

    private fun startTicker() {
        if (tickerRunning) return
        tickerRunning = true
        lastFrameNanos = 0L
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stopTicker() {
        if (!tickerRunning) return
        tickerRunning = false
        lastFrameNanos = 0L
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    private fun resyncWaitCursor() {
        val list = engine.events
        var idx = 0
        while (idx < list.size && list[idx].timeMs < engine.positionMs - 1.0) {
            idx++
        }
        nextWaitIndex = idx
        waitingEventIndex = -1
        satisfiedWaitKeys.clear()
    }

    private fun stepPlayback(deltaMs: Double) {
        if (!engine.playing) return
        val list = engine.events

        if (waitMode && list.isNotEmpty()) {
            // If currently holding on a note waiting for the player to press it, don't advance clock!
            if (waitingEventIndex in list.indices) {
                renderViews(engine.frame())
                return
            }

            if (nextWaitIndex in list.indices) {
                val target = list[nextWaitIndex]
                val projectedPos = engine.positionMs + deltaMs * engine.speed
                if (projectedPos >= target.timeMs) {
                    engine.seekTo(target.timeMs)
                    waitingEventIndex = nextWaitIndex
                    satisfiedWaitKeys.clear()
                    renderViews(engine.frame())
                    return
                }
            }
        }

        val prevPos = engine.positionMs
        val frame = engine.advance(deltaMs)
        // Wrap detection for loop
        if (frame.positionMs < prevPos - 200.0) {
            resyncWaitCursor()
        }
        // In non-wait-mode, play synthesized guide notes automatically!
        if (!waitMode && frame.triggeredKeys.isNotEmpty()) {
            audioSynth.playKeys(frame.triggeredKeys)
        }
        renderViews(frame)
    }

    private fun onUserPressedKey(key: Int) {
        // 0ms immediate audio feedback!
        audioSynth.playKey(key)

        if (waitMode && engine.playing && waitingEventIndex in engine.events.indices) {
            val target = engine.events[waitingEventIndex]
            if (key in target.keys) {
                satisfiedWaitKeys.add(key)
                if (target.keys.all { it in satisfiedWaitKeys }) {
                    // All chord keys matched! Instant 0ms advance!
                    comboCount++
                    hitEventCount++
                    padView.triggerSuccessBurst(target.keys)
                    nextWaitIndex = waitingEventIndex + 1
                    waitingEventIndex = -1
                    satisfiedWaitKeys.clear()
                    // Nudge slightly past current timestamp so next frame glides smoothly forward
                    engine.seekTo(target.timeMs + 1.0)
                    renderViews(engine.frame())
                } else {
                    renderViews(engine.frame())
                }
            } else {
                // Wrong key gently resets combo while keeping the target lit
                comboCount = 0
                renderViews(engine.frame())
            }
        } else {
            renderViews(engine.frame())
        }
    }

    private fun renderViews(frame: PlaybackFrame) {
        val waitingKeys = if (waitMode && engine.playing && waitingEventIndex in engine.events.indices) {
            engine.events[waitingEventIndex].keys - satisfiedWaitKeys
        } else {
            emptySet()
        }
        val waterfall = if (visualMode == VisualMode.WATERFALL) {
            engine.eventsInWindow(frame.positionMs - 250.0, frame.positionMs + 1400.0)
        } else {
            emptyList()
        }
        scoreView.render(frame)
        val padFrame = if (showPrelight) {
            frame
        } else {
            frame.copy(upcomingKeys = emptySet(), upcomingWithProgress = emptyMap())
        }
        padView.render(padFrame, waterfall, waitingKeys)

        val total = max(1, engine.events.size)
        val pct = ((hitEventCount * 100) / total).coerceIn(0, 100)
        statusLabel.text = when {
            waitingKeys.isNotEmpty() -> {
                val hint = waitingKeys.sorted().joinToString(" ") { OverlayStyle.keyLabel(it, KeyLabelMode.SOLFEGE) }
                "等待按下\n$hint\n连击 $comboCount"
            }
            engine.playing -> "练习中 $pct%\n连击 $comboCount"
            else -> "自由弹奏\n点 ▶ 开始跟练"
        }
    }

    private fun syncSongUI() {
        val title = currentSong?.title ?: "暂无曲目"
        songBtn.text = "♪ $title"
        scoreView.setSong(engine.events, title)
    }

    private fun selectSong(song: PracticeSong) {
        pausePlayback()
        currentSong = song
        comboCount = 0
        hitEventCount = 0
        engine = createEngine(song.events)
        resyncWaitCursor()
        syncSongUI()
        renderViews(engine.frame())
    }

    private fun openSongPickerDialog() {
        pausePlayback()
        songs = repository.visibleSongs().sortedByDescending { it.imported }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        var dialog: AlertDialog? = null
        songs.forEach { song ->
            val badge = if (song.imported) "【我的】" else if (song.isSingleNoteOnly) "单键" else "和弦"
            val row = TextView(this).apply {
                text = "$badge ${song.title}\n${song.difficultyLabel} · ${song.events.size} 音符 · ${song.attribution}"
                textSize = 13.5f
                setPadding(dp(12), dp(9), dp(12), dp(9))
                setTextColor(if (song.id == currentSong?.id) Color.rgb(15, 118, 110) else Color.rgb(28, 42, 46))
                setBackgroundColor(if (song.id == currentSong?.id) Color.rgb(222, 246, 242) else Color.rgb(245, 247, 246))
                setOnClickListener {
                    selectSong(song)
                    dialog?.dismiss()
                }
            }
            container.addView(
                row,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(5)
                }
            )
        }
        dialog = AlertDialog.Builder(this)
            .setTitle("选择练习曲目 (${songs.size})")
            .setView(ScrollView(this).apply { addView(container) })
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun applyTheme() {
        val p = OverlayStyle.palette(skin)
        rootLayout.setBackgroundColor(Color.rgb(Color.red(p.panelBg), Color.green(p.panelBg), Color.blue(p.panelBg)))
        scoreView.setStyle(skin, labelMode)
        padView.setStyle(visualMode, skin, labelMode, showPrelight)
        waitModeBtn.text = if (waitMode) "弹对才走:开" else "弹对才走:关"
        waitModeBtn.setTextColor(if (waitMode) Color.rgb(16, 24, 30) else p.textPrimary)
        waitModeBtn.background = rounded(if (waitMode) p.primaryAccent else p.panelSurface, 8f)
        prelightBtn.text = if (showPrelight) "黄色预告:开" else "黄色预告:关"
        prelightBtn.setTextColor(if (showPrelight) Color.rgb(16, 24, 30) else p.textPrimary)
        prelightBtn.background = rounded(if (showPrelight) p.ringColor else p.panelSurface, 8f)
        statusLabel.setTextColor(p.textPrimary)
        statusLabel.background = rounded(p.panelSurface, 10f, p.panelBorder)
    }

    private fun barChip(
        label: String,
        accent: Boolean = false,
        bold: Boolean = false,
        onClick: () -> Unit
    ) = TextView(this).apply {
        val p = OverlayStyle.palette(skin)
        text = label
        textSize = 11.5f
        maxLines = 1
        gravity = Gravity.CENTER
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setTextColor(if (accent) Color.rgb(16, 24, 30) else p.textPrimary)
        background = rounded(if (accent) p.primaryAccent else p.panelSurface, 8f)
        setOnClickListener { onClick() }
    }

    private fun chipParams(widthPx: Int) = LinearLayout.LayoutParams(widthPx, dp(36)).apply { marginEnd = dp(4) }

    private fun rounded(fill: Int, radiusDp: Float, stroke: Int? = null) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(fill)
        cornerRadius = dp(radiusDp.toInt()).toFloat()
        stroke?.let { setStroke(dp(1), it) }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

/**
 * Multi-touch playable 3×5 Sky instrument pad canvas with live Approach Rings, Waterfall,
 * tactile press glow, and Wait-Mode pulsing target cues.
 */
@SuppressLint("ViewConstructor")
private class PlayablePadView(
    context: Context,
    private val onKeyDown: (Int) -> Unit
) : View(context) {
    private val cells = Array(15) { RectF() }
    private val tempRect = RectF()
    private val activePointers = mutableMapOf<Int, Int>() // pointerId -> keyIndex
    private val pressedAtMs = LongArray(15) { 0L }
    private val successAtMs = LongArray(15) { 0L }

    private var frame: PlaybackFrame? = null
    private var waterfallEvents: List<NoteEvent> = emptyList()
    private var waitingKeys: Set<Int> = emptySet()
    private var visualMode = VisualMode.APPROACH
    private var skin = OverlaySkin.STARLIGHT
    private var labelMode = KeyLabelMode.SOLFEGE
    private var showPrelight = false

    private val cellBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val cellBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(3f)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = dp(18f)
        isFakeBoldText = true
    }
    private val subLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = dp(10.5f)
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (w <= 0 || h <= 0) return
        val padX = dp(12f)
        val padY = dp(8f)
        val usableW = w - padX * 2f
        val usableH = h - padY * 2f
        val gapX = max(dp(8f), usableW * 0.024f)
        val gapY = max(dp(8f), usableH * 0.045f)
        val cellW = (usableW - gapX * 4f) / 5f
        val cellH = (usableH - gapY * 2f) / 3f
        for (row in 0 until 3) {
            for (col in 0 until 5) {
                val left = padX + col * (cellW + gapX)
                val top = padY + row * (cellH + gapY)
                cells[row * 5 + col].set(left, top, left + cellW, top + cellH)
            }
        }
    }

    fun setStyle(
        visualMode: VisualMode,
        skin: OverlaySkin,
        labelMode: KeyLabelMode,
        showPrelight: Boolean = this.showPrelight
    ) {
        this.visualMode = visualMode
        this.skin = skin
        this.labelMode = labelMode
        this.showPrelight = showPrelight
        invalidate()
    }

    fun render(frame: PlaybackFrame, waterfallEvents: List<NoteEvent>, waitingKeys: Set<Int>) {
        this.frame = frame
        this.waterfallEvents = waterfallEvents
        this.waitingKeys = waitingKeys
        invalidate()
    }

    fun triggerSuccessBurst(keys: Set<Int>) {
        val now = SystemClock.uptimeMillis()
        for (k in keys) if (k in 0..14) successAtMs[k] = now
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val p = OverlayStyle.palette(skin)
        val now = SystemClock.uptimeMillis()
        val heldKeys = activePointers.values.toSet()
        val f = frame
        val activeKeys = f?.activeKeys.orEmpty()
        val upcomingMap = f?.upcomingWithProgress.orEmpty()
        val corner = dp(14f)

        // 1. Base 15 playable glass tiles (pure active cyan highlight; tap what lights up!)
        val activeColor = p.primaryAccent
        for (i in 0 until 15) {
            val cell = cells[i]
            val isHeld = i in heldKeys
            val isWaiting = i in waitingKeys
            val isActive = i in activeKeys

            val fillColor = when {
                isHeld -> OverlayStyle.withAlpha(activeColor, 235)
                isWaiting -> OverlayStyle.withAlpha(activeColor, 195)
                isActive -> OverlayStyle.withAlpha(activeColor, 155)
                else -> OverlayStyle.withAlpha(p.panelSurface, 215)
            }
            cellBgPaint.color = fillColor
            canvas.drawRoundRect(cell, corner, corner, cellBgPaint)

            cellBorderPaint.color = when {
                isHeld -> Color.WHITE
                isWaiting -> activeColor
                isActive -> activeColor
                else -> OverlayStyle.withAlpha(p.textPrimary, 55)
            }
            cellBorderPaint.strokeWidth = if (isHeld || isWaiting || isActive) dp(3f) else dp(1.5f)
            canvas.drawRoundRect(cell, corner, corner, cellBorderPaint)

            val mainLabel = OverlayStyle.keyLabel(i, if (labelMode == KeyLabelMode.MINIMAL) KeyLabelMode.SOLFEGE else labelMode)
            labelPaint.color = if (isHeld || isWaiting || isActive) Color.rgb(16, 22, 28) else p.textPrimary
            val baseline = cell.centerY() - (labelPaint.ascent() + labelPaint.descent()) / 2f - dp(4f)
            canvas.drawText(mainLabel, cell.centerX(), baseline, labelPaint)

            val gridCode = "${'A' + (i / 5)}${(i % 5) + 1}"
            subLabelPaint.color = if (isHeld || isWaiting || isActive) Color.argb(180, 16, 22, 28) else p.textMuted
            canvas.drawText(gridCode, cell.centerX(), cell.bottom - dp(8f), subLabelPaint)

            // Waiting pulse ring (uses active cyan accent)
            if (isWaiting) {
                val pulse = 0.5f + 0.5f * kotlin.math.sin((now % 700L) / 700.0 * Math.PI * 2.0).toFloat()
                val r = min(cell.width(), cell.height()) * (0.44f + 0.14f * pulse)
                ringPaint.color = OverlayStyle.withAlpha(activeColor, (150 + 95 * pulse).toInt())
                ringPaint.strokeWidth = dp(3.5f)
                canvas.drawCircle(cell.centerX(), cell.centerY(), r, ringPaint)
            }

            // Success / press ripple
            val burstStart = max(pressedAtMs[i], successAtMs[i])
            if (burstStart > 0L) {
                val elapsed = now - burstStart
                if (elapsed in 0..240L) {
                    val t = elapsed / 240f
                    val r = min(cell.width(), cell.height()) * (0.42f + 0.45f * t)
                    ringPaint.color = OverlayStyle.withAlpha(activeColor, ((1f - t) * 210f).toInt())
                    ringPaint.strokeWidth = dp(2.5f)
                    canvas.drawCircle(cell.centerX(), cell.centerY(), r, ringPaint)
                    postInvalidateOnAnimation()
                }
            }
        }

        // 2. Approach rings (ONLY when showPrelight is ON) OR Waterfall overlay
        if (f != null) {
            if (visualMode == VisualMode.APPROACH) {
                if (showPrelight) {
                    val prelightColor = p.ringColor
                    for ((key, progress) in upcomingMap) {
                        if (key !in 0..14 || key in waitingKeys || key in activeKeys) continue
                        val cell = cells[key]
                        val baseR = min(cell.width(), cell.height()) * 0.45f
                        val r = baseR * (1.60f - 0.64f * progress)
                        val alpha = (95 + progress * 150).toInt().coerceIn(0, 245)
                        ringPaint.color = OverlayStyle.withAlpha(prelightColor, alpha)
                        ringPaint.strokeWidth = dp(2.5f)
                        canvas.drawRoundRect(cell, corner, corner, ringPaint)
                        ringPaint.strokeWidth = dp(2.2f + progress * 2.0f)
                        canvas.drawCircle(cell.centerX(), cell.centerY(), r, ringPaint)
                    }
                }
            } else if (waterfallEvents.isNotEmpty()) {
                val lookahead = 1400.0
                for (ev in waterfallEvents) {
                    val rem = ev.timeMs - f.positionMs
                    if (rem < -ev.durationMs || rem > lookahead) continue
                    val progress = (1.0 - rem / lookahead).toFloat().coerceIn(0f, 1f)
                    for (key in ev.keys) {
                        if (key !in 0..14) continue
                        val cell = cells[key]
                        val rowColor = p.rowColors[key / 5]
                        val travel = max(dp(36f), cell.centerY())
                        val bottomY = travel * progress
                        val barH = dp(16f)
                        tempRect.set(cell.left + cell.width() * 0.16f, (bottomY - barH).coerceAtLeast(0f), cell.right - cell.width() * 0.16f, bottomY)
                        barPaint.color = OverlayStyle.withAlpha(rowColor, (90 + progress * 140).toInt())
                        canvas.drawRoundRect(tempRect, dp(6f), dp(6f), barPaint)
                    }
                }
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val now = SystemClock.uptimeMillis()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = event.actionIndex
                val pid = event.getPointerId(idx)
                val key = findKeyAt(event.getX(idx), event.getY(idx))
                if (key in 0..14) {
                    activePointers[pid] = key
                    pressedAtMs[key] = now
                    onKeyDown(key)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                var changed = false
                for (i in 0 until event.pointerCount) {
                    val pid = event.getPointerId(i)
                    val newKey = findKeyAt(event.getX(i), event.getY(i))
                    val oldKey = activePointers[pid]
                    if (newKey != oldKey) {
                        if (newKey in 0..14) {
                            activePointers[pid] = newKey
                            pressedAtMs[newKey] = now
                            onKeyDown(newKey)
                        } else {
                            activePointers.remove(pid)
                        }
                        changed = true
                    }
                }
                if (changed) invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val pid = event.getPointerId(event.actionIndex)
                activePointers.remove(pid)
                invalidate()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                activePointers.clear()
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun findKeyAt(x: Float, y: Float): Int {
        for (i in cells.indices) {
            if (cells[i].contains(x, y)) return i
        }
        return -1
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}
