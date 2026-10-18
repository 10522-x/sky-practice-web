package com.skypractice.overlay.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.max

enum class KeyDragMode { NONE, MOVE, TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

@SuppressLint("ViewConstructor")
class KeyGuideView(
    context: Context,
    private val onDrag: (KeyDragMode, Float, Float, Boolean) -> Unit
) : View(context) {
    companion object {
        const val HANDLE_TOUCH_PADDING_DP = 34
    }

    private val gridRect = RectF()
    private val cells = Array(15) { RectF() }
    private val highlightRect = RectF()
    private var calibrating = true
    private var activeKeys: Set<Int> = emptySet()
    private var upcomingKeys: Set<Int> = emptySet()

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
        color = Color.argb(220, 255, 255, 255)
    }
    private val activeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(155, 18, 225, 215)
    }
    private val activeStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(4f)
        color = Color.rgb(51, 246, 232)
    }
    private val upcomingStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(3f)
        color = Color.argb(210, 255, 196, 72)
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
        textSize = dp(15f)
        isFakeBoldText = true
        setShadowLayer(dp(3f), 0f, dp(1f), Color.BLACK)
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

    fun setHighlights(active: Set<Int>, upcoming: Set<Int>) {
        activeKeys = active
        upcomingKeys = upcoming - active
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        rebuildCells()
        if (calibrating) {
            for (i in cells.indices) {
                canvas.drawRoundRect(cells[i], dp(10f), dp(10f), gridPaint)
                val baseline = cells[i].centerY() - (labelPaint.ascent() + labelPaint.descent()) / 2f
                canvas.drawText((i + 1).toString(), cells[i].centerX(), baseline, labelPaint)
            }
            val r = dp(9f)
            canvas.drawCircle(gridRect.left, gridRect.top, r, handlePaint)
            canvas.drawCircle(gridRect.right, gridRect.top, r, handlePaint)
            canvas.drawCircle(gridRect.left, gridRect.bottom, r, handlePaint)
            canvas.drawCircle(gridRect.right, gridRect.bottom, r, handlePaint)
            canvas.drawText("拖动网格并拉动四角", width / 2f, dp(22f), hintPaint)
        }

        upcomingKeys.filter { it in cells.indices }.forEach {
            canvas.drawRoundRect(cells[it], dp(10f), dp(10f), upcomingStroke)
        }
        activeKeys.filter { it in cells.indices }.forEach {
            val inset = dp(2f)
            highlightRect.set(cells[it])
            highlightRect.inset(inset, inset)
            canvas.drawRoundRect(highlightRect, dp(10f), dp(10f), activeFill)
            canvas.drawRoundRect(highlightRect, dp(10f), dp(10f), activeStroke)
        }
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
