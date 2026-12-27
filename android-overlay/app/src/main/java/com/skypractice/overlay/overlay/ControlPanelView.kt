package com.skypractice.overlay.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.skypractice.overlay.player.DifficultyMode
import com.skypractice.overlay.player.PlaybackFrame
import com.skypractice.overlay.player.SkyAudioSynth
import com.skypractice.overlay.player.SkyInstrument
import java.util.Locale
import kotlin.math.abs

data class ControlPanelCallbacks(
    val onOpenSongPicker: () -> Unit,
    val onTogglePlay: () -> Unit,
    val onSeek: (Double) -> Unit,
    val onSeekTo: (Double) -> Unit,
    val onSpeed: (Double) -> Unit,
    val onResetSpeed: () -> Unit,
    val onSetLoopA: () -> Unit,
    val onSetLoopB: () -> Unit,
    val onClearLoop: () -> Unit,
    val onCycleDifficulty: () -> Unit,
    val onCycleVisualMode: () -> Unit,
    val onCycleInstrument: () -> Unit,
    val onCycleTranspose: () -> Unit,
    val onCycleSkin: () -> Unit,
    val onCycleLabelMode: () -> Unit,
    val onToggleCountdown: () -> Unit,
    val onTogglePrelight: () -> Unit,
    val onToggleCalibration: () -> Unit,
    val onToggleScore: () -> Unit,
    val onStop: () -> Unit,
    val onDrag: (Float, Float, Boolean) -> Unit,
    val onPanelGeometryChanged: (locked: Boolean, drawerOpen: Boolean, editorExpanded: Boolean) -> Unit,
    val onSizeChanged: () -> Unit
)

@SuppressLint("ViewConstructor", "SetTextI18n", "ClickableViewAccessibility")
class ControlPanelView(
    context: Context,
    private val compact: Boolean,
    private val cb: ControlPanelCallbacks
) : LinearLayout(context) {
    private val idleHandler = Handler(Looper.getMainLooper())
    private val dimRunnable = Runnable {
        if (locked && !drawerOpen && lastPlaying) {
            animate().alpha(0.55f).setDuration(260L).start()
        }
    }

    // Locked-mode clean 3-button pill + slim progress bar + inline quick drawer
    private val lockedContainer: LinearLayout
    private val pillPlayBtn: TextView
    private val pillGearBtn: TextView
    private val pillProgressBar: SeekBar
    private val quickDrawer: LinearLayout
    private val drawerSongBtn: TextView
    private val drawerSpeedLabel: TextView
    private val drawerLoopABtn: TextView
    private val drawerLoopBBtn: TextView
    private val drawerLoopClearBtn: TextView
    private val drawerScoreBtn: TextView
    private val drawerCountdownBtn: TextView
    private val drawerDifficultyBtn: TextView
    private val drawerVisualBtn: TextView
    private val drawerAudioBtn: TextView
    private val drawerTransposeBtn: TextView
    private val drawerSkinBtn: TextView
    private val drawerLabelBtn: TextView
    private val drawerPrelightBtn: TextView

    // Calibration / edit mode container
    private val editorContainer: LinearLayout
    private val editorSongBtn: TextView
    private val editorExpandBtn: TextView
    private val editorDetails: LinearLayout
    private val editorProgressBar: SeekBar
    private val editorTimeLabel: TextView
    private val editorPlayBtn: TextView
    private val editorSpeedLabel: TextView
    private val editorPrelightBtn: TextView
    private val editorScoreBtn: TextView

    private var locked = false
    private var drawerOpen = false
    private var editorExpanded = true
    private var lastPlaying = false
    private var scrubbing = false
    private var currentDurationMs = 1.0
    private var currentSkin = OverlaySkin.STARLIGHT

    private var downRawX = 0f
    private var downRawY = 0f
    private var dragStarted = false

    init {
        orientation = VERTICAL
        setPadding(dp(8), dp(6), dp(8), dp(7))
        elevation = dp(10).toFloat()

        // ===== LOCKED MODE: Ultra-clean 3-button pill [▶/⏸] [-2s] [⚙] + slim bar + inline drawer =====
        lockedContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            visibility = View.GONE
        }

        val pillRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        pillPlayBtn = pillButton("▶", accent = true) { wakeAndRun(cb.onTogglePlay) }
        val pillBackBtn = pillButton("−2s") { wakeAndRun { cb.onSeek(-2000.0) } }
        pillGearBtn = pillButton("⚙") { wakeAndRun { setDrawerOpen(!drawerOpen) } }

        installDragOrClick(pillPlayBtn)
        installDragOrClick(pillBackBtn)
        installDragOrClick(pillGearBtn)

        pillRow.addView(pillPlayBtn, LayoutParams(0, dp(36), 1.15f).apply { marginEnd = dp(4) })
        pillRow.addView(pillBackBtn, LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(4) })
        pillRow.addView(pillGearBtn, LayoutParams(0, dp(36), 0.95f))
        lockedContainer.addView(pillRow, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38)))

        pillProgressBar = createProgressBar()
        lockedContainer.addView(pillProgressBar, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(18)))

        // Inline locked-mode quick drawer (never breaks touch pass-through!)
        quickDrawer = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(0, dp(6), 0, dp(2))
            visibility = View.GONE
        }

        val dRow1 = rowLayout()
        drawerSongBtn = chipButton("选择曲目", bold = true) { wakeAndRun(cb.onOpenSongPicker) }
        installDragOrClick(drawerSongBtn)
        dRow1.addView(drawerSongBtn, LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(4) })
        dRow1.addView(chipButton("✎校准") { wakeAndRun(cb.onToggleCalibration) }, LayoutParams(dp(50), dp(34)).apply { marginEnd = dp(4) })
        dRow1.addView(chipButton("×", danger = true) { cb.onStop() }, LayoutParams(dp(34), dp(34)))
        quickDrawer.addView(dRow1, rowParams())

        val dRow2 = rowLayout()
        dRow2.addView(chipButton("−") { wakeAndRun { cb.onSpeed(-0.05) } }, LayoutParams(dp(34), dp(32)).apply { marginEnd = dp(3) })
        drawerSpeedLabel = chipButton("1.00x", bold = true) { wakeAndRun(cb.onResetSpeed) }
        dRow2.addView(drawerSpeedLabel, LayoutParams(0, dp(32), 1f).apply { marginEnd = dp(3) })
        dRow2.addView(chipButton("+") { wakeAndRun { cb.onSpeed(0.05) } }, LayoutParams(dp(34), dp(32)).apply { marginEnd = dp(4) })
        dRow2.addView(chipButton("+2s") { wakeAndRun { cb.onSeek(2000.0) } }, LayoutParams(dp(42), dp(32)).apply { marginEnd = dp(4) })
        drawerCountdownBtn = chipButton("倒数关") { wakeAndRun(cb.onToggleCountdown) }
        dRow2.addView(drawerCountdownBtn, LayoutParams(dp(52), dp(32)))
        quickDrawer.addView(dRow2, rowParams())

        val dRow3 = rowLayout()
        drawerLoopABtn = chipButton("设A") { wakeAndRun(cb.onSetLoopA) }
        drawerLoopBBtn = chipButton("设B") { wakeAndRun(cb.onSetLoopB) }
        drawerLoopClearBtn = chipButton("清AB") { wakeAndRun(cb.onClearLoop) }
        drawerScoreBtn = chipButton("简谱开") { wakeAndRun(cb.onToggleScore) }
        dRow3.addView(drawerLoopABtn, LayoutParams(0, dp(32), 1f).apply { marginEnd = dp(3) })
        dRow3.addView(drawerLoopBBtn, LayoutParams(0, dp(32), 1f).apply { marginEnd = dp(3) })
        dRow3.addView(drawerLoopClearBtn, LayoutParams(0, dp(32), 1f).apply { marginEnd = dp(4) })
        dRow3.addView(drawerScoreBtn, LayoutParams(0, dp(32), 1.25f))
        quickDrawer.addView(dRow3, rowParams())

        val dRow4 = rowLayout()
        drawerDifficultyBtn = chipButton("原谱") { wakeAndRun(cb.onCycleDifficulty) }
        drawerVisualBtn = chipButton("缩圈") { wakeAndRun(cb.onCycleVisualMode) }
        drawerAudioBtn = chipButton("静音") { wakeAndRun(cb.onCycleInstrument) }
        dRow4.addView(drawerDifficultyBtn, LayoutParams(0, dp(32), 1f).apply { marginEnd = dp(3) })
        dRow4.addView(drawerVisualBtn, LayoutParams(0, dp(32), 1f).apply { marginEnd = dp(3) })
        dRow4.addView(drawerAudioBtn, LayoutParams(0, dp(32), 1.1f))
        quickDrawer.addView(dRow4, rowParams())

        val dRow5 = rowLayout()
        drawerSkinBtn = chipButton("星光") { wakeAndRun(cb.onCycleSkin) }
        drawerLabelBtn = chipButton("简谱字") { wakeAndRun(cb.onCycleLabelMode) }
        drawerTransposeBtn = chipButton("C调") { wakeAndRun(cb.onCycleTranspose) }
        dRow5.addView(drawerSkinBtn, LayoutParams(0, dp(32), 1f).apply { marginEnd = dp(3) })
        dRow5.addView(drawerLabelBtn, LayoutParams(0, dp(32), 1f).apply { marginEnd = dp(3) })
        dRow5.addView(drawerTransposeBtn, LayoutParams(0, dp(32), 0.9f))
        quickDrawer.addView(dRow5, rowParams())

        val dRow6 = rowLayout()
        drawerPrelightBtn = chipButton("黄色预告: 关") { wakeAndRun(cb.onTogglePrelight) }
        dRow6.addView(drawerPrelightBtn, LayoutParams(0, dp(32), 1f))
        quickDrawer.addView(dRow6, rowParams(bottomMarginDp = 0))

        lockedContainer.addView(quickDrawer, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(lockedContainer, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // ===== CALIBRATION / EDIT MODE PANEL =====
        editorContainer = LinearLayout(context).apply { orientation = VERTICAL }

        val headerRow = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        editorSongBtn = TextView(context).apply {
            text = "曲目"
            textSize = if (compact) 12.5f else 13.5f
            maxLines = 1
            gravity = Gravity.CENTER_VERTICAL
            setTypeface(typeface, Typeface.BOLD)
            setOnClickListener { cb.onOpenSongPicker() }
        }
        installDragOrClick(editorSongBtn)
        headerRow.addView(editorSongBtn, LayoutParams(0, dp(38), 1f))
        editorExpandBtn = chipButton("⌃") { setEditorExpanded(!editorExpanded) }
        headerRow.addView(editorExpandBtn, LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(4) })
        headerRow.addView(chipButton("×", danger = true) { cb.onStop() }, LayoutParams(dp(34), dp(34)))
        editorContainer.addView(headerRow, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)))

        editorDetails = LinearLayout(context).apply { orientation = VERTICAL; setPadding(0, dp(3), 0, 0) }
        val progRow = rowLayout()
        editorProgressBar = createProgressBar()
        progRow.addView(editorProgressBar, LayoutParams(0, dp(28), 1f))
        editorTimeLabel = TextView(context).apply {
            text = "00:00 / 00:00"
            textSize = 10f
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
        }
        progRow.addView(editorTimeLabel, LayoutParams(dp(if (compact) 76 else 86), dp(28)))
        editorDetails.addView(progRow, rowParams())

        val transportRow = rowLayout()
        transportRow.addView(chipButton("−2s") { cb.onSeek(-2000.0) }, LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(4) })
        editorPlayBtn = chipButton("▶", accent = true, bold = true) { cb.onTogglePlay() }
        transportRow.addView(editorPlayBtn, LayoutParams(0, dp(36), 1.3f).apply { marginEnd = dp(4) })
        transportRow.addView(chipButton("+2s") { cb.onSeek(2000.0) }, LayoutParams(0, dp(36), 1f))
        editorDetails.addView(transportRow, rowParams())

        val speedRow = rowLayout()
        speedRow.addView(chipButton("−") { cb.onSpeed(-0.05) }, LayoutParams(dp(36), dp(32)).apply { marginEnd = dp(3) })
        editorSpeedLabel = chipButton("1.00x", bold = true) { cb.onResetSpeed() }
        speedRow.addView(editorSpeedLabel, LayoutParams(0, dp(32), 0.95f).apply { marginEnd = dp(3) })
        speedRow.addView(chipButton("+") { cb.onSpeed(0.05) }, LayoutParams(dp(36), dp(32)).apply { marginEnd = dp(4) })
        editorPrelightBtn = chipButton("黄色预告:关") { cb.onTogglePrelight() }
        speedRow.addView(editorPrelightBtn, LayoutParams(0, dp(32), 1.35f))
        editorDetails.addView(speedRow, rowParams())

        val lockRow = rowLayout()
        val lockBtn = chipButton("✓ 锁定并练琴", accent = true, bold = true) { cb.onToggleCalibration() }
        lockRow.addView(lockBtn, LayoutParams(0, dp(38), 1.5f).apply { marginEnd = dp(4) })
        editorScoreBtn = chipButton("隐藏简谱") { cb.onToggleScore() }
        lockRow.addView(editorScoreBtn, LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(4) })
        lockRow.addView(chipButton("大小") { cb.onSizeChanged() }, LayoutParams(dp(44), dp(38)))
        editorDetails.addView(lockRow, rowParams(bottomMarginDp = 0))

        editorContainer.addView(editorDetails, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(editorContainer, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        applyTheme()
    }

    fun render(frame: PlaybackFrame, calibrating: Boolean) {
        val playSymbol = if (frame.playing) "Ⅱ" else "▶"
        pillPlayBtn.text = playSymbol
        editorPlayBtn.text = playSymbol
        val speedText = String.format(Locale.US, "%.2fx", frame.speed)
        drawerSpeedLabel.text = speedText
        editorSpeedLabel.text = speedText
        editorTimeLabel.text = "${formatTime(frame.positionMs)} / ${formatTime(frame.durationMs)}"
        currentDurationMs = frame.durationMs

        val hasA = frame.loopStartMs != null
        val hasB = frame.loopEndMs != null
        val p = OverlayStyle.palette(currentSkin)
        drawerLoopABtn.text = if (hasA) "A:${formatShortSec(frame.loopStartMs!!)}" else "设A"
        drawerLoopBBtn.text = if (hasB) "B:${formatShortSec(frame.loopEndMs!!)}" else "设B"
        styleChip(drawerLoopABtn, active = hasA, palette = p)
        styleChip(drawerLoopBBtn, active = hasB, palette = p)
        drawerDifficultyBtn.text = frame.difficultyMode.label

        if (!scrubbing) {
            val progress = ((frame.positionMs / frame.durationMs) * pillProgressBar.max).toInt().coerceIn(0, pillProgressBar.max)
            pillProgressBar.progress = progress
            editorProgressBar.progress = progress
        }

        if (lastPlaying != frame.playing) {
            lastPlaying = frame.playing
            if (frame.playing && locked && !drawerOpen) {
                scheduleIdleDim()
            } else {
                cancelIdleDim()
            }
        }
    }

    fun setSong(title: String) {
        editorSongBtn.text = "♪ $title"
        drawerSongBtn.text = "♪ $title"
    }

    fun setScoreVisible(visible: Boolean) {
        editorScoreBtn.text = if (visible) "隐藏简谱" else "显示简谱"
        drawerScoreBtn.text = if (visible) "简谱开" else "简谱关"
    }

    fun setSettingsState(
        visualMode: VisualMode,
        skin: OverlaySkin,
        labelMode: KeyLabelMode,
        instrument: SkyInstrument,
        transpose: Int,
        countdownEnabled: Boolean,
        difficultyMode: DifficultyMode,
        showPrelight: Boolean = false
    ) {
        currentSkin = skin
        drawerVisualBtn.text = visualMode.shortLabel
        drawerAudioBtn.text = instrument.shortLabel
        drawerSkinBtn.text = skin.shortLabel
        drawerLabelBtn.text = labelMode.shortLabel
        drawerTransposeBtn.text = "${SkyAudioSynth.KEY_NAMES[transpose.coerceIn(0, 11)]}调"
        drawerCountdownBtn.text = if (countdownEnabled) "倒数开" else "倒数关"
        drawerDifficultyBtn.text = difficultyMode.label
        drawerPrelightBtn.text = if (showPrelight) "黄色预告: 开" else "黄色预告: 关"
        editorPrelightBtn.text = if (showPrelight) "黄色预告:开" else "黄色预告:关"
        applyTheme()
    }

    fun setLockedMode(isLocked: Boolean, keepDrawerOpen: Boolean = false) {
        locked = isLocked
        drawerOpen = if (isLocked) keepDrawerOpen else false
        lockedContainer.visibility = if (locked) View.VISIBLE else View.GONE
        quickDrawer.visibility = if (locked && drawerOpen) View.VISIBLE else View.GONE
        editorContainer.visibility = if (locked) View.GONE else View.VISIBLE
        editorDetails.visibility = if (!locked && editorExpanded) View.VISIBLE else View.GONE
        applyTheme()
        if (locked && !drawerOpen && lastPlaying) {
            scheduleIdleDim()
        } else {
            cancelIdleDim()
        }
        cb.onPanelGeometryChanged(locked, drawerOpen, editorExpanded)
    }

    fun setDrawerOpen(open: Boolean) {
        if (!locked) return
        drawerOpen = open
        quickDrawer.visibility = if (open) View.VISIBLE else View.GONE
        pillGearBtn.text = if (open) "✕" else "⚙"
        applyTheme()
        if (open) cancelIdleDim() else if (lastPlaying) scheduleIdleDim()
        cb.onPanelGeometryChanged(locked, drawerOpen, editorExpanded)
    }

    fun isDrawerOpen(): Boolean = drawerOpen

    fun setEditorExpanded(value: Boolean) {
        if (editorExpanded == value) return
        editorExpanded = value
        editorDetails.visibility = if (value) View.VISIBLE else View.GONE
        editorExpandBtn.text = if (value) "⌃" else "⌄"
        cb.onPanelGeometryChanged(locked, drawerOpen, editorExpanded)
    }

    fun cleanup() {
        idleHandler.removeCallbacks(dimRunnable)
    }

    private fun wakeAndRun(action: () -> Unit) {
        cancelIdleDim()
        action()
        if (locked && !drawerOpen && lastPlaying) {
            scheduleIdleDim()
        }
    }

    private fun scheduleIdleDim() {
        idleHandler.removeCallbacks(dimRunnable)
        idleHandler.postDelayed(dimRunnable, 3000L)
    }

    private fun cancelIdleDim() {
        idleHandler.removeCallbacks(dimRunnable)
        animate().cancel()
        alpha = 1f
    }

    private fun applyTheme() {
        val p = OverlayStyle.palette(currentSkin)
        val bgAlpha = if (locked && !drawerOpen) 172 else 235
        background = rounded(
            OverlayStyle.withAlpha(p.panelBg, bgAlpha),
            if (locked && !drawerOpen) 18f else 12f,
            p.panelBorder
        )
        editorSongBtn.setTextColor(p.textPrimary)
        editorTimeLabel.setTextColor(p.textMuted)
        stylePill(pillPlayBtn, accent = true, palette = p)
        stylePill(pillGearBtn, accent = drawerOpen, palette = p)

        pillProgressBar.progressTintList = ColorStateList.valueOf(p.primaryAccent)
        pillProgressBar.thumbTintList = ColorStateList.valueOf(p.secondaryAccent)
        editorProgressBar.progressTintList = ColorStateList.valueOf(p.primaryAccent)
        editorProgressBar.thumbTintList = ColorStateList.valueOf(p.secondaryAccent)

        styleChip(drawerVisualBtn, active = false, palette = p)
        styleChip(drawerAudioBtn, active = drawerAudioBtn.text != "静音", palette = p)
        styleChip(drawerCountdownBtn, active = drawerCountdownBtn.text == "倒数开", palette = p)
        styleChip(drawerSkinBtn, active = false, palette = p)
        styleChip(drawerLabelBtn, active = false, palette = p)
        styleChip(drawerTransposeBtn, active = drawerTransposeBtn.text != "C调", palette = p)
        styleChip(drawerDifficultyBtn, active = drawerDifficultyBtn.text != "原谱", palette = p)
        styleChip(drawerScoreBtn, active = drawerScoreBtn.text == "简谱开", palette = p)
        styleChip(drawerPrelightBtn, active = drawerPrelightBtn.text.contains("开"), palette = p)
        styleChip(editorPrelightBtn, active = editorPrelightBtn.text.contains("开"), palette = p)
    }

    private fun stylePill(btn: TextView, accent: Boolean, palette: SkinPalette) {
        btn.setTextColor(if (accent) Color.rgb(16, 24, 30) else palette.textPrimary)
        btn.background = rounded(
            if (accent) palette.primaryAccent else OverlayStyle.withAlpha(palette.panelSurface, 200),
            12f
        )
    }

    private fun styleChip(btn: TextView, active: Boolean, palette: SkinPalette) {
        btn.setTextColor(if (active) Color.rgb(16, 24, 30) else palette.textPrimary)
        btn.background = rounded(
            if (active) palette.primaryAccent else palette.panelSurface,
            8f
        )
    }

    private fun installDragOrClick(target: View) {
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        var originX = 0f
        var originY = 0f
        target.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    cancelIdleDim()
                    originX = event.rawX
                    originY = event.rawY
                    downRawX = event.rawX
                    downRawY = event.rawY
                    dragStarted = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragStarted && (abs(event.rawX - originX) > touchSlop || abs(event.rawY - originY) > touchSlop)) {
                        dragStarted = true
                    }
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    downRawX = event.rawX
                    downRawY = event.rawY
                    if (dragStarted) cb.onDrag(dx, dy, false)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragStarted) {
                        cb.onDrag(0f, 0f, true)
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        view.performClick()
                    }
                    dragStarted = false
                    if (locked && !drawerOpen && lastPlaying) scheduleIdleDim()
                    true
                }
                else -> false
            }
        }
    }

    private fun pillButton(label: String, accent: Boolean = false, click: () -> Unit) = TextView(context).apply {
        val p = OverlayStyle.palette(currentSkin)
        text = label
        textSize = if (label.length <= 1) 16f else 12f
        gravity = Gravity.CENTER
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(if (accent) Color.rgb(16, 24, 30) else p.textPrimary)
        background = rounded(if (accent) p.primaryAccent else OverlayStyle.withAlpha(p.panelSurface, 200), 12f)
        setOnClickListener { click() }
    }

    private fun chipButton(
        label: String,
        accent: Boolean = false,
        danger: Boolean = false,
        bold: Boolean = false,
        click: () -> Unit
    ) = TextView(context).apply {
        val p = OverlayStyle.palette(currentSkin)
        text = label
        textSize = if (compact) 11f else 12f
        maxLines = 1
        gravity = Gravity.CENTER
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setTextColor(
            when {
                accent -> Color.rgb(16, 24, 30)
                danger -> Color.rgb(255, 168, 168)
                else -> p.textPrimary
            }
        )
        background = rounded(
            when {
                accent -> p.primaryAccent
                danger -> Color.argb(180, 96, 36, 44)
                else -> p.panelSurface
            },
            8f
        )
        setOnClickListener { click() }
    }

    private fun rowLayout() = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun rowParams(bottomMarginDp: Int = 5) =
        LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(bottomMarginDp)
        }

    private fun createProgressBar() = SeekBar(context).apply {
        val p = OverlayStyle.palette(currentSkin)
        max = 1000
        progressTintList = ColorStateList.valueOf(p.primaryAccent)
        progressBackgroundTintList = ColorStateList.valueOf(Color.argb(115, 220, 232, 238))
        thumbTintList = ColorStateList.valueOf(p.secondaryAccent)
        setPadding(dp(4), 0, dp(4), 0)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(seekBar: SeekBar) {
                scrubbing = true
                cancelIdleDim()
            }
            override fun onStopTrackingTouch(seekBar: SeekBar) {
                scrubbing = false
                if (locked && !drawerOpen && lastPlaying) scheduleIdleDim()
            }
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) cb.onSeekTo(currentDurationMs * progress / seekBar.max)
            }
        })
    }

    private fun formatTime(ms: Double): String {
        val total = (ms / 1000.0).toInt().coerceAtLeast(0)
        return String.format(Locale.US, "%02d:%02d", total / 60, total % 60)
    }

    private fun formatShortSec(ms: Double): String {
        val sec = (ms / 1000.0).toInt().coerceAtLeast(0)
        return "${sec}s"
    }

    private fun rounded(fill: Int, radiusDp: Float, stroke: Int? = null) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(fill)
        cornerRadius = dp(radiusDp.toInt()).toFloat()
        stroke?.let { setStroke(dp(1), it) }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
