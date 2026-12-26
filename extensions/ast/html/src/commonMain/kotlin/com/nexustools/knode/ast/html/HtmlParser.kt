package com.nexustools.knode.ast.html

import com.nexustools.knode.ast.lex.SymbolInterner
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstDiagnostic
import com.nexustools.knode.ast.model.AstDiagnosticSeverity
import com.nexustools.knode.ast.model.AstParseMode
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.model.AstProgram
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange
import com.nexustools.knode.ast.syntax.SyntaxTree
import com.nexustools.knode.ast.syntax.SyntaxTreeBuilder

/**
 * Recursive HTML5 / XML / SVG parser handling void tags, self-closing tags, rawtext tags,
 * CDATA, processing instructions, doctypes, entities, error recovery, and CST construction.
 */
internal class HtmlParser(
    private val doc: SourceDocument,
    private val tokens: TokenBuffer,
    private val options: AstParseOptions
) {
    private val text = doc.text
    private val interner = options.symbolInterner ?: SymbolInterner()
    private val diagnostics = ArrayList<AstDiagnostic>()
    private val comments = ArrayList<HtmlAstNode.CommentNode>()
    private val cst = if (options.mode == AstParseMode.LOSSLESS_CST_AND_AST) SyntaxTreeBuilder() else null

    private val tokenKinds = tokens.rawKinds()
    private val tokenStarts = tokens.rawStarts()
    private val tokenEnds = tokens.rawEnds()
    private val tokenFlags = tokens.rawFlags()
    private var tokenIdx: Int = 0
    private val tokenCount: Int = tokens.size
    private var lastNonCommentIdx: Int = -1
    private var haltOnError: Boolean = false
    private var ops: Int = 0

    init {
        skipComments()
    }

    fun parseDocument(): ParsedHtmlOutput {
        cst?.startNode(HtmlSyntaxKind.DOCUMENT, 0)
        val children = parseNodeList(openTagStack = ArrayList(), insideSvg = false)

        if (options.collectComments && comments.isNotEmpty()) {
            children.addAll(comments)
        }

        val syntaxTree = if (cst != null) {
            cst.finishNode(doc.length)
            cst.build()
        } else {
            null
        }
        val program = AstProgram(doc, HtmlAstLanguagePlugin.id, children, TextRange.of(0, doc.length))
        return ParsedHtmlOutput(program, syntaxTree, diagnostics)
    }

    private fun parseNodeList(
        openTagStack: MutableList<String>,
        insideSvg: Boolean
    ): MutableList<HtmlAstNode> {
        val list = ArrayList<HtmlAstNode>()
        while (!isEof() && !haltOnError) {
            checkBudget()
            when (peekKind()) {
                HtmlTokenKind.DOCTYPE -> {
                    val start = currentStart()
                    cst?.startNode(HtmlSyntaxKind.DOCTYPE, start)
                    val raw = sliceCurrent()
                    val r = currentRange()
                    advanceToken()
                    cst?.finishNode(r.end)
                    list.add(HtmlAstNode.DoctypeNode(raw, r))
                }
                HtmlTokenKind.PI -> {
                    val start = currentStart()
                    cst?.startNode(HtmlSyntaxKind.PROCESSING_INSTRUCTION, start)
                    val raw = sliceCurrent()
                    val r = currentRange()
                    advanceToken()
                    cst?.finishNode(r.end)
                    val target = raw.removePrefix("<?").trimStart().takeWhile { !it.isWhitespace() && it != '?' }
                    val href = extractPseudoAttr(raw, "href")
                    list.add(HtmlAstNode.ProcessingInstructionNode(target, raw, href, r))
                }
                HtmlTokenKind.CDATA -> {
                    val start = currentStart()
                    cst?.startNode(HtmlSyntaxKind.CDATA, start)
                    val raw = sliceCurrent()
                    val r = currentRange()
                    advanceToken()
                    cst?.finishNode(r.end)
                    val content = raw.removePrefix("<![CDATA[").removeSuffix("]]>")
                    list.add(HtmlAstNode.CdataNode(content, r))
                }
                HtmlTokenKind.TEXT, HtmlTokenKind.ENTITY_REF, HtmlTokenKind.RAW_TEXT -> {
                    val start = currentStart()
                    cst?.startNode(HtmlSyntaxKind.TEXT, start)
                    val sb = StringBuilder()
                    var hasEntity = false
                    while (!isEof() && (peekKind() == HtmlTokenKind.TEXT || peekKind() == HtmlTokenKind.ENTITY_REF || peekKind() == HtmlTokenKind.RAW_TEXT)) {
                        if (peekKind() == HtmlTokenKind.ENTITY_REF) hasEntity = true
                        sb.append(sliceCurrent())
                        advanceToken()
                    }
                    val end = prevEnd().coerceAtLeast(start)
                    cst?.finishNode(end)
                    list.add(HtmlAstNode.TextNode(sb.toString(), hasEntity, TextRange.of(start, end)))
                }
                HtmlTokenKind.TAG_OPEN -> {
                    list.add(parseElement(openTagStack, insideSvg))
                }
                HtmlTokenKind.TAG_CLOSE_OPEN -> {
                    // Closing tag for current or an ancestor element
                    val closeName = if (peekKind(1) == HtmlTokenKind.TAG_NAME) sliceAtLookahead(1).lowercase() else ""
                    if (openTagStack.any { it == closeName }) {
                        // Let the matching ancestor consume this closing tag
                        break
                    } else {
                        val r = currentRange()
                        reportError(r, "HTML_STRAY_CLOSE_TAG", "Unexpected closing tag </$closeName>", listOf("<"))
                        if (!options.errorRecovery) { haltOnError = true; break }
                        consumeClosingTagTokens()
                    }
                }
                else -> {
                    val r = currentRange()
                    reportError(r, "HTML_UNEXPECTED_TOKEN", "Unexpected HTML token", listOf("<"))
                    if (!options.errorRecovery) { haltOnError = true; break }
                    advanceToken()
                }
            }
        }
        return list
    }

    private fun parseElement(
        openTagStack: MutableList<String>,
        parentInsideSvg: Boolean
    ): HtmlAstNode.ElementNode {
        val start = currentStart()
        cst?.startNode(HtmlSyntaxKind.ELEMENT, start)
        advanceToken() // '<'

        val tagNameRange = currentRange()
        val rawTagName = if (peekKind() == HtmlTokenKind.TAG_NAME) {
            val n = internCurrent()
            advanceToken()
            n
        } else {
            reportError(currentRange(), "HTML_EXPECTED_TAG_NAME", "Expected tag name", listOf("tagName"))
            "<unknown>"
        }
        val colonIdx = rawTagName.indexOf(':')
        val nsPrefix = if (colonIdx > 0) rawTagName.substring(0, colonIdx) else null
        val localLower = (if (colonIdx > 0) rawTagName.substring(colonIdx + 1) else rawTagName).lowercase()
        val isSvgElement = parentInsideSvg || localLower == "svg" || SVG_STRUCTURAL_TAGS.contains(localLower)

        val attributes = ArrayList<HtmlAstNode.AttributeNode>()
        while (!isEof() && peekKind() == HtmlTokenKind.ATTR_NAME && !haltOnError) {
            checkBudget()
            val aStart = currentStart()
            cst?.startNode(HtmlSyntaxKind.ATTRIBUTE, aStart)
            val aName = internCurrent()
            val aNameRange = currentRange()
            advanceToken()
            var aVal: String? = null
            var aValRange: TextRange? = null
            var quoteStyle = "boolean"
            if (peekKind() == HtmlTokenKind.EQUALS) {
                advanceToken()
                if (peekKind() == HtmlTokenKind.ATTR_VALUE) {
                    val rawVal = sliceCurrent()
                    val flags = tokenFlags[tokenIdx]
                    aValRange = currentRange()
                    quoteStyle = when {
                        (flags and HtmlTokenKind.FLAG_QUOTED_DOUBLE) != 0 -> "double"
                        (flags and HtmlTokenKind.FLAG_QUOTED_SINGLE) != 0 -> "single"
                        else -> "unquoted"
                    }
                    aVal = unquoteAttr(rawVal, quoteStyle)
                    advanceToken()
                } else {
                    reportError(currentRange(), "HTML_EXPECTED_ATTR_VALUE", "Expected attribute value after '='", listOf("value"))
                }
            }
            val aEnd = prevEnd().coerceAtLeast(aStart)
            cst?.finishNode(aEnd)
            attributes.add(HtmlAstNode.AttributeNode(aName, aNameRange, aVal, aValRange, quoteStyle, TextRange.of(aStart, aEnd)))
        }

        var isSelfClosing = false
        if (peekKind() == HtmlTokenKind.TAG_SELF_CLOSE) {
            isSelfClosing = true
            advanceToken()
        } else {
            expectKind(HtmlTokenKind.TAG_CLOSE, "HTML_EXPECTED_GT", "Expected '>' closing start tag <$rawTagName>", ">")
        }

        val isVoid = !isSvgElement && VOID_HTML_TAGS.contains(localLower)
        val isRawText = RAW_TEXT_TAGS.contains(localLower)

        val children = if (!isSelfClosing && !isVoid && !haltOnError) {
            openTagStack.add(localLower)
            val body = parseNodeList(openTagStack, isSvgElement)
            openTagStack.removeAt(openTagStack.lastIndex)

            if (peekKind() == HtmlTokenKind.TAG_CLOSE_OPEN) {
                val closeName = if (peekKind(1) == HtmlTokenKind.TAG_NAME) sliceAtLookahead(1).lowercase() else ""
                if (closeName == localLower) {
                    consumeClosingTagTokens()
                } else {
                    reportError(
                        TextRange.of(start, prevEnd().coerceAtLeast(start)),
                        "HTML_UNCLOSED_TAG",
                        "Expected closing tag </$rawTagName> before </$closeName>",
                        listOf("</$rawTagName>")
                    )
                }
            } else {
                reportError(
                    TextRange.of(start, prevEnd().coerceAtLeast(start)),
                    "HTML_UNCLOSED_TAG",
                    "Missing closing tag </$rawTagName>",
                    listOf("</$rawTagName>")
                )
            }
            body
        } else {
            emptyList()
        }

        val idVal = attributes.firstOrNull { it.name.equals("id", ignoreCase = true) }?.value
        val classList = attributes.firstOrNull { it.name.equals("class", ignoreCase = true) }?.value
            ?.trim()?.split(Regex("\\s+"))?.filter { it.isNotEmpty() } ?: emptyList()

        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return HtmlAstNode.ElementNode(
            tagName = rawTagName,
            tagNameRange = tagNameRange,
            namespacePrefix = nsPrefix,
            attributes = attributes,
            children = children,
            isSelfClosing = isSelfClosing,
            isVoidTag = isVoid,
            isRawText = isRawText,
            isSvgElement = isSvgElement,
            elementId = idVal,
            elementClasses = classList,
            range = TextRange.of(start, end)
        )
    }

    private fun consumeClosingTagTokens() {
        if (peekKind() == HtmlTokenKind.TAG_CLOSE_OPEN) advanceToken()
        if (peekKind() == HtmlTokenKind.TAG_NAME) advanceToken()
        while (!isEof() && peekKind() != HtmlTokenKind.TAG_CLOSE && peekKind() != HtmlTokenKind.TAG_SELF_CLOSE) {
            advanceToken()
        }
        if (peekKind() == HtmlTokenKind.TAG_CLOSE || peekKind() == HtmlTokenKind.TAG_SELF_CLOSE) {
            advanceToken()
        }
    }

    private fun unquoteAttr(raw: String, quoteStyle: String): String {
        if (quoteStyle == "double" && raw.length >= 2 && raw.startsWith("\"") && raw.endsWith("\"")) {
            return raw.substring(1, raw.length - 1)
        }
        if (quoteStyle == "single" && raw.length >= 2 && raw.startsWith("'") && raw.endsWith("'")) {
            return raw.substring(1, raw.length - 1)
        }
        return raw
    }

    private fun extractPseudoAttr(raw: String, attrName: String): String? {
        val needle = "$attrName="
        val idx = raw.indexOf(needle, ignoreCase = true)
        if (idx < 0) return null
        val qIdx = idx + needle.length
        if (qIdx >= raw.length) return null
        val q = raw[qIdx]
        if (q != '"' && q != '\'') return null
        val end = raw.indexOf(q, qIdx + 1)
        return if (end > qIdx + 1) raw.substring(qIdx + 1, end) else null
    }

    private fun sliceAtLookahead(lookahead: Int): String {
        var idx = tokenIdx
        var rem = lookahead
        while (idx < tokenCount) {
            if (tokenKinds[idx] != HtmlTokenKind.COMMENT) {
                if (rem == 0) return text.substring(tokenStarts[idx], tokenEnds[idx])
                rem--
            }
            idx++
        }
        return ""
    }

    private fun expectKind(expected: Int, code: String, message: String, label: String): Boolean {
        if (peekKind() == expected) {
            advanceToken()
            return true
        }
        reportError(currentRange(), code, message, listOf(label))
        if (!options.errorRecovery) haltOnError = true
        return false
    }

    private fun reportError(range: TextRange, code: String, message: String, expected: List<String>) {
        if (diagnostics.size < options.maxDiagnostics) {
            diagnostics.add(AstDiagnostic(range, AstDiagnosticSeverity.ERROR, code, message, expected))
        }
    }

    private fun isEof(): Boolean = tokenIdx >= tokenCount

    private fun peekKind(lookahead: Int = 0): Int {
        var idx = tokenIdx
        var rem = lookahead
        while (idx < tokenCount) {
            val k = tokenKinds[idx]
            if (k != HtmlTokenKind.COMMENT) {
                if (rem == 0) return k
                rem--
            }
            idx++
        }
        return HtmlTokenKind.EOF
    }

    private fun advanceToken() {
        if (tokenIdx >= tokenCount) return
        val k = tokenKinds[tokenIdx]
        cst?.addLeaf(HtmlSyntaxKind.TOKEN, tokenStarts[tokenIdx], tokenEnds[tokenIdx], k)
        lastNonCommentIdx = tokenIdx
        tokenIdx++
        skipComments()
    }

    private fun skipComments() {
        while (tokenIdx < tokenCount) {
            val k = tokenKinds[tokenIdx]
            if (k == HtmlTokenKind.COMMENT) {
                val s = tokenStarts[tokenIdx]
                val e = tokenEnds[tokenIdx]
                cst?.addLeaf(HtmlSyntaxKind.COMMENT, s, e, k)
                if (options.collectComments) {
                    comments.add(HtmlAstNode.CommentNode(text.substring(s, e), TextRange.of(s, e)))
                }
                tokenIdx++
            } else {
                break
            }
        }
    }

    private fun currentStart(): Int = if (tokenIdx < tokenCount) tokenStarts[tokenIdx] else doc.length
    private fun currentRange(): TextRange = if (tokenIdx < tokenCount) TextRange.of(tokenStarts[tokenIdx], tokenEnds[tokenIdx]) else TextRange.of(doc.length, doc.length)
    private fun prevEnd(): Int = if (lastNonCommentIdx >= 0) tokenEnds[lastNonCommentIdx] else 0
    private fun sliceCurrent(): String = text.substring(tokenStarts[tokenIdx], tokenEnds[tokenIdx])
    private fun internCurrent(): String = interner.intern(text, tokenStarts[tokenIdx], tokenEnds[tokenIdx])
    private fun checkBudget() {
        val check = options.budgetCheck ?: return
        if ((++ops and 0xFF) == 0) check.invoke()
    }

    companion object {
        private val VOID_HTML_TAGS = setOf(
            "area", "base", "br", "col", "embed", "hr", "img", "input",
            "link", "meta", "param", "source", "track", "wbr"
        )
        private val RAW_TEXT_TAGS = setOf("script", "style", "textarea", "title")
        private val SVG_STRUCTURAL_TAGS = setOf(
            "svg", "g", "path", "defs", "symbol", "use", "rect", "circle",
            "ellipse", "line", "polyline", "polygon", "text", "tspan",
            "clippath", "mask", "lineargradient", "radialgradient", "pattern", "filter"
        )
    }
}

internal data class ParsedHtmlOutput(
    val program: AstProgram,
    val syntaxTree: SyntaxTree?,
    val diagnostics: List<AstDiagnostic>
)
