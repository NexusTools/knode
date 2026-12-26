package com.nexustools.knode.ast.css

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
 * Recursive CSS Level 4, SCSS, and GenericUI stylesheet parser supporting nested rules (`&`),
 * GenericUI `@backend(...)` / `@windows`..`@web` directives, `$variables`, `--custom-props`,
 * `@mixin`/`@include`/`@use`/`@forward`, CSS functions, error recovery, and CST construction.
 */
internal class CssParser(
    private val doc: SourceDocument,
    private val tokens: TokenBuffer,
    private val options: AstParseOptions
) {
    private val text = doc.text
    private val interner = options.symbolInterner ?: SymbolInterner()
    private val diagnostics = ArrayList<AstDiagnostic>()
    private val comments = ArrayList<CssAstNode.CommentNode>()
    private val cst = if (options.mode == AstParseMode.LOSSLESS_CST_AND_AST) SyntaxTreeBuilder() else null

    private var tokenIdx: Int = 0
    private val tokenCount: Int = tokens.size
    private val tokenKinds: IntArray = tokens.rawKinds()
    private val tokenStarts: IntArray = tokens.rawStarts()
    private val tokenEnds: IntArray = tokens.rawEnds()
    private var lastNonCommentIdx: Int = -1
    private var haltOnError: Boolean = false
    private var ops: Int = 0

    init {
        skipComments()
    }

    fun parseStylesheet(): ParsedCssOutput {
        cst?.startNode(CssSyntaxKind.STYLESHEET, 0)
        val children = parseNodeList(stopAtRbrace = false)

        if (options.collectComments && comments.isNotEmpty()) {
            children.addAll(comments)
        }

        val syntaxTree = if (cst != null) {
            cst.finishNode(doc.length)
            cst.build()
        } else {
            null
        }
        val program = AstProgram(doc, CssAstLanguagePlugin.id, children, TextRange.of(0, doc.length))
        return ParsedCssOutput(program, syntaxTree, diagnostics)
    }

    private fun parseNodeList(stopAtRbrace: Boolean): MutableList<CssAstNode> {
        val list = if (stopAtRbrace) ArrayList<CssAstNode>(8) else ArrayList<CssAstNode>((tokenCount ushr 4).coerceAtLeast(8))
        while (!isEof() && !haltOnError) {
            checkBudget()
            val k = peekKind()
            if (stopAtRbrace && k == CssTokenKind.RBRACE) break
            if (k == CssTokenKind.SEMI) {
                advanceToken()
                continue
            }
            if (k == CssTokenKind.RBRACE) {
                val r = currentRange()
                reportError(r, "CSS_UNEXPECTED_RBRACE", "Unexpected '}'", listOf("selector"))
                if (!options.errorRecovery) { haltOnError = true; break }
                advanceToken()
                continue
            }
            val node = parseStatementOrRule(stopAtRbrace)
            list.add(node)
        }
        return list
    }

    private fun parseStatementOrRule(insideBlock: Boolean): CssAstNode {
        return when (peekKind()) {
            CssTokenKind.GENERICUI_AT_KEYWORD -> parseGenericUiBackendDirective()
            CssTokenKind.AT_KEYWORD -> parseAtRule()
            CssTokenKind.SCSS_VAR -> {
                if (peekKind(1) == CssTokenKind.COLON) {
                    parseVariableDecl()
                } else {
                    parseRuleSet(insideBlock)
                }
            }
            else -> {
                if (insideBlock && looksLikeDeclaration()) {
                    parseDeclaration()
                } else {
                    parseRuleSet(insideBlock)
                }
            }
        }
    }

    private fun parseGenericUiBackendDirective(): CssAstNode.BackendDirectiveNode {
        val start = currentStart()
        cst?.startNode(CssSyntaxKind.BACKEND_DIRECTIVE, start)
        val rawName = sliceCurrent().removePrefix("@").lowercase()
        advanceToken()

        val targets = ArrayList<String>()
        if (rawName == "backend") {
            if (peekKind() == CssTokenKind.LPAREN) {
                advanceToken()
                while (!isEof() && peekKind() != CssTokenKind.RPAREN && !haltOnError) {
                    checkBudget()
                    val tStart = currentStart()
                    while (!isEof() && peekKind() != CssTokenKind.COMMA && peekKind() != CssTokenKind.RPAREN) {
                        advanceToken()
                    }
                    val tEnd = prevEnd().coerceAtLeast(tStart)
                    if (tEnd > tStart) {
                        targets.add(text.substring(tStart, tEnd).trim().trim('"', '\''))
                    }
                    if (peekKind() == CssTokenKind.COMMA) advanceToken() else break
                }
                expectKind(CssTokenKind.RPAREN, "CSS_EXPECTED_RPAREN", "Expected ')' in @backend(...)", ")")
            } else {
                reportError(currentRange(), "CSS_EXPECTED_BACKEND_ARGS", "Expected '(' after @backend", listOf("("))
            }
        } else {
            targets.add(rawName)
        }

        val body = if (peekKind() == CssTokenKind.LBRACE) {
            advanceToken()
            val items = parseNodeList(stopAtRbrace = true)
            expectKind(CssTokenKind.RBRACE, "CSS_EXPECTED_RBRACE", "Expected '}' closing @$rawName", "}")
            items
        } else {
            reportError(currentRange(), "CSS_EXPECTED_LBRACE", "Expected '{' for @$rawName block", listOf("{"))
            emptyList()
        }
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return CssAstNode.BackendDirectiveNode(rawName, targets, body, TextRange.of(start, end))
    }

    private fun parseAtRule(): CssAstNode {
        val start = currentStart()
        val atName = sliceCurrent().removePrefix("@").lowercase()
        return when (atName) {
            "use" -> parseUseDirective(start)
            "forward" -> parseForwardDirective(start)
            "import" -> parseImportDirective(start)
            "mixin" -> parseMixinDecl(start)
            "include" -> parseIncludeDirective(start)
            else -> parseGenericAtRule(start, atName)
        }
    }

    private fun parseUseDirective(start: Int): CssAstNode.UseDirectiveNode {
        cst?.startNode(CssSyntaxKind.USE_OR_FORWARD, start)
        advanceToken() // '@use'
        val specifier = readStringOrIdent()
        var alias: String? = null
        if (peekKind() == CssTokenKind.IDENTIFIER && sliceCurrent().equals("as", ignoreCase = true)) {
            advanceToken()
            if (peekKind() == CssTokenKind.STAR || peekKind() == CssTokenKind.IDENTIFIER) {
                alias = sliceCurrent()
                advanceToken()
            }
        }
        skipUntilSemiOrRbrace()
        if (peekKind() == CssTokenKind.SEMI) advanceToken()
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return CssAstNode.UseDirectiveNode(specifier, alias, TextRange.of(start, end))
    }

    private fun parseForwardDirective(start: Int): CssAstNode.ForwardDirectiveNode {
        cst?.startNode(CssSyntaxKind.USE_OR_FORWARD, start)
        advanceToken() // '@forward'
        val specifier = readStringOrIdent()
        var prefix: String? = null
        if (peekKind() == CssTokenKind.IDENTIFIER && sliceCurrent().equals("as", ignoreCase = true)) {
            advanceToken()
            if (peekKind() == CssTokenKind.IDENTIFIER) {
                prefix = sliceCurrent()
                advanceToken()
            }
        }
        skipUntilSemiOrRbrace()
        if (peekKind() == CssTokenKind.SEMI) advanceToken()
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return CssAstNode.ForwardDirectiveNode(specifier, prefix, TextRange.of(start, end))
    }

    private fun parseImportDirective(start: Int): CssAstNode.ImportDirectiveNode {
        cst?.startNode(CssSyntaxKind.USE_OR_FORWARD, start)
        advanceToken() // '@import'
        val specifier = readStringOrIdent()
        val mqStart = currentStart()
        skipUntilSemiOrRbrace()
        val mqEnd = prevEnd().coerceAtLeast(mqStart)
        val mq = if (mqEnd > mqStart) text.substring(mqStart, mqEnd).trim() else null
        if (peekKind() == CssTokenKind.SEMI) advanceToken()
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return CssAstNode.ImportDirectiveNode(specifier, mq, TextRange.of(start, end))
    }

    private fun parseMixinDecl(start: Int): CssAstNode.MixinDeclNode {
        cst?.startNode(CssSyntaxKind.MIXIN_DECL, start)
        advanceToken() // '@mixin'
        val nameRange = currentRange()
        val name = if (peekKind() == CssTokenKind.IDENTIFIER || peekKind() == CssTokenKind.FUNCTION_NAME) {
            val n = internCurrent()
            advanceToken()
            n
        } else {
            reportError(currentRange(), "CSS_EXPECTED_MIXIN_NAME", "Expected mixin name", listOf("identifier"))
            "<missing>"
        }
        val params = ArrayList<String>()
        if (peekKind() == CssTokenKind.LPAREN) {
            advanceToken()
            while (!isEof() && peekKind() != CssTokenKind.RPAREN && !haltOnError) {
                val pStart = currentStart()
                var depth = 0
                while (!isEof()) {
                    val k = peekKind()
                    if (depth == 0 && (k == CssTokenKind.COMMA || k == CssTokenKind.RPAREN)) break
                    if (k == CssTokenKind.LPAREN) depth++ else if (k == CssTokenKind.RPAREN) depth--
                    advanceToken()
                }
                val pEnd = prevEnd().coerceAtLeast(pStart)
                if (pEnd > pStart) params.add(text.substring(pStart, pEnd).trim())
                if (peekKind() == CssTokenKind.COMMA) advanceToken() else break
            }
            expectKind(CssTokenKind.RPAREN, "CSS_EXPECTED_RPAREN", "Expected ')' in @mixin params", ")")
        }
        expectKind(CssTokenKind.LBRACE, "CSS_EXPECTED_LBRACE", "Expected '{' in @mixin body", "{")
        val body = parseNodeList(stopAtRbrace = true)
        expectKind(CssTokenKind.RBRACE, "CSS_EXPECTED_RBRACE", "Expected '}' closing @mixin", "}")
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return CssAstNode.MixinDeclNode(name, nameRange, params, body, TextRange.of(start, end))
    }

    private fun parseIncludeDirective(start: Int): CssAstNode.IncludeDirectiveNode {
        cst?.startNode(CssSyntaxKind.INCLUDE_DIRECTIVE, start)
        advanceToken() // '@include'
        val nameRange = currentRange()
        val name = if (peekKind() == CssTokenKind.IDENTIFIER || peekKind() == CssTokenKind.FUNCTION_NAME) {
            val n = internCurrent()
            advanceToken()
            n
        } else {
            "<missing>"
        }
        var args: String? = null
        if (peekKind() == CssTokenKind.LPAREN) {
            val aStart = currentStart()
            skipBalanced(CssTokenKind.LPAREN, CssTokenKind.RPAREN)
            args = text.substring(aStart, prevEnd().coerceAtLeast(aStart)).trim()
        }
        var body: List<CssAstNode>? = null
        if (peekKind() == CssTokenKind.LBRACE) {
            advanceToken()
            body = parseNodeList(stopAtRbrace = true)
            expectKind(CssTokenKind.RBRACE, "CSS_EXPECTED_RBRACE", "Expected '}' closing @include block", "}")
        } else if (peekKind() == CssTokenKind.SEMI) {
            advanceToken()
        }
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return CssAstNode.IncludeDirectiveNode(name, nameRange, args, body, TextRange.of(start, end))
    }

    private fun parseGenericAtRule(start: Int, atName: String): CssAstNode.AtRuleNode {
        cst?.startNode(CssSyntaxKind.AT_RULE, start)
        advanceToken() // '@...'
        val pStart = currentStart()
        var pDepth = 0
        while (!isEof() && !haltOnError) {
            val k = peekKind()
            if (pDepth == 0 && (k == CssTokenKind.LBRACE || k == CssTokenKind.SEMI || k == CssTokenKind.RBRACE)) break
            if (k == CssTokenKind.LPAREN) pDepth++ else if (k == CssTokenKind.RPAREN && pDepth > 0) pDepth--
            advanceToken()
        }
        val pEnd = prevEnd().coerceAtLeast(pStart)
        val prelude = if (pEnd > pStart) text.substring(pStart, pEnd).trim() else ""

        val body = if (peekKind() == CssTokenKind.LBRACE) {
            advanceToken()
            val items = parseNodeList(stopAtRbrace = true)
            expectKind(CssTokenKind.RBRACE, "CSS_EXPECTED_RBRACE", "Expected '}' closing @$atName", "}")
            items
        } else {
            if (peekKind() == CssTokenKind.SEMI) advanceToken()
            null
        }
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return CssAstNode.AtRuleNode(atName, prelude, body, TextRange.of(start, end))
    }

    private fun parseVariableDecl(): CssAstNode.VariableDeclNode {
        val start = currentStart()
        cst?.startNode(CssSyntaxKind.VARIABLE_DECL, start)
        val nameRange = currentRange()
        val name = internCurrent()
        advanceToken() // '$var'
        expectKind(CssTokenKind.COLON, "CSS_EXPECTED_COLON", "Expected ':' in variable declaration", ":")
        val vStart = currentStart()
        var isDefault = false
        var isGlobal = false
        var vEnd = vStart
        var depth = 0
        while (!isEof() && !haltOnError) {
            val k = peekKind()
            if (depth == 0 && (k == CssTokenKind.SEMI || k == CssTokenKind.RBRACE)) break
            if (k == CssTokenKind.LPAREN || k == CssTokenKind.LBRACK) depth++
            else if ((k == CssTokenKind.RPAREN || k == CssTokenKind.RBRACK) && depth > 0) depth--
            if (k == CssTokenKind.BANG && peekKind(1) == CssTokenKind.IDENTIFIER) {
                val flag = sliceAtLookahead(1).lowercase()
                if (flag == "default") isDefault = true
                if (flag == "global") isGlobal = true
            }
            vEnd = currentEnd()
            advanceToken()
        }
        val value = if (vEnd > vStart) text.substring(vStart, vEnd).trim() else ""
        if (peekKind() == CssTokenKind.SEMI) advanceToken()
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return CssAstNode.VariableDeclNode(name, nameRange, value, TextRange.of(vStart, vEnd.coerceAtLeast(vStart)), isDefault, isGlobal, TextRange.of(start, end))
    }

    private fun parseDeclaration(): CssAstNode.DeclarationNode {
        val start = currentStart()
        cst?.startNode(CssSyntaxKind.DECLARATION, start)
        val propRange = currentRange()
        val prop = internCurrent()
        val isCustomProp = peekKind() == CssTokenKind.CUSTOM_PROP
        advanceToken()
        expectKind(CssTokenKind.COLON, "CSS_EXPECTED_COLON", "Expected ':' after property '$prop'", ":")

        val vStart = currentStart()
        var vEnd = vStart
        var isImportant = false
        val functionsUsed = ArrayList<String>()
        var depth = 0
        while (!isEof() && !haltOnError) {
            val k = peekKind()
            if (depth == 0 && (k == CssTokenKind.SEMI || k == CssTokenKind.RBRACE)) break
            if (k == CssTokenKind.LPAREN || k == CssTokenKind.LBRACK) depth++
            else if ((k == CssTokenKind.RPAREN || k == CssTokenKind.RBRACK) && depth > 0) depth--
            if (k == CssTokenKind.FUNCTION_NAME) {
                functionsUsed.add(internCurrent())
            } else if (k == CssTokenKind.BANG && peekKind(1) == CssTokenKind.IDENTIFIER &&
                sliceAtLookahead(1).equals("important", ignoreCase = true)
            ) {
                isImportant = true
            }
            vEnd = currentEnd()
            advanceToken()
        }
        val value = if (vEnd > vStart) text.substring(vStart, vEnd).trim() else ""
        if (peekKind() == CssTokenKind.SEMI) advanceToken()
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return CssAstNode.DeclarationNode(
            property = prop,
            propertyRange = propRange,
            value = value,
            valueRange = TextRange.of(vStart, vEnd.coerceAtLeast(vStart)),
            isCustomProperty = isCustomProp,
            isImportant = isImportant,
            functionsUsed = functionsUsed,
            range = TextRange.of(start, end)
        )
    }

    private fun parseRuleSet(insideBlock: Boolean): CssAstNode {
        val start = currentStart()
        cst?.startNode(CssSyntaxKind.RULE_SET, start)
        cst?.startNode(CssSyntaxKind.SELECTOR_LIST, start)

        val selectors = ArrayList<String>()
        var curSelStart = currentStart()
        var hasAmp = false
        var parenDepth = 0
        var brackDepth = 0

        while (!isEof() && !haltOnError) {
            val k = peekKind()
            if (parenDepth == 0 && brackDepth == 0) {
                if (k == CssTokenKind.LBRACE) break
                if (k == CssTokenKind.SEMI || (insideBlock && k == CssTokenKind.RBRACE)) {
                    // Recover from malformed rule/declaration without '{'
                    val errRange = TextRange.of(start, currentEnd())
                    reportError(errRange, "CSS_EXPECTED_LBRACE", "Expected '{' after selector", listOf("{"))
                    cst?.finishNode(prevEnd().coerceAtLeast(start))
                    cst?.finishNode(prevEnd().coerceAtLeast(start))
                    if (k == CssTokenKind.SEMI) advanceToken()
                    return CssAstNode.ErrorNode("Expected '{' after selector", errRange)
                }
                if (k == CssTokenKind.COMMA) {
                    val sEnd = prevEnd().coerceAtLeast(curSelStart)
                    if (sEnd > curSelStart) selectors.add(text.substring(curSelStart, sEnd).trim())
                    advanceToken()
                    curSelStart = currentStart()
                    continue
                }
            }
            if (k == CssTokenKind.AMP) hasAmp = true
            if (k == CssTokenKind.LPAREN) parenDepth++ else if (k == CssTokenKind.RPAREN && parenDepth > 0) parenDepth--
            if (k == CssTokenKind.LBRACK) brackDepth++ else if (k == CssTokenKind.RBRACK && brackDepth > 0) brackDepth--
            advanceToken()
        }

        val selEnd = prevEnd().coerceAtLeast(curSelStart)
        if (selEnd > curSelStart) selectors.add(text.substring(curSelStart, selEnd).trim())
        val selectorText = text.substring(start, selEnd.coerceAtLeast(start)).trim()
        val selectorRange = TextRange.of(start, selEnd.coerceAtLeast(start))
        cst?.finishNode(selEnd.coerceAtLeast(start))

        expectKind(CssTokenKind.LBRACE, "CSS_EXPECTED_LBRACE", "Expected '{' for rule block", "{")
        val bodyItems = parseNodeList(stopAtRbrace = true)
        expectKind(CssTokenKind.RBRACE, "CSS_EXPECTED_RBRACE", "Expected '}' closing rule block", "}")

        val decls = ArrayList<CssAstNode.DeclarationNode>()
        val nested = ArrayList<CssAstNode>()
        for (item in bodyItems) {
            if (item is CssAstNode.DeclarationNode) decls.add(item) else nested.add(item)
        }
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return CssAstNode.RuleSetNode(selectors, selectorText, selectorRange, decls, nested, hasAmp, TextRange.of(start, end))
    }

    private fun looksLikeDeclaration(): Boolean {
        val k0 = peekKind()
        if (k0 != CssTokenKind.IDENTIFIER && k0 != CssTokenKind.CUSTOM_PROP) return false
        if (peekKind(1) != CssTokenKind.COLON) return false
        // Scan forward at depth 0: if ';' or '}' appears before '{', it's a property declaration;
        // if '{' appears first, it's a pseudo-class selector like `a:hover { ... }`.
        var idx = 2
        var paren = 0
        var brack = 0
        while (true) {
            val k = peekKind(idx)
            when (k) {
                CssTokenKind.EOF -> return true
                CssTokenKind.LPAREN -> paren++
                CssTokenKind.RPAREN -> if (paren > 0) paren--
                CssTokenKind.LBRACK -> brack++
                CssTokenKind.RBRACK -> if (brack > 0) brack--
                CssTokenKind.SEMI, CssTokenKind.RBRACE -> if (paren == 0 && brack == 0) return true
                CssTokenKind.LBRACE -> if (paren == 0 && brack == 0) return false
            }
            idx++
        }
    }

    private fun readStringOrIdent(): String {
        val k = peekKind()
        return if (k == CssTokenKind.STRING || k == CssTokenKind.URL_LITERAL || k == CssTokenKind.IDENTIFIER) {
            val raw = sliceCurrent()
            advanceToken()
            raw.trim('"', '\'')
        } else {
            ""
        }
    }

    private fun skipUntilSemiOrRbrace() {
        var depth = 0
        while (!isEof()) {
            val k = peekKind()
            if (depth == 0 && (k == CssTokenKind.SEMI || k == CssTokenKind.RBRACE || k == CssTokenKind.LBRACE)) break
            if (k == CssTokenKind.LPAREN) depth++ else if (k == CssTokenKind.RPAREN && depth > 0) depth--
            advanceToken()
        }
    }

    private fun skipBalanced(open: Int, close: Int) {
        if (peekKind() != open) return
        var depth = 0
        while (!isEof()) {
            val k = peekKind()
            if (k == open) depth++
            else if (k == close) {
                depth--
                advanceToken()
                if (depth <= 0) break
                continue
            }
            advanceToken()
        }
    }

    private fun sliceAtLookahead(lookahead: Int): String {
        var idx = tokenIdx
        var rem = lookahead
        while (idx < tokenCount) {
            val k = tokenKinds[idx]
            if (k != CssTokenKind.LINE_COMMENT && k != CssTokenKind.BLOCK_COMMENT) {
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
            if (k != CssTokenKind.LINE_COMMENT && k != CssTokenKind.BLOCK_COMMENT) {
                if (rem == 0) return k
                rem--
            }
            idx++
        }
        return CssTokenKind.EOF
    }

    private fun advanceToken() {
        if (tokenIdx >= tokenCount) return
        val k = tokenKinds[tokenIdx]
        val start = tokenStarts[tokenIdx]
        val end = tokenEnds[tokenIdx]
        cst?.addLeaf(CssSyntaxKind.TOKEN, start, end, k)
        lastNonCommentIdx = tokenIdx
        tokenIdx++
        skipComments()
    }

    private fun skipComments() {
        while (tokenIdx < tokenCount) {
            val k = tokenKinds[tokenIdx]
            if (k == CssTokenKind.LINE_COMMENT || k == CssTokenKind.BLOCK_COMMENT) {
                val start = tokenStarts[tokenIdx]
                val end = tokenEnds[tokenIdx]
                cst?.addLeaf(CssSyntaxKind.COMMENT, start, end, k)
                if (options.collectComments) {
                    comments.add(CssAstNode.CommentNode(text.substring(start, end), TextRange.of(start, end)))
                }
                tokenIdx++
            } else {
                break
            }
        }
    }

    private fun currentStart(): Int = if (tokenIdx < tokenCount) tokenStarts[tokenIdx] else doc.length
    private fun currentEnd(): Int = if (tokenIdx < tokenCount) tokenEnds[tokenIdx] else doc.length
    private fun currentRange(): TextRange = if (tokenIdx < tokenCount) TextRange.of(tokenStarts[tokenIdx], tokenEnds[tokenIdx]) else TextRange.of(doc.length, doc.length)
    private fun prevEnd(): Int = if (lastNonCommentIdx >= 0) tokenEnds[lastNonCommentIdx] else 0
    private fun sliceCurrent(): String = text.substring(tokenStarts[tokenIdx], tokenEnds[tokenIdx])
    private fun internCurrent(): String = interner.intern(text, tokenStarts[tokenIdx], tokenEnds[tokenIdx])
    private fun checkBudget() {
        val check = options.budgetCheck ?: return
        if ((++ops and 0xFF) == 0) check.invoke()
    }
}

internal data class ParsedCssOutput(
    val program: AstProgram,
    val syntaxTree: SyntaxTree?,
    val diagnostics: List<AstDiagnostic>
)
