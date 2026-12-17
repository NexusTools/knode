package com.nexustools.knode.web

import com.nexustools.knode.api.KNodePunycodeModule
import com.nexustools.knode.exception.KNodeException

/**
 * Pure RFC 3492 Punycode implementation for `node:punycode` in browser targets.
 */
class WebPunycodeModule : KNodePunycodeModule {
    override val version: String = "2.3.1"

    override fun decode(input: String): String {
        val output = mutableListOf<Int>()
        val basicEnd = input.lastIndexOf(DELIMITER)
        var i = 0
        if (basicEnd > 0) {
            for (j in 0 until basicEnd) {
                val c = input[j].code
                if (c >= 0x80) throw KNodeException("Invalid punycode input", code = "ERR_INVALID_ARG_VALUE")
                output.add(c)
            }
            i = basicEnd + 1
        }
        var n = INITIAL_N
        var bias = INITIAL_BIAS
        var outIndex = 0
        while (i < input.length) {
            val oldi = outIndex
            var w = 1
            var k = BASE
            while (true) {
                if (i >= input.length) throw KNodeException("Invalid punycode input", code = "ERR_INVALID_ARG_VALUE")
                val digit = decodeDigit(input[i++].code)
                if (digit >= BASE) throw KNodeException("Invalid punycode digit", code = "ERR_INVALID_ARG_VALUE")
                outIndex += digit * w
                val t = if (k <= bias) TMIN else if (k >= bias + TMAX) TMAX else k - bias
                if (digit < t) break
                w *= (BASE - t)
                k += BASE
            }
            val nextLen = output.size + 1
            bias = adapt(outIndex - oldi, nextLen, oldi == 0)
            n += outIndex / nextLen
            outIndex %= nextLen
            output.add(outIndex, n)
            outIndex++
        }
        return codePointsToString(output)
    }

    override fun encode(input: String): String {
        val cps = stringToCodePoints(input)
        val sb = StringBuilder()
        var basicCount = 0
        for (cp in cps) {
            if (cp < 0x80) {
                sb.append(cp.toChar())
                basicCount++
            }
        }
        var handled = basicCount
        if (basicCount > 0) sb.append(DELIMITER)
        var n = INITIAL_N
        var delta = 0
        var bias = INITIAL_BIAS
        while (handled < cps.size) {
            var m = Int.MAX_VALUE
            for (cp in cps) {
                if (cp >= n && cp < m) m = cp
            }
            delta += (m - n) * (handled + 1)
            n = m
            for (cp in cps) {
                if (cp < n) {
                    delta++
                } else if (cp == n) {
                    var q = delta
                    var k = BASE
                    while (true) {
                        val t = if (k <= bias) TMIN else if (k >= bias + TMAX) TMAX else k - bias
                        if (q < t) break
                        sb.append(encodeDigit(t + ((q - t) % (BASE - t))))
                        q = (q - t) / (BASE - t)
                        k += BASE
                    }
                    sb.append(encodeDigit(q))
                    bias = adapt(delta, handled + 1, handled == basicCount)
                    delta = 0
                    handled++
                }
            }
            delta++
            n++
        }
        return sb.toString()
    }

    override fun toASCII(domain: String): String = mapDomain(domain) { label ->
        if (label.any { it.code >= 0x80 }) "xn--${encode(label)}" else label
    }

    override fun toUnicode(domain: String): String = mapDomain(domain) { label ->
        if (label.startsWith("xn--", ignoreCase = true)) decode(label.substring(4).lowercase()) else label
    }

    private fun mapDomain(domain: String, fn: (String) -> String): String {
        val parts = domain.split('@')
        val prefix = if (parts.size > 1) "${parts[0]}@" else ""
        val hostPart = if (parts.size > 1) parts.subList(1, parts.size).joinToString("@") else domain
        val normalized = hostPart.replace(SEPARATORS_REGEX, ".")
        return prefix + normalized.split('.').joinToString(".") { label -> fn(label) }
    }

    private fun adapt(deltaInit: Int, numPoints: Int, firstTime: Boolean): Int {
        var delta = if (firstTime) deltaInit / DAMP else deltaInit ushr 1
        delta += delta / numPoints
        var k = 0
        while (delta > ((BASE - TMIN) * TMAX) ushr 1) {
            delta /= (BASE - TMIN)
            k += BASE
        }
        return k + (((BASE - TMIN + 1) * delta) / (delta + SKEW))
    }

    private fun decodeDigit(cp: Int): Int = when {
        cp in 0x30..0x39 -> cp - 0x30 + 26
        cp in 0x41..0x5A -> cp - 0x41
        cp in 0x61..0x7A -> cp - 0x61
        else -> BASE
    }

    private fun encodeDigit(d: Int): Char =
        (if (d < 26) d + 'a'.code else (d - 26) + '0'.code).toChar()

    private fun stringToCodePoints(s: String): List<Int> {
        val out = mutableListOf<Int>()
        var i = 0
        while (i < s.length) {
            val ch = s[i++]
            if (ch.isHighSurrogate() && i < s.length && s[i].isLowSurrogate()) {
                val lo = s[i++]
                out.add(0x10000 + (((ch.code - 0xD800) shl 10) or (lo.code - 0xDC00)))
            } else {
                out.add(ch.code)
            }
        }
        return out
    }

    private fun codePointsToString(cps: List<Int>): String {
        val sb = StringBuilder(cps.size)
        for (cp in cps) {
            if (cp <= 0xFFFF) {
                sb.append(cp.toChar())
            } else {
                val adj = cp - 0x10000
                sb.append((0xD800 + (adj ushr 10)).toChar())
                sb.append((0xDC00 + (adj and 0x3FF)).toChar())
            }
        }
        return sb.toString()
    }

    private companion object {
        const val BASE = 36
        const val TMIN = 1
        const val TMAX = 26
        const val SKEW = 38
        const val DAMP = 700
        const val INITIAL_BIAS = 72
        const val INITIAL_N = 128
        const val DELIMITER = '-'
        val SEPARATORS_REGEX = Regex("[\\u002E\\u3002\\uFF0E\\uFF61]")
    }
}
