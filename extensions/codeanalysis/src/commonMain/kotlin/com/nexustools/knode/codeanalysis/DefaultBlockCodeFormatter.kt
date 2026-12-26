package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.source.TextRange

/**
 * Default indentation and whitespace [CodeFormatter] for brace-delimited and Python-indented languages.
 */
class DefaultBlockCodeFormatter : CodeFormatter {
    override val id: String = "builtin:default-block"
    override val languageIds: Set<String> = setOf(
        "kotlin", "java", "javascript", "typescript", "php", "swift",
        "c", "cpp", "objc", "csharp", "rust", "go", "dart", "css", "glsl", "json",
        "python"
    )
    override val priority: Int = 0

    override fun formatDocument(
        uri: String,
        text: String,
        options: CodeFormatOptions
    ): List<TextEdit> {
        val isPython = uri.substringAfterLast('.').lowercase() in setOf("py", "pyi")
        val formatted = if (isPython) {
            formatPythonText(text, options)
        } else {
            formatBraceText(text, options)
        }
        if (formatted == text) {
            return emptyList()
        }
        return listOf(TextEdit(TextRange.of(0, text.length), formatted))
    }

    override fun formatRange(
        uri: String,
        text: String,
        range: TextRange,
        options: CodeFormatOptions
    ): List<TextEdit> {
        val safeStart = range.start.coerceIn(0, text.length)
        val safeEnd = range.end.coerceIn(safeStart, text.length)
        var lineStart = safeStart
        while (lineStart > 0 && text[lineStart - 1] != '\n') {
            lineStart--
        }
        var lineEnd = safeEnd
        while (lineEnd < text.length && text[lineEnd] != '\n') {
            lineEnd++
        }
        val slice = text.substring(lineStart, lineEnd)
        val isPython = uri.substringAfterLast('.').lowercase() in setOf("py", "pyi")
        val baseDepth = if (isPython) 0 else computeBraceDepthBefore(text, lineStart)
        val rangeOptions = options.copy(insertFinalNewline = false)
        val formatted = if (isPython) {
            formatPythonText(slice, rangeOptions)
        } else {
            formatBraceText(slice, rangeOptions, initialDepth = baseDepth)
        }
        if (formatted == slice) {
            return emptyList()
        }
        return listOf(TextEdit(TextRange.of(lineStart, lineEnd), formatted))
    }

    private fun formatBraceText(
        text: String,
        options: CodeFormatOptions,
        initialDepth: Int = 0
    ): String {
        val indentUnit = if (options.insertSpaces) " ".repeat(options.tabSize.coerceAtLeast(1)) else "\t"
        val lineEnding = if (text.contains("\r\n")) "\r\n" else "\n"
        val normalized = text.replace("\r\n", "\n")
        val lines = normalized.split('\n')
        var depth = initialDepth.coerceAtLeast(0)
        val out = ArrayList<String>(lines.size)

        for (rawLine in lines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) {
                out.add("")
                continue
            }
            val leadingCloses = countLeadingClosers(trimmed)
            val lineDepth = (depth - leadingCloses).coerceAtLeast(0)
            val content = if (options.trimTrailingWhitespace) trimmed else rawLine.trimStart()
            out.add(indentUnit.repeat(lineDepth) + content)
            depth = (depth + computeBraceDelta(trimmed)).coerceAtLeast(0)
        }

        var result = out.joinToString(lineEnding)
        if (options.insertFinalNewline && result.isNotEmpty() && !result.endsWith(lineEnding)) {
            result += lineEnding
        }
        return result
    }

    private fun formatPythonText(
        text: String,
        options: CodeFormatOptions
    ): String {
        val indentUnit = if (options.insertSpaces) " ".repeat(options.tabSize.coerceAtLeast(1)) else "\t"
        val tabSize = options.tabSize.coerceAtLeast(1)
        val lineEnding = if (text.contains("\r\n")) "\r\n" else "\n"
        val normalized = text.replace("\r\n", "\n")
        val lines = normalized.split('\n')
        val out = ArrayList<String>(lines.size)

        for (rawLine in lines) {
            val trimmed = if (options.trimTrailingWhitespace) rawLine.trimEnd() else rawLine
            if (trimmed.trim().isEmpty()) {
                out.add("")
                continue
            }
            var spaces = 0
            var idx = 0
            while (idx < trimmed.length) {
                when (trimmed[idx]) {
                    ' ' -> spaces++
                    '\t' -> spaces += tabSize
                    else -> break
                }
                idx++
            }
            val level = spaces / tabSize
            val content = trimmed.substring(idx)
            out.add(indentUnit.repeat(level) + content)
        }

        var result = out.joinToString(lineEnding)
        if (options.insertFinalNewline && result.isNotEmpty() && !result.endsWith(lineEnding)) {
            result += lineEnding
        }
        return result
    }

    private fun computeBraceDepthBefore(text: String, offset: Int): Int {
        var depth = 0
        var i = 0
        while (i < offset && i < text.length) {
            val c = text[i]
            if (c == '"' || c == '\'') {
                i = skipString(text, i, c)
                continue
            }
            if (c == '/' && i + 1 < text.length && text[i + 1] == '/') {
                while (i < text.length && text[i] != '\n') i++
                continue
            }
            if (c == '{' || c == '(' || c == '[') depth++
            else if (c == '}' || c == ')' || c == ']') depth = (depth - 1).coerceAtLeast(0)
            i++
        }
        return depth
    }

    private fun countLeadingClosers(trimmed: String): Int {
        var count = 0
        for (c in trimmed) {
            if (c == '}' || c == ')' || c == ']') count++
            else break
        }
        return count
    }

    private fun computeBraceDelta(line: String): Int {
        var delta = 0
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (c == '"' || c == '\'') {
                i = skipString(line, i, c)
                continue
            }
            if (c == '/' && i + 1 < line.length && line[i + 1] == '/') {
                break
            }
            if (c == '{' || c == '(' || c == '[') delta++
            else if (c == '}' || c == ')' || c == ']') delta--
            i++
        }
        return delta
    }

    private fun skipString(text: String, start: Int, quote: Char): Int {
        var i = start + 1
        while (i < text.length) {
            val c = text[i]
            if (c == '\\') {
                i += 2
                continue
            }
            if (c == quote) {
                return i + 1
            }
            i++
        }
        return text.length
    }
}
