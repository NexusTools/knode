package com.nexustools.knode.modules.punycode

import com.nexustools.knode.exception.KNodeException

/**
 * UCS-2 / UTF-16 code unit <-> Unicode code point conversion helpers for `node:punycode`.
 */
object PunycodeUcs2 {
    fun decode(input: String): IntArray {
        val output = ArrayList<Int>(input.length)
        var counter = 0
        val length = input.length
        while (counter < length) {
            val value = input[counter++].code
            if (value in 0xD800..0xDBFF && counter < length) {
                val extra = input[counter++].code
                if ((extra and 0xFC00) == 0xDC00) {
                    output.add(((value and 0x3FF) shl 10) + (extra and 0x3FF) + 0x10000)
                } else {
                    output.add(value)
                    counter--
                }
            } else {
                output.add(value)
            }
        }
        return output.toIntArray()
    }

    fun encode(codePoints: IntArray): String {
        val sb = StringBuilder(codePoints.size)
        for (value in codePoints) {
            appendCodePoint(sb, value)
        }
        return sb.toString()
    }

    fun encode(codePoints: List<Int>): String {
        val sb = StringBuilder(codePoints.size)
        for (value in codePoints) {
            appendCodePoint(sb, value)
        }
        return sb.toString()
    }

    private fun appendCodePoint(sb: StringBuilder, codePoint: Int) {
        if (codePoint < 0 || codePoint > 0x10FFFF) {
            throw KNodeException(
                message = "Invalid Unicode code point: $codePoint",
                code = "ERR_OUT_OF_RANGE"
            )
        }
        if (codePoint > 0xFFFF) {
            val adjusted = codePoint - 0x10000
            sb.append(((adjusted ushr 10) or 0xD800).toChar())
            sb.append(((adjusted and 0x3FF) or 0xDC00).toChar())
        } else {
            sb.append(codePoint.toChar())
        }
    }
}
