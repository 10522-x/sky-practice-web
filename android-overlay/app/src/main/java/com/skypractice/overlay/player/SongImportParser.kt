package com.skypractice.overlay.player

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

object SongImportParser {
    private const val MAX_SONGS = 500
    private const val MAX_EVENTS = 30_000
    private val keyPattern = Regex("^(?:[0-9])?Key([0-9]{1,2})$")

    fun parse(text: String, fallbackTitle: String): List<PracticeSong> {
        val root = text.trim().removePrefix("\uFEFF")
        val value = org.json.JSONTokener(root).nextValue()
        val sheets = when (value) {
            is JSONArray -> value
            is JSONObject -> value.optJSONArray("songs") ?: JSONArray().put(value)
            else -> throw IllegalArgumentException("文件不是曲谱 JSON")
        }
        require(sheets.length() in 1..MAX_SONGS) { "文件内曲目数量无效（最多 $MAX_SONGS 首）" }
        return List(sheets.length()) { index ->
            val sheet = sheets.optJSONObject(index) ?: throw IllegalArgumentException("第 ${index + 1} 首不是曲谱对象")
            require(!sheet.optBoolean("isEncrypted")) { "加密曲谱暂不支持" }
            val title = sheet.optString("title").ifBlank { sheet.optString("name") }.ifBlank { fallbackTitle }.trim()
            val author = sheet.optString("author").ifBlank { sheet.optString("transcribedBy") }.ifBlank { "未注明" }.trim()
            require(title.isNotEmpty() && title.length <= 100) { "曲名长度应为 1–100 字" }
            require(author.length <= 100) { "制谱者名称过长" }
            val notes = sheet.optJSONArray("songNotes")
            val events = if (notes != null) parseNotes(notes) else parseEvents(
                sheet.optJSONArray("events") ?: throw IllegalArgumentException("$title 缺少 songNotes 或 events")
            )
            require(events.isNotEmpty()) { "$title 没有有效音符" }
            PracticeSong(contentId(events), title, author, events, imported = true)
        }
    }

    fun contentId(events: List<NoteEvent>): String {
        val data = events.joinToString(";") { event ->
            "${event.timeMs.toLong()},${event.durationMs.toLong()},${event.keys.sorted().joinToString(",")}"
        }.toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(data)
            .joinToString("") { "%02x".format(it) }
        return "import_$digest"
    }

    private fun parseNotes(notes: JSONArray): List<NoteEvent> {
        require(notes.length() in 1..MAX_EVENTS) { "音符数量无效（最多 $MAX_EVENTS 个）" }
        val grouped = sortedMapOf<Long, MutableSet<Int>>()
        for (index in 0 until notes.length()) {
            val note = notes.optJSONObject(index) ?: throw IllegalArgumentException("第 ${index + 1} 个音符格式错误")
            val time = validTime(note.opt("time"), index)
            val match = keyPattern.matchEntire(note.optString("key"))
                ?: throw IllegalArgumentException("第 ${index + 1} 个音符键位无效")
            val key = match.groupValues[1].toInt()
            require(key in 0..14) { "第 ${index + 1} 个音符超出 15 键范围" }
            grouped.getOrPut(time) { mutableSetOf() }.add(key)
        }
        val ordered = grouped.entries.toList()
        return ordered.mapIndexed { index, (time, keys) ->
            val next = ordered.getOrNull(index + 1)?.key ?: time + 300
            NoteEvent(time.toDouble(), ((next - time) * 0.72).toInt().coerceIn(80, 500).toDouble(), keys)
        }
    }

    private fun parseEvents(raw: JSONArray): List<NoteEvent> {
        require(raw.length() in 1..MAX_EVENTS) { "音符数量无效（最多 $MAX_EVENTS 个）" }
        return List(raw.length()) { index ->
            val row = raw.optJSONArray(index) ?: throw IllegalArgumentException("第 ${index + 1} 个音符格式错误")
            require(row.length() >= 3) { "第 ${index + 1} 个音符缺少键位" }
            val time = validTime(row.opt(0), index)
            val duration = row.optDouble(1)
            require(duration.isFinite() && duration in 1.0..60_000.0) { "第 ${index + 1} 个音符时长无效" }
            val keys = (2 until row.length()).map { keyIndex ->
                val value = row.opt(keyIndex)
                require(value is Number && value.toDouble() % 1.0 == 0.0) { "第 ${index + 1} 个音符键位无效" }
                value.toInt().also { require(it in 0..14) { "第 ${index + 1} 个音符超出 15 键范围" } }
            }.toSet()
            NoteEvent(time.toDouble(), duration, keys)
        }.sortedBy { it.timeMs }
    }

    private fun validTime(value: Any?, index: Int): Long {
        val number = value as? Number ?: throw IllegalArgumentException("第 ${index + 1} 个音符时间无效")
        val time = number.toDouble()
        require(time.isFinite() && time in 0.0..7_200_000.0) { "第 ${index + 1} 个音符时间超出范围" }
        return time.toLong()
    }
}
