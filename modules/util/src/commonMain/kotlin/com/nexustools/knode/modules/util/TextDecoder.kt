package com.nexustools.knode.modules.util

import com.nexustools.knode.api.KNodeTextDecoder
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * WHATWG `TextDecoder` supporting UTF-8, UTF-16LE, UTF-16BE, Latin1/Windows-1252, and ASCII,
 * including `fatal` error mode, BOM stripping, and stateful `stream = true` decoding.
 */
class TextDecoder(
    label: String = "utf-8",
    override val fatal: Boolean = false,
    override val ignoreBOM: Boolean = false
) : KNodeTextDecoder {
    private enum class CodecKind {
        UTF8,
        UTF16LE,
        UTF16BE,
        WINDOWS1252,
        ASCII
    }

    private val lock = KNodePlatformLock()
    private val codec: CodecKind = resolveCodec(label)
    override val encoding: String = when (codec) {
        CodecKind.UTF8 -> "utf-8"
        CodecKind.UTF16LE -> "utf-16le"
        CodecKind.UTF16BE -> "utf-16be"
        CodecKind.WINDOWS1252 -> "windows-1252"
        CodecKind.ASCII -> "ascii"
    }

    private val utf8Pending = ByteArray(4)
    private var utf8PendingLen: Int = 0
    private var utf8NeededLen: Int = 0

    private var utf16HasOddByte: Boolean = false
    private var utf16OddByte: Int = 0
    private var bomSeen: Boolean = false

    override fun decode(input: KNodeBuffer, stream: Boolean): String = lock.withLock {
        val result = when (codec) {
            CodecKind.UTF8 -> decodeUtf8(input, stream)
            CodecKind.UTF16LE -> decodeUtf16(input, littleEndian = true, stream = stream)
            CodecKind.UTF16BE -> decodeUtf16(input, littleEndian = false, stream = stream)
            CodecKind.WINDOWS1252 -> decodeWindows1252(input)
            CodecKind.ASCII -> decodeAscii(input)
        }
        if (!stream) {
            resetState()
        }
        result
    }

    private fun resetState() {
        utf8PendingLen = 0
        utf8NeededLen = 0
        utf16HasOddByte = false
        utf16OddByte = 0
        bomSeen = false
    }

    private fun decodeUtf8(input: KNodeBuffer, stream: Boolean): String {
        val len = input.length
        val out = StringBuilder(len)
        var i = 0

        if (utf8PendingLen > 0) {
            while (i < len && utf8PendingLen < utf8NeededLen) {
                val b = input[i].toInt() and 0xFF
                if (!isValidUtf8Continuation(utf8Pending[0].toInt() and 0xFF, utf8PendingLen, b)) {
                    emitReplacementOrThrow()
                    out.append('\uFFFD')
                    utf8PendingLen = 0
                    utf8NeededLen = 0
                    break
                }
                utf8Pending[utf8PendingLen++] = b.toByte()
                i++
            }
            if (utf8PendingLen > 0 && utf8PendingLen == utf8NeededLen) {
                val cp = decodeUtf8PendingCodePoint()
                utf8PendingLen = 0
                utf8NeededLen = 0
                appendCodePointHandlingBom(out, cp)
            }
        }

        while (i < len) {
            val b0 = input[i].toInt() and 0xFF
            when {
                b0 <= 0x7F -> {
                    bomSeen = true
                    out.append(b0.toChar())
                    i++
                }
                b0 in 0xC2..0xDF -> {
                    if (i + 1 >= len) {
                        utf8Pending[0] = b0.toByte()
                        utf8PendingLen = 1
                        utf8NeededLen = 2
                        break
                    }
                    val b1 = input[i + 1].toInt() and 0xFF
                    if (b1 in 0x80..0xBF) {
                        val cp = ((b0 and 0x1F) shl 6) or (b1 and 0x3F)
                        bomSeen = true
                        out.append(cp.toChar())
                        i += 2
                    } else {
                        emitReplacementOrThrow()
                        out.append('\uFFFD')
                        i++
                    }
                }
                b0 in 0xE0..0xEF -> {
                    if (i + 1 >= len) {
                        utf8Pending[0] = b0.toByte()
                        utf8PendingLen = 1
                        utf8NeededLen = 3
                        break
                    }
                    val b1 = input[i + 1].toInt() and 0xFF
                    if (!isValidUtf8Continuation(b0, 1, b1)) {
                        emitReplacementOrThrow()
                        out.append('\uFFFD')
                        i++
                        continue
                    }
                    if (i + 2 >= len) {
                        utf8Pending[0] = b0.toByte()
                        utf8Pending[1] = b1.toByte()
                        utf8PendingLen = 2
                        utf8NeededLen = 3
                        break
                    }
                    val b2 = input[i + 2].toInt() and 0xFF
                    if (b2 in 0x80..0xBF) {
                        val cp = ((b0 and 0x0F) shl 12) or ((b1 and 0x3F) shl 6) or (b2 and 0x3F)
                        appendCodePointHandlingBom(out, cp)
                        i += 3
                    } else {
                        emitReplacementOrThrow()
                        out.append('\uFFFD')
                        i += 2
                    }
                }
                b0 in 0xF0..0xF4 -> {
                    if (i + 1 >= len) {
                        utf8Pending[0] = b0.toByte()
                        utf8PendingLen = 1
                        utf8NeededLen = 4
                        break
                    }
                    val b1 = input[i + 1].toInt() and 0xFF
                    if (!isValidUtf8Continuation(b0, 1, b1)) {
                        emitReplacementOrThrow()
                        out.append('\uFFFD')
                        i++
                        continue
                    }
                    if (i + 2 >= len) {
                        utf8Pending[0] = b0.toByte()
                        utf8Pending[1] = b1.toByte()
                        utf8PendingLen = 2
                        utf8NeededLen = 4
                        break
                    }
                    val b2 = input[i + 2].toInt() and 0xFF
                    if (b2 !in 0x80..0xBF) {
                        emitReplacementOrThrow()
                        out.append('\uFFFD')
                        i += 2
                        continue
                    }
                    if (i + 3 >= len) {
                        utf8Pending[0] = b0.toByte()
                        utf8Pending[1] = b1.toByte()
                        utf8Pending[2] = b2.toByte()
                        utf8PendingLen = 3
                        utf8NeededLen = 4
                        break
                    }
                    val b3 = input[i + 3].toInt() and 0xFF
                    if (b3 in 0x80..0xBF) {
                        val cp = ((b0 and 0x07) shl 18) or
                            ((b1 and 0x3F) shl 12) or
                            ((b2 and 0x3F) shl 6) or
                            (b3 and 0x3F)
                        bomSeen = true
                        appendSupplementary(out, cp)
                        i += 4
                    } else {
                        emitReplacementOrThrow()
                        out.append('\uFFFD')
                        i += 3
                    }
                }
                else -> {
                    emitReplacementOrThrow()
                    out.append('\uFFFD')
                    i++
                }
            }
        }

        if (!stream && utf8PendingLen > 0) {
            utf8PendingLen = 0
            utf8NeededLen = 0
            emitReplacementOrThrow()
            out.append('\uFFFD')
        }
        return out.toString()
    }

    private fun decodeUtf8PendingCodePoint(): Int {
        val b0 = utf8Pending[0].toInt() and 0xFF
        val b1 = utf8Pending[1].toInt() and 0xFF
        val b2 = utf8Pending[2].toInt() and 0xFF
        val b3 = utf8Pending[3].toInt() and 0xFF
        return when (utf8PendingLen) {
            2 -> ((b0 and 0x1F) shl 6) or (b1 and 0x3F)
            3 -> ((b0 and 0x0F) shl 12) or ((b1 and 0x3F) shl 6) or (b2 and 0x3F)
            else -> ((b0 and 0x07) shl 18) or ((b1 and 0x3F) shl 12) or ((b2 and 0x3F) shl 6) or (b3 and 0x3F)
        }
    }

    private fun appendCodePointHandlingBom(out: StringBuilder, codePoint: Int) {
        if (!bomSeen && !ignoreBOM && codePoint == 0xFEFF) {
            bomSeen = true
            return
        }
        bomSeen = true
        if (codePoint > 0xFFFF) {
            appendSupplementary(out, codePoint)
        } else {
            out.append(codePoint.toChar())
        }
    }

    private fun appendSupplementary(out: StringBuilder, codePoint: Int) {
        val adjusted = codePoint - 0x10000
        out.append(((adjusted ushr 10) or 0xD800).toChar())
        out.append(((adjusted and 0x3FF) or 0xDC00).toChar())
    }

    private fun isValidUtf8Continuation(lead: Int, pos: Int, b: Int): Boolean {
        if (pos == 1) {
            return when (lead) {
                0xE0 -> b in 0xA0..0xBF
                0xED -> b in 0x80..0x9F
                0xF0 -> b in 0x90..0xBF
                0xF4 -> b in 0x80..0x8F
                else -> b in 0x80..0xBF
            }
        }
        return b in 0x80..0xBF
    }

    private fun decodeUtf16(input: KNodeBuffer, littleEndian: Boolean, stream: Boolean): String {
        val len = input.length
        val out = StringBuilder((len + 2) / 2)
        var i = 0
        if (utf16HasOddByte && len > 0) {
            val first = utf16OddByte
            val second = input[0].toInt() and 0xFF
            utf16HasOddByte = false
            utf16OddByte = 0
            val unit = if (littleEndian) (second shl 8) or first else (first shl 8) or second
            appendCodePointHandlingBom(out, unit)
            i = 1
        }
        while (i + 1 < len) {
            val a = input[i].toInt() and 0xFF
            val b = input[i + 1].toInt() and 0xFF
            val unit = if (littleEndian) (b shl 8) or a else (a shl 8) or b
            appendCodePointHandlingBom(out, unit)
            i += 2
        }
        if (i < len) {
            if (stream) {
                utf16HasOddByte = true
                utf16OddByte = input[i].toInt() and 0xFF
            } else {
                emitReplacementOrThrow()
                out.append('\uFFFD')
            }
        } else if (!stream && utf16HasOddByte) {
            utf16HasOddByte = false
            utf16OddByte = 0
            emitReplacementOrThrow()
            out.append('\uFFFD')
        }
        return out.toString()
    }

    private fun decodeWindows1252(input: KNodeBuffer): String {
        val out = StringBuilder(input.length)
        for (i in 0 until input.length) {
            val b = input[i].toInt() and 0xFF
            val mapped = if (b in 0x80..0x9F) WINDOWS_1252_C1[b - 0x80] else b.toChar()
            out.append(mapped)
        }
        return out.toString()
    }

    private fun decodeAscii(input: KNodeBuffer): String {
        val out = StringBuilder(input.length)
        for (i in 0 until input.length) {
            val b = input[i].toInt() and 0xFF
            if (b > 0x7F && fatal) {
                emitReplacementOrThrow()
            }
            out.append((b and 0xFF).toChar())
        }
        return out.toString()
    }

    private fun emitReplacementOrThrow() {
        if (fatal) {
            throw KNodeException(
                message = "The encoded data was not valid for encoding $encoding",
                code = "ERR_ENCODING_INVALID_ENCODED_DATA"
            )
        }
    }

    companion object {
        private val WINDOWS_1252_C1 = charArrayOf(
            '\u20AC', '\u0081', '\u201A', '\u0192', '\u201E', '\u2026', '\u2020', '\u2021',
            '\u02C6', '\u2030', '\u0160', '\u2039', '\u0152', '\u008D', '\u017D', '\u008F',
            '\u0090', '\u2018', '\u2019', '\u201C', '\u201D', '\u2022', '\u2013', '\u2014',
            '\u02DC', '\u2122', '\u0161', '\u203A', '\u0153', '\u009D', '\u017E', '\u0178'
        )

        private fun resolveCodec(label: String): CodecKind = when (label.trim().lowercase()) {
            "utf-8", "utf8", "unicode-1-1-utf-8" -> CodecKind.UTF8
            "utf-16le", "utf16le", "ucs-2", "ucs2", "utf-16" -> CodecKind.UTF16LE
            "utf-16be", "utf16be" -> CodecKind.UTF16BE
            "latin1", "iso-8859-1", "iso8859-1", "windows-1252", "cp1252" -> CodecKind.WINDOWS1252
            "ascii", "us-ascii" -> CodecKind.ASCII
            else -> throw KNodeException(
                message = "The \"$label\" encoding is not supported",
                code = "ERR_ENCODING_NOT_SUPPORTED"
            )
        }
    }
}
