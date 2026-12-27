package com.skypractice.overlay.player

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpzCodecTest {
    private val sampleSong = PracticeSong(
        id = "",
        title = "星海小星星",
        attribution = "云间旅人",
        events = listOf(
            NoteEvent(0.0, 250.0, setOf(0, 4)),
            NoteEvent(500.0, 300.0, setOf(7)),
            NoteEvent(1200.0, 420.0, setOf(0, 7, 14))
        ),
        imported = true
    )

    @Test
    fun matchesFrozenWireBytesByteForByte() {
        val song = PracticeSong(
            id = "temp",
            title = "Hi",
            attribution = "Me",
            events = listOf(
                NoteEvent(0.0, 200.0, setOf(0, 14)),     // delta=0, dur=200 (0xC8, 0x01), mask=(1<<0)|(1<<14)=0x4001 -> [0x01, 0x40]
                NoteEvent(300.0, 120.0, setOf(7))        // delta=300 (0xAC, 0x02), dur=120 (0x78), mask=(1<<7)=0x0080 -> [0x80, 0x00]
            ),
            imported = true
        )
        val wire = SpzCodec.encodeWireBytes(song, bpm = 120)
        val expected = byteArrayOf(
            0x01,                   // version = 1
            0x02, 'H'.code.toByte(), 'i'.code.toByte(), // titleLen=2, "Hi"
            0x02, 'M'.code.toByte(), 'e'.code.toByte(), // authorLen=2, "Me"
            120.toByte(),           // bpm=120 (<128, 1 byte VarInt)
            0x02,                   // eventCount=2
            // Event 0: delta=0, dur=200 (0xC8 0x01), keyMask=0x4001 LE
            0x00,
            0xC8.toByte(), 0x01,
            0x01, 0x40,
            // Event 1: delta=300 (0xAC 0x02), dur=120 (0x78), keyMask=0x0080 LE
            0xAC.toByte(), 0x02,
            0x78,
            0x80.toByte(), 0x00
        )
        assertArrayEquals(expected, wire)
    }

    @Test
    fun roundTripsUncompressedSpz1AndCompressedSpz1ZWithIdenticalContentId() {
        val rawCode = SpzCodec.encode(sampleSong, bpm = 108, compress = false)
        val zipCode = SpzCodec.encode(sampleSong, bpm = 108, compress = true)

        assertTrue(rawCode.startsWith("SPZ1:"))
        assertTrue(zipCode.startsWith("SPZ1Z:"))
        assertFalse(rawCode.contains("="))
        assertFalse(zipCode.contains("="))

        val decodedRaw = SpzCodec.decodeFull(rawCode)
        val decodedZip = SpzCodec.decodeFull(zipCode)

        assertEquals(108, decodedRaw.bpm)
        assertEquals(108, decodedZip.bpm)
        assertFalse(decodedRaw.compressed)
        assertTrue(decodedZip.compressed)

        assertEquals(sampleSong.title, decodedRaw.song.title)
        assertEquals(sampleSong.attribution, decodedRaw.song.attribution)
        assertEquals(sampleSong.events, decodedRaw.song.events)
        assertEquals(sampleSong.events, decodedZip.song.events)
        assertEquals(SongImportParser.contentId(sampleSong.events), decodedRaw.song.id)
        assertEquals(decodedRaw.song.id, decodedZip.song.id)
    }

    @Test
    fun extractsFromChatMessageUrlHashAndDeepLink() {
        val code = SpzCodec.encode(sampleSong, bpm = 96, compress = true)
        val expectedId = SongImportParser.contentId(sampleSong.events)

        val chatText = "送你一首光遇曲谱✨ 复制打开就能练：$code 记得用钢琴音色哦~"
        val urlHash = "https://example.com/index.html#s=$code&note=hello"
        val deepLink = "skypractice://import?d=$code"
        val encodedDeepLink = "skypractice://import?d=${code.replace(":", "%3A")}"

        assertEquals(expectedId, SpzCodec.decode(chatText).id)
        assertEquals(expectedId, SpzCodec.decode(urlHash).id)
        assertEquals(expectedId, SpzCodec.decode(deepLink).id)
        assertEquals(expectedId, SpzCodec.decode(encodedDeepLink).id)

        // SongImportParser.parse integrates seamlessly
        val parsed = SongImportParser.parse(chatText, "fallback").single()
        assertEquals(expectedId, parsed.id)
        assertEquals(sampleSong.title, parsed.title)
    }

    @Test
    fun rejectsCorruptVersionOrInvalidKeyMask() {
        val badVersion = byteArrayOf(0x02, 0, 0, 0, 1, 0, 100, 1, 0)
        assertTrue(runCatching { SpzCodec.decodeWireBytes(badVersion) }.isFailure)

        // Bit 15 set (0x8001) must be rejected
        val badBit15 = byteArrayOf(0x01, 0, 0, 0, 1, 0, 100, 0x01, 0x80.toByte())
        assertTrue(runCatching { SpzCodec.decodeWireBytes(badBit15) }.isFailure)

        // Zero keyMask must be rejected
        val zeroMask = byteArrayOf(0x01, 0, 0, 0, 1, 0, 100, 0x00, 0x00)
        assertTrue(runCatching { SpzCodec.decodeWireBytes(zeroMask) }.isFailure)
    }

    @Test
    fun matchesWindowsAndWebsiteCrossModuleSpzVectorsByteForByte() {
        val crossSpz1 = "SPZ1:ARVXaW5kb3dzIGNvbXBhdGliaWxpdHkJ5pyq5rOo5piOAAIAyAEgAPQDtAGQAA"
        val crossSpz1z = "SPZ1Z:YxQNz8xLyS8vVkjOzy1ILMlMyszJLKnkfDZn1bPNK57N6GNgYjjBqMDwhXkL4wQGAA"

        val fromRaw = SpzCodec.decodeFull(crossSpz1)
        val fromZip = SpzCodec.decodeFull(crossSpz1z)

        assertEquals("Windows compatibility", fromRaw.song.title)
        assertEquals("未注明", fromRaw.song.attribution)
        assertEquals(0, fromRaw.bpm)
        assertEquals(fromRaw.song.id, fromZip.song.id)
        assertEquals(fromRaw.song.events, fromZip.song.events)

        // Re-encoding to SPZ1 must match the exact cross-module string byte-for-byte!
        val reEncodedRaw = SpzCodec.encode(fromRaw.song, bpm = fromRaw.bpm, compress = false)
        assertEquals(crossSpz1, reEncodedRaw)

        // Re-encoding to SPZ1Z must decode back to the identical song & contentId!
        val reEncodedZip = SpzCodec.encode(fromRaw.song, bpm = fromRaw.bpm, compress = true)
        assertTrue(reEncodedZip.startsWith("SPZ1Z:"))
        val roundTripped = SpzCodec.decodeFull(reEncodedZip)
        assertEquals(fromRaw.song.id, roundTripped.song.id)
        assertEquals(fromRaw.song.events, roundTripped.song.events)
    }
}
