package com.nexustools.knode.ast.json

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

internal class JsonParser(
    private val doc: SourceDocument,
    private val tokens: TokenBuffer,
    private val dialect: JsonDialect,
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
    private val comments = ArrayList<JsonAstNode.CommentNode>()
    private val cst: SyntaxTreeBuilder? =
        if (options.mode == AstParseMode.LOSSLESS_CST_AND_AST) SyntaxTreeBuilder((tokenCount * 2).coerceAtLeast(32)) else null

    private var pos: Int = 0
    private var abortParsing: Boolean = false

    private inline fun rangeAt(idx: Int): TextRange = TextRange.of(rawStarts[idx], rawEnds[idx])
    private inline fun sliceAt(idx: Int): String = doc.text.substring(rawStarts[idx], rawEnds[idx])

    fun parse(): AstParseResult {
        cst?.startNode(CST_PROGRAM, 0)
        val nodes = ArrayList<JsonAstNode>()

        skipComments()
        if (currentKind() != JsonTokenKind.EOF && !abortParsing) {
            val root = parseValue()
            nodes.add(root)
            skipComments()
            if (currentKind() != JsonTokenKind.EOF && !abortParsing) {
                val extraRange = tokens.rangeAt(pos)
                emitError(
                    extraRange,
                    "JSON_TRAILING_TOKENS",
                    "Unexpected trailing tokens after root JSON value"
                )
                while (currentKind() != JsonTokenKind.EOF && !abortParsing) {
                    val k = currentKind()
                    val r = tokens.rangeAt(pos)
                    if (k == JsonTokenKind.LINE_COMMENT || k == JsonTokenKind.BLOCK_COMMENT) {
                        consumeComment()
                    } else {
                        cst?.addLeaf(k, r.start, r.end)
                        pos++
                    }
                }
            }
        } else if (doc.text.isNotBlank()) {
            emitError(TextRange.of(0, doc.length), "JSON_EMPTY_DOCUMENT", "Expected a JSON value")
        }

        if (options.collectComments && comments.isNotEmpty()) {
            nodes.addAll(comments)
        }

        cst?.finishNode(doc.length)
        val tree = cst?.build()
        val program = AstProgram(doc, JsonAstLanguagePlugin.id, nodes)
        val structural = buildStructuralInfo(nodes)
        return AstParseResult(
            languageId = JsonAstLanguagePlugin.id,
            document = doc,
            program = program,
            tokens = tokens,
            syntaxTree = tree,
            diagnostics = diagnostics,
            structuralInfo = structural
        )
    }

    private fun parseValue(): JsonAstNode {
        skipComments()
        if (abortParsing) {
            val offset = if (pos < tokens.size) tokens.startAt(pos) else doc.length
            return JsonAstNode.ErrorNode("Parsing aborted after error", TextRange.of(offset, offset))
        }
        val kind = currentKind()
        if (kind == JsonTokenKind.EOF) {
            val eofPos = doc.length
            emitError(TextRange.of(eofPos, eofPos), "JSON_UNEXPECTED_EOF", "Unexpected end of JSON input")
            return JsonAstNode.ErrorNode("Unexpected EOF", TextRange.of(eofPos, eofPos))
        }

        return when (kind) {
            JsonTokenKind.LBRACE -> parseObject()
            JsonTokenKind.LBRACKET -> parseArray()
            JsonTokenKind.STRING -> parseStringToken(isSingle = false)
            JsonTokenKind.SINGLE_STRING -> parseStringToken(isSingle = true)
            JsonTokenKind.NUMBER -> parseNumberToken()
            JsonTokenKind.TRUE -> {
                val range = tokens.rangeAt(pos)
                cst?.addLeaf(kind, range.start, range.end)
                pos++
                JsonAstNode.BooleanNode(true, range)
            }
            JsonTokenKind.FALSE -> {
                val range = tokens.rangeAt(pos)
                cst?.addLeaf(kind, range.start, range.end)
                pos++
                JsonAstNode.BooleanNode(false, range)
            }
            JsonTokenKind.NULL -> {
                val range = tokens.rangeAt(pos)
                cst?.addLeaf(kind, range.start, range.end)
                pos++
                JsonAstNode.NullNode(range)
            }
            JsonTokenKind.INFINITY, JsonTokenKind.NAN -> {
                val range = tokens.rangeAt(pos)
                val raw = tokens.sliceAt(pos, doc)
                if (!dialect.allowsJson5) {
                    emitError(
                        range,
                        "JSON_INVALID_LITERAL",
                        "Literal '$raw' is only allowed in JSON5"
                    )
                }
                cst?.addLeaf(kind, range.start, range.end)
                pos++
                JsonAstNode.NumberNode(raw, isHex = false, isSpecial = true, range = range)
            }
            else -> {
                val range = tokens.rangeAt(pos)
                val raw = tokens.sliceAt(pos, doc)
                emitError(range, "JSON_UNEXPECTED_TOKEN", "Unexpected token '$raw'")
                cst?.addLeaf(kind, range.start, range.end)
                pos++
                JsonAstNode.ErrorNode("Unexpected token '$raw'", range)
            }
        }
    }

    private fun parseObject(): JsonAstNode.ObjectNode {
        val openRange = tokens.rangeAt(pos)
        cst?.startNode(CST_OBJECT, openRange.start)
        cst?.addLeaf(JsonTokenKind.LBRACE, openRange.start, openRange.end)
        pos++

        val members = ArrayList<JsonAstNode.MemberNode>()
        var closeRange: TextRange? = null
        var expectingMember = false

        while (!abortParsing) {
            skipComments()
            val kind = currentKind()
            if (kind == JsonTokenKind.RBRACE) {
                val r = tokens.rangeAt(pos)
                if (expectingMember && !dialect.allowsJson5) {
                    emitError(r, "JSON_TRAILING_COMMA", "Trailing comma in JSON object is not allowed in $dialect")
                }
                cst?.addLeaf(JsonTokenKind.RBRACE, r.start, r.end)
                pos++
                closeRange = r
                break
            }
            if (kind == JsonTokenKind.EOF) {
                emitError(openRange, "JSON_UNCLOSED_OBJECT", "Unclosed '{' in object")
                break
            }

            val member = parseMember()
            if (member != null) {
                members.add(member)
            }

            skipComments()
            val after = currentKind()
            if (after == JsonTokenKind.COMMA) {
                val commaRange = tokens.rangeAt(pos)
                cst?.addLeaf(JsonTokenKind.COMMA, commaRange.start, commaRange.end)
                pos++
                expectingMember = true
            } else if (after == JsonTokenKind.RBRACE) {
                expectingMember = false
            } else if (after == JsonTokenKind.EOF) {
                emitError(openRange, "JSON_UNCLOSED_OBJECT", "Unclosed '{' in object")
                break
            } else {
                val errRange = tokens.rangeAt(pos)
                emitError(
                    errRange,
                    "JSON_MISSING_COMMA",
                    "Expected ',' or '}' after object member",
                    listOf(",", "}")
                )
                if (!canStartObjectKey(after)) {
                    cst?.addLeaf(after, errRange.start, errRange.end)
                    pos++
                }
                expectingMember = false
            }
        }

        val endOffset = closeRange?.end ?: lastConsumedEnd(openRange.end)
        val fullRange = TextRange.of(openRange.start, endOffset)
        cst?.finishNode(endOffset)
        if (closeRange != null) {
            bracketPairs.add(AstBracketPair(openRange, closeRange, '{', '}'))
            addFoldingIfMultiline(fullRange, AstFoldingKind.BLOCK, "{...}")
        }
        return JsonAstNode.ObjectNode(members, fullRange)
    }

    private fun parseMember(): JsonAstNode.MemberNode? {
        val keyKind = currentKind()
        val keyRange = tokens.rangeAt(pos)
        val keyText: String
        val keyQuoted: Boolean

        when (keyKind) {
            JsonTokenKind.STRING -> {
                keyText = readStringValue(pos, isSingle = false)
                keyQuoted = true
                cst?.startNode(CST_MEMBER, keyRange.start)
                cst?.addLeaf(keyKind, keyRange.start, keyRange.end)
                pos++
            }
            JsonTokenKind.SINGLE_STRING -> {
                keyText = readStringValue(pos, isSingle = true)
                keyQuoted = true
                if (!dialect.allowsJson5) {
                    emitError(keyRange, "JSON_SINGLE_QUOTED_KEY", "Single-quoted keys are only allowed in JSON5")
                }
                cst?.startNode(CST_MEMBER, keyRange.start)
                cst?.addLeaf(keyKind, keyRange.start, keyRange.end)
                pos++
            }
            JsonTokenKind.IDENTIFIER,
            JsonTokenKind.TRUE,
            JsonTokenKind.FALSE,
            JsonTokenKind.NULL,
            JsonTokenKind.INFINITY,
            JsonTokenKind.NAN -> {
                val raw = tokens.decodedTextAt(pos) ?: tokens.sliceAt(pos, doc)
                keyText = options.symbolInterner?.intern(raw) ?: raw
                keyQuoted = false
                if (!dialect.allowsJson5) {
                    emitError(keyRange, "JSON_UNQUOTED_KEY", "Unquoted key '$keyText' is only allowed in JSON5")
                }
                cst?.startNode(CST_MEMBER, keyRange.start)
                cst?.addLeaf(keyKind, keyRange.start, keyRange.end)
                pos++
            }
            else -> {
                emitError(keyRange, "JSON_EXPECTED_KEY", "Expected object property key", listOf("STRING"))
                cst?.addLeaf(keyKind, keyRange.start, keyRange.end)
                pos++
                return null
            }
        }

        skipComments()
        if (currentKind() == JsonTokenKind.COLON) {
            val colonRange = tokens.rangeAt(pos)
            cst?.addLeaf(JsonTokenKind.COLON, colonRange.start, colonRange.end)
            pos++
        } else {
            val missingPos = if (pos < tokens.size) tokens.startAt(pos) else keyRange.end
            emitError(
                TextRange.of(missingPos, missingPos),
                "JSON_EXPECTED_COLON",
                "Expected ':' after property key '$keyText'",
                listOf(":")
            )
        }

        val value = if (currentKind() == JsonTokenKind.COMMA || currentKind() == JsonTokenKind.RBRACE) {
            val errPos = tokens.startAt(pos)
            emitError(TextRange.of(errPos, errPos), "JSON_EXPECTED_VALUE", "Expected property value for '$keyText'")
            JsonAstNode.ErrorNode("Missing value", TextRange.of(errPos, errPos))
        } else {
            parseValue()
        }

        val memberEnd = maxOf(keyRange.end, value.range.end)
        val memberRange = TextRange.of(keyRange.start, memberEnd)
        cst?.finishNode(memberEnd)
        return JsonAstNode.MemberNode(keyText, keyRange, keyQuoted, value, memberRange)
    }

    private fun parseArray(): JsonAstNode.ArrayNode {
        val openRange = tokens.rangeAt(pos)
        cst?.startNode(CST_ARRAY, openRange.start)
        cst?.addLeaf(JsonTokenKind.LBRACKET, openRange.start, openRange.end)
        pos++

        val elements = ArrayList<JsonAstNode>()
        var closeRange: TextRange? = null
        var expectingElement = false

        while (!abortParsing) {
            skipComments()
            val kind = currentKind()
            if (kind == JsonTokenKind.RBRACKET) {
                val r = tokens.rangeAt(pos)
                if (expectingElement && !dialect.allowsJson5) {
                    emitError(r, "JSON_TRAILING_COMMA", "Trailing comma in JSON array is not allowed in $dialect")
                }
                cst?.addLeaf(JsonTokenKind.RBRACKET, r.start, r.end)
                pos++
                closeRange = r
                break
            }
            if (kind == JsonTokenKind.EOF) {
                emitError(openRange, "JSON_UNCLOSED_ARRAY", "Unclosed '[' in array")
                break
            }

            val element = parseValue()
            elements.add(element)

            skipComments()
            val after = currentKind()
            if (after == JsonTokenKind.COMMA) {
                val commaRange = tokens.rangeAt(pos)
                cst?.addLeaf(JsonTokenKind.COMMA, commaRange.start, commaRange.end)
                pos++
                expectingElement = true
            } else if (after == JsonTokenKind.RBRACKET) {
                expectingElement = false
            } else if (after == JsonTokenKind.EOF) {
                emitError(openRange, "JSON_UNCLOSED_ARRAY", "Unclosed '[' in array")
                break
            } else {
                val errRange = tokens.rangeAt(pos)
                emitError(
                    errRange,
                    "JSON_MISSING_COMMA",
                    "Expected ',' or ']' after array element",
                    listOf(",", "]")
                )
                expectingElement = false
            }
        }

        val endOffset = closeRange?.end ?: lastConsumedEnd(openRange.end)
        val fullRange = TextRange.of(openRange.start, endOffset)
        cst?.finishNode(endOffset)
        if (closeRange != null) {
            bracketPairs.add(AstBracketPair(openRange, closeRange, '[', ']'))
            addFoldingIfMultiline(fullRange, AstFoldingKind.BLOCK, "[...]")
        }
        return JsonAstNode.ArrayNode(elements, fullRange)
    }

    private fun parseStringToken(isSingle: Boolean): JsonAstNode.StringNode {
        val range = tokens.rangeAt(pos)
        val flags = tokens.flagsAt(pos)
        if (isSingle && !dialect.allowsJson5) {
            emitError(range, "JSON_SINGLE_QUOTED_STRING", "Single-quoted strings are only allowed in JSON5")
        }
        if ((flags and JsonTokenKind.FLAG_UNTERMINATED) != 0) {
            emitError(range, "JSON_UNTERMINATED_STRING", "Unterminated string literal")
        }
        val value = readStringValue(pos, isSingle)
        cst?.addLeaf(tokens.kindAt(pos), range.start, range.end)
        pos++
        return JsonAstNode.StringNode(value, isSingle, range)
    }

    private fun parseNumberToken(): JsonAstNode.NumberNode {
        val range = tokens.rangeAt(pos)
        val flags = tokens.flagsAt(pos)
        val raw = tokens.sliceAt(pos, doc)
        val isHex = (flags and JsonTokenKind.FLAG_HEX_NUMBER) != 0
        if (!dialect.allowsJson5) {
            if (isHex) {
                emitError(range, "JSON_HEX_NUMBER", "Hexadecimal numbers are only allowed in JSON5")
            }
            if ((flags and JsonTokenKind.FLAG_LEADING_PLUS) != 0) {
                emitError(range, "JSON_LEADING_PLUS", "Leading '+' on numbers is only allowed in JSON5")
            }
            if ((flags and JsonTokenKind.FLAG_LEADING_OR_TRAILING_DOT) != 0) {
                emitError(range, "JSON_INVALID_DECIMAL", "Leading or trailing '.' in numbers is only allowed in JSON5")
            }
            if ((flags and JsonTokenKind.FLAG_LEADING_ZERO) != 0) {
                emitError(range, "JSON_LEADING_ZERO", "Leading zeros are not allowed in strict JSON numbers")
            }
        }
        if (isHex && raw.removePrefix("+").removePrefix("-").length <= 2) {
            emitError(range, "JSON_INVALID_HEX", "Expected hexadecimal digits after '0x'")
        }
        cst?.addLeaf(JsonTokenKind.NUMBER, range.start, range.end)
        pos++
        return JsonAstNode.NumberNode(raw, isHex = isHex, isSpecial = false, range = range)
    }

    private fun readStringValue(tokenIndex: Int, isSingle: Boolean): String {
        val start = rawStarts[tokenIndex]
        val end = rawEnds[tokenIndex]
        val text = doc.text
        val innerStart = if (start < end && (text[start] == '"' || text[start] == '\'')) start + 1 else start
        val quote = if (isSingle) '\'' else '"'
        val innerEnd = if (end > innerStart && text[end - 1] == quote) end - 1 else end
        if ((rawFlags[tokenIndex] and JsonTokenKind.FLAG_ESCAPED) != 0) {
            val decoded = decodeEscapes(text, innerStart, innerEnd)
            return options.symbolInterner?.intern(decoded) ?: decoded
        }
        return options.symbolInterner?.intern(text, innerStart, innerEnd)
            ?: text.substring(innerStart, innerEnd)
    }

    private fun decodeEscapes(src: String, start: Int, end: Int): String {
        val sb = StringBuilder(end - start)
        var p = start
        while (p < end) {
            val ch = src[p]
            if (ch == '\\' && p + 1 < end) {
                p++
                val esc = src[p++]
                when (esc) {
                    '"', '\'', '\\', '/' -> sb.append(esc)
                    'b' -> sb.append('\b')
                    'f' -> sb.append('\u000C')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'v' -> sb.append('\u000B')
                    '0' -> sb.append('\u0000')
                    'x' -> {
                        val hex = readHex(src, p, end, 2)
                        if (hex >= 0) { sb.append(hex.toChar()); p += 2 } else sb.append('x')
                    }
                    'u' -> {
                        val hex = readHex(src, p, end, 4)
                        if (hex >= 0) { sb.append(hex.toChar()); p += 4 } else sb.append('u')
                    }
                    '\r' -> if (p < end && src[p] == '\n') p++
                    '\n' -> Unit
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
        var v = 0
        for (i in 0 until count) {
            val d = when (val c = src[start + i]) {
                in '0'..'9' -> c.code - '0'.code
                in 'a'..'f' -> c.code - 'a'.code + 10
                in 'A'..'F' -> c.code - 'A'.code + 10
                else -> return -1
            }
            v = (v shl 4) or d
        }
        return v
    }

    private fun skipComments() {
        while (pos < tokenCount) {
            val k = rawKinds[pos]
            if (k != JsonTokenKind.LINE_COMMENT && k != JsonTokenKind.BLOCK_COMMENT) break
            consumeComment()
        }
    }

    private fun consumeComment() {
        val k = rawKinds[pos]
        val r = rangeAt(pos)
        val flags = rawFlags[pos]
        if (!dialect.allowsComments) {
            emitError(r, "JSON_COMMENT_NOT_ALLOWED", "Comments are not allowed in strict JSON")
        }
        if ((flags and JsonTokenKind.FLAG_UNTERMINATED) != 0) {
            emitError(r, "JSON_UNTERMINATED_COMMENT", "Unterminated block comment")
        }
        if (k == JsonTokenKind.BLOCK_COMMENT) {
            addFoldingIfMultiline(r, AstFoldingKind.COMMENT, "/* ... */")
        }
        val text = sliceAt(pos)
        comments.add(JsonAstNode.CommentNode(text, isBlock = k == JsonTokenKind.BLOCK_COMMENT, range = r))
        cst?.addLeaf(k, r.start, r.end)
        pos++
    }

    private fun currentKind(): Int =
        if (pos < tokenCount) rawKinds[pos] else JsonTokenKind.EOF

    private fun canStartObjectKey(kind: Int): Boolean =
        kind == JsonTokenKind.STRING ||
            kind == JsonTokenKind.SINGLE_STRING ||
            kind == JsonTokenKind.IDENTIFIER ||
            kind == JsonTokenKind.TRUE ||
            kind == JsonTokenKind.FALSE ||
            kind == JsonTokenKind.NULL ||
            kind == JsonTokenKind.INFINITY ||
            kind == JsonTokenKind.NAN

    private fun lastConsumedEnd(fallback: Int): Int =
        if (pos > 0) tokens.endAt(pos - 1) else fallback

    private fun emitError(
        range: TextRange,
        code: String,
        message: String,
        expected: List<String> = emptyList()
    ) {
        if (diagnostics.size < options.maxDiagnostics) {
            diagnostics.add(AstDiagnostic(range, AstDiagnosticSeverity.ERROR, code, message, expected))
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

    private fun buildStructuralInfo(nodes: List<JsonAstNode>): AstStructuralInfo {
        val symbols = ArrayList<AstOutlineSymbol>()
        for (node in nodes) {
            if (node is JsonAstNode.ObjectNode || node is JsonAstNode.ArrayNode) {
                collectSymbols(node, "", symbols)
            }
        }
        return AstStructuralInfo(
            foldingRanges = foldingRanges,
            bracketPairs = bracketPairs,
            outlineSymbols = symbols
        )
    }

    private fun collectSymbols(
        node: JsonAstNode,
        parentPath: String,
        out: MutableList<AstOutlineSymbol>
    ) {
        when (node) {
            is JsonAstNode.ObjectNode -> {
                for (member in node.members) {
                    val keyPath = if (parentPath.isEmpty()) member.key else "$parentPath.${member.key}"
                    val children = ArrayList<AstOutlineSymbol>()
                    collectSymbols(member.value, keyPath, children)
                    val symKind = when (member.value) {
                        is JsonAstNode.ObjectNode -> AstOutlineSymbolKind.NAMESPACE
                        is JsonAstNode.ArrayNode -> AstOutlineSymbolKind.FIELD
                        else -> AstOutlineSymbolKind.PROPERTY
                    }
                    out.add(
                        AstOutlineSymbol(
                            name = member.key,
                            detail = keyPath,
                            kind = symKind,
                            range = member.range,
                            selectionRange = member.keyRange,
                            children = children
                        )
                    )
                }
            }
            is JsonAstNode.ArrayNode -> {
                for (idx in node.elements.indices) {
                    val elem = node.elements[idx]
                    if (elem is JsonAstNode.ObjectNode || elem is JsonAstNode.ArrayNode) {
                        val elemPath = "$parentPath[$idx]"
                        val children = ArrayList<AstOutlineSymbol>()
                        collectSymbols(elem, elemPath, children)
                        out.add(
                            AstOutlineSymbol(
                                name = "[$idx]",
                                detail = elemPath,
                                kind = AstOutlineSymbolKind.FIELD,
                                range = elem.range,
                                selectionRange = elem.range,
                                children = children
                            )
                        )
                    }
                }
            }
            else -> Unit
        }
    }

    private companion object {
        const val CST_PROGRAM: Int = 100
        const val CST_OBJECT: Int = 101
        const val CST_MEMBER: Int = 102
        const val CST_ARRAY: Int = 103
    }
}
