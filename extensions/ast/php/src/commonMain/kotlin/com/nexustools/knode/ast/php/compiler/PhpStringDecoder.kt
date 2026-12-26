package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange

internal object PhpStringDecoder {

    fun decodeSingleQuoted(src: String, start: Int, end: Int, isBinary: Boolean): String {
        val contentStart = if (isBinary) start + 2 else start + 1
        val contentEnd = if (end > contentStart && src[end - 1] == '\'') end - 1 else end
        var hasEscape = false
        for (i in contentStart until contentEnd) {
            if (src[i] == '\\') {
                hasEscape = true
                break
            }
        }
        if (!hasEscape) return src.substring(contentStart, contentEnd)
        val sb = StringBuilder(contentEnd - contentStart)
        var i = contentStart
        while (i < contentEnd) {
            val c = src[i]
            if (c == '\\' && i + 1 < contentEnd) {
                val n = src[i + 1]
                if (n == '\'' || n == '\\') {
                    sb.append(n)
                    i += 2
                    continue
                }
            }
            sb.append(c)
            i++
        }
        return sb.toString()
    }

    fun decodeDoubleQuotedPart(src: String, start: Int, end: Int, quoteChar: Char): String {
        var hasEscape = false
        for (i in start until end) {
            if (src[i] == '\\') {
                hasEscape = true
                break
            }
        }
        if (!hasEscape) return src.substring(start, end)
        val sb = StringBuilder(end - start)
        var i = start
        while (i < end) {
            val c = src[i]
            if (c == '\\' && i + 1 < end) {
                val next = src[i + 1]
                when (next) {
                    'n' -> { sb.append('\n'); i += 2 }
                    'r' -> { sb.append('\r'); i += 2 }
                    't' -> { sb.append('\t'); i += 2 }
                    'v' -> { sb.append('\u000B'); i += 2 }
                    'e' -> { sb.append('\u001B'); i += 2 }
                    'f' -> { sb.append('\u000C'); i += 2 }
                    '\\' -> { sb.append('\\'); i += 2 }
                    '$' -> { sb.append('$'); i += 2 }
                    '"' -> {
                        if (quoteChar == '"' || quoteChar == '\u0000') {
                            sb.append('"'); i += 2
                        } else {
                            sb.append('\\'); sb.append('"'); i += 2
                        }
                    }
                    '`' -> {
                        if (quoteChar == '`') {
                            sb.append('`'); i += 2
                        } else {
                            sb.append('\\'); sb.append('`'); i += 2
                        }
                    }
                    'x', 'X' -> {
                        val h1 = if (i + 2 < end) hexDigit(src[i + 2]) else -1
                        if (h1 >= 0) {
                            val h2 = if (i + 3 < end) hexDigit(src[i + 3]) else -1
                            if (h2 >= 0) {
                                sb.append(((h1 shl 4) or h2).toChar())
                                i += 4
                            } else {
                                sb.append(h1.toChar())
                                i += 3
                            }
                        } else {
                            sb.append('\\'); sb.append(next); i += 2
                        }
                    }
                    'u' -> {
                        if (i + 2 < end && src[i + 2] == '{') {
                            val close = src.indexOf('}', i + 3)
                            if (close in (i + 4)..end) {
                                var cp = 0
                                var valid = true
                                for (k in (i + 3) until close) {
                                    val d = hexDigit(src[k])
                                    if (d < 0) {
                                        valid = false
                                        break
                                    }
                                    cp = (cp shl 4) or d
                                }
                                if (valid && cp in 0..0x10FFFF) {
                                    appendCodePoint(sb, cp)
                                    i = close + 1
                                    continue
                                }
                            }
                        }
                        sb.append('\\'); sb.append('u'); i += 2
                    }
                    in '0'..'7' -> {
                        var oct = next - '0'
                        var count = 1
                        var j = i + 2
                        while (j < end && count < 3 && src[j] in '0'..'7') {
                            oct = (oct shl 3) or (src[j] - '0')
                            count++
                            j++
                        }
                        sb.append((oct and 0xFF).toChar())
                        i = j
                    }
                    else -> {
                        sb.append('\\')
                        sb.append(next)
                        i += 2
                    }
                }
                continue
            }
            sb.append(c)
            i++
        }
        return sb.toString()
    }

    /**
     * PHP 7.3+ flexible heredoc/nowdoc closing-indent stripping & validation.
     * Strips the trailing newline before the closing marker and removes [closingIndent]
     * from every non-empty line, throwing [PhpParseException] on invalid indentation.
     */
    fun stripHeredocIndent(
        rawBody: String,
        closingIndent: String,
        doc: SourceDocument,
        range: TextRange
    ): String {
        val trimmed = when {
            rawBody.endsWith("\r\n") -> rawBody.substring(0, rawBody.length - 2)
            rawBody.endsWith("\n") || rawBody.endsWith("\r") -> rawBody.substring(0, rawBody.length - 1)
            else -> rawBody
        }
        if (closingIndent.isEmpty() || trimmed.isEmpty()) return trimmed

        val hasSpaces = closingIndent.indexOf(' ') >= 0
        val hasTabs = closingIndent.indexOf('\t') >= 0
        if (hasSpaces && hasTabs) {
            throw PhpParseException(
                "Invalid indentation - tabs and spaces cannot be mixed in heredoc/nowdoc closing marker",
                span = doc.spanOf(range),
                range = range
            )
        }

        val lines = trimmed.split('\n')
        val out = StringBuilder(trimmed.length)
        val indentLen = closingIndent.length
        for (idx in lines.indices) {
            val lineWithCr = lines[idx]
            val hasCr = lineWithCr.endsWith('\r')
            val line = if (hasCr) lineWithCr.substring(0, lineWithCr.length - 1) else lineWithCr
            if (line.isNotEmpty()) {
                if (!line.startsWith(closingIndent)) {
                    throw PhpParseException(
                        "Invalid body indentation level (expecting an indentation level of at least $indentLen)",
                        span = doc.spanOf(range),
                        range = range
                    )
                }
                out.append(line, indentLen, line.length)
            }
            if (hasCr) out.append('\r')
            if (idx + 1 < lines.size) out.append('\n')
        }
        return out.toString()
    }

    private fun hexDigit(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> 10 + (c - 'a')
        in 'A'..'F' -> 10 + (c - 'A')
        else -> -1
    }

    private fun appendCodePoint(sb: StringBuilder, cp: Int) {
        if (cp <= 0xFFFF) {
            sb.append(cp.toChar())
        } else {
            val adj = cp - 0x10000
            sb.append((0xD800 + (adj shr 10)).toChar())
            sb.append((0xDC00 + (adj and 0x3FF)).toChar())
        }
    }
}
