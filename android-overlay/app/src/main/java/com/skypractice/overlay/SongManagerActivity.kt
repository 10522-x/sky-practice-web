package com.skypractice.overlay

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Editable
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
import com.skypractice.overlay.overlay.OverlayService
import com.skypractice.overlay.player.PracticeSong
import com.skypractice.overlay.player.SongImportParser
import com.skypractice.overlay.player.SongRepository
import com.skypractice.overlay.player.SongCatalog

@SuppressLint("SetTextI18n")
class SongManagerActivity : Activity() {
    companion object {
        const val EXTRA_FROM_OVERLAY = "from_overlay"
        const val EXTRA_OPEN_IMPORT = "open_import"
        private const val PICK_SHEETS = 1001
        private const val MAX_FILE_BYTES = 2_000_000
    }

    private lateinit var repository: SongRepository
    private lateinit var rows: LinearLayout
    private lateinit var countLabel: TextView
    private lateinit var undoButton: Button
    private var fromOverlay = false
    private var pickingFiles = false
    private var filter = "内置"
    private var search = ""
    private var undoSong: PracticeSong? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = SongRepository(this)
        fromOverlay = intent.getBooleanExtra(EXTRA_FROM_OVERLAY, false)
        setContentView(buildContent())
        rebuildRows()
        if (intent.getBooleanExtra(EXTRA_OPEN_IMPORT, false)) window.decorView.post { chooseFiles() }
    }

    override fun onStart() {
        super.onStart()
        if (fromOverlay) startService(Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_SUSPEND_TOOLS))
    }

    override fun onStop() {
        if (fromOverlay && !pickingFiles) {
            startService(Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_RESUME_TOOLS))
        }
        super.onStop()
    }

    private fun buildContent(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setBackgroundColor(Color.rgb(243, 246, 245))
        }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(this).apply {
            text = "曲库管理"
            textSize = 22f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.rgb(24, 44, 44))
        }, LinearLayout.LayoutParams(0, dp(52), 1f))
        header.addView(button("完成") { finish() }, LinearLayout.LayoutParams(dp(76), dp(44)))
        root.addView(header)

        val actions = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        actions.addView(button("导入曲谱") { chooseFiles() }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(6) })
        actions.addView(button("恢复内置") { confirmRestoreAll() }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(6) })
        undoButton = button("撤销") { undo() }.apply { isEnabled = false }
        actions.addView(undoButton, LinearLayout.LayoutParams(dp(60), dp(44)))
        root.addView(actions)

        val tabs = LinearLayout(this).apply { setPadding(0, dp(10), 0, dp(8)) }
        listOf("内置", "我的", "已隐藏").forEach { name ->
            tabs.addView(button(name) { filter = name; rebuildRows() }, LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                marginEnd = dp(4)
            })
        }
        root.addView(tabs)

        root.addView(EditText(this).apply {
            hint = "搜索曲名或制谱者"
            textSize = 15f
            isSingleLine = true
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    search = s?.toString().orEmpty().trim()
                    rebuildRows()
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))

        countLabel = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.rgb(87, 100, 97))
            setPadding(0, dp(10), 0, dp(10))
        }
        root.addView(countLabel)
        rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(this).apply { addView(rows) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return root
    }

    private fun rebuildRows() {
        rows.removeAllViews()
        val songs = when (filter) {
            "我的" -> repository.importedSongs()
            "已隐藏" -> repository.hiddenSongs()
            else -> repository.visibleSongs().filterNot { it.imported }
        }.filter { search.isEmpty() || it.title.contains(search, true) || it.attribution.contains(search, true) }
        countLabel.text = "$filter · ${songs.size} 首"
        if (songs.isEmpty()) {
            rows.addView(TextView(this).apply {
                text = if (filter == "我的") "还没有导入曲谱" else "这里暂无曲目"
                textSize = 15f
                gravity = Gravity.CENTER
                setTextColor(Color.rgb(87, 100, 97))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(100)))
        }
        songs.forEach { song ->
            rows.addView(TextView(this).apply {
                text = "${song.title}\n制谱：${song.attribution} · ${song.events.size} 音符"
                textSize = 15f
                setTextColor(Color.rgb(24, 44, 44))
                setPadding(dp(12), dp(10), dp(12), dp(10))
                setBackgroundColor(Color.WHITE)
                setOnClickListener { showSongActions(song) }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(65)).apply { bottomMargin = dp(5) })
        }
    }

    private fun showSongActions(song: PracticeSong) {
        val choices = when {
            filter == "已隐藏" -> arrayOf("恢复")
            song.imported -> arrayOf("修改名称和制谱者", "删除曲目")
            else -> arrayOf("从曲库隐藏")
        }
        AlertDialog.Builder(this).setTitle(song.title).setItems(choices) { _, which ->
            when {
                filter == "已隐藏" -> { repository.restoreBuiltIn(song.id); rebuildRows() }
                song.imported && which == 0 -> editSong(song)
                song.imported -> confirmRemove(song, false)
                else -> confirmRemove(song, true)
            }
        }.show()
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
                } catch (error: Exception) { showError(error.message ?: "保存失败") }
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
                } catch (error: Exception) { showError(error.message ?: "操作失败") }
            }.show()
    }

    private fun undo() {
        val song = undoSong ?: return
        if (song.imported) repository.add(listOf(song)) else repository.restoreBuiltIn(song.id)
        undoSong = null
        undoButton.isEnabled = false
        rebuildRows()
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
        if (requestCode != PICK_SHEETS) return
        pickingFiles = false
        if (resultCode != RESULT_OK || data == null) return
        val uris = linkedSetOf<android.net.Uri>()
        data.data?.let { uris.add(it) }
        data.clipData?.let { clip -> for (index in 0 until clip.itemCount) uris.add(clip.getItemAt(index).uri) }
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
                SongImportParser.parse(text, name.substringBeforeLast('.')).forEach { song ->
                    if (song.id in existing || candidates.any { it.id == song.id }) errors.add("${song.title}：曲目已存在")
                    else candidates.add(song)
                }
            } catch (error: Exception) { errors.add("$name：${error.message ?: "格式错误"}") }
        }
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
            val length = (song.events.maxOf { it.timeMs + it.durationMs } / 1000).toInt()
            list.addView(CheckBox(this).apply {
                text = "${song.title} · ${song.attribution}\n${song.events.size} 音符 · ${length / 60}:${(length % 60).toString().padStart(2, '0')} · ${if (song.events.all { it.keys.size == 1 }) "单键" else "含和弦"}"
                textSize = 13f
                isChecked = true
                setOnCheckedChangeListener { _, checked -> selected[index] = checked }
            })
        }
        AlertDialog.Builder(this).setTitle("确认导入 ${candidates.size} 首")
            .setView(ScrollView(this).apply { addView(list) })
            .setNegativeButton("取消", null)
            .setPositiveButton("导入") { _, _ ->
                try {
                    val count = repository.add(candidates.filterIndexed { index, _ -> selected[index] })
                    filter = "我的"
                    rebuildRows()
                    AlertDialog.Builder(this).setMessage("已导入 $count 首曲目${if (errors.isEmpty()) "" else "，跳过 ${errors.size} 项"}")
                        .setPositiveButton("确定", null).show()
                } catch (error: Exception) { showError(error.message ?: "导入失败") }
            }.show()
    }

    private fun decodeText(bytes: ByteArray): String = when {
        bytes.size >= 2 && bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte() ->
            String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        bytes.size >= 2 && bytes[0] == 0xfe.toByte() && bytes[1] == 0xff.toByte() ->
            String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        else -> String(bytes, Charsets.UTF_8)
    }

    private fun showError(message: String) {
        AlertDialog.Builder(this).setTitle("操作失败").setMessage(message).setPositiveButton("确定", null).show()
    }

    private fun button(label: String, click: () -> Unit) = Button(this).apply {
        text = label
        textSize = 13f
        isAllCaps = false
        setOnClickListener { click() }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
