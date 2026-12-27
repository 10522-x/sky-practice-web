package com.skypractice.overlay.player

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class SongRepository(private val context: Context) {
    private val prefs = context.getSharedPreferences("song_library", Context.MODE_PRIVATE)
    private val userFile = AtomicFile(File(context.filesDir, "imported_songs.json"))
    private val corruptBackupFile = File(context.filesDir, "imported_songs.corrupt.bak")

    var libraryUnreadable: Boolean = false
        private set

    var lastLoadError: String? = null
        private set

    fun visibleSongs(): List<PracticeSong> {
        val hidden = hiddenIds()
        // Pin user imported songs first so newly imported sheets are immediately easy to find
        return importedSongs() + SongCatalog.load(context).filterNot { it.id in hidden }
    }

    fun hiddenSongs(): List<PracticeSong> {
        val hidden = hiddenIds()
        return SongCatalog.load(context).filter { it.id in hidden }
    }

    fun importedSongs(): List<PracticeSong> {
        if (!userFile.baseFile.exists()) {
            libraryUnreadable = false
            lastLoadError = null
            return emptyList()
        }
        return try {
            val content = userFile.openRead().bufferedReader().use { it.readText() }
            val trimmed = content.trim()
            if (trimmed.isEmpty()) {
                libraryUnreadable = false
                lastLoadError = null
                return emptyList()
            }
            val parsed = SongImportParser.parse(trimmed, "导入曲目")
            libraryUnreadable = false
            lastLoadError = null
            parsed
        } catch (error: Exception) {
            libraryUnreadable = true
            lastLoadError = error.message ?: "用户曲库文件格式损坏"
            backupCorruptFileOnce()
            emptyList()
        }
    }

    fun add(songs: List<PracticeSong>): Int {
        val current = importedSongs()
        ensureWritable()
        val existing = current.associateBy { it.id }.toMutableMap()
        var added = 0
        songs.forEach { song ->
            if (song.id !in existing) {
                existing[song.id] = song
                added++
            }
        }
        require(existing.size <= 500 && existing.values.sumOf { it.events.size } <= 100_000) {
            "曲库已达上限（500 首或 10 万音符）"
        }
        if (added > 0) writeImported(existing.values.toList())
        return added
    }

    fun edit(id: String, title: String, author: String) {
        require(title.isNotBlank() && title.length <= 100 && author.length <= 100)
        val current = importedSongs()
        ensureWritable()
        val songs = current.map {
            if (it.id == id) it.copy(title = title.trim(), attribution = author.trim().ifBlank { "未注明" }) else it
        }
        writeImported(songs)
    }

    fun deleteImported(id: String) {
        val current = importedSongs()
        ensureWritable()
        writeImported(current.filterNot { it.id == id })
    }

    /**
     * Explicit user recovery action after a corrupt file has been backed up to imported_songs.corrupt.bak.
     */
    fun resetCorruptedLibrary() {
        backupCorruptFileOnce()
        userFile.delete()
        libraryUnreadable = false
        lastLoadError = null
    }

    fun hideBuiltIn(id: String) {
        prefs.edit().putStringSet("hidden", hiddenIds() + id).apply()
    }

    fun restoreBuiltIn(id: String) {
        prefs.edit().putStringSet("hidden", hiddenIds() - id).apply()
    }

    fun restoreAllBuiltIn() {
        prefs.edit().remove("hidden").apply()
    }

    fun exportImportedBackup(): String {
        val songs = JSONArray()
        importedSongs().forEach { song -> songs.put(songJson(song)) }
        return JSONObject()
            .put("format", "skypractice-pack")
            .put("version", 1)
            .put("name", "SkyPractice 用户曲谱备份")
            .put("songs", songs)
            .toString(2)
    }

    private fun ensureWritable() {
        if (libraryUnreadable) {
            throw IllegalStateException(
                "用户曲库文件读取失败（已备份至 imported_songs.corrupt.bak），已开启只读保护防止覆盖原数据。请先在曲库管理中重置损坏曲库。"
            )
        }
    }

    private fun backupCorruptFileOnce() {
        try {
            if (userFile.baseFile.exists() && !corruptBackupFile.exists()) {
                userFile.baseFile.copyTo(corruptBackupFile, overwrite = false)
            }
        } catch (_: Exception) {
            // Never crash on backup attempt
        }
    }

    private fun hiddenIds(): Set<String> = prefs.getStringSet("hidden", emptySet()).orEmpty().toSet()

    private fun writeImported(songs: List<PracticeSong>) {
        ensureWritable()
        val raw = JSONArray()
        songs.forEach { song -> raw.put(songJson(song)) }
        val output = userFile.startWrite()
        try {
            output.write(
                JSONObject()
                    .put("format", "skypractice-pack")
                    .put("version", 1)
                    .put("name", "SkyPractice 用户曲库")
                    .put("songs", raw)
                    .toString()
                    .toByteArray(Charsets.UTF_8)
            )
            userFile.finishWrite(output)
        } catch (error: Exception) {
            userFile.failWrite(output)
            throw error
        }
    }

    private fun songJson(song: PracticeSong): JSONObject {
        val events = JSONArray()
        song.events.forEach { event ->
            val row = JSONArray().put(event.timeMs.toLong()).put(event.durationMs.toLong())
            event.keys.sorted().forEach { row.put(it) }
            events.put(row)
        }
        return JSONObject()
            .put("id", song.id)
            .put("title", song.title)
            .put("author", song.attribution)
            .put("keyCount", 15)
            .put("timing", "milliseconds")
            .put("events", events)
    }
}
