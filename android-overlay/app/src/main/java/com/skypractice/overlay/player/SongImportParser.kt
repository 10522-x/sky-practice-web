package com.skypractice.overlay.player

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import kotlin.math.max

enum class DifficultyMode(val label: String) {
    FULL("原谱"),
    TWO_HAND("双指"),
    MELODY_ONLY("单键")
}

object SongImportParser {
    private const val MAX_SONGS = 500
    private const val MAX_EVENTS = 30_000
    private const val MAX_TIME_MS = 7_200_000L
    private const val MAX_DURATION_MS = 60_000.0
    private const val MELODY_MERGE_WINDOW_MS = 80.0
    private val keyPattern = Regex("^(?:[0-9])?Key([0-9]{1,2})$", RegexOption.IGNORE_CASE)

    fun parse(text: String, fallbackTitle: String): List<PracticeSong> {
        val root = text.trim().removePrefix("\uFEFF")
        require(root.isNotEmpty()) { "曲谱内容为空" }

        // 1. SPZ1 / SPZ1Z share code (bare, chat message, URL hash, or deep link)
        if (SpzCodec.containsSpz(root)) {
            return listOf(SpzCodec.decode(root))
        }

        // 2. JSON formats (SkyStudio songNotes, legacy events, skypractice-song, skypractice-pack)
        if (looksLikeJsonSheet(root)) {
            return parseJson(root, fallbackTitle)
        }

        // 3. Fallback to 6-dialect wild text notation parser
        return listOf(TextNotationParser.parse(root, mode = TextNotationParser.Mode.AUTO, fallbackTitle = fallbackTitle).song)
    }

    private fun looksLikeJsonSheet(root: String): Boolean {
        if (root.startsWith("{")) return true
        if (!root.startsWith("[")) return false
        // Distinguish JSON array of song objects [{...}] from text chords like [357] or [前奏]
        val secondNonSpace = root.drop(1).trimStart().firstOrNull() ?: return false
        return secondNonSpace == '{' || secondNonSpace == '"'
    }

    private fun parseJson(root: String, fallbackTitle: String): List<PracticeSong> {
        val value = org.json.JSONTokener(root).nextValue()
        val sheets = when (value) {
            is JSONArray -> value
            is JSONObject -> when (value.optString("format")) {
                "skypractice-song" -> value.optJSONObject("song")?.let { JSONArray().put(it) }
                    ?: throw IllegalArgumentException("skypractice-song 缺少 song")
                "skypractice-pack" -> value.optJSONArray("songs")
                    ?: throw IllegalArgumentException("skypractice-pack 缺少 songs")
                else -> value.optJSONArray("songs") ?: JSONArray().put(value)
            }
            else -> throw IllegalArgumentException("文件不是曲谱 JSON")
        }
        require(sheets.length() in 1..MAX_SONGS) { "文件内曲目数量无效（最多 $MAX_SONGS 首）" }
        return List(sheets.length()) { index ->
            val sheet = sheets.optJSONObject(index) ?: throw IllegalArgumentException("第 ${index + 1} 首不是曲谱对象")
            require(!sheet.optBoolean("isEncrypted")) { "加密曲谱暂不支持" }
            require(sheet.opt("tracks") == null || sheet.optJSONArray("songNotes") != null) {
                "此文件的 tracks 是加密数据，暂不支持；请从制谱软件导出未加密的 SkyStudio JSON/TXT"
            }
            val title = sheet.optString("title").ifBlank { sheet.optString("name") }.ifBlank { fallbackTitle }.trim()
            val author = sheet.optString("author").ifBlank { sheet.optString("transcribedBy") }.ifBlank { "未注明" }.trim()
            require(title.isNotEmpty() && title.length <= 100) { "曲名长度应为 1–100 字" }
            require(author.length <= 100) { "制谱者名称过长" }
            val notes = sheet.optJSONArray("songNotes")
            val events = if (notes != null) parseNotes(notes) else parseEvents(
                sheet.optJSONArray("events") ?: throw IllegalArgumentException("$title 缺少 songNotes 或 events")
            )
            require(events.isNotEmpty()) { "$title 没有有效音符" }
            require(events.maxOf { it.timeMs + it.durationMs } <= MAX_TIME_MS.toDouble()) {
                "$title 曲谱时长超过 120 分钟"
            }
            PracticeSong(contentId(events), title, author, events, imported = true)
        }
    }

    fun normalizeEvents(rawEvents: List<NoteEvent>): List<NoteEvent> {
        if (rawEvents.isEmpty()) return emptyList()
        val sorted = rawEvents.sortedBy { it.timeMs }
        val merged = ArrayList<NoteEvent>(sorted.size)
        for (event in sorted) {
            val validKeys = event.keys.filter { it in 0..14 }.toSet()
            if (validKeys.isEmpty()) continue
            val t = event.timeMs.toLong().toDouble()
            val d = event.durationMs.toLong().coerceIn(1L, MAX_DURATION_MS.toLong()).toDouble()
            val prev = merged.lastOrNull()
            if (prev != null && prev.timeMs == t) {
                merged[merged.lastIndex] = prev.copy(
                    durationMs = maxOf(prev.durationMs, d),
                    keys = prev.keys + validKeys
                )
            } else {
                merged.add(NoteEvent(t, d, validKeys))
            }
        }
        return merged
    }

    fun contentId(events: List<NoteEvent>): String {
        val data = events.sortedBy { it.timeMs }.joinToString(";") { event ->
            "${event.timeMs.toLong()},${event.durationMs.toLong()},${event.keys.sorted().distinct().joinToString(",")}"
        }.toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(data)
            .joinToString("") { "%02x".format(it) }
        return "import_$digest"
    }

    fun difficultyStars(events: List<NoteEvent>): Int {
        if (events.isEmpty()) return 1
        val maxChord = events.maxOf { it.keys.size }
        val chordRatio = events.count { it.keys.size > 1 }.toDouble() / events.size.toDouble()
        val firstTime = events.minOf { it.timeMs }
        val lastTime = events.maxOf { it.timeMs + it.durationMs }
        val durationSec = max(1.0, (lastTime - firstTime) / 1000.0)
        val nps = events.size.toDouble() / durationSec

        return when {
            maxChord >= 5 || nps >= 5.2 || (maxChord >= 3 && nps >= 4.0) -> 5
            maxChord >= 4 || nps >= 3.6 || (maxChord >= 3 && chordRatio >= 0.35) -> 4
            maxChord >= 3 || nps >= 2.4 || chordRatio >= 0.25 -> 3
            maxChord == 2 || nps >= 1.5 -> 2
            else -> 1
        }
    }

    fun difficultyStarString(events: List<NoteEvent>): String {
        val stars = difficultyStars(events)
        return "★".repeat(stars) + "☆".repeat(5 - stars)
    }

    fun simplifyEvents(events: List<NoteEvent>, mode: DifficultyMode): List<NoteEvent> {
        if (events.isEmpty() || mode == DifficultyMode.FULL) return events
        val sorted = events.sortedBy { it.timeMs }
        return when (mode) {
            DifficultyMode.FULL -> sorted
            DifficultyMode.TWO_HAND -> sorted.mapNotNull { event ->
                if (event.keys.isEmpty()) null
                else if (event.keys.size <= 2) event
                else event.copy(keys = setOf(event.keys.min(), event.keys.max()))
            }
            DifficultyMode.MELODY_ONLY -> {
                val out = ArrayList<NoteEvent>(sorted.size)
                for (event in sorted) {
                    val topKey = event.keys.maxOrNull() ?: continue
                    val prev = out.lastOrNull()
                    if (prev != null && event.timeMs - prev.timeMs < MELODY_MERGE_WINDOW_MS) {
                        val prevKey = prev.keys.first()
                        val winnerKey = maxOf(prevKey, topKey)
                        val newDur = maxOf(prev.durationMs, (event.timeMs + event.durationMs) - prev.timeMs)
                            .coerceIn(1.0, MAX_DURATION_MS)
                        out[out.lastIndex] = prev.copy(durationMs = newDur, keys = setOf(winnerKey))
                    } else {
                        out.add(event.copy(keys = setOf(topKey)))
                    }
                }
                out
            }
        }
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
            require(duration.isFinite() && duration == duration.toLong().toDouble() && duration in 1.0..MAX_DURATION_MS) {
                "第 ${index + 1} 个音符时长无效"
            }
            val keys = (2 until row.length()).map { keyIndex ->
                val value = row.opt(keyIndex)
                require(value is Number && value.toDouble() % 1.0 == 0.0) { "第 ${index + 1} 个音符键位无效" }
                value.toInt().also { require(it in 0..14) { "第 ${index + 1} 个音符超出 15 键范围" } }
            }.toSet().also { require(it.isNotEmpty()) { "第 ${index + 1} 个音符缺少键位" } }
            NoteEvent(time.toDouble(), duration, keys)
        }.let { normalizeEvents(it) }
    }

    private fun validTime(value: Any?, index: Int): Long {
        val number = value as? Number ?: throw IllegalArgumentException("第 ${index + 1} 个音符时间无效")
        val time = number.toDouble()
        require(time.isFinite() && time == time.toLong().toDouble() && time in 0.0..MAX_TIME_MS.toDouble()) {
            "第 ${index + 1} 个音符时间超出范围"
        }
        return time.toLong()
    }
}
