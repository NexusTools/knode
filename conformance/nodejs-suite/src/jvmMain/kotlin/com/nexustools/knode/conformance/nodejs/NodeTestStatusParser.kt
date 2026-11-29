package com.nexustools.knode.conformance.nodejs

import java.io.File
import java.util.Locale

/**
 * Parser and evaluator for upstream Node.js `*.status` files (`root.status` plus suite-specific
 * `.status` files) replicating `tools/test.py` condition and rule semantics (`$system`, `$arch`,
 * `$mode`, `$type`, `&&`, `||`, `,`, `if`, `def`, `prefix`, `SLOW`, `PASS,FAIL`, `PASS,FLAKY`, `SKIP`).
 */
class NodeTestStatusParser(
    private val sections: List<StatusSection>,
    private val defs: Map<String, StatusExpr>
) {
    sealed interface StatusExpr {
        fun evaluate(env: NodeHostEnvironment, defs: Map<String, StatusExpr>): Boolean
        fun outcomes(env: NodeHostEnvironment, defs: Map<String, StatusExpr>): Set<String>
    }

    private data class ConstExpr(val value: Boolean) : StatusExpr {
        override fun evaluate(env: NodeHostEnvironment, defs: Map<String, StatusExpr>): Boolean = value
        override fun outcomes(env: NodeHostEnvironment, defs: Map<String, StatusExpr>): Set<String> = emptySet()
    }

    private data class VarExpr(val name: String) : StatusExpr {
        override fun evaluate(env: NodeHostEnvironment, defs: Map<String, StatusExpr>): Boolean = false
        override fun outcomes(env: NodeHostEnvironment, defs: Map<String, StatusExpr>): Set<String> =
            when (name) {
                "system" -> setOf(env.system.lowercase(Locale.ROOT))
                "arch" -> setOf(env.arch.lowercase(Locale.ROOT))
                "mode" -> setOf(env.mode.lowercase(Locale.ROOT))
                "type" -> setOf(env.type.lowercase(Locale.ROOT))
                else -> emptySet()
            }
    }

    private data class OutcomeExpr(val name: String) : StatusExpr {
        override fun evaluate(env: NodeHostEnvironment, defs: Map<String, StatusExpr>): Boolean = false
        override fun outcomes(env: NodeHostEnvironment, defs: Map<String, StatusExpr>): Set<String> {
            val defExpr = defs[name]
            return defExpr?.outcomes(env, defs) ?: setOf(name)
        }
    }

    private data class BinaryExpr(
        val left: StatusExpr,
        val op: String,
        val right: StatusExpr
    ) : StatusExpr {
        override fun evaluate(env: NodeHostEnvironment, defs: Map<String, StatusExpr>): Boolean =
            when (op) {
                "||", "," -> left.evaluate(env, defs) || right.evaluate(env, defs)
                "&&" -> left.evaluate(env, defs) && right.evaluate(env, defs)
                "if" -> false
                "==" -> {
                    val leftOutcomes = left.outcomes(env, defs)
                    val rightOutcomes = right.outcomes(env, defs)
                    if (left is VarExpr && left.name == "system") {
                        rightOutcomes.any { env.matchesSystem(it) }
                    } else if (left is VarExpr && left.name == "arch") {
                        rightOutcomes.any { env.matchesArch(it) }
                    } else {
                        leftOutcomes.any { it in rightOutcomes }
                    }
                }
                else -> false
            }

        override fun outcomes(env: NodeHostEnvironment, defs: Map<String, StatusExpr>): Set<String> =
            when (op) {
                "||", "," -> left.outcomes(env, defs) + right.outcomes(env, defs)
                "&&" -> left.outcomes(env, defs).intersect(right.outcomes(env, defs))
                "if" -> if (right.evaluate(env, defs)) left.outcomes(env, defs) else emptySet()
                else -> emptySet()
            }
    }

    data class StatusRule(
        val rawPath: String,
        val pathMatchers: List<Regex>,
        val expr: StatusExpr
    ) {
        fun matches(testSegments: List<String>): Boolean {
            if (pathMatchers.size > testSegments.size) return false
            for (i in pathMatchers.indices) {
                if (!pathMatchers[i].matches(testSegments[i])) return false
            }
            return true
        }
    }

    data class StatusSection(
        val condition: StatusExpr,
        val rules: List<StatusRule>
    )

    fun classify(
        suite: String,
        relativePathWithoutExt: String,
        env: NodeHostEnvironment = NodeHostEnvironment.detectCurrent()
    ): NodeStatusClassification {
        val segments = buildList {
            add(suite)
            for (part in relativePathWithoutExt.split('/', '\\')) {
                if (part.isNotEmpty()) {
                    add(stripJsExtension(part))
                }
            }
        }
        val activeRules = sections
            .filter { it.condition.evaluate(env, defs) }
            .flatMap { it.rules }

        val matchedOutcomes = linkedSetOf<NodeStatusOutcome>()
        for (rule in activeRules) {
            if (rule.matches(segments)) {
                for (token in rule.expr.outcomes(env, defs)) {
                    parseOutcomeToken(token)?.let { matchedOutcomes.add(it) }
                }
            }
        }

        if (matchedOutcomes.isEmpty()) {
            matchedOutcomes.add(NodeStatusOutcome.PASS)
        } else if (NodeStatusOutcome.SLOW in matchedOutcomes) {
            matchedOutcomes.add(NodeStatusOutcome.PASS)
        }
        if (NodeStatusOutcome.FLAKY in matchedOutcomes && NodeStatusOutcome.PASS !in matchedOutcomes) {
            matchedOutcomes.add(NodeStatusOutcome.PASS)
        }

        val isSlow = NodeStatusOutcome.SLOW in matchedOutcomes
        val isSkip = NodeStatusOutcome.SKIP in matchedOutcomes
        val isFlaky = NodeStatusOutcome.FLAKY in matchedOutcomes
        val allowsPass = NodeStatusOutcome.PASS in matchedOutcomes ||
            NodeStatusOutcome.OKAY in matchedOutcomes ||
            NodeStatusOutcome.DONTCARE in matchedOutcomes
        val allowsFail = NodeStatusOutcome.FAIL in matchedOutcomes ||
            NodeStatusOutcome.FLAKY in matchedOutcomes ||
            NodeStatusOutcome.DONTCARE in matchedOutcomes

        return NodeStatusClassification(
            outcomes = matchedOutcomes.toSet(),
            isSlow = isSlow,
            isSkip = isSkip,
            isFlaky = isFlaky,
            allowsPass = allowsPass,
            allowsFail = allowsFail
        )
    }

    companion object {
        private val HEADER_PATTERN = Regex("""\[([^]]+)]""")
        private val RULE_PATTERN = Regex("""\s*([^: ]*)\s*:(.*)""")
        private val DEF_PATTERN = Regex("""^def\s*(\w+)\s*=(.*)$""")
        private val PREFIX_PATTERN = Regex("""^\s*prefix\s+([\w_.\-/]+)$""")

        fun loadFromTestRoot(testRoot: File): NodeTestStatusParser {
            val sections = mutableListOf<StatusSection>()
            val defs = linkedMapOf<String, StatusExpr>()
            val statusFiles = buildList {
                val rootStatus = File(testRoot, "root.status")
                if (rootStatus.isFile) add(rootStatus)
                testRoot.listFiles()
                    ?.filter { it.isDirectory }
                    ?.sortedBy { it.name }
                    ?.forEach { dir ->
                        val suiteStatus = File(dir, "${dir.name}.status")
                        if (suiteStatus.isFile) add(suiteStatus)
                    }
            }
            for (file in statusFiles) {
                parseInto(file.readText(Charsets.UTF_8), sections, defs)
            }
            return NodeTestStatusParser(sections, defs)
        }

        fun parseText(content: String): NodeTestStatusParser {
            val sections = mutableListOf<StatusSection>()
            val defs = linkedMapOf<String, StatusExpr>()
            parseInto(content, sections, defs)
            return NodeTestStatusParser(sections, defs)
        }

        private fun parseInto(
            content: String,
            sections: MutableList<StatusSection>,
            defs: MutableMap<String, StatusExpr>
        ) {
            var currentRules = mutableListOf<StatusRule>()
            var currentCondition: StatusExpr = ConstExpr(true)
            var prefix = emptyList<Regex>()

            fun flushSection() {
                if (currentRules.isNotEmpty()) {
                    sections.add(StatusSection(currentCondition, currentRules.toList()))
                    currentRules = mutableListOf()
                }
            }

            for (rawLine in content.lines()) {
                val cleaned = stripComment(rawLine).trim()
                if (cleaned.isEmpty()) continue

                val headerMatch = HEADER_PATTERN.matchEntire(cleaned)
                if (headerMatch != null) {
                    flushSection()
                    currentCondition = parseExpression(headerMatch.groupValues[1].trim())
                    continue
                }

                val prefixMatch = PREFIX_PATTERN.matchEntire(cleaned)
                if (prefixMatch != null) {
                    prefix = splitPathMatchers(prefixMatch.groupValues[1].trim())
                    continue
                }

                val defMatch = DEF_PATTERN.matchEntire(cleaned)
                if (defMatch != null) {
                    val name = defMatch.groupValues[1].lowercase(Locale.ROOT)
                    defs[name] = parseExpression(defMatch.groupValues[2].trim())
                    continue
                }

                val ruleMatch = RULE_PATTERN.matchEntire(cleaned)
                if (ruleMatch != null) {
                    val rawPath = ruleMatch.groupValues[1].trim()
                    val valueStr = ruleMatch.groupValues[2].trim()
                    val matchers = prefix + splitPathMatchers(rawPath)
                    val expr = parseExpression(valueStr)
                    currentRules.add(StatusRule(rawPath, matchers, expr))
                    continue
                }
            }
            flushSection()
        }

        private fun stripComment(line: String): String {
            val idx = line.indexOf('#')
            return if (idx >= 0) line.substring(0, idx) else line
        }

        private fun splitPathMatchers(rawPath: String): List<Regex> =
            rawPath.split('/')
                .filter { it.isNotEmpty() }
                .map { segment ->
                    val stripped = stripJsExtension(segment)
                    val regexStr = buildString {
                        append('^')
                        for (ch in stripped) {
                            if (ch == '*') append(".*") else append(Regex.escape(ch.toString()))
                        }
                        append('$')
                    }
                    Regex(regexStr)
                }

        private fun stripJsExtension(segment: String): String = when {
            segment.endsWith(".mjs") -> segment.dropLast(4)
            segment.endsWith(".cjs") -> segment.dropLast(4)
            segment.endsWith(".js") -> segment.dropLast(3)
            else -> segment
        }

        private fun parseOutcomeToken(token: String): NodeStatusOutcome? =
            when (token.lowercase(Locale.ROOT)) {
                "pass" -> NodeStatusOutcome.PASS
                "fail" -> NodeStatusOutcome.FAIL
                "crash" -> NodeStatusOutcome.CRASH
                "timeout" -> NodeStatusOutcome.TIMEOUT
                "skip" -> NodeStatusOutcome.SKIP
                "slow" -> NodeStatusOutcome.SLOW
                "flaky" -> NodeStatusOutcome.FLAKY
                "okay" -> NodeStatusOutcome.OKAY
                "dontcare" -> NodeStatusOutcome.DONTCARE
                else -> null
            }

        private fun parseExpression(expr: String): StatusExpr {
            val tokens = tokenize(expr)
            require(tokens.isNotEmpty()) { "Malformed .status expression: '$expr'" }
            val state = TokenCursor(tokens)
            val parsed = parseLogical(state)
            require(!state.hasMore()) { "Unexpected trailing token '${state.current()}' in .status expression: '$expr'" }
            return parsed
        }

        private fun tokenize(expr: String): List<String> {
            val out = mutableListOf<String>()
            var i = 0
            while (i < expr.length) {
                val ch = expr[i]
                when {
                    ch.isWhitespace() -> i++
                    ch == '(' || ch == ')' || ch == '$' || ch == ',' -> {
                        out.add(ch.toString())
                        i++
                    }
                    i + 1 < expr.length && (expr.substring(i, i + 2) == "&&" ||
                        expr.substring(i, i + 2) == "||" ||
                        expr.substring(i, i + 2) == "==") -> {
                        out.add(expr.substring(i, i + 2))
                        i += 2
                    }
                    isIdentChar(ch) -> {
                        val start = i
                        while (i < expr.length && isIdentChar(expr[i])) i++
                        out.add(expr.substring(start, i))
                    }
                    else -> throw IllegalArgumentException("Unexpected character '$ch' in .status expression: '$expr'")
                }
            }
            return out
        }

        private fun isIdentChar(ch: Char): Boolean = ch.isLetterOrDigit() || ch == '_'

        private class TokenCursor(private val tokens: List<String>) {
            var index: Int = 0
            fun hasMore(): Boolean = index < tokens.size
            fun current(): String = tokens[index]
            fun advance(): String = tokens[index++]
        }

        private fun parseLogical(cursor: TokenCursor): StatusExpr {
            var left = parseConditional(cursor)
            while (cursor.hasMore() && (cursor.current() == "&&" || cursor.current() == "||" || cursor.current() == ",")) {
                val op = cursor.advance()
                val right = parseConditional(cursor)
                left = BinaryExpr(left, op, right)
            }
            return left
        }

        private fun parseConditional(cursor: TokenCursor): StatusExpr {
            var left = parseOperator(cursor)
            while (cursor.hasMore() && cursor.current() == "if") {
                cursor.advance()
                val right = parseOperator(cursor)
                left = BinaryExpr(left, "if", right)
            }
            return left
        }

        private fun parseOperator(cursor: TokenCursor): StatusExpr {
            var left = parseAtomic(cursor)
            while (cursor.hasMore() && cursor.current() == "==") {
                val op = cursor.advance()
                val right = parseOperator(cursor)
                left = BinaryExpr(left, op, right)
            }
            return left
        }

        private fun parseAtomic(cursor: TokenCursor): StatusExpr {
            require(cursor.hasMore()) { "Unexpected end of .status expression" }
            return when (val tok = cursor.current()) {
                "true" -> {
                    cursor.advance()
                    ConstExpr(true)
                }
                "false" -> {
                    cursor.advance()
                    ConstExpr(false)
                }
                "$" -> {
                    cursor.advance()
                    require(cursor.hasMore()) { "Expected variable name after '$'" }
                    VarExpr(cursor.advance().lowercase(Locale.ROOT))
                }
                "(" -> {
                    cursor.advance()
                    val inner = parseLogical(cursor)
                    require(cursor.hasMore() && cursor.current() == ")") { "Missing closing ')' in .status expression" }
                    cursor.advance()
                    inner
                }
                else -> {
                    cursor.advance()
                    OutcomeExpr(tok.lowercase(Locale.ROOT))
                }
            }
        }
    }
}
