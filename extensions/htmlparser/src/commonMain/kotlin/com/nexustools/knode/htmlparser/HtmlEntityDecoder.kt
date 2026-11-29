package com.nexustools.knode.htmlparser

/**
 * Full WHATWG HTML5 & XML character reference decoder and HTML/XML text/attribute escaper.
 *
 * Supports all 2,125 semicolon-terminated WHATWG named references, 106 legacy semicolon-less
 * named references (respecting the WHATWG attribute `=`/alphanumeric suppression rule),
 * decimal (`&#128512;`) and hexadecimal (`&#x1F600;`) numeric references with supplementary
 * UTF-16 surrogate pairs, Windows-1252 C1 remapping (`0x80..0x9F`), and lenient unescaped `&`.
 */
object HtmlEntityDecoder {
    private val WINDOWS_1252_C1 = charArrayOf(
        '\u20AC', // 0x80 -> EURO SIGN
        '\u0081', // 0x81
        '\u201A', // 0x82 -> SINGLE LOW-9 QUOTATION MARK
        '\u0192', // 0x83 -> LATIN SMALL LETTER F WITH HOOK
        '\u201E', // 0x84 -> DOUBLE LOW-9 QUOTATION MARK
        '\u2026', // 0x85 -> HORIZONTAL ELLIPSIS
        '\u2020', // 0x86 -> DAGGER
        '\u2021', // 0x87 -> DOUBLE DAGGER
        '\u02C6', // 0x88 -> MODIFIER LETTER CIRCUMFLEX ACCENT
        '\u2030', // 0x89 -> PER MILLE SIGN
        '\u0160', // 0x8A -> LATIN CAPITAL LETTER S WITH CARON
        '\u2039', // 0x8B -> SINGLE LEFT-POINTING ANGLE QUOTATION MARK
        '\u0152', // 0x8C -> LATIN CAPITAL LIGATURE OE
        '\u008D', // 0x8D
        '\u017D', // 0x8E -> LATIN CAPITAL LETTER Z WITH CARON
        '\u008F', // 0x8F
        '\u0090', // 0x90
        '\u2018', // 0x91 -> LEFT SINGLE QUOTATION MARK
        '\u2019', // 0x92 -> RIGHT SINGLE QUOTATION MARK
        '\u201C', // 0x93 -> LEFT DOUBLE QUOTATION MARK
        '\u201D', // 0x94 -> RIGHT DOUBLE QUOTATION MARK
        '\u2022', // 0x95 -> BULLET
        '\u2013', // 0x96 -> EN DASH
        '\u2014', // 0x97 -> EM DASH
        '\u02DC', // 0x98 -> SMALL TILDE
        '\u2122', // 0x99 -> TRADE MARK SIGN
        '\u0161', // 0x9A -> LATIN SMALL LETTER S WITH CARON
        '\u203A', // 0x9B -> SINGLE RIGHT-POINTING ANGLE QUOTATION MARK
        '\u0153', // 0x9C -> LATIN SMALL LIGATURE OE
        '\u009D', // 0x9D
        '\u017E', // 0x9E -> LATIN SMALL LETTER Z WITH CARON
        '\u0178'  // 0x9F -> LATIN CAPITAL LETTER Y WITH DIAERESIS
    )

    /**
     * Decodes HTML5 character references in [input].
     *
     * When [inAttribute] is `true`, semicolon-less legacy entities followed immediately by `=`
     * or an ASCII alphanumeric character are preserved literally per WHATWG HTML5 §13.2.5.73.
     */
    fun decodeHtml(input: String, inAttribute: Boolean = false): String =
        decode(input = input, xmlMode = false, inAttribute = inAttribute)

    /**
     * Decodes XML predefined (`&amp;`, `&lt;`, `&gt;`, `&quot;`, `&apos;`) and semicolon-terminated
     * numeric character references in [input].
     */
    fun decodeXml(input: String): String =
        decode(input = input, xmlMode = true, inAttribute = false)

    /**
     * Decodes character references in [input] using HTML5 ([xmlMode] = `false`) or XML ([xmlMode] = `true`) rules.
     */
    fun decode(input: String, xmlMode: Boolean = false, inAttribute: Boolean = false): String {
        val firstAmp = input.indexOf('&')
        if (firstAmp < 0) return input

        val len = input.length
        val sb = StringBuilder(len)
        sb.append(input, 0, firstAmp)

        val trie = trieFor(xmlMode)
        var i = firstAmp
        while (i < len) {
            val ch = input[i]
            if (ch != '&') {
                sb.append(ch)
                i++
                continue
            }
            if (i + 1 >= len) {
                sb.append('&')
                break
            }

            if (input[i + 1] == '#') {
                val decodedAdvance = tryDecodeNumeric(input, i, xmlMode, sb)
                if (decodedAdvance > 0) {
                    i += decodedAdvance
                    continue
                }
                sb.append('&')
                i++
                continue
            }

            var node = 0
            var j = i + 1
            var lastValue: String? = null
            var lastEnd = j
            var lastWithSemi = false

            while (j < len) {
                val c = input[j]
                val next = trie.step(node, c)
                if (next < 0) break
                node = next
                j++
                val v = trie.valueAt(node)
                if (v != null) {
                    lastValue = v
                    lastEnd = j
                    lastWithSemi = (c == ';')
                    if (lastWithSemi) break
                }
            }

            if (lastValue != null) {
                val suppressedInAttr = !xmlMode &&
                    inAttribute &&
                    !lastWithSemi &&
                    lastEnd < len &&
                    isAttributeSuppressionChar(input[lastEnd])
                if (!suppressedInAttr) {
                    sb.append(lastValue)
                    i = lastEnd
                    continue
                }
            }

            sb.append('&')
            i++
        }

        return sb.toString()
    }

    /**
     * Resolves a single named character reference (with or without trailing `;`).
     */
    fun decodeNamedEntity(name: String, xmlMode: Boolean = false): String? {
        if (name.isEmpty()) return null
        val trie = trieFor(xmlMode)
        var node = 0
        for (i in 0 until name.length) {
            node = trie.step(node, name[i])
            if (node < 0) return null
        }
        return trie.valueAt(node)
    }

    /**
     * Converts a numeric Unicode [codePoint] to a UTF-16 [String], applying WHATWG C1 Windows-1252
     * remapping (`0x80..0x9F`) when [applyHtmlC1Remap] is `true`, and returning `\uFFFD` for `0`,
     * UTF-16 surrogates, or values exceeding `0x10FFFF`.
     */
    fun decodeCodePoint(codePoint: Int, applyHtmlC1Remap: Boolean = true): String {
        val sb = StringBuilder(2)
        appendCodePoint(sb, codePoint, applyHtmlC1Remap)
        return sb.toString()
    }

    /**
     * Escapes `&`, `<`, and `>` in plain text for safe HTML/XML serialization.
     */
    fun escapeText(text: String): String {
        var needsEscape = false
        for (i in 0 until text.length) {
            val c = text[i]
            if (c == '&' || c == '<' || c == '>') {
                needsEscape = true
                break
            }
        }
        if (!needsEscape) return text

        val sb = StringBuilder(text.length + 8)
        for (i in 0 until text.length) {
            when (val c = text[i]) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    /**
     * Escapes `&` and `"` inside double-quoted attribute values.
     */
    fun escapeAttribute(value: String): String {
        var needsEscape = false
        for (i in 0 until value.length) {
            val c = value[i]
            if (c == '&' || c == '"') {
                needsEscape = true
                break
            }
        }
        if (!needsEscape) return value

        val sb = StringBuilder(value.length + 8)
        for (i in 0 until value.length) {
            when (val c = value[i]) {
                '&' -> sb.append("&amp;")
                '"' -> sb.append("&quot;")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    internal fun trieFor(xmlMode: Boolean): HtmlEntityTrie =
        if (xmlMode) HtmlEntityTable.xmlTrie else HtmlEntityTable.htmlTrie

    internal fun isAttributeSuppressionChar(ch: Char): Boolean =
        ch == '=' || ch in '0'..'9' || ch in 'A'..'Z' || ch in 'a'..'z'

    internal fun appendCodePoint(sb: StringBuilder, codePoint: Int, applyHtmlC1Remap: Boolean = true) {
        if (codePoint <= 0 || codePoint > 0x10FFFF || codePoint in 0xD800..0xDFFF) {
            sb.append('\uFFFD')
            return
        }
        if (applyHtmlC1Remap && codePoint in 0x80..0x9F) {
            sb.append(WINDOWS_1252_C1[codePoint - 0x80])
            return
        }
        if (codePoint <= 0xFFFF) {
            sb.append(codePoint.toChar())
        } else {
            val u = codePoint - 0x10000
            sb.append(((u ushr 10) + 0xD800).toChar())
            sb.append(((u and 0x3FF) + 0xDC00).toChar())
        }
    }

    private fun tryDecodeNumeric(input: String, ampIdx: Int, xmlMode: Boolean, sb: StringBuilder): Int {
        val len = input.length
        var j = ampIdx + 2
        if (j >= len) return 0

        val isHex = input[j] == 'x' || input[j] == 'X'
        if (isHex) j++

        var codePoint = 0L
        var digits = 0
        while (j < len) {
            val digit = if (isHex) hexValue(input[j]) else decValue(input[j])
            if (digit < 0) break
            digits++
            if (codePoint <= 0x10FFFFL) {
                codePoint = codePoint * (if (isHex) 16L else 10L) + digit
                if (codePoint > 0x10FFFFL) {
                    codePoint = 0x110000L
                }
            }
            j++
        }
        if (digits == 0) return 0

        val hasSemi = j < len && input[j] == ';'
        if (xmlMode && !hasSemi) return 0

        appendCodePoint(sb, codePoint.toInt(), applyHtmlC1Remap = !xmlMode)
        return (if (hasSemi) j + 1 else j) - ampIdx
    }

    private fun decValue(c: Char): Int =
        if (c in '0'..'9') c - '0' else -1

    private fun hexValue(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }
}
