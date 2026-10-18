package com.skypractice.overlay.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.skypractice.overlay.player.PlaybackFrame
import java.util.Locale
import kotlin.math.abs

@SuppressLint("ViewConstructor", "SetTextI18n", "ClickableViewAccessibility")
class ControlPanelView(
    context: Context,
    private val compact: Boolean,
    private val onOpenSongPicker: () -> Unit,
    private val onTogglePlay: () -> Unit,
    private val onSeek: (Double) -> Unit,
    private val onSeekTo: (Double) -> Unit,
    private val onSpeed: (Double) -> Unit,
    private val onToggleCalibration: () -> Unit,
    private val onToggleScore: () -> Unit,
    private val onStop: () -> Unit,
    private val onDrag: (Float, Float, Boolean) -> Unit,
    private val onExpandedChanged: (Boolean) -> Unit,
    private val onSizeChanged: () -> Unit
) : LinearLayout(context) {
    private val quickPlayButton: TextView
    private val lockedProgressBar: SeekBar
    private val transportPlayButton: TextView
    private val speedLabel: TextView
    private val timeLabel: TextView
    private val calibrationButton: TextView
    private val scoreButton: TextView
    private val progressBar: SeekBar
    private val details: LinearLayout
    private val expandButton: TextView
    private val songButton: TextView
    private val editorHeader: LinearLayout
    private val lockedPanel: LinearLayout
    private var currentSongTitle = "曲目"
    private var currentDurationMs = 1.0
    private var expanded = true
    private var scrubbing = false
    private var downRawX = 0f
    private var downRawY = 0f
    private var dragStarted = false

    private val panel = Color.argb(244, 28, 33, 35)
    private val surface = Color.argb(235, 47, 54, 56)
    private val primary = Color.rgb(45, 194, 181)
    private val mainTextColor = Color.rgb(244, 247, 246)
    private val mutedTextColor = Color.rgb(166, 179, 176)

    init {
        orientation = VERTICAL
        setPadding(dp(9), dp(6), dp(9), dp(8))
        background = rounded(panel, 8f, Color.argb(150, 255, 255, 255))
        elevation = dp(10).toFloat()

        lockedPanel = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
        }
        val lockedButtons = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER }
        lockedButtons.addView(glassButton("≡", onOpenSongPicker), LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(3) })
        quickPlayButton = glassButton("▶", onTogglePlay, accent = true)
        lockedButtons.addView(quickPlayButton, LayoutParams(0, dp(38), 1f).apply { marginStart = dp(3); marginEnd = dp(3) })
        lockedButtons.addView(glassButton("✎", onToggleCalibration), LayoutParams(0, dp(38), 1f).apply { marginStart = dp(3); marginEnd = dp(3) })
        lockedButtons.addView(glassButton("×", onStop), LayoutParams(0, dp(38), 1f).apply { marginStart = dp(3) })
        lockedPanel.addView(lockedButtons, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)))
        lockedProgressBar = createProgressBar()
        lockedPanel.addView(lockedProgressBar, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(28)))
        lockedPanel.visibility = View.GONE
        addView(lockedPanel, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(70)))

        editorHeader = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        songButton = TextView(context).apply {
            text = currentSongTitle
            textSize = if (compact) 12f else 13f
            maxLines = 1
            gravity = Gravity.CENTER_VERTICAL
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(mainTextColor)
            setOnClickListener { onOpenSongPicker() }
        }
        editorHeader.addView(songButton, LayoutParams(0, dp(40), 1f))
        expandButton = iconButton("⌃", { setExpanded(!expanded) })
        editorHeader.addView(expandButton, LayoutParams(dp(34), dp(40)).apply { marginEnd = dp(3) })
        editorHeader.addView(iconButton("×", onStop), LayoutParams(dp(34), dp(40)))
        installTitleGesture(songButton)
        addView(editorHeader, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)))

        details = LinearLayout(context).apply { orientation = VERTICAL; setPadding(0, dp(4), 0, 0) }
        val progressRow = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        progressBar = createProgressBar()
        progressRow.addView(progressBar, LayoutParams(0, dp(32), 1f))
        timeLabel = TextView(context).apply {
            text = "00:00 / 00:00"
            textSize = 10f
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            setTextColor(mutedTextColor)
        }
        progressRow.addView(timeLabel, LayoutParams(dp(if (compact) 78 else 88), dp(32)))
        details.addView(progressRow, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(34)))

        val transport = LinearLayout(context).apply { gravity = Gravity.CENTER; orientation = HORIZONTAL }
        transport.addView(iconButton("−1s", { onSeek(-1000.0) }), transportParams())
        transportPlayButton = iconButton("▶", onTogglePlay, primary = true)
        transport.addView(transportPlayButton, transportParams(dp(54)))
        transport.addView(iconButton("+1s", { onSeek(1000.0) }), transportParams())
        details.addView(transport, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(if (compact) 43 else 47)))

        val speed = LinearLayout(context).apply { gravity = Gravity.CENTER; orientation = HORIZONTAL }
        speed.addView(iconButton("−", { onSpeed(-0.1) }), smallButtonParams())
        speedLabel = TextView(context).apply {
            text = "1.0x"
            textSize = 13f
            gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(mainTextColor)
        }
        speed.addView(speedLabel, LayoutParams(0, dp(34), 1f))
        speed.addView(iconButton("+", { onSpeed(0.1) }), smallButtonParams())
        details.addView(speed, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36)))

        val layoutRow = LinearLayout(context).apply { gravity = Gravity.CENTER; orientation = HORIZONTAL }
        calibrationButton = textButton("锁定布局", onToggleCalibration, primary = true)
        layoutRow.addView(calibrationButton, LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(4) })
        scoreButton = textButton("隐藏简谱", onToggleScore)
        layoutRow.addView(scoreButton, LayoutParams(0, dp(38), 0.9f).apply { marginStart = dp(4); marginEnd = dp(4) })
        layoutRow.addView(textButton("大小", onSizeChanged), LayoutParams(dp(48), dp(38)).apply { marginStart = dp(4) })
        details.addView(layoutRow, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)))
        addView(details, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    fun render(frame: PlaybackFrame, calibrating: Boolean) {
        val playSymbol = if (frame.playing) "Ⅱ" else "▶"
        quickPlayButton.text = playSymbol
        transportPlayButton.text = playSymbol
        speedLabel.text = String.format(Locale.US, "%.1fx", frame.speed)
        timeLabel.text = "${time(frame.positionMs)} / ${time(frame.durationMs)}"
        calibrationButton.text = if (calibrating) "锁定布局" else "编辑布局"
        currentDurationMs = frame.durationMs
        if (!scrubbing) {
            val progress = ((frame.positionMs / frame.durationMs) * progressBar.max).toInt()
            progressBar.progress = progress
            lockedProgressBar.progress = progress
        }
    }

    fun setSong(title: String) { currentSongTitle = title; songButton.text = title }

    fun setScoreVisible(visible: Boolean) { scoreButton.text = if (visible) "隐藏简谱" else "显示简谱" }

    fun setLockedMode(locked: Boolean) {
        lockedPanel.visibility = if (locked) View.VISIBLE else View.GONE
        editorHeader.visibility = if (locked) View.GONE else View.VISIBLE
        details.visibility = if (!locked && expanded) View.VISIBLE else View.GONE
        background = rounded(
            if (locked) Color.argb(148, 22, 29, 31) else panel,
            8f,
            if (locked) Color.argb(125, 255, 255, 255) else Color.argb(150, 255, 255, 255)
        )
        onExpandedChanged(!locked && expanded)
    }

    fun setExpanded(value: Boolean) {
        if (expanded == value) return
        expanded = value
        details.visibility = if (value) View.VISIBLE else View.GONE
        expandButton.text = if (value) "⌃" else "⌄"
        onExpandedChanged(value)
    }

    private fun installTitleGesture(title: View) {
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        var originX = 0f
        var originY = 0f
        title.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    originX = event.rawX; originY = event.rawY
                    downRawX = event.rawX; downRawY = event.rawY
                    dragStarted = false; true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragStarted && (abs(event.rawX - originX) > touchSlop || abs(event.rawY - originY) > touchSlop)) dragStarted = true
                    val dx = event.rawX - downRawX; val dy = event.rawY - downRawY
                    downRawX = event.rawX; downRawY = event.rawY
                    if (dragStarted) onDrag(dx, dy, false)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragStarted) onDrag(0f, 0f, true) else if (event.actionMasked == MotionEvent.ACTION_UP) view.performClick()
                    dragStarted = false; true
                }
                else -> false
            }
        }
    }

    private fun time(ms: Double): String {
        val total = (ms / 1000.0).toInt().coerceAtLeast(0)
        return String.format(Locale.US, "%02d:%02d", total / 60, total % 60)
    }

    private fun iconButton(label: String, click: () -> Unit, primary: Boolean = false) = TextView(context).apply {
        text = label
        textSize = if (label.length <= 1) 18f else 11f
        gravity = Gravity.CENTER
        setTextColor(if (primary) Color.rgb(18, 29, 29) else mainTextColor)
        background = rounded(if (primary) this@ControlPanelView.primary else surface, 7f)
        setOnClickListener { click() }
    }

    private fun textButton(label: String, click: () -> Unit, primary: Boolean = false) = TextView(context).apply {
        text = label
        textSize = if (compact) 11f else 12f
        gravity = Gravity.CENTER
        setTextColor(if (primary) Color.rgb(18, 29, 29) else mainTextColor)
        background = rounded(if (primary) this@ControlPanelView.primary else surface, 7f)
        setOnClickListener { click() }
    }

    private fun glassButton(label: String, click: () -> Unit, accent: Boolean = false) = TextView(context).apply {
        text = label
        textSize = 20f
        gravity = Gravity.CENTER
        setTextColor(if (accent) primary else mainTextColor)
        background = rounded(Color.argb(92, 255, 255, 255), 8f, Color.argb(90, 255, 255, 255))
        setOnClickListener { click() }
    }

    private fun createProgressBar() = SeekBar(context).apply {
        max = 1000
        progressTintList = ColorStateList.valueOf(primary)
        progressBackgroundTintList = ColorStateList.valueOf(Color.argb(125, 220, 230, 227))
        thumbTintList = ColorStateList.valueOf(Color.rgb(244, 199, 92))
        setPadding(0, 0, 0, 0)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(seekBar: SeekBar) { scrubbing = true }
            override fun onStopTrackingTouch(seekBar: SeekBar) { scrubbing = false }
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) onSeekTo(currentDurationMs * progress / seekBar.max)
            }
        })
    }

    private fun transportParams(width: Int = dp(50)) = LayoutParams(width, dp(if (compact) 39 else 43)).apply {
        marginStart = dp(5); marginEnd = dp(5)
    }

    private fun smallButtonParams() = LayoutParams(dp(42), dp(32)).apply { marginStart = dp(4); marginEnd = dp(4) }

    private fun rounded(fill: Int, radiusDp: Float, stroke: Int? = null) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(fill)
        cornerRadius = dp(radiusDp.toInt()).toFloat()
        stroke?.let { setStroke(dp(1), it) }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
