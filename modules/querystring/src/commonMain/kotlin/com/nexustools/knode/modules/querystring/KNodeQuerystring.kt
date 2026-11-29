package com.nexustools.knode.modules.querystring

import com.nexustools.knode.api.KNodeQuerystringModule
import com.nexustools.knode.model.KNodeQuerystringOptions

/**
 * Node.js-compatible `node:querystring` implementation supporting `parse`, `stringify`,
 * `escape`, and `unescape`.
 */
object KNodeQuerystring : KNodeQuerystringModule {
    private const val HEX_UPPER = "0123456789ABCDEF"

    override fun parse(
        str: String,
        sep: String,
        eq: String,
        options: KNodeQuerystringOptions
    ): Map<String, List<String>> {
        val result = linkedMapOf<String, MutableList<String>>()
        if (str.isEmpty()) return result

        val effectiveSep = if (sep.isEmpty()) "&" else sep
        val effectiveEq = if (eq.isEmpty()) "=" else eq
        val decode = options.decodeURIComponent ?: ::unescape
        val maxKeys = options.maxKeys

        var count = 0
        var start = 0
        while (start <= str.length) {
            if (maxKeys > 0 && count >= maxKeys) break
            val nextSep = str.indexOf(effectiveSep, start)
            val part = if (nextSep < 0) str.substring(start) else str.substring(start, nextSep)
            val eqIdx = part.indexOf(effectiveEq)
            val rawKey: String
            val rawVal: String
            if (eqIdx >= 0) {
                rawKey = part.substring(0, eqIdx)
                rawVal = part.substring(eqIdx + effectiveEq.length)
            } else {
                rawKey = part
                rawVal = ""
            }
            val key = decode(rawKey)
            val value = decode(rawVal)
            result.getOrPut(key) { mutableListOf() }.add(value)
            count++
            if (nextSep < 0) break
            start = nextSep + effectiveSep.length
            if (start == str.length) {
                if (maxKeys <= 0 || count < maxKeys) {
                    result.getOrPut("") { mutableListOf() }.add("")
                }
                break
            }
        }
        return result
    }

    override fun stringify(
        obj: Map<String, List<String>>,
        sep: String,
        eq: String
    ): String = stringify(obj, sep, eq, encodeURIComponent = ::escape)

    fun stringify(
        obj: Map<String, List<String>>,
        sep: String = "&",
        eq: String = "=",
        encodeURIComponent: (String) -> String
    ): String {
        if (obj.isEmpty()) return ""
        val effectiveSep = if (sep.isEmpty()) "&" else sep
        val effectiveEq = if (eq.isEmpty()) "=" else eq
        val sb = StringBuilder()
        var first = true
        for ((rawKey, values) in obj) {
            val encodedKey = encodeURIComponent(rawKey)
            for (rawValue in values) {
                if (!first) sb.append(effectiveSep)
                first = false
                sb.append(encodedKey)
                sb.append(effectiveEq)
                sb.append(encodeURIComponent(rawValue))
            }
        }
        return sb.toString()
    }

    override fun escape(str: String): String {
        if (str.isEmpty()) return ""
        val bytes = encodeUtf8PercentSafe(str)
        val sb = StringBuilder(bytes.size)
        for (b in bytes) {
            val code = b.toInt() and 0xFF
            if (isUnreservedUrlChar(code)) {
                sb.append(code.toChar())
            } else {
                sb.append('%')
                sb.append(HEX_UPPER[code ushr 4])
                sb.append(HEX_UPPER[code and 0x0F])
            }
        }
        return sb.toString()
    }

    override fun unescape(str: String): String {
        if (str.isEmpty()) return ""
        val out = ArrayList<Byte>(str.length)
        var i = 0
        while (i < str.length) {
            val ch = str[i]
            if (ch == '+') {
                out.add(' '.code.toByte())
                i++
                continue
            }
            if (ch == '%' && i + 2 < str.length) {
                val hi = hexDigit(str[i + 1])
                val lo = hexDigit(str[i + 2])
                if (hi >= 0 && lo >= 0) {
                    out.add(((hi shl 4) or lo).toByte())
                    i += 3
                    continue
                }
            }
            if (ch.code <= 0x7F) {
                out.add(ch.code.toByte())
                i++
            } else if (ch.isHighSurrogate() && i + 1 < str.length && str[i + 1].isLowSurrogate()) {
                val pair = str.substring(i, i + 2).encodeToByteArray()
                for (b in pair) out.add(b)
                i += 2
            } else {
                val bytes = if (ch.isSurrogate()) {
                    byteArrayOf(0xEF.toByte(), 0xBF.toByte(), 0xBD.toByte())
                } else {
                    ch.toString().encodeToByteArray()
                }
                for (b in bytes) out.add(b)
                i++
            }
        }
        return out.toByteArray().decodeToString()
    }

    private fun isUnreservedUrlChar(code: Int): Boolean =
        (code in '0'.code..'9'.code) ||
            (code in 'A'.code..'Z'.code) ||
            (code in 'a'.code..'z'.code) ||
            code == '-'.code ||
            code == '.'.code ||
            code == '_'.code ||
            code == '~'.code

    private fun hexDigit(ch: Char): Int = when (ch) {
        in '0'..'9' -> ch - '0'
        in 'a'..'f' -> ch - 'a' + 10
        in 'A'..'F' -> ch - 'A' + 10
        else -> -1
    }

    private fun encodeUtf8PercentSafe(str: String): ByteArray {
        val out = ArrayList<Byte>(str.length)
        var i = 0
        while (i < str.length) {
            val ch = str[i]
            val codePoint: Int
            if (ch.isHighSurrogate() && i + 1 < str.length && str[i + 1].isLowSurrogate()) {
                val hi = ch.code - 0xD800
                val lo = str[i + 1].code - 0xDC00
                codePoint = 0x10000 + ((hi shl 10) or lo)
                i += 2
            } else if (ch.isSurrogate()) {
                codePoint = 0xFFFD
                i++
            } else {
                codePoint = ch.code
                i++
            }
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
        return out.toByteArray()
    }
}
