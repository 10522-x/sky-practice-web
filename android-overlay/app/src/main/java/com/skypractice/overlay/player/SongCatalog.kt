package com.skypractice.overlay.player

import android.content.Context
import org.json.JSONObject

data class PracticeSong(
    val id: String,
    val title: String,
    val attribution: String,
    val events: List<NoteEvent>,
    val imported: Boolean = false
) {
    val isSingleNoteOnly: Boolean
        get() = events.all { it.keys.size == 1 }

    val difficultyStars: Int
        get() = SongImportParser.difficultyStars(events)

    val difficultyLabel: String
        get() = SongImportParser.difficultyStarString(events)

    val durationSec: Int
        get() = ((events.maxOfOrNull { it.timeMs + it.durationMs } ?: 0.0) / 1000.0).toInt().coerceAtLeast(1)
}

object SongCatalog {
    fun load(context: Context): List<PracticeSong> {
        val json = context.assets.open("songs.json").bufferedReader().use { it.readText() }
        val rawSongs = JSONObject(json).getJSONArray("songs")
        return List(rawSongs.length()) { songIndex ->
            val rawSong = rawSongs.getJSONObject(songIndex)
            val rawEvents = rawSong.getJSONArray("events")
            val events = List(rawEvents.length()) { eventIndex ->
                val rawEvent = rawEvents.getJSONArray(eventIndex)
                val keys = buildSet {
                    for (keyIndex in 2 until rawEvent.length()) add(rawEvent.getInt(keyIndex))
                }
                NoteEvent(rawEvent.getDouble(0), rawEvent.getDouble(1), keys)
            }
            PracticeSong(
                id = rawSong.getString("id"),
                title = rawSong.getString("title"),
                attribution = rawSong.optString("author", "未注明"),
                events = events
            )
        }
    }
}
