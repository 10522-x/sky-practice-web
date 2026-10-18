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
import kotlin.math.max

@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class ScoreView(
    context: Context,
    events: List<NoteEvent>,
    private val onMove: (Float, Float, Boolean) -> Unit,
    private val onResize: (Float, Float, Boolean) -> Unit,
    private val onClose: () -> Unit
) : View(context) {
    private var events = events
    private var songTitle = "简谱"
    private var frame: PlaybackFrame? = null
    private var editing = true
    private var resizing = false
    private var closePressed = false
    private var downRawX = 0f
    private var downRawY = 0f
    private val backgroundRect = RectF()
    private val markerRect = RectF()
    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(205, 35, 31, 28) }
    private val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(240, 235, 226)
        textSize = dp(12f)
        isFakeBoldText = true
    }
    private val notePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = dp(18f)
        isFakeBoldText = true
    }
    private val pastPaint = Paint(notePaint).apply { color = Color.argb(110, 255, 255, 255) }
    private val activePaint = Paint(notePaint).apply { color = Color.rgb(56, 232, 220) }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(100, 255, 255, 255); strokeWidth = dp(1f) }
    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(80, 37, 221, 206) }
    private val editPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(255, 196, 72)
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 196, 72) }
    private val closePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = dp(20f)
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

    fun setSong(value: List<NoteEvent>, title: String) {
        events = value
        songTitle = title
        frame = null
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val f = frame ?: return
        backgroundRect.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(backgroundRect, dp(6f), dp(6f), backgroundPaint)
        canvas.drawText(if (editing) "拖动简谱 · 右下角缩放" else songTitle, dp(12f), dp(20f), headerPaint)

        val usableTop = dp(34f)
        val usableBottom = height - dp(8f)
        val columnWidth = dp(46f)
        val visibleColumns = max(3, ((width - dp(18f)) / columnWidth).toInt())
        val start = (f.currentIndex - 2).coerceAtLeast(0)
        val end = (start + visibleColumns).coerceAtMost(events.size)
        var x = dp(12f) + columnWidth / 2f

        for (index in start until end) {
            if (index == f.currentIndex) {
                markerRect.set(x - columnWidth * 0.43f, usableTop - dp(5f), x + columnWidth * 0.43f, usableBottom)
                canvas.drawRoundRect(markerRect, dp(5f), dp(5f), markerPaint)
            }
            val keys = events[index].keys.sorted()
            val paint = when {
                index == f.currentIndex -> activePaint
                index < f.currentIndex -> pastPaint
                else -> notePaint
            }
            val lineHeight = dp(22f)
            val total = keys.size * lineHeight
            var y = usableTop + (usableBottom - usableTop - total) / 2f - paint.ascent()
            keys.forEach { key ->
                canvas.drawText(noteLabel(key), x, y, paint)
                y += lineHeight
            }
            if ((index + 1) % 4 == 0) {
                canvas.drawLine(x + columnWidth / 2f, usableTop, x + columnWidth / 2f, usableBottom, barPaint)
            }
            x += columnWidth
        }

        if (editing) {
            canvas.drawRoundRect(backgroundRect, dp(6f), dp(6f), editPaint)
            canvas.drawText("×", width - dp(18f), dp(23f), closePaint)
            canvas.drawCircle(width - dp(11f), height - dp(11f), dp(8f), handlePaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!editing) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                closePressed = event.x >= width - dp(48f) && event.y <= dp(48f)
                resizing = event.x >= width - dp(44f) && event.y >= height - dp(44f)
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

    private fun noteLabel(key: Int): String {
        val degree = key % 7 + 1
        return when {
            key >= 14 -> "$degree••"
            key >= 7 -> "$degree•"
            else -> degree.toString()
        }
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}
