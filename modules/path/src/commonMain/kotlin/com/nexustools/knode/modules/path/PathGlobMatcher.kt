package com.nexustools.knode.modules.path

/**
 * Glob matching engine implementing Node.js `path.matchesGlob` semantics for POSIX and Win32 paths.
 */
internal object PathGlobMatcher {
    fun matches(path: String, pattern: String, windows: Boolean): Boolean {
        val normPath = normalizeSlashes(path, windows)
        val normPattern = normalizeSlashes(pattern, windows)
        val expandedPatterns = expandBraces(normPattern)
        for (candidate in expandedPatterns) {
            if (matchSegments(splitSegments(normPath), splitSegments(candidate), windows)) {
                return true
            }
        }
        return false
    }

    private fun normalizeSlashes(input: String, windows: Boolean): String {
        val out = if (windows) input.replace('\\', '/') else input
        val sb = StringBuilder(out.length)
        var lastSlash = false
        for (ch in out) {
            if (ch == '/') {
                if (!lastSlash) {
                    sb.append(ch)
                    lastSlash = true
                }
            } else {
                sb.append(ch)
                lastSlash = false
            }
        }
        return sb.toString()
    }

    private fun splitSegments(path: String): List<String> {
        if (path.isEmpty()) return listOf("")
        return path.split('/')
    }

    private fun expandBraces(pattern: String): List<String> {
        var openIdx = -1
        var depth = 0
        var escaped = false
        for (i in pattern.indices) {
            val ch = pattern[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (ch == '\\') {
                escaped = true
                continue
            }
            if (ch == '{') {
                if (depth == 0) openIdx = i
                depth++
            } else if (ch == '}' && depth > 0) {
                depth--
                if (depth == 0 && openIdx >= 0) {
                    val prefix = pattern.substring(0, openIdx)
                    val inner = pattern.substring(openIdx + 1, i)
                    val suffix = pattern.substring(i + 1)
                    val parts = splitTopLevelCommas(inner)
                    if (parts.size > 1) {
                        val results = mutableListOf<String>()
                        for (part in parts) {
                            results.addAll(expandBraces(prefix + part + suffix))
                        }
                        return results
                    }
                    // Single non-alternation brace group: treat literally
                    return listOf(pattern)
                }
            }
        }
        return listOf(pattern)
    }

    private fun splitTopLevelCommas(inner: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var depth = 0
        var escaped = false
        for (ch in inner) {
            if (escaped) {
                current.append(ch)
                escaped = false
                continue
            }
            if (ch == '\\') {
                current.append(ch)
                escaped = true
                continue
            }
            when (ch) {
                '{' -> {
                    depth++
                    current.append(ch)
                }
                '}' -> {
                    if (depth > 0) depth--
                    current.append(ch)
                }
                ',' -> {
                    if (depth == 0) {
                        result.add(current.toString())
                        current.setLength(0)
                    } else {
                        current.append(ch)
                    }
                }
                else -> current.append(ch)
            }
        }
        result.add(current.toString())
        return result
    }

    private fun matchSegments(
        pathSegs: List<String>,
        patSegs: List<String>,
        windows: Boolean
    ): Boolean {
        return matchSegRec(pathSegs, 0, patSegs, 0, windows)
    }

    private fun matchSegRec(
        pathSegs: List<String>,
        pi: Int,
        patSegs: List<String>,
        qi: Int,
        windows: Boolean
    ): Boolean {
        var pIdx = pi
        var qIdx = qi
        while (qIdx < patSegs.size) {
            val pat = patSegs[qIdx]
            if (pat == "**") {
                while (qIdx + 1 < patSegs.size && patSegs[qIdx + 1] == "**") {
                    qIdx++
                }
                if (qIdx == patSegs.size - 1) {
                    // Trailing ** matches zero or more segments (unless matching leading empty root vs non-empty)
                    return pIdx <= pathSegs.size
                }
                for (nextP in pIdx..pathSegs.size) {
                    if (matchSegRec(pathSegs, nextP, patSegs, qIdx + 1, windows)) {
                        return true
                    }
                }
                return false
            }
            if (pIdx >= pathSegs.size) return false
            if (!matchSingleSegment(pathSegs[pIdx], pat, windows)) return false
            pIdx++
            qIdx++
        }
        return pIdx == pathSegs.size
    }

    private fun matchSingleSegment(segment: String, pattern: String, windows: Boolean): Boolean {
        return matchChars(segment, 0, pattern, 0, windows)
    }

    private fun matchChars(
        text: String,
        ti: Int,
        pattern: String,
        pi: Int,
        windows: Boolean
    ): Boolean {
        var t = ti
        var p = pi
        while (p < pattern.length) {
            val pch = pattern[p]
            when {
                !windows && pch == '\\' -> {
                    p++
                    if (p >= pattern.length) {
                        if (t >= text.length || text[t] != '\\') return false
                        t++
                    } else {
                        if (t >= text.length || !charsEqual(text[t], pattern[p], windows)) return false
                        t++
                        p++
                    }
                }
                pch == '*' -> {
                    while (p < pattern.length && pattern[p] == '*') {
                        p++
                    }
                    if (p == pattern.length) return true
                    for (nextT in t..text.length) {
                        if (matchChars(text, nextT, pattern, p, windows)) return true
                    }
                    return false
                }
                pch == '?' -> {
                    if (t >= text.length) return false
                    t++
                    p++
                }
                pch == '[' -> {
                    if (t >= text.length) return false
                    val closeIdx = findClosingBracket(pattern, p + 1)
                    if (closeIdx < 0) {
                        if (!charsEqual(text[t], '[', windows)) return false
                        t++
                        p++
                    } else {
                        if (!matchCharClass(text[t], pattern.substring(p + 1, closeIdx), windows)) return false
                        t++
                        p = closeIdx + 1
                    }
                }
                else -> {
                    if (t >= text.length || !charsEqual(text[t], pch, windows)) return false
                    t++
                    p++
                }
            }
        }
        return t == text.length
    }

    private fun findClosingBracket(pattern: String, start: Int): Int {
        var i = start
        if (i < pattern.length && (pattern[i] == '!' || pattern[i] == '^')) i++
        if (i < pattern.length && pattern[i] == ']') i++
        while (i < pattern.length) {
            if (pattern[i] == ']') return i
            i++
        }
        return -1
    }

    private fun matchCharClass(ch: Char, spec: String, windows: Boolean): Boolean {
        if (spec.isEmpty()) return false
        var negated = false
        var idx = 0
        if (spec[0] == '!' || spec[0] == '^') {
            negated = true
            idx = 1
        }
        var matched = false
        val target = if (windows) ch.lowercaseChar() else ch
        while (idx < spec.length) {
            val startRaw = spec[idx]
            val startChar = if (windows) startRaw.lowercaseChar() else startRaw
            if (idx + 2 < spec.length && spec[idx + 1] == '-') {
                val endRaw = spec[idx + 2]
                val endChar = if (windows) endRaw.lowercaseChar() else endRaw
                if (target in startChar..endChar) {
                    matched = true
                    break
                }
                idx += 3
            } else {
                if (target == startChar) {
                    matched = true
                    break
                }
                idx++
            }
        }
        return if (negated) !matched else matched
    }

    private fun charsEqual(a: Char, b: Char, windows: Boolean): Boolean {
        return if (windows) a.equals(b, ignoreCase = true) else a == b
    }
}
