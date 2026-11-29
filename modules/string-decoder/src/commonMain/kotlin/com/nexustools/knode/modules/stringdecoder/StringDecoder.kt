package com.nexustools.knode.modules.stringdecoder

import com.nexustools.knode.api.KNodeStringDecoder
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Stateful incremental multi-byte character decoder buffering incomplete UTF-8, UTF-16LE,
 * and Base64/Base64URL byte sequences across chunk boundaries.
 */
class StringDecoder(
    override val encoding: KNodeBufferEncoding = KNodeBufferEncoding.UTF8
) : KNodeStringDecoder {
    constructor(encoding: String) : this(KNodeBufferEncoding.parse(encoding))

    private val lock = KNodePlatformLock()

    // UTF-8 state
    private val utf8Pending = ByteArray(4)
    private var utf8PendingLen: Int = 0
    private var utf8NeededLen: Int = 0

    // UTF-16LE state
    private var utf16HasOddByte: Boolean = false
    private var utf16OddByte: Int = 0
    private var utf16PendingHighSurrogate: Int = -1

    // Base64 / Base64URL state
    private val base64Pending = ByteArray(2)
    private var base64PendingLen: Int = 0

    override fun write(buffer: KNodeBuffer): String = lock.withLock {
        if (buffer.length == 0) return@withLock ""
        when (encoding) {
            KNodeBufferEncoding.UTF8 -> writeUtf8(buffer)
            KNodeBufferEncoding.UTF16LE -> writeUtf16Le(buffer)
            KNodeBufferEncoding.BASE64,
            KNodeBufferEncoding.BASE64URL -> writeBase64(buffer)
            KNodeBufferEncoding.ASCII,
            KNodeBufferEncoding.LATIN1,
            KNodeBufferEncoding.HEX -> buffer.toString(encoding)
        }
    }

    override fun end(buffer: KNodeBuffer?): String = lock.withLock {
        val sb = StringBuilder()
        if (buffer != null && buffer.length > 0) {
            sb.append(writeUnlocked(buffer))
        }
        when (encoding) {
            KNodeBufferEncoding.UTF8 -> {
                if (utf8PendingLen > 0) {
                    utf8PendingLen = 0
                    utf8NeededLen = 0
                    sb.append('\uFFFD')
                }
            }
            KNodeBufferEncoding.UTF16LE -> {
                if (utf16PendingHighSurrogate >= 0) {
                    sb.append(utf16PendingHighSurrogate.toChar())
                    utf16PendingHighSurrogate = -1
                }
                utf16HasOddByte = false
                utf16OddByte = 0
            }
            KNodeBufferEncoding.BASE64,
            KNodeBufferEncoding.BASE64URL -> {
                if (base64PendingLen > 0) {
                    sb.append(KNodeBuffer.wrap(base64Pending, 0, base64PendingLen).toString(encoding))
                    base64PendingLen = 0
                }
            }
            KNodeBufferEncoding.ASCII,
            KNodeBufferEncoding.LATIN1,
            KNodeBufferEncoding.HEX -> Unit
        }
        sb.toString()
    }

    private fun writeUnlocked(buffer: KNodeBuffer): String = when (encoding) {
        KNodeBufferEncoding.UTF8 -> writeUtf8(buffer)
        KNodeBufferEncoding.UTF16LE -> writeUtf16Le(buffer)
        KNodeBufferEncoding.BASE64,
        KNodeBufferEncoding.BASE64URL -> writeBase64(buffer)
        KNodeBufferEncoding.ASCII,
        KNodeBufferEncoding.LATIN1,
        KNodeBufferEncoding.HEX -> buffer.toString(encoding)
    }

    private fun writeUtf8(buffer: KNodeBuffer): String {
        val len = buffer.length
        val out = StringBuilder(len)
        var i = 0

        if (utf8PendingLen > 0) {
            while (i < len && utf8PendingLen < utf8NeededLen) {
                val b = buffer[i].toInt() and 0xFF
                if (!isValidUtf8Continuation(utf8Pending[0].toInt() and 0xFF, utf8PendingLen, b)) {
                    out.append('\uFFFD')
                    utf8PendingLen = 0
                    utf8NeededLen = 0
                    break
                }
                utf8Pending[utf8PendingLen++] = b.toByte()
                i++
            }
            if (utf8PendingLen > 0 && utf8PendingLen == utf8NeededLen) {
                appendDecodedUtf8CodePoint(
                    out,
                    utf8PendingLen,
                    utf8Pending[0].toInt() and 0xFF,
                    utf8Pending[1].toInt() and 0xFF,
                    utf8Pending[2].toInt() and 0xFF,
                    utf8Pending[3].toInt() and 0xFF
                )
                utf8PendingLen = 0
                utf8NeededLen = 0
            }
            if (i >= len) {
                return out.toString()
            }
        }

        while (i < len) {
            val b0 = buffer[i].toInt() and 0xFF
            when {
                b0 <= 0x7F -> {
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
                    val b1 = buffer[i + 1].toInt() and 0xFF
                    if (b1 in 0x80..0xBF) {
                        val cp = ((b0 and 0x1F) shl 6) or (b1 and 0x3F)
                        out.append(cp.toChar())
                        i += 2
                    } else {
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
                    val b1 = buffer[i + 1].toInt() and 0xFF
                    if (!isValidUtf8Continuation(b0, 1, b1)) {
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
                    val b2 = buffer[i + 2].toInt() and 0xFF
                    if (b2 in 0x80..0xBF) {
                        val cp = ((b0 and 0x0F) shl 12) or ((b1 and 0x3F) shl 6) or (b2 and 0x3F)
                        out.append(cp.toChar())
                        i += 3
                    } else {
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
                    val b1 = buffer[i + 1].toInt() and 0xFF
                    if (!isValidUtf8Continuation(b0, 1, b1)) {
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
                    val b2 = buffer[i + 2].toInt() and 0xFF
                    if (b2 !in 0x80..0xBF) {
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
                    val b3 = buffer[i + 3].toInt() and 0xFF
                    if (b3 in 0x80..0xBF) {
                        val cp = ((b0 and 0x07) shl 18) or
                            ((b1 and 0x3F) shl 12) or
                            ((b2 and 0x3F) shl 6) or
                            (b3 and 0x3F)
                        appendSupplementaryCodePoint(out, cp)
                        i += 4
                    } else {
                        out.append('\uFFFD')
                        i += 3
                    }
                }
                else -> {
                    out.append('\uFFFD')
                    i++
                }
            }
        }

        return out.toString()
    }

    private fun isValidUtf8Continuation(lead: Int, position: Int, byteVal: Int): Boolean {
        if (position == 1) {
            return when (lead) {
                0xE0 -> byteVal in 0xA0..0xBF
                0xED -> byteVal in 0x80..0x9F
                0xF0 -> byteVal in 0x90..0xBF
                0xF4 -> byteVal in 0x80..0x8F
                else -> byteVal in 0x80..0xBF
            }
        }
        return byteVal in 0x80..0xBF
    }

    private fun appendDecodedUtf8CodePoint(
        out: StringBuilder,
        count: Int,
        b0: Int,
        b1: Int,
        b2: Int,
        b3: Int
    ) {
        when (count) {
            2 -> {
                val cp = ((b0 and 0x1F) shl 6) or (b1 and 0x3F)
                out.append(cp.toChar())
            }
            3 -> {
                val cp = ((b0 and 0x0F) shl 12) or ((b1 and 0x3F) shl 6) or (b2 and 0x3F)
                out.append(cp.toChar())
            }
            4 -> {
                val cp = ((b0 and 0x07) shl 18) or
                    ((b1 and 0x3F) shl 12) or
                    ((b2 and 0x3F) shl 6) or
                    (b3 and 0x3F)
                appendSupplementaryCodePoint(out, cp)
            }
        }
    }

    private fun appendSupplementaryCodePoint(out: StringBuilder, cp: Int) {
        val adjusted = cp - 0x10000
        out.append(((adjusted ushr 10) or 0xD800).toChar())
        out.append(((adjusted and 0x3FF) or 0xDC00).toChar())
    }

    private fun writeUtf16Le(buffer: KNodeBuffer): String {
        val len = buffer.length
        val out = StringBuilder((len + 2) / 2)
        var i = 0

        if (utf16HasOddByte) {
            val hi = buffer[0].toInt() and 0xFF
            val unit = (hi shl 8) or utf16OddByte
            utf16HasOddByte = false
            utf16OddByte = 0
            emitUtf16Unit(out, unit)
            i = 1
        }

        while (i + 1 < len) {
            val lo = buffer[i].toInt() and 0xFF
            val hi = buffer[i + 1].toInt() and 0xFF
            emitUtf16Unit(out, (hi shl 8) or lo)
            i += 2
        }

        if (i < len) {
            utf16OddByte = buffer[i].toInt() and 0xFF
            utf16HasOddByte = true
        }

        return out.toString()
    }

    private fun emitUtf16Unit(out: StringBuilder, unit: Int) {
        val pendingHigh = utf16PendingHighSurrogate
        if (pendingHigh >= 0) {
            if (unit in 0xDC00..0xDFFF) {
                out.append(pendingHigh.toChar())
                out.append(unit.toChar())
                utf16PendingHighSurrogate = -1
                return
            } else {
                out.append(pendingHigh.toChar())
                utf16PendingHighSurrogate = -1
            }
        }
        if (unit in 0xD800..0xDBFF) {
            utf16PendingHighSurrogate = unit
        } else {
            out.append(unit.toChar())
        }
    }

    private fun writeBase64(buffer: KNodeBuffer): String {
        val total = base64PendingLen + buffer.length
        val completeBytes = (total / 3) * 3
        val remainder = total - completeBytes

        if (completeBytes == 0) {
            for (k in 0 until buffer.length) {
                base64Pending[base64PendingLen++] = buffer[k]
            }
            return ""
        }

        val combined = ByteArray(completeBytes)
        var outIdx = 0
        for (k in 0 until base64PendingLen) {
            combined[outIdx++] = base64Pending[k]
        }
        val takeFromBuffer = completeBytes - base64PendingLen
        for (k in 0 until takeFromBuffer) {
            combined[outIdx++] = buffer[k]
        }

        base64PendingLen = 0
        for (k in takeFromBuffer until buffer.length) {
            base64Pending[base64PendingLen++] = buffer[k]
        }

        return KNodeBuffer.wrap(combined).toString(encoding)
    }
}
