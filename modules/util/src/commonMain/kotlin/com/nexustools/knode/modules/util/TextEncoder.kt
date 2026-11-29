package com.nexustools.knode.modules.util

import com.nexustools.knode.api.KNodeTextEncoder
import com.nexustools.knode.buffer.KNodeBuffer

/**
 * WHATWG `TextEncoder` producing UTF-8 encoded [KNodeBuffer] payloads.
 */
class TextEncoder : KNodeTextEncoder {
    override val encoding: String = "utf-8"

    override fun encode(input: String): KNodeBuffer {
        if (input.isEmpty()) return KNodeBuffer.EMPTY
        val out = ArrayList<Byte>(input.length)
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            val codePoint: Int
            if (ch.isHighSurrogate() && i + 1 < input.length && input[i + 1].isLowSurrogate()) {
                val hi = ch.code - 0xD800
                val lo = input[i + 1].code - 0xDC00
                codePoint = 0x10000 + ((hi shl 10) or lo)
                i += 2
            } else if (ch.isSurrogate()) {
                codePoint = 0xFFFD
                i++
            } else {
                codePoint = ch.code
                i++
            }
            appendUtf8Bytes(out, codePoint)
        }
        return KNodeBuffer.from(out.toByteArray())
    }

    override fun encodeInto(source: String, destination: KNodeBuffer): Pair<Int, Int> {
        if (source.isEmpty() || destination.length == 0) return 0 to 0
        var read = 0
        var written = 0
        val cap = destination.length
        while (read < source.length) {
            val ch = source[read]
            val codePoint: Int
            val units: Int
            if (ch.isHighSurrogate() && read + 1 < source.length && source[read + 1].isLowSurrogate()) {
                val hi = ch.code - 0xD800
                val lo = source[read + 1].code - 0xDC00
                codePoint = 0x10000 + ((hi shl 10) or lo)
                units = 2
            } else if (ch.isSurrogate()) {
                codePoint = 0xFFFD
                units = 1
            } else {
                codePoint = ch.code
                units = 1
            }
            val needed = when {
                codePoint <= 0x7F -> 1
                codePoint <= 0x7FF -> 2
                codePoint <= 0xFFFF -> 3
                else -> 4
            }
            if (written + needed > cap) break
            when (needed) {
                1 -> destination[written] = codePoint.toByte()
                2 -> {
                    destination[written] = (0xC0 or (codePoint ushr 6)).toByte()
                    destination[written + 1] = (0x80 or (codePoint and 0x3F)).toByte()
                }
                3 -> {
                    destination[written] = (0xE0 or (codePoint ushr 12)).toByte()
                    destination[written + 1] = (0x80 or ((codePoint ushr 6) and 0x3F)).toByte()
                    destination[written + 2] = (0x80 or (codePoint and 0x3F)).toByte()
                }
                else -> {
                    destination[written] = (0xF0 or (codePoint ushr 18)).toByte()
                    destination[written + 1] = (0x80 or ((codePoint ushr 12) and 0x3F)).toByte()
                    destination[written + 2] = (0x80 or ((codePoint ushr 6) and 0x3F)).toByte()
                    destination[written + 3] = (0x80 or (codePoint and 0x3F)).toByte()
                }
            }
            written += needed
            read += units
        }
        return read to written
    }

    private fun appendUtf8Bytes(out: ArrayList<Byte>, codePoint: Int) {
        when {
            codePoint <= 0x7F -> out.add(codePoint.toByte())
            codePoint <= 0x7FF -> {
                out.add((0xC0 or (codePoint ushr 6)).toByte())
                out.add((0x80 or (codePoint and 0x3F)).toByte())
            }
            codePoint <= 0xFFFF -> {
                out.add((0xE0 or (codePoint ushr 12)).toByte())
                out.add((0x80 or ((codePoint ushr 6) and 0x3F)).toByte())
                out.add((0x80 or (codePoint and 0x3F)).toByte())
            }
            else -> {
                out.add((0xF0 or (codePoint ushr 18)).toByte())
                out.add((0x80 or ((codePoint ushr 12) and 0x3F)).toByte())
                out.add((0x80 or ((codePoint ushr 6) and 0x3F)).toByte())
                out.add((0x80 or (codePoint and 0x3F)).toByte())
            }
        }
    }
}
