package com.nexustools.knode.jest.gradle

/**
 * Strips Kotlin line/block comments and string/character literals while preserving line structure.
 */
internal object KJestSourceLexer {
    fun stripCommentsAndStrings(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        var blockDepth = 0
        var inLineComment = false
        var inString = false
        var inTripleString = false
        var inChar = false

        while (i < source.length) {
            val c = source[i]
            val next = if (i + 1 < source.length) source[i + 1] else '\u0000'
            val next2 = if (i + 2 < source.length) source[i + 2] else '\u0000'

            when {
                inLineComment -> {
                    if (c == '\n') {
                        inLineComment = false
                        out.append('\n')
                    }
                    i++
                }
                blockDepth > 0 -> {
                    if (c == '/' && next == '*') {
                        blockDepth++
                        i += 2
                    } else if (c == '*' && next == '/') {
                        blockDepth--
                        i += 2
                    } else {
                        if (c == '\n') out.append('\n')
                        i++
                    }
                }
                inTripleString -> {
                    if (c == '"' && next == '"' && next2 == '"') {
                        inTripleString = false
                        out.append("\"\"")
                        i += 3
                    } else {
                        if (c == '\n') out.append('\n')
                        i++
                    }
                }
                inString -> {
                    if (c == '\\') {
                        i += if (i + 1 < source.length) 2 else 1
                    } else if (c == '"') {
                        inString = false
                        out.append('"')
                        i++
                    } else {
                        if (c == '\n') out.append('\n')
                        i++
                    }
                }
                inChar -> {
                    if (c == '\\') {
                        i += if (i + 1 < source.length) 2 else 1
                    } else if (c == '\'') {
                        inChar = false
                        out.append('\'')
                        i++
                    } else {
                        i++
                    }
                }
                c == '/' && next == '/' -> {
                    inLineComment = true
                    i += 2
                }
                c == '/' && next == '*' -> {
                    blockDepth = 1
                    i += 2
                }
                c == '"' && next == '"' && next2 == '"' -> {
                    inTripleString = true
                    out.append("\"\"")
                    i += 3
                }
                c == '"' -> {
                    inString = true
                    out.append('"')
                    i++
                }
                c == '\'' -> {
                    inChar = true
                    out.append('\'')
                    i++
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return out.toString()
    }
}
