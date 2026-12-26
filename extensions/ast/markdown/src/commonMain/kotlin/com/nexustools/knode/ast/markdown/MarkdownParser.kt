package com.nexustools.knode.ast.markdown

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

internal class MarkdownParser(
    private val doc: SourceDocument,
    private val tokens: TokenBuffer,
    private val options: AstParseOptions
) {
    private val tokenCount: Int = tokens.size
    private val rawKinds: IntArray = tokens.rawKinds()
    private val rawStarts: IntArray = tokens.rawStarts()
    private val tokenLines = IntArray(tokenCount)
    private val diagnostics = ArrayList<AstDiagnostic>()
    private val bracketPairs = ArrayList<AstBracketPair>((tokenCount ushr 4).coerceAtLeast(8))
    private val foldingRanges = ArrayList<AstFoldingRange>((tokenCount ushr 5).coerceAtLeast(8))
    private val cst: SyntaxTreeBuilder? =
        if (options.mode == AstParseMode.LOSSLESS_CST_AND_AST) SyntaxTreeBuilder((tokenCount * 2).coerceAtLeast(32)) else null

    private var pos: Int = 0
    private var abortParsing: Boolean = false

    init {
        val cursor = doc.newLineCursor()
        for (i in 0 until tokenCount) {
            tokenLines[i] = cursor.positionAt(rawStarts[i]).line
        }
    }

    fun parse(): AstParseResult {
        cst?.startNode(CST_PROGRAM, 0)
        val blocks = ArrayList<MarkdownAstNode>()

        if (pos < tokens.size && currentKind() == MarkdownTokenKind.FRONTMATTER_DELIM && !abortParsing) {
            blocks.add(parseFrontmatter())
        }

        while (pos < tokens.size && !abortParsing) {
            skipNewlines()
            if (pos >= tokens.size || abortParsing) break

            val k = currentKind()
            when (k) {
                MarkdownTokenKind.ATX_HEADING -> blocks.add(parseAtxHeading())
                MarkdownTokenKind.CODE_FENCE_OPEN -> blocks.add(parseFencedCodeBlock())
                MarkdownTokenKind.THEMATIC_BREAK -> blocks.add(parseThematicBreak())
                MarkdownTokenKind.SETEXT_UNDERLINE -> blocks.add(parseThematicBreak())
                MarkdownTokenKind.BLOCKQUOTE -> blocks.add(parseBlockquote())
                MarkdownTokenKind.LIST_MARKER -> blocks.add(parseList())
                else -> {
                    if (isTableStart()) {
                        blocks.add(parseTable())
                    } else if (isIndentedCodeLine(tokenLines[pos])) {
                        blocks.add(parseIndentedCodeBlock())
                    } else {
                        blocks.add(parseParagraphOrSetextHeading())
                    }
                }
            }
        }

        cst?.finishNode(doc.length)
        val tree = cst?.build()
        val program = AstProgram(doc, MarkdownAstLanguagePlugin.id, blocks)
        val structural = buildStructuralInfo(blocks)
        return AstParseResult(
            languageId = MarkdownAstLanguagePlugin.id,
            document = doc,
            program = program,
            tokens = tokens,
            syntaxTree = tree,
            diagnostics = diagnostics,
            structuralInfo = structural
        )
    }

    private fun parseFrontmatter(): MarkdownAstNode.FrontmatterNode {
        val openRange = tokens.rangeAt(pos)
        cst?.startNode(CST_FRONTMATTER, openRange.start)
        cst?.addLeaf(MarkdownTokenKind.FRONTMATTER_DELIM, openRange.start, openRange.end)
        pos++
        consumeNewlineIfPresent()

        val contentSb = StringBuilder()
        var closed = false
        var endOffset = openRange.end

        while (pos < tokens.size) {
            val k = currentKind()
            val r = tokens.rangeAt(pos)
            if (k == MarkdownTokenKind.FRONTMATTER_DELIM) {
                cst?.addLeaf(k, r.start, r.end)
                endOffset = r.end
                pos++
                consumeNewlineIfPresent()
                closed = true
                break
            } else if (k == MarkdownTokenKind.FRONTMATTER_LINE) {
                cst?.addLeaf(k, r.start, r.end)
                if (contentSb.isNotEmpty()) contentSb.append('\n')
                contentSb.append(tokens.sliceAt(pos, doc))
                endOffset = r.end
                pos++
                consumeNewlineIfPresent()
            } else {
                break
            }
        }

        if (!closed) {
            emitError(openRange, "MD_UNCLOSED_FRONTMATTER", "Unterminated YAML frontmatter block")
        }
        val fullRange = TextRange.of(openRange.start, endOffset)
        cst?.finishNode(endOffset)
        addFoldingIfMultiline(fullRange, AstFoldingKind.REGION, "---")
        return MarkdownAstNode.FrontmatterNode(contentSb.toString(), fullRange)
    }

    private fun parseAtxHeading(): MarkdownAstNode.HeadingNode {
        val markerRange = tokens.rangeAt(pos)
        val level = (markerRange.end - markerRange.start).coerceIn(1, 6)
        val line = tokenLines[pos]
        cst?.startNode(CST_HEADING, markerRange.start)
        cst?.addLeaf(MarkdownTokenKind.ATX_HEADING, markerRange.start, markerRange.end)
        pos++

        val lineTokensStart = pos
        while (pos < tokens.size && tokenLines[pos] == line && currentKind() != MarkdownTokenKind.NEWLINE) {
            pos++
        }
        val lineTokensEnd = pos
        val textStart = if (lineTokensStart < lineTokensEnd) tokens.startAt(lineTokensStart) else markerRange.end
        var textEnd = if (lineTokensStart < lineTokensEnd) tokens.endAt(lineTokensEnd - 1) else markerRange.end

        // Strip optional trailing closing '#' run when preceded by whitespace
        val rawLineSlice = doc.text.substring(textStart, textEnd)
        val trimmedEndSlice = trimClosingAtxHashes(rawLineSlice)
        textEnd = textStart + trimmedEndSlice.length
        val textRange = TextRange.of(textStart, textEnd)

        val inlines = parseInlinesFromTokenSlice(lineTokensStart, lineTokensEnd, textEnd)
        val headingEnd = if (lineTokensStart < lineTokensEnd) tokens.endAt(lineTokensEnd - 1) else markerRange.end
        consumeNewlineIfPresent()
        cst?.finishNode(headingEnd)

        return MarkdownAstNode.HeadingNode(
            level = level,
            text = trimmedEndSlice.trim(),
            isSetext = false,
            textRange = textRange,
            inlines = inlines,
            range = TextRange.of(markerRange.start, headingEnd)
        )
    }

    private fun parseFencedCodeBlock(): MarkdownAstNode.FencedCodeBlockNode {
        val openRange = tokens.rangeAt(pos)
        val flags = tokens.flagsAt(pos)
        val fenceChar = if ((flags and MarkdownTokenKind.FLAG_TILDE_FENCE) != 0) '~' else '`'
        val openLineText = tokens.sliceAt(pos, doc).trimStart()
        var fenceLen = 0
        while (fenceLen < openLineText.length && openLineText[fenceLen] == fenceChar) fenceLen++
        val infoString = openLineText.substring(fenceLen).trim()
        val language = infoString.trim().takeWhile { it != ' ' && it != '\t' }.ifEmpty { null }

        cst?.startNode(CST_CODE_BLOCK, openRange.start)
        cst?.addLeaf(MarkdownTokenKind.CODE_FENCE_OPEN, openRange.start, openRange.end)
        pos++
        consumeNewlineIfPresent()

        val codeSb = StringBuilder()
        var codeStart = -1
        var codeEnd = -1
        var endOffset = openRange.end
        var closed = false

        while (pos < tokens.size) {
            val k = currentKind()
            val r = tokens.rangeAt(pos)
            if (k == MarkdownTokenKind.CODE_FENCE_CLOSE) {
                cst?.addLeaf(k, r.start, r.end)
                endOffset = r.end
                pos++
                consumeNewlineIfPresent()
                closed = true
                break
            } else if (k == MarkdownTokenKind.CODE_FENCE_LINE) {
                cst?.addLeaf(k, r.start, r.end)
                if (codeStart < 0) codeStart = r.start
                codeEnd = r.end
                if (codeSb.isNotEmpty()) codeSb.append('\n')
                codeSb.append(tokens.sliceAt(pos, doc))
                endOffset = r.end
                pos++
                consumeNewlineIfPresent()
            } else {
                break
            }
        }

        if (!closed) {
            emitError(openRange, "MD_UNCLOSED_CODE_FENCE", "Unclosed fenced code block")
        }
        val codeRange = if (codeStart >= 0 && codeEnd >= codeStart) {
            TextRange.of(codeStart, codeEnd)
        } else {
            TextRange.of(openRange.end, openRange.end)
        }
        val fullRange = TextRange.of(openRange.start, endOffset)
        cst?.finishNode(endOffset)
        addFoldingIfMultiline(fullRange, AstFoldingKind.BLOCK, "```${language ?: ""}")
        return MarkdownAstNode.FencedCodeBlockNode(
            language = language,
            infoString = infoString,
            code = codeSb.toString(),
            fenceChar = fenceChar,
            fenceLength = fenceLen,
            codeRange = codeRange,
            range = fullRange
        )
    }

    private fun parseIndentedCodeBlock(): MarkdownAstNode.IndentedCodeBlockNode {
        val startOffset = doc.lineRange(tokenLines[pos] - 1).start
        cst?.startNode(CST_CODE_BLOCK, startOffset)
        val sb = StringBuilder()
        var endOffset = startOffset

        while (pos < tokens.size) {
            val line = tokenLines[pos]
            if (!isIndentedCodeLine(line)) break
            val lr = doc.lineRange(line - 1)
            if (sb.isNotEmpty()) sb.append('\n')
            val lineStr = doc.slice(lr)
            val stripped = when {
                lineStr.startsWith("\t") -> lineStr.substring(1)
                lineStr.startsWith("    ") -> lineStr.substring(4)
                else -> lineStr.trimStart()
            }
            sb.append(stripped)
            while (pos < tokens.size && tokenLines[pos] == line && currentKind() != MarkdownTokenKind.NEWLINE) {
                val r = tokens.rangeAt(pos)
                cst?.addLeaf(currentKind(), r.start, r.end)
                pos++
            }
            endOffset = lr.end
            consumeNewlineIfPresent()
        }
        val fullRange = TextRange.of(startOffset, endOffset)
        cst?.finishNode(endOffset)
        addFoldingIfMultiline(fullRange, AstFoldingKind.BLOCK, "code")
        return MarkdownAstNode.IndentedCodeBlockNode(sb.toString(), fullRange)
    }

    private fun parseThematicBreak(): MarkdownAstNode.ThematicBreakNode {
        val r = tokens.rangeAt(pos)
        cst?.addLeaf(currentKind(), r.start, r.end)
        pos++
        consumeNewlineIfPresent()
        return MarkdownAstNode.ThematicBreakNode(r)
    }

    private fun parseBlockquote(): MarkdownAstNode.BlockquoteNode {
        val startOffset = tokens.startAt(pos)
        cst?.startNode(CST_BLOCKQUOTE, startOffset)
        val innerParagraphInlines = ArrayList<MarkdownAstNode.InlineNode>()
        var endOffset = startOffset

        while (pos < tokens.size && currentKind() == MarkdownTokenKind.BLOCKQUOTE) {
            val line = tokenLines[pos]
            while (pos < tokens.size && tokenLines[pos] == line && currentKind() == MarkdownTokenKind.BLOCKQUOTE) {
                val r = tokens.rangeAt(pos)
                cst?.addLeaf(MarkdownTokenKind.BLOCKQUOTE, r.start, r.end)
                endOffset = r.end
                pos++
            }
            val lineStartIdx = pos
            while (pos < tokens.size && tokenLines[pos] == line && currentKind() != MarkdownTokenKind.NEWLINE) {
                endOffset = tokens.endAt(pos)
                pos++
            }
            if (pos > lineStartIdx) {
                innerParagraphInlines.addAll(parseInlinesFromTokenSlice(lineStartIdx, pos, endOffset))
            }
            consumeNewlineIfPresent()
        }

        val fullRange = TextRange.of(startOffset, endOffset)
        val innerNodes = if (innerParagraphInlines.isNotEmpty()) {
            listOf(MarkdownAstNode.ParagraphNode(innerParagraphInlines, fullRange))
        } else {
            emptyList()
        }
        cst?.finishNode(endOffset)
        addFoldingIfMultiline(fullRange, AstFoldingKind.BLOCK, "> ...")
        return MarkdownAstNode.BlockquoteNode(innerNodes, fullRange)
    }

    private fun parseList(): MarkdownAstNode.ListNode {
        val firstFlags = tokens.flagsAt(pos)
        val ordered = (firstFlags and MarkdownTokenKind.FLAG_ORDERED_LIST) != 0
        val startOffset = tokens.startAt(pos)
        cst?.startNode(CST_LIST, startOffset)

        val items = ArrayList<MarkdownAstNode.ListItemNode>()
        var endOffset = startOffset

        while (pos < tokens.size && currentKind() == MarkdownTokenKind.LIST_MARKER) {
            val itemOrdered = (tokens.flagsAt(pos) and MarkdownTokenKind.FLAG_ORDERED_LIST) != 0
            if (itemOrdered != ordered) break

            val markerRange = tokens.rangeAt(pos)
            val line = tokenLines[pos]
            cst?.startNode(CST_LIST_ITEM, markerRange.start)
            cst?.addLeaf(MarkdownTokenKind.LIST_MARKER, markerRange.start, markerRange.end)
            var itemEnd = markerRange.end
            pos++

            var isTask = false
            var isChecked = false
            if (pos < tokens.size && tokenLines[pos] == line && currentKind() == MarkdownTokenKind.TASK_CHECKBOX) {
                val cbRange = tokens.rangeAt(pos)
                isTask = true
                isChecked = (tokens.flagsAt(pos) and MarkdownTokenKind.FLAG_TASK_CHECKED) != 0
                cst?.addLeaf(MarkdownTokenKind.TASK_CHECKBOX, cbRange.start, cbRange.end)
                itemEnd = cbRange.end
                pos++
            }

            val inlineStart = pos
            while (pos < tokens.size && tokenLines[pos] == line && currentKind() != MarkdownTokenKind.NEWLINE) {
                itemEnd = tokens.endAt(pos)
                pos++
            }
            val inlines = parseInlinesFromTokenSlice(inlineStart, pos, itemEnd)
            consumeNewlineIfPresent()
            cst?.finishNode(itemEnd)
            items.add(MarkdownAstNode.ListItemNode(isTask, isChecked, inlines, TextRange.of(markerRange.start, itemEnd)))
            endOffset = itemEnd
        }

        val fullRange = TextRange.of(startOffset, endOffset)
        cst?.finishNode(endOffset)
        addFoldingIfMultiline(fullRange, AstFoldingKind.BLOCK, "- ...")
        return MarkdownAstNode.ListNode(ordered, items, fullRange)
    }

    private fun parseTable(): MarkdownAstNode.TableNode {
        val startOffset = tokens.startAt(pos)
        cst?.startNode(CST_TABLE, startOffset)

        val headerCells = parseTableRowCells()
        val alignments = parseTableDelimiterRow()
        val rows = ArrayList<List<List<MarkdownAstNode.InlineNode>>>()
        var endOffset = if (pos > 0) tokens.endAt(pos - 1) else startOffset

        while (pos < tokens.size && !abortParsing) {
            if (currentKind() == MarkdownTokenKind.NEWLINE) break
            if (!lineHasPipe(tokenLines[pos]) || isBlockStarter(currentKind())) break
            val row = parseTableRowCells()
            rows.add(row)
            if (pos > 0) endOffset = maxOf(endOffset, tokens.endAt(pos - 1))
        }

        val fullRange = TextRange.of(startOffset, endOffset)
        cst?.finishNode(endOffset)
        addFoldingIfMultiline(fullRange, AstFoldingKind.BLOCK, "| ... |")
        return MarkdownAstNode.TableNode(headerCells, alignments, rows, fullRange)
    }

    private fun parseTableRowCells(): List<List<MarkdownAstNode.InlineNode>> {
        val line = tokenLines[pos]
        val lineStartIdx = pos
        while (pos < tokens.size && tokenLines[pos] == line && currentKind() != MarkdownTokenKind.NEWLINE) {
            pos++
        }
        val lineEndIdx = pos
        consumeNewlineIfPresent()

        val cells = ArrayList<List<MarkdownAstNode.InlineNode>>()
        var cellStart = lineStartIdx
        if (cellStart < lineEndIdx && tokens.kindAt(cellStart) == MarkdownTokenKind.TABLE_PIPE) {
            val r = tokens.rangeAt(cellStart)
            cst?.addLeaf(MarkdownTokenKind.TABLE_PIPE, r.start, r.end)
            cellStart++
        }
        var effectiveEnd = lineEndIdx
        if (effectiveEnd > cellStart && tokens.kindAt(effectiveEnd - 1) == MarkdownTokenKind.TABLE_PIPE) {
            effectiveEnd--
        }

        var idx = cellStart
        var curStart = cellStart
        while (idx < effectiveEnd) {
            if (tokens.kindAt(idx) == MarkdownTokenKind.TABLE_PIPE) {
                val cellEndOffset = if (idx > curStart) tokens.endAt(idx - 1) else tokens.startAt(idx)
                cells.add(parseInlinesFromTokenSlice(curStart, idx, cellEndOffset))
                val pr = tokens.rangeAt(idx)
                cst?.addLeaf(MarkdownTokenKind.TABLE_PIPE, pr.start, pr.end)
                curStart = idx + 1
            }
            idx++
        }
        if (curStart <= effectiveEnd) {
            val cellEndOffset = if (effectiveEnd > curStart) tokens.endAt(effectiveEnd - 1) else doc.lineRange(line - 1).end
            cells.add(parseInlinesFromTokenSlice(curStart, effectiveEnd, cellEndOffset))
        }
        if (effectiveEnd < lineEndIdx) {
            val pr = tokens.rangeAt(effectiveEnd)
            cst?.addLeaf(MarkdownTokenKind.TABLE_PIPE, pr.start, pr.end)
        }
        return cells
    }

    private fun parseTableDelimiterRow(): List<MarkdownAstNode.TableAlignment> {
        if (pos >= tokens.size) return emptyList()
        val line = tokenLines[pos]
        val lineText = doc.lineText(line - 1).trim()
        while (pos < tokens.size && tokenLines[pos] == line && currentKind() != MarkdownTokenKind.NEWLINE) {
            val r = tokens.rangeAt(pos)
            cst?.addLeaf(currentKind(), r.start, r.end)
            pos++
        }
        consumeNewlineIfPresent()

        val rawParts = lineText.removePrefix("|").removeSuffix("|").split('|')
        return rawParts.map { raw ->
            val cell = raw.trim()
            val left = cell.startsWith(':')
            val right = cell.endsWith(':')
            when {
                left && right -> MarkdownAstNode.TableAlignment.CENTER
                left -> MarkdownAstNode.TableAlignment.LEFT
                right -> MarkdownAstNode.TableAlignment.RIGHT
                else -> MarkdownAstNode.TableAlignment.NONE
            }
        }
    }

    private fun parseParagraphOrSetextHeading(): MarkdownAstNode {
        val startOffset = tokens.startAt(pos)
        val firstLine = tokenLines[pos]
        var sliceStart = pos
        val paragraphLineSlices = ArrayList<Pair<Int, Int>>()

        while (pos < tokens.size) {
            val line = tokenLines[pos]
            if (currentKind() == MarkdownTokenKind.NEWLINE) break
            if (line > firstLine && isBlockStarter(currentKind())) break
            if (currentKind() == MarkdownTokenKind.SETEXT_UNDERLINE && paragraphLineSlices.isNotEmpty()) {
                // Setext heading!
                val underlineRange = tokens.rangeAt(pos)
                val isH1 = (tokens.flagsAt(pos) and MarkdownTokenKind.FLAG_SETEXT_H1) != 0
                val level = if (isH1) 1 else 2
                cst?.startNode(CST_HEADING, startOffset)
                val inlines = ArrayList<MarkdownAstNode.InlineNode>()
                val firstSlice = paragraphLineSlices[0]
                val textStart = tokens.startAt(firstSlice.first)
                val lastSlice = paragraphLineSlices.last()
                val textEnd = tokens.endAt(lastSlice.second - 1)
                for ((s, e) in paragraphLineSlices) {
                    inlines.addAll(parseInlinesFromTokenSlice(s, e, tokens.endAt(e - 1)))
                }
                cst?.addLeaf(MarkdownTokenKind.SETEXT_UNDERLINE, underlineRange.start, underlineRange.end)
                pos++
                consumeNewlineIfPresent()
                cst?.finishNode(underlineRange.end)
                val headingText = doc.text.substring(textStart, textEnd).trim()
                return MarkdownAstNode.HeadingNode(
                    level = level,
                    text = headingText,
                    isSetext = true,
                    textRange = TextRange.of(textStart, textEnd),
                    inlines = inlines,
                    range = TextRange.of(startOffset, underlineRange.end)
                )
            }

            sliceStart = pos
            while (pos < tokens.size && tokenLines[pos] == line && currentKind() != MarkdownTokenKind.NEWLINE) {
                pos++
            }
            if (pos > sliceStart) {
                paragraphLineSlices.add(sliceStart to pos)
            }
            if (pos < tokens.size && currentKind() == MarkdownTokenKind.NEWLINE) {
                pos++
                if (pos < tokens.size && currentKind() == MarkdownTokenKind.NEWLINE) {
                    // Blank line ends paragraph
                    break
                }
            }
        }

        val endOffset = if (paragraphLineSlices.isNotEmpty()) {
            tokens.endAt(paragraphLineSlices.last().second - 1)
        } else {
            startOffset
        }
        cst?.startNode(CST_PARAGRAPH, startOffset)
        val inlines = ArrayList<MarkdownAstNode.InlineNode>()
        for ((s, e) in paragraphLineSlices) {
            inlines.addAll(parseInlinesFromTokenSlice(s, e, tokens.endAt(e - 1)))
        }
        cst?.finishNode(endOffset)
        return MarkdownAstNode.ParagraphNode(inlines, TextRange.of(startOffset, endOffset))
    }

    private fun parseInlinesFromTokenSlice(
        startIdx: Int,
        endIdx: Int,
        maxEndOffset: Int
    ): List<MarkdownAstNode.InlineNode> {
        val out = ArrayList<MarkdownAstNode.InlineNode>()
        var i = startIdx
        while (i < endIdx) {
            val k = tokens.kindAt(i)
            val r = tokens.rangeAt(i)
            if (r.start >= maxEndOffset) {
                cst?.addLeaf(k, r.start, r.end)
                i++
                continue
            }
            val clampedEnd = minOf(r.end, maxEndOffset)
            val clampedRange = TextRange.of(r.start, clampedEnd)

            when (k) {
                MarkdownTokenKind.INLINE_CODE -> {
                    cst?.addLeaf(k, clampedRange.start, clampedRange.end)
                    val raw = doc.slice(clampedRange)
                    var ticks = 0
                    while (ticks < raw.length && raw[ticks] == '`') ticks++
                    val code = raw.substring(ticks, (raw.length - ticks).coerceAtLeast(ticks)).trim()
                    out.add(MarkdownAstNode.InlineNode.CodeSpanNode(code, clampedRange))
                    i++
                }
                MarkdownTokenKind.AUTOLINK -> {
                    cst?.addLeaf(k, clampedRange.start, clampedRange.end)
                    val raw = doc.slice(clampedRange)
                    val isBare = (tokens.flagsAt(i) and MarkdownTokenKind.FLAG_BARE_AUTOLINK) != 0
                    val url = if (!isBare && raw.length >= 2) raw.substring(1, raw.length - 1) else raw
                    out.add(MarkdownAstNode.InlineNode.AutolinkNode(url, isBare, clampedRange))
                    i++
                }
                MarkdownTokenKind.IMAGE_BANG, MarkdownTokenKind.LBRACKET -> {
                    val isImage = k == MarkdownTokenKind.IMAGE_BANG
                    val linkMatch = tryParseLink(i, endIdx, isImage)
                    if (linkMatch != null) {
                        out.add(linkMatch.first)
                        i = linkMatch.second
                    } else {
                        cst?.addLeaf(k, clampedRange.start, clampedRange.end)
                        out.add(MarkdownAstNode.InlineNode.TextNode(doc.slice(clampedRange), clampedRange))
                        i++
                    }
                }
                MarkdownTokenKind.STRONG_DELIM, MarkdownTokenKind.EMPHASIS_DELIM, MarkdownTokenKind.STRIKE_DELIM -> {
                    val closeIdx = findMatchingDelim(i + 1, endIdx, k)
                    if (closeIdx > i) {
                        val openR = tokens.rangeAt(i)
                        val closeR = tokens.rangeAt(closeIdx)
                        cst?.addLeaf(k, openR.start, openR.end)
                        val inner = parseInlinesFromTokenSlice(i + 1, closeIdx, closeR.start)
                        cst?.addLeaf(k, closeR.start, closeR.end)
                        val span = TextRange.of(openR.start, closeR.end)
                        if (k == MarkdownTokenKind.STRIKE_DELIM) {
                            out.add(MarkdownAstNode.InlineNode.StrikethroughNode(inner, span))
                        } else {
                            out.add(
                                MarkdownAstNode.InlineNode.EmphasisNode(
                                    strong = k == MarkdownTokenKind.STRONG_DELIM,
                                    children = inner,
                                    range = span
                                )
                            )
                        }
                        i = closeIdx + 1
                    } else {
                        cst?.addLeaf(k, clampedRange.start, clampedRange.end)
                        out.add(MarkdownAstNode.InlineNode.TextNode(doc.slice(clampedRange), clampedRange))
                        i++
                    }
                }
                else -> {
                    cst?.addLeaf(k, clampedRange.start, clampedRange.end)
                    out.add(MarkdownAstNode.InlineNode.TextNode(doc.slice(clampedRange), clampedRange))
                    i++
                }
            }
        }
        return out
    }

    private fun tryParseLink(
        openIdx: Int,
        endIdx: Int,
        isImage: Boolean
    ): Pair<MarkdownAstNode.InlineNode.LinkNode, Int>? {
        val openRange = tokens.rangeAt(openIdx)
        var rBracketIdx = -1
        var j = openIdx + 1
        while (j < endIdx) {
            if (tokens.kindAt(j) == MarkdownTokenKind.RBRACKET) {
                rBracketIdx = j
                break
            }
            j++
        }
        if (rBracketIdx < 0) return null
        if (rBracketIdx + 1 >= endIdx || tokens.kindAt(rBracketIdx + 1) != MarkdownTokenKind.LPAREN) {
            return null
        }
        val lParenIdx = rBracketIdx + 1
        var rParenIdx = -1
        var k = lParenIdx + 1
        while (k < endIdx) {
            if (tokens.kindAt(k) == MarkdownTokenKind.RPAREN) {
                rParenIdx = k
                break
            }
            k++
        }
        if (rParenIdx < 0) return null

        val rBracketRange = tokens.rangeAt(rBracketIdx)
        val lParenRange = tokens.rangeAt(lParenIdx)
        val rParenRange = tokens.rangeAt(rParenIdx)

        val openBracketCharRange = if (isImage) TextRange.of(openRange.start + 1, openRange.end) else openRange
        bracketPairs.add(AstBracketPair(openBracketCharRange, rBracketRange, '[', ']'))
        bracketPairs.add(AstBracketPair(lParenRange, rParenRange, '(', ')'))

        for (t in openIdx..rParenIdx) {
            val tr = tokens.rangeAt(t)
            cst?.addLeaf(tokens.kindAt(t), tr.start, tr.end)
        }

        val label = doc.text.substring(openRange.end, rBracketRange.start)
        val destRaw = doc.text.substring(lParenRange.end, rParenRange.start).trim()
        val spaceIdx = destRaw.indexOfFirst { it == ' ' || it == '\t' }
        val url: String
        val title: String?
        if (spaceIdx > 0) {
            url = destRaw.substring(0, spaceIdx)
            title = destRaw.substring(spaceIdx + 1).trim().removeSurrounding("\"").removeSurrounding("'")
        } else {
            url = destRaw
            title = null
        }
        val linkNode = MarkdownAstNode.InlineNode.LinkNode(
            label = label,
            url = url,
            title = title,
            isImage = isImage,
            range = TextRange.of(openRange.start, rParenRange.end)
        )
        return linkNode to (rParenIdx + 1)
    }

    private fun findMatchingDelim(startIdx: Int, endIdx: Int, delimKind: Int): Int {
        for (j in startIdx until endIdx) {
            if (tokens.kindAt(j) == delimKind) return j
        }
        return -1
    }

    private fun isTableStart(): Boolean {
        val line = tokenLines[pos]
        if (!lineHasPipe(line)) return false
        var p = pos
        while (p < tokens.size && tokenLines[p] == line) p++
        if (p < tokens.size && tokens.kindAt(p) == MarkdownTokenKind.NEWLINE) p++
        if (p >= tokens.size) return false
        val nextLine = tokenLines[p]
        val nextText = doc.lineText(nextLine - 1).trim()
        if (!nextText.contains('-')) return false
        if (!nextText.contains('|') && nextText.count { it == '-' } < 3) return false
        val cells = nextText.removePrefix("|").removeSuffix("|").split('|')
        if (cells.isEmpty()) return false
        return cells.all { raw ->
            val c = raw.trim()
            c.isNotEmpty() && c.all { it == '-' || it == ':' } && c.any { it == '-' }
        }
    }

    private fun lineHasPipe(line: Int): Boolean {
        var p = pos
        while (p < tokens.size && tokenLines[p] == line) {
            if (tokens.kindAt(p) == MarkdownTokenKind.TABLE_PIPE) return true
            p++
        }
        return false
    }

    private fun isIndentedCodeLine(line: Int): Boolean {
        val lineText = doc.lineText(line - 1)
        return lineText.startsWith("    ") || lineText.startsWith("\t")
    }

    private fun isBlockStarter(kind: Int): Boolean =
        kind == MarkdownTokenKind.ATX_HEADING ||
            kind == MarkdownTokenKind.CODE_FENCE_OPEN ||
            kind == MarkdownTokenKind.THEMATIC_BREAK ||
            kind == MarkdownTokenKind.BLOCKQUOTE ||
            kind == MarkdownTokenKind.LIST_MARKER

    private fun trimClosingAtxHashes(raw: String): String {
        var end = raw.length
        while (end > 0 && (raw[end - 1] == ' ' || raw[end - 1] == '\t')) end--
        var hashEnd = end
        while (hashEnd > 0 && raw[hashEnd - 1] == '#') hashEnd--
        return if (hashEnd < end && (hashEnd == 0 || raw[hashEnd - 1] == ' ' || raw[hashEnd - 1] == '\t')) {
            raw.substring(0, hashEnd).trimEnd()
        } else {
            raw.substring(0, end)
        }
    }

    private fun consumeNewlineIfPresent() {
        if (pos < tokens.size && currentKind() == MarkdownTokenKind.NEWLINE) {
            val r = tokens.rangeAt(pos)
            cst?.addLeaf(MarkdownTokenKind.NEWLINE, r.start, r.end)
            pos++
        }
    }

    private fun skipNewlines() {
        while (pos < tokens.size && currentKind() == MarkdownTokenKind.NEWLINE) {
            val r = tokens.rangeAt(pos)
            cst?.addLeaf(MarkdownTokenKind.NEWLINE, r.start, r.end)
            pos++
        }
    }

    private fun currentKind(): Int =
        if (pos < tokenCount) rawKinds[pos] else MarkdownTokenKind.EOF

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

    private fun buildStructuralInfo(blocks: List<MarkdownAstNode>): AstStructuralInfo {
        val rootSymbols = ArrayList<AstOutlineSymbol>()
        val fmNode = blocks.firstOrNull() as? MarkdownAstNode.FrontmatterNode
        if (fmNode != null) {
            rootSymbols.add(
                AstOutlineSymbol(
                    name = "frontmatter",
                    detail = "YAML",
                    kind = AstOutlineSymbolKind.SECTION,
                    range = fmNode.range,
                    selectionRange = fmNode.range
                )
            )
        }

        data class HeadingFrame(
            val level: Int,
            val heading: MarkdownAstNode.HeadingNode,
            val endOffset: Int,
            val children: ArrayList<AstOutlineSymbol>
        )

        val headings = blocks.filterIsInstance<MarkdownAstNode.HeadingNode>()
        val stack = ArrayList<HeadingFrame>()

        fun popAndAttach(sectionEnd: Int) {
            val top = stack.removeAt(stack.size - 1)
            val sectionRange = TextRange.of(top.heading.range.start, maxOf(top.heading.range.end, sectionEnd))
            addFoldingIfMultiline(sectionRange, AstFoldingKind.REGION, "${"#".repeat(top.level)} ${top.heading.text}")
            val sym = AstOutlineSymbol(
                name = top.heading.text,
                detail = "H${top.level}",
                kind = AstOutlineSymbolKind.SECTION,
                range = sectionRange,
                selectionRange = top.heading.textRange,
                children = top.children
            )
            if (stack.isNotEmpty()) {
                stack.last().children.add(sym)
            } else {
                rootSymbols.add(sym)
            }
        }

        for (h in headings) {
            while (stack.isNotEmpty() && stack.last().level >= h.level) {
                popAndAttach(h.range.start)
            }
            stack.add(HeadingFrame(h.level, h, doc.length, ArrayList()))
        }
        val docEnd = if (blocks.isNotEmpty()) blocks.last().range.end else doc.length
        while (stack.isNotEmpty()) {
            popAndAttach(docEnd)
        }

        return AstStructuralInfo(
            foldingRanges = foldingRanges,
            bracketPairs = bracketPairs,
            outlineSymbols = rootSymbols
        )
    }

    private companion object {
        const val CST_PROGRAM: Int = 100
        const val CST_FRONTMATTER: Int = 101
        const val CST_HEADING: Int = 102
        const val CST_CODE_BLOCK: Int = 103
        const val CST_BLOCKQUOTE: Int = 104
        const val CST_LIST: Int = 105
        const val CST_LIST_ITEM: Int = 106
        const val CST_TABLE: Int = 107
        const val CST_PARAGRAPH: Int = 108
    }
}
