package com.nexustools.knode.js

import com.nexustools.knode.buffer.KNodeBuffer

internal object PureTextCodec {
    fun normalizeEncoding(label: String): String {
        val norm = label.trim().lowercase()
        return when (norm) {
            "utf-8", "utf8", "unicode-1-1-utf-8" -> "utf-8"
            "latin1", "iso-8859-1", "iso_8859-1", "windows-1252", "cp1252", "ansi_x3.4-1968", "ascii", "us-ascii" -> "windows-1252"
            "utf-16le", "utf-16", "ucs-2" -> "utf-16le"
            else -> throw RangeError("The encoding label provided ('$label') is invalid.")
        }
    }

    fun encodeUtf8(input: String): ByteArray {
        if (input.isEmpty()) return ByteArray(0)
        val out = ByteArray(input.length * 3)
        var pos = 0
        var i = 0
        val len = input.length
        while (i < len) {
            val ch = input[i]
            val cp: Int
            if (ch.isHighSurrogate() && i + 1 < len && input[i + 1].isLowSurrogate()) {
                val hi = ch.code
                val lo = input[i + 1].code
                cp = 0x10000 + (((hi - 0xD800) shl 10) or (lo - 0xDC00))
                i += 2
            } else if (ch.isSurrogate()) {
                cp = 0xFFFD
                i++
            } else {
                cp = ch.code
                i++
            }
            when {
                cp <= 0x7F -> out[pos++] = cp.toByte()
                cp <= 0x7FF -> {
                    out[pos++] = (0xC0 or (cp ushr 6)).toByte()
                    out[pos++] = (0x80 or (cp and 0x3F)).toByte()
                }
                cp <= 0xFFFF -> {
                    out[pos++] = (0xE0 or (cp ushr 12)).toByte()
                    out[pos++] = (0x80 or ((cp ushr 6) and 0x3F)).toByte()
                    out[pos++] = (0x80 or (cp and 0x3F)).toByte()
                }
                else -> {
                    out[pos++] = (0xF0 or (cp ushr 18)).toByte()
                    out[pos++] = (0x80 or ((cp ushr 12) and 0x3F)).toByte()
                    out[pos++] = (0x80 or ((cp ushr 6) and 0x3F)).toByte()
                    out[pos++] = (0x80 or (cp and 0x3F)).toByte()
                }
            }
        }
        return if (pos == out.size) out else out.copyOf(pos)
    }

    fun encodeIntoUtf8(source: String, destination: KNodeBuffer): Pair<Int, Int> {
        var read = 0
        var written = 0
        val maxBytes = destination.length
        val len = source.length
        while (read < len) {
            val ch = source[read]
            val cp: Int
            val units: Int
            if (ch.isHighSurrogate() && read + 1 < len && source[read + 1].isLowSurrogate()) {
                cp = 0x10000 + (((ch.code - 0xD800) shl 10) or (source[read + 1].code - 0xDC00))
                units = 2
            } else if (ch.isSurrogate()) {
                cp = 0xFFFD
                units = 1
            } else {
                cp = ch.code
                units = 1
            }
            val needed = when {
                cp <= 0x7F -> 1
                cp <= 0x7FF -> 2
                cp <= 0xFFFF -> 3
                else -> 4
            }
            if (written + needed > maxBytes) break
            when (needed) {
                1 -> destination[written] = cp.toByte()
                2 -> {
                    destination[written] = (0xC0 or (cp ushr 6)).toByte()
                    destination[written + 1] = (0x80 or (cp and 0x3F)).toByte()
                }
                3 -> {
                    destination[written] = (0xE0 or (cp ushr 12)).toByte()
                    destination[written + 1] = (0x80 or ((cp ushr 6) and 0x3F)).toByte()
                    destination[written + 2] = (0x80 or (cp and 0x3F)).toByte()
                }
                else -> {
                    destination[written] = (0xF0 or (cp ushr 18)).toByte()
                    destination[written + 1] = (0x80 or ((cp ushr 12) and 0x3F)).toByte()
                    destination[written + 2] = (0x80 or ((cp ushr 6) and 0x3F)).toByte()
                    destination[written + 3] = (0x80 or (cp and 0x3F)).toByte()
                }
            }
            read += units
            written += needed
        }
        return read to written
    }

    class StreamDecoder(
        val encoding: String,
        val fatal: Boolean,
        val ignoreBOM: Boolean
    ) {
        private val pending = ArrayList<Byte>(4)
        private var bomHandled = false

        fun decode(bytes: ByteArray, stream: Boolean): String {
            if (encoding == "windows-1252") {
                val sb = StringBuilder(bytes.size)
                for (b in bytes) sb.append((b.toInt() and 0xFF).toChar())
                if (!stream) pending.clear()
                return sb.toString()
            }
            if (encoding == "utf-16le") {
                val combined = combinePending(bytes)
                val usable = (combined.size / 2) * 2
                if (stream && usable < combined.size) {
                    pending.add(combined[combined.size - 1])
                } else if (!stream && usable < combined.size) {
                    if (fatal) throw TypeError("Invalid UTF-16LE byte sequence")
                }
                val sb = StringBuilder(usable / 2)
                var i = 0
                while (i + 1 < usable) {
                    val ch = ((combined[i + 1].toInt() and 0xFF) shl 8) or (combined[i].toInt() and 0xFF)
                    if (!bomHandled && i == 0 && !ignoreBOM && ch == 0xFEFF) {
                        bomHandled = true
                    } else {
                        bomHandled = true
                        sb.append(ch.toChar())
                    }
                    i += 2
                }
                return sb.toString()
            }
            return decodeUtf8(bytes, stream)
        }

        private fun combinePending(bytes: ByteArray): ByteArray {
            if (pending.isEmpty()) return bytes
            val combined = ByteArray(pending.size + bytes.size)
            for (i in 0 until pending.size) combined[i] = pending[i]
            bytes.copyInto(combined, pending.size)
            pending.clear()
            return combined
        }

        private fun decodeUtf8(bytes: ByteArray, stream: Boolean): String {
            val data = combinePending(bytes)
            val sb = StringBuilder(data.size)
            var i = 0
            val len = data.size
            while (i < len) {
                val b0 = data[i].toInt() and 0xFF
                if (b0 <= 0x7F) {
                    bomHandled = true
                    sb.append(b0.toChar())
                    i++
                    continue
                }
                val expectedLen = when {
                    b0 in 0xC2..0xDF -> 2
                    b0 in 0xE0..0xEF -> 3
                    b0 in 0xF0..0xF4 -> 4
                    else -> {
                        if (fatal) throw TypeError("Invalid UTF-8 byte sequence")
                        bomHandled = true
                        sb.append('\uFFFD')
                        i++
                        continue
                    }
                }
                if (i + expectedLen > len) {
                    if (stream) {
                        for (k in i until len) pending.add(data[k])
                        break
                    }
                    if (fatal) throw TypeError("Truncated UTF-8 byte sequence")
                    bomHandled = true
                    sb.append('\uFFFD')
                    break
                }
                var cp = when (expectedLen) {
                    2 -> b0 and 0x1F
                    3 -> b0 and 0x0F
                    else -> b0 and 0x07
                }
                var valid = true
                var consumed = 1
                while (consumed < expectedLen) {
                    val bx = data[i + consumed].toInt() and 0xFF
                    if ((bx and 0xC0) != 0x80) {
                        valid = false
                        break
                    }
                    cp = (cp shl 6) or (bx and 0x3F)
                    consumed++
                }
                if (valid) {
                    val minCp = when (expectedLen) {
                        2 -> 0x80
                        3 -> 0x800
                        else -> 0x10000
                    }
                    if (cp < minCp || cp > 0x10FFFF || cp in 0xD800..0xDFFF) {
                        valid = false
                    }
                }
                if (!valid) {
                    if (fatal) throw TypeError("Invalid UTF-8 byte sequence")
                    bomHandled = true
                    sb.append('\uFFFD')
                    i += consumed
                    continue
                }
                if (!bomHandled && !ignoreBOM && cp == 0xFEFF) {
                    bomHandled = true
                } else {
                    bomHandled = true
                    if (cp <= 0xFFFF) {
                        sb.append(cp.toChar())
                    } else {
                        val adj = cp - 0x10000
                        sb.append((0xD800 + (adj ushr 10)).toChar())
                        sb.append((0xDC00 + (adj and 0x3FF)).toChar())
                    }
                }
                i += expectedLen
            }
            if (!stream) bomHandled = false
            return sb.toString()
        }
    }
}
