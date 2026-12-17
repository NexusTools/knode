package com.nexustools.knode.web

import com.nexustools.knode.api.KNodeQuerystringModule
import com.nexustools.knode.model.KNodeQuerystringOptions

/**
 * Pure browser implementation of `node:querystring`.
 */
class WebQueryStringModule : KNodeQuerystringModule {
    override fun parse(
        str: String,
        sep: String,
        eq: String,
        options: KNodeQuerystringOptions
    ): Map<String, List<String>> {
        if (str.isEmpty()) return emptyMap()
        val out = linkedMapOf<String, MutableList<String>>()
        val decodeFn = options.decodeURIComponent ?: ::unescape
        val parts = if (sep.isEmpty()) listOf(str) else str.split(sep)
        var count = 0
        for (part in parts) {
            if (options.maxKeys > 0 && count >= options.maxKeys) break
            val eqIdx = if (eq.isEmpty()) -1 else part.indexOf(eq)
            val rawK = if (eqIdx >= 0) part.substring(0, eqIdx) else part
            val rawV = if (eqIdx >= 0) part.substring(eqIdx + eq.length) else ""
            val k = decodeFn(rawK.replace('+', ' '))
            val v = decodeFn(rawV.replace('+', ' '))
            out.getOrPut(k) { mutableListOf() }.add(v)
            count++
        }
        return out
    }

    override fun stringify(obj: Map<String, List<String>>, sep: String, eq: String): String {
        val parts = mutableListOf<String>()
        for ((k, values) in obj) {
            val encK = escape(k)
            for (v in values) {
                parts.add("$encK$eq${escape(v)}")
            }
        }
        return parts.joinToString(sep)
    }

    override fun escape(str: String): String {
        if (str.isEmpty()) return ""
        val bytes = encodeUtf8Safe(str)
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
                for (b in str.substring(i, i + 2).encodeToByteArray()) out.add(b)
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

    private fun encodeUtf8Safe(str: String): ByteArray {
        val out = ArrayList<Byte>(str.length)
        var i = 0
        while (i < str.length) {
            val ch = str[i]
            if (ch.code <= 0x7F) {
                out.add(ch.code.toByte())
                i++
            } else if (ch.isHighSurrogate() && i + 1 < str.length && str[i + 1].isLowSurrogate()) {
                for (b in str.substring(i, i + 2).encodeToByteArray()) out.add(b)
                i += 2
            } else if (ch.isSurrogate()) {
                out.add(0xEF.toByte())
                out.add(0xBF.toByte())
                out.add(0xBD.toByte())
                i++
            } else {
                for (b in ch.toString().encodeToByteArray()) out.add(b)
                i++
            }
        }
        return out.toByteArray()
    }

    private companion object {
        const val HEX_UPPER = "0123456789ABCDEF"
    }
}
