package com.skypractice.overlay.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextNotationParserTest {
    @Test
    fun parsesNumberedNotationWithOctavesChordsRestsAndSustains() {
        val sheet = """
            标题：星海夜曲
            作者：小红书旅人
            BPM: 120
            前奏：1 2 3 | (15) [357] | 1+ 2' 3· 4↑ ① 1++ | 0 - _
        """.trimIndent()

        val result = TextNotationParser.parse(sheet, mode = TextNotationParser.Mode.SKY_LOW)
        assertEquals(TextNotationParser.Dialect.NUMBERED, result.dialect)
        assertEquals("星海夜曲", result.song.title)
        assertEquals("小红书旅人", result.song.attribution)
        assertEquals(120, result.bpm)
        assertEquals(listOf("前奏" to 0.0), result.sections)

        val keysSeq = result.song.events.map { it.keys }
        assertEquals(
            listOf(
                setOf(0),          // 1
                setOf(1),          // 2
                setOf(2),          // 3
                setOf(0, 4),       // (15)
                setOf(2, 4, 6),    // [357]
                setOf(7),          // 1+
                setOf(8),          // 2'
                setOf(9),          // 3·
                setOf(10),         // 4↑
                setOf(7),          // ①
                setOf(14)          // 1++
            ),
            keysSeq
        )
    }

    @Test
    fun supportsStandardMidOctaveAndAutoDetection() {
        val sheet = "-5 -6 -7 1 2 3 +1"
        val autoRes = TextNotationParser.parse(sheet, mode = TextNotationParser.Mode.AUTO)
        assertEquals(TextNotationParser.Mode.STANDARD_MID, autoRes.resolvedMode)
        assertEquals(
            listOf(setOf(4), setOf(5), setOf(6), setOf(7), setOf(8), setOf(9), setOf(14)),
            autoRes.song.events.map { it.keys }
        )

        val lowRes = TextNotationParser.parse("1 2 3 5", mode = TextNotationParser.Mode.SKY_LOW)
        val midRes = TextNotationParser.parse("1 2 3 5", mode = TextNotationParser.Mode.STANDARD_MID)
        assertEquals(listOf(setOf(0), setOf(1), setOf(2), setOf(4)), lowRes.song.events.map { it.keys })
        assertEquals(listOf(setOf(7), setOf(8), setOf(9), setOf(11)), midRes.song.events.map { it.keys })
    }

    @Test
    fun parsesSkyGridDialect() {
        val sheet = "A1 a2 A5 (B1 B3) C1+C5"
        val res = TextNotationParser.parse(sheet)
        assertEquals(TextNotationParser.Dialect.SKY_GRID, res.dialect)
        assertEquals(
            listOf(setOf(0), setOf(1), setOf(4), setOf(5, 7), setOf(10, 14)),
            res.song.events.map { it.keys }
        )
    }

    @Test
    fun parsesIndex15Dialect() {
        val sheet = "1 5 8 10 15 (1 8 15)"
        val res = TextNotationParser.parse(sheet)
        assertEquals(TextNotationParser.Dialect.INDEX_15, res.dialect)
        assertEquals(
            listOf(setOf(0), setOf(4), setOf(7), setOf(9), setOf(14), setOf(0, 7, 14)),
            res.song.events.map { it.keys }
        )
    }

    @Test
    fun parsesPcKeyboardBothLayouts() {
        val yuiop = TextNotationParser.parse("Y U I O P H K / (Y K)")
        assertEquals(TextNotationParser.Dialect.PC_YUIOP, yuiop.dialect)
        assertEquals(
            listOf(setOf(0), setOf(1), setOf(2), setOf(3), setOf(4), setOf(5), setOf(7), setOf(14), setOf(0, 7)),
            yuiop.song.events.map { it.keys }
        )

        val qwert = TextNotationParser.parse("Q W E A D B (Q D)")
        assertEquals(TextNotationParser.Dialect.PC_QWERT, qwert.dialect)
        assertEquals(
            listOf(setOf(0), setOf(1), setOf(2), setOf(5), setOf(7), setOf(14), setOf(0, 7)),
            qwert.song.events.map { it.keys }
        )
    }

    @Test
    fun parsesSolfegeLatinAndChineseAndStripsEmojisAndLyrics() {
        val latin = TextNotationParser.parse("✨ #光遇琴谱 do re mi sol do+")
        assertEquals(TextNotationParser.Dialect.SOLFEGE, latin.dialect)
        assertEquals(
            listOf(setOf(0), setOf(1), setOf(2), setOf(4), setOf(7)),
            latin.song.events.map { it.keys }
        )

        val zh = TextNotationParser.parse("🎵 哆 来 咪 发 唆 高哆")
        assertEquals(TextNotationParser.Dialect.SOLFEGE, zh.dialect)
        assertEquals(
            listOf(setOf(0), setOf(1), setOf(2), setOf(3), setOf(4), setOf(7)),
            zh.song.events.map { it.keys }
        )
    }

    @Test
    fun songImportParserSupportsCaseInsensitiveKeyAndWildTextFallback() {
        val caseJson = """{"name":"小写键","songNotes":[{"time":0,"key":"key3"},{"time":250,"key":"2KEY14"}]}"""
        val jsonSong = SongImportParser.parse(caseJson, "fallback").single()
        assertEquals(listOf(setOf(3), setOf(14)), jsonSong.events.map { it.keys })

        val wildText = "《小星星》\n1 1 5 5 6 6 5"
        val textSong = SongImportParser.parse(wildText, "fallback").single()
        assertEquals("小星星", textSong.title)
        assertEquals(7, textSong.events.size)
        assertTrue(textSong.id.startsWith("import_"))
    }
}
