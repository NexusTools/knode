package com.nexustools.knode.ast.toml

import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstBracketPair
import com.nexustools.knode.ast.model.AstDiagnostic
import com.nexustools.knode.ast.model.AstDiagnosticSeverity
import com.nexustools.knode.ast.model.AstFoldingKind
import com.nexustools.knode.ast.model.AstFoldingRange
import com.nexustools.knode.ast.model.AstOutlineSymbol
import com.nexustools.knode.ast.model.AstOutlineSymbolKind
import com.nexustools.knode.ast.model.AstParseMode
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.model.AstParseResult
import com.nexustools.knode.ast.model.AstProgram
import com.nexustools.knode.ast.model.AstStructuralInfo
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange
import com.nexustools.knode.ast.syntax.SyntaxTreeBuilder

internal class TomlParser(
    private val doc: SourceDocument,
    private val tokens: TokenBuffer,
    private val options: AstParseOptions
) {
    private val tokenCount: Int = tokens.size
    private val rawKinds: IntArray = tokens.rawKinds()
    private val rawStarts: IntArray = tokens.rawStarts()
    private val rawEnds: IntArray = tokens.rawEnds()
    private val rawFlags: IntArray = tokens.rawFlags()
    private val diagnostics = ArrayList<AstDiagnostic>()
    private val bracketPairs = ArrayList<AstBracketPair>((tokenCount ushr 4).coerceAtLeast(8))
    private val foldingRanges = ArrayList<AstFoldingRange>((tokenCount ushr 5).coerceAtLeast(8))
    private val comments = ArrayList<TomlAstNode.CommentNode>()
    private val cst: SyntaxTreeBuilder? =
        if (options.mode == AstParseMode.LOSSLESS_CST_AND_AST) SyntaxTreeBuilder((tokenCount * 2).coerceAtLeast(32)) else null

    private var pos: Int = 0
    private var abortParsing: Boolean = false

    fun parse(): AstParseResult {
        cst?.startNode(CST_PROGRAM, 0)
        val rootEntries = ArrayList<TomlAstNode.KeyValueNode>()
        val tables = ArrayList<TomlAstNode.TableNode>()

        var activeTablePath: List<String>? = null
        var activeIsArrayTable = false
        var activeTableStart = 0
        var activeHeaderRange = TextRange.EMPTY
        val activeEntries = ArrayList<TomlAstNode.KeyValueNode>()

        while (pos < tokens.size && !abortParsing) {
            skipNewlinesAndComments()
            if (pos >= tokens.size || abortParsing) break

            val k = currentKind()
            if (k == TomlTokenKind.LBRACKET) {
                if (activeTablePath != null) {
                    val endOff = if (activeEntries.isNotEmpty()) activeEntries.last().range.end else activeHeaderRange.end
                    val tableRange = TextRange.of(activeTableStart, endOff)
                    addFoldingIfMultiline(tableRange, AstFoldingKind.REGION, "[${activeTablePath.joinToString(".")}]")
                    tables.add(
                        TomlAstNode.TableNode(
                            activeTablePath,
                            activeIsArrayTable,
                            activeHeaderRange,
                            activeEntries.toList(),
                            tableRange
                        )
                    )
                    activeEntries.clear()
                }
                val header = parseTableHeader()
                activeTablePath = header.first
                activeIsArrayTable = header.second
                activeHeaderRange = header.third
                activeTableStart = header.third.start
            } else {
                val kv = parseKeyValue(allowNewlineAfter = true)
                if (kv != null) {
                    if (activeTablePath != null) {
                        activeEntries.add(kv)
                    } else {
                        rootEntries.add(kv)
                    }
                }
            }
        }

        if (activeTablePath != null) {
            val endOff = if (activeEntries.isNotEmpty()) activeEntries.last().range.end else activeHeaderRange.end
            val tableRange = TextRange.of(activeTableStart, endOff)
            addFoldingIfMultiline(tableRange, AstFoldingKind.REGION, "[${activeTablePath.joinToString(".")}]")
            tables.add(
                TomlAstNode.TableNode(
                    activeTablePath,
                    activeIsArrayTable,
                    activeHeaderRange,
                    activeEntries.toList(),
                    tableRange
                )
            )
        }

        val allNodes = ArrayList<TomlAstNode>(rootEntries.size + tables.size + comments.size)
        allNodes.addAll(rootEntries)
        allNodes.addAll(tables)
        if (options.collectComments && comments.isNotEmpty()) {
            allNodes.addAll(comments)
        }

        cst?.finishNode(doc.length)
        val tree = cst?.build()
        val program = AstProgram(doc, TomlAstLanguagePlugin.id, allNodes)
        val structural = buildStructuralInfo(rootEntries, tables)
        return AstParseResult(
            languageId = TomlAstLanguagePlugin.id,
            document = doc,
            program = program,
            tokens = tokens,
            syntaxTree = tree,
            diagnostics = diagnostics,
            structuralInfo = structural
        )
    }

    private fun parseTableHeader(): Triple<List<String>, Boolean, TextRange> {
        val open1 = tokens.rangeAt(pos)
        cst?.startNode(CST_TABLE_HEADER, open1.start)
        cst?.addLeaf(TomlTokenKind.LBRACKET, open1.start, open1.end)
        pos++

        val isArray = currentKind() == TomlTokenKind.LBRACKET
        var open2: TextRange? = null
        if (isArray) {
            open2 = tokens.rangeAt(pos)
            cst?.addLeaf(TomlTokenKind.LBRACKET, open2.start, open2.end)
            pos++
        }

        val path = parseDottedKey()
        var closeEnd = if (pos > 0) tokens.endAt(pos - 1) else open1.end

        if (currentKind() == TomlTokenKind.RBRACKET) {
            val close1 = tokens.rangeAt(pos)
            cst?.addLeaf(TomlTokenKind.RBRACKET, close1.start, close1.end)
            pos++
            closeEnd = close1.end
            if (isArray) {
                if (currentKind() == TomlTokenKind.RBRACKET) {
                    val close2 = tokens.rangeAt(pos)
                    cst?.addLeaf(TomlTokenKind.RBRACKET, close2.start, close2.end)
                    pos++
                    closeEnd = close2.end
                    bracketPairs.add(AstBracketPair(open2!!, close1, '[', ']'))
                    bracketPairs.add(AstBracketPair(open1, close2, '[', ']'))
                } else {
                    emitError(open1, "TOML_UNCLOSED_ARRAY_TABLE", "Expected ']]' to close array of tables header")
                }
            } else {
                bracketPairs.add(AstBracketPair(open1, close1, '[', ']'))
            }
        } else {
            emitError(open1, "TOML_UNCLOSED_TABLE_HEADER", "Expected ']' to close table header")
        }

        consumeStatementTail("TOML_TRAILING_HEADER_TOKENS", closeEnd)
        val headerRange = TextRange.of(open1.start, closeEnd)
        cst?.finishNode(closeEnd)
        return Triple(path, isArray, headerRange)
    }

    private fun parseKeyValue(allowNewlineAfter: Boolean): TomlAstNode.KeyValueNode? {
        if (!isKeyToken(currentKind())) {
            val r = tokens.rangeAt(pos)
            emitError(r, "TOML_EXPECTED_KEY", "Expected key in TOML statement")
            cst?.addLeaf(currentKind(), r.start, r.end)
            pos++
            skipToNextLine()
            return null
        }

        val startOffset = tokens.startAt(pos)
        cst?.startNode(CST_KEY_VALUE, startOffset)
        val keyStart = tokens.startAt(pos)
        val keyPath = parseDottedKey()
        val keyEnd = if (pos > 0) tokens.endAt(pos - 1) else keyStart
        val keyRange = TextRange.of(keyStart, keyEnd)

        if (currentKind() == TomlTokenKind.EQUALS) {
            val eqRange = tokens.rangeAt(pos)
            cst?.addLeaf(TomlTokenKind.EQUALS, eqRange.start, eqRange.end)
            pos++
        } else {
            val errPos = if (pos < tokens.size) tokens.rangeAt(pos) else keyRange
            emitError(errPos, "TOML_EXPECTED_EQUALS", "Expected '=' after key '${keyPath.joinToString(".")}'")
        }

        val value = parseValue()
        val endOffset = maxOf(keyRange.end, value.range.end)
        cst?.finishNode(endOffset)
        if (allowNewlineAfter) {
            consumeStatementTail("TOML_TRAILING_TOKENS", endOffset)
        }
        return TomlAstNode.KeyValueNode(keyPath, keyRange, value, TextRange.of(startOffset, endOffset))
    }

    private fun parseDottedKey(): List<String> {
        val parts = ArrayList<String>(2)
        if (!isKeyToken(currentKind())) {
            val r = if (pos < tokens.size) tokens.rangeAt(pos) else TextRange.of(doc.length, doc.length)
            emitError(r, "TOML_EXPECTED_KEY", "Expected key segment")
            return parts
        }
        parts.add(readKeySegment())
        while (currentKind() == TomlTokenKind.DOT) {
            val dotR = tokens.rangeAt(pos)
            cst?.addLeaf(TomlTokenKind.DOT, dotR.start, dotR.end)
            pos++
            if (isKeyToken(currentKind())) {
                parts.add(readKeySegment())
            } else {
                emitError(dotR, "TOML_EXPECTED_KEY", "Expected key segment after '.'")
                break
            }
        }
        return parts
    }

    private fun readKeySegment(): String {
        val k = rawKinds[pos]
        val start = rawStarts[pos]
        val end = rawEnds[pos]
        cst?.addLeaf(k, start, end)
        val text = when (k) {
            TomlTokenKind.BASIC_STRING, TomlTokenKind.LITERAL_STRING -> readStringText(pos, isMultiline = false)
            else -> doc.text.substring(start, end)
        }
        pos++
        return options.symbolInterner?.intern(text) ?: text
    }

    private fun parseValue(): TomlAstNode {
        if (pos >= tokens.size || currentKind() == TomlTokenKind.NEWLINE || currentKind() == TomlTokenKind.COMMENT) {
            val offset = if (pos < tokens.size) tokens.startAt(pos) else doc.length
            val r = TextRange.of(offset, offset)
            emitError(r, "TOML_MISSING_VALUE", "Expected value after '='")
            return TomlAstNode.ErrorNode("Missing value", r)
        }

        val k = currentKind()
        val r = tokens.rangeAt(pos)
        val flags = tokens.flagsAt(pos)
        return when (k) {
            TomlTokenKind.LBRACKET -> parseArray()
            TomlTokenKind.LBRACE -> parseInlineTable()
            TomlTokenKind.BASIC_STRING -> {
                if ((flags and TomlTokenKind.FLAG_UNTERMINATED) != 0) {
                    emitError(r, "TOML_UNTERMINATED_STRING", "Unterminated basic string")
                }
                val text = readStringText(pos, isMultiline = false)
                cst?.addLeaf(k, r.start, r.end)
                pos++
                TomlAstNode.StringNode(text, isLiteral = false, isMultiline = false, range = r)
            }
            TomlTokenKind.MULTILINE_BASIC_STRING -> {
                if ((flags and TomlTokenKind.FLAG_UNTERMINATED) != 0) {
                    emitError(r, "TOML_UNTERMINATED_STRING", "Unterminated multiline basic string")
                }
                addFoldingIfMultiline(r, AstFoldingKind.BLOCK, "\"\"\"...\"\"\"")
                val text = readStringText(pos, isMultiline = true)
                cst?.addLeaf(k, r.start, r.end)
                pos++
                TomlAstNode.StringNode(text, isLiteral = false, isMultiline = true, range = r)
            }
            TomlTokenKind.LITERAL_STRING -> {
                if ((flags and TomlTokenKind.FLAG_UNTERMINATED) != 0) {
                    emitError(r, "TOML_UNTERMINATED_STRING", "Unterminated literal string")
                }
                val text = readStringText(pos, isMultiline = false)
                cst?.addLeaf(k, r.start, r.end)
                pos++
                TomlAstNode.StringNode(text, isLiteral = true, isMultiline = false, range = r)
            }
            TomlTokenKind.MULTILINE_LITERAL_STRING -> {
                if ((flags and TomlTokenKind.FLAG_UNTERMINATED) != 0) {
                    emitError(r, "TOML_UNTERMINATED_STRING", "Unterminated multiline literal string")
                }
                addFoldingIfMultiline(r, AstFoldingKind.BLOCK, "'''...'''")
                val text = readStringText(pos, isMultiline = true)
                cst?.addLeaf(k, r.start, r.end)
                pos++
                TomlAstNode.StringNode(text, isLiteral = true, isMultiline = true, range = r)
            }
            TomlTokenKind.INTEGER -> {
                val raw = tokens.sliceAt(pos, doc)
                val radix = when {
                    (flags and TomlTokenKind.FLAG_HEX) != 0 -> 16
                    (flags and TomlTokenKind.FLAG_OCT) != 0 -> 8
                    (flags and TomlTokenKind.FLAG_BIN) != 0 -> 2
                    else -> 10
                }
                if (radix != 10 && raw.length <= 2) {
                    emitError(r, "TOML_INVALID_NUMBER", "Invalid prefixed integer '$raw'")
                }
                cst?.addLeaf(k, r.start, r.end)
                pos++
                TomlAstNode.NumberNode(raw, isFloat = false, radix = radix, range = r)
            }
            TomlTokenKind.FLOAT -> {
                val raw = tokens.sliceAt(pos, doc)
                cst?.addLeaf(k, r.start, r.end)
                pos++
                TomlAstNode.NumberNode(raw, isFloat = true, radix = 10, range = r)
            }
            TomlTokenKind.BOOLEAN -> {
                val raw = tokens.sliceAt(pos, doc)
                cst?.addLeaf(k, r.start, r.end)
                pos++
                TomlAstNode.BooleanNode(raw == "true", r)
            }
            TomlTokenKind.DATETIME -> {
                val raw = tokens.sliceAt(pos, doc)
                val dtKind = when {
                    (flags and TomlTokenKind.FLAG_OFFSET_DATETIME) != 0 -> TomlAstNode.DateTimeKind.OFFSET_DATETIME
                    (flags and TomlTokenKind.FLAG_LOCAL_DATETIME) != 0 -> TomlAstNode.DateTimeKind.LOCAL_DATETIME
                    (flags and TomlTokenKind.FLAG_LOCAL_DATE) != 0 -> TomlAstNode.DateTimeKind.LOCAL_DATE
                    else -> TomlAstNode.DateTimeKind.LOCAL_TIME
                }
                cst?.addLeaf(k, r.start, r.end)
                pos++
                TomlAstNode.DateTimeNode(raw, dtKind, r)
            }
            else -> {
                val raw = tokens.sliceAt(pos, doc)
                emitError(r, "TOML_INVALID_VALUE", "Invalid TOML value '$raw'")
                cst?.addLeaf(k, r.start, r.end)
                pos++
                TomlAstNode.ErrorNode("Invalid value '$raw'", r)
            }
        }
    }

    private fun parseArray(): TomlAstNode.ArrayNode {
        val openRange = tokens.rangeAt(pos)
        cst?.startNode(CST_ARRAY, openRange.start)
        cst?.addLeaf(TomlTokenKind.LBRACKET, openRange.start, openRange.end)
        pos++

        val elements = ArrayList<TomlAstNode>()
        var closeRange: TextRange? = null

        while (pos < tokens.size && !abortParsing) {
            skipNewlinesAndComments()
            if (pos >= tokens.size) break
            val k = currentKind()
            if (k == TomlTokenKind.RBRACKET) {
                val r = tokens.rangeAt(pos)
                cst?.addLeaf(TomlTokenKind.RBRACKET, r.start, r.end)
                pos++
                closeRange = r
                break
            }
            elements.add(parseValue())
            skipNewlinesAndComments()
            if (pos < tokens.size && currentKind() == TomlTokenKind.COMMA) {
                val cr = tokens.rangeAt(pos)
                cst?.addLeaf(TomlTokenKind.COMMA, cr.start, cr.end)
                pos++
            } else if (pos < tokens.size && currentKind() != TomlTokenKind.RBRACKET) {
                emitError(tokens.rangeAt(pos), "TOML_EXPECTED_COMMA", "Expected ',' or ']' in array")
                break
            }
        }

        if (closeRange == null && !abortParsing) {
            emitError(openRange, "TOML_UNCLOSED_ARRAY", "Unclosed '[' in array")
        }
        val endOffset = closeRange?.end ?: maxOf(openRange.end, elements.lastOrNull()?.range?.end ?: openRange.end)
        val fullRange = TextRange.of(openRange.start, endOffset)
        cst?.finishNode(endOffset)
        if (closeRange != null) {
            bracketPairs.add(AstBracketPair(openRange, closeRange, '[', ']'))
            addFoldingIfMultiline(fullRange, AstFoldingKind.BLOCK, "[...]")
        }
        return TomlAstNode.ArrayNode(elements, fullRange)
    }

    private fun parseInlineTable(): TomlAstNode.InlineTableNode {
        val openRange = tokens.rangeAt(pos)
        cst?.startNode(CST_INLINE_TABLE, openRange.start)
        cst?.addLeaf(TomlTokenKind.LBRACE, openRange.start, openRange.end)
        pos++

        val entries = ArrayList<TomlAstNode.KeyValueNode>()
        var closeRange: TextRange? = null

        while (pos < tokens.size && !abortParsing) {
            skipNewlinesAndComments()
            if (pos >= tokens.size) break
            val k = currentKind()
            if (k == TomlTokenKind.RBRACE) {
                val r = tokens.rangeAt(pos)
                cst?.addLeaf(TomlTokenKind.RBRACE, r.start, r.end)
                pos++
                closeRange = r
                break
            }
            val kv = parseKeyValue(allowNewlineAfter = false)
            if (kv != null) entries.add(kv)
            skipNewlinesAndComments()
            if (pos < tokens.size && currentKind() == TomlTokenKind.COMMA) {
                val cr = tokens.rangeAt(pos)
                cst?.addLeaf(TomlTokenKind.COMMA, cr.start, cr.end)
                pos++
            } else if (pos < tokens.size && currentKind() != TomlTokenKind.RBRACE) {
                emitError(tokens.rangeAt(pos), "TOML_EXPECTED_COMMA", "Expected ',' or '}' in inline table")
                break
            }
        }

        if (closeRange == null && !abortParsing) {
            emitError(openRange, "TOML_UNCLOSED_INLINE_TABLE", "Unclosed '{' in inline table")
        }
        val endOffset = closeRange?.end ?: maxOf(openRange.end, entries.lastOrNull()?.range?.end ?: openRange.end)
        val fullRange = TextRange.of(openRange.start, endOffset)
        cst?.finishNode(endOffset)
        if (closeRange != null) {
            bracketPairs.add(AstBracketPair(openRange, closeRange, '{', '}'))
            addFoldingIfMultiline(fullRange, AstFoldingKind.BLOCK, "{...}")
        }
        return TomlAstNode.InlineTableNode(entries, fullRange)
    }

    private fun readStringText(idx: Int, isMultiline: Boolean): String {
        val text = doc.text
        val k = rawKinds[idx]
        val start = rawStarts[idx]
        val end = rawEnds[idx]
        val delimLen = if (isMultiline) 3 else 1
        var innerStart = (start + delimLen).coerceAtMost(end)
        val innerEnd = (end - delimLen).coerceAtLeast(innerStart)
        if (isMultiline && innerStart < innerEnd) {
            if (text[innerStart] == '\r') {
                innerStart++
                if (innerStart < innerEnd && text[innerStart] == '\n') innerStart++
            } else if (text[innerStart] == '\n') {
                innerStart++
            }
        }
        if ((rawFlags[idx] and TomlTokenKind.FLAG_ESCAPED) != 0 &&
            (k == TomlTokenKind.BASIC_STRING || k == TomlTokenKind.MULTILINE_BASIC_STRING)
        ) {
            return decodeBasicEscapes(text, innerStart, innerEnd, isMultiline)
        }
        return text.substring(innerStart, innerEnd)
    }

    private fun decodeBasicEscapes(src: String, start: Int, end: Int, isMultiline: Boolean): String {
        val sb = StringBuilder(end - start)
        var p = start
        while (p < end) {
            val ch = src[p]
            if (ch == '\\' && p + 1 < end) {
                p++
                val esc = src[p]
                if (isMultiline && (esc == ' ' || esc == '\t' || esc == '\r' || esc == '\n')) {
                    var q = p
                    while (q < end && (src[q] == ' ' || src[q] == '\t')) q++
                    if (q < end && (src[q] == '\r' || src[q] == '\n')) {
                        while (q < end && (src[q] == ' ' || src[q] == '\t' || src[q] == '\r' || src[q] == '\n')) q++
                        p = q
                        continue
                    }
                }
                p++
                when (esc) {
                    'b' -> sb.append('\b')
                    't' -> sb.append('\t')
                    'n' -> sb.append('\n')
                    'f' -> sb.append('\u000C')
                    'r' -> sb.append('\r')
                    '"', '\\' -> sb.append(esc)
                    'x' -> {
                        val code = readHex(src, p, end, 2)
                        if (code >= 0) { sb.append(code.toChar()); p += 2 } else sb.append('x')
                    }
                    'u' -> {
                        val code = readHex(src, p, end, 4)
                        if (code >= 0) { sb.append(code.toChar()); p += 4 } else sb.append('u')
                    }
                    'U' -> {
                        val code = readHex(src, p, end, 8)
                        if (code >= 0 && code <= 0xFFFF) { sb.append(code.toChar()); p += 8 } else sb.append('U')
                    }
                    else -> sb.append(esc)
                }
            } else {
                sb.append(ch)
                p++
            }
        }
        return sb.toString()
    }

    private fun readHex(src: String, start: Int, end: Int, count: Int): Int {
        if (start + count > end) return -1
        var value = 0
        for (i in 0 until count) {
            val d = when (val ch = src[start + i]) {
                in '0'..'9' -> ch.code - '0'.code
                in 'a'..'f' -> ch.code - 'a'.code + 10
                in 'A'..'F' -> ch.code - 'A'.code + 10
                else -> return -1
            }
            value = (value shl 4) or d
        }
        return value
    }

    private fun isKeyToken(kind: Int): Boolean =
        kind == TomlTokenKind.BARE_KEY ||
            kind == TomlTokenKind.BASIC_STRING ||
            kind == TomlTokenKind.LITERAL_STRING ||
            kind == TomlTokenKind.INTEGER ||
            kind == TomlTokenKind.BOOLEAN ||
            kind == TomlTokenKind.FLOAT

    private fun skipNewlinesAndComments() {
        while (pos < tokens.size) {
            val k = tokens.kindAt(pos)
            if (k == TomlTokenKind.NEWLINE) {
                val r = tokens.rangeAt(pos)
                cst?.addLeaf(k, r.start, r.end)
                pos++
            } else if (k == TomlTokenKind.COMMENT) {
                val r = tokens.rangeAt(pos)
                comments.add(TomlAstNode.CommentNode(tokens.sliceAt(pos, doc), r))
                cst?.addLeaf(k, r.start, r.end)
                pos++
            } else {
                break
            }
        }
    }

    private fun consumeStatementTail(code: String, statementEndOffset: Int) {
        val stmtEndLine = if (doc.length == 0) {
            0
        } else {
            doc.lineIndex.lineIndexAt((statementEndOffset - 1).coerceIn(0, doc.length))
        }
        while (pos < tokens.size) {
            if (doc.lineIndex.lineIndexAt(tokens.startAt(pos)) > stmtEndLine) {
                return
            }
            val k = currentKind()
            if (k == TomlTokenKind.NEWLINE) {
                val r = tokens.rangeAt(pos)
                cst?.addLeaf(k, r.start, r.end)
                pos++
                return
            }
            if (k == TomlTokenKind.COMMENT) {
                val r = tokens.rangeAt(pos)
                comments.add(TomlAstNode.CommentNode(tokens.sliceAt(pos, doc), r))
                cst?.addLeaf(k, r.start, r.end)
                pos++
                continue
            }
            val r = tokens.rangeAt(pos)
            emitError(r, code, "Expected newline or comment after TOML statement")
            skipToNextLine()
            return
        }
    }

    private fun skipToNextLine() {
        while (pos < tokens.size) {
            val k = currentKind()
            val r = tokens.rangeAt(pos)
            if (k == TomlTokenKind.COMMENT) {
                comments.add(TomlAstNode.CommentNode(tokens.sliceAt(pos, doc), r))
                cst?.addLeaf(k, r.start, r.end)
                pos++
            } else if (k == TomlTokenKind.NEWLINE) {
                cst?.addLeaf(k, r.start, r.end)
                pos++
                return
            } else {
                cst?.addLeaf(k, r.start, r.end)
                pos++
            }
        }
    }

    private fun currentKind(): Int =
        if (pos < tokenCount) rawKinds[pos] else TomlTokenKind.EOF

    private fun emitError(range: TextRange, code: String, message: String) {
        if (diagnostics.size < options.maxDiagnostics) {
            diagnostics.add(AstDiagnostic(range, AstDiagnosticSeverity.ERROR, code, message))
        }
        if (!options.errorRecovery) {
            abortParsing = true
        }
    }

    private fun addFoldingIfMultiline(range: TextRange, kind: AstFoldingKind, placeholder: String) {
        val startLine = doc.positionAt(range.start).line
        val endLine = doc.positionAt(range.end).line
        if (endLine > startLine) {
            foldingRanges.add(AstFoldingRange(range, startLine, endLine, kind, placeholder))
        }
    }

    private fun buildStructuralInfo(
        rootEntries: List<TomlAstNode.KeyValueNode>,
        tables: List<TomlAstNode.TableNode>
    ): AstStructuralInfo {
        val symbols = ArrayList<AstOutlineSymbol>(rootEntries.size + tables.size)
        for (entry in rootEntries) {
            symbols.add(entryToSymbol(entry, ""))
        }
        for (table in tables) {
            val prefix = table.path.joinToString(".")
            val children = table.entries.map { entryToSymbol(it, prefix) }
            val bracketed = if (table.isArrayTable) "[[$prefix]]" else "[$prefix]"
            symbols.add(
                AstOutlineSymbol(
                    name = prefix,
                    detail = bracketed,
                    kind = AstOutlineSymbolKind.SECTION,
                    range = table.range,
                    selectionRange = table.headerRange,
                    children = children
                )
            )
        }
        return AstStructuralInfo(
            foldingRanges = foldingRanges,
            bracketPairs = bracketPairs,
            outlineSymbols = symbols
        )
    }

    private fun entryToSymbol(entry: TomlAstNode.KeyValueNode, tablePrefix: String): AstOutlineSymbol {
        val localKey = entry.keyPath.joinToString(".")
        val fullPath = if (tablePrefix.isEmpty()) localKey else "$tablePrefix.$localKey"
        val children = when (val v = entry.value) {
            is TomlAstNode.InlineTableNode -> v.entries.map { entryToSymbol(it, fullPath) }
            else -> emptyList()
        }
        val symKind = if (entry.value is TomlAstNode.InlineTableNode) {
            AstOutlineSymbolKind.NAMESPACE
        } else {
            AstOutlineSymbolKind.PROPERTY
        }
        return AstOutlineSymbol(
            name = localKey,
            detail = fullPath,
            kind = symKind,
            range = entry.range,
            selectionRange = entry.keyRange,
            children = children
        )
    }

    private companion object {
        const val CST_PROGRAM: Int = 100
        const val CST_TABLE_HEADER: Int = 101
        const val CST_KEY_VALUE: Int = 102
        const val CST_ARRAY: Int = 103
        const val CST_INLINE_TABLE: Int = 104
    }
}
