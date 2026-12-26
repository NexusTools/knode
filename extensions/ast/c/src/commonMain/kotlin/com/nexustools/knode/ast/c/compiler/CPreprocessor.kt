package com.nexustools.knode.ast.c.compiler

import com.nexustools.knode.ast.model.AstDiagnostic
import com.nexustools.knode.ast.model.AstDiagnosticSeverity
import com.nexustools.knode.ast.source.TextRange

/**
 * Deterministic, sandboxed C preprocessor supporting object-like and function-like macros,
 * `#undef`, `#if`/`#ifdef`/`#ifndef`/`#elif`/`#else`/`#endif`, `#pragma once`, and
 * virtual `#include <...>` / `#include "..."` resolution with circular-include protection.
 */
class CPreprocessor(private val config: CPreprocessorConfig = CPreprocessorConfig()) {
    private sealed class Macro {
        abstract val name: String

        data class ObjectMacro(override val name: String, val body: String) : Macro()

        data class FunctionMacro(
            override val name: String,
            val params: List<String>,
            val isVariadic: Boolean,
            val body: String
        ) : Macro()
    }

    private data class ConditionalFrame(
        val parentActive: Boolean,
        var branchTaken: Boolean,
        var currentActive: Boolean
    )

    private val macros: MutableMap<String, Macro> = LinkedHashMap()
    private val pragmaOnceHeaders: MutableSet<String> = LinkedHashSet()
    private val activeIncludes: MutableSet<String> = LinkedHashSet()
    private val diagnostics: MutableList<AstDiagnostic> = ArrayList()
    private val output = StringBuilder()

    /**
     * Preprocesses [source] as virtual file [fileName] and returns the expanded source text
     * along with any preprocessor diagnostics.
     */
    fun process(source: String, fileName: String = "<input>"): String {
        macros.clear()
        pragmaOnceHeaders.clear()
        activeIncludes.clear()
        diagnostics.clear()
        output.clear()

        for ((name, value) in config.initialDefines) {
            macros[name] = Macro.ObjectMacro(name, value)
        }

        activeIncludes.add(fileName)
        processUnit(source, fileName, 0)
        activeIncludes.remove(fileName)
        return output.toString()
    }

    /** Diagnostics recorded during the most recent [process] call. */
    fun getDiagnostics(): List<AstDiagnostic> = diagnostics.toList()

    private fun isActive(stack: List<ConditionalFrame>): Boolean =
        stack.isEmpty() || stack.last().currentActive

    private fun processUnit(source: String, fileName: String, includeDepth: Int) {
        val logicalLines = splitLogicalLines(source)
        val condStack = ArrayList<ConditionalFrame>()

        for ((lineIndex, line) in logicalLines.withIndex()) {
            if (output.length > config.maxOutputLength) {
                reportError("Preprocessor output exceeded maxOutputLength (${config.maxOutputLength})", fileName, lineIndex)
                return
            }

            val trimmed = line.trimStart()
            if (trimmed.startsWith('#')) {
                val directive = trimmed.substring(1).trimStart()
                handleDirective(directive, condStack, fileName, lineIndex, includeDepth)
                output.append('\n')
            } else if (isActive(condStack)) {
                output.append(expandMacros(line, 0))
                output.append('\n')
            } else {
                output.append('\n')
            }
        }

        if (condStack.isNotEmpty()) {
            reportError("Unterminated conditional directive in $fileName", fileName, logicalLines.size)
        }
    }

    private fun splitLogicalLines(source: String): List<String> {
        val normalized = source.replace("\r\n", "\n").replace('\r', '\n')
        val raw = normalized.split('\n')
        val result = ArrayList<String>(raw.size)
        val acc = StringBuilder()
        var i = 0
        while (i < raw.size) {
            val line = raw[i]
            if (line.endsWith('\\')) {
                acc.append(line.dropLast(1))
                acc.append(' ')
            } else {
                acc.append(line)
                result.add(acc.toString())
                acc.clear()
            }
            i++
        }
        if (acc.isNotEmpty()) {
            result.add(acc.toString())
        }
        return result
    }

    private fun handleDirective(
        directive: String,
        condStack: MutableList<ConditionalFrame>,
        fileName: String,
        lineIndex: Int,
        includeDepth: Int
    ) {
        if (directive.isEmpty()) return
        val nameEnd = directive.indexOfFirst { it.isWhitespace() || it == '(' || it == '"' || it == '<' }
        val name = if (nameEnd < 0) directive else directive.substring(0, nameEnd)
        val rest = if (nameEnd < 0) "" else directive.substring(nameEnd).trim()

        when (name) {
            "if" -> {
                val parentActive = isActive(condStack)
                val cond = if (parentActive) evaluateCondition(rest) else false
                condStack.add(ConditionalFrame(parentActive, cond, parentActive && cond))
            }
            "ifdef" -> {
                val parentActive = isActive(condStack)
                val id = rest.takeWhile { isIdentPart(it) }
                val cond = parentActive && macros.containsKey(id)
                condStack.add(ConditionalFrame(parentActive, cond, cond))
            }
            "ifndef" -> {
                val parentActive = isActive(condStack)
                val id = rest.takeWhile { isIdentPart(it) }
                val cond = parentActive && !macros.containsKey(id)
                condStack.add(ConditionalFrame(parentActive, cond, cond))
            }
            "elif" -> {
                if (condStack.isEmpty()) {
                    reportError("#elif without matching #if", fileName, lineIndex)
                    return
                }
                val frame = condStack.last()
                if (!frame.parentActive || frame.branchTaken) {
                    frame.currentActive = false
                } else {
                    val cond = evaluateCondition(rest)
                    frame.branchTaken = cond
                    frame.currentActive = cond
                }
            }
            "else" -> {
                if (condStack.isEmpty()) {
                    reportError("#else without matching #if", fileName, lineIndex)
                    return
                }
                val frame = condStack.last()
                if (!frame.parentActive || frame.branchTaken) {
                    frame.currentActive = false
                } else {
                    frame.branchTaken = true
                    frame.currentActive = true
                }
            }
            "endif" -> {
                if (condStack.isEmpty()) {
                    reportError("#endif without matching #if", fileName, lineIndex)
                    return
                }
                condStack.removeAt(condStack.size - 1)
            }
            "define" -> if (isActive(condStack)) handleDefine(rest, fileName, lineIndex)
            "undef" -> if (isActive(condStack)) {
                val id = rest.takeWhile { isIdentPart(it) }
                if (id.isNotEmpty()) macros.remove(id)
            }
            "pragma" -> if (isActive(condStack)) {
                if (rest.trim() == "once") {
                    pragmaOnceHeaders.add(fileName)
                }
            }
            "include" -> if (isActive(condStack)) handleInclude(rest, fileName, lineIndex, includeDepth)
            "error" -> if (isActive(condStack)) reportError("#error $rest", fileName, lineIndex)
            "warning" -> if (isActive(condStack)) reportWarning("#warning $rest", fileName, lineIndex)
        }
    }

    private fun handleDefine(rest: String, fileName: String, lineIndex: Int) {
        val idEnd = rest.indexOfFirst { !isIdentPart(it) }
        val name = if (idEnd < 0) rest else rest.substring(0, idEnd)
        if (name.isEmpty()) {
            reportError("Empty macro name in #define", fileName, lineIndex)
            return
        }
        val afterName = if (idEnd < 0) "" else rest.substring(idEnd)
        if (afterName.startsWith('(')) {
            val closeIdx = afterName.indexOf(')')
            if (closeIdx < 0) {
                reportError("Unterminated macro parameter list for $name", fileName, lineIndex)
                return
            }
            val paramText = afterName.substring(1, closeIdx).trim()
            val params = ArrayList<String>()
            var isVariadic = false
            if (paramText.isNotEmpty()) {
                for (p in paramText.split(',')) {
                    val trimmed = p.trim()
                    if (trimmed == "...") {
                        isVariadic = true
                    } else if (trimmed.isNotEmpty()) {
                        params.add(trimmed)
                    }
                }
            }
            val body = afterName.substring(closeIdx + 1).trim()
            macros[name] = Macro.FunctionMacro(name, params, isVariadic, body)
        } else {
            macros[name] = Macro.ObjectMacro(name, afterName.trim())
        }
    }

    private fun handleInclude(rest: String, fileName: String, lineIndex: Int, includeDepth: Int) {
        val expanded = expandMacros(rest, 0).trim()
        val isSystem: Boolean
        val headerName: String
        when {
            expanded.startsWith('<') && expanded.contains('>') -> {
                isSystem = true
                headerName = expanded.substring(1, expanded.indexOf('>'))
            }
            expanded.startsWith('"') && expanded.indexOf('"', 1) > 0 -> {
                isSystem = false
                headerName = expanded.substring(1, expanded.indexOf('"', 1))
            }
            else -> {
                reportError("Invalid #include argument: $rest", fileName, lineIndex)
                return
            }
        }

        if (headerName in pragmaOnceHeaders) return
        if (headerName in activeIncludes) {
            reportError("Circular #include detected: $headerName", fileName, lineIndex)
            return
        }
        if (includeDepth >= config.maxIncludeDepth) {
            reportError("Maximum #include depth (${config.maxIncludeDepth}) exceeded for $headerName", fileName, lineIndex)
            return
        }

        val content = config.includeResolver(headerName, isSystem)
        if (content == null) {
            reportWarning("Virtual header not found: $headerName", fileName, lineIndex)
            return
        }

        activeIncludes.add(headerName)
        processUnit(content, headerName, includeDepth + 1)
        activeIncludes.remove(headerName)
    }

    private fun expandMacros(input: String, depth: Int): String {
        if (depth >= config.maxMacroExpansionDepth) return input
        val sb = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            if (ch == '"' || ch == '\'') {
                val end = scanQuotedLiteral(input, i, ch)
                sb.append(input, i, end)
                i = end
                continue
            }
            if (ch == '/' && i + 1 < input.length && input[i + 1] == '/') {
                sb.append(input, i, input.length)
                break
            }
            if (ch == '/' && i + 1 < input.length && input[i + 1] == '*') {
                val end = input.indexOf("*/", i + 2)
                val stop = if (end < 0) input.length else end + 2
                sb.append(input, i, stop)
                i = stop
                continue
            }
            if (isIdentStart(ch)) {
                val start = i
                i++
                while (i < input.length && isIdentPart(input[i])) i++
                val name = input.substring(start, i)
                val macro = macros[name]
                when (macro) {
                    is Macro.ObjectMacro -> sb.append(expandMacros(macro.body, depth + 1))
                    is Macro.FunctionMacro -> {
                        var j = i
                        while (j < input.length && input[j].isWhitespace()) j++
                        if (j < input.length && input[j] == '(') {
                            val (args, afterParen) = parseMacroArgs(input, j)
                            if (afterParen > j) {
                                val substituted = substituteFunctionMacro(macro, args)
                                sb.append(expandMacros(substituted, depth + 1))
                                i = afterParen
                            } else {
                                sb.append(name)
                            }
                        } else {
                            sb.append(name)
                        }
                    }
                    null -> sb.append(name)
                }
                continue
            }
            sb.append(ch)
            i++
        }
        return sb.toString()
    }

    private fun parseMacroArgs(input: String, openParen: Int): Pair<List<String>, Int> {
        val args = ArrayList<String>()
        var depth = 0
        var i = openParen + 1
        var argStart = i
        while (i < input.length) {
            val ch = input[i]
            when (ch) {
                '"', '\'' -> i = scanQuotedLiteral(input, i, ch) - 1
                '(' -> depth++
                ')' -> {
                    if (depth == 0) {
                        val last = input.substring(argStart, i).trim()
                        if (last.isNotEmpty() || args.isNotEmpty()) args.add(last)
                        return args to (i + 1)
                    }
                    depth--
                }
                ',' -> if (depth == 0) {
                    args.add(input.substring(argStart, i).trim())
                    argStart = i + 1
                }
            }
            i++
        }
        return emptyList<String>() to openParen
    }

    private fun substituteFunctionMacro(macro: Macro.FunctionMacro, args: List<String>): String {
        val map = HashMap<String, String>()
        for (idx in macro.params.indices) {
            map[macro.params[idx]] = if (idx < args.size) args[idx] else ""
        }
        val varArgs = if (macro.isVariadic && args.size > macro.params.size) {
            args.subList(macro.params.size, args.size).joinToString(", ")
        } else {
            ""
        }

        val body = macro.body
        val sb = StringBuilder(body.length)
        var i = 0
        while (i < body.length) {
            val ch = body[i]
            if (ch == '#' && i + 1 < body.length && body[i + 1] != '#') {
                i++
                while (i < body.length && body[i].isWhitespace()) i++
                val start = i
                while (i < body.length && isIdentPart(body[i])) i++
                val paramName = body.substring(start, i)
                val valText = if (paramName == "__VA_ARGS__") varArgs else map[paramName] ?: paramName
                sb.append('"').append(valText.replace("\\", "\\\\").replace("\"", "\\\"")).append('"')
                continue
            }
            if (isIdentStart(ch)) {
                val start = i
                i++
                while (i < body.length && isIdentPart(body[i])) i++
                val name = body.substring(start, i)
                when {
                    name == "__VA_ARGS__" && macro.isVariadic -> sb.append(varArgs)
                    map.containsKey(name) -> sb.append(map[name])
                    else -> sb.append(name)
                }
                continue
            }
            sb.append(ch)
            i++
        }
        return sb.toString().replace("##", "")
    }

    private fun evaluateCondition(rawExpr: String): Boolean {
        val withDefined = replaceDefined(rawExpr)
        val expanded = expandMacros(withDefined, 0)
        return CondExprParser(expanded).parse() != 0L
    }

    private fun replaceDefined(expr: String): String {
        val sb = StringBuilder(expr.length)
        var i = 0
        while (i < expr.length) {
            if (expr.startsWith("defined", i) &&
                (i == 0 || !isIdentPart(expr[i - 1])) &&
                (i + 7 >= expr.length || !isIdentPart(expr[i + 7]))
            ) {
                var j = i + 7
                while (j < expr.length && expr[j].isWhitespace()) j++
                val hasParen = j < expr.length && expr[j] == '('
                if (hasParen) {
                    j++
                    while (j < expr.length && expr[j].isWhitespace()) j++
                }
                val start = j
                while (j < expr.length && isIdentPart(expr[j])) j++
                val name = expr.substring(start, j)
                if (hasParen) {
                    while (j < expr.length && expr[j].isWhitespace()) j++
                    if (j < expr.length && expr[j] == ')') j++
                }
                sb.append(if (macros.containsKey(name)) '1' else '0')
                i = j
            } else {
                sb.append(expr[i])
                i++
            }
        }
        return sb.toString()
    }

    private fun scanQuotedLiteral(input: String, start: Int, quote: Char): Int {
        var i = start + 1
        while (i < input.length) {
            val ch = input[i]
            if (ch == '\\' && i + 1 < input.length) {
                i += 2
                continue
            }
            if (ch == quote) return i + 1
            i++
        }
        return input.length
    }

    private fun isIdentStart(ch: Char): Boolean = ch == '_' || ch == '$' || ch in 'a'..'z' || ch in 'A'..'Z'
    private fun isIdentPart(ch: Char): Boolean = isIdentStart(ch) || ch in '0'..'9'

    private fun reportError(message: String, fileName: String, lineIndex: Int) {
        diagnostics.add(
            AstDiagnostic(
                severity = AstDiagnosticSeverity.ERROR,
                code = "CPP_ERROR",
                message = "$message ($fileName:${lineIndex + 1})",
                range = TextRange.of(0, 0)
            )
        )
    }

    private fun reportWarning(message: String, fileName: String, lineIndex: Int) {
        diagnostics.add(
            AstDiagnostic(
                severity = AstDiagnosticSeverity.WARNING,
                code = "CPP_WARNING",
                message = "$message ($fileName:${lineIndex + 1})",
                range = TextRange.of(0, 0)
            )
        )
    }

    private class CondExprParser(private val text: String) {
        private var pos = 0

        fun parse(): Long = parseOr()

        private fun skipWs() {
            while (pos < text.length && text[pos].isWhitespace()) pos++
        }

        private fun match(s: String): Boolean {
            skipWs()
            if (text.startsWith(s, pos)) {
                pos += s.length
                return true
            }
            return false
        }

        private fun parseOr(): Long {
            var left = parseAnd()
            while (match("||")) {
                val right = parseAnd()
                left = if (left != 0L || right != 0L) 1L else 0L
            }
            return left
        }

        private fun parseAnd(): Long {
            var left = parseEq()
            while (match("&&")) {
                val right = parseEq()
                left = if (left != 0L && right != 0L) 1L else 0L
            }
            return left
        }

        private fun parseEq(): Long {
            var left = parseRel()
            while (true) {
                left = when {
                    match("==") -> if (left == parseRel()) 1L else 0L
                    match("!=") -> if (left != parseRel()) 1L else 0L
                    else -> return left
                }
            }
        }

        private fun parseRel(): Long {
            var left = parseAdd()
            while (true) {
                left = when {
                    match("<=") -> if (left <= parseAdd()) 1L else 0L
                    match(">=") -> if (left >= parseAdd()) 1L else 0L
                    match("<") -> if (left < parseAdd()) 1L else 0L
                    match(">") -> if (left > parseAdd()) 1L else 0L
                    else -> return left
                }
            }
        }

        private fun parseAdd(): Long {
            var left = parseMul()
            while (true) {
                left = when {
                    match("+") -> left + parseMul()
                    match("-") -> left - parseMul()
                    else -> return left
                }
            }
        }

        private fun parseMul(): Long {
            var left = parseUnary()
            while (true) {
                left = when {
                    match("*") -> left * parseUnary()
                    match("/") -> {
                        val r = parseUnary()
                        if (r == 0L) 0L else left / r
                    }
                    match("%") -> {
                        val r = parseUnary()
                        if (r == 0L) 0L else left % r
                    }
                    else -> return left
                }
            }
        }

        private fun parseUnary(): Long {
            skipWs()
            return when {
                match("!") -> if (parseUnary() == 0L) 1L else 0L
                match("-") -> -parseUnary()
                match("+") -> parseUnary()
                else -> parsePrimary()
            }
        }

        private fun parsePrimary(): Long {
            skipWs()
            if (match("(")) {
                val v = parseOr()
                match(")")
                return v
            }
            val start = pos
            while (pos < text.length && (text[pos].isLetterOrDigit() || text[pos] == '_')) pos++
            val token = text.substring(start, pos)
            if (token.isEmpty()) return 0L
            val stripped = token.trimEnd('u', 'U', 'l', 'L')
            return when {
                stripped.startsWith("0x", ignoreCase = true) -> stripped.substring(2).toLongOrNull(16) ?: 0L
                stripped.startsWith("0b", ignoreCase = true) -> stripped.substring(2).toLongOrNull(2) ?: 0L
                stripped.all { it in '0'..'9' } -> stripped.toLongOrNull() ?: 0L
                else -> 0L
            }
        }
    }
}
