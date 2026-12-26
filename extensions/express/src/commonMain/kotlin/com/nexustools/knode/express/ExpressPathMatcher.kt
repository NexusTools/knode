package com.nexustools.knode.express

/**
 * Compiled Express path matcher supporting static segments, `:param`, `:param?`,
 * `:param(regex)`, `*` wildcard segments, prefix matching, `caseSensitive`, and `strict`
 * trailing-slash matching.
 */
class ExpressPathMatcher(
    val pattern: String,
    val end: Boolean = true,
    val caseSensitive: Boolean = false,
    val strict: Boolean = false
) {
    /**
     * Result of matching a request path against this [ExpressPathMatcher].
     */
    data class MatchResult(
        val matchedPath: String,
        val params: Map<String, String>
    )

    private val paramNames = ArrayList<String>()
    private val compiledRegex: Regex

    init {
        val normalizedPattern = if (pattern.isEmpty()) "/" else pattern
        val regexSource = buildRegex(normalizedPattern, end, strict, paramNames)
        val options = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
        compiledRegex = Regex(regexSource, options)
    }

    /**
     * Matches [path] against this pattern, returning a [MatchResult] with the consumed prefix
     * and decoded route parameters, or `null` if it does not match.
     */
    fun match(path: String): MatchResult? {
        val candidate = if (path.isEmpty()) "/" else path
        val result = compiledRegex.find(candidate) ?: return null
        val params = LinkedHashMap<String, String>()
        for (i in paramNames.indices) {
            val groupVal = result.groupValues.getOrNull(i + 1)
            if (groupVal != null && groupVal.isNotEmpty()) {
                params[paramNames[i]] = groupVal
            }
        }
        return MatchResult(
            matchedPath = result.groupValues[0],
            params = params
        )
    }

    companion object {
        private val REGEX_META = setOf('.', '+', '^', '$', '{', '}', '(', ')', '|', '[', ']', '\\')

        private fun escapeLiteral(text: String): String = buildString(text.length) {
            for (ch in text) {
                if (ch in REGEX_META) append('\\')
                append(ch)
            }
        }

        private fun buildRegex(
            pattern: String,
            end: Boolean,
            strict: Boolean,
            outParams: MutableList<String>
        ): String {
            if (pattern == "/" && !end) {
                return "^(?:/|$)"
            }
            if (pattern == "*") {
                outParams.add("0")
                return "^(.*)$"
            }

            val sb = StringBuilder("^")
            var i = 0
            while (i < pattern.length) {
                val ch = pattern[i]
                when (ch) {
                    '*' -> {
                        outParams.add("wildcard")
                        sb.append("(.*)")
                        i++
                    }
                    ':' -> {
                        val nameStart = i + 1
                        var j = nameStart
                        while (j < pattern.length && (pattern[j].isLetterOrDigit() || pattern[j] == '_')) {
                            j++
                        }
                        if (j == nameStart) {
                            sb.append(escapeLiteral(":"))
                            i++
                            continue
                        }
                        val name = pattern.substring(nameStart, j)
                        var customPattern = "[^/]+"
                        var optional = false

                        if (j < pattern.length && pattern[j] == '(') {
                            var depth = 0
                            var k = j
                            while (k < pattern.length) {
                                if (pattern[k] == '(') depth++
                                else if (pattern[k] == ')') {
                                    depth--
                                    if (depth == 0) break
                                }
                                k++
                            }
                            if (k < pattern.length && pattern[k] == ')') {
                                customPattern = pattern.substring(j + 1, k)
                                j = k + 1
                            }
                        }
                        if (j < pattern.length && pattern[j] == '?') {
                            optional = true
                            j++
                        }
                        outParams.add(name)
                        if (optional) {
                            if (sb.endsWith("/")) {
                                sb.deleteAt(sb.length - 1)
                                sb.append("(?:/(").append(customPattern).append("))?")
                            } else {
                                sb.append("(?:(").append(customPattern).append("))?")
                            }
                        } else {
                            sb.append('(').append(customPattern).append(')')
                        }
                        i = j
                    }
                    else -> {
                        sb.append(escapeLiteral(ch.toString()))
                        i++
                    }
                }
            }

            if (end) {
                if (!strict && !sb.endsWith("/")) {
                    sb.append("/?")
                }
                sb.append('$')
            } else {
                if (!sb.endsWith("/")) {
                    sb.append("(?:/|$)")
                }
            }
            return sb.toString()
        }
    }
}
