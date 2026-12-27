package com.skypractice.overlay.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import com.skypractice.overlay.player.NoteEvent
import com.skypractice.overlay.player.PlaybackFrame
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

enum class KeyDragMode { NONE, MOVE, TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

@SuppressLint("ViewConstructor")
class KeyGuideView(
    context: Context,
    private val onDrag: (KeyDragMode, Float, Float, Boolean) -> Unit
) : View(context) {
    companion object {
        const val HANDLE_TOUCH_PADDING_DP = 34
        const val WATERFALL_LOOKAHEAD_MS = 1400.0
        private const val RIPPLE_DURATION_MS = 260L
    }

    private val gridRect = RectF()
    private val cells = Array(15) { RectF() }
    private val tempRect = RectF()
    private val countdownRect = RectF()

    private var calibrating = true
    private var visualMode = VisualMode.APPROACH
    private var skin = OverlaySkin.STARLIGHT
    private var labelMode = KeyLabelMode.SOLFEGE
    private var showPrelight = false

    private var activeKeys: Set<Int> = emptySet()
    private var lastActiveKeys: Set<Int> = emptySet()
    private var upcomingKeys: Set<Int> = emptySet()
    private var upcomingWithProgress: Map<Int, Float> = emptyMap()
    private var waterfallEvents: List<NoteEvent> = emptyList()
    private var currentPositionMs = 0.0
    private var countdownRemainingMs = 0.0
    private var countdownBeat = 0
    private var countdownTotalMs = 1800.0

    private val hitRippleStartMs = LongArray(15) { 0L }
    private var anchorKeyForGuideLine = -1

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
        color = Color.argb(220, 255, 255, 255)
    }
    private val lockedGridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = Color.argb(58, 255, 255, 255)
    }
    private val activeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val activeStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(3.5f)
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.8f)
    }
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.5f)
    }
    private val guideLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
        pathEffect = DashPathEffect(floatArrayOf(dp(6f), dp(5f)), 0f)
    }
    private val waterfallBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val waterfallBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
        color = Color.argb(210, 255, 255, 255)
    }
    private val waterfallLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(16, 22, 28)
        textAlign = Paint.Align.CENTER
        textSize = dp(11f)
        isFakeBoldText = true
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.rgb(255, 196, 72)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = dp(13f)
        isFakeBoldText = true
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = dp(14f)
        isFakeBoldText = true
        setShadowLayer(dp(3f), 0f, dp(1f), Color.BLACK)
    }
    private val countdownBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(175, 16, 24, 36)
    }
    private val countdownArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(5f)
        strokeCap = Paint.Cap.ROUND
    }
    private val countdownTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = dp(38f)
        isFakeBoldText = true
    }

    private var dragMode = KeyDragMode.NONE
    private var lastRawX = 0f
    private var lastRawY = 0f

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (w > 0 && h > 0) {
            val padding = dp(HANDLE_TOUCH_PADDING_DP.toFloat())
            gridRect.set(padding, padding, w - padding, h - padding)
            rebuildCells()
        }
    }

    fun setCalibrationMode(enabled: Boolean) {
        calibrating = enabled
        invalidate()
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
        if (!showPrelight) {
            upcomingKeys = emptySet()
            upcomingWithProgress = emptyMap()
        }
        invalidate()
    }

    fun setShowPrelight(enabled: Boolean) {
        if (showPrelight == enabled) return
        showPrelight = enabled
        if (!enabled) {
            upcomingKeys = emptySet()
            upcomingWithProgress = emptyMap()
        }
        invalidate()
    }

    fun setHighlights(active: Set<Int>, upcoming: Set<Int>) {
        val now = SystemClock.uptimeMillis()
        for (k in active) {
            if (k in 0..14 && k !in activeKeys) {
                hitRippleStartMs[k] = now
                anchorKeyForGuideLine = k
            }
        }
        lastActiveKeys = activeKeys
        activeKeys = active
        upcomingKeys = if (showPrelight) upcoming - active else emptySet()
        upcomingWithProgress = if (showPrelight) upcomingKeys.associateWith { 0.55f } else emptyMap()
        invalidate()
    }

    fun render(
        frame: PlaybackFrame,
        waterfallEvents: List<NoteEvent> = emptyList(),
        countdownDurationMs: Double = 1800.0
    ) {
        val now = SystemClock.uptimeMillis()
        for (k in frame.activeKeys) {
            if (k in 0..14 && k !in activeKeys) {
                hitRippleStartMs[k] = now
                anchorKeyForGuideLine = k
            }
        }
        lastActiveKeys = activeKeys
        activeKeys = frame.activeKeys
        upcomingKeys = if (showPrelight) frame.upcomingKeys else emptySet()
        upcomingWithProgress = if (showPrelight) frame.upcomingWithProgress else emptyMap()
        this.waterfallEvents = waterfallEvents
        currentPositionMs = frame.positionMs
        countdownRemainingMs = frame.countdownRemainingMs
        countdownBeat = frame.countdownBeat
        countdownTotalMs = countdownDurationMs.coerceAtLeast(300.0)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (gridRect.isEmpty) return

        val palette = OverlayStyle.palette(skin)
        val corner = dp(10f)
        val nowMs = SystemClock.uptimeMillis()

        // 1. Calibration or subtle locked grid outlines & key labels
        if (calibrating) {
            gridPaint.color = OverlayStyle.withAlpha(palette.textPrimary, 220)
            handlePaint.color = palette.secondaryAccent
            labelPaint.color = Color.WHITE
            for (i in cells.indices) {
                canvas.drawRoundRect(cells[i], corner, corner, gridPaint)
                val lbl = OverlayStyle.keyLabel(i, if (labelMode == KeyLabelMode.MINIMAL) KeyLabelMode.SOLFEGE else labelMode)
                if (lbl.isNotEmpty()) {
                    val baseline = cells[i].centerY() - (labelPaint.ascent() + labelPaint.descent()) / 2f
                    canvas.drawText(lbl, cells[i].centerX(), baseline, labelPaint)
                }
            }
            val r = dp(9f)
            canvas.drawCircle(gridRect.left, gridRect.top, r, handlePaint)
            canvas.drawCircle(gridRect.right, gridRect.top, r, handlePaint)
            canvas.drawCircle(gridRect.left, gridRect.bottom, r, handlePaint)
            canvas.drawCircle(gridRect.right, gridRect.bottom, r, handlePaint)
            canvas.drawText("拖动网格对齐琴键 · 拉动四角缩放", width / 2f, dp(22f), hintPaint)
        } else {
            lockedGridPaint.color = OverlayStyle.withAlpha(palette.textPrimary, 52)
            for (i in cells.indices) {
                canvas.drawRoundRect(cells[i], corner, corner, lockedGridPaint)
                val lbl = OverlayStyle.keyLabel(i, labelMode)
                if (lbl.isNotEmpty()) {
                    labelPaint.color = OverlayStyle.withAlpha(palette.textPrimary, 145)
                    val baseline = cells[i].centerY() - (labelPaint.ascent() + labelPaint.descent()) / 2f
                    canvas.drawText(lbl, cells[i].centerX(), baseline, labelPaint)
                }
            }
        }

        // 2. Visual cues (Approach Ring OR Waterfall; yellow prelight only when showPrelight is enabled)
        if (visualMode == VisualMode.WATERFALL) {
            drawWaterfall(canvas, palette, corner)
        } else if (showPrelight) {
            drawApproachGuideLine(canvas, palette)
            drawApproachRings(canvas, palette)
        }

        // 3. Active hit keys + hit ripple (pure cyan/primary highlight — tap what lights up!)
        val inset = dp(2f)
        val activeColor = palette.primaryAccent
        for (i in 0 until 15) {
            val rippleStart = hitRippleStartMs[i]
            if (rippleStart > 0L) {
                val elapsed = nowMs - rippleStart
                if (elapsed in 0 until RIPPLE_DURATION_MS) {
                    val t = elapsed.toFloat() / RIPPLE_DURATION_MS.toFloat()
                    val cell = cells[i]
                    val baseR = min(cell.width(), cell.height()) * 0.45f
                    val r = baseR * (1f + 0.58f * t)
                    ripplePaint.color = OverlayStyle.withAlpha(activeColor, ((1f - t) * 195f).toInt())
                    canvas.drawCircle(cell.centerX(), cell.centerY(), r, ripplePaint)
                } else {
                    hitRippleStartMs[i] = 0L
                }
            }

            if (i in activeKeys) {
                tempRect.set(cells[i])
                tempRect.inset(inset, inset)
                activeFill.color = OverlayStyle.withAlpha(activeColor, 165)
                activeStroke.color = activeColor
                canvas.drawRoundRect(tempRect, corner, corner, activeFill)
                canvas.drawRoundRect(tempRect, corner, corner, activeStroke)

                val lbl = OverlayStyle.keyLabel(i, labelMode)
                if (lbl.isNotEmpty()) {
                    labelPaint.color = Color.rgb(16, 22, 28)
                    val baseline = tempRect.centerY() - (labelPaint.ascent() + labelPaint.descent()) / 2f
                    canvas.drawText(lbl, tempRect.centerX(), baseline, labelPaint)
                }
            }
        }

        // 4. 3-2-1 Countdown Ring
        if (countdownRemainingMs > 0.0 && countdownBeat > 0) {
            drawCountdownOverlay(canvas, palette)
        }
    }

    private fun drawApproachGuideLine(canvas: Canvas, palette: SkinPalette) {
        val fromKey = activeKeys.firstOrNull() ?: anchorKeyForGuideLine
        if (fromKey !in 0..14) return
        val nextKey = upcomingKeys.firstOrNull { it in 0..14 && it != fromKey } ?: return
        val progress = upcomingWithProgress[nextKey] ?: 0.5f
        if (progress < 0.10f) return
        val fromCell = cells[fromKey]
        val toCell = cells[nextKey]
        guideLinePaint.color = OverlayStyle.withAlpha(palette.guideLineColor, (60 + progress * 135).toInt())
        canvas.drawLine(fromCell.centerX(), fromCell.centerY(), toCell.centerX(), toCell.centerY(), guideLinePaint)
    }

    private fun drawApproachRings(canvas: Canvas, palette: SkinPalette) {
        val prelightColor = palette.ringColor
        for ((key, progress) in upcomingWithProgress) {
            if (key !in 0..14 || key in activeKeys) continue
            val cell = cells[key]
            val baseR = min(cell.width(), cell.height()) * 0.46f
            // Smooth concentric shrinking ring from 1.65x -> 0.96x
            val scale = 1.65f - 0.69f * progress
            val radius = baseR * scale
            val alpha = (95 + progress * 150).toInt().coerceIn(0, 245)

            // Warm-gold upcoming border preview
            ringPaint.color = OverlayStyle.withAlpha(prelightColor, alpha)
            ringPaint.strokeWidth = dp(2.6f)
            canvas.drawRoundRect(cell, dp(10f), dp(10f), ringPaint)

            // Shrinking warm-gold approach ring
            ringPaint.color = OverlayStyle.withAlpha(prelightColor, alpha)
            ringPaint.strokeWidth = dp(2.0f + progress * 2.2f)
            canvas.drawCircle(cell.centerX(), cell.centerY(), radius, ringPaint)
        }
    }

    private fun drawWaterfall(canvas: Canvas, palette: SkinPalette, corner: Float) {
        if (waterfallEvents.isEmpty()) return
        val lookahead = WATERFALL_LOOKAHEAD_MS
        val topEdge = gridRect.top - dp(14f)

        for (ev in waterfallEvents) {
            val timeUntilHit = ev.timeMs - currentPositionMs
            if (timeUntilHit < -ev.durationMs || timeUntilHit > lookahead) continue

            val progress = (1.0 - timeUntilHit / lookahead).toFloat().coerceIn(0f, 1.1f)
            for (key in ev.keys) {
                if (key !in 0..14) continue
                val cell = cells[key]
                val rowColor = palette.rowColors[key / 5]
                val targetY = cell.centerY()
                val travel = max(dp(44f), targetY - topEdge)
                val barBottom = topEdge + travel * progress.coerceIn(0f, 1f)
                val barHeight = ((ev.durationMs / lookahead) * travel).toFloat().coerceIn(dp(14f), cell.height() * 0.72f)
                val barTop = (barBottom - barHeight).coerceAtLeast(topEdge)
                val insetX = cell.width() * 0.14f

                tempRect.set(cell.left + insetX, barTop, cell.right - insetX, barBottom)
                val alpha = (95 + progress.coerceIn(0f, 1f) * 145).toInt().coerceIn(0, 240)
                waterfallBarPaint.color = OverlayStyle.withAlpha(rowColor, alpha)
                canvas.drawRoundRect(tempRect, dp(6f), dp(6f), waterfallBarPaint)
                canvas.drawRoundRect(tempRect, dp(6f), dp(6f), waterfallBorderPaint)

                val lbl = OverlayStyle.keyLabel(key, if (labelMode == KeyLabelMode.MINIMAL) KeyLabelMode.SOLFEGE else labelMode)
                if (lbl.isNotEmpty() && tempRect.height() >= dp(14f)) {
                    val base = tempRect.centerY() - (waterfallLabelPaint.ascent() + waterfallLabelPaint.descent()) / 2f
                    canvas.drawText(lbl, tempRect.centerX(), base, waterfallLabelPaint)
                }

                // Target cell approaching halo when bar gets close (only when showPrelight is ON)
                if (showPrelight && progress > 0.65f && key !in activeKeys) {
                    val haloAlpha = (((progress - 0.65f) / 0.35f) * 190f).toInt().coerceIn(0, 200)
                    ringPaint.color = OverlayStyle.withAlpha(palette.ringColor, haloAlpha)
                    ringPaint.strokeWidth = dp(2.4f)
                    canvas.drawRoundRect(cell, corner, corner, ringPaint)
                }
            }
        }
    }

    private fun drawCountdownOverlay(canvas: Canvas, palette: SkinPalette) {
        val cx = gridRect.centerX()
        val cy = gridRect.centerY()
        val radius = min(gridRect.width(), gridRect.height()) * 0.24f
        countdownBgPaint.color = OverlayStyle.withAlpha(palette.panelBg, 210)
        canvas.drawCircle(cx, cy, radius, countdownBgPaint)

        val beatLen = (countdownTotalMs / 3.0).coerceAtLeast(100.0)
        val withinBeat = ((countdownRemainingMs % beatLen) / beatLen).toFloat().let { if (it == 0f) 1f else it }
        countdownArcPaint.color = palette.primaryAccent
        countdownRect.set(cx - radius + dp(5f), cy - radius + dp(5f), cx + radius - dp(5f), cy + radius - dp(5f))
        canvas.drawArc(countdownRect, -90f, 360f * withinBeat, false, countdownArcPaint)

        countdownTextPaint.color = palette.textPrimary
        val baseline = cy - (countdownTextPaint.ascent() + countdownTextPaint.descent()) / 2f
        canvas.drawText(countdownBeat.toString(), cx, baseline, countdownTextPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!calibrating) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragMode = detectDragMode(event.x, event.y)
                lastRawX = event.rawX
                lastRawY = event.rawY
                return dragMode != KeyDragMode.NONE
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragMode == KeyDragMode.NONE) return false
                val dx = event.rawX - lastRawX
                val dy = event.rawY - lastRawY
                lastRawX = event.rawX
                lastRawY = event.rawY
                onDrag(dragMode, dx, dy, false)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragMode != KeyDragMode.NONE) onDrag(dragMode, 0f, 0f, true)
                dragMode = KeyDragMode.NONE
                if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
                return true
            }
        }
        return false
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun detectDragMode(x: Float, y: Float): KeyDragMode {
        val radius = dp(34f)
        if (near(x, y, gridRect.left, gridRect.top, radius)) return KeyDragMode.TOP_LEFT
        if (near(x, y, gridRect.right, gridRect.top, radius)) return KeyDragMode.TOP_RIGHT
        if (near(x, y, gridRect.left, gridRect.bottom, radius)) return KeyDragMode.BOTTOM_LEFT
        if (near(x, y, gridRect.right, gridRect.bottom, radius)) return KeyDragMode.BOTTOM_RIGHT
        return if (gridRect.contains(x, y)) KeyDragMode.MOVE else KeyDragMode.NONE
    }

    private fun rebuildCells() {
        if (gridRect.isEmpty) return
        val gapX = max(dp(5f), gridRect.width() * 0.025f)
        val gapY = max(dp(5f), gridRect.height() * 0.045f)
        val cellW = (gridRect.width() - gapX * 4f) / 5f
        val cellH = (gridRect.height() - gapY * 2f) / 3f
        for (row in 0 until 3) {
            for (col in 0 until 5) {
                val left = gridRect.left + col * (cellW + gapX)
                val top = gridRect.top + row * (cellH + gapY)
                cells[row * 5 + col].set(left, top, left + cellW, top + cellH)
            }
        }
    }

    private fun near(x: Float, y: Float, tx: Float, ty: Float, radius: Float) = hypot(x - tx, y - ty) <= radius
    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}
