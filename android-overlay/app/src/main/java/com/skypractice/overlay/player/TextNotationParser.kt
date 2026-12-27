package com.skypractice.overlay.player

import kotlin.math.roundToLong

/**
 * 6-Dialect Wild Text Notation Parser for Sky 15-key sheets:
 * 1) Numbered 1..7 (+/'/·/•/↑/①~⑦/-/./(15)/[357]/0/_/|)
 * 2) Sky grid (A1..C5 case-insensitive)
 * 3) 1..15 direct numbers (including ①..⑮)
 * 4) PC keyboard (YUIOP/HJKL;/NM,./ or QWERT/ASDFG/ZXCVB)
 * 5) Solfège (do re mi fa sol la si/ti & 哆来咪发唆拉西)
 * 6) Auto-cleaning emojis, hashtags, metadata headers & lyrics
 */
object TextNotationParser {
    enum class Mode(val label: String) {
        AUTO("自动识别"),
        SKY_LOW("低音起始"),
        STANDARD_MID("中音起始"),
        INDEX_15("1~15 直读")
    }

    enum class Dialect(val label: String) {
        NUMBERED("数字简谱 1~7"),
        SKY_GRID("光遇格位 A1~C5"),
        INDEX_15("数字键位 1~15"),
        PC_YUIOP("电脑键位 YUIOP"),
        PC_QWERT("电脑键位 QWERT"),
        SOLFEGE("唱名 do re mi / 哆来咪")
    }

    data class ParseResult(
        val song: PracticeSong,
        val dialect: Dialect,
        val resolvedMode: Mode,
        val bpm: Int,
        val sections: List<Pair<String, Double>>
    )

    private val fullWidthMap = mapOf(
        '０' to '0', '１' to '1', '２' to '2', '３' to '3', '４' to '4',
        '５' to '5', '６' to '6', '７' to '7', '８' to '8', '９' to '9',
        '（' to '(', '）' to ')', '【' to '[', '】' to ']',
        '｛' to '{', '｝' to '}', '＋' to '+', '－' to '-', '—' to '-', '–' to '-',
        '，' to ',', '；' to ';', '：' to ':', '｜' to '|', '／' to '/',
        '’' to '\'', '‘' to '\'', '＇' to '\'', '　' to ' '
    )

    private val circledHighMap = mapOf(
        '①' to 1, '②' to 2, '③' to 3, '④' to 4, '⑤' to 5, '⑥' to 6, '⑦' to 7,
        '⑧' to 8, '⑨' to 9, '⑩' to 10, '⑪' to 11, '⑫' to 12, '⑬' to 13, '⑭' to 14, '⑮' to 15
    )

    private val subscriptLowMap = mapOf(
        '₁' to 1, '₂' to 2, '₃' to 3, '₄' to 4, '₅' to 5, '₆' to 6, '₇' to 7
    )

    private val yuiopMap = mapOf(
        'y' to 0, 'u' to 1, 'i' to 2, 'o' to 3, 'p' to 4,
        'h' to 5, 'j' to 6, 'k' to 7, 'l' to 8, ';' to 9,
        'n' to 10, 'm' to 11, ',' to 12, '.' to 13, '/' to 14
    )

    private val qwertMap = mapOf(
        'q' to 0, 'w' to 1, 'e' to 2, 'r' to 3, 't' to 4,
        'a' to 5, 's' to 6, 'd' to 7, 'f' to 8, 'g' to 9,
        'z' to 10, 'x' to 11, 'c' to 12, 'v' to 13, 'b' to 14
    )

    private val skyGridRegex = Regex("(?i)\\b[ABC][1-5]\\b")
    private val skyGridTokenRegex = Regex("(?i)[ABC][1-5]")
    private val index15DetectRegex = Regex("(?<![A-Za-z0-9])(1[0-5]|[89])(?![0-9])")
    private val solfegeLatinRegex = Regex("(?i)(?:[+.'·•↑↓-]{0,2})(do|re|mi|fa|sol|so|la|si|ti)(?:[+.'·•↑↓]{0,2})")
    private val solfegeZhRegex = Regex("(高高|双高|高音|高|低音|低|[+.'·•↑↓-]{1,2})?([哆多来瑞莱咪米发法唆索搜拉啦西希梯])([+.'·•↑↓]{1,2})?")
    private val sectionHeaderRegex = Regex("^\\s*(前奏|主歌|副歌|桥段|间奏|尾奏|高潮|过渡|引子|重复|Verse|Chorus|Intro|Outro|Bridge)\\s*[:：\\]]?\\s*(.*)$", RegexOption.IGNORE_CASE)
    private val metaTitleRegex = Regex("^\\s*(?:标题|曲名|歌名|谱名|title|name)\\s*[:：]\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val metaAuthorRegex = Regex("^\\s*(?:作者|制谱|编曲|扒谱|author|by)\\s*[:：]\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val metaBpmRegex = Regex("^\\s*(?:bpm|速度|拍速|tempo)\\s*[:：=]?\\s*([0-9]{2,3})\\b", RegexOption.IGNORE_CASE)
    private val titleBookRegex = Regex("《([^》]{1,60})》")
    private val hashTagRegex = Regex("#[^\\s#]+")
    private val mentionRegex = Regex("@[^\\s@]+")

    fun parse(
        text: String,
        mode: Mode = Mode.AUTO,
        bpm: Int = 96,
        fallbackTitle: String = "文字曲谱"
    ): ParseResult {
        val raw = normalizeWidth(text).replace("\r\n", "\n").replace('\r', '\n')
        var extractedTitle: String? = null
        var extractedAuthor: String? = null
        var effectiveBpm = bpm.coerceIn(30, 300)

        val cleanedLines = mutableListOf<Pair<String?, String>>() // sectionName?, cleanedLine
        for (rawLine in raw.split('\n')) {
            val noTags = mentionRegex.replace(hashTagRegex.replace(stripEmojis(rawLine), " "), " ").trim()
            if (noTags.isEmpty()) {
                cleanedLines.add(null to "")
                continue
            }
            val titleMatch = metaTitleRegex.matchEntire(noTags)
            if (titleMatch != null) {
                extractedTitle = titleMatch.groupValues[1].trim()
                continue
            }
            val authorMatch = metaAuthorRegex.matchEntire(noTags)
            if (authorMatch != null) {
                extractedAuthor = authorMatch.groupValues[1].trim()
                continue
            }
            val bpmMatch = metaBpmRegex.find(noTags)
            if (bpmMatch != null) {
                val parsedBpm = bpmMatch.groupValues[1].toIntOrNull()
                if (parsedBpm != null && parsedBpm in 30..300) effectiveBpm = parsedBpm
                if (noTags.length <= bpmMatch.value.length + 6) continue
            }
            if (extractedTitle == null) {
                titleBookRegex.find(noTags)?.let { m ->
                    extractedTitle = m.groupValues[1].trim()
                }
            }
            val secMatch = sectionHeaderRegex.matchEntire(noTags)
            if (secMatch != null) {
                val secName = secMatch.groupValues[1].trim()
                val rest = secMatch.groupValues[2].trim()
                cleanedLines.add(secName to rest)
            } else {
                cleanedLines.add(null to noTags)
            }
        }

        val nonEmptyBody = cleanedLines.map { it.second }.filter { it.isNotBlank() }.joinToString("\n")
        require(nonEmptyBody.isNotBlank()) { "未在文本中找到可解析的音符" }

        val (dialect, resolvedMode) = detectDialectAndMode(nonEmptyBody, mode)
        val beatMs = 60_000.0 / effectiveBpm.toDouble()
        val noteDurationMs = (beatMs * 0.78).coerceIn(90.0, 520.0)

        val events = mutableListOf<NoteEvent>()
        val sections = mutableListOf<Pair<String, Double>>()
        var cursorMs = 0.0
        var lastLineHadNotes = false

        for ((sectionName, line) in cleanedLines) {
            if (sectionName != null) {
                sections.add(sectionName to cursorMs)
            }
            if (line.isBlank()) {
                if (lastLineHadNotes && events.isNotEmpty()) {
                    cursorMs += beatMs * 0.5
                    lastLineHadNotes = false
                }
                continue
            }
            val lineSteps = parseLine(line, dialect, resolvedMode)
            if (lineSteps.isEmpty()) continue
            lastLineHadNotes = true
            for (step in lineSteps) {
                when (step) {
                    is Step.Chord -> {
                        val validKeys = step.keys.filter { it in 0..14 }.toSet()
                        if (validKeys.isNotEmpty()) {
                            events.add(
                                NoteEvent(
                                    timeMs = cursorMs.roundToLong().toDouble(),
                                    durationMs = (noteDurationMs * step.beats).coerceIn(80.0, 60_000.0).roundToLong().toDouble(),
                                    keys = validKeys
                                )
                            )
                        }
                        cursorMs += beatMs * step.beats
                    }
                    is Step.Rest -> {
                        cursorMs += beatMs * step.beats
                    }
                    is Step.Sustain -> {
                        if (events.isNotEmpty()) {
                            val prev = events[events.lastIndex]
                            val extended = (prev.durationMs + beatMs * step.beats).coerceIn(80.0, 60_000.0)
                            events[events.lastIndex] = prev.copy(durationMs = extended.roundToLong().toDouble())
                        }
                        cursorMs += beatMs * step.beats
                    }
                }
            }
        }

        val normalized = SongImportParser.normalizeEvents(events)
        require(normalized.isNotEmpty()) { "未解析出有效音符，请确认包含 1~7 简谱、A1~C5、1~15、键盘谱或唱名" }
        require(normalized.size <= 30_000) { "音符数量超过 30,000 上限" }

        val title = (extractedTitle?.takeIf { it.isNotBlank() } ?: fallbackTitle).trim().take(100)
        val author = (extractedAuthor?.takeIf { it.isNotBlank() } ?: "文字导入").trim().take(100)
        val song = PracticeSong(
            id = SongImportParser.contentId(normalized),
            title = title,
            attribution = author,
            events = normalized,
            imported = true
        )
        return ParseResult(song, dialect, resolvedMode, effectiveBpm, sections)
    }

    private sealed class Step {
        data class Chord(val keys: Set<Int>, val beats: Double = 1.0) : Step()
        data class Rest(val beats: Double = 1.0) : Step()
        data class Sustain(val beats: Double = 1.0) : Step()
    }

    private fun detectDialectAndMode(body: String, requestedMode: Mode): Pair<Dialect, Mode> {
        if (requestedMode == Mode.INDEX_15) {
            return Dialect.INDEX_15 to Mode.INDEX_15
        }
        if (requestedMode == Mode.SKY_LOW || requestedMode == Mode.STANDARD_MID) {
            // Respect explicit pitch mode for numbered or solfege notation
            val solfCount = countSolfege(body)
            val numCount = body.count { it in '1'..'7' || it in circledHighMap || it in subscriptLowMap }
            val dialect = if (solfCount > numCount && solfCount >= 3) Dialect.SOLFEGE else Dialect.NUMBERED
            return dialect to requestedMode
        }

        // AUTO detection
        val gridHits = skyGridRegex.findAll(body).count()
        val solfHits = countSolfege(body)
        val digit1to7Hits = body.count { it in '1'..'7' || it in circledHighMap || it in subscriptLowMap }
        val index15Hits = index15DetectRegex.findAll(body).count() + body.count { it in '⑧'..'⑮' }

        if (gridHits >= 3 && gridHits * 2 >= digit1to7Hits) {
            return Dialect.SKY_GRID to Mode.SKY_LOW
        }
        if (solfHits >= 3 && solfHits >= digit1to7Hits) {
            val hasLow = hasLowOctaveMarkers(body)
            val hasHighBeyond1 = Regex("[+.'·•↑]\\s*(re|mi|fa|sol|so|la|si|ti|[来瑞莱咪米发法唆索搜拉啦西希梯])", RegexOption.IGNORE_CASE).containsMatchIn(body)
            val resolved = if (hasLow && !hasHighBeyond1) Mode.STANDARD_MID else Mode.SKY_LOW
            return Dialect.SOLFEGE to resolved
        }
        if (index15Hits >= 2 && (index15Hits * 4 >= digit1to7Hits || body.any { it in '⑧'..'⑮' })) {
            return Dialect.INDEX_15 to Mode.INDEX_15
        }
        if (digit1to7Hits >= 2) {
            val hasLow = hasLowOctaveMarkers(body)
            val hasHigh2To7 = hasHigh2To7Markers(body)
            val resolved = if (hasLow && !hasHigh2To7) Mode.STANDARD_MID else Mode.SKY_LOW
            return Dialect.NUMBERED to resolved
        }

        // PC keyboard dialect detection
        val (yuiopScore, qwertScore) = scoreKeyboardLayouts(body)
        if (yuiopScore >= 3 || qwertScore >= 3) {
            return if (qwertScore > yuiopScore) {
                Dialect.PC_QWERT to Mode.SKY_LOW
            } else {
                Dialect.PC_YUIOP to Mode.SKY_LOW
            }
        }
        return Dialect.NUMBERED to Mode.SKY_LOW
    }

    private fun countSolfege(body: String): Int {
        val latin = solfegeLatinRegex.findAll(body).count()
        val zh = solfegeZhRegex.findAll(body).count()
        return latin + zh
    }

    private fun hasLowOctaveMarkers(body: String): Boolean {
        if (body.any { it in subscriptLowMap }) return true
        if (Regex("(?<![0-9A-Za-z])-[1-7]").containsMatchIn(body)) return true
        if (Regex("[.,↓][1-7]|[1-7][.,↓]|低[1-7哆多来瑞咪米发唆索拉西]").containsMatchIn(body)) return true
        return false
    }

    private fun hasHigh2To7Markers(body: String): Boolean {
        if (body.any { it in '②'..'⑦' }) return true
        if (Regex("[+'·•↑][2-7]|[2-7][+'·•↑*]").containsMatchIn(body)) return true
        return false
    }

    private fun scoreKeyboardLayouts(body: String): Pair<Int, Int> {
        var yuiop = 0
        var qwert = 0
        for (line in body.split('\n')) {
            val tokens = line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (tokens.isEmpty()) continue
            var lineY = 0
            var lineQ = 0
            var totalChars = 0
            for (tok in tokens) {
                val stripped = tok.trim('(', ')', '[', ']', '{', '}', '|', '-', '_')
                if (stripped.isEmpty()) continue
                // Skip long prose words (>4 letters unless all keyboard chars and line looks musical)
                val lower = stripped.lowercase()
                val allY = lower.all { it in yuiopMap }
                val allQ = lower.all { it in qwertMap }
                if (allY) lineY += lower.length
                if (allQ) lineQ += lower.length
                totalChars += lower.length
            }
            if (totalChars > 0) {
                if (lineY.toDouble() / totalChars >= 0.75) yuiop += lineY
                if (lineQ.toDouble() / totalChars >= 0.75) qwert += lineQ
            }
        }
        return yuiop to qwert
    }

    private fun parseLine(line: String, dialect: Dialect, mode: Mode): List<Step> {
        // Ignore pure lyric/comment lines that have high CJK ratio when not solfege
        if (dialect != Dialect.SOLFEGE && isLikelyLyricLine(line, dialect)) {
            return emptyList()
        }
        return when (dialect) {
            Dialect.SKY_GRID -> parseSkyGridLine(line)
            Dialect.INDEX_15 -> parseIndex15Line(line)
            Dialect.PC_YUIOP -> parseKeyboardLine(line, yuiopMap)
            Dialect.PC_QWERT -> parseKeyboardLine(line, qwertMap)
            Dialect.SOLFEGE -> parseSolfegeLine(line, mode)
            Dialect.NUMBERED -> parseNumberedLine(line, mode)
        }
    }

    private fun isLikelyLyricLine(line: String, dialect: Dialect): Boolean {
        val cjkCount = line.count { it in '\u4E00'..'\u9FFF' }
        if (cjkCount == 0) return false
        val noteSignals = when (dialect) {
            Dialect.SKY_GRID -> skyGridTokenRegex.findAll(line).count()
            Dialect.INDEX_15 -> Regex("[0-9①-⑮]").findAll(line).count()
            Dialect.NUMBERED -> line.count { it in '1'..'7' || it in circledHighMap || it in subscriptLowMap }
            Dialect.PC_YUIOP -> line.lowercase().count { it in yuiopMap }
            Dialect.PC_QWERT -> line.lowercase().count { it in qwertMap }
            Dialect.SOLFEGE -> 1
        }
        return noteSignals == 0 || (cjkCount >= 4 && noteSignals < 2)
    }

    private fun parseSkyGridLine(line: String): List<Step> {
        val steps = mutableListOf<Step>()
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch.isWhitespace() || ch == '|' || ch == ',' -> i++
                ch == '(' || ch == '[' || ch == '{' -> {
                    val close = matchingClose(ch)
                    val end = line.indexOf(close, i + 1)
                    val inner = if (end > i) line.substring(i + 1, end) else line.substring(i + 1)
                    val keys = skyGridTokenRegex.findAll(inner).mapNotNull { skyGridToKey(it.value) }.toSet()
                    if (keys.isNotEmpty()) steps.add(Step.Chord(keys))
                    i = if (end > i) end + 1 else line.length
                }
                ch == '0' || ch == '.' -> {
                    steps.add(Step.Rest(1.0))
                    i++
                }
                ch == '-' -> {
                    val prevSpace = i == 0 || line[i - 1].isWhitespace()
                    val nextSpace = i + 1 >= line.length || line[i + 1].isWhitespace()
                    if (prevSpace && nextSpace) steps.add(Step.Sustain(1.0))
                    i++
                }
                ch == '_' -> {
                    steps.add(Step.Rest(0.5))
                    i++
                }
                else -> {
                    val match = skyGridTokenRegex.matchAt(line, i)
                    if (match != null) {
                        val keys = mutableSetOf<Int>()
                        skyGridToKey(match.value)?.let { keys.add(it) }
                        i = match.range.last + 1
                        // Support A1+B3+C5 inline chord syntax
                        while (i < line.length && line[i] == '+') {
                            val nextMatch = skyGridTokenRegex.matchAt(line, i + 1)
                            if (nextMatch != null) {
                                skyGridToKey(nextMatch.value)?.let { keys.add(it) }
                                i = nextMatch.range.last + 1
                            } else {
                                break
                            }
                        }
                        if (keys.isNotEmpty()) steps.add(Step.Chord(keys))
                    } else {
                        i++
                    }
                }
            }
        }
        return steps
    }

    private fun skyGridToKey(token: String): Int? {
        if (token.length != 2) return null
        val row = when (token[0].uppercaseChar()) {
            'A' -> 0
            'B' -> 1
            'C' -> 2
            else -> return null
        }
        val col = token[1] - '1'
        if (col !in 0..4) return null
        return row * 5 + col
    }

    private fun parseIndex15Line(line: String): List<Step> {
        val steps = mutableListOf<Step>()
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch.isWhitespace() || ch == '|' || ch == ',' -> i++
                ch == '(' || ch == '[' || ch == '{' -> {
                    val close = matchingClose(ch)
                    val end = line.indexOf(close, i + 1)
                    val inner = if (end > i) line.substring(i + 1, end) else line.substring(i + 1)
                    val keys = extractIndex15Numbers(inner)
                    if (keys.isNotEmpty()) steps.add(Step.Chord(keys))
                    i = if (end > i) end + 1 else line.length
                }
                ch in circledHighMap -> {
                    val key = circledHighMap[ch]!! - 1
                    if (key in 0..14) steps.add(Step.Chord(setOf(key)))
                    i++
                }
                ch == '0' -> {
                    steps.add(Step.Rest(1.0))
                    i++
                }
                ch == '-' -> {
                    val prevSpace = i == 0 || line[i - 1].isWhitespace()
                    val nextSpace = i + 1 >= line.length || line[i + 1].isWhitespace()
                    if (prevSpace && nextSpace) steps.add(Step.Sustain(1.0))
                    i++
                }
                ch == '_' -> {
                    steps.add(Step.Rest(0.5))
                    i++
                }
                ch.isDigit() -> {
                    val (num, nextIdx) = readNumberUpTo15(line, i)
                    val keys = mutableSetOf<Int>()
                    if (num in 1..15) keys.add(num - 1)
                    i = nextIdx
                    // Support 1+8+15 inline chord
                    while (i < line.length && line[i] == '+' && i + 1 < line.length && line[i + 1].isDigit()) {
                        val (n2, ni2) = readNumberUpTo15(line, i + 1)
                        if (n2 in 1..15) keys.add(n2 - 1)
                        i = ni2
                    }
                    if (keys.isNotEmpty()) steps.add(Step.Chord(keys))
                }
                else -> i++
            }
        }
        return steps
    }

    private fun extractIndex15Numbers(inner: String): Set<Int> {
        val keys = mutableSetOf<Int>()
        val hasSeparators = inner.any { it.isWhitespace() || it == ',' || it == '+' || it == '-' || it == '/' }
        if (hasSeparators) {
            var i = 0
            while (i < inner.length) {
                val ch = inner[i]
                when {
                    ch in circledHighMap -> {
                        val k = circledHighMap[ch]!! - 1
                        if (k in 0..14) keys.add(k)
                        i++
                    }
                    ch.isDigit() -> {
                        val (num, nextIdx) = readNumberUpTo15(inner, i)
                        if (num in 1..15) keys.add(num - 1)
                        i = nextIdx
                    }
                    else -> i++
                }
            }
        } else {
            // Compact like (15) -> if single number 1..15, wait: check if <= 15
            val num = inner.toIntOrNull()
            if (num != null && num in 1..15) {
                keys.add(num - 1)
            } else {
                for (ch in inner) {
                    if (ch in '1'..'9') keys.add(ch - '1')
                    else if (ch in circledHighMap) keys.add(circledHighMap[ch]!! - 1)
                }
            }
        }
        return keys
    }

    private fun readNumberUpTo15(s: String, start: Int): Pair<Int, Int> {
        if (start + 1 < s.length && s[start] == '1' && s[start + 1] in '0'..'5') {
            return (10 + (s[start + 1] - '0')) to (start + 2)
        }
        return (s[start] - '0') to (start + 1)
    }

    private fun parseKeyboardLine(line: String, map: Map<Char, Int>): List<Step> {
        val steps = mutableListOf<Step>()
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            val lower = ch.lowercaseChar()
            when {
                ch.isWhitespace() || ch == '|' -> i++
                ch == '(' || ch == '[' || ch == '{' -> {
                    val close = matchingClose(ch)
                    val end = line.indexOf(close, i + 1)
                    val inner = if (end > i) line.substring(i + 1, end) else line.substring(i + 1)
                    val keys = inner.lowercase().mapNotNull { map[it] }.toSet()
                    if (keys.isNotEmpty()) steps.add(Step.Chord(keys))
                    i = if (end > i) end + 1 else line.length
                }
                ch == '0' -> {
                    steps.add(Step.Rest(1.0))
                    i++
                }
                ch == '-' -> {
                    val prevSpace = i == 0 || line[i - 1].isWhitespace()
                    val nextSpace = i + 1 >= line.length || line[i + 1].isWhitespace()
                    if (prevSpace && nextSpace) steps.add(Step.Sustain(1.0))
                    i++
                }
                ch == '_' -> {
                    steps.add(Step.Rest(0.5))
                    i++
                }
                lower in map -> {
                    val keys = mutableSetOf(map[lower]!!)
                    i++
                    while (i < line.length && line[i] == '+' && i + 1 < line.length) {
                        val nextKey = map[line[i + 1].lowercaseChar()]
                        if (nextKey != null) {
                            keys.add(nextKey)
                            i += 2
                        } else break
                    }
                    steps.add(Step.Chord(keys))
                }
                else -> i++
            }
        }
        return steps
    }

    private fun parseSolfegeLine(line: String, mode: Mode): List<Step> {
        val steps = mutableListOf<Step>()
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch.isWhitespace() || ch == '|' || ch == ',' -> i++
                ch == '(' || ch == '[' || ch == '{' -> {
                    val close = matchingClose(ch)
                    val end = line.indexOf(close, i + 1)
                    val inner = if (end > i) line.substring(i + 1, end) else line.substring(i + 1)
                    val chordSteps = parseSolfegeLine(inner, mode)
                    val keys = chordSteps.filterIsInstance<Step.Chord>().flatMap { it.keys }.toSet()
                    if (keys.isNotEmpty()) steps.add(Step.Chord(keys))
                    i = if (end > i) end + 1 else line.length
                }
                ch == '0' -> {
                    steps.add(Step.Rest(1.0))
                    i++
                }
                ch == '-' && (i == 0 || line[i - 1].isWhitespace()) && (i + 1 >= line.length || line[i + 1].isWhitespace()) -> {
                    steps.add(Step.Sustain(1.0))
                    i++
                }
                ch == '_' -> {
                    steps.add(Step.Rest(0.5))
                    i++
                }
                else -> {
                    val latin = solfegeLatinRegex.matchAt(line, i)
                    if (latin != null) {
                        val token = latin.value
                        val degName = latin.groupValues[1].lowercase()
                        val degree = latinDegree(degName)
                        val octaveShift = computeSolfegeOctave(token, degName)
                        steps.add(Step.Chord(setOf(degreeToKey(degree, octaveShift, mode))))
                        i = latin.range.last + 1
                    } else {
                        val zh = solfegeZhRegex.matchAt(line, i)
                        if (zh != null) {
                            val prefix = zh.groupValues[1]
                            val syllable = zh.groupValues[2]
                            val suffix = zh.groupValues[3]
                            val degree = zhDegree(syllable)
                            val octaveShift = computePrefixSuffixOctave(prefix, suffix)
                            steps.add(Step.Chord(setOf(degreeToKey(degree, octaveShift, mode))))
                            i = zh.range.last + 1
                        } else {
                            i++
                        }
                    }
                }
            }
        }
        return steps
    }

    private fun parseNumberedLine(line: String, mode: Mode): List<Step> {
        val steps = mutableListOf<Step>()
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch.isWhitespace() || ch == '|' || ch == ',' -> i++
                ch == '(' || ch == '[' || ch == '{' -> {
                    val close = matchingClose(ch)
                    val end = line.indexOf(close, i + 1)
                    val inner = if (end > i) line.substring(i + 1, end) else line.substring(i + 1)
                    val innerSteps = parseNumberedAtoms(inner, mode)
                    val keys = innerSteps.filterIsInstance<Step.Chord>().flatMap { it.keys }.toSet()
                    if (keys.isNotEmpty()) steps.add(Step.Chord(keys))
                    i = if (end > i) end + 1 else line.length
                }
                ch == '0' -> {
                    steps.add(Step.Rest(1.0))
                    i++
                }
                ch == '_' -> {
                    steps.add(Step.Rest(0.5))
                    i++
                }
                ch == '-' -> {
                    val prevIsSeparator = i == 0 || line[i - 1].isWhitespace() || line[i - 1] in "|([{"
                    val nextIsDigit = i + 1 < line.length && line[i + 1] in '1'..'7'
                    val nextIsSeparator = i + 1 >= line.length || line[i + 1].isWhitespace() || line[i + 1] == '|'
                    if (prevIsSeparator && nextIsDigit) {
                        val (step, nextIdx) = readNumberedAtom(line, i, mode)
                        if (step != null) steps.add(step)
                        i = nextIdx
                    } else if (prevIsSeparator && nextIsSeparator) {
                        steps.add(Step.Sustain(1.0))
                        i++
                    } else {
                        // Separator like 1-2-3-5
                        i++
                    }
                }
                else -> {
                    val (step, nextIdx) = readNumberedAtom(line, i, mode)
                    if (step != null) {
                        steps.add(step)
                        i = nextIdx
                    } else {
                        i++
                    }
                }
            }
        }
        return steps
    }

    private fun parseNumberedAtoms(inner: String, mode: Mode): List<Step> {
        val steps = mutableListOf<Step>()
        var i = 0
        while (i < inner.length) {
            val (step, nextIdx) = readNumberedAtom(inner, i, mode)
            if (step != null) {
                steps.add(step)
                i = nextIdx
            } else {
                i++
            }
        }
        return steps
    }

    private fun readNumberedAtom(s: String, start: Int, mode: Mode): Pair<Step?, Int> {
        var i = start
        var octave = 0

        // Prefix octave modifiers
        while (i < s.length) {
            when (s[i]) {
                '+', '\'', '·', '•', '˙', '↑' -> {
                    // Check if a valid digit follows ahead
                    if (hasDigitAfterModifiers(s, i)) {
                        octave++
                        i++
                    } else {
                        return null to (start + 1)
                    }
                }
                '.', '↓' -> {
                    if (hasDigitAfterModifiers(s, i)) {
                        octave--
                        i++
                    } else {
                        return null to (start + 1)
                    }
                }
                '-' -> {
                    if (i + 1 < s.length && s[i + 1] in '1'..'7') {
                        octave--
                        i++
                    } else {
                        return null to (start + 1)
                    }
                }
                else -> break
            }
        }

        if (i >= s.length) return null to (start + 1)
        val ch = s[i]
        val degree: Int
        when {
            ch in '1'..'7' -> {
                degree = ch - '0'
                i++
            }
            ch in circledHighMap -> {
                val num = circledHighMap[ch]!!
                if (num in 8..15) {
                    return Step.Chord(setOf(num - 1)) to (i + 1)
                }
                degree = num
                octave += 1
                i++
            }
            ch in subscriptLowMap -> {
                degree = subscriptLowMap[ch]!!
                octave -= 1
                i++
            }
            else -> return null to (start + 1)
        }

        // Suffix octave modifiers
        while (i < s.length) {
            when (s[i]) {
                '+', '\'', '·', '•', '˙', '↑', '*' -> {
                    // If '+' is directly followed by another digit like "1+5", wait: check if suffix high vs chord?
                    // In Xiaohongshu jianpu "1+ 2+ 3+" has space after '+', whereas "(1+5)" has digit immediately.
                    // Still allow "1+2+" as high-1 followed by high-2 unless inside explicit chord syntax.
                    octave++
                    i++
                }
                '.', '↓' -> {
                    octave--
                    i++
                }
                else -> break
            }
        }

        val key = degreeToKey(degree, octave, mode)
        return Step.Chord(setOf(key)) to i
    }

    private fun hasDigitAfterModifiers(s: String, from: Int): Boolean {
        var j = from
        while (j < s.length && s[j] in "+'·•˙↑↓.-") j++
        return j < s.length && (s[j] in '1'..'7' || s[j] in circledHighMap || s[j] in subscriptLowMap)
    }

    private fun degreeToKey(degree: Int, octaveShift: Int, mode: Mode): Int {
        val baseOctave = when (mode) {
            Mode.STANDARD_MID -> 1
            else -> 0
        }
        val rawIndex = (baseOctave + octaveShift) * 7 + (degree - 1)
        return rawIndex.coerceIn(0, 14)
    }

    private fun latinDegree(name: String): Int = when (name) {
        "do" -> 1
        "re" -> 2
        "mi" -> 3
        "fa" -> 4
        "sol", "so" -> 5
        "la" -> 6
        "si", "ti" -> 7
        else -> 1
    }

    private fun zhDegree(s: String): Int = when (s) {
        "哆", "多" -> 1
        "来", "瑞", "莱" -> 2
        "咪", "米" -> 3
        "发", "法" -> 4
        "唆", "索", "搜" -> 5
        "拉", "啦" -> 6
        "西", "希", "梯" -> 7
        else -> 1
    }

    private fun computeSolfegeOctave(token: String, degName: String): Int {
        val idx = token.lowercase().indexOf(degName)
        val prefix = if (idx > 0) token.substring(0, idx) else ""
        val suffix = if (idx >= 0) token.substring(idx + degName.length) else ""
        return computePrefixSuffixOctave(prefix, suffix)
    }

    private fun computePrefixSuffixOctave(prefix: String, suffix: String): Int {
        var shift = 0
        if (prefix.contains("高高") || prefix.contains("双高")) {
            shift += 2
        } else if (prefix.contains("高")) {
            shift += 1
        }
        if (prefix.contains("低")) {
            shift -= 1
        }
        for (ch in prefix + suffix) {
            when (ch) {
                '+', '\'', '·', '•', '↑' -> shift++
                '.', '-', '↓' -> shift--
            }
        }
        return shift
    }

    private fun matchingClose(open: Char): Char = when (open) {
        '(' -> ')'
        '[' -> ']'
        '{' -> '}'
        else -> ')'
    }

    private fun normalizeWidth(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            sb.append(fullWidthMap[ch] ?: ch)
        }
        return sb.toString()
    }

    private fun stripEmojis(input: String): String {
        val sb = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            val cp = input.codePointAt(i)
            val charCount = Character.charCount(cp)
            val isEmoji = cp in 0x1F000..0x1FAFF ||
                cp in 0x2600..0x27BF ||
                cp == 0xFE0F ||
                cp == 0x200D
            if (!isEmoji) {
                sb.appendCodePoint(cp)
            } else {
                sb.append(' ')
            }
            i += charCount
        }
        return sb.toString()
    }
}
