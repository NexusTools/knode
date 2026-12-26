package com.nexustools.knode.codeanalysis

/**
 * Gitignore-style glob path filter supporting directory prefixes, double-star globs,
 * character classes, and negated `!pattern` un-ignore rules.
 */
class GitignoreFilter(
    patterns: List<String> = DEFAULT_IGNORE_PATTERNS
) {
    private data class Rule(
        val raw: String,
        val negated: Boolean,
        val directoryOnly: Boolean,
        val anchored: Boolean,
        val regex: Regex
    )

    private val rules: List<Rule> = patterns.mapNotNull(::compileRule)

    fun isIgnored(relativePath: String, isDirectory: Boolean = false): Boolean {
        val norm = relativePath.replace('\\', '/').trimStart('/')
        if (norm.isEmpty()) return false
        var ignored = false
        for (rule in rules) {
            if (rule.directoryOnly) {
                if (matchesDirectoryPrefix(rule, norm) || (isDirectory && matchesRule(rule, norm))) {
                    ignored = !rule.negated
                }
            } else if (matchesRule(rule, norm)) {
                ignored = !rule.negated
            }
        }
        return ignored
    }

    fun withAdditionalPatterns(extraPatterns: List<String>): GitignoreFilter =
        GitignoreFilter(rules.map { it.raw } + extraPatterns)

    private fun matchesDirectoryPrefix(rule: Rule, normPath: String): Boolean {
        val segments = normPath.split('/')
        if (segments.size <= 1) return false
        val sb = StringBuilder()
        for (i in 0 until segments.size - 1) {
            if (i > 0) sb.append('/')
            sb.append(segments[i])
            if (matchesRule(rule, sb.toString())) {
                return true
            }
        }
        return false
    }

    private fun matchesRule(rule: Rule, normPath: String): Boolean {
        if (rule.regex.matches(normPath)) return true
        if (!rule.anchored) {
            val fileName = normPath.substringAfterLast('/')
            if (rule.regex.matches(fileName)) return true
        }
        return false
    }

    companion object {
        val DEFAULT_IGNORE_PATTERNS: List<String> = listOf(
            ".git/",
            ".gradle/",
            ".kotlin/",
            ".idea/",
            "build/",
            "dist/",
            "out/",
            "target/",
            "node_modules/",
            "__pycache__/",
            ".venv/",
            "vendor/",
            "bin/",
            "obj/",
            "*.class",
            "*.o",
            "*.obj",
            "*.so",
            "*.dll",
            "*.dylib",
            "*.pyc"
        )

        private fun compileRule(rawLine: String): Rule? {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith('#')) return null
            var body = trimmed
            val negated = body.startsWith('!')
            if (negated) {
                body = body.substring(1).trim()
                if (body.isEmpty()) return null
            }
            val directoryOnly = body.endsWith('/')
            if (directoryOnly) {
                body = body.trimEnd('/')
            }
            val anchored = body.startsWith('/') || body.contains('/')
            val clean = body.trimStart('/')
            val regexStr = globToRegex(clean, anchored)
            return Rule(
                raw = rawLine,
                negated = negated,
                directoryOnly = directoryOnly,
                anchored = anchored,
                regex = Regex(regexStr)
            )
        }

        private fun globToRegex(glob: String, anchored: Boolean): String {
            val sb = StringBuilder()
            sb.append('^')
            if (!anchored && !glob.startsWith("**/")) {
                sb.append("(?:.+/)?")
            }
            var i = 0
            while (i < glob.length) {
                val c = glob[i]
                when {
                    c == '*' && i + 1 < glob.length && glob[i + 1] == '*' -> {
                        if (i + 2 < glob.length && glob[i + 2] == '/') {
                            sb.append("(?:.+/)?")
                            i += 3
                        } else {
                            sb.append(".*")
                            i += 2
                        }
                    }
                    c == '*' -> {
                        sb.append("[^/]*")
                        i++
                    }
                    c == '?' -> {
                        sb.append("[^/]")
                        i++
                    }
                    c == '[' -> {
                        val close = glob.indexOf(']', i + 1)
                        if (close > i) {
                            sb.append(glob, i, close + 1)
                            i = close + 1
                        } else {
                            sb.append("\\[")
                            i++
                        }
                    }
                    c in ".+^$(){}|\\]" -> {
                        sb.append('\\').append(c)
                        i++
                    }
                    else -> {
                        sb.append(c)
                        i++
                    }
                }
            }
            sb.append('$')
            return sb.toString()
        }
    }
}
