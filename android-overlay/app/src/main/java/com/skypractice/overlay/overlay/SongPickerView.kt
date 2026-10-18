package com.skypractice.overlay.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.skypractice.overlay.player.PracticeSong

@SuppressLint("ViewConstructor", "SetTextI18n")
class SongPickerView(
    context: Context,
    private val songs: List<PracticeSong>,
    private val selectedId: String?,
    private val onSelect: (String) -> Unit,
    onImport: () -> Unit,
    onManage: () -> Unit,
    onClose: () -> Unit
) : LinearLayout(context) {
    private val singleSongCount = songs.count { song -> song.events.all { it.keys.size == 1 } }
    private val rows = LinearLayout(context).apply { orientation = VERTICAL }
    private val scroll = ScrollView(context).apply {
        isVerticalScrollBarEnabled = true
        addView(rows, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    private val allButton: TextView
    private val singleButton: TextView
    private var singleOnly = true

    init {
        orientation = VERTICAL
        setPadding(dp(10), dp(8), dp(10), dp(10))
        background = rounded(Color.argb(250, 28, 33, 35), 8f)
        elevation = dp(12).toFloat()

        val header = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(context).apply {
            text = "导入"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(45, 194, 181))
            background = rounded(Color.rgb(47, 54, 56), 7f)
            setOnClickListener { onImport() }
        }, LayoutParams(dp(52), dp(40)).apply { marginEnd = dp(6) })
        header.addView(TextView(context).apply {
            text = "管理"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(45, 194, 181))
            background = rounded(Color.rgb(47, 54, 56), 7f)
            setOnClickListener { onManage() }
        }, LayoutParams(dp(52), dp(40)).apply { marginEnd = dp(6) })
        header.addView(TextView(context).apply {
            text = "曲库"
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.rgb(244, 247, 246))
            gravity = Gravity.CENTER_VERTICAL
        }, LayoutParams(0, dp(40), 1f))
        header.addView(TextView(context).apply {
            text = "×"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(244, 247, 246))
            background = rounded(Color.rgb(47, 54, 56), 7f)
            setOnClickListener { onClose() }
        }, LayoutParams(dp(40), dp(40)))
        addView(header, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)))

        val filters = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        allButton = filterButton("全部 ${songs.size}") { setSingleOnly(false) }
        singleButton = filterButton("单键 $singleSongCount") { setSingleOnly(true) }
        filters.addView(allButton, LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(4) })
        filters.addView(singleButton, LayoutParams(0, dp(36), 1f).apply { marginStart = dp(4) })
        addView(filters, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)))
        addView(scroll, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        rebuildRows()
    }

    private fun setSingleOnly(value: Boolean) {
        if (singleOnly == value) return
        singleOnly = value
        rebuildRows()
    }

    private fun rebuildRows() {
        rows.removeAllViews()
        styleFilter(allButton, !singleOnly)
        styleFilter(singleButton, singleOnly)
        var selectedRow: TextView? = null
        val filtered = songs.filter { !singleOnly || it.events.all { event -> event.keys.size == 1 } }
        if (filtered.isEmpty()) {
            rows.addView(TextView(context).apply {
                text = "暂无曲目，点击上方“导入”或“管理”"
                textSize = 13f
                setTextColor(Color.rgb(192, 202, 199))
                gravity = Gravity.CENTER
            }, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(80)))
        }
        filtered.forEach { song ->
                val selected = song.id == selectedId
                val single = song.events.all { it.keys.size == 1 }
                val row = TextView(context).apply {
                    text = "${if (single) "单键" else "和弦"} · ${song.title}\n制谱：${song.attribution}"
                    textSize = 13f
                    setTextColor(if (selected) Color.rgb(18, 29, 29) else Color.rgb(232, 237, 235))
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    gravity = Gravity.CENTER_VERTICAL
                    background = rounded(
                        if (selected) Color.rgb(45, 194, 181) else Color.rgb(47, 54, 56),
                        6f
                    )
                    setOnClickListener { onSelect(song.id) }
                }
                if (selected) selectedRow = row
                rows.addView(row, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(58)).apply {
                    bottomMargin = dp(5)
                })
            }
        scroll.scrollTo(0, 0)
        selectedRow?.let { row -> scroll.post { scroll.scrollTo(0, (row.top - dp(90)).coerceAtLeast(0)) } }
    }

    private fun filterButton(label: String, click: () -> Unit) = TextView(context).apply {
        text = label
        textSize = 12f
        gravity = Gravity.CENTER
        setTypeface(typeface, Typeface.BOLD)
        setOnClickListener { click() }
    }

    private fun styleFilter(view: TextView, active: Boolean) {
        view.setTextColor(if (active) Color.rgb(18, 29, 29) else Color.rgb(192, 202, 199))
        view.background = rounded(if (active) Color.rgb(45, 194, 181) else Color.rgb(47, 54, 56), 7f)
    }

    private fun rounded(fill: Int, radiusDp: Float) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(fill)
        cornerRadius = dp(radiusDp.toInt()).toFloat()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
