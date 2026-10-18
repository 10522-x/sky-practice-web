package com.skypractice.overlay.player

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class SongRepository(private val context: Context) {
    private val prefs = context.getSharedPreferences("song_library", Context.MODE_PRIVATE)
    private val userFile = AtomicFile(File(context.filesDir, "imported_songs.json"))

    fun visibleSongs(): List<PracticeSong> {
        val hidden = hiddenIds()
        return SongCatalog.load(context).filterNot { it.id in hidden } + importedSongs()
    }

    fun hiddenSongs(): List<PracticeSong> {
        val hidden = hiddenIds()
        return SongCatalog.load(context).filter { it.id in hidden }
    }

    fun importedSongs(): List<PracticeSong> {
        if (!userFile.baseFile.exists()) return emptyList()
        return SongImportParser.parse(userFile.openRead().bufferedReader().use { it.readText() }, "导入曲目")
    }

    fun add(songs: List<PracticeSong>): Int {
        val existing = importedSongs().associateBy { it.id }.toMutableMap()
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
        val songs = importedSongs().map { if (it.id == id) it.copy(title = title.trim(), attribution = author.trim().ifBlank { "未注明" }) else it }
        writeImported(songs)
    }

    fun deleteImported(id: String) {
        writeImported(importedSongs().filterNot { it.id == id })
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

    private fun hiddenIds(): Set<String> = prefs.getStringSet("hidden", emptySet()).orEmpty().toSet()

    private fun writeImported(songs: List<PracticeSong>) {
        val raw = JSONArray()
        songs.forEach { song ->
            val events = JSONArray()
            song.events.forEach { event ->
                val row = JSONArray().put(event.timeMs.toLong()).put(event.durationMs.toLong())
                event.keys.sorted().forEach { row.put(it) }
                events.put(row)
            }
            raw.put(JSONObject().put("title", song.title).put("author", song.attribution).put("events", events))
        }
        val output = userFile.startWrite()
        try {
            output.write(JSONObject().put("songs", raw).toString().toByteArray(Charsets.UTF_8))
            userFile.finishWrite(output)
        } catch (error: Exception) {
            userFile.failWrite(output)
            throw error
        }
    }
}
