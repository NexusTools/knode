package com.nexustools.knode.codeanalysis.internal

import com.nexustools.knode.ast.source.TextRange
import com.nexustools.knode.codeanalysis.IndexedSymbol
import com.nexustools.knode.codeanalysis.SymbolTable

internal enum class ScannedTokenKind {
    IDENT,
    NUMBER,
    STRING,
    COMMENT,
    DOC_COMMENT,
    PUNCT
}

internal data class ScannedToken(
    val kind: ScannedTokenKind,
    val start: Int,
    val end: Int,
    val text: String
) {
    val range: TextRange get() = TextRange.of(start, end)
}

internal data class SplitArgument(
    val text: String,
    val range: TextRange
)

internal object SourceTextScanner {

    fun scan(text: String, profile: LanguageSemanticProfile): List<ScannedToken> {
        val out = ArrayList<ScannedToken>(text.length / 6 + 8)
        val n = text.length
        var i = 0
        val supportsSlashSlash = "//" in profile.lineCommentPrefixes
        val supportsHash = "#" in profile.lineCommentPrefixes
        val supportsDashDash = "--" in profile.lineCommentPrefixes
        val supportsHtmlComment = profile.family == LanguageFamily.HTML || profile.family == LanguageFamily.MARKDOWN

        while (i < n) {
            val c = text[i]
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                i++
                continue
            }

            // HTML / Markdown comment <!-- ... -->
            if (supportsHtmlComment && c == '<' && text.startsWith("<!--", i)) {
                val close = text.indexOf("-->", i + 4)
                val end = if (close >= 0) close + 3 else n
                out.add(ScannedToken(ScannedTokenKind.COMMENT, i, end, text.substring(i, end)))
                i = end
                continue
            }

            // Block comment /* ... */ (with nested support for Kotlin/Rust/Swift)
            if (profile.hasBlockComments && c == '/' && i + 1 < n && text[i + 1] == '*') {
                val isDoc = i + 2 < n && text[i + 2] == '*'
                val nested = profile.languageId in setOf("kotlin", "rust", "swift")
                var j = i + 2
                var depth = 1
                while (j < n && depth > 0) {
                    if (nested && text[j] == '/' && j + 1 < n && text[j + 1] == '*') {
                        depth++
                        j += 2
                    } else if (text[j] == '*' && j + 1 < n && text[j + 1] == '/') {
                        depth--
                        j += 2
                    } else {
                        j++
                    }
                }
                val kind = if (isDoc) ScannedTokenKind.DOC_COMMENT else ScannedTokenKind.COMMENT
                out.add(ScannedToken(kind, i, j, text.substring(i, j)))
                i = j
                continue
            }

            // Line comments //, #, --
            if ((supportsSlashSlash && c == '/' && i + 1 < n && text[i + 1] == '/') ||
                (supportsHash && c == '#') ||
                (supportsDashDash && c == '-' && i + 1 < n && text[i + 1] == '-')
            ) {
                val isDoc = (supportsSlashSlash && text.startsWith("///", i))
                var j = i
                while (j < n && text[j] != '\n' && text[j] != '\r') j++
                val kind = if (isDoc) ScannedTokenKind.DOC_COMMENT else ScannedTokenKind.COMMENT
                out.add(ScannedToken(kind, i, j, text.substring(i, j)))
                i = j
                continue
            }

            // Triple-quoted strings (Python/Kotlin/Swift/Dart)
            if ((c == '"' || c == '\'') && i + 2 < n && text[i + 1] == c && text[i + 2] == c) {
                val delim = if (c == '"') "\"\"\"" else "'''"
                val close = text.indexOf(delim, i + 3)
                val end = if (close >= 0) close + 3 else n
                out.add(ScannedToken(ScannedTokenKind.STRING, i, end, text.substring(i, end)))
                i = end
                continue
            }

            // Strings "...", '...', `...`
            if (c == '"' || c == '\'' || c == '`') {
                // In Kotlin, backticks can enclose identifiers
                if (c == '`' && profile.languageId == "kotlin") {
                    val close = text.indexOf('`', i + 1)
                    if (close > i + 1 && !text.substring(i + 1, close).contains('\n')) {
                        val end = close + 1
                        out.add(ScannedToken(ScannedTokenKind.IDENT, i, end, text.substring(i + 1, close)))
                        i = end
                        continue
                    }
                }
                var j = i + 1
                while (j < n) {
                    val sc = text[j]
                    if (sc == '\\' && j + 1 < n) {
                        j += 2
                        continue
                    }
                    if (sc == c) {
                        j++
                        break
                    }
                    if (sc == '\n' && c != '`') break
                    j++
                }
                out.add(ScannedToken(ScannedTokenKind.STRING, i, j, text.substring(i, j)))
                i = j
                continue
            }

            // Numbers
            if (c in '0'..'9') {
                var j = i + 1
                while (j < n && (text[j] in '0'..'9' || text[j] in 'a'..'f' || text[j] in 'A'..'F' ||
                            text[j] == '.' || text[j] == '_' || text[j] == 'x' || text[j] == 'X' ||
                            text[j] == 'L' || text[j] == 'f' || text[j] == 'u')
                ) {
                    if (text[j] == '.' && (j + 1 >= n || text[j + 1] !in '0'..'9')) break
                    j++
                }
                out.add(ScannedToken(ScannedTokenKind.NUMBER, i, j, text.substring(i, j)))
                i = j
                continue
            }

            // CSS custom properties --foo or SCSS $var or PHP $var
            if ((profile.family == LanguageFamily.CSS && c == '-' && i + 1 < n && text[i + 1] == '-') ||
                ((profile.languageId == "php" || profile.family == LanguageFamily.CSS) && c == '$' && i + 1 < n && isIdentStart(text[i + 1]))
            ) {
                var j = i + 2
                while (j < n && (isIdentPart(text[j]) || (profile.family == LanguageFamily.CSS && text[j] == '-'))) j++
                out.add(ScannedToken(ScannedTokenKind.IDENT, i, j, text.substring(i, j)))
                i = j
                continue
            }

            // Identifiers
            if (isIdentStart(c)) {
                var j = i + 1
                while (j < n && isIdentPart(text[j])) j++
                out.add(ScannedToken(ScannedTokenKind.IDENT, i, j, text.substring(i, j)))
                i = j
                continue
            }

            // Multi-char operators & punct
            val two = if (i + 1 < n) text.substring(i, i + 2) else ""
            if (two in setOf("->", "::", "?.", "==", "!=", "<=", ">=", "+=", "-=", "*=", "/=", ":=", "=>", "&&", "||")) {
                out.add(ScannedToken(ScannedTokenKind.PUNCT, i, i + 2, two))
                i += 2
                continue
            }

            out.add(ScannedToken(ScannedTokenKind.PUNCT, i, i + 1, text.substring(i, i + 1)))
            i++
        }
        return out
    }

    fun isIdentStart(c: Char): Boolean =
        c in 'a'..'z' || c in 'A'..'Z' || c == '_'

    fun isIdentPart(c: Char): Boolean =
        isIdentStart(c) || c in '0'..'9'

    fun extractDocCommentBefore(text: String, declStart: Int): String? {
        var idx = declStart.coerceIn(0, text.length)
        // Skip backward over whitespace & leading annotations/decorators on preceding lines
        while (idx > 0) {
            var lineEnd = idx
            while (lineEnd > 0 && (text[lineEnd - 1] == ' ' || text[lineEnd - 1] == '\t' || text[lineEnd - 1] == '\r' || text[lineEnd - 1] == '\n')) {
                lineEnd--
            }
            if (lineEnd == 0) return null
            // Block doc comment /** ... */
            if (lineEnd >= 2 && text[lineEnd - 2] == '*' && text[lineEnd - 1] == '/') {
                val open = text.lastIndexOf("/**", lineEnd - 2)
                if (open >= 0) {
                    return cleanBlockDoc(text.substring(open, lineEnd))
                }
                return null
            }
            val lineStart = (text.lastIndexOf('\n', lineEnd - 1) + 1).coerceAtLeast(0)
            val line = text.substring(lineStart, lineEnd).trim()
            if (line.startsWith('@') || line.startsWith("#[") || line.startsWith('[')) {
                idx = lineStart
                continue
            }
            if (line.startsWith("///") || line.startsWith("# ")) {
                val lines = ArrayList<String>()
                var curStart = lineStart
                var curEnd = lineEnd
                while (true) {
                    val curLine = text.substring(curStart, curEnd).trim()
                    if (curLine.startsWith("///")) {
                        lines.add(curLine.removePrefix("///").trim())
                    } else if (curLine.startsWith("#")) {
                        lines.add(curLine.removePrefix("#").trim())
                    } else {
                        break
                    }
                    if (curStart == 0) break
                    var prevEnd = curStart - 1
                    while (prevEnd > 0 && (text[prevEnd - 1] == '\r' || text[prevEnd - 1] == '\n')) {
                        prevEnd--
                    }
                    if (prevEnd <= 0) break
                    curEnd = prevEnd
                    curStart = (text.lastIndexOf('\n', prevEnd - 1) + 1).coerceAtLeast(0)
                }
                lines.reverse()
                return lines.joinToString("\n").takeIf { it.isNotBlank() }
            }
            return null
        }
        return null
    }

    private fun cleanBlockDoc(raw: String): String {
        val inner = raw.removePrefix("/**").removeSuffix("*/")
        return inner.lines()
            .map { line -> line.trim().removePrefix("*").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    fun findMatchingParen(text: String, openParenIndex: Int, limit: Int = text.length): Int {
        if (openParenIndex < 0 || openParenIndex >= limit || text[openParenIndex] != '(') return -1
        var depth = 0
        var i = openParenIndex
        var inStr: Char? = null
        while (i < limit) {
            val c = text[i]
            if (inStr != null) {
                if (c == '\\' && i + 1 < limit) {
                    i += 2
                    continue
                }
                if (c == inStr) inStr = null
                i++
                continue
            }
            if (c == '"' || c == '\'') {
                inStr = c
                i++
                continue
            }
            when (c) {
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i++
        }
        return -1
    }

    fun splitTopLevelArgs(text: String, startOffset: Int, endOffset: Int): List<SplitArgument> {
        val slice = text.substring(startOffset, endOffset)
        if (slice.isBlank()) return emptyList()
        val result = ArrayList<SplitArgument>()
        var paren = 0
        var bracket = 0
        var brace = 0
        var angle = 0
        var inStr: Char? = null
        var itemStart = 0
        var i = 0
        while (i < slice.length) {
            val c = slice[i]
            if (inStr != null) {
                if (c == '\\' && i + 1 < slice.length) {
                    i += 2
                    continue
                }
                if (c == inStr) inStr = null
                i++
                continue
            }
            when (c) {
                '"', '\'' -> inStr = c
                '(' -> paren++
                ')' -> if (paren > 0) paren--
                '[' -> bracket++
                ']' -> if (bracket > 0) bracket--
                '{' -> brace++
                '}' -> if (brace > 0) brace--
                '<' -> if (paren == 0 && bracket == 0 && brace == 0) angle++
                '>' -> if (angle > 0) angle--
                ',' -> if (paren == 0 && bracket == 0 && brace == 0 && angle == 0) {
                    addTrimmedArg(slice, itemStart, i, startOffset, result)
                    itemStart = i + 1
                }
            }
            i++
        }
        addTrimmedArg(slice, itemStart, slice.length, startOffset, result)
        return result
    }

    private fun addTrimmedArg(
        slice: String,
        rawStart: Int,
        rawEnd: Int,
        baseOffset: Int,
        out: MutableList<SplitArgument>
    ) {
        var s = rawStart
        var e = rawEnd
        while (s < e && slice[s].isWhitespace()) s++
        while (e > s && slice[e - 1].isWhitespace()) e--
        if (e > s) {
            out.add(SplitArgument(slice.substring(s, e), TextRange.of(baseOffset + s, baseOffset + e)))
        }
    }

    fun inferLiteralOrExprType(
        expr: String,
        scopeId: Int,
        symbolTable: SymbolTable,
        allSymbolsByName: Map<String, List<IndexedSymbol>>,
        profile: LanguageSemanticProfile
    ): String? {
        val trimmed = expr.trim()
        if (trimmed.isEmpty()) return null
        if ((trimmed.startsWith('"') && trimmed.endsWith('"')) ||
            (trimmed.startsWith('\'') && trimmed.endsWith('\'') && (profile.languageId != "c" && profile.languageId != "cpp" && profile.languageId != "java")) ||
            (trimmed.startsWith('`') && trimmed.endsWith('`'))
        ) {
            return "String"
        }
        if (trimmed == "true" || trimmed == "false" || trimmed == "True" || trimmed == "False") {
            return "Boolean"
        }
        if (trimmed == "null" || trimmed == "None" || trimmed == "nil" || trimmed == "undefined" || trimmed == "nullptr") {
            return null
        }
        if (trimmed.matches(Regex("""-?\d+[lLuU]?"""))) {
            return if (profile.languageId == "typescript" || profile.languageId == "javascript") "number" else "Int"
        }
        if (trimmed.matches(Regex("""-?\d+\.\d+[fFdD]?"""))) {
            return if (profile.languageId == "typescript" || profile.languageId == "javascript") "number" else "Double"
        }
        if (trimmed.startsWith('[')) return "List"
        if (trimmed.startsWith('{') && !trimmed.contains("->")) return "Map"

        // new Foo(...) or Foo(...)
        val newMatch = Regex("""^(?:new\s+)?([A-Z][A-Za-z0-9_]*)\s*\(""").find(trimmed)
        if (newMatch != null) {
            return newMatch.groupValues[1]
        }

        // Plain identifier
        if (trimmed.matches(Regex("""\$?[A-Za-z_][A-Za-z0-9_]*"""))) {
            val sym = symbolTable.resolveInScopeChain(trimmed, scopeId).firstOrNull()
                ?: allSymbolsByName[trimmed]?.firstOrNull()
            return sym?.typeText ?: sym?.returnType
        }

        // Function call foo(...)
        val callMatch = Regex("""^([A-Za-z_][A-Za-z0-9_]*)\s*\(""").find(trimmed)
        if (callMatch != null) {
            val fnName = callMatch.groupValues[1]
            val fn = symbolTable.resolveInScopeChain(fnName, scopeId).firstOrNull()
                ?: allSymbolsByName[fnName]?.firstOrNull { it.isCallable() }
            if (fn != null) {
                return fn.returnType ?: fn.typeText
            }
        }

        // Member access or call obj.member or obj.member(...)
        val memberCallMatch = Regex("""^(\$?[A-Za-z_][A-Za-z0-9_]*)\s*(?:\.|->|\?\.)\s*([A-Za-z_][A-Za-z0-9_]*)(?:\s*\(.*)?$""").find(trimmed)
        if (memberCallMatch != null) {
            val recv = memberCallMatch.groupValues[1]
            val member = memberCallMatch.groupValues[2]
            val recvSym = symbolTable.resolveInScopeChain(recv, scopeId).firstOrNull()
                ?: allSymbolsByName[recv]?.firstOrNull()
            val recvTypeName = recvSym?.typeText?.substringBefore('<')?.trimEnd('?')
            if (recvTypeName != null) {
                val typeSym = allSymbolsByName[recvTypeName]?.firstOrNull { it.isTypeDeclaration() }
                if (typeSym != null) {
                    val memberSym = allSymbolsByName[member]?.firstOrNull { it.containerId == typeSym.id }
                    if (memberSym != null) {
                        return memberSym.returnType ?: memberSym.typeText
                    }
                }
            }
        }

        return null
    }
}
