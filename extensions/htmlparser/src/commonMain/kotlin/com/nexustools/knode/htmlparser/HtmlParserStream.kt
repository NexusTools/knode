package com.nexustools.knode.htmlparser

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.modules.stream.Writable
import com.nexustools.knode.promise.KNodePromise

/**
 * Node.js-compatible [Writable] stream wrapper forwarding incremental [KNodeBuffer] chunks
 * (with stateful multi-byte UTF-8 / UTF-16LE boundary decoding) directly into an [HtmlParser].
 */
class HtmlParserStream(
    val parser: HtmlParser,
    streamOptions: KNodeStreamOptions = KNodeStreamOptions()
) : Writable(streamOptions) {
    constructor(
        handler: HtmlHandler,
        options: HtmlParserOptions = HtmlParserOptions(),
        streamOptions: KNodeStreamOptions = KNodeStreamOptions()
    ) : this(HtmlParser(handler, options), streamOptions)

    private val encoding: KNodeBufferEncoding = streamOptions.encoding ?: KNodeBufferEncoding.UTF8
    private val utf8Pending = ByteArray(4)
    private var utf8PendingLen: Int = 0
    private var utf8NeededLen: Int = 0
    private var utf16HasOddByte: Boolean = false
    private var utf16OddByte: Int = 0
    private var utf16PendingHighSurrogate: Int = -1

    override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
        decodeAndWriteChunk(chunk)
        return KNodePromise.resolve(Unit, KNodeEventLoop.current())
    }

    override fun finalWrite(): KNodePromise<Unit> {
        flushAndEnd()
        return KNodePromise.resolve(Unit, KNodeEventLoop.current())
    }

    internal fun decodeAndWriteChunk(chunk: KNodeBuffer) {
        if (chunk.length > 0) {
            val decoded = decodeChunk(chunk)
            if (decoded.isNotEmpty()) {
                parser.write(decoded)
            }
        }
    }

    internal fun flushAndEnd() {
        val tail = flushPendingBytes()
        parser.end(if (tail.isNotEmpty()) tail else null)
    }

    private fun decodeChunk(buffer: KNodeBuffer): String = when (encoding) {
        KNodeBufferEncoding.UTF8 -> decodeUtf8Chunk(buffer)
        KNodeBufferEncoding.UTF16LE -> decodeUtf16LeChunk(buffer)
        KNodeBufferEncoding.ASCII,
        KNodeBufferEncoding.LATIN1,
        KNodeBufferEncoding.HEX,
        KNodeBufferEncoding.BASE64,
        KNodeBufferEncoding.BASE64URL -> buffer.toString(encoding)
    }

    private fun flushPendingBytes(): String = when (encoding) {
        KNodeBufferEncoding.UTF8 -> {
            if (utf8PendingLen > 0) {
                utf8PendingLen = 0
                utf8NeededLen = 0
                "\uFFFD"
            } else {
                ""
            }
        }
        KNodeBufferEncoding.UTF16LE -> {
            val sb = StringBuilder()
            if (utf16PendingHighSurrogate >= 0) {
                sb.append(utf16PendingHighSurrogate.toChar())
                utf16PendingHighSurrogate = -1
            }
            if (utf16HasOddByte) {
                utf16HasOddByte = false
                utf16OddByte = 0
                sb.append('\uFFFD')
            }
            sb.toString()
        }
        else -> ""
    }

    private fun decodeUtf8Chunk(buffer: KNodeBuffer): String {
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
                appendUtf8CodePoint(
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
            if (i >= len) return out.toString()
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
                        out.append((((b0 and 0x1F) shl 6) or (b1 and 0x3F)).toChar())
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
                        out.append((((b0 and 0x0F) shl 12) or ((b1 and 0x3F) shl 6) or (b2 and 0x3F)).toChar())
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
                        HtmlEntityDecoder.appendCodePoint(out, cp, applyHtmlC1Remap = false)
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

    private fun appendUtf8CodePoint(out: StringBuilder, count: Int, b0: Int, b1: Int, b2: Int, b3: Int) {
        when (count) {
            2 -> out.append((((b0 and 0x1F) shl 6) or (b1 and 0x3F)).toChar())
            3 -> out.append((((b0 and 0x0F) shl 12) or ((b1 and 0x3F) shl 6) or (b2 and 0x3F)).toChar())
            4 -> {
                val cp = ((b0 and 0x07) shl 18) or
                    ((b1 and 0x3F) shl 12) or
                    ((b2 and 0x3F) shl 6) or
                    (b3 and 0x3F)
                HtmlEntityDecoder.appendCodePoint(out, cp, applyHtmlC1Remap = false)
            }
        }
    }

    private fun decodeUtf16LeChunk(buffer: KNodeBuffer): String {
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
        val pending = utf16PendingHighSurrogate
        if (pending >= 0) {
            if (unit in 0xDC00..0xDFFF) {
                out.append(pending.toChar())
                out.append(unit.toChar())
                utf16PendingHighSurrogate = -1
                return
            }
            out.append(pending.toChar())
            utf16PendingHighSurrogate = -1
        }
        if (unit in 0xD800..0xDBFF) {
            utf16PendingHighSurrogate = unit
        } else {
            out.append(unit.toChar())
        }
    }
}
