package com.skypractice.overlay.player

import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater

data class DecodedSpz(
    val song: PracticeSong,
    val bpm: Int,
    val compressed: Boolean
)

/**
 * Frozen cross-module SPZ1 / SPZ1Z binary sheet codec.
 * Byte-for-byte compatible with Website (spz-codec.js) and Windows (SpzCodec).
 */
object SpzCodec {
    private const val VERSION_BYTE = 0x01
    private const val MAX_META_BYTES = 300
    private const val MAX_BPM = 999
    private const val MAX_EVENTS = 30_000
    private const val MAX_DURATION_MS = 60_000L
    private const val MAX_TIME_MS = 7_200_000L
    private const val MAX_WIRE_BYTES = 2_000_000

    private val spzPattern = Regex("SPZ1Z?:[A-Za-z0-9_-]{8,}")
    private val base64UrlAlphabet =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".toCharArray()
    private val base64UrlDecodeTable = IntArray(128) { -1 }.apply {
        for (i in base64UrlAlphabet.indices) {
            this[base64UrlAlphabet[i].code] = i
        }
        // Tolerate standard base64 chars if a messenger re-encoded them
        this['+'.code] = 62
        this['/'.code] = 63
    }

    fun containsSpz(raw: String): Boolean = extractCode(raw) != null

    fun extractCode(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        spzPattern.find(trimmed)?.let { return it.value }
        // Handle percent-encoded URLs like skypractice://import?d=SPZ1Z%3A... or #s=SPZ1%3A...
        if (trimmed.contains("%3A", ignoreCase = true) || trimmed.contains("SPZ1", ignoreCase = false)) {
            val decoded = runCatching { URLDecoder.decode(trimmed, "UTF-8") }.getOrDefault(trimmed)
            spzPattern.find(decoded)?.let { return it.value }
        }
        return null
    }

    fun encode(song: PracticeSong, bpm: Int = 0, compress: Boolean = true): String {
        val wire = encodeWireBytes(song, bpm)
        return if (compress) {
            val deflated = deflateRaw(wire)
            "SPZ1Z:${encodeBase64Url(deflated)}"
        } else {
            "SPZ1:${encodeBase64Url(wire)}"
        }
    }

    fun encodeWireBytes(song: PracticeSong, bpm: Int = 0): ByteArray {
        val normalized = SongImportParser.normalizeEvents(song.events)
        require(normalized.size in 1..MAX_EVENTS) { "音符数量无效（最多 $MAX_EVENTS 个）" }
        val safeBpm = bpm.coerceIn(0, MAX_BPM)
        val titleBytes = truncateUtf8(song.title.trim().ifBlank { "未命名曲谱" }, MAX_META_BYTES)
        val authorBytes = truncateUtf8(song.attribution.trim(), MAX_META_BYTES)

        val out = ByteArrayOutputStream(64 + normalized.size * 5)
        out.write(VERSION_BYTE)
        writeVarInt(out, titleBytes.size.toLong())
        out.write(titleBytes)
        writeVarInt(out, authorBytes.size.toLong())
        out.write(authorBytes)
        writeVarInt(out, safeBpm.toLong())
        writeVarInt(out, normalized.size.toLong())

        var prevStartMs = 0L
        for (i in normalized.indices) {
            val event = normalized[i]
            val startMs = event.timeMs.toLong()
            val durationMs = event.durationMs.toLong()
            require(startMs in 0L..MAX_TIME_MS) { "第 ${i + 1} 个音符时间超出范围" }
            require(durationMs in 1L..MAX_DURATION_MS) { "第 ${i + 1} 个音符时长无效" }
            val delta = if (i == 0) startMs else startMs - prevStartMs
            require(delta >= 0L) { "音符时间未按升序排列" }
            prevStartMs = startMs

            var keyMask = 0
            for (k in event.keys) {
                require(k in 0..14) { "第 ${i + 1} 个音符超出 15 键范围" }
                keyMask = keyMask or (1 shl k)
            }
            require(keyMask != 0 && (keyMask and 0x8000) == 0) { "第 ${i + 1} 个音符键位掩码无效" }

            writeVarInt(out, delta)
            writeVarInt(out, durationMs)
            out.write(keyMask and 0xFF)
            out.write((keyMask ushr 8) and 0xFF)
        }
        return out.toByteArray()
    }

    fun decode(raw: String): PracticeSong = decodeFull(raw).song

    fun decodeFull(raw: String): DecodedSpz {
        val code = extractCode(raw) ?: throw IllegalArgumentException("未找到有效的 SPZ1/SPZ1Z 分享码")
        val compressed = code.startsWith("SPZ1Z:")
        val payload = if (compressed) code.substring(6) else code.substring(5)
        val payloadBytes = decodeBase64Url(payload)
        val wire = if (compressed) inflateRaw(payloadBytes) else payloadBytes
        return decodeWireBytes(wire, compressed)
    }

    fun decodeWireBytes(wire: ByteArray, compressed: Boolean = false): DecodedSpz {
        require(wire.isNotEmpty()) { "SPZ1 数据为空" }
        val offset = intArrayOf(0)
        val version = wire[offset[0]++].toInt() and 0xFF
        require(version == VERSION_BYTE) { "不支持的 SPZ 版本：$version" }

        val titleLen = readVarInt(wire, offset).toInt()
        require(titleLen in 0..MAX_META_BYTES && offset[0] + titleLen <= wire.size) { "SPZ1 标题长度无效" }
        val rawTitle = String(wire, offset[0], titleLen, Charsets.UTF_8).trim()
        offset[0] += titleLen

        val authorLen = readVarInt(wire, offset).toInt()
        require(authorLen in 0..MAX_META_BYTES && offset[0] + authorLen <= wire.size) { "SPZ1 作者长度无效" }
        val rawAuthor = String(wire, offset[0], authorLen, Charsets.UTF_8).trim()
        offset[0] += authorLen

        val bpmLong = readVarInt(wire, offset)
        require(bpmLong in 0L..MAX_BPM.toLong()) { "SPZ1 BPM 无效" }
        val bpm = bpmLong.toInt()

        val eventCountLong = readVarInt(wire, offset)
        require(eventCountLong in 1L..MAX_EVENTS.toLong()) { "SPZ1 音符数量无效" }
        val eventCount = eventCountLong.toInt()

        val rawEvents = ArrayList<NoteEvent>(eventCount)
        var cursorMs = 0L
        for (i in 0 until eventCount) {
            val delta = readVarInt(wire, offset)
            cursorMs += delta
            require(cursorMs in 0L..MAX_TIME_MS) { "SPZ1 音符时间超出范围" }
            val durationMs = readVarInt(wire, offset)
            require(durationMs in 1L..MAX_DURATION_MS) { "SPZ1 音符时长无效" }
            require(offset[0] + 2 <= wire.size) { "SPZ1 键位数据不完整" }
            val lo = wire[offset[0]].toInt() and 0xFF
            val hi = wire[offset[0] + 1].toInt() and 0xFF
            offset[0] += 2
            val keyMask = lo or (hi shl 8)
            require(keyMask != 0 && (keyMask and 0x8000) == 0) { "SPZ1 键位掩码无效" }
            val keys = LinkedHashSet<Int>(4)
            for (k in 0..14) {
                if ((keyMask and (1 shl k)) != 0) keys.add(k)
            }
            rawEvents.add(NoteEvent(cursorMs.toDouble(), durationMs.toDouble(), keys))
        }
        require(offset[0] == wire.size) { "SPZ1 数据尾部包含多余字节" }

        val normalized = SongImportParser.normalizeEvents(rawEvents)
        require(normalized.isNotEmpty()) { "SPZ1 曲谱没有有效音符" }
        require(normalized.maxOf { it.timeMs + it.durationMs } <= MAX_TIME_MS.toDouble()) {
            "SPZ1 曲谱时长超过 120 分钟"
        }

        val title = rawTitle.ifBlank { "分享曲谱" }.take(100)
        val author = rawAuthor.ifBlank { "未注明" }.take(100)
        val song = PracticeSong(
            id = SongImportParser.contentId(normalized),
            title = title,
            attribution = author,
            events = normalized,
            imported = true
        )
        return DecodedSpz(song, bpm, compressed)
    }

    internal fun encodeBase64Url(data: ByteArray): String {
        if (data.isEmpty()) return ""
        val out = StringBuilder(((data.size + 2) / 3) * 4)
        var i = 0
        while (i + 2 < data.size) {
            val b0 = data[i].toInt() and 0xFF
            val b1 = data[i + 1].toInt() and 0xFF
            val b2 = data[i + 2].toInt() and 0xFF
            out.append(base64UrlAlphabet[b0 ushr 2])
            out.append(base64UrlAlphabet[((b0 and 0x03) shl 4) or (b1 ushr 4)])
            out.append(base64UrlAlphabet[((b1 and 0x0F) shl 2) or (b2 ushr 6)])
            out.append(base64UrlAlphabet[b2 and 0x3F])
            i += 3
        }
        val rem = data.size - i
        if (rem == 1) {
            val b0 = data[i].toInt() and 0xFF
            out.append(base64UrlAlphabet[b0 ushr 2])
            out.append(base64UrlAlphabet[(b0 and 0x03) shl 4])
        } else if (rem == 2) {
            val b0 = data[i].toInt() and 0xFF
            val b1 = data[i + 1].toInt() and 0xFF
            out.append(base64UrlAlphabet[b0 ushr 2])
            out.append(base64UrlAlphabet[((b0 and 0x03) shl 4) or (b1 ushr 4)])
            out.append(base64UrlAlphabet[(b1 and 0x0F) shl 2])
        }
        return out.toString()
    }

    internal fun decodeBase64Url(text: String): ByteArray {
        val clean = text.trimEnd('=')
        if (clean.isEmpty()) return ByteArray(0)
        require(clean.length % 4 != 1) { "Base64URL 长度无效" }
        val outLen = (clean.length * 3) / 4
        val out = ByteArray(outLen)
        var outIdx = 0
        var i = 0
        while (i < clean.length) {
            val c0 = decodeChar(clean[i])
            val c1 = decodeChar(clean[i + 1])
            out[outIdx++] = ((c0 shl 2) or (c1 ushr 4)).toByte()
            if (i + 2 < clean.length) {
                val c2 = decodeChar(clean[i + 2])
                out[outIdx++] = (((c1 and 0x0F) shl 4) or (c2 ushr 2)).toByte()
                if (i + 3 < clean.length) {
                    val c3 = decodeChar(clean[i + 3])
                    out[outIdx++] = (((c2 and 0x03) shl 6) or c3).toByte()
                }
            }
            i += 4
        }
        return out
    }

    private fun decodeChar(ch: Char): Int {
        val code = ch.code
        val v = if (code < 128) base64UrlDecodeTable[code] else -1
        if (v < 0) throw IllegalArgumentException("Base64URL 包含非法字符：$ch")
        return v
    }

    private fun writeVarInt(out: ByteArrayOutputStream, value: Long) {
        require(value >= 0L) { "VarInt 不能为负数" }
        var v = value
        while (v >= 0x80L) {
            out.write(((v and 0x7FL) or 0x80L).toInt())
            v = v ushr 7
        }
        out.write((v and 0x7FL).toInt())
    }

    private fun readVarInt(bytes: ByteArray, offset: IntArray): Long {
        var result = 0L
        var shift = 0
        while (true) {
            val pos = offset[0]
            if (pos >= bytes.size) throw IllegalArgumentException("SPZ1 数据不完整")
            val b = bytes[pos].toInt() and 0xFF
            offset[0] = pos + 1
            result = result or ((b and 0x7F).toLong() shl shift)
            if ((b and 0x80) == 0) return result
            shift += 7
            if (shift > 35) throw IllegalArgumentException("SPZ1 VarInt 溢出")
        }
    }

    private fun deflateRaw(input: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        try {
            deflater.setInput(input)
            deflater.finish()
            val out = ByteArrayOutputStream(input.size)
            val buffer = ByteArray(4096)
            while (!deflater.finished()) {
                val count = deflater.deflate(buffer)
                if (count > 0) {
                    out.write(buffer, 0, count)
                } else if (deflater.needsInput()) {
                    break
                }
            }
            return out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun inflateRaw(input: ByteArray): ByteArray {
        val inflater = Inflater(true)
        try {
            inflater.setInput(input)
            val out = ByteArrayOutputStream(minOf(MAX_WIRE_BYTES, maxOf(64, input.size * 2)))
            val buffer = ByteArray(4096)
            while (!inflater.finished()) {
                val count = inflater.inflate(buffer)
                if (count > 0) {
                    if (out.size() + count > MAX_WIRE_BYTES) {
                        throw IllegalArgumentException("SPZ1 解压数据超过大小上限")
                    }
                    out.write(buffer, 0, count)
                } else {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                }
            }
            if (!inflater.finished() && out.size() == 0) {
                throw IllegalArgumentException("SPZ1 压缩数据不完整")
            }
            return out.toByteArray()
        } catch (error: DataFormatException) {
            throw IllegalArgumentException("SPZ1 压缩数据格式无效", error)
        } finally {
            inflater.end()
        }
    }

    private fun truncateUtf8(text: String, maxBytes: Int): ByteArray {
        val raw = text.toByteArray(Charsets.UTF_8)
        if (raw.size <= maxBytes) return raw
        val builder = StringBuilder()
        var bytes = 0
        for (ch in text) {
            val chBytes = ch.toString().toByteArray(Charsets.UTF_8).size
            if (bytes + chBytes > maxBytes) break
            builder.append(ch)
            bytes += chBytes
        }
        return builder.toString().toByteArray(Charsets.UTF_8)
    }
}
