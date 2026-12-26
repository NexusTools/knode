package com.nexustools.knode.ast.cpp.compiler

import com.nexustools.knode.ast.cpp.CppTokenKind
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstDiagnostic
import com.nexustools.knode.ast.model.AstDiagnosticSeverity
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange

/**
 * Recursive-descent + Pratt parser producing a typed [CppTranslationUnit] compiler AST from C++23 tokens.
 */
class CppCompilerParser(
    private val doc: SourceDocument,
    private val tokens: TokenBuffer,
    initialDiagnostics: List<AstDiagnostic> = emptyList()
) {
    private val text: String = doc.text
    private val diagnostics: MutableList<AstDiagnostic> = initialDiagnostics.toMutableList()
    private val sigIndices: IntArray
    private var cursor: Int = 0

    init {
        val list = ArrayList<Int>(tokens.size)
        for (i in 0 until tokens.size) {
            when (tokens.kindAt(i)) {
                CppTokenKind.WHITESPACE,
                CppTokenKind.NEWLINE,
                CppTokenKind.COMMENT,
                CppTokenKind.DOC_COMMENT,
                CppTokenKind.PREPROCESSOR_DIRECTIVE,
                CppTokenKind.PREPROCESSOR_HEADER -> Unit
                else -> list.add(i)
            }
        }
        sigIndices = list.toIntArray()
    }

    fun parseTranslationUnit(): CppTranslationUnit {
        val decls = ArrayList<CppDecl>()
        while (!isAtEnd()) {
            val before = cursor
            val decl = parseTopLevelDeclaration("public")
            if (decl != null) decls.add(decl)
            else if (cursor == before) advance()
        }
        return CppTranslationUnit(decls, diagnostics.toList(), TextRange.of(0, text.length))
    }

    private fun parseTopLevelDeclaration(access: String): CppDecl? {
        if (atKind(CppTokenKind.SEMICOLON)) {
            advance()
            return null
        }
        if (atText("namespace")) return parseNamespace(isInline = false)
        if (atText("inline") && peekText(1) == "namespace") {
            advance()
            return parseNamespace(isInline = true)
        }
        if (atText("using")) return parseUsing()
        if (atText("template")) return parseTemplate(access)
        if (atText("extern") && peekKind(1) == CppTokenKind.STRING) return parseExternLinkage()
        if (atText("class") || atText("struct")) return parseClassDecl(isStruct = atText("struct"))
        if (atText("enum")) return parseEnumDecl()
        if (atText("static_assert")) return parseStaticAssert()
        return parseFunctionOrVarDecl(access)
    }

    private fun parseNamespace(isInline: Boolean): CppDecl.NamespaceDecl {
        val start = curStart()
        advance() // namespace
        val nameRange = curRange()
        val name = if (atKind(CppTokenKind.IDENTIFIER)) {
            val sb = StringBuilder(curText())
            advance()
            while (atKind(CppTokenKind.SCOPE)) {
                advance()
                if (atKind(CppTokenKind.IDENTIFIER)) {
                    sb.append("::").append(curText())
                    advance()
                }
            }
            sb.toString()
        } else null

        val decls = ArrayList<CppDecl>()
        if (atKind(CppTokenKind.LBRACE)) {
            advance()
            while (!isAtEnd() && !atKind(CppTokenKind.RBRACE)) {
                val before = cursor
                val d = parseTopLevelDeclaration("public")
                if (d != null) decls.add(d)
                else if (cursor == before) advance()
            }
            if (atKind(CppTokenKind.RBRACE)) advance()
        }
        return CppDecl.NamespaceDecl(name, isInline, decls, nameRange, TextRange.of(start, prevEnd()))
    }

    private fun parseUsing(): CppDecl.UsingDecl {
        val start = curStart()
        advance() // using
        val isNs = atText("namespace")
        val sb = StringBuilder()
        while (!isAtEnd() && !atKind(CppTokenKind.SEMICOLON)) {
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(curText())
            advance()
        }
        val end = if (atKind(CppTokenKind.SEMICOLON)) advanceEnd() else prevEnd()
        return CppDecl.UsingDecl(sb.toString(), isNs, TextRange.of(start, end))
    }

    private fun parseTemplate(access: String): CppDecl.TemplateDecl? {
        val start = curStart()
        advance() // template
        val params = ArrayList<String>()
        if (atKind(CppTokenKind.LT)) {
            advance()
            var depth = 1
            val current = StringBuilder()
            while (!isAtEnd() && depth > 0) {
                when {
                    atKind(CppTokenKind.LT) -> {
                        depth++
                        current.append('<')
                    }
                    atKind(CppTokenKind.GT) -> {
                        depth--
                        if (depth > 0) current.append('>')
                    }
                    atKind(CppTokenKind.COMMA) && depth == 1 -> {
                        val p = current.toString().trim()
                        if (p.isNotEmpty()) params.add(p)
                        current.clear()
                    }
                    else -> {
                        if (current.isNotEmpty()) current.append(' ')
                        current.append(curText())
                    }
                }
                advance()
            }
            val last = current.toString().trim()
            if (last.isNotEmpty()) params.add(last)
        }
        val inner = parseTopLevelDeclaration(access) ?: return null
        return CppDecl.TemplateDecl(params, inner, TextRange.of(start, inner.range.end))
    }

    private fun parseExternLinkage(): CppDecl.ExternLinkageDecl {
        val start = curStart()
        advance() // extern
        val linkage = if (atKind(CppTokenKind.STRING)) curText().trim('"') else "C"
        if (atKind(CppTokenKind.STRING)) advance()
        val decls = ArrayList<CppDecl>()
        if (atKind(CppTokenKind.LBRACE)) {
            advance()
            while (!isAtEnd() && !atKind(CppTokenKind.RBRACE)) {
                val before = cursor
                val d = parseTopLevelDeclaration("public")
                if (d != null) decls.add(d)
                else if (cursor == before) advance()
            }
            if (atKind(CppTokenKind.RBRACE)) advance()
        } else {
            parseTopLevelDeclaration("public")?.let { decls.add(it) }
        }
        return CppDecl.ExternLinkageDecl(linkage, decls, TextRange.of(start, prevEnd()))
    }

    private fun parseClassDecl(isStruct: Boolean): CppDecl.ClassDecl {
        val start = curStart()
        advance() // class / struct
        val nameRange = curRange()
        val name = if (atKind(CppTokenKind.IDENTIFIER)) {
            val n = curText()
            advance()
            n
        } else null
        val isFinal = atText("final").also { if (it) advance() }

        val bases = ArrayList<CppDecl.BaseClass>()
        if (atKind(CppTokenKind.COLON)) {
            advance()
            while (!isAtEnd() && !atKind(CppTokenKind.LBRACE) && !atKind(CppTokenKind.SEMICOLON)) {
                val bStart = curStart()
                var baseAccess = if (isStruct) "public" else "private"
                var isVirtual = false
                while (atText("public") || atText("protected") || atText("private") || atText("virtual")) {
                    val kw = curText()
                    if (kw == "virtual") isVirtual = true else baseAccess = kw
                    advance()
                }
                val baseType = parseTypeRef() ?: break
                bases.add(CppDecl.BaseClass(baseAccess, isVirtual, baseType, TextRange.of(bStart, baseType.range.end)))
                if (atKind(CppTokenKind.COMMA)) advance() else break
            }
        }

        val members = ArrayList<CppDecl>()
        if (atKind(CppTokenKind.LBRACE)) {
            advance()
            var currentAccess = if (isStruct) "public" else "private"
            while (!isAtEnd() && !atKind(CppTokenKind.RBRACE)) {
                if ((atText("public") || atText("protected") || atText("private")) && peekKind(1) == CppTokenKind.COLON) {
                    currentAccess = curText()
                    advance()
                    advance()
                    continue
                }
                val before = cursor
                val m = parseTopLevelDeclaration(currentAccess)
                if (m != null) members.add(m)
                else if (cursor == before) advance()
            }
            if (atKind(CppTokenKind.RBRACE)) advance()
        }
        val end = if (atKind(CppTokenKind.SEMICOLON)) advanceEnd() else prevEnd()
        return CppDecl.ClassDecl(name, isStruct, isFinal, bases, members, nameRange, TextRange.of(start, end))
    }

    private fun parseEnumDecl(): CppDecl.EnumDecl {
        val start = curStart()
        advance() // enum
        val isScoped = if (atText("class") || atText("struct")) {
            advance()
            true
        } else false
        val nameRange = curRange()
        val name = if (atKind(CppTokenKind.IDENTIFIER)) {
            val n = curText()
            advance()
            n
        } else null
        val underlying = if (atKind(CppTokenKind.COLON)) {
            advance()
            parseTypeRef()
        } else null
        val constants = ArrayList<CppDecl.EnumConstant>()
        if (atKind(CppTokenKind.LBRACE)) {
            advance()
            while (!isAtEnd() && !atKind(CppTokenKind.RBRACE)) {
                if (atKind(CppTokenKind.IDENTIFIER)) {
                    val cStart = curStart()
                    val cName = curText()
                    advance()
                    val valExpr = if (atKind(CppTokenKind.ASSIGN)) {
                        advance()
                        parseExpression(0)
                    } else null
                    constants.add(CppDecl.EnumConstant(cName, valExpr, TextRange.of(cStart, prevEnd())))
                }
                if (atKind(CppTokenKind.COMMA)) advance() else if (!atKind(CppTokenKind.RBRACE)) advance()
            }
            if (atKind(CppTokenKind.RBRACE)) advance()
        }
        val end = if (atKind(CppTokenKind.SEMICOLON)) advanceEnd() else prevEnd()
        return CppDecl.EnumDecl(name, isScoped, underlying, constants, nameRange, TextRange.of(start, end))
    }

    private fun parseStaticAssert(): CppDecl.StaticAssertDecl {
        val start = curStart()
        advance()
        expectKind(CppTokenKind.LPAREN)
        val cond = parseExpression(0) ?: CppExpr.IntLiteral("0", curRange())
        val msg = if (atKind(CppTokenKind.COMMA)) {
            advance()
            if (atKind(CppTokenKind.STRING)) {
                val t = curText()
                advance()
                t
            } else null
        } else null
        expectKind(CppTokenKind.RPAREN)
        val end = if (atKind(CppTokenKind.SEMICOLON)) advanceEnd() else prevEnd()
        return CppDecl.StaticAssertDecl(cond, msg, TextRange.of(start, end))
    }

    private fun parseFunctionOrVarDecl(access: String): CppDecl? {
        val start = curStart()
        var isStatic = false
        var isVirtual = false
        var isConstexpr = false
        while (atText("static") || atText("virtual") || atText("inline") || atText("constexpr") ||
            atText("consteval") || atText("constinit") || atText("explicit") || atText("friend") || atText("extern")
        ) {
            when (curText()) {
                "static" -> isStatic = true
                "virtual" -> isVirtual = true
                "constexpr", "consteval", "constinit" -> isConstexpr = true
            }
            advance()
        }

        // Destructor
        if (atKind(CppTokenKind.TILDE)) {
            advance()
            val nameRange = curRange()
            val name = if (atKind(CppTokenKind.IDENTIFIER)) "~" + curText().also { advance() } else "~"
            val (params, isVariadic) = if (atKind(CppTokenKind.LPAREN)) parseParamList() else emptyList<CppDecl.Param>() to false
            val body = parseOptionalFunctionBody()
            return CppDecl.FunctionDecl(
                name = name, returnType = null, params = params, isVariadic = isVariadic,
                isVirtual = isVirtual, isDestructor = true, access = access, body = body,
                selectionRange = nameRange, range = TextRange.of(start, prevEnd())
            )
        }

        val type = parseTypeRef() ?: run {
            recordError("Expected type or declaration")
            return null
        }
        if (atKind(CppTokenKind.LPAREN) && type is CppTypeRef.ScopedName) {
            // Constructor
            val (params, isVariadic) = parseParamList()
            skipCtorInitializerList()
            val body = parseOptionalFunctionBody()
            return CppDecl.FunctionDecl(
                name = type.parts.last(), returnType = null, params = params, isVariadic = isVariadic,
                isConstructor = true, access = access, body = body,
                selectionRange = type.range, range = TextRange.of(start, prevEnd())
            )
        }

        val isOperator = atText("operator")
        val nameRange = curRange()
        val name = if (isOperator) {
            advance()
            val sb = StringBuilder("operator")
            while (!isAtEnd() && !atKind(CppTokenKind.LPAREN) && !atKind(CppTokenKind.SEMICOLON)) {
                sb.append(curText())
                advance()
            }
            sb.toString()
        } else if (atKind(CppTokenKind.IDENTIFIER)) {
            curText().also { advance() }
        } else {
            skipToSemicolon()
            return null
        }

        if (atKind(CppTokenKind.LPAREN)) {
            val (params, isVariadic) = parseParamList()
            var isConst = false
            var isNoexcept = false
            var isOverride = false
            var isFinal = false
            while (atText("const") || atText("noexcept") || atText("override") || atText("final")) {
                when (curText()) {
                    "const" -> isConst = true
                    "noexcept" -> isNoexcept = true
                    "override" -> isOverride = true
                    "final" -> isFinal = true
                }
                advance()
            }
            val body = parseOptionalFunctionBody()
            return CppDecl.FunctionDecl(
                name = name, returnType = type, params = params, isVariadic = isVariadic,
                isVirtual = isVirtual, isOverride = isOverride, isFinal = isFinal,
                isConst = isConst, isNoexcept = isNoexcept, isStatic = isStatic,
                isOperator = isOperator, access = access, body = body,
                selectionRange = nameRange, range = TextRange.of(start, prevEnd())
            )
        }

        val init = if (atKind(CppTokenKind.ASSIGN)) {
            advance()
            parseExpression(0)
        } else null
        val end = if (atKind(CppTokenKind.SEMICOLON)) advanceEnd() else prevEnd()
        return CppDecl.VarDecl(name, type, init, isStatic, isConstexpr, access, nameRange, TextRange.of(start, end))
    }

    private fun parseOptionalFunctionBody(): CppStmt.Compound? {
        if (atKind(CppTokenKind.ASSIGN)) {
            skipToSemicolon()
            return null
        }
        if (atKind(CppTokenKind.LBRACE)) return parseCompoundStmt()
        if (atKind(CppTokenKind.SEMICOLON)) advance()
        return null
    }

    private fun skipCtorInitializerList() {
        if (!atKind(CppTokenKind.COLON)) return
        while (!isAtEnd() && !atKind(CppTokenKind.LBRACE) && !atKind(CppTokenKind.SEMICOLON)) {
            advance()
        }
    }

    private fun parseTypeRef(): CppTypeRef? {
        val start = curStart()
        val quals = ArrayList<String>()
        while (atText("const") || atText("volatile") || atText("typename")) {
            quals.add(curText())
            advance()
        }

        var base: CppTypeRef = when {
            atText("auto") -> {
                val r = curRange()
                advance()
                CppTypeRef.Auto(r)
            }
            atText("decltype") -> {
                advance()
                expectKind(CppTokenKind.LPAREN)
                val e = parseExpression(0) ?: CppExpr.IntLiteral("0", curRange())
                expectKind(CppTokenKind.RPAREN)
                CppTypeRef.Decltype(e, TextRange.of(start, prevEnd()))
            }
            atKind(CppTokenKind.TYPE_KEYWORD) -> {
                val parts = ArrayList<String>()
                while (atKind(CppTokenKind.TYPE_KEYWORD)) {
                    parts.add(curText())
                    advance()
                }
                CppTypeRef.Primitive(parts.joinToString(" "), TextRange.of(start, prevEnd()))
            }
            atKind(CppTokenKind.SCOPE) || atKind(CppTokenKind.IDENTIFIER) -> {
                val isGlobal = if (atKind(CppTokenKind.SCOPE)) {
                    advance()
                    true
                } else false
                val parts = ArrayList<String>()
                if (atKind(CppTokenKind.IDENTIFIER)) {
                    parts.add(curText())
                    advance()
                }
                while (atKind(CppTokenKind.SCOPE)) {
                    advance()
                    if (atKind(CppTokenKind.IDENTIFIER)) {
                        parts.add(curText())
                        advance()
                    }
                }
                var scoped: CppTypeRef = CppTypeRef.ScopedName(parts, isGlobal, TextRange.of(start, prevEnd()))
                if (atKind(CppTokenKind.LT)) {
                    val args = parseTemplateArgs()
                    scoped = CppTypeRef.TemplateInstance(scoped, args, TextRange.of(start, prevEnd()))
                }
                scoped
            }
            else -> return null
        }

        if (quals.isNotEmpty()) {
            base = CppTypeRef.Qualified(quals, base, TextRange.of(start, prevEnd()))
        }

        while (true) {
            when {
                atKind(CppTokenKind.STAR) -> {
                    advance()
                    base = CppTypeRef.Pointer(base, emptyList(), TextRange.of(start, prevEnd()))
                }
                atKind(CppTokenKind.AMP) -> {
                    advance()
                    base = CppTypeRef.LValueRef(base, TextRange.of(start, prevEnd()))
                }
                atText("&&") -> {
                    advance()
                    base = CppTypeRef.RValueRef(base, TextRange.of(start, prevEnd()))
                }
                else -> break
            }
        }
        return base
    }

    private fun parseTemplateArgs(): List<CppTypeRef> {
        val args = ArrayList<CppTypeRef>()
        if (!atKind(CppTokenKind.LT)) return args
        advance()
        while (!isAtEnd() && !atKind(CppTokenKind.GT) && !atKind(CppTokenKind.RSHIFT)) {
            val t = parseTypeRef()
            if (t != null) args.add(t)
            if (atKind(CppTokenKind.COMMA)) advance() else break
        }
        if (atKind(CppTokenKind.GT) || atKind(CppTokenKind.RSHIFT)) advance()
        return args
    }

    private fun parseParamList(): Pair<List<CppDecl.Param>, Boolean> {
        val params = ArrayList<CppDecl.Param>()
        var isVariadic = false
        expectKind(CppTokenKind.LPAREN)
        while (!isAtEnd() && !atKind(CppTokenKind.RPAREN)) {
            if (atKind(CppTokenKind.ELLIPSIS)) {
                isVariadic = true
                advance()
                break
            }
            val pStart = curStart()
            val t = parseTypeRef() ?: break
            val name = if (atKind(CppTokenKind.IDENTIFIER)) curText().also { advance() } else null
            val defVal = if (atKind(CppTokenKind.ASSIGN)) {
                advance()
                parseExpression(0)
            } else null
            params.add(CppDecl.Param(name, t, defVal, TextRange.of(pStart, prevEnd())))
            if (atKind(CppTokenKind.COMMA)) advance() else break
        }
        expectKind(CppTokenKind.RPAREN)
        return params to isVariadic
    }

    private fun parseCompoundStmt(): CppStmt.Compound {
        val start = curStart()
        expectKind(CppTokenKind.LBRACE)
        val stmts = ArrayList<CppStmt>()
        while (!isAtEnd() && !atKind(CppTokenKind.RBRACE)) {
            val before = cursor
            val stmt = parseStatement()
            if (stmt != null) stmts.add(stmt)
            if (cursor == before) advance()
        }
        val end = if (atKind(CppTokenKind.RBRACE)) advanceEnd() else prevEnd()
        return CppStmt.Compound(stmts, TextRange.of(start, end))
    }

    private fun parseStatement(): CppStmt? {
        if (atKind(CppTokenKind.LBRACE)) return parseCompoundStmt()
        if (atKind(CppTokenKind.SEMICOLON)) {
            val r = curRange()
            advance()
            return CppStmt.Empty(r)
        }
        if (atText("if")) return parseIfStmt()
        if (atText("while")) return parseWhileStmt()
        if (atText("for")) return parseForStmt()
        if (atText("try")) return parseTryCatch()
        if (atText("throw")) {
            val start = curStart()
            advance()
            val expr = if (!atKind(CppTokenKind.SEMICOLON)) parseExpression(0) else null
            val end = if (atKind(CppTokenKind.SEMICOLON)) advanceEnd() else prevEnd()
            return CppStmt.Throw(expr, TextRange.of(start, end))
        }
        if (atText("return")) {
            val start = curStart()
            advance()
            val value = if (!atKind(CppTokenKind.SEMICOLON)) parseExpression(0) else null
            val end = if (atKind(CppTokenKind.SEMICOLON)) advanceEnd() else prevEnd()
            return CppStmt.Return(value, TextRange.of(start, end))
        }
        if (atText("break")) {
            val start = curStart()
            advance()
            val end = if (atKind(CppTokenKind.SEMICOLON)) advanceEnd() else prevEnd()
            return CppStmt.Break(TextRange.of(start, end))
        }
        if (atText("continue")) {
            val start = curStart()
            advance()
            val end = if (atKind(CppTokenKind.SEMICOLON)) advanceEnd() else prevEnd()
            return CppStmt.Continue(TextRange.of(start, end))
        }
        val expr = parseExpression(0) ?: return null
        val end = if (atKind(CppTokenKind.SEMICOLON)) advanceEnd() else expr.range.end
        return CppStmt.ExprStmt(expr, TextRange.of(expr.range.start, end))
    }

    private fun parseIfStmt(): CppStmt {
        val start = curStart()
        advance()
        val isConstexpr = if (atText("constexpr")) {
            advance()
            true
        } else false
        expectKind(CppTokenKind.LPAREN)
        val cond = parseExpression(0) ?: CppExpr.IntLiteral("0", curRange())
        expectKind(CppTokenKind.RPAREN)
        val thenBranch = parseStatement() ?: CppStmt.Empty(curRange())
        val elseBranch = if (atText("else")) {
            advance()
            parseStatement()
        } else null
        val range = TextRange.of(start, elseBranch?.range?.end ?: thenBranch.range.end)
        return if (isConstexpr) CppStmt.ConstexprIf(cond, thenBranch, elseBranch, range)
        else CppStmt.If(cond, thenBranch, elseBranch, range)
    }

    private fun parseWhileStmt(): CppStmt.While {
        val start = curStart()
        advance()
        expectKind(CppTokenKind.LPAREN)
        val cond = parseExpression(0) ?: CppExpr.IntLiteral("0", curRange())
        expectKind(CppTokenKind.RPAREN)
        val body = parseStatement() ?: CppStmt.Empty(curRange())
        return CppStmt.While(cond, body, TextRange.of(start, body.range.end))
    }

    private fun parseForStmt(): CppStmt {
        val start = curStart()
        advance()
        expectKind(CppTokenKind.LPAREN)
        val varType = parseTypeRef()
        if (varType != null && atKind(CppTokenKind.IDENTIFIER)) {
            val varName = curText()
            advance()
            if (atKind(CppTokenKind.COLON)) {
                advance()
                val iterable = parseExpression(0) ?: CppExpr.IntLiteral("0", curRange())
                expectKind(CppTokenKind.RPAREN)
                val body = parseStatement() ?: CppStmt.Empty(curRange())
                return CppStmt.RangeFor(varName, varType, iterable, body, TextRange.of(start, body.range.end))
            }
        }
        while (!isAtEnd() && !atKind(CppTokenKind.RPAREN)) advance()
        if (atKind(CppTokenKind.RPAREN)) advance()
        val body = parseStatement() ?: CppStmt.Empty(curRange())
        return CppStmt.For(null, null, null, body, TextRange.of(start, body.range.end))
    }

    private fun parseTryCatch(): CppStmt.TryCatch {
        val start = curStart()
        advance() // try
        val tryBody = parseCompoundStmt()
        val catches = ArrayList<CppStmt.CatchClause>()
        while (atText("catch")) {
            val cStart = curStart()
            advance()
            val decl = if (atKind(CppTokenKind.LPAREN)) {
                advance()
                val sb = StringBuilder()
                while (!isAtEnd() && !atKind(CppTokenKind.RPAREN)) {
                    if (sb.isNotEmpty()) sb.append(' ')
                    sb.append(curText())
                    advance()
                }
                if (atKind(CppTokenKind.RPAREN)) advance()
                sb.toString()
            } else null
            val body = parseCompoundStmt()
            catches.add(CppStmt.CatchClause(decl, body, TextRange.of(cStart, body.range.end)))
        }
        return CppStmt.TryCatch(tryBody, catches, TextRange.of(start, prevEnd()))
    }

    private fun parseExpression(minPrec: Int): CppExpr? {
        var left = parsePrimary() ?: return null
        while (!isAtEnd()) {
            when {
                atKind(CppTokenKind.LPAREN) -> {
                    advance()
                    val args = ArrayList<CppExpr>()
                    while (!isAtEnd() && !atKind(CppTokenKind.RPAREN)) {
                        val a = parseExpression(0)
                        if (a != null) args.add(a)
                        if (atKind(CppTokenKind.COMMA)) advance() else break
                    }
                    val end = if (atKind(CppTokenKind.RPAREN)) advanceEnd() else prevEnd()
                    left = CppExpr.Call(left, args, TextRange.of(left.range.start, end))
                    continue
                }
                atKind(CppTokenKind.LBRACKET) -> {
                    advance()
                    val idx = parseExpression(0) ?: CppExpr.IntLiteral("0", curRange())
                    val end = if (atKind(CppTokenKind.RBRACKET)) advanceEnd() else prevEnd()
                    left = CppExpr.Index(left, idx, TextRange.of(left.range.start, end))
                    continue
                }
                atKind(CppTokenKind.DOT) || atKind(CppTokenKind.ARROW) -> {
                    val isArrow = atKind(CppTokenKind.ARROW)
                    advance()
                    val member = if (atKind(CppTokenKind.IDENTIFIER)) curText().also { advance() } else ""
                    left = CppExpr.Member(left, member, isArrow, TextRange.of(left.range.start, prevEnd()))
                    continue
                }
            }
            val op = curText()
            val prec = binaryPrecedence(op)
            if (prec < minPrec || prec == 0) break
            val isRight = op == "=" || (op.endsWith("=") && op != "==" && op != "!=" && op != "<=" && op != ">=")
            advance()
            val right = parseExpression(if (isRight) prec else prec + 1) ?: break
            left = if (isRight) CppExpr.Assign(op, left, right, TextRange.of(left.range.start, right.range.end))
            else CppExpr.Binary(op, left, right, TextRange.of(left.range.start, right.range.end))
        }
        return left
    }

    private fun parsePrimary(): CppExpr? {
        if (isAtEnd()) return null
        val start = curStart()
        val kind = curKind()
        val t = curText()
        return when {
            kind == CppTokenKind.NUMBER -> {
                advance()
                if (t.contains('.') || t.contains('e', true)) CppExpr.FloatLiteral(t, TextRange.of(start, prevEnd()))
                else CppExpr.IntLiteral(t, TextRange.of(start, prevEnd()))
            }
            kind == CppTokenKind.STRING || kind == CppTokenKind.RAW_STRING -> {
                advance()
                CppExpr.StringLiteral(t, TextRange.of(start, prevEnd()))
            }
            kind == CppTokenKind.CHAR_LITERAL -> {
                advance()
                CppExpr.CharLiteral(t, TextRange.of(start, prevEnd()))
            }
            t == "true" || t == "false" -> {
                advance()
                CppExpr.BoolLiteral(t == "true", TextRange.of(start, prevEnd()))
            }
            t == "nullptr" -> {
                advance()
                CppExpr.NullPtrLiteral(TextRange.of(start, prevEnd()))
            }
            t == "this" -> {
                advance()
                CppExpr.ThisExpr(TextRange.of(start, prevEnd()))
            }
            t in CAST_OPS -> {
                advance()
                val target = if (atKind(CppTokenKind.LT)) {
                    advance()
                    val ty = parseTypeRef() ?: CppTypeRef.Auto(curRange())
                    if (atKind(CppTokenKind.GT)) advance()
                    ty
                } else CppTypeRef.Auto(curRange())
                expectKind(CppTokenKind.LPAREN)
                val expr = parseExpression(0) ?: CppExpr.IntLiteral("0", curRange())
                expectKind(CppTokenKind.RPAREN)
                CppExpr.CastExpr(t, target, expr, TextRange.of(start, prevEnd()))
            }
            t == "new" -> {
                advance()
                val ty = parseTypeRef() ?: CppTypeRef.Auto(curRange())
                val args = ArrayList<CppExpr>()
                if (atKind(CppTokenKind.LPAREN)) {
                    advance()
                    while (!isAtEnd() && !atKind(CppTokenKind.RPAREN)) {
                        parseExpression(0)?.let { args.add(it) }
                        if (atKind(CppTokenKind.COMMA)) advance() else break
                    }
                    if (atKind(CppTokenKind.RPAREN)) advance()
                }
                CppExpr.NewExpr(ty, args, TextRange.of(start, prevEnd()))
            }
            t == "delete" -> {
                advance()
                val isArray = if (atKind(CppTokenKind.LBRACKET)) {
                    advance()
                    if (atKind(CppTokenKind.RBRACKET)) advance()
                    true
                } else false
                val target = parsePrimary() ?: CppExpr.NullPtrLiteral(curRange())
                CppExpr.DeleteExpr(target, isArray, TextRange.of(start, target.range.end))
            }
            kind == CppTokenKind.LBRACKET -> {
                advance()
                val cap = StringBuilder()
                while (!isAtEnd() && !atKind(CppTokenKind.RBRACKET)) {
                    cap.append(curText())
                    advance()
                }
                if (atKind(CppTokenKind.RBRACKET)) advance()
                val params = if (atKind(CppTokenKind.LPAREN)) parseParamList().first else emptyList()
                val body = if (atKind(CppTokenKind.LBRACE)) parseCompoundStmt() else CppStmt.Compound(emptyList(), curRange())
                CppExpr.Lambda(cap.toString(), params, body, TextRange.of(start, body.range.end))
            }
            kind == CppTokenKind.SCOPE || kind == CppTokenKind.IDENTIFIER -> {
                val isGlobal = if (atKind(CppTokenKind.SCOPE)) {
                    advance()
                    true
                } else false
                val parts = ArrayList<String>()
                if (atKind(CppTokenKind.IDENTIFIER)) {
                    parts.add(curText())
                    advance()
                }
                while (atKind(CppTokenKind.SCOPE)) {
                    advance()
                    if (atKind(CppTokenKind.IDENTIFIER)) {
                        parts.add(curText())
                        advance()
                    }
                }
                if (parts.size == 1 && !isGlobal) CppExpr.Identifier(parts[0], TextRange.of(start, prevEnd()))
                else CppExpr.ScopeResolution(parts, isGlobal, TextRange.of(start, prevEnd()))
            }
            kind == CppTokenKind.LPAREN -> {
                advance()
                val e = parseExpression(0)
                expectKind(CppTokenKind.RPAREN)
                e
            }
            else -> null
        }
    }

    private fun binaryPrecedence(op: String): Int = when (op) {
        "=", "+=", "-=", "*=", "/=", "%=" -> 1
        "||" -> 3
        "&&" -> 4
        "|" -> 5
        "^" -> 6
        "&" -> 7
        "==", "!=" -> 8
        "<", "<=", ">", ">=", "<=>" -> 9
        "<<", ">>" -> 10
        "+", "-" -> 11
        "*", "/", "%" -> 12
        else -> 0
    }

    private fun skipToSemicolon() {
        while (!isAtEnd() && !atKind(CppTokenKind.SEMICOLON)) advance()
        if (atKind(CppTokenKind.SEMICOLON)) advance()
    }

    private fun isAtEnd(): Boolean = cursor >= sigIndices.size
    private fun curKind(): Int = if (isAtEnd()) CppTokenKind.EOF else tokens.kindAt(sigIndices[cursor])
    private fun peekKind(offset: Int): Int {
        val idx = cursor + offset
        return if (idx >= 0 && idx < sigIndices.size) tokens.kindAt(sigIndices[idx]) else CppTokenKind.EOF
    }
    private fun peekText(offset: Int): String {
        val idx = cursor + offset
        return if (idx >= 0 && idx < sigIndices.size) {
            text.substring(tokens.startAt(sigIndices[idx]), tokens.endAt(sigIndices[idx]))
        } else ""
    }
    private fun curStart(): Int = if (isAtEnd()) text.length else tokens.startAt(sigIndices[cursor])
    private fun prevEnd(): Int = if (cursor == 0) 0 else tokens.endAt(sigIndices[cursor - 1])
    private fun curRange(): TextRange =
        if (isAtEnd()) TextRange.of(text.length, text.length)
        else TextRange.of(tokens.startAt(sigIndices[cursor]), tokens.endAt(sigIndices[cursor]))
    private fun curText(): String =
        if (isAtEnd()) "" else text.substring(tokens.startAt(sigIndices[cursor]), tokens.endAt(sigIndices[cursor]))
    private fun atKind(kind: Int): Boolean = curKind() == kind
    private fun atText(expected: String): Boolean = !isAtEnd() && curText() == expected
    private fun advance() {
        if (!isAtEnd()) cursor++
    }
    private fun advanceEnd(): Int {
        val end = if (isAtEnd()) text.length else tokens.endAt(sigIndices[cursor])
        advance()
        return end
    }
    private fun expectKind(kind: Int) {
        if (atKind(kind)) advance()
    }

    private fun recordError(message: String) {
        diagnostics.add(
            AstDiagnostic(
                severity = AstDiagnosticSeverity.ERROR,
                code = "CPP_PARSE_ERROR",
                message = message,
                range = curRange()
            )
        )
    }

    companion object {
        private val CAST_OPS = setOf("static_cast", "dynamic_cast", "reinterpret_cast", "const_cast")
    }
}
