package com.skypractice.overlay.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SongImportParserTest {
    @Test
    fun importsSkyStudioNotesAndGroupsChords() {
        val input = """{"name":"测试曲","transcribedBy":"制谱者","songNotes":[{"time":500,"key":"1Key7"},{"time":0,"key":"Key5"},{"time":500,"key":"Key6"}]}"""
        val song = SongImportParser.parse(input, "fallback").single()
        assertEquals("测试曲", song.title)
        assertEquals("制谱者", song.attribution)
        assertEquals(2, song.events.size)
        assertEquals(setOf(5), song.events[0].keys)
        assertEquals(setOf(6, 7), song.events[1].keys)
        assertEquals(0.0, song.events[0].timeMs, 0.0)
    }

    @Test
    fun importsOwnFormatAndKeepsStableIdAfterRename() {
        val input = """{"songs":[{"title":"原名","author":"甲","events":[[500,150,4,7],[0,200,5]]}]}"""
        val first = SongImportParser.parse(input, "fallback").single()
        val renamed = SongImportParser.parse(input.replace("原名", "新名").replace("甲", "乙"), "fallback").single()
        assertEquals(first.id, renamed.id)
        assertEquals(0.0, first.events.first().timeMs, 0.0)
        assertTrue(first.imported)
    }

    @Test
    fun importsSkyPracticeSongAndPack() {
        val single = SongImportParser.parse(
            """{"format":"skypractice-song","version":1,"song":{"title":"单曲","author":"甲","events":[[0,200,4]]}}""",
            "fallback"
        ).single()
        val pack = SongImportParser.parse(
            """{"format":"skypractice-pack","version":1,"songs":[{"title":"包内曲","events":[[0,200,7]]}]}""",
            "fallback"
        ).single()
        assertEquals("单曲", single.title)
        assertEquals(setOf(7), pack.events.single().keys)
    }

    @Test
    fun mergesEventsAtTheSameTime() {
        val song = SongImportParser.parse("""{"events":[[0,100,1],[0,200,2]]}""", "曲目").single()
        assertEquals(1, song.events.size)
        assertEquals(setOf(1, 2), song.events.single().keys)
        assertEquals(200.0, song.events.single().durationMs, 0.0)
    }

    @Test
    fun rejectsKeysOutsideFifteenKeyLayout() {
        val input = """{"name":"越界","songNotes":[{"time":0,"key":"Key15"}]}"""
        val error = runCatching { SongImportParser.parse(input, "fallback") }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        assertTrue(error?.message.orEmpty().contains("15 键"))
    }

    @Test
    fun rejectsEncryptedTracksWithExportGuidance() {
        val input = """{"title":"加密曲谱","tracks":"eyJpdiI6Ii4uLiJ9"}"""
        val error = runCatching { SongImportParser.parse(input, "fallback") }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        assertTrue(error?.message.orEmpty().contains("tracks 是加密数据"))
        assertTrue(error?.message.orEmpty().contains("SkyStudio JSON/TXT"))
    }

    @Test
    fun differentNotesHaveDifferentIds() {
        val first = SongImportParser.parse("""{"events":[[0,200,1]]}""", "曲目").single()
        val second = SongImportParser.parse("""{"events":[[0,200,2]]}""", "曲目").single()
        assertNotEquals(first.id, second.id)
    }

}
