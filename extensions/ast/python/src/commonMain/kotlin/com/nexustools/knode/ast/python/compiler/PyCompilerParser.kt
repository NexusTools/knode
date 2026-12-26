package com.nexustools.knode.ast.python.compiler

import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstDiagnostic
import com.nexustools.knode.ast.model.AstDiagnosticSeverity
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.python.PythonTokenKind
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange

/**
 * Full recursive-descent + Pratt parser for Python 3.13 consuming [PythonLexer]'s [TokenBuffer].
 */
class PyCompilerParser(
    private val doc: SourceDocument,
    private val tokens: TokenBuffer,
    private val options: AstParseOptions = AstParseOptions(),
    initialDiagnostics: List<AstDiagnostic> = emptyList()
) {
    private val text: String = doc.text
    private val diagnostics: MutableList<AstDiagnostic> = initialDiagnostics.toMutableList()
    private val tokenCount: Int = tokens.size
    private var pos: Int = 0

    init {
        skipTrivia()
    }

    fun parseProgram(): PyProgram {
        val stmts = mutableListOf<PyStmt>()
        while (!isAtEnd()) {
            skipNewlinesAndSemicolons()
            if (isAtEnd()) break
            if (peekKind() == PythonTokenKind.DEDENT) {
                advance()
                continue
            }
            val startPos = pos
            stmts.add(parseStatement())
            if (pos == startPos && !isAtEnd()) {
                advance()
            }
        }
        val range = if (text.isEmpty()) TextRange.EMPTY else TextRange.of(0, text.length)
        return PyProgram(stmts, range, diagnostics.toList())
    }

    private fun parseStatement(): PyStmt {
        val decorators = mutableListOf<PyDecorator>()
        while (peekKind() == PythonTokenKind.AT) {
            decorators.add(parseDecorator())
        }
        val k = peekKind()
        val kw = peekText()
        return when {
            k == PythonTokenKind.KEYWORD && kw == "def" -> parseFuncDef(decorators, isAsync = false)
            k == PythonTokenKind.KEYWORD && kw == "async" -> {
                val nextKw = peekText(1)
                when (nextKw) {
                    "def" -> {
                        advance()
                        parseFuncDef(decorators, isAsync = true)
                    }
                    "for" -> parseFor(isAsync = true)
                    "with" -> parseWith(isAsync = true)
                    else -> parseSimpleStatement()
                }
            }
            k == PythonTokenKind.KEYWORD && kw == "class" -> parseClassDef(decorators)
            k == PythonTokenKind.CONTROL_KEYWORD && kw == "if" -> parseIf()
            k == PythonTokenKind.CONTROL_KEYWORD && kw == "while" -> parseWhile()
            k == PythonTokenKind.CONTROL_KEYWORD && kw == "for" -> parseFor(isAsync = false)
            k == PythonTokenKind.CONTROL_KEYWORD && kw == "with" -> parseWith(isAsync = false)
            k == PythonTokenKind.CONTROL_KEYWORD && kw == "try" -> parseTry()
            (k == PythonTokenKind.SOFT_KEYWORD || k == PythonTokenKind.IDENTIFIER) && kw == "match" && !isAssignmentLookahead() ->
                parseMatch()
            else -> {
                if (decorators.isNotEmpty()) {
                    addDiagnostic("Expected def or class after decorator", currentRange())
                }
                parseSimpleStatement()
            }
        }
    }

    private fun isAssignmentLookahead(): Boolean {
        val nextKind = peekKind(1)
        val nextText = peekText(1)
        return nextKind == PythonTokenKind.ASSIGN ||
            nextKind == PythonTokenKind.COMMA ||
            nextKind == PythonTokenKind.NEWLINE ||
            nextKind == PythonTokenKind.SEMICOLON ||
            nextKind == PythonTokenKind.EOF ||
            nextKind == PythonTokenKind.COLON ||
            (nextKind == PythonTokenKind.OPERATOR && nextText in AUG_ASSIGN_OPS)
    }

    private fun parseDecorator(): PyDecorator {
        val start = currentStart()
        expectKind(PythonTokenKind.AT, "@")
        val expr = parseExpression()
        consumeNewlineOrSemicolon()
        return PyDecorator(expr, TextRange.of(start, expr.range.end))
    }

    private fun parseTypeParams(): List<PyStmt.TypeParam> {
        if (peekKind() != PythonTokenKind.LBRACKET) return emptyList()
        advance()
        val params = mutableListOf<PyStmt.TypeParam>()
        while (!isAtEnd() && peekKind() != PythonTokenKind.RBRACKET) {
            val start = currentStart()
            var isStar = false
            var isDoubleStar = false
            if (peekKind() == PythonTokenKind.STAR) {
                isStar = true
                advance()
            } else if (peekKind() == PythonTokenKind.DOUBLE_STAR) {
                isDoubleStar = true
                advance()
            }
            val name = expectIdentifier("type parameter name")
            var bound: PyExpr? = null
            if (peekKind() == PythonTokenKind.COLON) {
                advance()
                bound = parseExpression()
            }
            var defaultVal: PyExpr? = null
            if (peekKind() == PythonTokenKind.ASSIGN) {
                advance()
                defaultVal = parseExpression()
            }
            params.add(
                PyStmt.TypeParam(
                    name = name,
                    bound = bound,
                    defaultValue = defaultVal,
                    isParamSpec = isDoubleStar,
                    isTypeVarTuple = isStar,
                    range = TextRange.of(start, previousEnd())
                )
            )
            if (peekKind() == PythonTokenKind.COMMA) {
                advance()
            } else {
                break
            }
        }
        expectKind(PythonTokenKind.RBRACKET, "]")
        return params
    }

    private fun parseFuncDef(decorators: List<PyDecorator>, isAsync: Boolean): PyStmt {
        val start = decorators.firstOrNull()?.range?.start ?: currentStart()
        expectKeyword("def")
        val nameTokenIdx = pos
        val name = expectIdentifier("function name")
        val nameRange = if (nameTokenIdx < tokenCount) tokens.rangeAt(nameTokenIdx) else currentRange()
        val typeParams = parseTypeParams()
        val params = parseParamList()
        var returns: PyExpr? = null
        if (peekKind() == PythonTokenKind.ARROW) {
            advance()
            returns = parseExpression()
        }
        expectKind(PythonTokenKind.COLON, ":")
        val body = parseSuite()
        val range = TextRange.of(start, body.lastOrNull()?.range?.end ?: previousEnd())
        return if (isAsync) {
            PyStmt.AsyncFuncDef(name, nameRange, params, body, decorators, returns, typeParams, range)
        } else {
            PyStmt.FuncDef(name, nameRange, params, body, decorators, returns, typeParams, range)
        }
    }

    private fun parseClassDef(decorators: List<PyDecorator>): PyStmt.ClassDef {
        val start = decorators.firstOrNull()?.range?.start ?: currentStart()
        expectKeyword("class")
        val nameTokenIdx = pos
        val name = expectIdentifier("class name")
        val nameRange = if (nameTokenIdx < tokenCount) tokens.rangeAt(nameTokenIdx) else currentRange()
        val typeParams = parseTypeParams()
        val bases = mutableListOf<PyExpr>()
        val keywords = mutableListOf<PyExpr.KeywordArg>()
        if (peekKind() == PythonTokenKind.LPAREN) {
            val (args, kws) = parseArgList()
            bases.addAll(args)
            keywords.addAll(kws)
        }
        expectKind(PythonTokenKind.COLON, ":")
        val body = parseSuite()
        val range = TextRange.of(start, body.lastOrNull()?.range?.end ?: previousEnd())
        return PyStmt.ClassDef(name, nameRange, bases, keywords, body, decorators, typeParams, range)
    }

    private fun parseParamList(): List<PyParam> {
        expectKind(PythonTokenKind.LPAREN, "(")
        val params = mutableListOf<PyParam>()
        var kwOnly = false
        while (!isAtEnd() && peekKind() != PythonTokenKind.RPAREN) {
            if (peekKind() == PythonTokenKind.OPERATOR && peekText() == "/") {
                advance()
                for (i in params.indices) {
                    params[i] = params[i].copy(isPosOnly = true)
                }
                if (peekKind() == PythonTokenKind.COMMA) advance()
                continue
            }
            if (peekKind() == PythonTokenKind.STAR && (peekKind(1) == PythonTokenKind.COMMA || peekKind(1) == PythonTokenKind.RPAREN)) {
                advance()
                kwOnly = true
                if (peekKind() == PythonTokenKind.COMMA) advance()
                continue
            }
            val start = currentStart()
            var isVarArg = false
            var isKwArg = false
            if (peekKind() == PythonTokenKind.DOUBLE_STAR) {
                isKwArg = true
                advance()
            } else if (peekKind() == PythonTokenKind.STAR) {
                isVarArg = true
                kwOnly = true
                advance()
            }
            val name = expectIdentifier("parameter name")
            var annotation: PyExpr? = null
            if (peekKind() == PythonTokenKind.COLON) {
                advance()
                annotation = parseExpression()
            }
            var defaultVal: PyExpr? = null
            if (peekKind() == PythonTokenKind.ASSIGN) {
                advance()
                defaultVal = parseExpression()
            }
            params.add(
                PyParam(
                    name = name,
                    range = TextRange.of(start, previousEnd()),
                    annotation = annotation,
                    defaultValue = defaultVal,
                    isVarArg = isVarArg,
                    isKwArg = isKwArg,
                    isKwOnly = kwOnly && !isVarArg && !isKwArg
                )
            )
            if (peekKind() == PythonTokenKind.COMMA) {
                advance()
            } else {
                break
            }
        }
        expectKind(PythonTokenKind.RPAREN, ")")
        return params
    }

    private fun parseSuite(): List<PyStmt> {
        if (peekKind() == PythonTokenKind.NEWLINE) {
            while (peekKind() == PythonTokenKind.NEWLINE) advance()
            if (peekKind() != PythonTokenKind.INDENT) {
                addDiagnostic("Expected indented block", currentRange())
                return emptyList()
            }
            advance()
            val body = mutableListOf<PyStmt>()
            while (!isAtEnd() && peekKind() != PythonTokenKind.DEDENT) {
                skipNewlinesAndSemicolons()
                if (isAtEnd() || peekKind() == PythonTokenKind.DEDENT) break
                val startPos = pos
                body.add(parseStatement())
                if (pos == startPos && !isAtEnd()) advance()
            }
            if (peekKind() == PythonTokenKind.DEDENT) advance()
            return body
        }
        val body = mutableListOf<PyStmt>()
        while (!isAtEnd() && peekKind() != PythonTokenKind.NEWLINE && peekKind() != PythonTokenKind.EOF) {
            val startPos = pos
            body.add(parseSimpleStatement())
            if (peekKind() == PythonTokenKind.SEMICOLON) {
                advance()
            } else {
                break
            }
            if (pos == startPos && !isAtEnd()) advance()
        }
        if (peekKind() == PythonTokenKind.NEWLINE) advance()
        return body
    }

    private fun parseIf(): PyStmt.If {
        val start = currentStart()
        advance() // if or elif
        val test = parseExpression()
        expectKind(PythonTokenKind.COLON, ":")
        val body = parseSuite()
        val orElse = mutableListOf<PyStmt>()
        skipNewlines()
        if (peekKind() == PythonTokenKind.CONTROL_KEYWORD && peekText() == "elif") {
            orElse.add(parseIf())
        } else if (peekKind() == PythonTokenKind.CONTROL_KEYWORD && peekText() == "else") {
            advance()
            expectKind(PythonTokenKind.COLON, ":")
            orElse.addAll(parseSuite())
        }
        val end = orElse.lastOrNull()?.range?.end ?: body.lastOrNull()?.range?.end ?: previousEnd()
        return PyStmt.If(test, body, orElse, TextRange.of(start, end))
    }

    private fun parseWhile(): PyStmt.While {
        val start = currentStart()
        advance() // while
        val test = parseExpression()
        expectKind(PythonTokenKind.COLON, ":")
        val body = parseSuite()
        val orElse = parseOptionalElse()
        val end = orElse.lastOrNull()?.range?.end ?: body.lastOrNull()?.range?.end ?: previousEnd()
        return PyStmt.While(test, body, orElse, TextRange.of(start, end))
    }

    private fun parseFor(isAsync: Boolean): PyStmt {
        val start = currentStart()
        if (isAsync) advance() // async
        advance() // for
        val target = parseStarTargets()
        expectKeyword("in")
        val iter = parseTupleOrExpr()
        expectKind(PythonTokenKind.COLON, ":")
        val body = parseSuite()
        val orElse = parseOptionalElse()
        val end = orElse.lastOrNull()?.range?.end ?: body.lastOrNull()?.range?.end ?: previousEnd()
        val range = TextRange.of(start, end)
        return if (isAsync) {
            PyStmt.AsyncFor(target, iter, body, orElse, range)
        } else {
            PyStmt.For(target, iter, body, orElse, range)
        }
    }

    private fun parseWith(isAsync: Boolean): PyStmt {
        val start = currentStart()
        if (isAsync) advance() // async
        advance() // with
        val items = mutableListOf<PyStmt.WithItem>()
        while (!isAtEnd()) {
            val ctx = parseExpression()
            var optionalVars: PyExpr? = null
            if (isKeywordText("as")) {
                advance()
                optionalVars = parseStarTargets()
            }
            items.add(PyStmt.WithItem(ctx, optionalVars))
            if (peekKind() == PythonTokenKind.COMMA) {
                advance()
            } else {
                break
            }
        }
        expectKind(PythonTokenKind.COLON, ":")
        val body = parseSuite()
        val range = TextRange.of(start, body.lastOrNull()?.range?.end ?: previousEnd())
        return if (isAsync) {
            PyStmt.AsyncWith(items, body, range)
        } else {
            PyStmt.With(items, body, range)
        }
    }

    private fun parseTry(): PyStmt.Try {
        val start = currentStart()
        advance() // try
        expectKind(PythonTokenKind.COLON, ":")
        val body = parseSuite()
        val handlers = mutableListOf<PyStmt.ExceptHandler>()
        while (!isAtEnd()) {
            skipNewlines()
            if (peekKind() != PythonTokenKind.CONTROL_KEYWORD || peekText() != "except") break
            val hStart = currentStart()
            advance()
            var isStar = false
            if (peekKind() == PythonTokenKind.STAR) {
                isStar = true
                advance()
            }
            var typeExpr: PyExpr? = null
            var name: String? = null
            if (peekKind() != PythonTokenKind.COLON) {
                typeExpr = parseExpression()
                if (isKeywordText("as")) {
                    advance()
                    name = expectIdentifier("exception name")
                }
            }
            expectKind(PythonTokenKind.COLON, ":")
            val hBody = parseSuite()
            handlers.add(
                PyStmt.ExceptHandler(
                    type = typeExpr,
                    name = name,
                    isStar = isStar,
                    body = hBody,
                    range = TextRange.of(hStart, hBody.lastOrNull()?.range?.end ?: previousEnd())
                )
            )
        }
        val orElse = parseOptionalElse()
        var finalBody = emptyList<PyStmt>()
        skipNewlines()
        if (peekKind() == PythonTokenKind.CONTROL_KEYWORD && peekText() == "finally") {
            advance()
            expectKind(PythonTokenKind.COLON, ":")
            finalBody = parseSuite()
        }
        val end = finalBody.lastOrNull()?.range?.end
            ?: orElse.lastOrNull()?.range?.end
            ?: handlers.lastOrNull()?.range?.end
            ?: body.lastOrNull()?.range?.end
            ?: previousEnd()
        return PyStmt.Try(body, handlers, orElse, finalBody, TextRange.of(start, end))
    }

    private fun parseMatch(): PyStmt.Match {
        val start = currentStart()
        advance() // match
        val subject = parseTupleOrExpr()
        expectKind(PythonTokenKind.COLON, ":")
        val cases = mutableListOf<PyStmt.MatchCase>()
        if (peekKind() == PythonTokenKind.NEWLINE) {
            while (peekKind() == PythonTokenKind.NEWLINE) advance()
            if (peekKind() == PythonTokenKind.INDENT) {
                advance()
                while (!isAtEnd() && peekKind() != PythonTokenKind.DEDENT) {
                    skipNewlines()
                    if (isAtEnd() || peekKind() == PythonTokenKind.DEDENT) break
                    if (peekText() != "case") {
                        addDiagnostic("Expected 'case' in match statement", currentRange())
                        advance()
                        continue
                    }
                    val cStart = currentStart()
                    advance()
                    val pattern = parsePattern()
                    var guard: PyExpr? = null
                    if (isKeywordText("if")) {
                        advance()
                        guard = parseExpression()
                    }
                    expectKind(PythonTokenKind.COLON, ":")
                    val cBody = parseSuite()
                    cases.add(
                        PyStmt.MatchCase(
                            pattern = pattern,
                            guard = guard,
                            body = cBody,
                            range = TextRange.of(cStart, cBody.lastOrNull()?.range?.end ?: previousEnd())
                        )
                    )
                }
                if (peekKind() == PythonTokenKind.DEDENT) advance()
            }
        }
        val end = cases.lastOrNull()?.range?.end ?: previousEnd()
        return PyStmt.Match(subject, cases, TextRange.of(start, end))
    }

    private fun parseOptionalElse(): List<PyStmt> {
        skipNewlines()
        if (peekKind() == PythonTokenKind.CONTROL_KEYWORD && peekText() == "else") {
            advance()
            expectKind(PythonTokenKind.COLON, ":")
            return parseSuite()
        }
        return emptyList()
    }

    private fun parseSimpleStatement(): PyStmt {
        val start = currentStart()
        val k = peekKind()
        val kw = peekText()
        val stmt = when {
            k == PythonTokenKind.CONTROL_KEYWORD && kw == "return" -> {
                advance()
                val value = if (isStmtEnd()) null else parseTupleOrExpr()
                PyStmt.Return(value, TextRange.of(start, previousEnd()))
            }
            k == PythonTokenKind.CONTROL_KEYWORD && kw == "pass" -> {
                advance()
                PyStmt.Pass(TextRange.of(start, previousEnd()))
            }
            k == PythonTokenKind.CONTROL_KEYWORD && kw == "break" -> {
                advance()
                PyStmt.Break(TextRange.of(start, previousEnd()))
            }
            k == PythonTokenKind.CONTROL_KEYWORD && kw == "continue" -> {
                advance()
                PyStmt.Continue(TextRange.of(start, previousEnd()))
            }
            k == PythonTokenKind.CONTROL_KEYWORD && kw == "raise" -> {
                advance()
                val exc = if (isStmtEnd()) null else parseExpression()
                var cause: PyExpr? = null
                if (exc != null && isKeywordText("from")) {
                    advance()
                    cause = parseExpression()
                }
                PyStmt.Raise(exc, cause, TextRange.of(start, previousEnd()))
            }
            k == PythonTokenKind.CONTROL_KEYWORD && kw == "del" -> {
                advance()
                val targets = mutableListOf(parseExpression())
                while (peekKind() == PythonTokenKind.COMMA) {
                    advance()
                    if (isStmtEnd()) break
                    targets.add(parseExpression())
                }
                PyStmt.Delete(targets, TextRange.of(start, previousEnd()))
            }
            k == PythonTokenKind.CONTROL_KEYWORD && kw == "assert" -> {
                advance()
                val test = parseExpression()
                val msg = if (peekKind() == PythonTokenKind.COMMA) {
                    advance()
                    parseExpression()
                } else null
                PyStmt.Assert(test, msg, TextRange.of(start, previousEnd()))
            }
            k == PythonTokenKind.KEYWORD && kw == "import" -> parseImport()
            k == PythonTokenKind.CONTROL_KEYWORD && kw == "from" -> parseImportFrom()
            k == PythonTokenKind.KEYWORD && kw == "global" -> {
                advance()
                val names = parseIdentifierList()
                PyStmt.Global(names, TextRange.of(start, previousEnd()))
            }
            k == PythonTokenKind.KEYWORD && kw == "nonlocal" -> {
                advance()
                val names = parseIdentifierList()
                PyStmt.Nonlocal(names, TextRange.of(start, previousEnd()))
            }
            (k == PythonTokenKind.SOFT_KEYWORD || k == PythonTokenKind.IDENTIFIER) && kw == "type" &&
                peekKind(1) == PythonTokenKind.IDENTIFIER -> parseTypeAlias()
            else -> parseExprOrAssignStmt()
        }
        consumeNewlineOrSemicolon()
        return stmt
    }

    private fun parseTypeAlias(): PyStmt.TypeAlias {
        val start = currentStart()
        advance() // type
        val nameIdx = pos
        val name = expectIdentifier("type alias name")
        val nameRange = if (nameIdx < tokenCount) tokens.rangeAt(nameIdx) else currentRange()
        val typeParams = parseTypeParams()
        expectKind(PythonTokenKind.ASSIGN, "=")
        val value = parseExpression()
        return PyStmt.TypeAlias(name, nameRange, typeParams, value, TextRange.of(start, value.range.end))
    }

    private fun parseImport(): PyStmt.Import {
        val start = currentStart()
        advance() // import
        val aliases = mutableListOf<PyStmt.ImportAlias>()
        while (!isAtEnd()) {
            val aStart = currentStart()
            val name = parseDottedName()
            var asName: String? = null
            if (isKeywordText("as")) {
                advance()
                asName = expectIdentifier("alias name")
            }
            aliases.add(PyStmt.ImportAlias(name, asName, TextRange.of(aStart, previousEnd())))
            if (peekKind() == PythonTokenKind.COMMA) advance() else break
        }
        return PyStmt.Import(aliases, TextRange.of(start, previousEnd()))
    }

    private fun parseImportFrom(): PyStmt.ImportFrom {
        val start = currentStart()
        advance() // from
        var level = 0
        while (peekKind() == PythonTokenKind.DOT || peekKind() == PythonTokenKind.ELLIPSIS) {
            level += if (peekKind() == PythonTokenKind.ELLIPSIS) 3 else 1
            advance()
        }
        val module = if (peekKind() == PythonTokenKind.IDENTIFIER) parseDottedName() else null
        expectKeyword("import")
        val aliases = mutableListOf<PyStmt.ImportAlias>()
        if (peekKind() == PythonTokenKind.STAR) {
            val sStart = currentStart()
            advance()
            aliases.add(PyStmt.ImportAlias("*", null, TextRange.of(sStart, previousEnd())))
        } else {
            val hasParen = if (peekKind() == PythonTokenKind.LPAREN) {
                advance()
                true
            } else false
            while (!isAtEnd() && (!hasParen || peekKind() != PythonTokenKind.RPAREN)) {
                if (isStmtEnd() && !hasParen) break
                val aStart = currentStart()
                val name = expectIdentifier("imported name")
                var asName: String? = null
                if (isKeywordText("as")) {
                    advance()
                    asName = expectIdentifier("alias name")
                }
                aliases.add(PyStmt.ImportAlias(name, asName, TextRange.of(aStart, previousEnd())))
                if (peekKind() == PythonTokenKind.COMMA) advance() else break
            }
            if (hasParen) expectKind(PythonTokenKind.RPAREN, ")")
        }
        return PyStmt.ImportFrom(level, module, aliases, TextRange.of(start, previousEnd()))
    }

    private fun parseExprOrAssignStmt(): PyStmt {
        val start = currentStart()
        val expr = parseTupleOrExpr()
        if (peekKind() == PythonTokenKind.COLON) {
            advance()
            val annotation = parseExpression()
            val value = if (peekKind() == PythonTokenKind.ASSIGN) {
                advance()
                parseTupleOrExpr()
            } else null
            return PyStmt.AnnAssign(expr, annotation, value, TextRange.of(start, previousEnd()))
        }
        if (peekKind() == PythonTokenKind.OPERATOR && peekText() in AUG_ASSIGN_OPS) {
            val op = peekText()
            advance()
            val value = parseTupleOrExpr()
            return PyStmt.AugAssign(expr, op, value, TextRange.of(start, value.range.end))
        }
        if (peekKind() == PythonTokenKind.ASSIGN) {
            val targets = mutableListOf(expr)
            while (peekKind() == PythonTokenKind.ASSIGN) {
                advance()
                val next = parseTupleOrExpr()
                targets.add(next)
            }
            val value = targets.removeAt(targets.lastIndex)
            return PyStmt.Assign(targets, value, TextRange.of(start, value.range.end))
        }
        return PyStmt.ExprStmt(expr, expr.range)
    }

    // ---- Patterns ----

    private fun parsePattern(): PyPattern = parseAsPattern()

    private fun parseAsPattern(): PyPattern {
        val p = parseOrPattern()
        if (isKeywordText("as")) {
            advance()
            val name = expectIdentifier("pattern capture name")
            return PyPattern.MatchAs(p, name, TextRange.of(p.range.start, previousEnd()))
        }
        return p
    }

    private fun parseOrPattern(): PyPattern {
        val first = parseClosedPattern()
        if (peekKind() == PythonTokenKind.OPERATOR && peekText() == "|") {
            val patterns = mutableListOf(first)
            while (peekKind() == PythonTokenKind.OPERATOR && peekText() == "|") {
                advance()
                patterns.add(parseClosedPattern())
            }
            return PyPattern.MatchOr(patterns, TextRange.of(first.range.start, patterns.last().range.end))
        }
        return first
    }

    private fun parseClosedPattern(): PyPattern {
        val start = currentStart()
        val k = peekKind()
        val txt = peekText()
        return when {
            (k == PythonTokenKind.IDENTIFIER || k == PythonTokenKind.SOFT_KEYWORD) && txt == "_" -> {
                advance()
                PyPattern.MatchAs(null, null, TextRange.of(start, previousEnd()))
            }
            k == PythonTokenKind.KEYWORD && (txt == "True" || txt == "False" || txt == "None") -> {
                advance()
                PyPattern.MatchSingleton(txt, TextRange.of(start, previousEnd()))
            }
            k == PythonTokenKind.STAR -> {
                advance()
                val name = if (peekKind() == PythonTokenKind.IDENTIFIER) {
                    val id = peekText()
                    advance()
                    if (id == "_") null else id
                } else null
                PyPattern.MatchStar(name, TextRange.of(start, previousEnd()))
            }
            k == PythonTokenKind.LBRACKET || k == PythonTokenKind.LPAREN -> {
                val closeKind = if (k == PythonTokenKind.LBRACKET) PythonTokenKind.RBRACKET else PythonTokenKind.RPAREN
                advance()
                val elts = mutableListOf<PyPattern>()
                while (!isAtEnd() && peekKind() != closeKind) {
                    elts.add(parsePattern())
                    if (peekKind() == PythonTokenKind.COMMA) advance() else break
                }
                expectKind(closeKind, if (closeKind == PythonTokenKind.RBRACKET) "]" else ")")
                PyPattern.MatchSequence(elts, TextRange.of(start, previousEnd()))
            }
            k == PythonTokenKind.LBRACE -> {
                advance()
                val keys = mutableListOf<PyExpr>()
                val patterns = mutableListOf<PyPattern>()
                var rest: String? = null
                while (!isAtEnd() && peekKind() != PythonTokenKind.RBRACE) {
                    if (peekKind() == PythonTokenKind.DOUBLE_STAR) {
                        advance()
                        rest = expectIdentifier("mapping rest name")
                    } else {
                        val key = parseExpression()
                        expectKind(PythonTokenKind.COLON, ":")
                        val pat = parsePattern()
                        keys.add(key)
                        patterns.add(pat)
                    }
                    if (peekKind() == PythonTokenKind.COMMA) advance() else break
                }
                expectKind(PythonTokenKind.RBRACE, "}")
                PyPattern.MatchMapping(keys, patterns, rest, TextRange.of(start, previousEnd()))
            }
            k == PythonTokenKind.NUMBER || k == PythonTokenKind.STRING -> {
                val expr = parseAtom()
                PyPattern.MatchValue(expr, expr.range)
            }
            k == PythonTokenKind.IDENTIFIER -> {
                var expr: PyExpr = PyExpr.Name(txt, currentRange())
                advance()
                while (peekKind() == PythonTokenKind.DOT) {
                    advance()
                    val attr = expectIdentifier("attribute name")
                    expr = PyExpr.Attribute(expr, attr, TextRange.of(start, previousEnd()))
                }
                if (peekKind() == PythonTokenKind.LPAREN) {
                    advance()
                    val positional = mutableListOf<PyPattern>()
                    val kwdAttrs = mutableListOf<String>()
                    val kwdPatterns = mutableListOf<PyPattern>()
                    while (!isAtEnd() && peekKind() != PythonTokenKind.RPAREN) {
                        if (peekKind() == PythonTokenKind.IDENTIFIER && peekKind(1) == PythonTokenKind.ASSIGN) {
                            val kw = peekText()
                            advance()
                            advance()
                            kwdAttrs.add(kw)
                            kwdPatterns.add(parsePattern())
                        } else {
                            positional.add(parsePattern())
                        }
                        if (peekKind() == PythonTokenKind.COMMA) advance() else break
                    }
                    expectKind(PythonTokenKind.RPAREN, ")")
                    PyPattern.MatchClass(expr, positional, kwdAttrs, kwdPatterns, TextRange.of(start, previousEnd()))
                } else if (expr is PyExpr.Name) {
                    PyPattern.MatchAs(null, expr.id, expr.range)
                } else {
                    PyPattern.MatchValue(expr, expr.range)
                }
            }
            else -> {
                val expr = parseAtom()
                PyPattern.MatchValue(expr, expr.range)
            }
        }
    }

    // ---- Expressions (Pratt + recursive descent) ----

    private fun parseTupleOrExpr(): PyExpr {
        val first = parseExpression()
        if (peekKind() != PythonTokenKind.COMMA) return first
        val elts = mutableListOf(first)
        while (peekKind() == PythonTokenKind.COMMA) {
            advance()
            if (isStmtEnd() || peekKind() == PythonTokenKind.ASSIGN || peekKind() == PythonTokenKind.COLON ||
                peekKind() == PythonTokenKind.RPAREN || peekKind() == PythonTokenKind.RBRACKET ||
                peekKind() == PythonTokenKind.RBRACE
            ) {
                break
            }
            elts.add(parseExpression())
        }
        return PyExpr.TupleExpr(elts, TextRange.of(first.range.start, elts.last().range.end))
    }

    private fun parseStarTargets(): PyExpr {
        val first = parseBinary(0)
        if (peekKind() != PythonTokenKind.COMMA) return first
        val elts = mutableListOf(first)
        while (peekKind() == PythonTokenKind.COMMA) {
            advance()
            if (isStmtEnd() || peekKind() == PythonTokenKind.ASSIGN || peekKind() == PythonTokenKind.COLON ||
                isKeywordText("in") || peekKind() == PythonTokenKind.RPAREN ||
                peekKind() == PythonTokenKind.RBRACKET || peekKind() == PythonTokenKind.RBRACE
            ) {
                break
            }
            elts.add(parseBinary(0))
        }
        return PyExpr.TupleExpr(elts, TextRange.of(first.range.start, elts.last().range.end))
    }

    private fun parseExpression(): PyExpr {
        if (peekKind() == PythonTokenKind.KEYWORD && peekText() == "lambda") {
            return parseLambda()
        }
        if (isKeywordText("yield")) {
            return parseYield()
        }
        val expr = parseNamedExpr()
        if (isKeywordText("if")) {
            advance()
            val test = parseBoolOr()
            expectKeyword("else")
            val orElse = parseExpression()
            return PyExpr.IfExp(expr, test, orElse, TextRange.of(expr.range.start, orElse.range.end))
        }
        return expr
    }

    private fun parseNamedExpr(): PyExpr {
        val expr = parseBoolOr()
        if (peekKind() == PythonTokenKind.WALRUS && expr is PyExpr.Name) {
            advance()
            val value = parseExpression()
            return PyExpr.NamedExpr(expr, value, TextRange.of(expr.range.start, value.range.end))
        }
        return expr
    }

    private fun parseBoolOr(): PyExpr {
        val first = parseBoolAnd()
        if (isKeywordText("or")) {
            val values = mutableListOf(first)
            while (isKeywordText("or")) {
                advance()
                values.add(parseBoolAnd())
            }
            return PyExpr.BoolOp("or", values, TextRange.of(first.range.start, values.last().range.end))
        }
        return first
    }

    private fun parseBoolAnd(): PyExpr {
        val first = parseBoolNot()
        if (isKeywordText("and")) {
            val values = mutableListOf(first)
            while (isKeywordText("and")) {
                advance()
                values.add(parseBoolNot())
            }
            return PyExpr.BoolOp("and", values, TextRange.of(first.range.start, values.last().range.end))
        }
        return first
    }

    private fun parseBoolNot(): PyExpr {
        if (isKeywordText("not")) {
            val start = currentStart()
            advance()
            val operand = parseBoolNot()
            return PyExpr.UnaryOp("not", operand, TextRange.of(start, operand.range.end))
        }
        return parseCompare()
    }

    private fun parseCompare(): PyExpr {
        val left = parseBinary(0)
        val ops = mutableListOf<PyExpr.CompareOp>()
        while (!isAtEnd()) {
            val op = matchCompareOp() ?: break
            val right = parseBinary(0)
            ops.add(PyExpr.CompareOp(op, right))
        }
        if (ops.isEmpty()) return left
        return PyExpr.Compare(left, ops, TextRange.of(left.range.start, ops.last().comparator.range.end))
    }

    private fun matchCompareOp(): String? {
        val k = peekKind()
        val txt = peekText()
        if (k == PythonTokenKind.OPERATOR && txt in COMPARE_OPS) {
            advance()
            return txt
        }
        if (isKeywordText("in")) {
            advance()
            return "in"
        }
        if (isKeywordText("is")) {
            advance()
            return if (isKeywordText("not")) {
                advance()
                "is not"
            } else "is"
        }
        if (isKeywordText("not") && peekText(1) == "in") {
            advance()
            advance()
            return "not in"
        }
        return null
    }

    private fun parseBinary(minPrec: Int): PyExpr {
        var left = parseUnary()
        while (!isAtEnd()) {
            val op = peekBinaryOp() ?: break
            val prec = binaryPrecedence(op)
            if (prec < minPrec) break
            advance()
            val nextMinPrec = if (op == "**") prec else prec + 1
            val right = parseBinary(nextMinPrec)
            left = PyExpr.BinOp(left, op, right, TextRange.of(left.range.start, right.range.end))
        }
        return left
    }

    private fun parseUnary(): PyExpr {
        val k = peekKind()
        val txt = peekText()
        if ((k == PythonTokenKind.OPERATOR && (txt == "+" || txt == "-" || txt == "~"))) {
            val start = currentStart()
            advance()
            val operand = parseUnary()
            return PyExpr.UnaryOp(txt, operand, TextRange.of(start, operand.range.end))
        }
        if (k == PythonTokenKind.STAR) {
            val start = currentStart()
            advance()
            val value = parseUnary()
            return PyExpr.Starred(value, TextRange.of(start, value.range.end))
        }
        if (k == PythonTokenKind.KEYWORD && txt == "await") {
            val start = currentStart()
            advance()
            val value = parseUnary()
            return PyExpr.Await(value, TextRange.of(start, value.range.end))
        }
        return parsePostfix()
    }

    private fun parsePostfix(): PyExpr {
        var expr = parseAtom()
        while (!isAtEnd()) {
            when (peekKind()) {
                PythonTokenKind.LPAREN -> {
                    val (args, kws) = parseArgList()
                    expr = PyExpr.Call(expr, args, kws, TextRange.of(expr.range.start, previousEnd()))
                }
                PythonTokenKind.DOT -> {
                    advance()
                    val attr = expectIdentifier("attribute name")
                    expr = PyExpr.Attribute(expr, attr, TextRange.of(expr.range.start, previousEnd()))
                }
                PythonTokenKind.LBRACKET -> {
                    advance()
                    val slice = parseSliceExpr()
                    expectKind(PythonTokenKind.RBRACKET, "]")
                    expr = PyExpr.Subscript(expr, slice, TextRange.of(expr.range.start, previousEnd()))
                }
                else -> break
            }
        }
        return expr
    }

    private fun parseSliceExpr(): PyExpr {
        val start = currentStart()
        val lower = if (peekKind() == PythonTokenKind.COLON) null else parseExpression()
        if (peekKind() != PythonTokenKind.COLON) {
            return lower ?: PyExpr.Slice(null, null, null, TextRange.of(start, previousEnd()))
        }
        advance()
        val upper = if (peekKind() == PythonTokenKind.COLON || peekKind() == PythonTokenKind.RBRACKET) null else parseExpression()
        val step = if (peekKind() == PythonTokenKind.COLON) {
            advance()
            if (peekKind() == PythonTokenKind.RBRACKET) null else parseExpression()
        } else null
        return PyExpr.Slice(lower, upper, step, TextRange.of(start, previousEnd()))
    }

    private fun parseArgList(): Pair<List<PyExpr>, List<PyExpr.KeywordArg>> {
        expectKind(PythonTokenKind.LPAREN, "(")
        val args = mutableListOf<PyExpr>()
        val kws = mutableListOf<PyExpr.KeywordArg>()
        while (!isAtEnd() && peekKind() != PythonTokenKind.RPAREN) {
            val aStart = currentStart()
            if (peekKind() == PythonTokenKind.DOUBLE_STAR) {
                advance()
                val valExpr = parseExpression()
                kws.add(PyExpr.KeywordArg(null, valExpr, TextRange.of(aStart, valExpr.range.end)))
            } else if (peekKind() == PythonTokenKind.IDENTIFIER && peekKind(1) == PythonTokenKind.ASSIGN) {
                val name = peekText()
                advance()
                advance()
                val valExpr = parseExpression()
                kws.add(PyExpr.KeywordArg(name, valExpr, TextRange.of(aStart, valExpr.range.end)))
            } else {
                val first = parseExpression()
                if (isKeywordText("for") || (isKeywordText("async") && peekText(1) == "for")) {
                    val gens = parseComprehensions()
                    args.add(PyExpr.GeneratorExp(first, gens, TextRange.of(first.range.start, previousEnd())))
                } else {
                    args.add(first)
                }
            }
            if (peekKind() == PythonTokenKind.COMMA) advance() else break
        }
        expectKind(PythonTokenKind.RPAREN, ")")
        return args to kws
    }

    private fun parseLambda(): PyExpr.Lambda {
        val start = currentStart()
        advance() // lambda
        val params = mutableListOf<PyParam>()
        while (!isAtEnd() && peekKind() != PythonTokenKind.COLON) {
            val pStart = currentStart()
            val name = expectIdentifier("lambda parameter")
            var defaultVal: PyExpr? = null
            if (peekKind() == PythonTokenKind.ASSIGN) {
                advance()
                defaultVal = parseExpression()
            }
            params.add(PyParam(name, TextRange.of(pStart, previousEnd()), defaultValue = defaultVal))
            if (peekKind() == PythonTokenKind.COMMA) advance() else break
        }
        expectKind(PythonTokenKind.COLON, ":")
        val body = parseExpression()
        return PyExpr.Lambda(params, body, TextRange.of(start, body.range.end))
    }

    private fun parseYield(): PyExpr {
        val start = currentStart()
        advance() // yield
        if (isKeywordText("from")) {
            advance()
            val value = parseExpression()
            return PyExpr.YieldFrom(value, TextRange.of(start, value.range.end))
        }
        val value = if (isStmtEnd() || peekKind() == PythonTokenKind.RPAREN) null else parseTupleOrExpr()
        return PyExpr.Yield(value, TextRange.of(start, value?.range?.end ?: previousEnd()))
    }

    private fun parseAtom(): PyExpr {
        val start = currentStart()
        val k = peekKind()
        val txt = peekText()
        return when (k) {
            PythonTokenKind.IDENTIFIER -> {
                advance()
                PyExpr.Name(txt, TextRange.of(start, previousEnd()))
            }
            PythonTokenKind.NUMBER -> {
                advance()
                PyExpr.Constant(txt, PyExpr.ConstantKind.NUMBER, TextRange.of(start, previousEnd()))
            }
            PythonTokenKind.STRING -> {
                val flags = tokens.flagsAt(pos)
                advance()
                val kind = if ((flags and PythonTokenKind.FLAG_BYTES_STRING) != 0) {
                    PyExpr.ConstantKind.BYTES
                } else {
                    PyExpr.ConstantKind.STRING
                }
                PyExpr.Constant(txt, kind, TextRange.of(start, previousEnd()))
            }
            PythonTokenKind.FSTRING_START -> parseFString()
            PythonTokenKind.ELLIPSIS -> {
                advance()
                PyExpr.Constant("...", PyExpr.ConstantKind.ELLIPSIS, TextRange.of(start, previousEnd()))
            }
            PythonTokenKind.KEYWORD -> when (txt) {
                "True", "False" -> {
                    advance()
                    PyExpr.Constant(txt, PyExpr.ConstantKind.BOOL, TextRange.of(start, previousEnd()))
                }
                "None" -> {
                    advance()
                    PyExpr.Constant(txt, PyExpr.ConstantKind.NONE, TextRange.of(start, previousEnd()))
                }
                else -> {
                    addDiagnostic("Unexpected keyword '$txt' in expression", currentRange())
                    advance()
                    PyExpr.Name(txt, TextRange.of(start, previousEnd()))
                }
            }
            PythonTokenKind.LPAREN -> {
                advance()
                if (peekKind() == PythonTokenKind.RPAREN) {
                    advance()
                    return PyExpr.TupleExpr(emptyList(), TextRange.of(start, previousEnd()))
                }
                val first = parseExpression()
                if (isKeywordText("for") || (isKeywordText("async") && peekText(1) == "for")) {
                    val gens = parseComprehensions()
                    expectKind(PythonTokenKind.RPAREN, ")")
                    return PyExpr.GeneratorExp(first, gens, TextRange.of(start, previousEnd()))
                }
                if (peekKind() == PythonTokenKind.COMMA) {
                    val elts = mutableListOf(first)
                    while (peekKind() == PythonTokenKind.COMMA) {
                        advance()
                        if (peekKind() == PythonTokenKind.RPAREN) break
                        elts.add(parseExpression())
                    }
                    expectKind(PythonTokenKind.RPAREN, ")")
                    return PyExpr.TupleExpr(elts, TextRange.of(start, previousEnd()))
                }
                expectKind(PythonTokenKind.RPAREN, ")")
                first
            }
            PythonTokenKind.LBRACKET -> {
                advance()
                if (peekKind() == PythonTokenKind.RBRACKET) {
                    advance()
                    return PyExpr.ListExpr(emptyList(), TextRange.of(start, previousEnd()))
                }
                val first = parseExpression()
                if (isKeywordText("for") || (isKeywordText("async") && peekText(1) == "for")) {
                    val gens = parseComprehensions()
                    expectKind(PythonTokenKind.RBRACKET, "]")
                    return PyExpr.ListComp(first, gens, TextRange.of(start, previousEnd()))
                }
                val elts = mutableListOf(first)
                while (peekKind() == PythonTokenKind.COMMA) {
                    advance()
                    if (peekKind() == PythonTokenKind.RBRACKET) break
                    elts.add(parseExpression())
                }
                expectKind(PythonTokenKind.RBRACKET, "]")
                PyExpr.ListExpr(elts, TextRange.of(start, previousEnd()))
            }
            PythonTokenKind.LBRACE -> {
                advance()
                if (peekKind() == PythonTokenKind.RBRACE) {
                    advance()
                    return PyExpr.Dict(emptyList(), TextRange.of(start, previousEnd()))
                }
                if (peekKind() == PythonTokenKind.DOUBLE_STAR) {
                    val entries = mutableListOf<PyExpr.DictEntry>()
                    while (!isAtEnd() && peekKind() != PythonTokenKind.RBRACE) {
                        if (peekKind() == PythonTokenKind.DOUBLE_STAR) {
                            advance()
                            entries.add(PyExpr.DictEntry(null, parseExpression()))
                        } else {
                            val key = parseExpression()
                            expectKind(PythonTokenKind.COLON, ":")
                            entries.add(PyExpr.DictEntry(key, parseExpression()))
                        }
                        if (peekKind() == PythonTokenKind.COMMA) advance() else break
                    }
                    expectKind(PythonTokenKind.RBRACE, "}")
                    return PyExpr.Dict(entries, TextRange.of(start, previousEnd()))
                }
                val first = parseExpression()
                if (peekKind() == PythonTokenKind.COLON) {
                    advance()
                    val firstVal = parseExpression()
                    if (isKeywordText("for") || (isKeywordText("async") && peekText(1) == "for")) {
                        val gens = parseComprehensions()
                        expectKind(PythonTokenKind.RBRACE, "}")
                        return PyExpr.DictComp(first, firstVal, gens, TextRange.of(start, previousEnd()))
                    }
                    val entries = mutableListOf(PyExpr.DictEntry(first, firstVal))
                    while (peekKind() == PythonTokenKind.COMMA) {
                        advance()
                        if (peekKind() == PythonTokenKind.RBRACE) break
                        if (peekKind() == PythonTokenKind.DOUBLE_STAR) {
                            advance()
                            entries.add(PyExpr.DictEntry(null, parseExpression()))
                        } else {
                            val key = parseExpression()
                            expectKind(PythonTokenKind.COLON, ":")
                            entries.add(PyExpr.DictEntry(key, parseExpression()))
                        }
                    }
                    expectKind(PythonTokenKind.RBRACE, "}")
                    PyExpr.Dict(entries, TextRange.of(start, previousEnd()))
                } else if (isKeywordText("for") || (isKeywordText("async") && peekText(1) == "for")) {
                    val gens = parseComprehensions()
                    expectKind(PythonTokenKind.RBRACE, "}")
                    PyExpr.SetComp(first, gens, TextRange.of(start, previousEnd()))
                } else {
                    val elts = mutableListOf(first)
                    while (peekKind() == PythonTokenKind.COMMA) {
                        advance()
                        if (peekKind() == PythonTokenKind.RBRACE) break
                        elts.add(parseExpression())
                    }
                    expectKind(PythonTokenKind.RBRACE, "}")
                    PyExpr.Set(elts, TextRange.of(start, previousEnd()))
                }
            }
            else -> {
                addDiagnostic("Unexpected token '$txt' in expression", currentRange())
                if (!isAtEnd()) advance()
                PyExpr.Constant("", PyExpr.ConstantKind.NONE, TextRange.of(start, previousEnd()))
            }
        }
    }

    private fun parseFString(): PyExpr.JoinedStr {
        val start = currentStart()
        advance() // FSTRING_START
        val parts = mutableListOf<PyExpr>()
        while (!isAtEnd() && peekKind() != PythonTokenKind.FSTRING_END) {
            when (peekKind()) {
                PythonTokenKind.STRING -> {
                    val sRange = currentRange()
                    val sText = peekText()
                    advance()
                    parts.add(PyExpr.Constant(sText, PyExpr.ConstantKind.STRING, sRange))
                }
                PythonTokenKind.FSTRING_EXPR_START -> {
                    val eStart = currentStart()
                    advance()
                    val expr = parseExpression()
                    var formatSpec: String? = null
                    while (!isAtEnd() && peekKind() != PythonTokenKind.FSTRING_EXPR_END && peekKind() != PythonTokenKind.FSTRING_END) {
                        if (peekKind() == PythonTokenKind.FSTRING_FORMAT_SPEC) {
                            formatSpec = peekText()
                        }
                        advance()
                    }
                    if (peekKind() == PythonTokenKind.FSTRING_EXPR_END) advance()
                    parts.add(PyExpr.FormattedValue(expr, null, formatSpec, TextRange.of(eStart, previousEnd())))
                }
                else -> advance()
            }
        }
        if (peekKind() == PythonTokenKind.FSTRING_END) advance()
        return PyExpr.JoinedStr(parts, TextRange.of(start, previousEnd()))
    }

    private fun parseComprehensions(): List<PyExpr.Comprehension> {
        val gens = mutableListOf<PyExpr.Comprehension>()
        while (isKeywordText("for") || (isKeywordText("async") && peekText(1) == "for")) {
            val isAsync = if (isKeywordText("async")) {
                advance()
                true
            } else false
            advance() // for
            val target = parseStarTargets()
            expectKeyword("in")
            val iter = parseBoolOr()
            val ifs = mutableListOf<PyExpr>()
            while (isKeywordText("if")) {
                advance()
                ifs.add(parseBoolOr())
            }
            gens.add(PyExpr.Comprehension(target, iter, ifs, isAsync))
        }
        return gens
    }

    // ---- Token helpers ----

    private fun peekBinaryOp(): String? {
        val k = peekKind()
        if (k == PythonTokenKind.STAR) return "*"
        if (k == PythonTokenKind.DOUBLE_STAR) return "**"
        if (k == PythonTokenKind.AT) return "@"
        if (k == PythonTokenKind.OPERATOR && peekText() in BINARY_OPS) return peekText()
        return null
    }

    private fun binaryPrecedence(op: String): Int = when (op) {
        "|" -> 1
        "^" -> 2
        "&" -> 3
        "<<", ">>" -> 4
        "+", "-" -> 5
        "*", "@", "/", "//", "%" -> 6
        "**" -> 7
        else -> -1
    }

    private fun parseDottedName(): String {
        val sb = StringBuilder()
        sb.append(expectIdentifier("identifier"))
        while (peekKind() == PythonTokenKind.DOT) {
            advance()
            sb.append('.')
            sb.append(expectIdentifier("identifier"))
        }
        return sb.toString()
    }

    private fun parseIdentifierList(): List<String> {
        val names = mutableListOf<String>()
        while (!isAtEnd()) {
            names.add(expectIdentifier("identifier"))
            if (peekKind() == PythonTokenKind.COMMA) advance() else break
        }
        return names
    }

    private fun expectIdentifier(what: String): String {
        val k = peekKind()
        if (k == PythonTokenKind.IDENTIFIER || k == PythonTokenKind.SOFT_KEYWORD) {
            val txt = peekText()
            advance()
            return txt
        }
        addDiagnostic("Expected $what, found '${peekText()}'", currentRange())
        return ""
    }

    private fun expectKeyword(keyword: String) {
        if (isKeywordText(keyword)) {
            advance()
            return
        }
        addDiagnostic("Expected '$keyword', found '${peekText()}'", currentRange())
    }

    private fun expectKind(kind: Int, label: String) {
        if (peekKind() == kind) {
            advance()
            return
        }
        addDiagnostic("Expected '$label', found '${peekText()}'", currentRange())
    }

    private fun isKeywordText(keyword: String): Boolean {
        val k = peekKind()
        return (k == PythonTokenKind.KEYWORD || k == PythonTokenKind.CONTROL_KEYWORD || k == PythonTokenKind.SOFT_KEYWORD) &&
            peekText() == keyword
    }

    private fun isStmtEnd(): Boolean {
        val k = peekKind()
        return k == PythonTokenKind.NEWLINE || k == PythonTokenKind.SEMICOLON ||
            k == PythonTokenKind.EOF || k == PythonTokenKind.DEDENT
    }

    private fun consumeNewlineOrSemicolon() {
        while (peekKind() == PythonTokenKind.NEWLINE || peekKind() == PythonTokenKind.SEMICOLON) {
            advance()
        }
    }

    private fun skipNewlines() {
        while (peekKind() == PythonTokenKind.NEWLINE) {
            advance()
        }
    }

    private fun skipNewlinesAndSemicolons() {
        while (peekKind() == PythonTokenKind.NEWLINE || peekKind() == PythonTokenKind.SEMICOLON) {
            advance()
        }
    }

    private fun isAtEnd(): Boolean = pos >= tokenCount || tokens.kindAt(pos) == PythonTokenKind.EOF

    private fun peekKind(offset: Int = 0): Int {
        var idx = pos
        var remaining = offset
        while (idx < tokenCount) {
            val k = tokens.kindAt(idx)
            if (isTrivia(k)) {
                idx++
                continue
            }
            if (remaining == 0) return k
            remaining--
            idx++
        }
        return PythonTokenKind.EOF
    }

    private fun peekText(offset: Int = 0): String {
        var idx = pos
        var remaining = offset
        while (idx < tokenCount) {
            val k = tokens.kindAt(idx)
            if (isTrivia(k)) {
                idx++
                continue
            }
            if (remaining == 0) return tokens.sliceAt(idx, text)
            remaining--
            idx++
        }
        return ""
    }

    private fun advance() {
        if (pos < tokenCount) {
            pos++
        }
        skipTrivia()
    }

    private fun skipTrivia() {
        while (pos < tokenCount && isTrivia(tokens.kindAt(pos))) {
            pos++
        }
    }

    private fun isTrivia(kind: Int): Boolean =
        kind == PythonTokenKind.WHITESPACE ||
            kind == PythonTokenKind.COMMENT ||
            kind == PythonTokenKind.DOC_COMMENT

    private fun currentStart(): Int =
        if (pos < tokenCount) tokens.startAt(pos) else text.length

    private fun previousEnd(): Int =
        if (pos > 0 && pos - 1 < tokenCount) tokens.endAt(pos - 1) else 0

    private fun currentRange(): TextRange =
        if (pos < tokenCount) tokens.rangeAt(pos) else TextRange.of(text.length, text.length)

    private fun addDiagnostic(message: String, range: TextRange) {
        if (diagnostics.size >= options.maxDiagnostics) return
        diagnostics.add(
            AstDiagnostic(
                message = message,
                range = range,
                severity = AstDiagnosticSeverity.ERROR,
                code = "PY_SYNTAX"
            )
        )
    }

    private companion object {
        val BINARY_OPS = setOf("+", "-", "*", "/", "//", "%", "**", "@", "|", "^", "&", "<<", ">>")
        val COMPARE_OPS = setOf("==", "!=", "<", "<=", ">", ">=")
        val AUG_ASSIGN_OPS = setOf("+=", "-=", "*=", "/=", "//=", "%=", "**=", "@=", "|=", "^=", "&=", "<<=", ">>=")
    }
}
