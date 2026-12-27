package com.skypractice.overlay.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import com.skypractice.overlay.player.NoteEvent
import com.skypractice.overlay.player.PlaybackFrame
import com.skypractice.overlay.player.SongImportParser
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * True millisecond-proportional smooth-scrolling rhythmic ribbon score view.
 * Notes glide smoothly from right to left toward a golden hit-line with real rhythm spacing & stacked chords.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class ScoreView(
    context: Context,
    events: List<NoteEvent>,
    private val onMove: (Float, Float, Boolean) -> Unit,
    private val onResize: (Float, Float, Boolean) -> Unit,
    private val onClose: () -> Unit
) : View(context) {
    private var events: List<NoteEvent> = events.sortedBy { it.timeMs }
    private var maxEventDurMs: Double = this.events.maxOfOrNull { it.durationMs } ?: 0.0
    private var songTitle = "简谱"
    private var songStars = "★☆☆☆☆"
    private var frame: PlaybackFrame? = null
    private var editing = true
    private var skin = OverlaySkin.STARLIGHT
    private var labelMode = KeyLabelMode.SOLFEGE
    private var resizing = false
    private var closePressed = false
    private var downRawX = 0f
    private var downRawY = 0f

    private val backgroundRect = RectF()
    private val pillRect = RectF()
    private val tailRect = RectF()
    private val loopRect = RectF()

    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.2f)
    }
    private val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(11.5f)
        isFakeBoldText = true
    }
    private val gridTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = dp(1f)
    }
    private val hitLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = dp(2.5f)
    }
    private val hitGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val chordStemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = dp(2f)
    }
    private val pillFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val tailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val noteTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = dp(12.5f)
        isFakeBoldText = true
    }
    private val loopFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val loopMarkerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(10f)
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }
    private val editPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val closePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = dp(19f)
        isFakeBoldText = true
    }

    fun render(value: PlaybackFrame) {
        frame = value
        invalidate()
    }

    fun setEditing(value: Boolean) {
        editing = value
        invalidate()
    }

    fun setStyle(skin: OverlaySkin, labelMode: KeyLabelMode) {
        this.skin = skin
        this.labelMode = labelMode
        invalidate()
    }

    fun setSong(value: List<NoteEvent>, title: String) {
        events = value.sortedBy { it.timeMs }
        maxEventDurMs = events.maxOfOrNull { it.durationMs } ?: 0.0
        songTitle = title
        songStars = SongImportParser.difficultyStarString(events)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val palette = OverlayStyle.palette(skin)
        val radius = dp(10f)
        backgroundRect.set(0f, 0f, width.toFloat(), height.toFloat())
        backgroundPaint.color = palette.scoreBg
        borderPaint.color = palette.panelBorder
        canvas.drawRoundRect(backgroundRect, radius, radius, backgroundPaint)
        canvas.drawRoundRect(backgroundRect, radius, radius, borderPaint)

        headerPaint.color = palette.textPrimary
        val headerText = if (editing) "拖动简谱 · 右下角缩放" else "$songTitle  $songStars"
        canvas.drawText(headerText, dp(10f), dp(17f), headerPaint)

        val f = frame
        val posMs = f?.positionMs ?: 0.0

        val trackTop = dp(24f)
        val trackBottom = height - dp(8f)
        val trackH = max(dp(24f), trackBottom - trackTop)
        val hitLineX = width * 0.21f
        val pxPerMs = dp(0.115f)
        val pastMs = (hitLineX / pxPerMs).toDouble() + 200.0
        val futureMs = ((width - hitLineX) / pxPerMs).toDouble() + 300.0

        canvas.save()
        canvas.clipRect(dp(4f), trackTop, width - dp(4f), trackBottom)

        // 1. A-B Loop region shading
        val loopA = f?.loopStartMs
        val loopB = f?.loopEndMs
        if (loopA != null && loopB != null && loopB > loopA) {
            val xA = hitLineX + ((loopA - posMs) * pxPerMs).toFloat()
            val xB = hitLineX + ((loopB - posMs) * pxPerMs).toFloat()
            if (xB >= 0f && xA <= width) {
                loopRect.set(max(0f, xA), trackTop, min(width.toFloat(), xB), trackBottom)
                loopFillPaint.color = OverlayStyle.withAlpha(palette.primaryAccent, 28)
                canvas.drawRect(loopRect, loopFillPaint)
                loopMarkerPaint.color = palette.primaryAccent
                if (xA in 0f..width.toFloat()) canvas.drawText("A", xA + dp(6f), trackTop + dp(10f), loopMarkerPaint)
                if (xB in 0f..width.toFloat()) canvas.drawText("B", xB - dp(6f), trackTop + dp(10f), loopMarkerPaint)
            }
        }

        // 2. Smooth-scrolling beat/second rhythm markers (every 500ms)
        val beatStepMs = 500.0
        val firstTick = floor((posMs - pastMs) / beatStepMs).toLong() * beatStepMs.toLong()
        val lastTick = ceil((posMs + futureMs) / beatStepMs).toLong() * beatStepMs.toLong()
        var tick = max(0L, firstTick)
        while (tick <= lastTick) {
            val tx = hitLineX + ((tick - posMs) * pxPerMs).toFloat()
            if (tx in 0f..width.toFloat()) {
                val isMajor = (tick % 2000L == 0L)
                gridTickPaint.color = OverlayStyle.withAlpha(palette.textMuted, if (isMajor) 72 else 30)
                canvas.drawLine(tx, trackTop, tx, trackBottom, gridTickPaint)
            }
            tick += beatStepMs.toLong()
        }

        // 3. Golden hit-line glow + line
        hitGlowPaint.color = OverlayStyle.withAlpha(palette.hitLineColor, 42)
        canvas.drawRect(hitLineX - dp(8f), trackTop, hitLineX + dp(8f), trackBottom, hitGlowPaint)
        hitLinePaint.color = palette.hitLineColor
        canvas.drawLine(hitLineX, trackTop, hitLineX, trackBottom, hitLinePaint)

        // 4. Millisecond-proportional notes (O(log N) window scan)
        val startIdx = lowerBound(posMs - pastMs - maxEventDurMs)
        val endIdx = upperBound(posMs + futureMs)
        val pillH = min(dp(18f), max(dp(13f), trackH / 3.4f))
        val pillMinW = dp(22f)
        val noteTextSize = min(dp(12.5f), pillH * 0.72f)
        noteTextPaint.textSize = noteTextSize
        val effectiveLabelMode = if (labelMode == KeyLabelMode.MINIMAL) KeyLabelMode.SOLFEGE else labelMode

        for (idx in startIdx until endIdx) {
            val ev = events[idx]
            val x = hitLineX + ((ev.timeMs - posMs) * pxPerMs).toFloat()
            val tailW = max(pillMinW, (ev.durationMs * pxPerMs).toFloat())
            if (x + tailW < 0f || x - pillMinW > width) continue

            val isActive = posMs >= ev.timeMs && posMs < ev.timeMs + ev.durationMs
            val isPast = ev.timeMs + ev.durationMs < posMs
            val keysSorted = ev.keys.sorted()
            val displayKeys = if (keysSorted.size > 3) {
                listOf(keysSorted.first(), keysSorted[keysSorted.size / 2], keysSorted.last())
            } else {
                keysSorted
            }

            // Stack chord vertically cleanly within track height
            val spacing = min(pillH + dp(2f), trackH / max(1, displayKeys.size).toFloat())
            val stackH = spacing * displayKeys.size
            val startY = trackTop + (trackH - stackH) / 2f + spacing / 2f

            if (displayKeys.size > 1) {
                chordStemPaint.color = OverlayStyle.withAlpha(palette.textPrimary, if (isPast) 65 else 160)
                canvas.drawLine(x, startY, x, startY + spacing * (displayKeys.size - 1), chordStemPaint)
            }

            for (kIdx in displayKeys.indices) {
                val key = displayKeys[kIdx]
                val cy = startY + kIdx * spacing
                val rowColor = palette.rowColors[(key / 5).coerceIn(0, 2)]

                // Duration tail bar
                if (tailW > pillMinW + dp(4f)) {
                    tailRect.set(x, cy - pillH * 0.28f, x + tailW, cy + pillH * 0.28f)
                    tailPaint.color = OverlayStyle.withAlpha(rowColor, if (isPast) 40 else if (isActive) 165 else 90)
                    canvas.drawRoundRect(tailRect, dp(4f), dp(4f), tailPaint)
                }

                // Note pill head
                pillRect.set(x - pillMinW * 0.5f, cy - pillH * 0.5f, x + pillMinW * 0.5f, cy + pillH * 0.5f)
                val fillAlpha = when {
                    isActive -> 255
                    isPast -> 92
                    else -> 215
                }
                pillFillPaint.color = if (isActive) palette.hitLineColor else OverlayStyle.withAlpha(rowColor, fillAlpha)
                canvas.drawRoundRect(pillRect, dp(6f), dp(6f), pillFillPaint)

                val lbl = OverlayStyle.keyLabel(key, effectiveLabelMode)
                noteTextPaint.color = if (isPast) Color.argb(165, 22, 28, 34) else Color.rgb(16, 22, 28)
                val baseline = cy - (noteTextPaint.ascent() + noteTextPaint.descent()) / 2f
                canvas.drawText(lbl, x, baseline, noteTextPaint)
            }
        }
        canvas.restore()

        if (editing) {
            editPaint.color = palette.secondaryAccent
            handlePaint.color = palette.secondaryAccent
            canvas.drawRoundRect(backgroundRect, radius, radius, editPaint)
            canvas.drawText("×", width - dp(16f), dp(20f), closePaint)
            canvas.drawCircle(width - dp(10f), height - dp(10f), dp(7f), handlePaint)
        }
    }

    private fun lowerBound(targetMs: Double): Int {
        var lo = 0
        var hi = events.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (events[mid].timeMs < targetMs) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun upperBound(targetMs: Double): Int {
        var lo = 0
        var hi = events.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (events[mid].timeMs <= targetMs) lo = mid + 1 else hi = mid
        }
        return lo
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!editing) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                closePressed = event.x >= width - dp(44f) && event.y <= dp(40f)
                resizing = event.x >= width - dp(40f) && event.y >= height - dp(40f)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (closePressed) return true
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                downRawX = event.rawX
                downRawY = event.rawY
                if (resizing) onResize(dx, dy, false) else onMove(dx, dy, false)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (closePressed && event.actionMasked == MotionEvent.ACTION_UP) {
                    closePressed = false
                    onClose()
                    performClick()
                    return true
                }
                if (!closePressed) {
                    if (resizing) onResize(0f, 0f, true) else onMove(0f, 0f, true)
                }
                closePressed = false
                resizing = false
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

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}
