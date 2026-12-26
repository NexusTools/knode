package com.nexustools.knode.ast.javascript.compiler

import com.nexustools.knode.ast.javascript.JavaScriptTokenKind
import com.nexustools.knode.ast.javascript.JsStringDecoder
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange

/**
 * Compiler-grade ES2024+ / TypeScript / JSX recursive-descent + Pratt-precedence parser
 * reading directly from [TokenBuffer] primitive SoA arrays.
 */
class JsCompilerParser(
    private val doc: SourceDocument,
    private val tokens: TokenBuffer,
    private val options: AstParseOptions = AstParseOptions()
) {
    private val src: String = doc.text
    private val isTs: Boolean = (options.dialectFlags and JavaScriptTokenKind.DIALECT_TYPESCRIPT) != 0
    private val isJsx: Boolean = (options.dialectFlags and JavaScriptTokenKind.DIALECT_JSX) != 0
    private val isDts: Boolean = (options.dialectFlags and JavaScriptTokenKind.DIALECT_DTS) != 0
    private val budgetCheck: (() -> Unit)? = options.budgetCheck
    private val tokenCount: Int = tokens.size

    private var pos: Int = 0
    private var strict: Boolean = false
    private var allowIn: Boolean = true
    private var budgetOps: Int = 0

    init {
        skipTrivia()
    }

    fun parseProgram(): JsProgram {
        val start = if (pos < tokenCount) tokens.startAt(pos) else 0
        val stmts = ArrayList<JsStmt>()
        var inPrologue = true
        while (!isEof()) {
            tickBudget()
            val stmt = parseStatement(allowDeclaration = true)
            stmts.add(stmt)
            if (inPrologue) {
                if (stmt is JsStmt.ExpressionStmt && stmt.expression is JsExpr.StringLiteral) {
                    if (stmt.expression.value == "use strict") {
                        strict = true
                    }
                } else {
                    inPrologue = false
                }
            }
        }
        val end = if (stmts.isNotEmpty()) stmts.last().range.end else src.length
        return JsProgram(doc, stmts, strict, TextRange.of(start, end))
    }

    private fun tickBudget() {
        val check = budgetCheck ?: return
        budgetOps++
        if ((budgetOps and 0x3F) == 0) {
            check.invoke()
        }
    }

    private fun skipTrivia() {
        while (pos < tokenCount) {
            val k = tokens.kindAt(pos)
            if (k == JavaScriptTokenKind.COMMENT ||
                k == JavaScriptTokenKind.DOC_COMMENT ||
                k == JavaScriptTokenKind.SHEBANG
            ) {
                pos++
            } else {
                break
            }
        }
    }

    private fun kind(): Int = if (pos < tokenCount) tokens.kindAt(pos) else JavaScriptTokenKind.EOF
    private fun flags(): Int = if (pos < tokenCount) tokens.flagsAt(pos) else 0
    private fun startOffset(): Int = if (pos < tokenCount) tokens.startAt(pos) else src.length
    private fun endOffset(): Int = if (pos < tokenCount) tokens.endAt(pos) else src.length
    private fun prevEndOffset(): Int = if (pos > 0) tokens.endAt((pos - 1).coerceAtMost(tokenCount - 1)) else 0
    private fun isEof(): Boolean = kind() == JavaScriptTokenKind.EOF
    private fun precededByNewline(): Boolean =
        pos < tokenCount && (tokens.flagsAt(pos) and JavaScriptTokenKind.FLAG_PRECEDED_BY_NEWLINE) != 0

    private fun textOf(idx: Int): String =
        if (idx in 0 until tokenCount) src.substring(tokens.startAt(idx), tokens.endAt(idx)) else ""

    private fun currentText(): String = textOf(pos)

    private fun peekKind(offset: Int): Int {
        var i = pos
        var remaining = offset
        while (i < tokenCount) {
            val k = tokens.kindAt(i)
            if (k != JavaScriptTokenKind.COMMENT &&
                k != JavaScriptTokenKind.DOC_COMMENT &&
                k != JavaScriptTokenKind.SHEBANG
            ) {
                if (remaining == 0) return k
                remaining--
            }
            i++
        }
        return JavaScriptTokenKind.EOF
    }

    private fun peekText(offset: Int): String {
        var i = pos
        var remaining = offset
        while (i < tokenCount) {
            val k = tokens.kindAt(i)
            if (k != JavaScriptTokenKind.COMMENT &&
                k != JavaScriptTokenKind.DOC_COMMENT &&
                k != JavaScriptTokenKind.SHEBANG
            ) {
                if (remaining == 0) return textOf(i)
                remaining--
            }
            i++
        }
        return ""
    }

    private fun advance(): Int {
        val prev = pos
        if (pos < tokenCount) pos++
        skipTrivia()
        return prev
    }

    private fun match(k: Int): Boolean {
        if (kind() == k) {
            advance()
            return true
        }
        return false
    }

    private fun expect(k: Int, message: String): Int {
        if (kind() == k) return advance()
        throw parseError(message)
    }

    private fun consumeSemicolon() {
        if (kind() == JavaScriptTokenKind.SEMI) {
            advance()
        }
    }

    private fun parseError(message: String, start: Int = startOffset(), end: Int = endOffset().coerceAtLeast(start)): JsParseException {
        val range = TextRange.of(start.coerceIn(0, src.length), end.coerceIn(start.coerceIn(0, src.length), src.length))
        val span = doc.spanOf(range)
        return JsParseException(message, span, range)
    }

    private fun checkStrictBindingName(name: String, range: TextRange) {
        if (strict && (name == "eval" || name == "arguments")) {
            throw parseError("Binding to '$name' is not allowed in strict mode", range.start, range.end)
        }
    }

    private fun checkStrictBindingPattern(pattern: JsBindingPattern, seen: MutableSet<String>? = null) {
        if (!strict) return
        when (pattern) {
            is JsBindingPattern.Identifier -> {
                checkStrictBindingName(pattern.name, pattern.range)
                if (seen != null && !seen.add(pattern.name)) {
                    throw parseError("Duplicate parameter name '${pattern.name}' not allowed in strict mode", pattern.range.start, pattern.range.end)
                }
            }
            is JsBindingPattern.ArrayPattern -> pattern.elements.forEach { if (it != null) checkStrictBindingPattern(it, seen) }
            is JsBindingPattern.ObjectPattern -> pattern.properties.forEach { checkStrictBindingPattern(it.value, seen) }
            is JsBindingPattern.RestElement -> checkStrictBindingPattern(pattern.argument, seen)
            is JsBindingPattern.AssignmentPattern -> checkStrictBindingPattern(pattern.left, seen)
            is JsBindingPattern.Property -> checkStrictBindingPattern(pattern.value, seen)
        }
    }

    private fun checkStrictParams(params: List<JsParam>) {
        if (!strict) return
        val seen = HashSet<String>()
        for (p in params) {
            checkStrictBindingPattern(p.pattern, seen)
        }
    }

    private fun parseStatement(allowDeclaration: Boolean): JsStmt {
        tickBudget()
        val k = kind()
        if (k == JavaScriptTokenKind.AT) {
            val decorators = parseDecorators()
            if (kind() == JavaScriptTokenKind.KW_ABSTRACT && isTs && peekKind(1) == JavaScriptTokenKind.KW_CLASS) {
                advance()
                return parseClassDecl(decorators, isAbstract = true, isDeclare = false)
            }
            if (kind() == JavaScriptTokenKind.KW_CLASS) {
                return parseClassDecl(decorators, isAbstract = false, isDeclare = false)
            }
        }
        return when (k) {
            JavaScriptTokenKind.SEMI -> {
                val s = startOffset()
                val e = endOffset()
                advance()
                JsStmt.EmptyStmt(TextRange.of(s, e))
            }
            JavaScriptTokenKind.LBRACE -> parseBlockStmt()
            JavaScriptTokenKind.KW_VAR,
            JavaScriptTokenKind.KW_LET,
            JavaScriptTokenKind.KW_CONST -> {
                if (isTs && k == JavaScriptTokenKind.KW_CONST && peekKind(1) == JavaScriptTokenKind.KW_ENUM) {
                    val s = startOffset()
                    advance()
                    parseEnumDecl(s, isConst = true, isDeclare = false)
                } else {
                    parseVariableDecl(isDeclare = false, isAwaitUsing = false)
                }
            }
            JavaScriptTokenKind.KW_USING -> parseVariableDecl(isDeclare = false, isAwaitUsing = false)
            JavaScriptTokenKind.KW_AWAIT -> {
                if (peekKind(1) == JavaScriptTokenKind.KW_USING) {
                    val s = startOffset()
                    advance()
                    parseVariableDecl(isDeclare = false, isAwaitUsing = true, explicitStart = s)
                } else {
                    parseExpressionStmt()
                }
            }
            JavaScriptTokenKind.KW_FUNCTION -> parseFunctionDecl(isAsync = false, isDeclare = false)
            JavaScriptTokenKind.KW_ASYNC -> {
                if (peekKind(1) == JavaScriptTokenKind.KW_FUNCTION) {
                    val s = startOffset()
                    advance()
                    parseFunctionDecl(isAsync = true, isDeclare = false, explicitStart = s)
                } else {
                    parseExpressionStmt()
                }
            }
            JavaScriptTokenKind.KW_CLASS -> parseClassDecl(emptyList(), isAbstract = false, isDeclare = false, requireName = true)
            JavaScriptTokenKind.KW_ABSTRACT -> {
                if (isTs && peekKind(1) == JavaScriptTokenKind.KW_CLASS) {
                    val s = startOffset()
                    advance()
                    parseClassDecl(emptyList(), isAbstract = true, isDeclare = false, explicitStart = s, requireName = true)
                } else {
                    parseExpressionStmt()
                }
            }
            JavaScriptTokenKind.KW_IF -> parseIfStmt()
            JavaScriptTokenKind.KW_SWITCH -> parseSwitchStmt()
            JavaScriptTokenKind.KW_FOR -> parseForStmt()
            JavaScriptTokenKind.KW_WHILE -> parseWhileStmt()
            JavaScriptTokenKind.KW_DO -> parseDoWhileStmt()
            JavaScriptTokenKind.KW_RETURN -> parseReturnStmt()
            JavaScriptTokenKind.KW_THROW -> parseThrowStmt()
            JavaScriptTokenKind.KW_BREAK -> parseBreakStmt()
            JavaScriptTokenKind.KW_CONTINUE -> parseContinueStmt()
            JavaScriptTokenKind.KW_TRY -> parseTryStmt()
            JavaScriptTokenKind.KW_DEBUGGER -> {
                val s = startOffset()
                advance()
                consumeSemicolon()
                JsStmt.DebuggerStmt(TextRange.of(s, prevEndOffset()))
            }
            JavaScriptTokenKind.KW_WITH -> {
                if (strict) throw parseError("'with' statement is not allowed in strict mode")
                val s = startOffset()
                advance()
                expect(JavaScriptTokenKind.LPAREN, "Expected '(' after 'with'")
                val obj = parseExpression()
                expect(JavaScriptTokenKind.RPAREN, "Expected ')' after with expression")
                val body = parseStatement(allowDeclaration = false)
                JsStmt.WithStmt(obj, body, TextRange.of(s, body.range.end))
            }
            JavaScriptTokenKind.KW_IMPORT -> {
                val nk = peekKind(1)
                if (nk == JavaScriptTokenKind.DOT || nk == JavaScriptTokenKind.LPAREN) {
                    parseExpressionStmt()
                } else {
                    parseImportDecl()
                }
            }
            JavaScriptTokenKind.KW_EXPORT -> parseExportDecl()
            JavaScriptTokenKind.KW_INTERFACE -> if (isTs && peekKind(1) != JavaScriptTokenKind.COLON && peekKind(1) != JavaScriptTokenKind.ASSIGN) {
                parseInterfaceDecl(isDeclare = false)
            } else {
                parseExpressionStmt()
            }
            JavaScriptTokenKind.KW_TYPE -> if (isTs && JavaScriptTokenKind.isIdentifierLike(peekKind(1))) {
                parseTypeAliasDecl(isDeclare = false)
            } else {
                parseExpressionStmt()
            }
            JavaScriptTokenKind.KW_ENUM -> if (isTs) {
                parseEnumDecl(startOffset(), isConst = false, isDeclare = false)
            } else {
                parseExpressionStmt()
            }
            JavaScriptTokenKind.KW_NAMESPACE,
            JavaScriptTokenKind.KW_MODULE -> if (isTs) {
                parseNamespaceDecl(isDeclare = false)
            } else {
                parseExpressionStmt()
            }
            JavaScriptTokenKind.KW_DECLARE -> if (isTs) {
                parseDeclareStmt()
            } else {
                parseExpressionStmt()
            }
            else -> {
                if (JavaScriptTokenKind.isIdentifierLike(k) && peekKind(1) == JavaScriptTokenKind.COLON) {
                    val s = startOffset()
                    val label = currentText()
                    advance()
                    advance()
                    val body = parseStatement(allowDeclaration = true)
                    JsStmt.LabeledStmt(label, body, TextRange.of(s, body.range.end))
                } else {
                    parseExpressionStmt()
                }
            }
        }
    }

    private fun parseBlockStmt(): JsStmt.BlockStmt {
        val s = startOffset()
        expect(JavaScriptTokenKind.LBRACE, "Expected '{'")
        val stmts = ArrayList<JsStmt>()
        var inPrologue = true
        val prevStrict = strict
        while (!isEof() && kind() != JavaScriptTokenKind.RBRACE) {
            tickBudget()
            val stmt = parseStatement(allowDeclaration = true)
            stmts.add(stmt)
            if (inPrologue) {
                if (stmt is JsStmt.ExpressionStmt && stmt.expression is JsExpr.StringLiteral && stmt.expression.value == "use strict") {
                    strict = true
                } else {
                    inPrologue = false
                }
            }
        }
        strict = prevStrict
        val e = endOffset()
        expect(JavaScriptTokenKind.RBRACE, "Expected '}'")
        return JsStmt.BlockStmt(stmts, TextRange.of(s, e))
    }

    private fun parseExpressionStmt(): JsStmt.ExpressionStmt {
        val expr = parseExpression()
        consumeSemicolon()
        return JsStmt.ExpressionStmt(expr, TextRange.of(expr.range.start, prevEndOffset().coerceAtLeast(expr.range.end)))
    }

    private fun parseVariableDecl(isDeclare: Boolean, isAwaitUsing: Boolean, explicitStart: Int = startOffset()): JsStmt.VariableDecl {
        val kw = currentText()
        val declKind = if (isAwaitUsing) "await $kw" else kw
        advance()
        val decls = ArrayList<JsStmt.VariableDeclarator>()
        while (true) {
            val dStart = startOffset()
            val id = parseBindingPattern()
            checkStrictBindingPattern(id)
            val definite = isTs && match(JavaScriptTokenKind.BANG)
            val typeAnn = if (isTs && kind() == JavaScriptTokenKind.COLON) parseTypeAnnotation() else null
            val init = if (match(JavaScriptTokenKind.ASSIGN)) parseAssignmentExpr() else null
            val dEnd = init?.range?.end ?: typeAnn?.range?.end ?: id.range.end
            decls.add(JsStmt.VariableDeclarator(id, init, typeAnn, definite, TextRange.of(dStart, dEnd)))
            if (!match(JavaScriptTokenKind.COMMA)) break
        }
        consumeSemicolon()
        return JsStmt.VariableDecl(declKind, decls, isDeclare, TextRange.of(explicitStart, prevEndOffset()))
    }

    private fun parseFunctionDecl(isAsync: Boolean, isDeclare: Boolean, explicitStart: Int = startOffset()): JsStmt.FunctionDecl {
        expect(JavaScriptTokenKind.KW_FUNCTION, "Expected 'function'")
        val isGen = match(JavaScriptTokenKind.STAR)
        val name = if (JavaScriptTokenKind.isIdentifierLike(kind())) {
            val n = currentText()
            val r = TextRange.of(startOffset(), endOffset())
            checkStrictBindingName(n, r)
            advance()
            n
        } else {
            ""
        }
        val typeParams = if (isTs && kind() == JavaScriptTokenKind.LT) scanBalancedAngles() else null
        val params = parseParamList()
        val returnType = if (isTs && kind() == JavaScriptTokenKind.COLON) parseTypeAnnotation(stopBeforeBrace = true) else null
        val prevStrict = strict
        val body = if (kind() == JavaScriptTokenKind.LBRACE) {
            parseFunctionBodyBlock(params)
        } else {
            consumeSemicolon()
            null
        }
        strict = prevStrict
        val end = body?.range?.end ?: prevEndOffset()
        return JsStmt.FunctionDecl(name, params, body, isAsync, isGen, isDeclare || isDts, returnType, typeParams, TextRange.of(explicitStart, end))
    }

    private fun parseFunctionBodyBlock(params: List<JsParam>): JsStmt.BlockStmt {
        val s = startOffset()
        expect(JavaScriptTokenKind.LBRACE, "Expected '{'")
        val stmts = ArrayList<JsStmt>()
        var inPrologue = true
        while (!isEof() && kind() != JavaScriptTokenKind.RBRACE) {
            tickBudget()
            val stmt = parseStatement(allowDeclaration = true)
            stmts.add(stmt)
            if (inPrologue) {
                if (stmt is JsStmt.ExpressionStmt && stmt.expression is JsExpr.StringLiteral && stmt.expression.value == "use strict") {
                    strict = true
                    checkStrictParams(params)
                } else {
                    inPrologue = false
                }
            }
        }
        if (strict) checkStrictParams(params)
        val e = endOffset()
        expect(JavaScriptTokenKind.RBRACE, "Expected '}'")
        return JsStmt.BlockStmt(stmts, TextRange.of(s, e))
    }

    private fun parseParamList(): List<JsParam> {
        expect(JavaScriptTokenKind.LPAREN, "Expected '('")
        val params = ArrayList<JsParam>()
        while (!isEof() && kind() != JavaScriptTokenKind.RPAREN) {
            tickBudget()
            val pStart = startOffset()
            val decorators = if (kind() == JavaScriptTokenKind.AT) parseDecorators() else emptyList()
            var accessibility: String? = null
            var isReadonly = false
            var isOverride = false
            if (isTs) {
                while (true) {
                    when (kind()) {
                        JavaScriptTokenKind.KW_PUBLIC, JavaScriptTokenKind.KW_PRIVATE, JavaScriptTokenKind.KW_PROTECTED -> {
                            accessibility = currentText(); advance()
                        }
                        JavaScriptTokenKind.KW_READONLY -> { isReadonly = true; advance() }
                        JavaScriptTokenKind.KW_OVERRIDE -> { isOverride = true; advance() }
                        else -> break
                    }
                }
            }
            val isRest = match(JavaScriptTokenKind.ELLIPSIS)
            val pattern = parseBindingPattern()
            val isOptional = match(JavaScriptTokenKind.QUESTION)
            val typeAnn = if (isTs && kind() == JavaScriptTokenKind.COLON) parseTypeAnnotation() else null
            val defaultVal = if (match(JavaScriptTokenKind.ASSIGN)) parseAssignmentExpr() else null
            val pEnd = defaultVal?.range?.end ?: typeAnn?.range?.end ?: pattern.range.end
            params.add(JsParam(pattern, defaultVal, isRest, isOptional, typeAnn, accessibility, isReadonly, isOverride, decorators, TextRange.of(pStart, pEnd)))
            if (!match(JavaScriptTokenKind.COMMA)) break
        }
        expect(JavaScriptTokenKind.RPAREN, "Expected ')'")
        return params
    }

    private fun parseDecorators(): List<JsDecorator> {
        val list = ArrayList<JsDecorator>()
        while (kind() == JavaScriptTokenKind.AT) {
            val s = startOffset()
            advance()
            val expr = parseLeftHandSideExpr()
            list.add(JsDecorator(expr, TextRange.of(s, expr.range.end)))
        }
        return list
    }

    private fun parseClassDecl(
        decorators: List<JsDecorator>,
        isAbstract: Boolean,
        isDeclare: Boolean,
        explicitStart: Int = if (decorators.isNotEmpty()) decorators.first().range.start else startOffset(),
        requireName: Boolean = false
    ): JsStmt.ClassDecl {
        expect(JavaScriptTokenKind.KW_CLASS, "Expected 'class'")
        val name = if (JavaScriptTokenKind.isIdentifierLike(kind())) {
            val n = currentText()
            advance()
            n
        } else if (requireName) {
            throw parseError("Class declaration requires a name")
        } else {
            ""
        }
        val typeParams = if (isTs && kind() == JavaScriptTokenKind.LT) scanBalancedAngles() else null
        val superClass = if (match(JavaScriptTokenKind.KW_EXTENDS)) parseLeftHandSideExpr() else null
        val implementsList = ArrayList<String>()
        if (isTs && match(JavaScriptTokenKind.KW_IMPLEMENTS)) {
            while (!isEof() && kind() != JavaScriptTokenKind.LBRACE) {
                val start = startOffset()
                while (!isEof() && kind() != JavaScriptTokenKind.COMMA && kind() != JavaScriptTokenKind.LBRACE) {
                    if (kind() == JavaScriptTokenKind.LT) scanBalancedAngles() else advance()
                }
                implementsList.add(src.substring(start, prevEndOffset()).trim())
                if (!match(JavaScriptTokenKind.COMMA)) break
            }
        }
        val members = parseClassBody()
        return JsStmt.ClassDecl(name, superClass, implementsList, typeParams, members, isAbstract, isDeclare || isDts, decorators, TextRange.of(explicitStart, prevEndOffset()))
    }

    private fun parseClassBody(): List<JsClassMember> {
        expect(JavaScriptTokenKind.LBRACE, "Expected '{' for class body")
        val members = ArrayList<JsClassMember>()
        while (!isEof() && kind() != JavaScriptTokenKind.RBRACE) {
            tickBudget()
            if (match(JavaScriptTokenKind.SEMI)) continue
            val mStart = startOffset()
            val decorators = if (kind() == JavaScriptTokenKind.AT) parseDecorators() else emptyList()
            if (kind() == JavaScriptTokenKind.KW_STATIC && peekKind(1) == JavaScriptTokenKind.LBRACE) {
                advance()
                val blk = parseBlockStmt()
                members.add(JsClassMember.StaticBlock(blk.statements, TextRange.of(mStart, blk.range.end)))
                continue
            }
            var accessibility: String? = null
            var isStatic = false
            var isReadonly = false
            var isAbstract = false
            var isOverride = false
            var isAccessor = false
            var isAsync = false
            var methodKind = "method"
            while (true) {
                when (kind()) {
                    JavaScriptTokenKind.KW_PUBLIC, JavaScriptTokenKind.KW_PRIVATE, JavaScriptTokenKind.KW_PROTECTED -> {
                        accessibility = currentText(); advance()
                    }
                    JavaScriptTokenKind.KW_STATIC -> { isStatic = true; advance() }
                    JavaScriptTokenKind.KW_READONLY -> { isReadonly = true; advance() }
                    JavaScriptTokenKind.KW_ABSTRACT -> { isAbstract = true; advance() }
                    JavaScriptTokenKind.KW_OVERRIDE -> { isOverride = true; advance() }
                    JavaScriptTokenKind.KW_ACCESSOR -> { isAccessor = true; advance() }
                    JavaScriptTokenKind.KW_ASYNC -> { isAsync = true; advance() }
                    JavaScriptTokenKind.KW_DECLARE -> if (isTs &&
                        peekKind(1) != JavaScriptTokenKind.COLON &&
                        peekKind(1) != JavaScriptTokenKind.ASSIGN &&
                        peekKind(1) != JavaScriptTokenKind.SEMI &&
                        peekKind(1) != JavaScriptTokenKind.LPAREN
                    ) {
                        advance()
                    } else break
                    else -> break
                }
            }
            if ((kind() == JavaScriptTokenKind.KW_GET || kind() == JavaScriptTokenKind.KW_SET) &&
                peekKind(1) != JavaScriptTokenKind.LPAREN &&
                peekKind(1) != JavaScriptTokenKind.ASSIGN &&
                peekKind(1) != JavaScriptTokenKind.SEMI
            ) {
                methodKind = currentText()
                advance()
            }
            val isGen = match(JavaScriptTokenKind.STAR)
            val isPrivate = kind() == JavaScriptTokenKind.PRIVATE_IDENT
            var computed = false
            val key: String = if (kind() == JavaScriptTokenKind.LBRACKET) {
                computed = true
                val ks = startOffset()
                scanBalanced('[', ']', JavaScriptTokenKind.LBRACKET, JavaScriptTokenKind.RBRACKET)
                src.substring(ks, prevEndOffset())
            } else {
                val n = currentText()
                if (n == "constructor") methodKind = "constructor"
                advance()
                n
            }
            val isOptional = match(JavaScriptTokenKind.QUESTION)
            val definite = isTs && match(JavaScriptTokenKind.BANG)
            val typeParams = if (isTs && kind() == JavaScriptTokenKind.LT) scanBalancedAngles() else null
            if (kind() == JavaScriptTokenKind.LPAREN) {
                val params = parseParamList()
                val retType = if (isTs && kind() == JavaScriptTokenKind.COLON) parseTypeAnnotation(stopBeforeBrace = true) else null
                val body = if (kind() == JavaScriptTokenKind.LBRACE) parseFunctionBodyBlock(params) else { consumeSemicolon(); null }
                members.add(
                    JsClassMember.Method(
                        key, computed, methodKind, params, body, retType, typeParams,
                        isStatic, isAsync, isGen, isAbstract, isOverride, accessibility, decorators,
                        TextRange.of(mStart, prevEndOffset())
                    )
                )
            } else {
                val typeAnn = if (isTs && kind() == JavaScriptTokenKind.COLON) parseTypeAnnotation() else null
                val init = if (match(JavaScriptTokenKind.ASSIGN)) parseAssignmentExpr() else null
                consumeSemicolon()
                members.add(
                    JsClassMember.Field(
                        key, computed, isPrivate, init, typeAnn, isStatic, isReadonly, isAbstract,
                        isOverride, isAccessor, isOptional, definite, accessibility, decorators,
                        TextRange.of(mStart, prevEndOffset())
                    )
                )
            }
        }
        expect(JavaScriptTokenKind.RBRACE, "Expected '}' after class body")
        return members
    }

    private fun parseIfStmt(): JsStmt.IfStmt {
        val s = startOffset()
        advance()
        expect(JavaScriptTokenKind.LPAREN, "Expected '(' after 'if'")
        val test = parseExpression()
        expect(JavaScriptTokenKind.RPAREN, "Expected ')' after if condition")
        val consequent = parseStatement(allowDeclaration = false)
        val alternate = if (match(JavaScriptTokenKind.KW_ELSE)) parseStatement(allowDeclaration = false) else null
        return JsStmt.IfStmt(test, consequent, alternate, TextRange.of(s, (alternate ?: consequent).range.end))
    }

    private fun parseSwitchStmt(): JsStmt.SwitchStmt {
        val s = startOffset()
        advance()
        expect(JavaScriptTokenKind.LPAREN, "Expected '(' after 'switch'")
        val disc = parseExpression()
        expect(JavaScriptTokenKind.RPAREN, "Expected ')' after switch expression")
        expect(JavaScriptTokenKind.LBRACE, "Expected '{' for switch body")
        val cases = ArrayList<JsSwitchCase>()
        while (!isEof() && kind() != JavaScriptTokenKind.RBRACE) {
            tickBudget()
            val cStart = startOffset()
            val test = if (match(JavaScriptTokenKind.KW_CASE)) {
                parseExpression()
            } else if (match(JavaScriptTokenKind.KW_DEFAULT)) {
                null
            } else {
                throw parseError("Expected 'case' or 'default' in switch statement")
            }
            expect(JavaScriptTokenKind.COLON, "Expected ':' after case/default")
            val body = ArrayList<JsStmt>()
            while (!isEof() && kind() != JavaScriptTokenKind.KW_CASE && kind() != JavaScriptTokenKind.KW_DEFAULT && kind() != JavaScriptTokenKind.RBRACE) {
                body.add(parseStatement(allowDeclaration = true))
            }
            cases.add(JsSwitchCase(test, body, TextRange.of(cStart, prevEndOffset())))
        }
        val e = endOffset()
        expect(JavaScriptTokenKind.RBRACE, "Expected '}' after switch body")
        return JsStmt.SwitchStmt(disc, cases, TextRange.of(s, e))
    }

    private fun parseForStmt(): JsStmt {
        val s = startOffset()
        advance()
        val isAwait = match(JavaScriptTokenKind.KW_AWAIT)
        expect(JavaScriptTokenKind.LPAREN, "Expected '(' after 'for'")
        if (kind() == JavaScriptTokenKind.SEMI) {
            advance()
            val test = if (kind() != JavaScriptTokenKind.SEMI) parseExpression() else null
            expect(JavaScriptTokenKind.SEMI, "Expected ';'")
            val update = if (kind() != JavaScriptTokenKind.RPAREN) parseExpression() else null
            expect(JavaScriptTokenKind.RPAREN, "Expected ')'")
            val body = parseStatement(allowDeclaration = false)
            return JsStmt.ForStmt(null, test, update, body, TextRange.of(s, body.range.end))
        }
        val init: JsCompilerNode = if (kind() == JavaScriptTokenKind.KW_VAR ||
            kind() == JavaScriptTokenKind.KW_LET ||
            kind() == JavaScriptTokenKind.KW_CONST ||
            kind() == JavaScriptTokenKind.KW_USING
        ) {
            val vStart = startOffset()
            val declKind = currentText()
            advance()
            val id = parseBindingPattern()
            checkStrictBindingPattern(id)
            val typeAnn = if (isTs && kind() == JavaScriptTokenKind.COLON) parseTypeAnnotation() else null
            if (kind() == JavaScriptTokenKind.KW_IN || kind() == JavaScriptTokenKind.KW_OF) {
                val isOf = kind() == JavaScriptTokenKind.KW_OF
                advance()
                val left = JsStmt.VariableDecl(declKind, listOf(JsStmt.VariableDeclarator(id, null, typeAnn, range = TextRange.of(vStart, prevEndOffset()))), range = TextRange.of(vStart, prevEndOffset()))
                val right = parseExpression()
                expect(JavaScriptTokenKind.RPAREN, "Expected ')'")
                val body = parseStatement(allowDeclaration = false)
                return if (isOf) JsStmt.ForOfStmt(left, right, body, isAwait, TextRange.of(s, body.range.end))
                else JsStmt.ForInStmt(left, right, body, TextRange.of(s, body.range.end))
            }
            val initExpr = if (match(JavaScriptTokenKind.ASSIGN)) parseAssignmentExpr() else null
            val decls = mutableListOf(JsStmt.VariableDeclarator(id, initExpr, typeAnn, range = TextRange.of(vStart, prevEndOffset())))
            while (match(JavaScriptTokenKind.COMMA)) {
                val dStart = startOffset()
                val nid = parseBindingPattern()
                val nt = if (isTs && kind() == JavaScriptTokenKind.COLON) parseTypeAnnotation() else null
                val ni = if (match(JavaScriptTokenKind.ASSIGN)) parseAssignmentExpr() else null
                decls.add(JsStmt.VariableDeclarator(nid, ni, nt, range = TextRange.of(dStart, prevEndOffset())))
            }
            JsStmt.VariableDecl(declKind, decls, range = TextRange.of(vStart, prevEndOffset()))
        } else {
            val prevAllowIn = allowIn
            allowIn = false
            val expr = try {
                parseExpression()
            } finally {
                allowIn = prevAllowIn
            }
            if (match(JavaScriptTokenKind.KW_IN)) {
                val right = parseExpression()
                expect(JavaScriptTokenKind.RPAREN, "Expected ')'")
                val body = parseStatement(allowDeclaration = false)
                return JsStmt.ForInStmt(expr, right, body, TextRange.of(s, body.range.end))
            }
            if (match(JavaScriptTokenKind.KW_OF)) {
                val right = parseExpression()
                expect(JavaScriptTokenKind.RPAREN, "Expected ')'")
                val body = parseStatement(allowDeclaration = false)
                return JsStmt.ForOfStmt(expr, right, body, isAwait, TextRange.of(s, body.range.end))
            }
            expr
        }
        expect(JavaScriptTokenKind.SEMI, "Expected ';'")
        val test = if (kind() != JavaScriptTokenKind.SEMI) parseExpression() else null
        expect(JavaScriptTokenKind.SEMI, "Expected ';'")
        val update = if (kind() != JavaScriptTokenKind.RPAREN) parseExpression() else null
        expect(JavaScriptTokenKind.RPAREN, "Expected ')'")
        val body = parseStatement(allowDeclaration = false)
        return JsStmt.ForStmt(init, test, update, body, TextRange.of(s, body.range.end))
    }

    private fun parseWhileStmt(): JsStmt.WhileStmt {
        val s = startOffset()
        advance()
        expect(JavaScriptTokenKind.LPAREN, "Expected '(' after 'while'")
        val test = parseExpression()
        expect(JavaScriptTokenKind.RPAREN, "Expected ')' after while condition")
        val body = parseStatement(allowDeclaration = false)
        return JsStmt.WhileStmt(test, body, TextRange.of(s, body.range.end))
    }

    private fun parseDoWhileStmt(): JsStmt.DoWhileStmt {
        val s = startOffset()
        advance()
        val body = parseStatement(allowDeclaration = false)
        expect(JavaScriptTokenKind.KW_WHILE, "Expected 'while' after do body")
        expect(JavaScriptTokenKind.LPAREN, "Expected '('")
        val test = parseExpression()
        expect(JavaScriptTokenKind.RPAREN, "Expected ')'")
        consumeSemicolon()
        return JsStmt.DoWhileStmt(body, test, TextRange.of(s, prevEndOffset()))
    }

    private fun parseReturnStmt(): JsStmt.ReturnStmt {
        val s = startOffset()
        advance()
        val arg = if (!isEof() && kind() != JavaScriptTokenKind.SEMI && kind() != JavaScriptTokenKind.RBRACE && !precededByNewline()) {
            parseExpression()
        } else {
            null
        }
        consumeSemicolon()
        return JsStmt.ReturnStmt(arg, TextRange.of(s, prevEndOffset()))
    }

    private fun parseThrowStmt(): JsStmt.ThrowStmt {
        val s = startOffset()
        advance()
        val arg = parseExpression()
        consumeSemicolon()
        return JsStmt.ThrowStmt(arg, TextRange.of(s, prevEndOffset()))
    }

    private fun parseBreakStmt(): JsStmt.BreakStmt {
        val s = startOffset()
        advance()
        val label = if (!precededByNewline() && JavaScriptTokenKind.isIdentifierLike(kind())) {
            val l = currentText(); advance(); l
        } else null
        consumeSemicolon()
        return JsStmt.BreakStmt(label, TextRange.of(s, prevEndOffset()))
    }

    private fun parseContinueStmt(): JsStmt.ContinueStmt {
        val s = startOffset()
        advance()
        val label = if (!precededByNewline() && JavaScriptTokenKind.isIdentifierLike(kind())) {
            val l = currentText(); advance(); l
        } else null
        consumeSemicolon()
        return JsStmt.ContinueStmt(label, TextRange.of(s, prevEndOffset()))
    }

    private fun parseTryStmt(): JsStmt.TryStmt {
        val s = startOffset()
        advance()
        val block = parseBlockStmt()
        val handler = if (match(JavaScriptTokenKind.KW_CATCH)) {
            val cStart = prevEndOffset()
            val param = if (match(JavaScriptTokenKind.LPAREN)) {
                val p = parseBindingPattern()
                checkStrictBindingPattern(p)
                if (isTs && kind() == JavaScriptTokenKind.COLON) parseTypeAnnotation()
                expect(JavaScriptTokenKind.RPAREN, "Expected ')' after catch parameter")
                p
            } else null
            val body = parseBlockStmt()
            JsCatchClause(param, body, TextRange.of(cStart, body.range.end))
        } else null
        val finalizer = if (match(JavaScriptTokenKind.KW_FINALLY)) parseBlockStmt() else null
        return JsStmt.TryStmt(block, handler, finalizer, TextRange.of(s, (finalizer ?: handler ?: block).range.end))
    }

    private fun parseImportDecl(): JsStmt.ImportDecl {
        val s = startOffset()
        advance()
        if (kind() == JavaScriptTokenKind.STRING) {
            val srcStr = JsStringDecoder.decodeStringLiteral(currentText())
            advance()
            consumeSemicolon()
            return JsStmt.ImportDecl(emptyList(), srcStr, isTypeOnly = false, isRequireAlias = false, range = TextRange.of(s, prevEndOffset()))
        }
        val isTypeOnly = isTs && kind() == JavaScriptTokenKind.KW_TYPE && peekKind(1) != JavaScriptTokenKind.KW_FROM && peekKind(1) != JavaScriptTokenKind.COMMA
        if (isTypeOnly) advance()
        val specs = ArrayList<JsImportSpecifier>()
        if (isTs && JavaScriptTokenKind.isIdentifierLike(kind()) && peekKind(1) == JavaScriptTokenKind.ASSIGN) {
            val local = currentText()
            val ls = startOffset()
            val le = endOffset()
            advance() // ident
            advance() // =
            val reqSource = if (currentText() == "require") {
                advance()
                expect(JavaScriptTokenKind.LPAREN, "Expected '('")
                val str = JsStringDecoder.decodeStringLiteral(currentText())
                advance()
                expect(JavaScriptTokenKind.RPAREN, "Expected ')'")
                str
            } else {
                val sb = StringBuilder(currentText())
                advance()
                while (match(JavaScriptTokenKind.DOT)) {
                    sb.append('.').append(currentText())
                    advance()
                }
                sb.toString()
            }
            specs.add(JsImportSpecifier.Default(local, TextRange.of(ls, le)))
            consumeSemicolon()
            return JsStmt.ImportDecl(specs, reqSource, isTypeOnly, isRequireAlias = true, range = TextRange.of(s, prevEndOffset()))
        }
        if (JavaScriptTokenKind.isIdentifierLike(kind())) {
            val ls = startOffset()
            val local = currentText()
            advance()
            specs.add(JsImportSpecifier.Default(local, TextRange.of(ls, prevEndOffset())))
            match(JavaScriptTokenKind.COMMA)
        }
        if (match(JavaScriptTokenKind.STAR)) {
            val nsStart = prevEndOffset()
            expect(JavaScriptTokenKind.KW_AS, "Expected 'as' after '*'")
            val local = currentText()
            advance()
            specs.add(JsImportSpecifier.Namespace(local, TextRange.of(nsStart, prevEndOffset())))
        } else if (match(JavaScriptTokenKind.LBRACE)) {
            while (!isEof() && kind() != JavaScriptTokenKind.RBRACE) {
                val spStart = startOffset()
                val spType = (kind() == JavaScriptTokenKind.KW_TYPE || (kind() == JavaScriptTokenKind.IDENT && currentText() == "type")) &&
                    JavaScriptTokenKind.isIdentifierLike(peekKind(1)) &&
                    peekKind(1) != JavaScriptTokenKind.KW_AS
                if (spType) advance()
                val imported = currentText()
                advance()
                val local = if (match(JavaScriptTokenKind.KW_AS)) {
                    val l = currentText(); advance(); l
                } else imported
                specs.add(JsImportSpecifier.Named(imported, local, spType, TextRange.of(spStart, prevEndOffset())))
                if (!match(JavaScriptTokenKind.COMMA)) break
            }
            expect(JavaScriptTokenKind.RBRACE, "Expected '}'")
        }
        val source = if (match(JavaScriptTokenKind.KW_FROM)) {
            if (kind() != JavaScriptTokenKind.STRING) {
                throw parseError("Expected module specifier string after 'from'")
            }
            val str = JsStringDecoder.decodeStringLiteral(currentText())
            advance()
            str
        } else {
            throw parseError("Expected 'from' in import declaration")
        }
        consumeSemicolon()
        return JsStmt.ImportDecl(specs, source, isTypeOnly, isRequireAlias = false, range = TextRange.of(s, prevEndOffset()))
    }

    private fun parseExportDecl(): JsStmt.ExportDecl {
        val s = startOffset()
        advance()
        if (isTs && match(JavaScriptTokenKind.ASSIGN)) {
            val expr = parseAssignmentExpr()
            consumeSemicolon()
            return JsStmt.ExportDecl(isExportEquals = true, assignmentExpr = expr, range = TextRange.of(s, prevEndOffset()))
        }
        if (match(JavaScriptTokenKind.KW_DEFAULT)) {
            val decl = when (kind()) {
                JavaScriptTokenKind.KW_FUNCTION -> parseFunctionDecl(isAsync = false, isDeclare = false)
                JavaScriptTokenKind.KW_CLASS -> parseClassDecl(emptyList(), isAbstract = false, isDeclare = false)
                JavaScriptTokenKind.KW_ASYNC -> if (peekKind(1) == JavaScriptTokenKind.KW_FUNCTION) {
                    val fs = startOffset(); advance(); parseFunctionDecl(isAsync = true, isDeclare = false, explicitStart = fs)
                } else null
                else -> null
            }
            if (decl != null) {
                return JsStmt.ExportDecl(declaration = decl, isDefault = true, range = TextRange.of(s, decl.range.end))
            }
            val expr = parseAssignmentExpr()
            consumeSemicolon()
            return JsStmt.ExportDecl(isDefault = true, assignmentExpr = expr, range = TextRange.of(s, prevEndOffset()))
        }
        val isTypeOnly = isTs && kind() == JavaScriptTokenKind.KW_TYPE && (peekKind(1) == JavaScriptTokenKind.LBRACE || peekKind(1) == JavaScriptTokenKind.STAR)
        if (isTypeOnly) advance()
        if (match(JavaScriptTokenKind.STAR)) {
            val ns = if (match(JavaScriptTokenKind.KW_AS)) {
                val n = currentText(); advance(); n
            } else null
            val source = if (match(JavaScriptTokenKind.KW_FROM)) {
                val str = JsStringDecoder.decodeStringLiteral(currentText()); advance(); str
            } else null
            consumeSemicolon()
            return JsStmt.ExportDecl(source = source, exportedNamespace = ns, isAll = true, isTypeOnly = isTypeOnly, range = TextRange.of(s, prevEndOffset()))
        }
        if (match(JavaScriptTokenKind.LBRACE)) {
            val specs = ArrayList<JsExportSpecifier>()
            while (!isEof() && kind() != JavaScriptTokenKind.RBRACE) {
                val spStart = startOffset()
                val spType = (kind() == JavaScriptTokenKind.KW_TYPE || (kind() == JavaScriptTokenKind.IDENT && currentText() == "type")) &&
                    JavaScriptTokenKind.isIdentifierLike(peekKind(1)) &&
                    peekKind(1) != JavaScriptTokenKind.KW_AS
                if (spType) advance()
                val local = currentText(); advance()
                val exported = if (match(JavaScriptTokenKind.KW_AS)) {
                    val e = currentText(); advance(); e
                } else local
                specs.add(JsExportSpecifier(local, exported, spType, TextRange.of(spStart, prevEndOffset())))
                if (!match(JavaScriptTokenKind.COMMA)) break
            }
            expect(JavaScriptTokenKind.RBRACE, "Expected '}'")
            val source = if (match(JavaScriptTokenKind.KW_FROM)) {
                val str = JsStringDecoder.decodeStringLiteral(currentText()); advance(); str
            } else null
            consumeSemicolon()
            return JsStmt.ExportDecl(specifiers = specs, source = source, isTypeOnly = isTypeOnly, range = TextRange.of(s, prevEndOffset()))
        }
        val decl = parseStatement(allowDeclaration = true)
        return JsStmt.ExportDecl(declaration = decl, range = TextRange.of(s, decl.range.end))
    }

    private fun parseInterfaceDecl(isDeclare: Boolean, explicitStart: Int = startOffset()): JsStmt.InterfaceDecl {
        advance() // interface
        val name = currentText(); advance()
        val typeParams = if (kind() == JavaScriptTokenKind.LT) scanBalancedAngles() else null
        val extendsList = ArrayList<String>()
        if (match(JavaScriptTokenKind.KW_EXTENDS)) {
            while (!isEof() && kind() != JavaScriptTokenKind.LBRACE) {
                val start = startOffset()
                while (!isEof() && kind() != JavaScriptTokenKind.COMMA && kind() != JavaScriptTokenKind.LBRACE) {
                    if (kind() == JavaScriptTokenKind.LT) scanBalancedAngles() else advance()
                }
                extendsList.add(src.substring(start, prevEndOffset()).trim())
                if (!match(JavaScriptTokenKind.COMMA)) break
            }
        }
        val bodyStart = startOffset()
        val members = parseInterfaceBody()
        val bodyEnd = prevEndOffset()
        val bodyRaw = src.substring(bodyStart, bodyEnd)
        return JsStmt.InterfaceDecl(
            name = name,
            typeParameters = typeParams,
            extendsList = extendsList,
            bodyRaw = bodyRaw,
            isDeclare = isDeclare || isDts,
            range = TextRange.of(explicitStart, bodyEnd),
            members = members
        )
    }

    private fun parseInterfaceBody(): List<JsClassMember> {
        expect(JavaScriptTokenKind.LBRACE, "Expected '{' for interface body")
        val members = ArrayList<JsClassMember>()
        while (!isEof() && kind() != JavaScriptTokenKind.RBRACE) {
            tickBudget()
            if (match(JavaScriptTokenKind.SEMI) || match(JavaScriptTokenKind.COMMA)) continue
            val mStart = startOffset()
            var isReadonly = false
            var methodKind = "method"
            if (kind() == JavaScriptTokenKind.KW_READONLY &&
                peekKind(1) != JavaScriptTokenKind.COLON &&
                peekKind(1) != JavaScriptTokenKind.QUESTION &&
                peekKind(1) != JavaScriptTokenKind.LPAREN &&
                peekKind(1) != JavaScriptTokenKind.SEMI &&
                peekKind(1) != JavaScriptTokenKind.COMMA &&
                peekKind(1) != JavaScriptTokenKind.RBRACE
            ) {
                isReadonly = true
                advance()
            }
            if (kind() == JavaScriptTokenKind.KW_NEW &&
                (peekKind(1) == JavaScriptTokenKind.LPAREN || peekKind(1) == JavaScriptTokenKind.LT)
            ) {
                advance()
                val typeParams = if (kind() == JavaScriptTokenKind.LT) scanBalancedAngles() else null
                val params = parseParamList()
                val retType = if (kind() == JavaScriptTokenKind.COLON) parseTypeAnnotation() else null
                consumeInterfaceMemberSeparator()
                members.add(
                    JsClassMember.Method(
                        key = "new",
                        methodKind = "construct",
                        params = params,
                        body = null,
                        returnType = retType,
                        typeParameters = typeParams,
                        range = TextRange.of(mStart, prevEndOffset())
                    )
                )
                continue
            }
            if (kind() == JavaScriptTokenKind.LPAREN ||
                (kind() == JavaScriptTokenKind.LT && isInterfaceCallSignatureAhead())
            ) {
                val typeParams = if (kind() == JavaScriptTokenKind.LT) scanBalancedAngles() else null
                val params = parseParamList()
                val retType = if (kind() == JavaScriptTokenKind.COLON) parseTypeAnnotation() else null
                consumeInterfaceMemberSeparator()
                members.add(
                    JsClassMember.Method(
                        key = "",
                        methodKind = "call",
                        params = params,
                        body = null,
                        returnType = retType,
                        typeParameters = typeParams,
                        range = TextRange.of(mStart, prevEndOffset())
                    )
                )
                continue
            }
            if ((kind() == JavaScriptTokenKind.KW_GET || kind() == JavaScriptTokenKind.KW_SET) &&
                peekKind(1) != JavaScriptTokenKind.LPAREN &&
                peekKind(1) != JavaScriptTokenKind.COLON &&
                peekKind(1) != JavaScriptTokenKind.QUESTION &&
                peekKind(1) != JavaScriptTokenKind.SEMI &&
                peekKind(1) != JavaScriptTokenKind.COMMA &&
                peekKind(1) != JavaScriptTokenKind.RBRACE
            ) {
                methodKind = currentText()
                advance()
            }
            var computed = false
            val key: String = if (kind() == JavaScriptTokenKind.LBRACKET) {
                computed = true
                val ks = startOffset()
                scanBalanced('[', ']', JavaScriptTokenKind.LBRACKET, JavaScriptTokenKind.RBRACKET)
                src.substring(ks, prevEndOffset())
            } else {
                val n = if (kind() == JavaScriptTokenKind.STRING) {
                    JsStringDecoder.decodeStringLiteral(currentText())
                } else {
                    currentText()
                }
                advance()
                n
            }
            val isOptional = match(JavaScriptTokenKind.QUESTION)
            val typeParams = if (kind() == JavaScriptTokenKind.LT) scanBalancedAngles() else null
            if (kind() == JavaScriptTokenKind.LPAREN) {
                val params = parseParamList()
                val retType = if (kind() == JavaScriptTokenKind.COLON) parseTypeAnnotation() else null
                consumeInterfaceMemberSeparator()
                members.add(
                    JsClassMember.Method(
                        key = key,
                        computed = computed,
                        methodKind = methodKind,
                        params = params,
                        body = null,
                        returnType = retType,
                        typeParameters = typeParams,
                        range = TextRange.of(mStart, prevEndOffset())
                    )
                )
            } else {
                val typeAnn = if (kind() == JavaScriptTokenKind.COLON) parseTypeAnnotation() else null
                consumeInterfaceMemberSeparator()
                members.add(
                    JsClassMember.Field(
                        key = key,
                        computed = computed,
                        typeAnnotation = typeAnn,
                        isReadonly = isReadonly,
                        isOptional = isOptional,
                        range = TextRange.of(mStart, prevEndOffset())
                    )
                )
            }
        }
        expect(JavaScriptTokenKind.RBRACE, "Expected '}' after interface body")
        return members
    }

    private fun consumeInterfaceMemberSeparator() {
        if (!match(JavaScriptTokenKind.SEMI)) {
            match(JavaScriptTokenKind.COMMA)
        }
    }

    private fun isInterfaceCallSignatureAhead(): Boolean {
        if (kind() != JavaScriptTokenKind.LT) return false
        var depth = 0
        var i = pos
        while (i < tokenCount) {
            val tk = tokens.kindAt(i)
            when (tk) {
                JavaScriptTokenKind.LT -> depth++
                JavaScriptTokenKind.GT -> {
                    depth--
                    if (depth <= 0) {
                        var j = i + 1
                        while (j < tokenCount && (tokens.kindAt(j) == JavaScriptTokenKind.COMMENT || tokens.kindAt(j) == JavaScriptTokenKind.DOC_COMMENT)) j++
                        return j < tokenCount && tokens.kindAt(j) == JavaScriptTokenKind.LPAREN
                    }
                }
                JavaScriptTokenKind.SHR -> {
                    depth -= 2
                    if (depth <= 0) {
                        var j = i + 1
                        while (j < tokenCount && (tokens.kindAt(j) == JavaScriptTokenKind.COMMENT || tokens.kindAt(j) == JavaScriptTokenKind.DOC_COMMENT)) j++
                        return j < tokenCount && tokens.kindAt(j) == JavaScriptTokenKind.LPAREN
                    }
                }
                JavaScriptTokenKind.USHR -> {
                    depth -= 3
                    if (depth <= 0) {
                        var j = i + 1
                        while (j < tokenCount && (tokens.kindAt(j) == JavaScriptTokenKind.COMMENT || tokens.kindAt(j) == JavaScriptTokenKind.DOC_COMMENT)) j++
                        return j < tokenCount && tokens.kindAt(j) == JavaScriptTokenKind.LPAREN
                    }
                }
                else -> Unit
            }
            i++
        }
        return false
    }

    private fun parseTypeAliasDecl(isDeclare: Boolean, explicitStart: Int = startOffset()): JsStmt.TypeAliasDecl {
        advance() // type
        val name = currentText(); advance()
        val typeParams = if (kind() == JavaScriptTokenKind.LT) scanBalancedAngles() else null
        expect(JavaScriptTokenKind.ASSIGN, "Expected '=' in type alias declaration")
        val typeAnn = parseTypeAnnotationBody()
        consumeSemicolon()
        return JsStmt.TypeAliasDecl(name, typeParams, typeAnn, isDeclare || isDts, TextRange.of(explicitStart, prevEndOffset()))
    }

    private fun parseEnumDecl(s: Int, isConst: Boolean, isDeclare: Boolean): JsStmt.EnumDecl {
        advance() // enum
        val name = currentText(); advance()
        expect(JavaScriptTokenKind.LBRACE, "Expected '{' for enum body")
        val members = ArrayList<JsEnumMember>()
        while (!isEof() && kind() != JavaScriptTokenKind.RBRACE) {
            tickBudget()
            val ms = startOffset()
            val mName = if (kind() == JavaScriptTokenKind.STRING) {
                JsStringDecoder.decodeStringLiteral(currentText())
            } else {
                currentText()
            }
            advance()
            val init = if (match(JavaScriptTokenKind.ASSIGN)) parseAssignmentExpr() else null
            members.add(JsEnumMember(mName, init, TextRange.of(ms, prevEndOffset())))
            if (!match(JavaScriptTokenKind.COMMA)) break
        }
        val e = endOffset()
        expect(JavaScriptTokenKind.RBRACE, "Expected '}' after enum body")
        return JsStmt.EnumDecl(name, members, isConst, isDeclare || isDts, TextRange.of(s, e))
    }

    private fun parseNamespaceDecl(isDeclare: Boolean, explicitStart: Int = startOffset()): JsStmt.NamespaceDecl {
        val startedWithGlobal = kind() == JavaScriptTokenKind.KW_GLOBAL
        advance() // namespace / module / global
        val isGlobal = startedWithGlobal || kind() == JavaScriptTokenKind.KW_GLOBAL
        val isStringModule = !isGlobal && kind() == JavaScriptTokenKind.STRING
        val name = if (startedWithGlobal) {
            "global"
        } else if (isStringModule) {
            val s = JsStringDecoder.decodeStringLiteral(currentText())
            advance()
            s
        } else {
            val sb = StringBuilder(currentText())
            advance()
            while (match(JavaScriptTokenKind.DOT)) {
                sb.append('.').append(currentText())
                advance()
            }
            sb.toString()
        }
        val body = if (kind() == JavaScriptTokenKind.LBRACE) parseBlockStmt() else { consumeSemicolon(); null }
        return JsStmt.NamespaceDecl(name, body, isStringModule, isDeclare || isDts, isGlobal, TextRange.of(explicitStart, prevEndOffset()))
    }

    private fun parseDeclareStmt(): JsStmt.DeclareStmt {
        val s = startOffset()
        advance() // declare
        val inner: JsStmt = when (kind()) {
            JavaScriptTokenKind.KW_INTERFACE -> parseInterfaceDecl(isDeclare = true, explicitStart = s)
            JavaScriptTokenKind.KW_TYPE -> parseTypeAliasDecl(isDeclare = true, explicitStart = s)
            JavaScriptTokenKind.KW_ENUM -> parseEnumDecl(s, isConst = false, isDeclare = true)
            JavaScriptTokenKind.KW_CONST -> if (peekKind(1) == JavaScriptTokenKind.KW_ENUM) {
                advance(); parseEnumDecl(s, isConst = true, isDeclare = true)
            } else parseVariableDecl(isDeclare = true, isAwaitUsing = false, explicitStart = s)
            JavaScriptTokenKind.KW_VAR, JavaScriptTokenKind.KW_LET -> parseVariableDecl(isDeclare = true, isAwaitUsing = false, explicitStart = s)
            JavaScriptTokenKind.KW_FUNCTION -> parseFunctionDecl(isAsync = false, isDeclare = true, explicitStart = s)
            JavaScriptTokenKind.KW_ASYNC -> { advance(); parseFunctionDecl(isAsync = true, isDeclare = true, explicitStart = s) }
            JavaScriptTokenKind.KW_ABSTRACT -> { advance(); parseClassDecl(emptyList(), isAbstract = true, isDeclare = true, explicitStart = s) }
            JavaScriptTokenKind.KW_CLASS -> parseClassDecl(emptyList(), isAbstract = false, isDeclare = true, explicitStart = s)
            JavaScriptTokenKind.KW_NAMESPACE, JavaScriptTokenKind.KW_MODULE -> parseNamespaceDecl(isDeclare = true, explicitStart = s)
            JavaScriptTokenKind.KW_GLOBAL -> parseNamespaceDecl(isDeclare = true, explicitStart = s)
            else -> parseStatement(allowDeclaration = true)
        }
        return JsStmt.DeclareStmt(inner, TextRange.of(s, inner.range.end))
    }

    private fun parseBindingPattern(): JsBindingPattern {
        val s = startOffset()
        return when (kind()) {
            JavaScriptTokenKind.LBRACKET -> {
                advance()
                val elems = ArrayList<JsBindingPattern?>()
                while (!isEof() && kind() != JavaScriptTokenKind.RBRACKET) {
                    if (kind() == JavaScriptTokenKind.COMMA) {
                        elems.add(null); advance(); continue
                    }
                    if (match(JavaScriptTokenKind.ELLIPSIS)) {
                        val rs = prevEndOffset()
                        val arg = parseBindingPattern()
                        elems.add(JsBindingPattern.RestElement(arg, TextRange.of(rs, arg.range.end)))
                        break
                    }
                    var elem = parseBindingPattern()
                    if (match(JavaScriptTokenKind.ASSIGN)) {
                        val def = parseAssignmentExpr()
                        elem = JsBindingPattern.AssignmentPattern(elem, def, TextRange.of(elem.range.start, def.range.end))
                    }
                    elems.add(elem)
                    if (!match(JavaScriptTokenKind.COMMA)) break
                }
                val e = endOffset()
                expect(JavaScriptTokenKind.RBRACKET, "Expected ']'")
                JsBindingPattern.ArrayPattern(elems, range = TextRange.of(s, e))
            }
            JavaScriptTokenKind.LBRACE -> {
                advance()
                val props = ArrayList<JsBindingPattern.Property>()
                while (!isEof() && kind() != JavaScriptTokenKind.RBRACE) {
                    val ps = startOffset()
                    if (match(JavaScriptTokenKind.ELLIPSIS)) {
                        val arg = parseBindingPattern()
                        props.add(JsBindingPattern.Property("...", JsBindingPattern.RestElement(arg, TextRange.of(ps, arg.range.end)), range = TextRange.of(ps, arg.range.end)))
                        break
                    }
                    val computed = kind() == JavaScriptTokenKind.LBRACKET
                    val key = if (computed) {
                        val ks = startOffset()
                        scanBalanced('[', ']', JavaScriptTokenKind.LBRACKET, JavaScriptTokenKind.RBRACKET)
                        src.substring(ks, prevEndOffset())
                    } else {
                        val k = currentText(); advance(); k
                    }
                    val value: JsBindingPattern
                    val shorthand: Boolean
                    if (match(JavaScriptTokenKind.COLON)) {
                        shorthand = false
                        var v = parseBindingPattern()
                        if (match(JavaScriptTokenKind.ASSIGN)) {
                            val def = parseAssignmentExpr()
                            v = JsBindingPattern.AssignmentPattern(v, def, TextRange.of(v.range.start, def.range.end))
                        }
                        value = v
                    } else {
                        shorthand = true
                        var v: JsBindingPattern = JsBindingPattern.Identifier(key, range = TextRange.of(ps, prevEndOffset()))
                        if (match(JavaScriptTokenKind.ASSIGN)) {
                            val def = parseAssignmentExpr()
                            v = JsBindingPattern.AssignmentPattern(v, def, TextRange.of(ps, def.range.end))
                        }
                        value = v
                    }
                    props.add(JsBindingPattern.Property(key, value, computed, shorthand, TextRange.of(ps, value.range.end)))
                    if (!match(JavaScriptTokenKind.COMMA)) break
                }
                val e = endOffset()
                expect(JavaScriptTokenKind.RBRACE, "Expected '}'")
                JsBindingPattern.ObjectPattern(props, range = TextRange.of(s, e))
            }
            else -> {
                val name = currentText()
                val e = endOffset()
                advance()
                JsBindingPattern.Identifier(name, range = TextRange.of(s, e))
            }
        }
    }

    private fun parseTypeAnnotation(stopBeforeBrace: Boolean = false, stopBeforeArrow: Boolean = false): JsTypeAnnotation {
        expect(JavaScriptTokenKind.COLON, "Expected ':'")
        return parseTypeAnnotationBody(stopBeforeBrace, stopBeforeArrow)
    }

    private fun parseTypeAnnotationBody(stopBeforeBrace: Boolean = false, stopBeforeArrow: Boolean = false): JsTypeAnnotation {
        val s = startOffset()
        var paren = 0
        var brace = 0
        var bracket = 0
        var angle = 0
        while (!isEof()) {
            tickBudget()
            val k = kind()
            if (paren == 0 && brace == 0 && bracket == 0 && angle == 0) {
                if (k == JavaScriptTokenKind.COMMA ||
                    k == JavaScriptTokenKind.SEMI ||
                    k == JavaScriptTokenKind.RPAREN ||
                    k == JavaScriptTokenKind.RBRACKET ||
                    k == JavaScriptTokenKind.RBRACE ||
                    k == JavaScriptTokenKind.ASSIGN ||
                    (stopBeforeArrow && k == JavaScriptTokenKind.ARROW) ||
                    (stopBeforeBrace && k == JavaScriptTokenKind.LBRACE && startOffset() != s)
                ) break
            }
            when (k) {
                JavaScriptTokenKind.LPAREN -> paren++
                JavaScriptTokenKind.RPAREN -> if (paren > 0) paren-- else break
                JavaScriptTokenKind.LBRACE -> brace++
                JavaScriptTokenKind.RBRACE -> if (brace > 0) brace-- else break
                JavaScriptTokenKind.LBRACKET -> bracket++
                JavaScriptTokenKind.RBRACKET -> if (bracket > 0) bracket-- else break
                JavaScriptTokenKind.LT -> angle++
                JavaScriptTokenKind.GT -> if (angle > 0) angle--
                JavaScriptTokenKind.SHR -> if (angle > 0) angle = (angle - 2).coerceAtLeast(0)
                JavaScriptTokenKind.USHR -> if (angle > 0) angle = (angle - 3).coerceAtLeast(0)
                else -> Unit
            }
            advance()
        }
        val e = prevEndOffset().coerceAtLeast(s)
        val range = TextRange.of(s, e)
        val raw = src.substring(s, e).trim()
        return JsTypeAnnotation(raw, range, typeNode = JsTypeParser.parse(raw, range))
    }

    private fun scanBalancedAngles(): String {
        val s = startOffset()
        var depth = 0
        while (!isEof()) {
            tickBudget()
            when (kind()) {
                JavaScriptTokenKind.LT -> { depth++; advance() }
                JavaScriptTokenKind.GT -> { depth--; advance(); if (depth <= 0) break }
                JavaScriptTokenKind.SHR -> { depth -= 2; advance(); if (depth <= 0) break }
                JavaScriptTokenKind.USHR -> { depth -= 3; advance(); if (depth <= 0) break }
                else -> advance()
            }
        }
        return src.substring(s, prevEndOffset())
    }

    private fun scanBalanced(openChar: Char, closeChar: Char, openKind: Int, closeKind: Int) {
        var depth = 0
        while (!isEof()) {
            tickBudget()
            val k = kind()
            if (k == openKind) depth++
            else if (k == closeKind) {
                depth--
                advance()
                if (depth <= 0) return
                continue
            }
            advance()
        }
    }

    private fun parseExpression(): JsExpr {
        var expr = parseAssignmentExpr()
        if (kind() == JavaScriptTokenKind.COMMA) {
            val list = ArrayList<JsExpr>()
            list.add(expr)
            while (match(JavaScriptTokenKind.COMMA)) {
                list.add(parseAssignmentExpr())
            }
            expr = JsExpr.SequenceExpr(list, TextRange.of(list.first().range.start, list.last().range.end))
        }
        return expr
    }

    private fun parseAssignmentExpr(): JsExpr {
        if (kind() == JavaScriptTokenKind.KW_YIELD) {
            val s = startOffset()
            advance()
            val delegate = match(JavaScriptTokenKind.STAR)
            val arg = if (!isEof() && kind() != JavaScriptTokenKind.SEMI && kind() != JavaScriptTokenKind.RBRACE && kind() != JavaScriptTokenKind.COMMA && !precededByNewline()) {
                parseAssignmentExpr()
            } else null
            return JsExpr.YieldExpr(arg, delegate, TextRange.of(s, arg?.range?.end ?: prevEndOffset()))
        }
        if (isArrowFunctionAhead()) {
            return parseArrowFunction()
        }
        val left = parseConditionalExpr()
        val k = kind()
        if (isAssignmentOp(k)) {
            val op = currentText()
            if (strict && left is JsExpr.Identifier && (left.name == "eval" || left.name == "arguments")) {
                throw parseError("Assignment to '${left.name}' is not allowed in strict mode", left.range.start, left.range.end)
            }
            advance()
            val right = parseAssignmentExpr()
            return JsExpr.AssignmentExpr(op, left, right, TextRange.of(left.range.start, right.range.end))
        }
        return left
    }

    private fun isArrowFunctionAhead(): Boolean {
        val k = kind()
        var scanIdx = pos
        if (k == JavaScriptTokenKind.KW_ASYNC) {
            val nk = peekKind(1)
            if (nk == JavaScriptTokenKind.LPAREN ||
                (isTs && nk == JavaScriptTokenKind.LT) ||
                (JavaScriptTokenKind.isIdentifierLike(nk) && peekKind(2) == JavaScriptTokenKind.ARROW)
            ) {
                return true
            }
        }
        if (JavaScriptTokenKind.isIdentifierLike(k) && peekKind(1) == JavaScriptTokenKind.ARROW) {
            return true
        }
        if (isTs && k == JavaScriptTokenKind.LT) {
            var angleDepth = 0
            var paren = 0
            var brace = 0
            var bracket = 0
            var i = pos
            var foundEnd = false
            while (i < tokenCount) {
                val tk = tokens.kindAt(i)
                if (tk == JavaScriptTokenKind.COMMENT || tk == JavaScriptTokenKind.DOC_COMMENT || tk == JavaScriptTokenKind.SHEBANG) {
                    i++
                    continue
                }
                when (tk) {
                    JavaScriptTokenKind.LPAREN -> paren++
                    JavaScriptTokenKind.RPAREN -> if (paren > 0) paren-- else return false
                    JavaScriptTokenKind.LBRACE -> brace++
                    JavaScriptTokenKind.RBRACE -> if (brace > 0) brace-- else return false
                    JavaScriptTokenKind.LBRACKET -> bracket++
                    JavaScriptTokenKind.RBRACKET -> if (bracket > 0) bracket-- else return false
                    JavaScriptTokenKind.LT -> angleDepth++
                    JavaScriptTokenKind.GT,
                    JavaScriptTokenKind.SHR,
                    JavaScriptTokenKind.USHR -> {
                        val dec = when (tk) {
                            JavaScriptTokenKind.SHR -> 2
                            JavaScriptTokenKind.USHR -> 3
                            else -> 1
                        }
                        if (paren == 0 && brace == 0 && bracket == 0) {
                            angleDepth -= dec
                            if (angleDepth <= 0) {
                                i++
                                while (i < tokenCount && (tokens.kindAt(i) == JavaScriptTokenKind.COMMENT || tokens.kindAt(i) == JavaScriptTokenKind.DOC_COMMENT)) i++
                                if (i < tokenCount && tokens.kindAt(i) == JavaScriptTokenKind.LPAREN) {
                                    scanIdx = i
                                    foundEnd = true
                                    break
                                }
                                return false
                            }
                        }
                    }
                    JavaScriptTokenKind.SEMI -> return false
                    else -> Unit
                }
                i++
            }
            if (!foundEnd) return false
        }
        if (scanIdx < tokenCount && tokens.kindAt(scanIdx) == JavaScriptTokenKind.LPAREN) {
            var depth = 0
            var i = scanIdx
            while (i < tokenCount) {
                val tk = tokens.kindAt(i)
                if (tk == JavaScriptTokenKind.LPAREN) depth++
                else if (tk == JavaScriptTokenKind.RPAREN) {
                    depth--
                    if (depth == 0) {
                        var j = i + 1
                        while (j < tokenCount && (tokens.kindAt(j) == JavaScriptTokenKind.COMMENT || tokens.kindAt(j) == JavaScriptTokenKind.DOC_COMMENT)) j++
                        if (j < tokenCount && tokens.kindAt(j) == JavaScriptTokenKind.ARROW) return true
                        if (isTs && j < tokenCount && tokens.kindAt(j) == JavaScriptTokenKind.COLON) {
                            var p2 = 0
                            j++
                            while (j < tokenCount) {
                                val t2 = tokens.kindAt(j)
                                if (t2 == JavaScriptTokenKind.LPAREN) p2++
                                else if (t2 == JavaScriptTokenKind.RPAREN) p2--
                                else if (p2 == 0 && t2 == JavaScriptTokenKind.ARROW) return true
                                else if (p2 == 0 && (t2 == JavaScriptTokenKind.SEMI || t2 == JavaScriptTokenKind.RBRACE)) break
                                j++
                            }
                        }
                        return false
                    }
                }
                i++
            }
        }
        return false
    }

    private fun parseArrowFunction(): JsExpr.ArrowFunctionExpr {
        val s = startOffset()
        val isAsync = match(JavaScriptTokenKind.KW_ASYNC)
        val typeParams = if (isTs && kind() == JavaScriptTokenKind.LT) scanBalancedAngles() else null
        val params = if (kind() == JavaScriptTokenKind.LPAREN) {
            parseParamList()
        } else {
            val ps = startOffset()
            val name = currentText()
            val pe = endOffset()
            advance()
            listOf(JsParam(JsBindingPattern.Identifier(name, range = TextRange.of(ps, pe)), range = TextRange.of(ps, pe)))
        }
        val retType = if (isTs && kind() == JavaScriptTokenKind.COLON) parseTypeAnnotation(stopBeforeBrace = true, stopBeforeArrow = true) else null
        expect(JavaScriptTokenKind.ARROW, "Expected '=>'")
        val body: JsCompilerNode = if (kind() == JavaScriptTokenKind.LBRACE) {
            parseFunctionBodyBlock(params)
        } else {
            checkStrictParams(params)
            parseAssignmentExpr()
        }
        return JsExpr.ArrowFunctionExpr(params, body, isAsync, retType, typeParams, TextRange.of(s, body.range.end))
    }

    private fun parseConditionalExpr(): JsExpr {
        val test = parseBinaryExpr(1)
        if (match(JavaScriptTokenKind.QUESTION)) {
            val cons = parseAssignmentExpr()
            expect(JavaScriptTokenKind.COLON, "Expected ':' in conditional expression")
            val alt = parseAssignmentExpr()
            return JsExpr.ConditionalExpr(test, cons, alt, TextRange.of(test.range.start, alt.range.end))
        }
        return test
    }

    private fun parseBinaryExpr(minPrec: Int): JsExpr {
        var left = parseUnaryExpr()
        while (true) {
            tickBudget()
            val k = kind()
            if (isTs && (k == JavaScriptTokenKind.KW_AS || k == JavaScriptTokenKind.KW_SATISFIES)) {
                advance()
                val typeAnn = parseTypeAnnotationBody()
                left = if (k == JavaScriptTokenKind.KW_AS) {
                    JsExpr.AsExpr(left, typeAnn, TextRange.of(left.range.start, typeAnn.range.end))
                } else {
                    JsExpr.SatisfiesExpr(left, typeAnn, TextRange.of(left.range.start, typeAnn.range.end))
                }
                continue
            }
            val prec = binaryPrecedence(k)
            if (prec < minPrec) break
            val op = currentText()
            val isRightAssoc = k == JavaScriptTokenKind.STAR_STAR
            advance()
            val right = parseBinaryExpr(if (isRightAssoc) prec else prec + 1)
            left = if (k == JavaScriptTokenKind.AND_AND || k == JavaScriptTokenKind.OR_OR || k == JavaScriptTokenKind.NULLISH) {
                JsExpr.LogicalExpr(op, left, right, TextRange.of(left.range.start, right.range.end))
            } else {
                JsExpr.BinaryExpr(op, left, right, TextRange.of(left.range.start, right.range.end))
            }
        }
        return left
    }

    private fun binaryPrecedence(k: Int): Int = when (k) {
        JavaScriptTokenKind.NULLISH -> 1
        JavaScriptTokenKind.OR_OR -> 2
        JavaScriptTokenKind.AND_AND -> 3
        JavaScriptTokenKind.PIPE -> 4
        JavaScriptTokenKind.CARET -> 5
        JavaScriptTokenKind.AMP -> 6
        JavaScriptTokenKind.EQ, JavaScriptTokenKind.NEQ, JavaScriptTokenKind.STRICT_EQ, JavaScriptTokenKind.STRICT_NEQ -> 7
        JavaScriptTokenKind.LT, JavaScriptTokenKind.GT, JavaScriptTokenKind.LTE, JavaScriptTokenKind.GTE,
        JavaScriptTokenKind.KW_INSTANCEOF -> 8
        JavaScriptTokenKind.KW_IN -> if (allowIn) 8 else -1
        JavaScriptTokenKind.SHL, JavaScriptTokenKind.SHR, JavaScriptTokenKind.USHR -> 9
        JavaScriptTokenKind.PLUS, JavaScriptTokenKind.MINUS -> 10
        JavaScriptTokenKind.STAR, JavaScriptTokenKind.SLASH, JavaScriptTokenKind.PERCENT -> 11
        JavaScriptTokenKind.STAR_STAR -> 12
        else -> -1
    }

    private fun isAssignmentOp(k: Int): Boolean = when (k) {
        JavaScriptTokenKind.ASSIGN,
        JavaScriptTokenKind.PLUS_ASSIGN, JavaScriptTokenKind.MINUS_ASSIGN,
        JavaScriptTokenKind.STAR_ASSIGN, JavaScriptTokenKind.STAR_STAR_ASSIGN,
        JavaScriptTokenKind.SLASH_ASSIGN, JavaScriptTokenKind.PERCENT_ASSIGN,
        JavaScriptTokenKind.SHL_ASSIGN, JavaScriptTokenKind.SHR_ASSIGN, JavaScriptTokenKind.USHR_ASSIGN,
        JavaScriptTokenKind.AMP_ASSIGN, JavaScriptTokenKind.PIPE_ASSIGN, JavaScriptTokenKind.CARET_ASSIGN,
        JavaScriptTokenKind.AND_AND_ASSIGN, JavaScriptTokenKind.OR_OR_ASSIGN, JavaScriptTokenKind.NULLISH_ASSIGN -> true
        else -> false
    }

    private fun parseUnaryExpr(): JsExpr {
        val s = startOffset()
        return when (val k = kind()) {
            JavaScriptTokenKind.KW_AWAIT -> {
                advance()
                val arg = parseUnaryExpr()
                JsExpr.AwaitExpr(arg, TextRange.of(s, arg.range.end))
            }
            JavaScriptTokenKind.BANG, JavaScriptTokenKind.TILDE, JavaScriptTokenKind.PLUS, JavaScriptTokenKind.MINUS,
            JavaScriptTokenKind.KW_TYPEOF, JavaScriptTokenKind.KW_VOID, JavaScriptTokenKind.KW_DELETE -> {
                val op = currentText()
                advance()
                val arg = parseUnaryExpr()
                if (strict && k == JavaScriptTokenKind.KW_DELETE && arg is JsExpr.Identifier) {
                    throw parseError("Delete of an unqualified identifier in strict mode", s, arg.range.end)
                }
                JsExpr.UnaryExpr(op, arg, prefix = true, range = TextRange.of(s, arg.range.end))
            }
            JavaScriptTokenKind.PLUS_PLUS, JavaScriptTokenKind.MINUS_MINUS -> {
                val op = currentText()
                advance()
                val arg = parseUnaryExpr()
                if (strict && arg is JsExpr.Identifier && (arg.name == "eval" || arg.name == "arguments")) {
                    throw parseError("Cannot modify '${arg.name}' in strict mode", arg.range.start, arg.range.end)
                }
                JsExpr.UpdateExpr(op, arg, prefix = true, range = TextRange.of(s, arg.range.end))
            }
            else -> {
                var expr = parseLeftHandSideExpr()
                if (!precededByNewline() && (kind() == JavaScriptTokenKind.PLUS_PLUS || kind() == JavaScriptTokenKind.MINUS_MINUS)) {
                    val op = currentText()
                    val e = endOffset()
                    if (strict && expr is JsExpr.Identifier && (expr.name == "eval" || expr.name == "arguments")) {
                        throw parseError("Cannot modify '${expr.name}' in strict mode", expr.range.start, expr.range.end)
                    }
                    advance()
                    expr = JsExpr.UpdateExpr(op, expr, prefix = false, range = TextRange.of(expr.range.start, e))
                }
                expr
            }
        }
    }

    private fun parseNewExpr(): JsExpr {
        val s = startOffset()
        advance()
        if (match(JavaScriptTokenKind.DOT)) {
            val prop = currentText()
            advance()
            return JsExpr.MetaProperty("new", prop, TextRange.of(s, prevEndOffset()))
        }
        var callee: JsExpr = if (kind() == JavaScriptTokenKind.KW_NEW) {
            parseNewExpr()
        } else {
            parsePrimaryExpr()
        }
        while (true) {
            tickBudget()
            when (kind()) {
                JavaScriptTokenKind.DOT -> {
                    advance()
                    val ps = startOffset()
                    val prop: JsExpr = if (kind() == JavaScriptTokenKind.PRIVATE_IDENT) {
                        val n = currentText(); val pe = endOffset(); advance()
                        JsExpr.PrivateIdentifier(n, TextRange.of(ps, pe))
                    } else {
                        val n = currentText(); val pe = endOffset(); advance()
                        JsExpr.Identifier(n, TextRange.of(ps, pe))
                    }
                    callee = JsExpr.MemberExpr(callee, prop, computed = false, optional = false, range = TextRange.of(callee.range.start, prop.range.end))
                }
                JavaScriptTokenKind.OPTIONAL_CHAIN -> {
                    if (peekKind(1) == JavaScriptTokenKind.LPAREN) break
                    advance()
                    when (kind()) {
                        JavaScriptTokenKind.LBRACKET -> {
                            advance()
                            val prop = parseExpression()
                            expect(JavaScriptTokenKind.RBRACKET, "Expected ']'")
                            callee = JsExpr.MemberExpr(callee, prop, computed = true, optional = true, range = TextRange.of(callee.range.start, prevEndOffset()))
                        }
                        else -> {
                            val ps = startOffset()
                            val n = currentText(); val pe = endOffset(); advance()
                            callee = JsExpr.MemberExpr(callee, JsExpr.Identifier(n, TextRange.of(ps, pe)), computed = false, optional = true, range = TextRange.of(callee.range.start, pe))
                        }
                    }
                }
                JavaScriptTokenKind.LBRACKET -> {
                    advance()
                    val prop = parseExpression()
                    expect(JavaScriptTokenKind.RBRACKET, "Expected ']'")
                    callee = JsExpr.MemberExpr(callee, prop, computed = true, optional = false, range = TextRange.of(callee.range.start, prevEndOffset()))
                }
                else -> break
            }
        }
        val typeArgs = if (isTs && kind() == JavaScriptTokenKind.LT) scanBalancedAngles() else null
        val args = if (kind() == JavaScriptTokenKind.LPAREN) parseCallArgs() else emptyList()
        return JsExpr.NewExpr(callee, args, typeArgs, TextRange.of(s, prevEndOffset()))
    }

    private fun parseLeftHandSideExpr(): JsExpr {
        var expr = if (kind() == JavaScriptTokenKind.KW_NEW) {
            parseNewExpr()
        } else {
            parsePrimaryExpr()
        }
        while (true) {
            tickBudget()
            when (kind()) {
                JavaScriptTokenKind.DOT -> {
                    advance()
                    val ps = startOffset()
                    val prop: JsExpr = if (kind() == JavaScriptTokenKind.PRIVATE_IDENT) {
                        val n = currentText(); val pe = endOffset(); advance()
                        JsExpr.PrivateIdentifier(n, TextRange.of(ps, pe))
                    } else {
                        val n = currentText(); val pe = endOffset(); advance()
                        JsExpr.Identifier(n, TextRange.of(ps, pe))
                    }
                    expr = JsExpr.MemberExpr(expr, prop, computed = false, optional = false, range = TextRange.of(expr.range.start, prop.range.end))
                }
                JavaScriptTokenKind.OPTIONAL_CHAIN -> {
                    advance()
                    when (kind()) {
                        JavaScriptTokenKind.LPAREN -> {
                            val args = parseCallArgs()
                            expr = JsExpr.CallExpr(expr, args, optional = true, range = TextRange.of(expr.range.start, prevEndOffset()))
                        }
                        JavaScriptTokenKind.LT -> {
                            if (isTs && isGenericCallAhead()) {
                                val typeArgs = scanBalancedAngles()
                                if (kind() == JavaScriptTokenKind.LPAREN) {
                                    val args = parseCallArgs()
                                    expr = JsExpr.CallExpr(expr, args, optional = true, typeArguments = typeArgs, range = TextRange.of(expr.range.start, prevEndOffset()))
                                } else {
                                    break
                                }
                            } else {
                                break
                            }
                        }
                        JavaScriptTokenKind.LBRACKET -> {
                            advance()
                            val prop = parseExpression()
                            expect(JavaScriptTokenKind.RBRACKET, "Expected ']'")
                            expr = JsExpr.MemberExpr(expr, prop, computed = true, optional = true, range = TextRange.of(expr.range.start, prevEndOffset()))
                        }
                        else -> {
                            val ps = startOffset()
                            val n = currentText(); val pe = endOffset(); advance()
                            expr = JsExpr.MemberExpr(expr, JsExpr.Identifier(n, TextRange.of(ps, pe)), computed = false, optional = true, range = TextRange.of(expr.range.start, pe))
                        }
                    }
                }
                JavaScriptTokenKind.LBRACKET -> {
                    advance()
                    val prop = parseExpression()
                    expect(JavaScriptTokenKind.RBRACKET, "Expected ']'")
                    expr = JsExpr.MemberExpr(expr, prop, computed = true, optional = false, range = TextRange.of(expr.range.start, prevEndOffset()))
                }
                JavaScriptTokenKind.LT -> {
                    if (isTs && isGenericCallAhead()) {
                        val typeArgs = scanBalancedAngles()
                        if (kind() == JavaScriptTokenKind.LPAREN) {
                            val args = parseCallArgs()
                            expr = JsExpr.CallExpr(expr, args, optional = false, typeArguments = typeArgs, range = TextRange.of(expr.range.start, prevEndOffset()))
                        } else if (kind() == JavaScriptTokenKind.TEMPLATE_NO_SUBST || kind() == JavaScriptTokenKind.TEMPLATE_HEAD) {
                            val tpl = parseTemplateLiteral()
                            expr = JsExpr.TaggedTemplate(expr, tpl, TextRange.of(expr.range.start, tpl.range.end))
                        } else {
                            break
                        }
                    } else {
                        break
                    }
                }
                JavaScriptTokenKind.LPAREN -> {
                    val args = parseCallArgs()
                    expr = JsExpr.CallExpr(expr, args, optional = false, range = TextRange.of(expr.range.start, prevEndOffset()))
                }
                JavaScriptTokenKind.BANG -> {
                    if (isTs && !precededByNewline()) {
                        val e = endOffset()
                        advance()
                        expr = JsExpr.NonNullExpr(expr, TextRange.of(expr.range.start, e))
                    } else break
                }
                JavaScriptTokenKind.TEMPLATE_NO_SUBST, JavaScriptTokenKind.TEMPLATE_HEAD -> {
                    val tpl = parseTemplateLiteral()
                    expr = JsExpr.TaggedTemplate(expr, tpl, TextRange.of(expr.range.start, tpl.range.end))
                }
                else -> break
            }
        }
        return expr
    }

    private fun isGenericCallAhead(): Boolean {
        if (kind() != JavaScriptTokenKind.LT) return false
        var depth = 0
        var paren = 0
        var brace = 0
        var bracket = 0
        var i = pos
        while (i < tokenCount) {
            val tk = tokens.kindAt(i)
            if (tk == JavaScriptTokenKind.COMMENT || tk == JavaScriptTokenKind.DOC_COMMENT || tk == JavaScriptTokenKind.SHEBANG) {
                i++
                continue
            }
            when (tk) {
                JavaScriptTokenKind.LPAREN -> paren++
                JavaScriptTokenKind.RPAREN -> if (paren > 0) paren-- else return false
                JavaScriptTokenKind.LBRACE -> brace++
                JavaScriptTokenKind.RBRACE -> if (brace > 0) brace-- else return false
                JavaScriptTokenKind.LBRACKET -> bracket++
                JavaScriptTokenKind.RBRACKET -> if (bracket > 0) bracket-- else return false
                JavaScriptTokenKind.LT -> depth++
                JavaScriptTokenKind.GT,
                JavaScriptTokenKind.SHR,
                JavaScriptTokenKind.USHR -> {
                    val dec = when (tk) {
                        JavaScriptTokenKind.SHR -> 2
                        JavaScriptTokenKind.USHR -> 3
                        else -> 1
                    }
                    depth -= dec
                    if (depth <= 0) {
                        var j = i + 1
                        while (j < tokenCount && (tokens.kindAt(j) == JavaScriptTokenKind.COMMENT || tokens.kindAt(j) == JavaScriptTokenKind.DOC_COMMENT)) j++
                        if (j >= tokenCount) return false
                        val next = tokens.kindAt(j)
                        return next == JavaScriptTokenKind.LPAREN ||
                            next == JavaScriptTokenKind.TEMPLATE_NO_SUBST ||
                            next == JavaScriptTokenKind.TEMPLATE_HEAD
                    }
                }
                JavaScriptTokenKind.SEMI,
                JavaScriptTokenKind.AND_AND,
                JavaScriptTokenKind.OR_OR,
                JavaScriptTokenKind.NULLISH,
                JavaScriptTokenKind.ASSIGN,
                JavaScriptTokenKind.PLUS_ASSIGN,
                JavaScriptTokenKind.MINUS_ASSIGN,
                JavaScriptTokenKind.STAR_ASSIGN,
                JavaScriptTokenKind.SLASH_ASSIGN -> if (paren == 0 && brace == 0 && bracket == 0) return false
                JavaScriptTokenKind.PERCENT_ASSIGN -> {
                    if (paren == 0 && brace == 0 && bracket == 0) return false
                }
                else -> Unit
            }
            i++
        }
        return false
    }

    private fun parseCallArgs(): List<JsExpr> {
        expect(JavaScriptTokenKind.LPAREN, "Expected '('")
        val args = ArrayList<JsExpr>()
        while (!isEof() && kind() != JavaScriptTokenKind.RPAREN) {
            tickBudget()
            if (match(JavaScriptTokenKind.ELLIPSIS)) {
                val ss = prevEndOffset()
                val arg = parseAssignmentExpr()
                args.add(JsExpr.SpreadExpr(arg, TextRange.of(ss, arg.range.end)))
            } else {
                args.add(parseAssignmentExpr())
            }
            if (!match(JavaScriptTokenKind.COMMA)) break
        }
        expect(JavaScriptTokenKind.RPAREN, "Expected ')'")
        return args
    }

    private fun parsePrimaryExpr(): JsExpr {
        val s = startOffset()
        val e = endOffset()
        return when (val k = kind()) {
            JavaScriptTokenKind.NUMBER -> {
                val raw = currentText()
                val isBigInt = (flags() and JavaScriptTokenKind.FLAG_BIGINT) != 0
                advance()
                JsExpr.NumberLiteral(raw, isBigInt, TextRange.of(s, e))
            }
            JavaScriptTokenKind.STRING -> {
                val raw = currentText()
                val decoded = JsStringDecoder.decodeStringLiteral(raw)
                advance()
                JsExpr.StringLiteral(raw, decoded, TextRange.of(s, e))
            }
            JavaScriptTokenKind.KW_TRUE -> { advance(); JsExpr.BooleanLiteral(true, TextRange.of(s, e)) }
            JavaScriptTokenKind.KW_FALSE -> { advance(); JsExpr.BooleanLiteral(false, TextRange.of(s, e)) }
            JavaScriptTokenKind.KW_NULL -> { advance(); JsExpr.NullLiteral(TextRange.of(s, e)) }
            JavaScriptTokenKind.KW_THIS -> { advance(); JsExpr.ThisExpr(TextRange.of(s, e)) }
            JavaScriptTokenKind.KW_SUPER -> { advance(); JsExpr.SuperExpr(TextRange.of(s, e)) }
            JavaScriptTokenKind.REGEX -> {
                val raw = currentText()
                val lastSlash = raw.lastIndexOf('/')
                val pat = if (lastSlash > 0) raw.substring(1, lastSlash) else raw
                val fl = if (lastSlash >= 0 && lastSlash + 1 < raw.length) raw.substring(lastSlash + 1) else ""
                advance()
                JsExpr.RegexLiteral(pat, fl, TextRange.of(s, e))
            }
            JavaScriptTokenKind.TEMPLATE_NO_SUBST, JavaScriptTokenKind.TEMPLATE_HEAD -> parseTemplateLiteral()
            JavaScriptTokenKind.LPAREN -> {
                advance()
                val prevAllowIn = allowIn
                allowIn = true
                val inner = try {
                    parseExpression()
                } finally {
                    allowIn = prevAllowIn
                }
                expect(JavaScriptTokenKind.RPAREN, "Expected ')'")
                inner
            }
            JavaScriptTokenKind.LBRACKET -> parseArrayExpr()
            JavaScriptTokenKind.LBRACE -> parseObjectExpr()
            JavaScriptTokenKind.KW_FUNCTION -> {
                val fn = parseFunctionDecl(isAsync = false, isDeclare = false)
                JsExpr.FunctionExpr(fn.name.ifEmpty { null }, fn.params, fn.body ?: JsStmt.BlockStmt(emptyList(), fn.range), fn.isAsync, fn.isGenerator, fn.returnType, fn.typeParameters, fn.range)
            }
            JavaScriptTokenKind.KW_ASYNC -> if (peekKind(1) == JavaScriptTokenKind.KW_FUNCTION) {
                advance()
                val fn = parseFunctionDecl(isAsync = true, isDeclare = false, explicitStart = s)
                JsExpr.FunctionExpr(fn.name.ifEmpty { null }, fn.params, fn.body ?: JsStmt.BlockStmt(emptyList(), fn.range), true, fn.isGenerator, fn.returnType, fn.typeParameters, fn.range)
            } else {
                advance(); JsExpr.Identifier("async", TextRange.of(s, e))
            }
            JavaScriptTokenKind.KW_CLASS -> {
                val cls = parseClassDecl(emptyList(), isAbstract = false, isDeclare = false)
                JsExpr.ClassExpr(cls.name.ifEmpty { null }, cls.superClass, cls.implementsList, cls.typeParameters, cls.members, cls.decorators, cls.range)
            }
            JavaScriptTokenKind.KW_IMPORT -> {
                advance()
                if (match(JavaScriptTokenKind.DOT)) {
                    val prop = currentText(); advance()
                    JsExpr.MetaProperty("import", prop, TextRange.of(s, prevEndOffset()))
                } else {
                    JsExpr.Identifier("import", TextRange.of(s, e))
                }
            }
            JavaScriptTokenKind.LT -> {
                if (isJsx) parseJsxElement()
                else if (isTs) {
                    val raw = scanBalancedAngles().removeSurrounding("<", ">")
                    val range = TextRange.of(s, prevEndOffset())
                    val typeAnn = JsTypeAnnotation(raw, range, typeNode = JsTypeParser.parse(raw, range))
                    val expr = parseUnaryExpr()
                    JsExpr.TypeAssertionExpr(typeAnn, expr, TextRange.of(s, expr.range.end))
                } else {
                    throw parseError("Unexpected '<'")
                }
            }
            JavaScriptTokenKind.PRIVATE_IDENT -> {
                val n = currentText(); advance(); JsExpr.PrivateIdentifier(n, TextRange.of(s, e))
            }
            else -> {
                if (!JavaScriptTokenKind.isIdentifierLike(k)) {
                    throw parseError("Unexpected token '${currentText()}'")
                }
                val n = currentText()
                advance()
                JsExpr.Identifier(n, TextRange.of(s, e))
            }
        }
    }

    private fun parseTemplateLiteral(): JsExpr.TemplateLiteral {
        val s = startOffset()
        val quasis = ArrayList<String>()
        val exprs = ArrayList<JsExpr>()
        if (kind() == JavaScriptTokenKind.TEMPLATE_NO_SUBST) {
            val raw = currentText()
            quasis.add(JsStringDecoder.decodeTemplateLiteral(raw))
            val e = endOffset()
            advance()
            return JsExpr.TemplateLiteral(quasis, exprs, TextRange.of(s, e))
        }
        quasis.add(JsStringDecoder.decodeTemplateLiteral(currentText()))
        advance() // TEMPLATE_HEAD
        while (!isEof()) {
            match(JavaScriptTokenKind.TEMPLATE_EXPR_START)
            exprs.add(parseExpression())
            match(JavaScriptTokenKind.TEMPLATE_EXPR_END)
            if (kind() == JavaScriptTokenKind.TEMPLATE_TAIL) {
                quasis.add(JsStringDecoder.decodeTemplateLiteral(currentText()))
                val e = endOffset()
                advance()
                return JsExpr.TemplateLiteral(quasis, exprs, TextRange.of(s, e))
            }
            if (kind() == JavaScriptTokenKind.TEMPLATE_MIDDLE) {
                quasis.add(JsStringDecoder.decodeTemplateLiteral(currentText()))
                advance()
            } else {
                break
            }
        }
        return JsExpr.TemplateLiteral(quasis, exprs, TextRange.of(s, prevEndOffset()))
    }

    private fun parseArrayExpr(): JsExpr.ArrayExpr {
        val s = startOffset()
        expect(JavaScriptTokenKind.LBRACKET, "Expected '['")
        val elems = ArrayList<JsExpr?>()
        while (!isEof() && kind() != JavaScriptTokenKind.RBRACKET) {
            tickBudget()
            if (kind() == JavaScriptTokenKind.COMMA) {
                elems.add(null); advance(); continue
            }
            if (match(JavaScriptTokenKind.ELLIPSIS)) {
                val ss = prevEndOffset()
                val arg = parseAssignmentExpr()
                elems.add(JsExpr.SpreadExpr(arg, TextRange.of(ss, arg.range.end)))
            } else {
                elems.add(parseAssignmentExpr())
            }
            if (!match(JavaScriptTokenKind.COMMA)) break
        }
        val e = endOffset()
        expect(JavaScriptTokenKind.RBRACKET, "Expected ']'")
        return JsExpr.ArrayExpr(elems, TextRange.of(s, e))
    }

    private fun parseObjectExpr(): JsExpr.ObjectExpr {
        val s = startOffset()
        expect(JavaScriptTokenKind.LBRACE, "Expected '{'")
        val props = ArrayList<JsObjectProperty>()
        while (!isEof() && kind() != JavaScriptTokenKind.RBRACE) {
            tickBudget()
            val ps = startOffset()
            if (match(JavaScriptTokenKind.ELLIPSIS)) {
                val arg = parseAssignmentExpr()
                props.add(JsObjectProperty.Spread(arg, TextRange.of(ps, arg.range.end)))
                if (!match(JavaScriptTokenKind.COMMA)) break
                continue
            }
            var isAsync = false
            var isGen = false
            var accessor: String? = null
            if (kind() == JavaScriptTokenKind.KW_ASYNC &&
                peekKind(1) != JavaScriptTokenKind.COLON &&
                peekKind(1) != JavaScriptTokenKind.COMMA &&
                peekKind(1) != JavaScriptTokenKind.RBRACE &&
                peekKind(1) != JavaScriptTokenKind.LPAREN &&
                peekKind(1) != JavaScriptTokenKind.ASSIGN
            ) {
                isAsync = true; advance()
            }
            if ((kind() == JavaScriptTokenKind.KW_GET || kind() == JavaScriptTokenKind.KW_SET) &&
                peekKind(1) != JavaScriptTokenKind.COLON &&
                peekKind(1) != JavaScriptTokenKind.COMMA &&
                peekKind(1) != JavaScriptTokenKind.RBRACE &&
                peekKind(1) != JavaScriptTokenKind.LPAREN &&
                peekKind(1) != JavaScriptTokenKind.ASSIGN
            ) {
                accessor = currentText(); advance()
            }
            if (match(JavaScriptTokenKind.STAR)) {
                isGen = true
            }
            val computed = kind() == JavaScriptTokenKind.LBRACKET
            val key: JsExpr = if (computed) {
                advance()
                val k = parseAssignmentExpr()
                expect(JavaScriptTokenKind.RBRACKET, "Expected ']'")
                k
            } else {
                val ks = startOffset()
                val ke = endOffset()
                val name = currentText()
                advance()
                JsExpr.Identifier(name, TextRange.of(ks, ke))
            }
            if (kind() == JavaScriptTokenKind.LPAREN) {
                val params = parseParamList()
                val retType = if (isTs && kind() == JavaScriptTokenKind.COLON) parseTypeAnnotation(stopBeforeBrace = true) else null
                val body = parseFunctionBodyBlock(params)
                val fn = JsExpr.FunctionExpr(null, params, body, isAsync = isAsync, isGenerator = isGen, returnType = retType, range = TextRange.of(ps, body.range.end))
                props.add(JsObjectProperty.Property(key, fn, computed, shorthand = false, accessorKind = accessor, range = TextRange.of(ps, body.range.end)))
            } else if (match(JavaScriptTokenKind.COLON)) {
                val value = parseAssignmentExpr()
                props.add(JsObjectProperty.Property(key, value, computed, shorthand = false, accessorKind = accessor, range = TextRange.of(ps, value.range.end)))
            } else if (match(JavaScriptTokenKind.ASSIGN)) {
                val defaultVal = parseAssignmentExpr()
                props.add(JsObjectProperty.Property(key, defaultVal, computed, shorthand = true, accessorKind = accessor, range = TextRange.of(ps, defaultVal.range.end)))
            } else {
                props.add(JsObjectProperty.Property(key, key, computed, shorthand = true, accessorKind = accessor, range = TextRange.of(ps, key.range.end)))
            }
            if (!match(JavaScriptTokenKind.COMMA)) break
        }
        val e = endOffset()
        expect(JavaScriptTokenKind.RBRACE, "Expected '}'")
        return JsExpr.ObjectExpr(props, TextRange.of(s, e))
    }

    private fun parseJsxElement(): JsExpr {
        val s = startOffset()
        expect(JavaScriptTokenKind.LT, "Expected '<'")
        if (match(JavaScriptTokenKind.GT)) {
            val children = parseJsxChildren("")
            return JsExpr.JsxFragment(children, TextRange.of(s, prevEndOffset()))
        }
        val tagName = currentText()
        advance()
        val attrs = ArrayList<JsExpr.JsxAttribute>()
        while (!isEof() && kind() != JavaScriptTokenKind.GT && !(kind() == JavaScriptTokenKind.SLASH && peekKind(1) == JavaScriptTokenKind.GT)) {
            val aStart = startOffset()
            val aName = currentText()
            advance()
            val aVal = if (match(JavaScriptTokenKind.ASSIGN)) {
                if (kind() == JavaScriptTokenKind.LBRACE) {
                    advance()
                    val ex = parseExpression()
                    expect(JavaScriptTokenKind.RBRACE, "Expected '}' in JSX attribute")
                    ex
                } else {
                    parsePrimaryExpr()
                }
            } else null
            attrs.add(JsExpr.JsxAttribute(aName, aVal, TextRange.of(aStart, aVal?.range?.end ?: prevEndOffset())))
        }
        if (match(JavaScriptTokenKind.SLASH)) {
            val e = endOffset()
            expect(JavaScriptTokenKind.GT, "Expected '>'")
            return JsExpr.JsxElement(tagName, attrs, emptyList(), selfClosing = true, range = TextRange.of(s, e))
        }
        expect(JavaScriptTokenKind.GT, "Expected '>'")
        val children = parseJsxChildren(tagName)
        return JsExpr.JsxElement(tagName, attrs, children, selfClosing = false, range = TextRange.of(s, prevEndOffset()))
    }

    private fun parseJsxChildren(tagName: String): List<JsExpr> {
        val children = ArrayList<JsExpr>()
        while (!isEof()) {
            if (kind() == JavaScriptTokenKind.LT && peekKind(1) == JavaScriptTokenKind.SLASH) {
                advance() // <
                advance() // /
                if (tagName.isNotEmpty() && kind() != JavaScriptTokenKind.GT) advance()
                expect(JavaScriptTokenKind.GT, "Expected '>'")
                break
            } else if (kind() == JavaScriptTokenKind.LT) {
                children.add(parseJsxElement())
            } else if (match(JavaScriptTokenKind.LBRACE)) {
                if (kind() != JavaScriptTokenKind.RBRACE) children.add(parseExpression())
                expect(JavaScriptTokenKind.RBRACE, "Expected '}' in JSX expression")
            } else {
                val ts = startOffset()
                val text = currentText()
                advance()
                children.add(JsExpr.JsxText(text, TextRange.of(ts, prevEndOffset())))
            }
        }
        return children
    }
}
