package com.nexustools.knode.ast.ruby

import com.nexustools.knode.ast.lex.PrattPrecedence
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
 * Recursive-descent + Pratt parser for Ruby 3.4 with `class << self`, `do..end`/`{..}` blocks,
 * heredoc matching, endless methods, error recovery, and opt-in CST emission.
 */
internal class RubyParser(
    private val doc: SourceDocument,
    private val tokens: TokenBuffer,
    private val options: AstParseOptions
) {
    private val text = doc.text
    private val interner = options.symbolInterner ?: SymbolInterner()
    private val diagnostics = ArrayList<AstDiagnostic>()
    private val comments = ArrayList<RubyAstNode.CommentNode>()
    private val cst = if (options.mode == AstParseMode.LOSSLESS_CST_AND_AST) SyntaxTreeBuilder() else null

    private val tokenKinds = tokens.rawKinds()
    private val tokenStarts = tokens.rawStarts()
    private val tokenEnds = tokens.rawEnds()
    private val tokenFlags = tokens.rawFlags()
    private var tokenIdx: Int = 0
    private val tokenCount: Int = tokens.size
    private var lastNonCommentIdx: Int = -1
    private var sawNewlineSinceLast: Boolean = false
    private var haltOnError: Boolean = false
    private var ops: Int = 0

    init {
        skipTrivia()
    }

    fun parseProgram(): ParsedRubyOutput {
        cst?.startNode(RubySyntaxKind.PROGRAM, 0)
        val children = ArrayList<RubyAstNode>((tokenCount ushr 4).coerceAtLeast(16))

        while (!isEof() && !haltOnError) {
            checkBudget()
            if (peekKind() == RubyTokenKind.SEMI) {
                advanceToken()
                continue
            }
            children.add(parseStmt())
            consumeTerminators()
        }

        if (options.collectComments && comments.isNotEmpty()) {
            children.addAll(comments)
        }

        val syntaxTree = if (cst != null) {
            cst.finishNode(doc.length)
            cst.build()
        } else {
            null
        }
        val program = AstProgram(doc, RubyAstLanguagePlugin.id, children, TextRange.of(0, doc.length))
        return ParsedRubyOutput(program, syntaxTree, diagnostics)
    }

    private fun parseStmt(): RubyAstNode {
        val start = currentStart()
        cst?.startNode(RubySyntaxKind.STATEMENT, start)
        var node: RubyAstNode = when (peekKind()) {
            RubyTokenKind.KW_MODULE -> parseModuleDecl()
            RubyTokenKind.KW_CLASS -> parseClassDecl()
            RubyTokenKind.KW_DEF -> parseDefDecl()
            RubyTokenKind.KW_IF -> parseIfExpr(isUnless = false)
            RubyTokenKind.KW_UNLESS -> parseIfExpr(isUnless = true)
            RubyTokenKind.KW_CASE -> parseCaseExpr()
            RubyTokenKind.KW_BEGIN -> parseBeginExpr()
            RubyTokenKind.KW_WHILE, RubyTokenKind.KW_UNTIL -> parseWhileExpr()
            RubyTokenKind.KW_FOR -> parseForExpr()
            RubyTokenKind.KW_RETURN, RubyTokenKind.KW_YIELD -> parseReturnOrYield()
            else -> parseSimpleOrSpecialStmt()
        }

        // Trailing modifier `stmt if cond` / `stmt unless cond` / `stmt while cond` / `stmt until cond` on same line
        while (!isEof() && !sawNewlineSinceLast && (peekKind() == RubyTokenKind.KW_IF || peekKind() == RubyTokenKind.KW_UNLESS ||
                peekKind() == RubyTokenKind.KW_WHILE || peekKind() == RubyTokenKind.KW_UNTIL)
        ) {
            val k = peekKind()
            advanceToken()
            val cond = parseExpr()
            node = RubyAstNode.IfExpr(
                isUnless = k == RubyTokenKind.KW_UNLESS || k == RubyTokenKind.KW_UNTIL,
                condition = cond,
                thenBody = listOf(node),
                elseBody = emptyList(),
                range = TextRange.of(start, prevEnd().coerceAtLeast(start))
            )
        }

        cst?.finishNode(prevEnd().coerceAtLeast(start))
        return node
    }

    private fun parseModuleDecl(): RubyAstNode.ModuleDecl {
        val start = currentStart()
        cst?.startNode(RubySyntaxKind.MODULE_DECL, start)
        advanceToken() // 'module'
        val (name, nameRange) = parseConstantPath()
        val body = parseBodyUntil(RubyTokenKind.KW_END)
        expectKind(RubyTokenKind.KW_END, "RUBY_EXPECTED_END", "Expected 'end' to close module", "end")
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return RubyAstNode.ModuleDecl(name, nameRange, body, TextRange.of(start, end))
    }

    private fun parseClassDecl(): RubyAstNode.ClassDecl {
        val start = currentStart()
        advanceToken() // 'class'
        if (peekKind() == RubyTokenKind.SHL) {
            cst?.startNode(RubySyntaxKind.SINGLETON_CLASS_DECL, start)
            advanceToken() // '<<'
            val target = parseExpr()
            val body = parseBodyUntil(RubyTokenKind.KW_END)
            expectKind(RubyTokenKind.KW_END, "RUBY_EXPECTED_END", "Expected 'end' to close singleton class", "end")
            val end = prevEnd().coerceAtLeast(start)
            cst?.finishNode(end)
            return RubyAstNode.ClassDecl("<<", target.range, null, true, target, body, TextRange.of(start, end))
        }

        cst?.startNode(RubySyntaxKind.CLASS_DECL, start)
        val (name, nameRange) = parseConstantPath()
        var superclass: String? = null
        if (peekKind() == RubyTokenKind.LT) {
            advanceToken()
            superclass = parseConstantPath().first
        }
        val body = parseBodyUntil(RubyTokenKind.KW_END)
        expectKind(RubyTokenKind.KW_END, "RUBY_EXPECTED_END", "Expected 'end' to close class", "end")
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return RubyAstNode.ClassDecl(name, nameRange, superclass, false, null, body, TextRange.of(start, end))
    }

    private fun parseDefDecl(): RubyAstNode.DefDecl {
        val start = currentStart()
        cst?.startNode(RubySyntaxKind.DEF_DECL, start)
        advanceToken() // 'def'

        var receiver: String? = null
        var nameRange = currentRange()
        var name = "<missing>"

        if (peekKind() == RubyTokenKind.KW_SELF || peekKind() == RubyTokenKind.IDENTIFIER || peekKind() == RubyTokenKind.CONSTANT) {
            val first = sliceCurrent()
            val firstRange = currentRange()
            advanceToken()
            if (peekKind() == RubyTokenKind.DOT) {
                receiver = first
                advanceToken()
                if (isMethodNameToken(peekKind())) {
                    nameRange = currentRange()
                    name = sliceCurrent()
                    advanceToken()
                }
            } else {
                name = first
                nameRange = firstRange
            }
        } else if (isMethodNameToken(peekKind())) {
            nameRange = currentRange()
            name = sliceCurrent()
            advanceToken()
        } else {
            reportError(currentRange(), "RUBY_EXPECTED_METHOD_NAME", "Expected method name after 'def'", listOf("identifier"))
        }

        val params = if (peekKind() == RubyTokenKind.LPAREN) {
            parseDefParams(hasParens = true)
        } else if (!sawNewlineSinceLast && peekKind() != RubyTokenKind.SEMI && peekKind() != RubyTokenKind.ASSIGN && peekKind() != RubyTokenKind.KW_END) {
            parseDefParams(hasParens = false)
        } else {
            emptyList()
        }

        // Endless method `def foo(x) = x + 1`
        if (peekKind() == RubyTokenKind.ASSIGN) {
            advanceToken()
            val expr = parseExpr()
            val end = prevEnd().coerceAtLeast(start)
            cst?.finishNode(end)
            return RubyAstNode.DefDecl(name, nameRange, receiver, params, listOf(RubyAstNode.ExprStmt(expr, expr.range)), isEndless = true, TextRange.of(start, end))
        }

        val body = parseBodyUntil(RubyTokenKind.KW_END, RubyTokenKind.KW_RESCUE, RubyTokenKind.KW_ENSURE, RubyTokenKind.KW_ELSE)
        while (peekKind() == RubyTokenKind.KW_RESCUE || peekKind() == RubyTokenKind.KW_ENSURE || peekKind() == RubyTokenKind.KW_ELSE) {
            advanceToken()
            if (peekKind() != RubyTokenKind.SEMI && !sawNewlineSinceLast && peekKind() != RubyTokenKind.HASH_ROCKET) {
                // optional rescue exception class / `=> err`
                while (!isEof() && !sawNewlineSinceLast && peekKind() != RubyTokenKind.SEMI && peekKind() != RubyTokenKind.KW_END) {
                    advanceToken()
                }
            }
            parseBodyUntil(RubyTokenKind.KW_END, RubyTokenKind.KW_RESCUE, RubyTokenKind.KW_ENSURE, RubyTokenKind.KW_ELSE)
        }
        expectKind(RubyTokenKind.KW_END, "RUBY_EXPECTED_END", "Expected 'end' to close def", "end")
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return RubyAstNode.DefDecl(name, nameRange, receiver, params, body, isEndless = false, TextRange.of(start, end))
    }

    private fun parseDefParams(hasParens: Boolean): List<RubyAstNode.ParameterDecl> {
        val start = currentStart()
        cst?.startNode(RubySyntaxKind.PARAM_LIST, start)
        if (hasParens) advanceToken() // '('
        val params = ArrayList<RubyAstNode.ParameterDecl>()

        while (!isEof() && !haltOnError) {
            checkBudget()
            if (hasParens && peekKind() == RubyTokenKind.RPAREN) break
            if (!hasParens && (sawNewlineSinceLast || peekKind() == RubyTokenKind.SEMI || peekKind() == RubyTokenKind.ASSIGN)) break

            val pStart = currentStart()
            cst?.startNode(RubySyntaxKind.PARAM_DECL, pStart)
            val param = when (peekKind()) {
                RubyTokenKind.RANGE_EXC -> {
                    val r = currentRange()
                    advanceToken()
                    RubyAstNode.ParameterDecl("...", r, "forward", null, r)
                }
                RubyTokenKind.STAR_STAR -> {
                    advanceToken()
                    val (n, r) = expectIdentOrUnnamed("**")
                    RubyAstNode.ParameterDecl(n, r, "keyrest", null, TextRange.of(pStart, prevEnd().coerceAtLeast(pStart)))
                }
                RubyTokenKind.STAR -> {
                    advanceToken()
                    val (n, r) = expectIdentOrUnnamed("*")
                    RubyAstNode.ParameterDecl(n, r, "rest", null, TextRange.of(pStart, prevEnd().coerceAtLeast(pStart)))
                }
                RubyTokenKind.AMP -> {
                    advanceToken()
                    val (n, r) = expectIdentOrUnnamed("&")
                    RubyAstNode.ParameterDecl(n, r, "block", null, TextRange.of(pStart, prevEnd().coerceAtLeast(pStart)))
                }
                RubyTokenKind.LABEL -> {
                    val r = currentRange()
                    val raw = sliceCurrent().removeSuffix(":")
                    advanceToken()
                    val hasDefault = !isParamBoundary(hasParens)
                    val defVal = if (hasDefault) parseExpr() else null
                    val pKind = if (hasDefault) "key" else "keyreq"
                    RubyAstNode.ParameterDecl(raw, r, pKind, defVal, TextRange.of(pStart, prevEnd().coerceAtLeast(pStart)))
                }
                else -> {
                    val (n, r) = expectIdentOrUnnamed("param")
                    var defVal: RubyAstNode.ExprNode? = null
                    var pKind = "req"
                    if (peekKind() == RubyTokenKind.ASSIGN) {
                        advanceToken()
                        defVal = parseExpr()
                        pKind = "opt"
                    }
                    RubyAstNode.ParameterDecl(n, r, pKind, defVal, TextRange.of(pStart, prevEnd().coerceAtLeast(pStart)))
                }
            }
            cst?.finishNode(prevEnd().coerceAtLeast(pStart))
            params.add(param)
            if (peekKind() == RubyTokenKind.COMMA) {
                advanceToken()
            } else {
                break
            }
        }
        if (hasParens) expectKind(RubyTokenKind.RPAREN, "RUBY_EXPECTED_RPAREN", "Expected ')'", ")")
        cst?.finishNode(prevEnd().coerceAtLeast(start))
        return params
    }

    private fun isParamBoundary(hasParens: Boolean): Boolean {
        val k = peekKind()
        if (k == RubyTokenKind.COMMA || k == RubyTokenKind.EOF) return true
        return if (hasParens) k == RubyTokenKind.RPAREN else (sawNewlineSinceLast || k == RubyTokenKind.SEMI)
    }

    private fun parseSimpleOrSpecialStmt(): RubyAstNode {
        val start = currentStart()
        if (peekKind() == RubyTokenKind.IDENTIFIER) {
            val kw = sliceCurrent()
            if (kw == "require" || kw == "require_relative") {
                cst?.startNode(RubySyntaxKind.REQUIRE_CALL, start)
                advanceToken()
                val hasParen = peekKind() == RubyTokenKind.LPAREN
                if (hasParen) advanceToken()
                val spec = if (peekKind() == RubyTokenKind.STRING_LITERAL) {
                    val s = unquoteRuby(sliceCurrent())
                    advanceToken()
                    s
                } else {
                    val e = parseExpr()
                    e.toString()
                }
                if (hasParen) expectKind(RubyTokenKind.RPAREN, "RUBY_EXPECTED_RPAREN", "Expected ')'", ")")
                val end = prevEnd().coerceAtLeast(start)
                cst?.finishNode(end)
                return RubyAstNode.RequireStmt(spec, isRelative = kw == "require_relative", TextRange.of(start, end))
            }
            if (kw == "attr_reader" || kw == "attr_writer" || kw == "attr_accessor") {
                cst?.startNode(RubySyntaxKind.ATTR_DECL, start)
                advanceToken()
                val hasParen = peekKind() == RubyTokenKind.LPAREN
                if (hasParen) advanceToken()
                val names = ArrayList<String>()
                while (!isEof() && !sawNewlineSinceLast && peekKind() != RubyTokenKind.SEMI && peekKind() != RubyTokenKind.RPAREN) {
                    if (peekKind() == RubyTokenKind.SYMBOL) {
                        names.add(sliceCurrent().removePrefix(":"))
                        advanceToken()
                    } else if (peekKind() == RubyTokenKind.STRING_LITERAL) {
                        names.add(unquoteRuby(sliceCurrent()))
                        advanceToken()
                    } else {
                        break
                    }
                    if (peekKind() == RubyTokenKind.COMMA) advanceToken() else break
                }
                if (hasParen) expectKind(RubyTokenKind.RPAREN, "RUBY_EXPECTED_RPAREN", "Expected ')'", ")")
                val end = prevEnd().coerceAtLeast(start)
                cst?.finishNode(end)
                return RubyAstNode.AttrDecl(kw, names, TextRange.of(start, end))
            }
            if (kw == "include" || kw == "extend" || kw == "prepend") {
                advanceToken()
                val target = parseConstantPath().first
                return RubyAstNode.MixinIncludeStmt(kw, target, TextRange.of(start, prevEnd().coerceAtLeast(start)))
            }
        }

        if (peekKind() == RubyTokenKind.CONSTANT && peekKind(1) == RubyTokenKind.ASSIGN) {
            val nameRange = currentRange()
            val name = internCurrent()
            advanceToken()
            advanceToken() // '='
            val value = parseExpr()
            return RubyAstNode.ConstantAssign(name, nameRange, value, TextRange.of(start, value.range.end))
        }

        val expr = parseExpr()
        return RubyAstNode.ExprStmt(expr, expr.range)
    }

    private fun parseIfExpr(isUnless: Boolean): RubyAstNode.IfExpr {
        val start = currentStart()
        advanceToken() // 'if' / 'unless'
        val cond = parseExpr(stopAtDoOrThen = true)
        if (peekKind() == RubyTokenKind.KW_THEN) advanceToken()
        val thenBody = parseBodyUntil(RubyTokenKind.KW_ELSIF, RubyTokenKind.KW_ELSE, RubyTokenKind.KW_END)
        val elseBody = ArrayList<RubyAstNode>()
        if (peekKind() == RubyTokenKind.KW_ELSIF) {
            elseBody.add(parseIfExpr(isUnless = false))
            return RubyAstNode.IfExpr(isUnless, cond, thenBody, elseBody, TextRange.of(start, prevEnd().coerceAtLeast(start)))
        } else if (peekKind() == RubyTokenKind.KW_ELSE) {
            advanceToken()
            elseBody.addAll(parseBodyUntil(RubyTokenKind.KW_END))
        }
        expectKind(RubyTokenKind.KW_END, "RUBY_EXPECTED_END", "Expected 'end' to close if/unless", "end")
        return RubyAstNode.IfExpr(isUnless, cond, thenBody, elseBody, TextRange.of(start, prevEnd().coerceAtLeast(start)))
    }

    private fun parseCaseExpr(): RubyAstNode.CaseExpr {
        val start = currentStart()
        advanceToken() // 'case'
        val subject = if (!sawNewlineSinceLast && peekKind() != RubyTokenKind.KW_WHEN && peekKind() != RubyTokenKind.KW_IN) {
            parseExpr()
        } else {
            null
        }
        var branches = 0
        while (!isEof() && (peekKind() == RubyTokenKind.KW_WHEN || peekKind() == RubyTokenKind.KW_IN) && !haltOnError) {
            checkBudget()
            branches++
            advanceToken()
            while (!isEof() && !sawNewlineSinceLast && peekKind() != RubyTokenKind.KW_THEN && peekKind() != RubyTokenKind.SEMI) {
                parseExpr(stopAtDoOrThen = true)
                if (peekKind() == RubyTokenKind.COMMA) advanceToken() else break
            }
            if (peekKind() == RubyTokenKind.KW_THEN) advanceToken()
            parseBodyUntil(RubyTokenKind.KW_WHEN, RubyTokenKind.KW_IN, RubyTokenKind.KW_ELSE, RubyTokenKind.KW_END)
        }
        if (peekKind() == RubyTokenKind.KW_ELSE) {
            advanceToken()
            parseBodyUntil(RubyTokenKind.KW_END)
        }
        expectKind(RubyTokenKind.KW_END, "RUBY_EXPECTED_END", "Expected 'end' to close case", "end")
        return RubyAstNode.CaseExpr(subject, branches, TextRange.of(start, prevEnd().coerceAtLeast(start)))
    }

    private fun parseBeginExpr(): RubyAstNode.BeginExpr {
        val start = currentStart()
        advanceToken() // 'begin'
        val body = parseBodyUntil(RubyTokenKind.KW_RESCUE, RubyTokenKind.KW_ELSE, RubyTokenKind.KW_ENSURE, RubyTokenKind.KW_END)
        var rescueCount = 0
        var hasEnsure = false
        while (peekKind() == RubyTokenKind.KW_RESCUE) {
            rescueCount++
            advanceToken()
            while (!isEof() && !sawNewlineSinceLast && peekKind() != RubyTokenKind.SEMI) advanceToken()
            parseBodyUntil(RubyTokenKind.KW_RESCUE, RubyTokenKind.KW_ELSE, RubyTokenKind.KW_ENSURE, RubyTokenKind.KW_END)
        }
        if (peekKind() == RubyTokenKind.KW_ELSE) {
            advanceToken()
            parseBodyUntil(RubyTokenKind.KW_ENSURE, RubyTokenKind.KW_END)
        }
        if (peekKind() == RubyTokenKind.KW_ENSURE) {
            hasEnsure = true
            advanceToken()
            parseBodyUntil(RubyTokenKind.KW_END)
        }
        expectKind(RubyTokenKind.KW_END, "RUBY_EXPECTED_END", "Expected 'end' to close begin", "end")
        return RubyAstNode.BeginExpr(body, rescueCount, hasEnsure, TextRange.of(start, prevEnd().coerceAtLeast(start)))
    }

    private fun parseWhileExpr(): RubyAstNode.IfExpr {
        val start = currentStart()
        val isUntil = peekKind() == RubyTokenKind.KW_UNTIL
        advanceToken()
        val cond = parseExpr(stopAtDoOrThen = true)
        if (peekKind() == RubyTokenKind.KW_DO) advanceToken()
        val body = parseBodyUntil(RubyTokenKind.KW_END)
        expectKind(RubyTokenKind.KW_END, "RUBY_EXPECTED_END", "Expected 'end'", "end")
        return RubyAstNode.IfExpr(isUntil, cond, body, emptyList(), TextRange.of(start, prevEnd().coerceAtLeast(start)))
    }

    private fun parseForExpr(): RubyAstNode.CaseExpr {
        val start = currentStart()
        advanceToken() // 'for'
        while (!isEof() && peekKind() != RubyTokenKind.KW_IN && !sawNewlineSinceLast) advanceToken()
        if (peekKind() == RubyTokenKind.KW_IN) advanceToken()
        val seq = parseExpr(stopAtDoOrThen = true)
        if (peekKind() == RubyTokenKind.KW_DO) advanceToken()
        parseBodyUntil(RubyTokenKind.KW_END)
        expectKind(RubyTokenKind.KW_END, "RUBY_EXPECTED_END", "Expected 'end'", "end")
        return RubyAstNode.CaseExpr(seq, 1, TextRange.of(start, prevEnd().coerceAtLeast(start)))
    }

    private fun parseReturnOrYield(): RubyAstNode.ReturnOrYieldStmt {
        val start = currentStart()
        val kw = sliceCurrent()
        advanceToken()
        val value = if (!isAtExprEnd()) parseExpr() else null
        return RubyAstNode.ReturnOrYieldStmt(kw, value, TextRange.of(start, prevEnd().coerceAtLeast(start)))
    }

    private fun parseBodyUntil(vararg stopKinds: Int): List<RubyAstNode> {
        val list = ArrayList<RubyAstNode>()
        while (!isEof() && !haltOnError) {
            checkBudget()
            consumeTerminators()
            val k = peekKind()
            if (k == RubyTokenKind.EOF || k in stopKinds) break
            val prevIdx = tokenIdx
            list.add(parseStmt())
            consumeTerminators()
            if (tokenIdx == prevIdx) {
                if (!options.errorRecovery) { haltOnError = true; break }
                advanceToken()
            }
        }
        return list
    }

    private fun parseExpr(minBp: Int = 0, stopAtDoOrThen: Boolean = false): RubyAstNode.ExprNode {
        var left = parseUnaryOrPrimary()
        while (!isEof() && !haltOnError) {
            val k = peekKind()
            if (sawNewlineSinceLast && !isContinuationOp(k)) break
            if (stopAtDoOrThen && (k == RubyTokenKind.KW_DO || k == RubyTokenKind.KW_THEN)) break
            if (k == RubyTokenKind.KW_IF || k == RubyTokenKind.KW_UNLESS || k == RubyTokenKind.KW_WHILE || k == RubyTokenKind.KW_UNTIL) break
            val prec = infixPrecedence(k)
            if (prec == PrattPrecedence.NONE) break
            val leftBp = PrattPrecedence.left(prec)
            if (leftBp < minBp) break
            val op = sliceCurrent()
            advanceToken()
            val right = parseExpr(PrattPrecedence.right(prec), stopAtDoOrThen)
            left = RubyAstNode.BinaryExpr(op, left, right, left.range.merge(right.range))
        }
        return left
    }

    private fun parseUnaryOrPrimary(): RubyAstNode.ExprNode {
        val start = currentStart()
        return when (peekKind()) {
            RubyTokenKind.BANG, RubyTokenKind.TILDE, RubyTokenKind.MINUS, RubyTokenKind.KW_NOT -> {
                val op = sliceCurrent()
                advanceToken()
                val operand = parseUnaryOrPrimary()
                RubyAstNode.UnaryExpr(op, operand, TextRange.of(start, operand.range.end))
            }
            else -> parsePostfix(parsePrimary())
        }
    }

    private fun parsePostfix(initial: RubyAstNode.ExprNode): RubyAstNode.ExprNode {
        var expr = initial
        while (!isEof() && !haltOnError) {
            when (peekKind()) {
                RubyTokenKind.DOT, RubyTokenKind.SAFE_NAV, RubyTokenKind.COLON_COLON -> {
                    val isSafe = peekKind() == RubyTokenKind.SAFE_NAV
                    advanceToken()
                    val mName = if (isMethodNameToken(peekKind())) {
                        val s = sliceCurrent(); advanceToken(); s
                    } else {
                        "<missing>"
                    }
                    val args = if (peekKind() == RubyTokenKind.LPAREN) parseParenArgs() else emptyList()
                    val block = maybeParseTrailingBlock()
                    expr = RubyAstNode.CallExpr(expr, mName, args, block, isSafe, TextRange.of(expr.range.start, prevEnd().coerceAtLeast(expr.range.end)))
                }
                RubyTokenKind.LPAREN -> {
                    val args = parseParenArgs()
                    val block = maybeParseTrailingBlock()
                    val name = (expr as? RubyAstNode.IdentExpr)?.name ?: "<call>"
                    expr = RubyAstNode.CallExpr(null, name, args, block, false, TextRange.of(expr.range.start, prevEnd().coerceAtLeast(expr.range.end)))
                }
                RubyTokenKind.LBRACK -> {
                    if (sawNewlineSinceLast) break
                    advanceToken()
                    val args = ArrayList<RubyAstNode.ExprNode>()
                    while (!isEof() && peekKind() != RubyTokenKind.RBRACK && !haltOnError) {
                        args.add(parseExpr())
                        if (peekKind() == RubyTokenKind.COMMA) advanceToken() else break
                    }
                    expectKind(RubyTokenKind.RBRACK, "RUBY_EXPECTED_RBRACK", "Expected ']'", "]")
                    expr = RubyAstNode.CallExpr(expr, "[]", args, null, false, TextRange.of(expr.range.start, prevEnd().coerceAtLeast(expr.range.end)))
                }
                RubyTokenKind.KW_DO, RubyTokenKind.LBRACE -> {
                    if (peekKind() == RubyTokenKind.LBRACE && sawNewlineSinceLast) break
                    val block = maybeParseTrailingBlock() ?: break
                    val name = (expr as? RubyAstNode.IdentExpr)?.name ?: "<call>"
                    expr = RubyAstNode.CallExpr(null, name, emptyList(), block, false, TextRange.of(expr.range.start, block.range.end))
                }
                else -> break
            }
        }
        return expr
    }

    private fun parsePrimary(): RubyAstNode.ExprNode {
        val start = currentStart()
        return when (peekKind()) {
            RubyTokenKind.IDENTIFIER -> {
                val name = internCurrent()
                val r = currentRange()
                advanceToken()
                if (!sawNewlineSinceLast && canStartCommandArgs(peekKind())) {
                    val args = parseCommandArgs()
                    val block = maybeParseTrailingBlock()
                    RubyAstNode.CallExpr(null, name, args, block, false, TextRange.of(start, prevEnd().coerceAtLeast(start)))
                } else {
                    RubyAstNode.IdentExpr(name, r)
                }
            }
            RubyTokenKind.CONSTANT, RubyTokenKind.IVAR, RubyTokenKind.CVAR,
            RubyTokenKind.GVAR, RubyTokenKind.KW_SELF, RubyTokenKind.KW_SUPER -> {
                val name = internCurrent()
                val r = currentRange()
                advanceToken()
                RubyAstNode.IdentExpr(name, r)
            }
            RubyTokenKind.NUMBER_LITERAL, RubyTokenKind.STRING_LITERAL, RubyTokenKind.SYMBOL,
            RubyTokenKind.KW_TRUE, RubyTokenKind.KW_FALSE, RubyTokenKind.KW_NIL -> {
                val raw = sliceCurrent()
                val k = peekKind()
                val r = currentRange()
                advanceToken()
                RubyAstNode.LiteralExpr(raw, k, r)
            }
            RubyTokenKind.REGEX_LITERAL -> {
                val raw = sliceCurrent()
                val r = currentRange()
                advanceToken()
                RubyAstNode.RegexExpr(raw, r)
            }
            RubyTokenKind.PERCENT_LITERAL -> {
                val raw = sliceCurrent()
                val r = currentRange()
                advanceToken()
                val inner = if (raw.length >= 4 && raw[1] in "wWiI") {
                    raw.substring(3, raw.length - 1).trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                } else {
                    emptyList()
                }
                RubyAstNode.PercentArrayExpr(raw, inner, r)
            }
            RubyTokenKind.HEREDOC_START -> {
                val header = sliceCurrent()
                advanceToken()
                val tag = header.removePrefix("<<").removePrefix("~").removePrefix("-").trim('\'', '"', '`')
                val mod = when {
                    header.startsWith("<<~") -> "~"
                    header.startsWith("<<-") -> "-"
                    else -> ""
                }
                RubyAstNode.HeredocExpr(tag, mod, "", TextRange.of(start, prevEnd().coerceAtLeast(start)))
            }
            RubyTokenKind.STRING_PART, RubyTokenKind.INTERP_START -> parseInterpolatedString()
            RubyTokenKind.LAMBDA -> {
                advanceToken() // '->'
                val params = if (peekKind() == RubyTokenKind.LPAREN) parseDefParams(hasParens = true) else emptyList()
                val block = maybeParseTrailingBlock()
                RubyAstNode.LambdaExpr(params, block, TextRange.of(start, prevEnd().coerceAtLeast(start)))
            }
            RubyTokenKind.LPAREN -> {
                advanceToken()
                val inner = if (peekKind() != RubyTokenKind.RPAREN) parseExpr() else RubyAstNode.LiteralExpr("nil", RubyTokenKind.KW_NIL, currentRange())
                expectKind(RubyTokenKind.RPAREN, "RUBY_EXPECTED_RPAREN", "Expected ')'", ")")
                inner
            }
            RubyTokenKind.LBRACK -> {
                advanceToken()
                val items = ArrayList<RubyAstNode.ExprNode>()
                while (!isEof() && peekKind() != RubyTokenKind.RBRACK && !haltOnError) {
                    checkBudget()
                    items.add(parseExpr())
                    if (peekKind() == RubyTokenKind.COMMA) advanceToken() else break
                }
                expectKind(RubyTokenKind.RBRACK, "RUBY_EXPECTED_RBRACK", "Expected ']'", "]")
                RubyAstNode.ArrayExpr(items, TextRange.of(start, prevEnd().coerceAtLeast(start)))
            }
            RubyTokenKind.LBRACE -> {
                advanceToken()
                val entries = ArrayList<Pair<RubyAstNode.ExprNode, RubyAstNode.ExprNode>>()
                while (!isEof() && peekKind() != RubyTokenKind.RBRACE && !haltOnError) {
                    checkBudget()
                    if (peekKind() == RubyTokenKind.LABEL) {
                        val kNode = RubyAstNode.LiteralExpr(sliceCurrent(), RubyTokenKind.LABEL, currentRange())
                        advanceToken()
                        val vNode = parseExpr()
                        entries.add(kNode to vNode)
                    } else {
                        val kNode = parseExpr()
                        val vNode = if (peekKind() == RubyTokenKind.HASH_ROCKET) {
                            advanceToken()
                            parseExpr()
                        } else {
                            kNode
                        }
                        entries.add(kNode to vNode)
                    }
                    if (peekKind() == RubyTokenKind.COMMA) advanceToken() else break
                }
                expectKind(RubyTokenKind.RBRACE, "RUBY_EXPECTED_RBRACE", "Expected '}'", "}")
                RubyAstNode.HashExpr(entries, TextRange.of(start, prevEnd().coerceAtLeast(start)))
            }
            else -> {
                val r = currentRange()
                reportError(r, "RUBY_EXPECTED_EXPR", "Expected Ruby expression", listOf("expression"))
                if (options.errorRecovery && !isEof() && peekKind() != RubyTokenKind.KW_END && peekKind() != RubyTokenKind.RBRACE && peekKind() != RubyTokenKind.RPAREN) {
                    advanceToken()
                }
                RubyAstNode.LiteralExpr("<error>", RubyTokenKind.INVALID, r)
            }
        }
    }

    private fun parseInterpolatedString(): RubyAstNode.InterpolatedStringExpr {
        val start = currentStart()
        val parts = ArrayList<RubyAstNode.ExprNode>()
        while (!isEof() && (peekKind() == RubyTokenKind.STRING_PART || peekKind() == RubyTokenKind.INTERP_START)) {
            if (peekKind() == RubyTokenKind.STRING_PART) {
                parts.add(RubyAstNode.LiteralExpr(sliceCurrent(), RubyTokenKind.STRING_PART, currentRange()))
                advanceToken()
            } else {
                advanceToken() // INTERP_START
                if (peekKind() != RubyTokenKind.INTERP_END) {
                    parts.add(parseExpr())
                }
                if (peekKind() == RubyTokenKind.INTERP_END) advanceToken()
            }
        }
        return RubyAstNode.InterpolatedStringExpr(parts, TextRange.of(start, prevEnd().coerceAtLeast(start)))
    }

    private fun maybeParseTrailingBlock(): RubyAstNode.BlockExpr? {
        val k = peekKind()
        if (k != RubyTokenKind.KW_DO && k != RubyTokenKind.LBRACE) return null
        val start = currentStart()
        val isBrace = k == RubyTokenKind.LBRACE
        cst?.startNode(RubySyntaxKind.BLOCK, start)
        advanceToken() // 'do' or '{'
        val params = ArrayList<String>()
        if (peekKind() == RubyTokenKind.PIPE) {
            advanceToken()
            while (!isEof() && peekKind() != RubyTokenKind.PIPE && !haltOnError) {
                if (peekKind() == RubyTokenKind.IDENTIFIER) {
                    params.add(internCurrent())
                    advanceToken()
                } else {
                    advanceToken()
                }
                if (peekKind() == RubyTokenKind.COMMA) advanceToken() else break
            }
            expectKind(RubyTokenKind.PIPE, "RUBY_EXPECTED_PIPE", "Expected '|' after block parameters", "|")
        }
        val closeKind = if (isBrace) RubyTokenKind.RBRACE else RubyTokenKind.KW_END
        val body = parseBodyUntil(closeKind)
        expectKind(closeKind, "RUBY_EXPECTED_BLOCK_END", if (isBrace) "Expected '}'" else "Expected 'end'", if (isBrace) "}" else "end")
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return RubyAstNode.BlockExpr(isBrace, params, body, TextRange.of(start, end))
    }

    private fun parseParenArgs(): List<RubyAstNode.ExprNode> {
        advanceToken() // '('
        val args = ArrayList<RubyAstNode.ExprNode>()
        while (!isEof() && peekKind() != RubyTokenKind.RPAREN && !haltOnError) {
            checkBudget()
            args.add(parseArgExpr())
            if (peekKind() == RubyTokenKind.COMMA) advanceToken() else break
        }
        expectKind(RubyTokenKind.RPAREN, "RUBY_EXPECTED_RPAREN", "Expected ')'", ")")
        return args
    }

    private fun parseCommandArgs(): List<RubyAstNode.ExprNode> {
        val args = ArrayList<RubyAstNode.ExprNode>()
        while (!isEof() && !sawNewlineSinceLast && !haltOnError) {
            val k = peekKind()
            if (k == RubyTokenKind.SEMI || k == RubyTokenKind.KW_DO || k == RubyTokenKind.KW_END ||
                k == RubyTokenKind.KW_IF || k == RubyTokenKind.KW_UNLESS || k == RubyTokenKind.KW_THEN ||
                k == RubyTokenKind.RPAREN || k == RubyTokenKind.RBRACE || k == RubyTokenKind.RBRACK
            ) {
                break
            }
            args.add(parseArgExpr())
            if (peekKind() == RubyTokenKind.COMMA) advanceToken() else break
        }
        return args
    }

    private fun parseArgExpr(): RubyAstNode.ExprNode {
        if (peekKind() == RubyTokenKind.LABEL) {
            val kNode = RubyAstNode.LiteralExpr(sliceCurrent(), RubyTokenKind.LABEL, currentRange())
            advanceToken()
            val vNode = parseExpr()
            return RubyAstNode.BinaryExpr(":", kNode, vNode, kNode.range.merge(vNode.range))
        }
        return parseExpr()
    }

    private fun canStartCommandArgs(kind: Int): Boolean = when (kind) {
        RubyTokenKind.IDENTIFIER, RubyTokenKind.CONSTANT, RubyTokenKind.NUMBER_LITERAL,
        RubyTokenKind.STRING_LITERAL, RubyTokenKind.STRING_PART, RubyTokenKind.INTERP_START,
        RubyTokenKind.SYMBOL, RubyTokenKind.LABEL, RubyTokenKind.REGEX_LITERAL,
        RubyTokenKind.PERCENT_LITERAL, RubyTokenKind.HEREDOC_START, RubyTokenKind.IVAR,
        RubyTokenKind.CVAR, RubyTokenKind.GVAR, RubyTokenKind.LBRACK, RubyTokenKind.KW_SELF -> true
        else -> false
    }

    private fun parseConstantPath(): Pair<String, TextRange> {
        val start = currentStart()
        val sb = StringBuilder()
        if (peekKind() == RubyTokenKind.COLON_COLON) {
            sb.append("::")
            advanceToken()
        }
        if (peekKind() == RubyTokenKind.CONSTANT || peekKind() == RubyTokenKind.IDENTIFIER) {
            sb.append(internCurrent())
            advanceToken()
        } else {
            reportError(currentRange(), "RUBY_EXPECTED_CONST", "Expected constant name", listOf("Constant"))
        }
        while (peekKind() == RubyTokenKind.COLON_COLON && (peekKind(1) == RubyTokenKind.CONSTANT || peekKind(1) == RubyTokenKind.IDENTIFIER)) {
            sb.append("::")
            advanceToken()
            sb.append(internCurrent())
            advanceToken()
        }
        return sb.toString() to TextRange.of(start, prevEnd().coerceAtLeast(start))
    }

    private fun infixPrecedence(kind: Int): Int = when (kind) {
        RubyTokenKind.KW_AND, RubyTokenKind.KW_OR -> PrattPrecedence.leftAssoc(2)
        RubyTokenKind.ASSIGN, RubyTokenKind.OP_ASSIGN -> PrattPrecedence.rightAssoc(5)
        RubyTokenKind.RANGE_INC, RubyTokenKind.RANGE_EXC -> PrattPrecedence.leftAssoc(8)
        RubyTokenKind.LOR -> PrattPrecedence.leftAssoc(10)
        RubyTokenKind.LAND -> PrattPrecedence.leftAssoc(15)
        RubyTokenKind.EQ, RubyTokenKind.EQQ, RubyTokenKind.NEQ,
        RubyTokenKind.MATCH, RubyTokenKind.NOT_MATCH, RubyTokenKind.SPACESHIP -> PrattPrecedence.leftAssoc(25)
        RubyTokenKind.LT, RubyTokenKind.GT, RubyTokenKind.LTE, RubyTokenKind.GTE -> PrattPrecedence.leftAssoc(30)
        RubyTokenKind.PIPE, RubyTokenKind.CARET -> PrattPrecedence.leftAssoc(40)
        RubyTokenKind.AMP -> PrattPrecedence.leftAssoc(45)
        RubyTokenKind.SHL, RubyTokenKind.SHR -> PrattPrecedence.leftAssoc(50)
        RubyTokenKind.PLUS, RubyTokenKind.MINUS -> PrattPrecedence.leftAssoc(60)
        RubyTokenKind.STAR, RubyTokenKind.SLASH, RubyTokenKind.PERCENT -> PrattPrecedence.leftAssoc(70)
        RubyTokenKind.STAR_STAR -> PrattPrecedence.rightAssoc(80)
        else -> PrattPrecedence.NONE
    }

    private fun isContinuationOp(kind: Int): Boolean =
        kind == RubyTokenKind.DOT || kind == RubyTokenKind.SAFE_NAV || kind == RubyTokenKind.COLON_COLON

    private fun isAtExprEnd(): Boolean = isEof() || sawNewlineSinceLast ||
        peekKind() == RubyTokenKind.SEMI || peekKind() == RubyTokenKind.KW_END ||
        peekKind() == RubyTokenKind.RBRACE || peekKind() == RubyTokenKind.RPAREN

    private fun isMethodNameToken(kind: Int): Boolean =
        kind == RubyTokenKind.IDENTIFIER || kind == RubyTokenKind.CONSTANT ||
            (kind in RubyTokenKind.KW_BEGIN_UPPER..RubyTokenKind.KW_YIELD)

    private fun expectIdentOrUnnamed(fallback: String): Pair<String, TextRange> {
        return if (peekKind() == RubyTokenKind.IDENTIFIER) {
            val r = currentRange()
            val n = internCurrent()
            advanceToken()
            n to r
        } else {
            fallback to currentRange()
        }
    }

    private fun consumeTerminators() {
        while (!isEof() && peekKind() == RubyTokenKind.SEMI) advanceToken()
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
            if (!isTrivia(k)) {
                if (rem == 0) return k
                rem--
            }
            idx++
        }
        return RubyTokenKind.EOF
    }

    private fun advanceToken() {
        if (tokenIdx >= tokenCount) return
        val k = tokenKinds[tokenIdx]
        cst?.addLeaf(RubySyntaxKind.TOKEN, tokenStarts[tokenIdx], tokenEnds[tokenIdx], k)
        lastNonCommentIdx = tokenIdx
        tokenIdx++
        sawNewlineSinceLast = false
        skipTrivia()
    }

    private fun skipTrivia() {
        while (tokenIdx < tokenCount) {
            val k = tokenKinds[tokenIdx]
            val flags = tokenFlags[tokenIdx]
            if ((flags and RubyTokenKind.FLAG_PRECEDED_BY_NEWLINE) != 0) {
                sawNewlineSinceLast = true
            }
            if (isTrivia(k)) {
                val s = tokenStarts[tokenIdx]
                val e = tokenEnds[tokenIdx]
                val cstKind = if (k == RubyTokenKind.LINE_COMMENT || k == RubyTokenKind.DOC_BLOCK) {
                    RubySyntaxKind.COMMENT
                } else {
                    RubySyntaxKind.HEREDOC
                }
                cst?.addLeaf(cstKind, s, e, k)
                if (options.collectComments && (k == RubyTokenKind.LINE_COMMENT || k == RubyTokenKind.DOC_BLOCK)) {
                    comments.add(RubyAstNode.CommentNode(text.substring(s, e), k == RubyTokenKind.DOC_BLOCK, TextRange.of(s, e)))
                }
                if ((flags and RubyTokenKind.FLAG_MULTILINE) != 0 || k == RubyTokenKind.HEREDOC_END) {
                    sawNewlineSinceLast = true
                }
                tokenIdx++
            } else {
                break
            }
        }
        if (tokenIdx >= tokenCount) sawNewlineSinceLast = true
    }

    private fun isTrivia(kind: Int): Boolean =
        kind == RubyTokenKind.LINE_COMMENT || kind == RubyTokenKind.DOC_BLOCK ||
            kind == RubyTokenKind.HEREDOC_BODY || kind == RubyTokenKind.HEREDOC_END

    private fun currentStart(): Int = if (tokenIdx < tokenCount) tokenStarts[tokenIdx] else doc.length
    private fun currentRange(): TextRange = if (tokenIdx < tokenCount) TextRange.of(tokenStarts[tokenIdx], tokenEnds[tokenIdx]) else TextRange.of(doc.length, doc.length)
    private fun prevEnd(): Int = if (lastNonCommentIdx >= 0) tokenEnds[lastNonCommentIdx] else 0
    private fun sliceCurrent(): String = text.substring(tokenStarts[tokenIdx], tokenEnds[tokenIdx])
    private fun internCurrent(): String = interner.intern(text, tokenStarts[tokenIdx], tokenEnds[tokenIdx])

    private fun unquoteRuby(raw: String): String =
        if (raw.length >= 2 && ((raw.startsWith("'") && raw.endsWith("'")) || (raw.startsWith("\"") && raw.endsWith("\"")))) {
            raw.substring(1, raw.length - 1)
        } else {
            raw
        }

    private fun checkBudget() {
        val check = options.budgetCheck ?: return
        if ((++ops and 0xFF) == 0) check.invoke()
    }
}

internal data class ParsedRubyOutput(
    val program: AstProgram,
    val syntaxTree: SyntaxTree?,
    val diagnostics: List<AstDiagnostic>
)
