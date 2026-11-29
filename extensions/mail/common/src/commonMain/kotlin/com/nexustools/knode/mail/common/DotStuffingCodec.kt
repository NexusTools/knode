package com.nexustools.knode.mail.common

/**
 * RFC 5321 / RFC 1939 dot-stuffing and dot-unstuffing codec for SMTP `DATA` and POP3 `RETR`/`TOP`.
 */
object DotStuffingCodec {
    class Unstuffer {
        private val lineBuf = mutableListOf<Byte>()
        private val outBuf = mutableListOf<Byte>()
        private var finished = false

        val isFinished: Boolean get() = finished

        fun feed(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): ByteArray {
            if (finished) return ByteArray(0)
            val end = offset + length
            for (i in offset until end) {
                val b = bytes[i]
                if (b == '\n'.code.toByte()) {
                    val hasCr = lineBuf.isNotEmpty() && lineBuf.last() == '\r'.code.toByte()
                    val cleanLen = if (hasCr) lineBuf.size - 1 else lineBuf.size
                    if (cleanLen == 1 && lineBuf[0] == '.'.code.toByte()) {
                        finished = true
                        lineBuf.clear()
                        break
                    }
                    val startIdx = if (cleanLen >= 2 && lineBuf[0] == '.'.code.toByte() && lineBuf[1] == '.'.code.toByte()) {
                        1
                    } else {
                        0
                    }
                    for (j in startIdx until cleanLen) {
                        outBuf.add(lineBuf[j])
                    }
                    outBuf.add('\r'.code.toByte())
                    outBuf.add('\n'.code.toByte())
                    lineBuf.clear()
                } else {
                    lineBuf.add(b)
                }
            }
            if (outBuf.isEmpty()) return ByteArray(0)
            val res = outBuf.toByteArray()
            outBuf.clear()
            return res
        }

        fun drainTail(): ByteArray {
            if (lineBuf.isEmpty()) return ByteArray(0)
            val res = lineBuf.toByteArray()
            lineBuf.clear()
            return res
        }
    }

    fun stuff(raw: ByteArray): ByteArray {
        val out = mutableListOf<Byte>()
        var atLineStart = true
        var lastWasCr = false
        for (b in raw) {
            if (atLineStart && b == '.'.code.toByte()) {
                out.add('.'.code.toByte())
            }
            if (b == '\n'.code.toByte()) {
                if (!lastWasCr) {
                    out.add('\r'.code.toByte())
                }
                out.add('\n'.code.toByte())
                atLineStart = true
                lastWasCr = false
            } else if (b == '\r'.code.toByte()) {
                out.add('\r'.code.toByte())
                lastWasCr = true
                atLineStart = false
            } else {
                out.add(b)
                lastWasCr = false
                atLineStart = false
            }
        }
        if (!atLineStart) {
            out.add('\r'.code.toByte())
            out.add('\n'.code.toByte())
        }
        out.add('.'.code.toByte())
        out.add('\r'.code.toByte())
        out.add('\n'.code.toByte())
        return out.toByteArray()
    }

    fun stuffLines(text: String): String = stuff(text.encodeToByteArray()).decodeToString()

    fun unstuff(stuffed: ByteArray): ByteArray {
        val unstuffer = Unstuffer()
        val body = unstuffer.feed(stuffed)
        val tail = unstuffer.drainTail()
        return if (tail.isEmpty()) body else body + tail
    }
}
