package com.nexustools.knode.ast.javascript

/**
 * Decodes JavaScript/TypeScript string and template literals into their cooked string values.
 * Handles standard escape sequences, `\xHH`, `\uHHHH`, `\u{H...}`, line continuations
 * (including `\r\n`, `\u2028`, `\u2029`), and legacy octal/identity escapes.
 */
object JsStringDecoder {
    fun decodeStringLiteral(raw: String): String {
        val len = raw.length
        if (len < 2) return raw
        val first = raw[0]
        val start = if (first == '\'' || first == '"') 1 else 0
        val end = if (start == 1 && raw[len - 1] == first) len - 1 else len
        return decodeRange(raw, start, end, isTemplate = false)
    }

    fun decodeTemplateLiteral(raw: String): String {
        val len = raw.length
        if (len == 0) return ""
        val start = if (raw[0] == '`') 1 else 0
        val end = if (len > start && raw[len - 1] == '`') len - 1 else len
        return decodeRange(raw, start, end, isTemplate = true)
    }

    private fun decodeRange(src: String, start: Int, end: Int, isTemplate: Boolean): String {
        if (src.indexOf('\\', start) !in start until end && (!isTemplate || src.indexOf('\r', start) !in start until end)) {
            return src.substring(start, end)
        }
        val sb = StringBuilder(end - start)
        var i = start
        while (i < end) {
            val c = src[i]
            if (isTemplate && c == '\r') {
                sb.append('\n')
                i += if (i + 1 < end && src[i + 1] == '\n') 2 else 1
                continue
            }
            if (c != '\\') {
                sb.append(c)
                i++
                continue
            }
            i++
            if (i >= end) break
            when (val esc = src[i]) {
                'n' -> { sb.append('\n'); i++ }
                'r' -> { sb.append('\r'); i++ }
                't' -> { sb.append('\t'); i++ }
                'b' -> { sb.append('\b'); i++ }
                'f' -> { sb.append('\u000C'); i++ }
                'v' -> { sb.append('\u000B'); i++ }
                '0' -> {
                    val next = if (i + 1 < end) src[i + 1] else '\u0000'
                    if (next in '0'..'7') {
                        var valOct = 0
                        var j = i
                        while (j < end && j < i + 3 && src[j] in '0'..'7') {
                            valOct = (valOct shl 3) or (src[j] - '0')
                            j++
                        }
                        sb.append(valOct.toChar())
                        i = j
                    } else {
                        sb.append('\u0000')
                        i++
                    }
                }
                '\n', '\u2028', '\u2029' -> i++
                '\r' -> i += if (i + 1 < end && src[i + 1] == '\n') 2 else 1
                'x' -> {
                    if (i + 2 < end) {
                        val h1 = hexDigit(src[i + 1])
                        val h2 = hexDigit(src[i + 2])
                        if (h1 >= 0 && h2 >= 0) {
                            sb.append(((h1 shl 4) or h2).toChar())
                            i += 3
                        } else {
                            sb.append('x')
                            i++
                        }
                    } else {
                        sb.append('x')
                        i++
                    }
                }
                'u' -> {
                    if (i + 1 < end && src[i + 1] == '{') {
                        val close = src.indexOf('}', i + 2)
                        if (close in (i + 3) until end) {
                            var cp = 0
                            var valid = true
                            for (j in (i + 2) until close) {
                                val d = hexDigit(src[j])
                                if (d < 0) {
                                    valid = false
                                    break
                                }
                                cp = (cp shl 4) or d
                                if (cp > 0x10FFFF) {
                                    valid = false
                                    break
                                }
                            }
                            if (valid) {
                                appendCodePoint(sb, cp)
                                i = close + 1
                            } else {
                                sb.append('u')
                                i++
                            }
                        } else {
                            sb.append('u')
                            i++
                        }
                    } else if (i + 4 < end) {
                        val h1 = hexDigit(src[i + 1])
                        val h2 = hexDigit(src[i + 2])
                        val h3 = hexDigit(src[i + 3])
                        val h4 = hexDigit(src[i + 4])
                        if (h1 >= 0 && h2 >= 0 && h3 >= 0 && h4 >= 0) {
                            sb.append(((h1 shl 12) or (h2 shl 8) or (h3 shl 4) or h4).toChar())
                            i += 5
                        } else {
                            sb.append('u')
                            i++
                        }
                    } else {
                        sb.append('u')
                        i++
                    }
                }
                else -> {
                    sb.append(esc)
                    i++
                }
            }
        }
        return sb.toString()
    }

    private fun hexDigit(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    private fun appendCodePoint(sb: StringBuilder, cp: Int) {
        if (cp <= 0xFFFF) {
            sb.append(cp.toChar())
        } else {
            val adj = cp - 0x10000
            sb.append((0xD800 + (adj ushr 10)).toChar())
            sb.append((0xDC00 + (adj and 0x3FF)).toChar())
        }
    }
}
