package com.nexustools.knode.ast.lex

import com.nexustools.knode.ast.model.AstException

/**
 * Zero-allocation canonical key normalizers and interners for namespace-qualified symbols
 * (e.g. `kphp` `ns$$sub$$name` and PHP 8 case-preserving constant leaves).
 */
class CanonicalKeyInterner(
    private val interner: SymbolInterner = SymbolInterner()
) {
    val size: Int
        get() = interner.size

    fun clear() {
        interner.clear()
    }

    /**
     * Lowercases ASCII letters and replaces every [fromSep] with [toSep], skipping leading
     * separator prefixes and skipping `StringBuilder` allocation when the slice is already canonical.
     */
    fun canonicalizeSeparatedLower(
        source: String,
        start: Int = 0,
        end: Int = source.length,
        fromSep: Char = '\\',
        toSep: String = "$$"
    ): String {
        checkRange(source, start, end)
        val effectiveStart = skipLeadingSeparators(source, start, end, fromSep, toSep)
        if (effectiveStart == end) {
            return interner.intern(source, effectiveStart, end)
        }
        var needsTransform = false
        for (i in effectiveStart until end) {
            val c = source[i]
            if (c == fromSep || c in 'A'..'Z') {
                needsTransform = true
                break
            }
        }
        if (!needsTransform) {
            return interner.intern(source, effectiveStart, end)
        }
        val sb = StringBuilder(end - effectiveStart + 8)
        for (i in effectiveStart until end) {
            val c = source[i]
            if (c == fromSep) {
                sb.append(toSep)
            } else if (c in 'A'..'Z') {
                sb.append((c.code + 32).toChar())
            } else {
                sb.append(c)
            }
        }
        return interner.intern(sb.toString())
    }

    /**
     * Lowercases the namespace prefix before the last separator and replaces [fromSep] with [toSep],
     * skipping leading separator prefixes while preserving exact character casing in the leaf name
     * after the last separator. Skips `StringBuilder` allocation when the slice is already canonical.
     */
    fun canonicalizePrefixLowerLeafExact(
        source: String,
        start: Int = 0,
        end: Int = source.length,
        fromSep: Char = '\\',
        toSep: String = "$$"
    ): String {
        checkRange(source, start, end)
        val effectiveStart = skipLeadingSeparators(source, start, end, fromSep, toSep)
        if (effectiveStart == end) {
            return interner.intern(source, effectiveStart, end)
        }
        var lastFromSep = -1
        for (i in (end - 1) downTo effectiveStart) {
            if (source[i] == fromSep) {
                lastFromSep = i
                break
            }
        }
        if (lastFromSep >= effectiveStart) {
            val sb = StringBuilder(end - effectiveStart + 8)
            for (i in effectiveStart until lastFromSep) {
                val c = source[i]
                if (c == fromSep) {
                    sb.append(toSep)
                } else if (c in 'A'..'Z') {
                    sb.append((c.code + 32).toChar())
                } else {
                    sb.append(c)
                }
            }
            sb.append(toSep)
            sb.append(source, lastFromSep + 1, end)
            return interner.intern(sb.toString())
        }

        val lastToSep = if (toSep.isEmpty()) -1 else findLastOccurrence(source, effectiveStart, end, toSep)
        if (lastToSep < effectiveStart) {
            return interner.intern(source, effectiveStart, end)
        }
        var prefixHasUpper = false
        for (i in effectiveStart until lastToSep) {
            if (source[i] in 'A'..'Z') {
                prefixHasUpper = true
                break
            }
        }
        if (!prefixHasUpper) {
            return interner.intern(source, effectiveStart, end)
        }
        val sb = StringBuilder(end - effectiveStart)
        for (i in effectiveStart until lastToSep) {
            val c = source[i]
            sb.append(if (c in 'A'..'Z') (c.code + 32).toChar() else c)
        }
        sb.append(source, lastToSep, end)
        return interner.intern(sb.toString())
    }

    private fun skipLeadingSeparators(
        source: String,
        start: Int,
        end: Int,
        fromSep: Char,
        toSep: String
    ): Int {
        var effectiveStart = start
        val toSepLen = toSep.length
        while (effectiveStart < end) {
            if (source[effectiveStart] == fromSep) {
                effectiveStart++
            } else if (toSepLen > 0 &&
                end - effectiveStart >= toSepLen &&
                source.regionMatches(effectiveStart, toSep, 0, toSepLen, ignoreCase = false)
            ) {
                effectiveStart += toSepLen
            } else {
                break
            }
        }
        return effectiveStart
    }

    private fun findLastOccurrence(source: String, start: Int, end: Int, needle: String): Int {
        val nLen = needle.length
        if (nLen == 0 || end - start < nLen) return -1
        val firstChar = needle[0]
        for (i in (end - nLen) downTo start) {
            if (source[i] == firstChar && source.regionMatches(i, needle, 0, nLen, ignoreCase = false)) {
                return i
            }
        }
        return -1
    }

    private fun checkRange(source: String, start: Int, end: Int) {
        if (start < 0 || end > source.length || start > end) {
            throw AstException(
                "CanonicalKeyInterner range ($start, $end) out of bounds 0..${source.length}",
                code = "AST_RANGE_OUT_OF_BOUNDS"
            )
        }
    }
}
