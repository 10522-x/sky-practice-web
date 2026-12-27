package com.skypractice.overlay.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.skypractice.overlay.player.PracticeSong

@SuppressLint("ViewConstructor", "SetTextI18n")
class SongPickerView(
    context: Context,
    private val songs: List<PracticeSong>,
    private val selectedId: String?,
    private val skin: OverlaySkin = OverlaySkin.STARLIGHT,
    private val onSelect: (String) -> Unit,
    private val onPreview: (PracticeSong, () -> Unit) -> Unit,
    private val onStopPreview: () -> Unit,
    onImport: () -> Unit,
    onManage: () -> Unit,
    onClose: () -> Unit
) : LinearLayout(context) {
    private enum class Tab { ALL, MINE, SINGLE, BUILTIN }

    private val myCount = songs.count { it.imported }
    private val singleCount = songs.count { it.isSingleNoteOnly }
    private val builtInCount = songs.count { !it.imported }

    private val rows = LinearLayout(context).apply { orientation = VERTICAL }
    private val scroll = ScrollView(context).apply {
        isVerticalScrollBarEnabled = true
        addView(rows, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private val tabButtons = linkedMapOf<Tab, TextView>()
    // FIX: default to ALL (never singleOnly=true!) with imported songs pinned at the top!
    private var activeTab = Tab.ALL
    private var searchQuery = ""
    private var previewingSongId: String? = null
    private val palette = OverlayStyle.palette(skin)

    init {
        orientation = VERTICAL
        setPadding(dp(10), dp(8), dp(10), dp(10))
        background = rounded(OverlayStyle.withAlpha(palette.panelBg, 248), 12f, palette.panelBorder)
        elevation = dp(12).toFloat()

        val header = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(actionChip("导入") { onStopPreview(); onImport() }, LayoutParams(dp(50), dp(36)).apply { marginEnd = dp(5) })
        header.addView(actionChip("管理") { onStopPreview(); onManage() }, LayoutParams(dp(50), dp(36)).apply { marginEnd = dp(6) })
        header.addView(TextView(context).apply {
            text = "曲库 (${songs.size})"
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(palette.textPrimary)
            gravity = Gravity.CENTER_VERTICAL
        }, LayoutParams(0, dp(36), 1f))
        header.addView(TextView(context).apply {
            text = "×"
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(palette.textPrimary)
            background = rounded(palette.panelSurface, 8f)
            setOnClickListener { onStopPreview(); onClose() }
        }, LayoutParams(dp(36), dp(36)))
        addView(header, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)))

        // Search bar
        val searchBox = EditText(context).apply {
            hint = "搜索曲名 / 制谱者..."
            setHintTextColor(palette.textMuted)
            setTextColor(palette.textPrimary)
            textSize = 13f
            isSingleLine = true
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = rounded(palette.panelSurface, 8f)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    searchQuery = s?.toString().orEmpty().trim()
                    rebuildRows()
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })
        }
        addView(searchBox, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36)).apply {
            topMargin = dp(6)
            bottomMargin = dp(6)
        })

        // 4 Tabs: 我的 / 全部 / 单键 / 内置
        val tabsRow = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val tabDefs = listOf(
            Tab.MINE to "我的 $myCount",
            Tab.ALL to "全部 ${songs.size}",
            Tab.SINGLE to "单键 $singleCount",
            Tab.BUILTIN to "内置 $builtInCount"
        )
        tabDefs.forEachIndexed { idx, (tab, title) ->
            val btn = TextView(context).apply {
                text = title
                textSize = 11.5f
                gravity = Gravity.CENTER
                setTypeface(typeface, Typeface.BOLD)
                setOnClickListener {
                    if (activeTab != tab) {
                        activeTab = tab
                        rebuildRows()
                    }
                }
            }
            tabButtons[tab] = btn
            tabsRow.addView(btn, LayoutParams(0, dp(32), 1f).apply {
                if (idx < tabDefs.lastIndex) marginEnd = dp(4)
            })
        }
        addView(tabsRow, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38)))
        addView(scroll, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        rebuildRows()
    }

    private fun rebuildRows() {
        rows.removeAllViews()
        tabButtons.forEach { (tab, view) ->
            val active = tab == activeTab
            view.setTextColor(if (active) Color.rgb(16, 24, 30) else palette.textMuted)
            view.background = rounded(if (active) palette.primaryAccent else palette.panelSurface, 7f)
        }

        // Always pin imported songs at the top in ALL and SINGLE views!
        val ordered = songs.sortedByDescending { it.imported }
        val filtered = ordered.filter { song ->
            val tabMatch = when (activeTab) {
                Tab.ALL -> true
                Tab.MINE -> song.imported
                Tab.SINGLE -> song.isSingleNoteOnly
                Tab.BUILTIN -> !song.imported
            }
            val queryMatch = searchQuery.isEmpty() ||
                song.title.contains(searchQuery, ignoreCase = true) ||
                song.attribution.contains(searchQuery, ignoreCase = true)
            tabMatch && queryMatch
        }

        if (filtered.isEmpty()) {
            rows.addView(TextView(context).apply {
                text = if (activeTab == Tab.MINE) "还没有导入曲谱，点击左上角“导入”粘贴文字谱或分享码" else "没有匹配的曲目"
                textSize = 13f
                setTextColor(palette.textMuted)
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(24), dp(12), dp(24))
            }, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            return
        }

        var selectedRow: LinearLayout? = null
        filtered.forEach { song ->
            val selected = song.id == selectedId
            val isPreviewing = song.id == previewingSongId
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(7), dp(8), dp(7))
                background = rounded(
                    if (selected) palette.primaryAccent else palette.panelSurface,
                    8f
                )
            }

            val badge = if (song.imported) "【我的】" else if (song.isSingleNoteOnly) "单键" else "和弦"
            val mins = song.durationSec / 60
            val secs = (song.durationSec % 60).toString().padStart(2, '0')
            val info = TextView(context).apply {
                text = "$badge ${song.title}\n${song.difficultyLabel} · ${song.events.size}音 · $mins:$secs · ${song.attribution}"
                textSize = 12.5f
                setTextColor(if (selected) Color.rgb(16, 24, 30) else palette.textPrimary)
                setOnClickListener {
                    onStopPreview()
                    onSelect(song.id)
                }
            }
            row.addView(info, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            val auditionBtn = TextView(context).apply {
                text = if (isPreviewing) "■" else "🔊"
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(if (selected) Color.rgb(16, 24, 30) else palette.secondaryAccent)
                background = rounded(
                    if (selected) Color.argb(60, 0, 0, 0) else OverlayStyle.withAlpha(palette.panelBg, 180),
                    7f
                )
                setOnClickListener {
                    if (previewingSongId == song.id) {
                        previewingSongId = null
                        onStopPreview()
                        rebuildRows()
                    } else {
                        previewingSongId = song.id
                        rebuildRows()
                        onPreview(song) {
                            if (previewingSongId == song.id) {
                                previewingSongId = null
                                rebuildRows()
                            }
                        }
                    }
                }
            }
            row.addView(auditionBtn, LayoutParams(dp(36), dp(36)).apply { marginStart = dp(6) })

            if (selected) selectedRow = row
            rows.addView(row, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(5)
            })
        }

        scroll.scrollTo(0, 0)
        selectedRow?.let { row -> scroll.post { scroll.scrollTo(0, (row.top - dp(80)).coerceAtLeast(0)) } }
    }

    private fun actionChip(label: String, click: () -> Unit) = TextView(context).apply {
        text = label
        textSize = 12.5f
        gravity = Gravity.CENTER
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(palette.primaryAccent)
        background = rounded(palette.panelSurface, 7f)
        setOnClickListener { click() }
    }

    private fun rounded(fill: Int, radiusDp: Float, stroke: Int? = null) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(fill)
        cornerRadius = dp(radiusDp.toInt()).toFloat()
        stroke?.let { setStroke(dp(1), it) }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
