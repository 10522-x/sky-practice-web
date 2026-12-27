package com.skypractice.overlay

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.skypractice.overlay.overlay.OverlayService
import com.skypractice.overlay.player.PracticeSong
import com.skypractice.overlay.player.SkyAudioSynth
import com.skypractice.overlay.player.SkyInstrument
import com.skypractice.overlay.player.SongCatalog
import com.skypractice.overlay.player.SongImportParser
import com.skypractice.overlay.player.SongRepository
import com.skypractice.overlay.player.SpzCodec
import com.skypractice.overlay.player.TextNotationParser

@SuppressLint("SetTextI18n")
class SongManagerActivity : Activity() {
    companion object {
        const val EXTRA_FROM_OVERLAY = "from_overlay"
        const val EXTRA_OPEN_IMPORT = "open_import"
        const val EXTRA_OPEN_PASTE = "open_paste"
        private const val PICK_SHEETS = 1001
        private const val SAVE_BACKUP = 1002
        private const val MAX_FILE_BYTES = 2_000_000
    }

    private lateinit var repository: SongRepository
    private lateinit var audioSynth: SkyAudioSynth
    private lateinit var rows: LinearLayout
    private lateinit var countLabel: TextView
    private lateinit var corruptBanner: LinearLayout
    private lateinit var corruptBannerText: TextView
    private lateinit var undoButton: Button
    private val tabButtons = linkedMapOf<String, Button>()
    private var fromOverlay = false
    private var pickingFiles = false
    private var filter = "我的"
    private var search = ""
    private var undoSong: PracticeSong? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = SongRepository(this)
        audioSynth = SkyAudioSynth(initialInstrument = SkyInstrument.PIANO)
        fromOverlay = intent.getBooleanExtra(EXTRA_FROM_OVERLAY, false)
        // Show "我的" by default when user has imported songs, otherwise show "内置"
        filter = if (repository.importedSongs().isNotEmpty()) "我的" else "内置"
        setContentView(buildContent())
        rebuildRows()
        handleLaunchIntent(intent)
    }

    override fun onNewIntent(newIntent: Intent) {
        super.onNewIntent(newIntent)
        setIntent(newIntent)
        handleLaunchIntent(newIntent)
    }

    override fun onStart() {
        super.onStart()
        if (fromOverlay) startService(Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_SUSPEND_TOOLS))
    }

    override fun onStop() {
        audioSynth.stopPreview()
        if (fromOverlay && !pickingFiles) {
            startService(Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_RESUME_TOOLS))
        }
        super.onStop()
    }

    override fun onDestroy() {
        audioSynth.release()
        super.onDestroy()
    }

    private fun handleLaunchIntent(incoming: Intent) {
        window.decorView.post {
            when {
                incoming.getBooleanExtra(EXTRA_OPEN_PASTE, false) -> showQuickPasteDialog()
                incoming.getBooleanExtra(EXTRA_OPEN_IMPORT, false) -> chooseFiles()
                isSkyPracticeDeepLink(incoming) -> handleDeepLink(incoming.data!!)
                hasIncomingSheet(incoming) -> importIncomingIntent(incoming)
            }
        }
    }

    private fun buildContent(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setBackgroundColor(Color.rgb(243, 246, 245))
        }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(this).apply {
            text = "曲库管理"
            textSize = 22f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.rgb(24, 44, 44))
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        header.addView(button("完成") { finish() }, LinearLayout.LayoutParams(dp(72), dp(42)))
        root.addView(header)

        // Read-only corruption warning banner (hidden unless libraryUnreadable)
        corruptBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = rounded(Color.rgb(254, 236, 224), 10f, Color.rgb(228, 152, 108))
            visibility = View.GONE
        }
        corruptBannerText = TextView(this).apply {
            textSize = 12.5f
            setTextColor(Color.rgb(142, 54, 18))
        }
        corruptBanner.addView(corruptBannerText)
        corruptBanner.addView(
            button("我已了解，重置损坏曲库（保留 .bak 备份）") { confirmResetCorruptLibrary() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38)).apply { topMargin = dp(6) }
        )
        root.addView(
            corruptBanner,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        )

        // Primary paste CTA + file import row
        val primaryRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        primaryRow.addView(
            button("📋 粘贴文字谱 / 分享码", primary = true) { showQuickPasteDialog() },
            LinearLayout.LayoutParams(0, dp(44), 1.45f).apply { marginEnd = dp(6) }
        )
        primaryRow.addView(
            button("导入文件") { chooseFiles() },
            LinearLayout.LayoutParams(0, dp(44), 1f)
        )
        root.addView(primaryRow)

        val secondaryRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        secondaryRow.addView(button("导出备份") { exportBackup() }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) })
        secondaryRow.addView(button("恢复内置") { confirmRestoreAll() }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) })
        undoButton = button("撤销") { undo() }.apply { isEnabled = false }
        secondaryRow.addView(undoButton, LinearLayout.LayoutParams(dp(64), dp(40)))
        root.addView(secondaryRow)

        val tabs = LinearLayout(this).apply { setPadding(0, dp(10), 0, dp(8)) }
        listOf("我的", "内置", "已隐藏").forEachIndexed { idx, name ->
            val btn = button(name) { filter = name; rebuildRows() }
            tabButtons[name] = btn
            tabs.addView(btn, LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                if (idx < 2) marginEnd = dp(4)
            })
        }
        root.addView(tabs)

        root.addView(EditText(this).apply {
            hint = "搜索曲名或制谱者"
            textSize = 14.5f
            isSingleLine = true
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = rounded(Color.WHITE, 8f, Color.rgb(206, 214, 212))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    search = s?.toString().orEmpty().trim()
                    rebuildRows()
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)))

        countLabel = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.rgb(87, 100, 97))
            setPadding(0, dp(8), 0, dp(8))
        }
        root.addView(countLabel)
        rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(this).apply { addView(rows) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return root
    }

    private fun rebuildRows() {
        rows.removeAllViews()
        val imported = repository.importedSongs()
        if (repository.libraryUnreadable) {
            corruptBanner.visibility = View.VISIBLE
            corruptBannerText.text =
                "⚠ 检测到本地曲库文件损坏（${repository.lastLoadError ?: "格式错误"}）。已自动备份为 imported_songs.corrupt.bak 并开启只读保护，防止覆盖原数据。"
        } else {
            corruptBanner.visibility = View.GONE
        }

        tabButtons.forEach { (name, btn) ->
            val active = name == filter
            btn.setTextColor(if (active) Color.WHITE else Color.rgb(24, 75, 72))
            btn.background = rounded(if (active) Color.rgb(22, 138, 130) else Color.WHITE, 8f, Color.rgb(200, 210, 208))
        }

        val songs = when (filter) {
            "我的" -> imported
            "已隐藏" -> repository.hiddenSongs()
            else -> repository.visibleSongs().filterNot { it.imported }
        }.filter { search.isEmpty() || it.title.contains(search, true) || it.attribution.contains(search, true) }

        countLabel.text = "$filter · ${songs.size} 首"
        if (songs.isEmpty()) {
            rows.addView(TextView(this).apply {
                text = if (filter == "我的") "还没有导入曲谱\n点击上方「粘贴文字谱 / 分享码」或「导入文件」" else "这里暂无曲目"
                textSize = 14.5f
                gravity = Gravity.CENTER
                setTextColor(Color.rgb(87, 100, 97))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(108)))
        }
        songs.forEach { song ->
            val mins = song.durationSec / 60
            val secs = (song.durationSec % 60).toString().padStart(2, '0')
            val typeLabel = if (song.isSingleNoteOnly) "单键" else "和弦"
            rows.addView(TextView(this).apply {
                text = "${song.title}   ${song.difficultyLabel}\n$typeLabel · ${song.events.size} 音符 · $mins:$secs · 制谱：${song.attribution}"
                textSize = 14f
                setTextColor(Color.rgb(24, 44, 44))
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = rounded(Color.WHITE, 10f, Color.rgb(218, 224, 222))
                setOnClickListener { showSongActions(song) }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            })
        }
    }

    private fun showSongActions(song: PracticeSong) {
        val choices = when {
            filter == "已隐藏" -> arrayOf("恢复到曲库")
            song.imported -> arrayOf(
                "📋 复制 SPZ1 分享码",
                "🔊 试听前 4 秒",
                "✨ 悬浮窗直接练这首",
                "🎹 在虚拟琴房练习",
                "修改名称和制谱者",
                "删除曲目"
            )
            else -> arrayOf(
                "🔊 试听前 4 秒",
                "✨ 悬浮窗直接练这首",
                "🎹 在虚拟琴房练习",
                "📋 复制 SPZ1 分享码",
                "从曲库隐藏"
            )
        }
        AlertDialog.Builder(this).setTitle(song.title).setItems(choices) { _, which ->
            when {
                filter == "已隐藏" -> {
                    repository.restoreBuiltIn(song.id)
                    rebuildRows()
                }
                song.imported -> when (which) {
                    0 -> copySpzShareCode(song)
                    1 -> auditionSong(song)
                    2 -> launchOverlayWithSong(song)
                    3 -> launchVirtualPadWithSong(song)
                    4 -> editSong(song)
                    5 -> confirmRemove(song, false)
                }
                else -> when (which) {
                    0 -> auditionSong(song)
                    1 -> launchOverlayWithSong(song)
                    2 -> launchVirtualPadWithSong(song)
                    3 -> copySpzShareCode(song)
                    4 -> confirmRemove(song, true)
                }
            }
        }.show()
    }

    private fun copySpzShareCode(song: PracticeSong) {
        try {
            val code = SpzCodec.encode(song, bpm = 0, compress = true)
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("SkyPractice SPZ1", code))
            Toast.makeText(this, "已复制分享码（${code.length} 字符）", Toast.LENGTH_SHORT).show()
            AlertDialog.Builder(this)
                .setTitle("已复制 SPZ1 分享码")
                .setMessage("曲名：${song.title}\n长度：${code.length} 字符\n\n可直接发到微信/QQ/小红书，好友复制后粘贴进云间练琴或网页工坊即可秒导入！\n\n${code.take(96)}${if (code.length > 96) "..." else ""}")
                .setPositiveButton("太棒了", null)
                .show()
        } catch (error: Exception) {
            showError(error.message ?: "生成分享码失败")
        }
    }

    private fun auditionSong(song: PracticeSong) {
        Toast.makeText(this, "正在试听：${song.title}", Toast.LENGTH_SHORT).show()
        audioSynth.previewSong(song.events, maxMs = 4500L)
    }

    private fun launchOverlayWithSong(song: PracticeSong) {
        if (!Settings.canDrawOverlays(this)) {
            showError("尚未开启悬浮窗权限，请先在首页开启「显示在其他应用上层」权限")
            return
        }
        startForegroundService(
            Intent(this, OverlayService::class.java)
                .setAction(OverlayService.ACTION_START)
                .putExtra(OverlayService.EXTRA_SONG_ID, song.id)
        )
        moveTaskToBack(true)
    }

    private fun launchVirtualPadWithSong(song: PracticeSong) {
        startActivity(
            Intent(this, VirtualPadActivity::class.java)
                .putExtra(VirtualPadActivity.EXTRA_SONG_ID, song.id)
        )
    }

    /**
     * Interactive Quick Paste Dialog supporting Wild Text Notation (6 dialects + 3 pitch modes) & SPZ1 share codes
     * with live preview and instant 4-second audio audition!
     */
    private fun showQuickPasteDialog(prefillText: String = "") {
        var currentMode = TextNotationParser.Mode.AUTO
        var currentBpm = 96
        var parsedSong: PracticeSong? = null

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(6))
        }

        val titleInput = EditText(this).apply {
            hint = "曲名（可留空自动识别）"
            textSize = 14f
            isSingleLine = true
        }
        box.addView(titleInput)

        val pasteInput = EditText(this).apply {
            hint = "粘贴文字谱（如 1 2 3 5 / A1 B3 C5 / Y U I / 哆来咪）或 SPZ1 分享码..."
            textSize = 13.5f
            minLines = 4
            maxLines = 7
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            if (prefillText.isNotBlank()) setText(prefillText)
        }
        box.addView(pasteInput)

        val quickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(6))
        }
        val clipBtn = smallDialogButton("从剪贴板粘贴") {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            val clipText = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
            if (clipText.isBlank()) {
                Toast.makeText(this, "剪贴板为空", Toast.LENGTH_SHORT).show()
            } else {
                pasteInput.setText(clipText)
            }
        }
        val bpmBtn = smallDialogButton("速度 ${currentBpm} BPM") {}
        val auditionBtn = smallDialogButton("🔊 试听 4 秒") {}
        quickRow.addView(clipBtn, LinearLayout.LayoutParams(0, dp(36), 1.15f).apply { marginEnd = dp(4) })
        quickRow.addView(bpmBtn, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(4) })
        quickRow.addView(auditionBtn, LinearLayout.LayoutParams(0, dp(36), 1f))
        box.addView(quickRow)

        // 3-Mode instant pitch reading toggle
        val modeLabel = TextView(this).apply {
            text = "听着怪怪的？切换音高读法："
            textSize = 12f
            setTextColor(Color.rgb(78, 92, 92))
            setPadding(0, dp(2), 0, dp(4))
        }
        box.addView(modeLabel)

        val modeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val modeDefs = listOf(
            TextNotationParser.Mode.SKY_LOW to "低音起始",
            TextNotationParser.Mode.STANDARD_MID to "中音起始",
            TextNotationParser.Mode.INDEX_15 to "1~15直读"
        )
        val modeButtons = linkedMapOf<TextNotationParser.Mode, TextView>()

        val previewStatus = TextView(this).apply {
            text = "粘贴曲谱后自动解析"
            textSize = 12.5f
            setTextColor(Color.rgb(22, 112, 104))
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = rounded(Color.rgb(232, 245, 242), 8f)
        }

        fun updateModeButtonStyles(resolved: TextNotationParser.Mode?) {
            modeButtons.forEach { (m, btn) ->
                val active = (currentMode == m) || (currentMode == TextNotationParser.Mode.AUTO && resolved == m)
                btn.setTextColor(if (active) Color.WHITE else Color.rgb(32, 68, 68))
                btn.background = rounded(if (active) Color.rgb(22, 138, 130) else Color.rgb(236, 242, 241), 7f)
            }
        }

        fun reparse(autoAudition: Boolean = false) {
            val raw = pasteInput.text?.toString().orEmpty().trim()
            val fallbackTitle = titleInput.text?.toString().orEmpty().trim().ifBlank { "文字曲谱" }
            if (raw.isEmpty()) {
                parsedSong = null
                previewStatus.text = "粘贴文字谱、JSON 或 SPZ1 分享码后将自动识别"
                updateModeButtonStyles(null)
                return
            }
            try {
                if (SpzCodec.containsSpz(raw)) {
                    val decoded = SpzCodec.decodeFull(raw)
                    val song = if (titleInput.text.isNotBlank()) decoded.song.copy(title = fallbackTitle) else decoded.song
                    parsedSong = song
                    previewStatus.text =
                        "✓ 已识别 SPZ1 分享码 · ${song.title}\n${song.difficultyLabel} · ${song.events.size} 音符 · 制谱：${song.attribution}"
                    updateModeButtonStyles(null)
                } else if (raw.startsWith("{")) {
                    val song = SongImportParser.parse(raw, fallbackTitle).first()
                    parsedSong = song
                    previewStatus.text =
                        "✓ 已识别 JSON 曲谱 · ${song.title}\n${song.difficultyLabel} · ${song.events.size} 音符"
                    updateModeButtonStyles(null)
                } else {
                    val result = TextNotationParser.parse(raw, mode = currentMode, bpm = currentBpm, fallbackTitle = fallbackTitle)
                    val song = if (titleInput.text.isNotBlank()) result.song.copy(title = fallbackTitle) else result.song
                    parsedSong = song
                    previewStatus.text =
                        "✓ ${result.dialect.label} (${result.resolvedMode.label}) · ${song.title}\n" +
                            "${song.difficultyLabel} · ${song.events.size} 音符 · ${song.durationSec}秒 · ${result.bpm} BPM"
                    updateModeButtonStyles(result.resolvedMode)
                }
                if (autoAudition) {
                    parsedSong?.let { audioSynth.previewSong(it.events, maxMs = 4000L) }
                }
            } catch (error: Exception) {
                parsedSong = null
                previewStatus.text = "⚠ ${error.message ?: "暂未识别到有效音符"}"
                updateModeButtonStyles(null)
            }
        }

        modeDefs.forEachIndexed { idx, (m, label) ->
            val btn = smallDialogButton(label) {
                currentMode = m
                reparse(autoAudition = true)
            }
            modeButtons[m] = btn
            modeRow.addView(btn, LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                if (idx < modeDefs.lastIndex) marginEnd = dp(4)
            })
        }
        box.addView(modeRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38)).apply {
            bottomMargin = dp(6)
        })
        box.addView(previewStatus, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        bpmBtn.setOnClickListener {
            val presets = listOf(72, 84, 96, 112, 128, 144)
            val nextIdx = (presets.indexOf(currentBpm) + 1) % presets.size
            currentBpm = presets[nextIdx]
            bpmBtn.text = "速度 $currentBpm BPM"
            reparse(autoAudition = false)
        }
        auditionBtn.setOnClickListener {
            val s = parsedSong
            if (s == null) {
                Toast.makeText(this, "请先粘贴有效曲谱", Toast.LENGTH_SHORT).show()
            } else {
                audioSynth.previewSong(s.events, maxMs = 4200L)
            }
        }

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = reparse(false)
            override fun afterTextChanged(s: Editable?) = Unit
        }
        pasteInput.addTextChangedListener(watcher)
        titleInput.addTextChangedListener(watcher)
        reparse(false)

        AlertDialog.Builder(this)
            .setTitle("粘贴文字谱 / SPZ1 分享码")
            .setView(ScrollView(this).apply { addView(box) })
            .setNegativeButton("取消") { _, _ -> audioSynth.stopPreview() }
            .setNeutralButton("仅保存") { _, _ ->
                audioSynth.stopPreview()
                val song = parsedSong
                if (song == null) {
                    showError("未解析出有效曲谱")
                    return@setNeutralButton
                }
                savePastedSong(song, launchPractice = false)
            }
            .setPositiveButton("保存并去练琴") { _, _ ->
                audioSynth.stopPreview()
                val song = parsedSong
                if (song == null) {
                    showError("未解析出有效曲谱")
                    return@setPositiveButton
                }
                savePastedSong(song, launchPractice = true)
            }
            .setOnDismissListener { audioSynth.stopPreview() }
            .show()
    }

    private fun savePastedSong(song: PracticeSong, launchPractice: Boolean) {
        try {
            val added = repository.add(listOf(song))
            filter = "我的"
            rebuildRows()
            val msg = if (added > 0) "已保存到「我的曲库」：${song.title}" else "曲库中已存在相同曲谱，已直接定位"
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            if (launchPractice) {
                if (Settings.canDrawOverlays(this)) {
                    launchOverlayWithSong(song)
                } else {
                    launchVirtualPadWithSong(song)
                }
            }
        } catch (error: Exception) {
            showError(error.message ?: "保存失败")
        }
    }

    private fun isSkyPracticeDeepLink(incoming: Intent): Boolean {
        val data = incoming.data ?: return false
        return data.scheme.equals("skypractice", ignoreCase = true)
    }

    private fun handleDeepLink(uri: Uri) {
        val payload = uri.getQueryParameter("d") ?: uri.toString()
        if (SpzCodec.containsSpz(payload)) {
            try {
                val song = SpzCodec.decode(payload)
                val existing = repository.importedSongs().map { it.id }.toSet()
                if (song.id in existing) {
                    filter = "我的"
                    rebuildRows()
                    AlertDialog.Builder(this)
                        .setTitle("曲谱已在曲库中")
                        .setMessage("${song.title}\n是否立即开始练习？")
                        .setNegativeButton("取消", null)
                        .setNeutralButton("虚拟琴房") { _, _ -> launchVirtualPadWithSong(song) }
                        .setPositiveButton("悬浮窗练琴") { _, _ -> launchOverlayWithSong(song) }
                        .show()
                } else {
                    showImportPreview(listOf(song), emptyList())
                }
            } catch (error: Exception) {
                showError("分享链接解析失败：${error.message ?: "格式错误"}")
            }
        } else {
            showQuickPasteDialog(payload)
        }
    }

    private fun editSong(song: PracticeSong) {
        val inputs = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), 0, dp(18), 0) }
        val title = EditText(this).apply { setText(song.title); hint = "曲名"; isSingleLine = true }
        val author = EditText(this).apply { setText(song.attribution); hint = "制谱者"; isSingleLine = true }
        inputs.addView(title)
        inputs.addView(author)
        AlertDialog.Builder(this).setTitle("修改曲目信息").setView(inputs)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存") { _, _ ->
                try {
                    repository.edit(song.id, title.text.toString(), author.text.toString())
                    rebuildRows()
                } catch (error: Exception) {
                    showError(error.message ?: "保存失败")
                }
            }.show()
    }

    private fun confirmRemove(song: PracticeSong, builtIn: Boolean) {
        AlertDialog.Builder(this).setTitle(if (builtIn) "隐藏曲目？" else "删除导入曲目？")
            .setMessage(song.title)
            .setNegativeButton("取消", null)
            .setPositiveButton(if (builtIn) "隐藏" else "删除") { _, _ ->
                try {
                    if (builtIn) repository.hideBuiltIn(song.id) else repository.deleteImported(song.id)
                    undoSong = song
                    undoButton.isEnabled = true
                    rebuildRows()
                } catch (error: Exception) {
                    showError(error.message ?: "操作失败")
                }
            }.show()
    }

    private fun confirmResetCorruptLibrary() {
        AlertDialog.Builder(this)
            .setTitle("重置损坏的本地曲库？")
            .setMessage("原文件已安全备份在应用私有目录的 imported_songs.corrupt.bak 中。重置后即可重新导入新曲谱。")
            .setNegativeButton("取消", null)
            .setPositiveButton("确认重置") { _, _ ->
                repository.resetCorruptedLibrary()
                rebuildRows()
                Toast.makeText(this, "已重置曲库，恢复写入", Toast.LENGTH_SHORT).show()
            }.show()
    }

    private fun undo() {
        val song = undoSong ?: return
        try {
            if (song.imported) repository.add(listOf(song)) else repository.restoreBuiltIn(song.id)
            undoSong = null
            undoButton.isEnabled = false
            rebuildRows()
        } catch (error: Exception) {
            showError(error.message ?: "撤销失败")
        }
    }

    private fun confirmRestoreAll() {
        AlertDialog.Builder(this).setTitle("恢复全部内置曲目？")
            .setNegativeButton("取消", null)
            .setPositiveButton("恢复") { _, _ -> repository.restoreAllBuiltIn(); rebuildRows() }
            .show()
    }

    private fun chooseFiles() {
        pickingFiles = true
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }, PICK_SHEETS)
        } catch (error: Exception) {
            pickingFiles = false
            showError(error.message ?: "无法打开文件选择器")
        }
    }

    @Deprecated("Uses the platform file picker without an AndroidX dependency")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == SAVE_BACKUP) {
            if (resultCode == RESULT_OK && data?.data != null) {
                try {
                    contentResolver.openOutputStream(data.data!!)?.use { output ->
                        output.write(repository.exportImportedBackup().toByteArray(Charsets.UTF_8))
                    } ?: throw IllegalArgumentException("无法写入备份文件")
                    Toast.makeText(this, "备份已导出", Toast.LENGTH_SHORT).show()
                } catch (error: Exception) {
                    showError(error.message ?: "导出失败")
                }
            }
            return
        }
        if (requestCode != PICK_SHEETS) return
        pickingFiles = false
        if (resultCode != RESULT_OK || data == null) return
        val uris = linkedSetOf<Uri>()
        data.data?.let { uris.add(it) }
        data.clipData?.let { clip -> for (index in 0 until clip.itemCount) uris.add(clip.getItemAt(index).uri) }
        importUris(uris)
    }

    private fun importIncomingIntent(incoming: Intent) {
        val uris = linkedSetOf<Uri>()
        incoming.data?.let { uris.add(it) }
        sharedUri(incoming)?.let { uris.add(it) }
        if (uris.isNotEmpty()) {
            importUris(uris)
            return
        }
        incoming.getStringExtra(Intent.EXTRA_TEXT)?.let { text ->
            if (SpzCodec.containsSpz(text)) {
                importText("分享曲谱", text)
            } else {
                showQuickPasteDialog(text)
            }
        }
    }

    private fun importUris(uris: Set<Uri>) {
        val existing = repository.importedSongs().map { it.id }.toSet() +
            SongCatalog.load(this).map { SongImportParser.contentId(it.events) }
        val candidates = mutableListOf<PracticeSong>()
        val errors = mutableListOf<String>()
        uris.forEach { uri ->
            var name = "曲谱"
            try {
                name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                } ?: "曲谱"
                require(name.endsWith(".json", true) || name.endsWith(".txt", true)) { "仅支持 TXT/JSON 文件" }
                val bytes = contentResolver.openInputStream(uri)?.use { stream ->
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        require(output.size() <= MAX_FILE_BYTES) { "文件超过 2 MB" }
                    }
                    output.toByteArray()
                } ?: throw IllegalArgumentException("无法读取文件")
                val text = decodeText(bytes)
                collectCandidates(SongImportParser.parse(text, name.substringBeforeLast('.')), existing, candidates, errors)
            } catch (error: Exception) {
                errors.add("$name：${error.message ?: "格式错误"}")
            }
        }
        showImportPreview(candidates, errors)
    }

    private fun importText(name: String, text: String) {
        val existing = repository.importedSongs().map { it.id }.toSet() +
            SongCatalog.load(this).map { SongImportParser.contentId(it.events) }
        val candidates = mutableListOf<PracticeSong>()
        val errors = mutableListOf<String>()
        try {
            collectCandidates(SongImportParser.parse(text, name), existing, candidates, errors)
        } catch (error: Exception) {
            errors.add("$name：${error.message ?: "格式错误"}")
        }
        showImportPreview(candidates, errors)
    }

    private fun collectCandidates(
        songs: List<PracticeSong>,
        existing: Set<String>,
        candidates: MutableList<PracticeSong>,
        errors: MutableList<String>
    ) {
        songs.forEach { song ->
            if (song.id in existing || candidates.any { it.id == song.id }) errors.add("${song.title}：曲目已存在")
            else candidates.add(song)
        }
    }

    private fun showImportPreview(candidates: List<PracticeSong>, errors: List<String>) {
        if (candidates.isEmpty()) {
            showError(if (errors.isEmpty()) "没有选中曲谱" else errors.take(5).joinToString("\n"))
            return
        }
        previewImport(candidates, errors)
    }

    private fun previewImport(candidates: List<PracticeSong>, errors: List<String>) {
        val selected = BooleanArray(candidates.size) { true }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(12), 0) }
        if (errors.isNotEmpty()) list.addView(TextView(this).apply {
            text = "跳过 ${errors.size} 项：${errors.take(3).joinToString("；")}"
            textSize = 12f
            setPadding(0, dp(8), 0, dp(8))
            setTextColor(Color.rgb(153, 74, 28))
        })
        candidates.forEachIndexed { index, song ->
            val length = song.durationSec
            list.addView(CheckBox(this).apply {
                text = "${song.title} · ${song.difficultyLabel}\n${song.attribution} · ${song.events.size} 音符 · ${length / 60}:${(length % 60).toString().padStart(2, '0')} · ${if (song.isSingleNoteOnly) "单键" else "含和弦"}"
                textSize = 13f
                isChecked = true
                setOnCheckedChangeListener { _, checked -> selected[index] = checked }
            })
        }
        AlertDialog.Builder(this).setTitle("确认导入 ${candidates.size} 首")
            .setView(ScrollView(this).apply { addView(list) })
            .setNegativeButton("取消", null)
            .setNeutralButton("🔊 试听首曲") { _, _ ->
                audioSynth.previewSong(candidates.first().events, maxMs = 4200L)
                previewImport(candidates, errors)
            }
            .setPositiveButton("导入") { _, _ ->
                try {
                    val toAdd = candidates.filterIndexed { index, _ -> selected[index] }
                    val count = repository.add(toAdd)
                    filter = "我的"
                    rebuildRows()
                    val firstSong = toAdd.firstOrNull()
                    val doneDialog = AlertDialog.Builder(this)
                        .setTitle("导入完成")
                        .setMessage("已导入 $count 首曲目${if (errors.isEmpty()) "" else "，跳过 ${errors.size} 项"}")
                        .setPositiveButton("留在曲库", null)
                    if (firstSong != null) {
                        doneDialog.setNeutralButton("去虚拟琴房练") { _, _ -> launchVirtualPadWithSong(firstSong) }
                    }
                    doneDialog.show()
                } catch (error: Exception) {
                    showError(error.message ?: "导入失败")
                }
            }.show()
    }

    private fun exportBackup() {
        if (repository.importedSongs().isEmpty()) {
            showError("当前没有可导出的导入曲目")
            return
        }
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "skypractice-backup.sky-pack.json")
        }, SAVE_BACKUP)
    }

    private fun hasIncomingSheet(incoming: Intent): Boolean =
        incoming.action == Intent.ACTION_VIEW ||
            incoming.action == Intent.ACTION_SEND ||
            sharedUri(incoming) != null

    @Suppress("DEPRECATION")
    private fun sharedUri(incoming: Intent): Uri? =
        incoming.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri

    private fun decodeText(bytes: ByteArray): String = when {
        bytes.size >= 2 && bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte() ->
            String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        bytes.size >= 2 && bytes[0] == 0xfe.toByte() && bytes[1] == 0xff.toByte() ->
            String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        else -> String(bytes, Charsets.UTF_8)
    }

    private fun showError(message: String) {
        AlertDialog.Builder(this).setTitle("提示").setMessage(message).setPositiveButton("确定", null).show()
    }

    private fun button(label: String, primary: Boolean = false, click: () -> Unit) = Button(this).apply {
        text = label
        textSize = 13f
        isAllCaps = false
        setPadding(dp(8), 0, dp(8), 0)
        setTextColor(if (primary) Color.WHITE else Color.rgb(24, 75, 72))
        background = rounded(if (primary) Color.rgb(22, 138, 130) else Color.WHITE, 8f, Color.rgb(200, 210, 208))
        setOnClickListener { click() }
    }

    private fun smallDialogButton(label: String, click: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 12f
        gravity = Gravity.CENTER
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(Color.rgb(22, 78, 76))
        background = rounded(Color.rgb(232, 242, 240), 7f)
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
