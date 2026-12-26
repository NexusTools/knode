package com.nexustools.knode.ast.lex

/**
 * Zero-allocation keyword comparison helpers operating directly on `(source, start, end)` ranges.
 */
object KeywordMatcher {

    fun equalsRange(source: String, start: Int, end: Int, keyword: String): Boolean {
        val len = end - start
        if (len != keyword.length || start < 0 || end > source.length) return false
        if (len == 0) return true
        if (source[start] != keyword[0]) return false
        for (i in 1 until len) {
            if (source[start + i] != keyword[i]) return false
        }
        return true
    }

    fun equalsRangeIgnoreAsciiCase(source: String, start: Int, end: Int, keyword: String): Boolean {
        val len = end - start
        if (len != keyword.length || start < 0 || end > source.length) return false
        if (len == 0) return true
        if (toAsciiLower(source[start]) != toAsciiLower(keyword[0])) return false
        for (i in 1 until len) {
            if (toAsciiLower(source[start + i]) != toAsciiLower(keyword[i])) return false
        }
        return true
    }

    private fun toAsciiLower(c: Char): Char =
        if (c in 'A'..'Z') (c.code + 32).toChar() else c
}
