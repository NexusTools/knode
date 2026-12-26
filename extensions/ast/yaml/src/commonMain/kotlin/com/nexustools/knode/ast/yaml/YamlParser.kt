package com.nexustools.knode.ast.yaml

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

internal class YamlParser(
    private val doc: SourceDocument,
    private val tokens: TokenBuffer,
    private val options: AstParseOptions
) {
    private val tokenCount: Int = tokens.size
    private val rawKinds: IntArray = tokens.rawKinds()
    private val rawStarts: IntArray = tokens.rawStarts()
    private val rawEnds: IntArray = tokens.rawEnds()
    private val rawFlags: IntArray = tokens.rawFlags()
    private val tokenLines = IntArray(tokenCount)
    private val tokenCols = IntArray(tokenCount)
    private val diagnostics = ArrayList<AstDiagnostic>()
    private val bracketPairs = ArrayList<AstBracketPair>((tokenCount ushr 4).coerceAtLeast(8))
    private val foldingRanges = ArrayList<AstFoldingRange>((tokenCount ushr 5).coerceAtLeast(8))
    private val comments = ArrayList<YamlAstNode.CommentNode>()
    private val cst: SyntaxTreeBuilder? =
        if (options.mode == AstParseMode.LOSSLESS_CST_AND_AST) SyntaxTreeBuilder((tokenCount * 2).coerceAtLeast(32)) else null

    private var pos: Int = 0
    private var abortParsing: Boolean = false

    init {
        val cursor = doc.newLineCursor()
        for (i in 0 until tokenCount) {
            val sp = cursor.positionAt(rawStarts[i])
            tokenLines[i] = sp.line
            tokenCols[i] = sp.column - 1
        }
    }

    fun parse(): AstParseResult {
        cst?.startNode(CST_PROGRAM, 0)
        val docs = ArrayList<YamlAstNode.DocumentNode>()
        var docIndex = 0

        while (pos < tokens.size && !abortParsing) {
            skipCommentsAndDirectives()
            if (pos >= tokens.size || abortParsing) break

            val explicitStart = currentKind() == YamlTokenKind.DOC_START
            val docStartOffset = tokens.startAt(pos)
            cst?.startNode(CST_DOCUMENT, docStartOffset)
            if (explicitStart) {
                val r = tokens.rangeAt(pos)
                cst?.addLeaf(YamlTokenKind.DOC_START, r.start, r.end)
                pos++
            }

            skipComments()
            val root = if (pos < tokens.size &&
                currentKind() != YamlTokenKind.DOC_START &&
                currentKind() != YamlTokenKind.DOC_END &&
                !abortParsing
            ) {
                parseBlockNode(minIndent = 0)
            } else {
                null
            }

            skipComments()
            var explicitEnd = false
            var docEndOffset = root?.range?.end ?: if (explicitStart) tokens.endAt(pos - 1) else docStartOffset
            if (pos < tokens.size && currentKind() == YamlTokenKind.DOC_END) {
                explicitEnd = true
                val r = tokens.rangeAt(pos)
                docEndOffset = r.end
                cst?.addLeaf(YamlTokenKind.DOC_END, r.start, r.end)
                pos++
            }

            val docRange = TextRange.of(docStartOffset, docEndOffset)
            cst?.finishNode(docEndOffset)
            if (explicitStart || explicitEnd) {
                addFoldingIfMultiline(docRange, AstFoldingKind.REGION, "--- ... ---")
            }
            docs.add(YamlAstNode.DocumentNode(docIndex++, explicitStart, explicitEnd, root, docRange))
        }

        val allNodes = ArrayList<YamlAstNode>(docs.size + comments.size)
        allNodes.addAll(docs)
        if (options.collectComments && comments.isNotEmpty()) {
            allNodes.addAll(comments)
        }

        cst?.finishNode(doc.length)
        val tree = cst?.build()
        val program = AstProgram(doc, YamlAstLanguagePlugin.id, allNodes)
        val structural = buildStructuralInfo(docs)
        return AstParseResult(
            languageId = YamlAstLanguagePlugin.id,
            document = doc,
            program = program,
            tokens = tokens,
            syntaxTree = tree,
            diagnostics = diagnostics,
            structuralInfo = structural
        )
    }

    private fun parseBlockNode(minIndent: Int): YamlAstNode {
        skipComments()
        if (pos >= tokens.size || abortParsing) {
            val eof = doc.length
            return YamlAstNode.ScalarNode("", YamlAstNode.ScalarStyle.PLAIN, range = TextRange.of(eof, eof))
        }

        var anchor: String? = null
        var tag: String? = null
        var propsStart = -1

        while (pos < tokens.size && (currentKind() == YamlTokenKind.ANCHOR || currentKind() == YamlTokenKind.TAG)) {
            val r = tokens.rangeAt(pos)
            if (propsStart < 0) propsStart = r.start
            if (currentKind() == YamlTokenKind.ANCHOR) {
                anchor = readAnchorOrAliasName(pos)
                cst?.addLeaf(YamlTokenKind.ANCHOR, r.start, r.end)
            } else {
                tag = tokens.sliceAt(pos, doc)
                cst?.addLeaf(YamlTokenKind.TAG, r.start, r.end)
            }
            pos++
            skipComments()
        }

        if (pos >= tokens.size || currentKind() == YamlTokenKind.DOC_START || currentKind() == YamlTokenKind.DOC_END) {
            val endPos = if (propsStart >= 0) tokens.endAt(pos - 1) else doc.length
            val startPos = if (propsStart >= 0) propsStart else endPos
            return YamlAstNode.ScalarNode("", YamlAstNode.ScalarStyle.PLAIN, anchor, tag, TextRange.of(startPos, endPos))
        }

        val k = currentKind()
        val col = tokenCols[pos]
        if (k == YamlTokenKind.LBRACE) {
            return parseFlowMapping(anchor, tag, propsStart)
        }
        if (k == YamlTokenKind.LBRACKET) {
            return parseFlowSequence(anchor, tag, propsStart)
        }
        if (k == YamlTokenKind.ALIAS) {
            val r = tokens.rangeAt(pos)
            val name = readAnchorOrAliasName(pos)
            cst?.addLeaf(YamlTokenKind.ALIAS, r.start, r.end)
            pos++
            return YamlAstNode.AliasNode(name, r)
        }
        if (k == YamlTokenKind.BLOCK_SCALAR_HEADER) {
            return parseBlockScalar(anchor, tag, propsStart)
        }
        if (k == YamlTokenKind.DASH && col >= minIndent) {
            return parseBlockSequence(col, anchor, tag, propsStart)
        }
        if (isMappingEntryStart(pos) && col >= minIndent) {
            return parseBlockMapping(col, anchor, tag, propsStart)
        }
        if (k == YamlTokenKind.INVALID) {
            return consumeInvalidToken()
        }

        val scalar = parseScalarToken(anchor, tag)
        return if (propsStart >= 0 && propsStart < scalar.range.start) {
            when (scalar) {
                is YamlAstNode.ScalarNode -> scalar.copy(range = TextRange.of(propsStart, scalar.range.end))
                else -> scalar
            }
        } else {
            scalar
        }
    }

    private fun parseBlockMapping(
        mapIndent: Int,
        anchor: String?,
        tag: String?,
        propsStart: Int
    ): YamlAstNode.MappingNode {
        val startOffset = if (propsStart >= 0) propsStart else tokens.startAt(pos)
        cst?.startNode(CST_MAPPING, startOffset)
        val entries = ArrayList<YamlAstNode.MappingEntryNode>()

        while (pos < tokens.size && !abortParsing) {
            skipComments()
            if (pos >= tokens.size) break
            val k = currentKind()
            if (k == YamlTokenKind.DOC_START || k == YamlTokenKind.DOC_END) break
            val col = tokenCols[pos]
            if (col < mapIndent) break
            if (col > mapIndent) {
                // Unexpected extra indent at mapping level -> recover
                val errRange = tokens.rangeAt(pos)
                emitError(errRange, "YAML_UNEXPECTED_INDENT", "Unexpected indentation in mapping")
                cst?.addLeaf(k, errRange.start, errRange.end)
                pos++
                continue
            }
            if (k == YamlTokenKind.DASH) break
            if (!isMappingEntryStart(pos)) {
                if (k == YamlTokenKind.INVALID) {
                    consumeInvalidToken()
                    continue
                }
                break
            }

            val entry = parseMappingEntry(mapIndent)
            entries.add(entry)
        }

        val endOffset = if (entries.isNotEmpty()) entries.last().range.end else startOffset
        val range = TextRange.of(startOffset, endOffset)
        cst?.finishNode(endOffset)
        addFoldingIfMultiline(range, AstFoldingKind.BLOCK, "{...}")
        return YamlAstNode.MappingNode(entries, isFlow = false, anchor = anchor, tag = tag, range = range)
    }

    private fun parseMappingEntry(mapIndent: Int): YamlAstNode.MappingEntryNode {
        val keyIdx = pos
        val keyKind = tokens.kindAt(keyIdx)
        val keyRange = tokens.rangeAt(keyIdx)
        val keyLine = tokenLines[keyIdx]
        val isMerge = keyKind == YamlTokenKind.MERGE_KEY
        val keyName = readScalarString(keyIdx)

        cst?.startNode(CST_MAPPING_ENTRY, keyRange.start)
        cst?.addLeaf(keyKind, keyRange.start, keyRange.end)
        pos++

        // Expect COLON
        val colonIdx = pos
        val colonLine = if (colonIdx < tokens.size) tokenLines[colonIdx] else keyLine
        var colonEnd = keyRange.end
        if (colonIdx < tokens.size && tokens.kindAt(colonIdx) == YamlTokenKind.COLON) {
            val cr = tokens.rangeAt(colonIdx)
            colonEnd = cr.end
            cst?.addLeaf(YamlTokenKind.COLON, cr.start, cr.end)
            pos++
        } else {
            emitError(keyRange, "YAML_EXPECTED_COLON", "Expected ':' after mapping key '$keyName'")
        }

        // Skip inline comments after ':'
        var valueAnchor: String? = null
        var valueTag: String? = null
        skipCommentsOnLine(colonLine)

        val value: YamlAstNode = if (pos < tokens.size && tokenLines[pos] == colonLine &&
            currentKind() != YamlTokenKind.DOC_START && currentKind() != YamlTokenKind.DOC_END
        ) {
            parseInlineOrBlockScalarValue(mapIndent)
        } else {
            skipComments()
            if (pos < tokens.size &&
                currentKind() != YamlTokenKind.DOC_START &&
                currentKind() != YamlTokenKind.DOC_END
            ) {
                val nextCol = tokenCols[pos]
                if (currentKind() == YamlTokenKind.DASH && nextCol >= mapIndent) {
                    parseBlockSequence(nextCol, null, null, -1)
                } else if (nextCol > mapIndent) {
                    parseBlockNode(nextCol)
                } else {
                    YamlAstNode.ScalarNode("", YamlAstNode.ScalarStyle.PLAIN, range = TextRange.of(colonEnd, colonEnd))
                }
            } else {
                YamlAstNode.ScalarNode("", YamlAstNode.ScalarStyle.PLAIN, range = TextRange.of(colonEnd, colonEnd))
            }
        }

        val entryEnd = maxOf(colonEnd, value.range.end)
        val entryRange = TextRange.of(keyRange.start, entryEnd)
        cst?.finishNode(entryEnd)

        if (value is YamlAstNode.MappingNode) {
            valueAnchor = value.anchor
            valueTag = value.tag
        } else if (value is YamlAstNode.SequenceNode) {
            valueAnchor = value.anchor
            valueTag = value.tag
        } else if (value is YamlAstNode.ScalarNode) {
            valueAnchor = value.anchor
            valueTag = value.tag
        } else if (value is YamlAstNode.BlockScalarNode) {
            valueAnchor = value.anchor
            valueTag = value.tag
        }

        return YamlAstNode.MappingEntryNode(
            key = keyName,
            keyRange = keyRange,
            isMerge = isMerge,
            value = value,
            anchor = valueAnchor,
            tag = valueTag,
            range = entryRange
        )
    }

    private fun parseInlineOrBlockScalarValue(parentIndent: Int): YamlAstNode {
        var anchor: String? = null
        var tag: String? = null
        var propsStart = -1
        val line = tokenLines[pos]
        while (pos < tokens.size && tokenLines[pos] == line &&
            (currentKind() == YamlTokenKind.ANCHOR || currentKind() == YamlTokenKind.TAG)
        ) {
            val r = tokens.rangeAt(pos)
            if (propsStart < 0) propsStart = r.start
            if (currentKind() == YamlTokenKind.ANCHOR) {
                anchor = readAnchorOrAliasName(pos)
                cst?.addLeaf(YamlTokenKind.ANCHOR, r.start, r.end)
            } else {
                tag = tokens.sliceAt(pos, doc)
                cst?.addLeaf(YamlTokenKind.TAG, r.start, r.end)
            }
            pos++
        }
        skipCommentsOnLine(line)
        if (pos >= tokens.size || tokenLines[pos] != line) {
            // Props on same line, value on next line!
            skipComments()
            if (pos < tokens.size &&
                currentKind() != YamlTokenKind.DOC_START &&
                currentKind() != YamlTokenKind.DOC_END
            ) {
                val nextCol = tokenCols[pos]
                if (currentKind() == YamlTokenKind.DASH && nextCol >= parentIndent) {
                    return parseBlockSequence(nextCol, anchor, tag, propsStart)
                }
                if (nextCol > parentIndent) {
                    val inner = parseBlockNode(nextCol)
                    return attachProps(inner, anchor, tag, propsStart)
                }
            }
            val endOff = if (propsStart >= 0) tokens.endAt(pos - 1) else doc.length
            val startOff = if (propsStart >= 0) propsStart else endOff
            return YamlAstNode.ScalarNode("", YamlAstNode.ScalarStyle.PLAIN, anchor, tag, TextRange.of(startOff, endOff))
        }

        return when (currentKind()) {
            YamlTokenKind.LBRACE -> parseFlowMapping(anchor, tag, propsStart)
            YamlTokenKind.LBRACKET -> parseFlowSequence(anchor, tag, propsStart)
            YamlTokenKind.BLOCK_SCALAR_HEADER -> parseBlockScalar(anchor, tag, propsStart)
            YamlTokenKind.ALIAS -> {
                val r = tokens.rangeAt(pos)
                val name = readAnchorOrAliasName(pos)
                cst?.addLeaf(YamlTokenKind.ALIAS, r.start, r.end)
                pos++
                YamlAstNode.AliasNode(name, TextRange.of(if (propsStart >= 0) propsStart else r.start, r.end))
            }
            YamlTokenKind.INVALID -> consumeInvalidToken()
            else -> {
                val s = parseScalarToken(anchor, tag)
                if (propsStart >= 0 && propsStart < s.range.start) {
                    when (s) {
                        is YamlAstNode.ScalarNode -> s.copy(range = TextRange.of(propsStart, s.range.end))
                        else -> s
                    }
                } else {
                    s
                }
            }
        }
    }

    private fun parseBlockSequence(
        seqIndent: Int,
        anchor: String?,
        tag: String?,
        propsStart: Int
    ): YamlAstNode.SequenceNode {
        val startOffset = if (propsStart >= 0) propsStart else tokens.startAt(pos)
        cst?.startNode(CST_SEQUENCE, startOffset)
        val items = ArrayList<YamlAstNode>()

        while (pos < tokens.size && !abortParsing) {
            skipComments()
            if (pos >= tokens.size) break
            val k = currentKind()
            if (k == YamlTokenKind.DOC_START || k == YamlTokenKind.DOC_END) break
            if (k != YamlTokenKind.DASH) break
            val col = tokenCols[pos]
            if (col < seqIndent) break
            if (col > seqIndent) break

            val dashRange = tokens.rangeAt(pos)
            val dashLine = tokenLines[pos]
            cst?.addLeaf(YamlTokenKind.DASH, dashRange.start, dashRange.end)
            pos++
            skipCommentsOnLine(dashLine)

            val item: YamlAstNode = if (pos < tokens.size && tokenLines[pos] == dashLine &&
                currentKind() != YamlTokenKind.DOC_START && currentKind() != YamlTokenKind.DOC_END
            ) {
                val itemCol = tokenCols[pos]
                if (currentKind() == YamlTokenKind.DASH) {
                    parseBlockSequence(itemCol, null, null, -1)
                } else if (isMappingEntryStart(pos)) {
                    parseBlockMapping(itemCol, null, null, -1)
                } else {
                    parseInlineOrBlockScalarValue(seqIndent)
                }
            } else {
                skipComments()
                if (pos < tokens.size &&
                    currentKind() != YamlTokenKind.DOC_START &&
                    currentKind() != YamlTokenKind.DOC_END &&
                    tokenCols[pos] > seqIndent
                ) {
                    parseBlockNode(tokenCols[pos])
                } else {
                    YamlAstNode.ScalarNode(
                        "",
                        YamlAstNode.ScalarStyle.PLAIN,
                        range = TextRange.of(dashRange.end, dashRange.end)
                    )
                }
            }
            items.add(item)
        }

        val endOffset = if (items.isNotEmpty()) items.last().range.end else startOffset
        val range = TextRange.of(startOffset, endOffset)
        cst?.finishNode(endOffset)
        addFoldingIfMultiline(range, AstFoldingKind.BLOCK, "- ...")
        return YamlAstNode.SequenceNode(items, isFlow = false, anchor = anchor, tag = tag, range = range)
    }

    private fun parseBlockScalar(
        anchor: String?,
        tag: String?,
        propsStart: Int
    ): YamlAstNode.BlockScalarNode {
        val headerRange = tokens.rangeAt(pos)
        val flags = tokens.flagsAt(pos)
        val isFolded = (flags and YamlTokenKind.FLAG_FOLDED) != 0
        val chomp = when {
            (flags and YamlTokenKind.FLAG_CHOMP_STRIP) != 0 -> YamlAstNode.Chomping.STRIP
            (flags and YamlTokenKind.FLAG_CHOMP_KEEP) != 0 -> YamlAstNode.Chomping.KEEP
            else -> YamlAstNode.Chomping.CLIP
        }
        val explicitIndent = ((rawFlags[pos] ushr YamlTokenKind.EXPLICIT_INDENT_SHIFT) and 0xF).takeIf { it > 0 }
        val startOffset = if (propsStart >= 0) propsStart else headerRange.start

        cst?.startNode(CST_BLOCK_SCALAR, startOffset)
        cst?.addLeaf(YamlTokenKind.BLOCK_SCALAR_HEADER, headerRange.start, headerRange.end)
        pos++
        skipCommentsOnLine(tokenLines[pos - 1])

        val sb = StringBuilder()
        var lastEnd = headerRange.end
        var first = true
        while (pos < tokens.size && currentKind() == YamlTokenKind.BLOCK_SCALAR_TEXT) {
            val r = tokens.rangeAt(pos)
            cst?.addLeaf(YamlTokenKind.BLOCK_SCALAR_TEXT, r.start, r.end)
            if (!first) sb.append('\n')
            first = false
            sb.append(tokens.sliceAt(pos, doc))
            lastEnd = r.end
            pos++
        }

        val fullRange = TextRange.of(startOffset, lastEnd)
        cst?.finishNode(lastEnd)
        addFoldingIfMultiline(fullRange, AstFoldingKind.BLOCK, if (isFolded) "> ..." else "| ...")
        return YamlAstNode.BlockScalarNode(
            value = sb.toString(),
            isFolded = isFolded,
            chomp = chomp,
            explicitIndent = explicitIndent,
            anchor = anchor,
            tag = tag,
            range = fullRange
        )
    }

    private fun parseFlowMapping(
        anchor: String?,
        tag: String?,
        propsStart: Int
    ): YamlAstNode.MappingNode {
        val openRange = tokens.rangeAt(pos)
        val startOffset = if (propsStart >= 0) propsStart else openRange.start
        cst?.startNode(CST_MAPPING, startOffset)
        cst?.addLeaf(YamlTokenKind.LBRACE, openRange.start, openRange.end)
        pos++

        val entries = ArrayList<YamlAstNode.MappingEntryNode>()
        var closeRange: TextRange? = null

        while (pos < tokens.size && !abortParsing) {
            skipComments()
            val k = currentKind()
            if (k == YamlTokenKind.RBRACE) {
                val r = tokens.rangeAt(pos)
                cst?.addLeaf(YamlTokenKind.RBRACE, r.start, r.end)
                pos++
                closeRange = r
                break
            }
            if (k == YamlTokenKind.EOF || k == YamlTokenKind.DOC_START || k == YamlTokenKind.DOC_END) {
                emitError(openRange, "YAML_UNCLOSED_FLOW_MAP", "Unclosed '{' in flow mapping")
                break
            }

            val keyIdx = pos
            val keyRange = tokens.rangeAt(keyIdx)
            val keyName = readScalarString(keyIdx)
            val isMerge = tokens.kindAt(keyIdx) == YamlTokenKind.MERGE_KEY
            cst?.startNode(CST_MAPPING_ENTRY, keyRange.start)
            cst?.addLeaf(tokens.kindAt(keyIdx), keyRange.start, keyRange.end)
            pos++

            skipComments()
            var colonEnd = keyRange.end
            if (pos < tokens.size && currentKind() == YamlTokenKind.COLON) {
                val cr = tokens.rangeAt(pos)
                colonEnd = cr.end
                cst?.addLeaf(YamlTokenKind.COLON, cr.start, cr.end)
                pos++
            } else {
                emitError(keyRange, "YAML_EXPECTED_COLON", "Expected ':' in flow mapping entry '$keyName'")
            }

            skipComments()
            val valNode = if (pos < tokens.size &&
                currentKind() != YamlTokenKind.COMMA &&
                currentKind() != YamlTokenKind.RBRACE
            ) {
                parseFlowValue()
            } else {
                YamlAstNode.ScalarNode("", YamlAstNode.ScalarStyle.PLAIN, range = TextRange.of(colonEnd, colonEnd))
            }
            val entryEnd = maxOf(colonEnd, valNode.range.end)
            cst?.finishNode(entryEnd)
            entries.add(
                YamlAstNode.MappingEntryNode(
                    key = keyName,
                    keyRange = keyRange,
                    isMerge = isMerge,
                    value = valNode,
                    range = TextRange.of(keyRange.start, entryEnd)
                )
            )

            skipComments()
            if (pos < tokens.size && currentKind() == YamlTokenKind.COMMA) {
                val cm = tokens.rangeAt(pos)
                cst?.addLeaf(YamlTokenKind.COMMA, cm.start, cm.end)
                pos++
            } else if (pos < tokens.size && currentKind() != YamlTokenKind.RBRACE) {
                emitError(tokens.rangeAt(pos), "YAML_EXPECTED_COMMA", "Expected ',' or '}' in flow mapping")
                if (currentKind() != YamlTokenKind.DOC_START && currentKind() != YamlTokenKind.DOC_END) {
                    val bad = tokens.rangeAt(pos)
                    cst?.addLeaf(currentKind(), bad.start, bad.end)
                    pos++
                }
            }
        }

        if (closeRange == null && !abortParsing) {
            emitError(openRange, "YAML_UNCLOSED_FLOW_MAP", "Unclosed '{' in flow mapping")
        }
        val endOffset = closeRange?.end ?: if (pos > 0) tokens.endAt(pos - 1) else openRange.end
        val fullRange = TextRange.of(startOffset, endOffset)
        cst?.finishNode(endOffset)
        if (closeRange != null) {
            bracketPairs.add(AstBracketPair(openRange, closeRange, '{', '}'))
            addFoldingIfMultiline(fullRange, AstFoldingKind.BLOCK, "{...}")
        }
        return YamlAstNode.MappingNode(entries, isFlow = true, anchor = anchor, tag = tag, range = fullRange)
    }

    private fun parseFlowSequence(
        anchor: String?,
        tag: String?,
        propsStart: Int
    ): YamlAstNode.SequenceNode {
        val openRange = tokens.rangeAt(pos)
        val startOffset = if (propsStart >= 0) propsStart else openRange.start
        cst?.startNode(CST_SEQUENCE, startOffset)
        cst?.addLeaf(YamlTokenKind.LBRACKET, openRange.start, openRange.end)
        pos++

        val items = ArrayList<YamlAstNode>()
        var closeRange: TextRange? = null

        while (pos < tokens.size && !abortParsing) {
            skipComments()
            val k = currentKind()
            if (k == YamlTokenKind.RBRACKET) {
                val r = tokens.rangeAt(pos)
                cst?.addLeaf(YamlTokenKind.RBRACKET, r.start, r.end)
                pos++
                closeRange = r
                break
            }
            if (k == YamlTokenKind.EOF || k == YamlTokenKind.DOC_START || k == YamlTokenKind.DOC_END) {
                emitError(openRange, "YAML_UNCLOSED_FLOW_SEQ", "Unclosed '[' in flow sequence")
                break
            }
            items.add(parseFlowValue())
            skipComments()
            if (pos < tokens.size && currentKind() == YamlTokenKind.COMMA) {
                val cm = tokens.rangeAt(pos)
                cst?.addLeaf(YamlTokenKind.COMMA, cm.start, cm.end)
                pos++
            } else if (pos < tokens.size && currentKind() != YamlTokenKind.RBRACKET) {
                emitError(tokens.rangeAt(pos), "YAML_EXPECTED_COMMA", "Expected ',' or ']' in flow sequence")
                if (currentKind() != YamlTokenKind.DOC_START && currentKind() != YamlTokenKind.DOC_END) {
                    val bad = tokens.rangeAt(pos)
                    cst?.addLeaf(currentKind(), bad.start, bad.end)
                    pos++
                }
            }
        }

        if (closeRange == null && !abortParsing) {
            emitError(openRange, "YAML_UNCLOSED_FLOW_SEQ", "Unclosed '[' in flow sequence")
        }
        val endOffset = closeRange?.end ?: if (pos > 0) tokens.endAt(pos - 1) else openRange.end
        val fullRange = TextRange.of(startOffset, endOffset)
        cst?.finishNode(endOffset)
        if (closeRange != null) {
            bracketPairs.add(AstBracketPair(openRange, closeRange, '[', ']'))
            addFoldingIfMultiline(fullRange, AstFoldingKind.BLOCK, "[...]")
        }
        return YamlAstNode.SequenceNode(items, isFlow = true, anchor = anchor, tag = tag, range = fullRange)
    }

    private fun parseFlowValue(): YamlAstNode {
        skipComments()
        var anchor: String? = null
        var tag: String? = null
        var propsStart = -1
        while (pos < tokens.size && (currentKind() == YamlTokenKind.ANCHOR || currentKind() == YamlTokenKind.TAG)) {
            val r = tokens.rangeAt(pos)
            if (propsStart < 0) propsStart = r.start
            if (currentKind() == YamlTokenKind.ANCHOR) {
                anchor = readAnchorOrAliasName(pos)
                cst?.addLeaf(YamlTokenKind.ANCHOR, r.start, r.end)
            } else {
                tag = tokens.sliceAt(pos, doc)
                cst?.addLeaf(YamlTokenKind.TAG, r.start, r.end)
            }
            pos++
            skipComments()
        }
        if (pos >= tokens.size) {
            val eof = doc.length
            return YamlAstNode.ScalarNode("", YamlAstNode.ScalarStyle.PLAIN, anchor, tag, TextRange.of(eof, eof))
        }
        return when (currentKind()) {
            YamlTokenKind.LBRACE -> parseFlowMapping(anchor, tag, propsStart)
            YamlTokenKind.LBRACKET -> parseFlowSequence(anchor, tag, propsStart)
            YamlTokenKind.ALIAS -> {
                val r = tokens.rangeAt(pos)
                val name = readAnchorOrAliasName(pos)
                cst?.addLeaf(YamlTokenKind.ALIAS, r.start, r.end)
                pos++
                YamlAstNode.AliasNode(name, r)
            }
            YamlTokenKind.INVALID -> consumeInvalidToken()
            else -> parseScalarToken(anchor, tag)
        }
    }

    private fun parseScalarToken(anchor: String?, tag: String?): YamlAstNode {
        val k = tokens.kindAt(pos)
        val r = tokens.rangeAt(pos)
        val flags = tokens.flagsAt(pos)
        if ((flags and YamlTokenKind.FLAG_UNTERMINATED) != 0) {
            emitError(r, "YAML_UNTERMINATED_STRING", "Unterminated quoted scalar")
        }
        val style = when (k) {
            YamlTokenKind.STRING_DOUBLE -> YamlAstNode.ScalarStyle.DOUBLE_QUOTED
            YamlTokenKind.STRING_SINGLE -> YamlAstNode.ScalarStyle.SINGLE_QUOTED
            else -> YamlAstNode.ScalarStyle.PLAIN
        }
        val value = readScalarString(pos)
        cst?.addLeaf(k, r.start, r.end)
        pos++
        return YamlAstNode.ScalarNode(value, style, anchor, tag, r)
    }

    private fun consumeInvalidToken(): YamlAstNode.ErrorNode {
        val r = tokens.rangeAt(pos)
        val flags = tokens.flagsAt(pos)
        val msg = if ((flags and YamlTokenKind.FLAG_TAB_INDENT) != 0) {
            "Tab characters are not allowed in YAML indentation"
        } else {
            "Invalid YAML token '${tokens.sliceAt(pos, doc)}'"
        }
        val code = if ((flags and YamlTokenKind.FLAG_TAB_INDENT) != 0) "YAML_TAB_INDENT" else "YAML_INVALID_TOKEN"
        emitError(r, code, msg)
        cst?.addLeaf(YamlTokenKind.INVALID, r.start, r.end)
        pos++
        return YamlAstNode.ErrorNode(msg, r)
    }

    private fun attachProps(
        node: YamlAstNode,
        anchor: String?,
        tag: String?,
        propsStart: Int
    ): YamlAstNode {
        val newRange = if (propsStart >= 0 && propsStart < node.range.start) {
            TextRange.of(propsStart, node.range.end)
        } else {
            node.range
        }
        return when (node) {
            is YamlAstNode.MappingNode -> node.copy(anchor = anchor ?: node.anchor, tag = tag ?: node.tag, range = newRange)
            is YamlAstNode.SequenceNode -> node.copy(anchor = anchor ?: node.anchor, tag = tag ?: node.tag, range = newRange)
            is YamlAstNode.ScalarNode -> node.copy(anchor = anchor ?: node.anchor, tag = tag ?: node.tag, range = newRange)
            is YamlAstNode.BlockScalarNode -> node.copy(anchor = anchor ?: node.anchor, tag = tag ?: node.tag, range = newRange)
            else -> node
        }
    }

    private fun isMappingEntryStart(idx: Int): Boolean {
        if (idx + 1 >= tokens.size) return false
        val k = tokens.kindAt(idx)
        val canBeKey = k == YamlTokenKind.SCALAR ||
            k == YamlTokenKind.STRING_DOUBLE ||
            k == YamlTokenKind.STRING_SINGLE ||
            k == YamlTokenKind.NUMBER ||
            k == YamlTokenKind.BOOLEAN ||
            k == YamlTokenKind.NULL ||
            k == YamlTokenKind.MERGE_KEY
        if (!canBeKey) return false
        return tokens.kindAt(idx + 1) == YamlTokenKind.COLON && tokenLines[idx + 1] == tokenLines[idx]
    }

    private fun readAnchorOrAliasName(idx: Int): String {
        val start = rawStarts[idx]
        val end = rawEnds[idx]
        val nameStart = if (start < end) start + 1 else start
        return options.symbolInterner?.intern(doc.text, nameStart, end) ?: doc.text.substring(nameStart, end)
    }

    private fun readScalarString(idx: Int): String {
        val k = rawKinds[idx]
        val start = rawStarts[idx]
        val end = rawEnds[idx]
        val text = doc.text
        val fl = rawFlags[idx]
        return when (k) {
            YamlTokenKind.STRING_DOUBLE -> {
                val innerS = if (start < end && text[start] == '"') start + 1 else start
                val innerE = if (end > innerS && text[end - 1] == '"') end - 1 else end
                if ((fl and YamlTokenKind.FLAG_ESCAPED) != 0) {
                    val dec = decodeDoubleQuoted(text, innerS, innerE)
                    options.symbolInterner?.intern(dec) ?: dec
                } else {
                    options.symbolInterner?.intern(text, innerS, innerE) ?: text.substring(innerS, innerE)
                }
            }
            YamlTokenKind.STRING_SINGLE -> {
                val innerS = if (start < end && text[start] == '\'') start + 1 else start
                val innerE = if (end > innerS && text[end - 1] == '\'') end - 1 else end
                if ((fl and YamlTokenKind.FLAG_ESCAPED) != 0) {
                    val dec = text.substring(innerS, innerE).replace("''", "'")
                    options.symbolInterner?.intern(dec) ?: dec
                } else {
                    options.symbolInterner?.intern(text, innerS, innerE) ?: text.substring(innerS, innerE)
                }
            }
            else -> options.symbolInterner?.intern(text, start, end) ?: text.substring(start, end)
        }
    }

    private fun decodeDoubleQuoted(src: String, start: Int, end: Int): String {
        val sb = StringBuilder(end - start)
        var p = start
        while (p < end) {
            val ch = src[p]
            if (ch == '\\' && p + 1 < end) {
                p++
                when (val esc = src[p++]) {
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'b' -> sb.append('\b')
                    '0' -> sb.append('\u0000')
                    '\\', '"', '/' -> sb.append(esc)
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

    private fun skipComments() {
        while (pos < tokens.size) {
            val k = tokens.kindAt(pos)
            if (k != YamlTokenKind.COMMENT) break
            val r = tokens.rangeAt(pos)
            comments.add(YamlAstNode.CommentNode(tokens.sliceAt(pos, doc), r))
            cst?.addLeaf(k, r.start, r.end)
            pos++
        }
    }

    private fun skipCommentsOnLine(line: Int) {
        while (pos < tokens.size && tokenLines[pos] == line && tokens.kindAt(pos) == YamlTokenKind.COMMENT) {
            val r = tokens.rangeAt(pos)
            comments.add(YamlAstNode.CommentNode(tokens.sliceAt(pos, doc), r))
            cst?.addLeaf(YamlTokenKind.COMMENT, r.start, r.end)
            pos++
        }
    }

    private fun skipCommentsAndDirectives() {
        while (pos < tokens.size) {
            val k = tokens.kindAt(pos)
            if (k == YamlTokenKind.COMMENT) {
                val r = tokens.rangeAt(pos)
                comments.add(YamlAstNode.CommentNode(tokens.sliceAt(pos, doc), r))
                cst?.addLeaf(k, r.start, r.end)
                pos++
            } else if (k == YamlTokenKind.DIRECTIVE) {
                val r = tokens.rangeAt(pos)
                cst?.addLeaf(k, r.start, r.end)
                pos++
            } else {
                break
            }
        }
    }

    private fun currentKind(): Int =
        if (pos < tokenCount) rawKinds[pos] else YamlTokenKind.EOF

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

    private fun buildStructuralInfo(docs: List<YamlAstNode.DocumentNode>): AstStructuralInfo {
        val symbols = ArrayList<AstOutlineSymbol>()
        if (docs.size == 1 && !docs[0].explicitStart) {
            docs[0].root?.let { collectSymbols(it, "", symbols) }
        } else {
            for (d in docs) {
                val docChildren = ArrayList<AstOutlineSymbol>()
                d.root?.let { collectSymbols(it, "", docChildren) }
                symbols.add(
                    AstOutlineSymbol(
                        name = "Document ${d.index + 1}",
                        detail = if (d.explicitStart) "---" else null,
                        kind = AstOutlineSymbolKind.SECTION,
                        range = d.range,
                        selectionRange = d.range,
                        children = docChildren
                    )
                )
            }
        }
        return AstStructuralInfo(
            foldingRanges = foldingRanges,
            bracketPairs = bracketPairs,
            outlineSymbols = symbols
        )
    }

    private fun collectSymbols(
        node: YamlAstNode,
        parentPath: String,
        out: MutableList<AstOutlineSymbol>
    ) {
        when (node) {
            is YamlAstNode.MappingNode -> {
                for (entry in node.entries) {
                    val keyPath = if (parentPath.isEmpty()) entry.key else "$parentPath.${entry.key}"
                    val children = ArrayList<AstOutlineSymbol>()
                    collectSymbols(entry.value, keyPath, children)
                    val detail = buildString {
                        append(keyPath)
                        if (entry.anchor != null) append(" &${entry.anchor}")
                        if (entry.tag != null) append(" ${entry.tag}")
                    }
                    val symKind = when (entry.value) {
                        is YamlAstNode.MappingNode -> AstOutlineSymbolKind.NAMESPACE
                        is YamlAstNode.SequenceNode -> AstOutlineSymbolKind.FIELD
                        else -> AstOutlineSymbolKind.PROPERTY
                    }
                    out.add(
                        AstOutlineSymbol(
                            name = entry.key,
                            detail = detail,
                            kind = symKind,
                            range = entry.range,
                            selectionRange = entry.keyRange,
                            children = children
                        )
                    )
                }
            }
            is YamlAstNode.SequenceNode -> {
                for (i in node.items.indices) {
                    val item = node.items[i]
                    if (item is YamlAstNode.MappingNode || item is YamlAstNode.SequenceNode) {
                        val itemPath = "$parentPath[$i]"
                        val children = ArrayList<AstOutlineSymbol>()
                        collectSymbols(item, itemPath, children)
                        out.add(
                            AstOutlineSymbol(
                                name = "[$i]",
                                detail = itemPath,
                                kind = AstOutlineSymbolKind.FIELD,
                                range = item.range,
                                selectionRange = item.range,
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
        const val CST_DOCUMENT: Int = 101
        const val CST_MAPPING: Int = 102
        const val CST_MAPPING_ENTRY: Int = 103
        const val CST_SEQUENCE: Int = 104
        const val CST_BLOCK_SCALAR: Int = 105
    }
}
