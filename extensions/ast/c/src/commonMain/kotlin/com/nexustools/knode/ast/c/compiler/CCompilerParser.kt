package com.nexustools.knode.ast.c.compiler

import com.nexustools.knode.ast.c.CTokenKind
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstDiagnostic
import com.nexustools.knode.ast.model.AstDiagnosticSeverity
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange

/**
 * Recursive-descent + Pratt parser producing a typed [CTranslationUnit] compiler AST from C23 tokens.
 */
class CCompilerParser(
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
                CTokenKind.WHITESPACE,
                CTokenKind.NEWLINE,
                CTokenKind.COMMENT,
                CTokenKind.DOC_COMMENT,
                CTokenKind.PREPROCESSOR_DIRECTIVE,
                CTokenKind.PREPROCESSOR_HEADER -> Unit
                else -> list.add(i)
            }
        }
        sigIndices = list.toIntArray()
    }

    fun parseTranslationUnit(): CTranslationUnit {
        val decls = ArrayList<CDecl>()
        while (!isAtEnd()) {
            val before = cursor
            val decl = parseTopLevelDeclaration()
            if (decl != null) {
                decls.add(decl)
            } else if (cursor == before) {
                advance()
            }
        }
        return CTranslationUnit(
            declarations = decls,
            diagnostics = diagnostics.toList(),
            range = TextRange.of(0, text.length)
        )
    }

    private fun parseTopLevelDeclaration(): CDecl? {
        if (atText("static_assert") || atText("_Static_assert")) {
            return parseStaticAssert()
        }
        if (atText("typedef")) {
            return parseTypedef()
        }
        if (atKind(CTokenKind.SEMICOLON)) {
            advance()
            return null
        }

        val startOffset = curStart()
        var storageClass: String? = null
        var isInline = false
        while (atText("extern") || atText("static") || atText("register") || atText("auto") ||
            atText("thread_local") || atText("_Thread_local") || atText("inline") || atText("_Noreturn")
        ) {
            val kw = curText()
            if (kw == "inline") isInline = true
            else if (storageClass == null) storageClass = kw
            advance()
        }

        val baseType = parseTypeSpecifier() ?: run {
            recordError("Expected declaration specifier")
            return null
        }

        if (atKind(CTokenKind.SEMICOLON)) {
            val end = advanceEnd()
            return when (baseType) {
                is CTypeRef.StructRef -> CDecl.StructDecl(baseType.name, emptyList(), false, baseType.range, TextRange.of(startOffset, end))
                is CTypeRef.UnionRef -> CDecl.UnionDecl(baseType.name, emptyList(), false, baseType.range, TextRange.of(startOffset, end))
                is CTypeRef.EnumRef -> CDecl.EnumDecl(baseType.name, emptyList(), false, baseType.range, TextRange.of(startOffset, end))
                else -> null
            }
        }

        val (declType, name, nameRange) = parseDeclarator(baseType)
        if (name == null) {
            skipToSemicolon()
            return null
        }

        if (atKind(CTokenKind.LPAREN)) {
            val (params, isVariadic) = parseParameterList()
            val body = if (atKind(CTokenKind.LBRACE)) parseCompoundStmt() else null
            val end = if (body != null) body.range.end else {
                if (atKind(CTokenKind.SEMICOLON)) advanceEnd() else curStart()
            }
            return CDecl.FunctionDecl(
                name = name,
                returnType = declType,
                params = params,
                isVariadic = isVariadic,
                storageClass = storageClass,
                isInline = isInline,
                body = body,
                selectionRange = nameRange,
                range = TextRange.of(startOffset, end)
            )
        }

        val arrayType = parseArraySuffixes(declType)
        val initializer = if (atKind(CTokenKind.ASSIGN)) {
            advance()
            parseExpression(0)
        } else null
        val end = if (atKind(CTokenKind.SEMICOLON)) advanceEnd() else curStart()
        return CDecl.VarDecl(
            name = name,
            type = arrayType,
            initializer = initializer,
            storageClass = storageClass,
            selectionRange = nameRange,
            range = TextRange.of(startOffset, end)
        )
    }

    private fun parseStaticAssert(): CDecl.StaticAssertDecl {
        val start = curStart()
        advance()
        expectKind(CTokenKind.LPAREN)
        val cond = parseExpression(0) ?: CExpr.IntLiteral("0", TextRange.of(curStart(), curStart()))
        val msg = if (atKind(CTokenKind.COMMA)) {
            advance()
            if (atKind(CTokenKind.STRING)) {
                val t = curText()
                advance()
                t
            } else null
        } else null
        expectKind(CTokenKind.RPAREN)
        val end = if (atKind(CTokenKind.SEMICOLON)) advanceEnd() else curStart()
        return CDecl.StaticAssertDecl(cond, msg, TextRange.of(start, end))
    }

    private fun parseTypedef(): CDecl.TypedefDecl? {
        val start = curStart()
        advance() // typedef
        val base = parseTypeSpecifier() ?: return null
        val (type, name, nameRange) = parseDeclarator(base)
        val finalType = parseArraySuffixes(type)
        val end = if (atKind(CTokenKind.SEMICOLON)) advanceEnd() else curStart()
        if (name == null) return null
        return CDecl.TypedefDecl(name, finalType, nameRange, TextRange.of(start, end))
    }

    private fun parseTypeSpecifier(): CTypeRef? {
        val start = curStart()
        val qualifiers = ArrayList<String>()
        while (atText("const") || atText("volatile") || atText("restrict") || atText("_Atomic")) {
            qualifiers.add(curText())
            advance()
        }

        val base: CTypeRef = when {
            atText("struct") -> parseStructOrUnionRef(isStruct = true)
            atText("union") -> parseStructOrUnionRef(isStruct = false)
            atText("enum") -> parseEnumRef()
            atKind(CTokenKind.TYPE_KEYWORD) -> {
                val parts = ArrayList<String>()
                while (atKind(CTokenKind.TYPE_KEYWORD)) {
                    parts.add(curText())
                    advance()
                }
                CTypeRef.Primitive(parts.joinToString(" "), TextRange.of(start, prevEnd()))
            }
            atKind(CTokenKind.IDENTIFIER) -> {
                val name = curText()
                val r = curRange()
                advance()
                CTypeRef.TypedefRef(name, r)
            }
            else -> return null
        }

        while (atText("const") || atText("volatile") || atText("restrict")) {
            qualifiers.add(curText())
            advance()
        }

        return if (qualifiers.isEmpty()) base else CTypeRef.Qualified(qualifiers, base, TextRange.of(start, prevEnd()))
    }

    private fun parseStructOrUnionRef(isStruct: Boolean): CTypeRef {
        val start = curStart()
        advance() // struct/union
        var name = ""
        if (atKind(CTokenKind.IDENTIFIER)) {
            name = curText()
            advance()
        }
        if (atKind(CTokenKind.LBRACE)) {
            skipBalancedBraces()
        }
        val range = TextRange.of(start, prevEnd())
        return if (isStruct) CTypeRef.StructRef(name, range) else CTypeRef.UnionRef(name, range)
    }

    private fun parseEnumRef(): CTypeRef {
        val start = curStart()
        advance() // enum
        var name = ""
        if (atKind(CTokenKind.IDENTIFIER)) {
            name = curText()
            advance()
        }
        if (atKind(CTokenKind.LBRACE)) {
            skipBalancedBraces()
        }
        return CTypeRef.EnumRef(name, TextRange.of(start, prevEnd()))
    }

    private fun parseDeclarator(baseType: CTypeRef): Triple<CTypeRef, String?, TextRange> {
        var type = baseType
        while (atKind(CTokenKind.STAR)) {
            val starStart = curStart()
            advance()
            val ptrQuals = ArrayList<String>()
            while (atText("const") || atText("volatile") || atText("restrict")) {
                ptrQuals.add(curText())
                advance()
            }
            type = CTypeRef.Pointer(type, ptrQuals, TextRange.of(starStart, prevEnd()))
        }
        val nameRange = curRange()
        val name = if (atKind(CTokenKind.IDENTIFIER)) {
            val n = curText()
            advance()
            n
        } else null
        return Triple(type, name, nameRange)
    }

    private fun parseArraySuffixes(baseType: CTypeRef): CTypeRef {
        var type = baseType
        while (atKind(CTokenKind.LBRACKET)) {
            val start = curStart()
            advance()
            val size = if (!atKind(CTokenKind.RBRACKET)) parseExpression(0) else null
            val end = if (atKind(CTokenKind.RBRACKET)) advanceEnd() else curStart()
            type = CTypeRef.Array(type, size, TextRange.of(start, end))
        }
        return type
    }

    private fun parseParameterList(): Pair<List<CDecl.Param>, Boolean> {
        val params = ArrayList<CDecl.Param>()
        var isVariadic = false
        expectKind(CTokenKind.LPAREN)
        if (atKind(CTokenKind.RPAREN)) {
            advance()
            return params to false
        }
        if (atText("void") && peekKind(1) == CTokenKind.RPAREN) {
            advance()
            advance()
            return params to false
        }
        while (!isAtEnd() && !atKind(CTokenKind.RPAREN)) {
            if (atKind(CTokenKind.ELLIPSIS)) {
                isVariadic = true
                advance()
                break
            }
            val pStart = curStart()
            val base = parseTypeSpecifier() ?: break
            val (type, name, _) = parseDeclarator(base)
            val finalType = parseArraySuffixes(type)
            params.add(CDecl.Param(name, finalType, TextRange.of(pStart, prevEnd())))
            if (atKind(CTokenKind.COMMA)) advance() else break
        }
        expectKind(CTokenKind.RPAREN)
        return params to isVariadic
    }

    private fun parseCompoundStmt(): CStmt.Compound {
        val start = curStart()
        expectKind(CTokenKind.LBRACE)
        val stmts = ArrayList<CStmt>()
        while (!isAtEnd() && !atKind(CTokenKind.RBRACE)) {
            val before = cursor
            val stmt = parseStatement()
            if (stmt != null) stmts.add(stmt)
            if (cursor == before) advance()
        }
        val end = if (atKind(CTokenKind.RBRACE)) advanceEnd() else curStart()
        return CStmt.Compound(stmts, TextRange.of(start, end))
    }

    private fun parseStatement(): CStmt? {
        if (atKind(CTokenKind.LBRACE)) return parseCompoundStmt()
        if (atKind(CTokenKind.SEMICOLON)) {
            val r = curRange()
            advance()
            return CStmt.Empty(r)
        }
        if (atText("if")) return parseIfStmt()
        if (atText("while")) return parseWhileStmt()
        if (atText("do")) return parseDoWhileStmt()
        if (atText("for")) return parseForStmt()
        if (atText("switch")) return parseSwitchStmt()
        if (atText("case")) return parseCaseStmt()
        if (atText("default")) return parseDefaultStmt()
        if (atText("return")) {
            val start = curStart()
            advance()
            val value = if (!atKind(CTokenKind.SEMICOLON)) parseExpression(0) else null
            val end = if (atKind(CTokenKind.SEMICOLON)) advanceEnd() else curStart()
            return CStmt.Return(value, TextRange.of(start, end))
        }
        if (atText("break")) {
            val start = curStart()
            advance()
            val end = if (atKind(CTokenKind.SEMICOLON)) advanceEnd() else curStart()
            return CStmt.Break(TextRange.of(start, end))
        }
        if (atText("continue")) {
            val start = curStart()
            advance()
            val end = if (atKind(CTokenKind.SEMICOLON)) advanceEnd() else curStart()
            return CStmt.Continue(TextRange.of(start, end))
        }
        if (atText("goto")) {
            val start = curStart()
            advance()
            val label = if (atKind(CTokenKind.IDENTIFIER)) {
                val n = curText()
                advance()
                n
            } else ""
            val end = if (atKind(CTokenKind.SEMICOLON)) advanceEnd() else curStart()
            return CStmt.Goto(label, TextRange.of(start, end))
        }
        if (atKind(CTokenKind.IDENTIFIER) && peekKind(1) == CTokenKind.COLON) {
            val start = curStart()
            val name = curText()
            advance()
            advance()
            val inner = parseStatement() ?: CStmt.Empty(curRange())
            return CStmt.Label(name, inner, TextRange.of(start, inner.range.end))
        }
        if (looksLikeLocalDeclaration()) {
            val start = curStart()
            val decl = parseTopLevelDeclaration() ?: return null
            return CStmt.DeclStmt(decl, TextRange.of(start, decl.range.end))
        }
        val expr = parseExpression(0) ?: return null
        val end = if (atKind(CTokenKind.SEMICOLON)) advanceEnd() else expr.range.end
        return CStmt.ExprStmt(expr, TextRange.of(expr.range.start, end))
    }

    private fun looksLikeLocalDeclaration(): Boolean =
        atKind(CTokenKind.TYPE_KEYWORD) ||
            atText("const") || atText("volatile") || atText("static") ||
            atText("extern") || atText("register") || atText("auto") ||
            atText("struct") || atText("union") || atText("enum") || atText("typedef") ||
            (atKind(CTokenKind.IDENTIFIER) && peekKind(1) == CTokenKind.IDENTIFIER)

    private fun parseIfStmt(): CStmt.If {
        val start = curStart()
        advance()
        expectKind(CTokenKind.LPAREN)
        val cond = parseExpression(0) ?: CExpr.IntLiteral("0", curRange())
        expectKind(CTokenKind.RPAREN)
        val thenBranch = parseStatement() ?: CStmt.Empty(curRange())
        val elseBranch = if (atText("else")) {
            advance()
            parseStatement()
        } else null
        return CStmt.If(cond, thenBranch, elseBranch, TextRange.of(start, elseBranch?.range?.end ?: thenBranch.range.end))
    }

    private fun parseWhileStmt(): CStmt.While {
        val start = curStart()
        advance()
        expectKind(CTokenKind.LPAREN)
        val cond = parseExpression(0) ?: CExpr.IntLiteral("0", curRange())
        expectKind(CTokenKind.RPAREN)
        val body = parseStatement() ?: CStmt.Empty(curRange())
        return CStmt.While(cond, body, TextRange.of(start, body.range.end))
    }

    private fun parseDoWhileStmt(): CStmt.DoWhile {
        val start = curStart()
        advance()
        val body = parseStatement() ?: CStmt.Empty(curRange())
        if (atText("while")) advance()
        expectKind(CTokenKind.LPAREN)
        val cond = parseExpression(0) ?: CExpr.IntLiteral("0", curRange())
        expectKind(CTokenKind.RPAREN)
        val end = if (atKind(CTokenKind.SEMICOLON)) advanceEnd() else cond.range.end
        return CStmt.DoWhile(body, cond, TextRange.of(start, end))
    }

    private fun parseForStmt(): CStmt.For {
        val start = curStart()
        advance()
        expectKind(CTokenKind.LPAREN)
        val init: CStmt? = if (atKind(CTokenKind.SEMICOLON)) {
            advance()
            null
        } else if (looksLikeLocalDeclaration()) {
            val decl = parseTopLevelDeclaration()
            if (decl != null) CStmt.DeclStmt(decl, decl.range) else null
        } else {
            val e = parseExpression(0)
            if (atKind(CTokenKind.SEMICOLON)) advance()
            if (e != null) CStmt.ExprStmt(e, e.range) else null
        }
        val cond = if (!atKind(CTokenKind.SEMICOLON)) parseExpression(0) else null
        if (atKind(CTokenKind.SEMICOLON)) advance()
        val update = if (!atKind(CTokenKind.RPAREN)) parseExpression(0) else null
        expectKind(CTokenKind.RPAREN)
        val body = parseStatement() ?: CStmt.Empty(curRange())
        return CStmt.For(init, cond, update, body, TextRange.of(start, body.range.end))
    }

    private fun parseSwitchStmt(): CStmt.Switch {
        val start = curStart()
        advance()
        expectKind(CTokenKind.LPAREN)
        val cond = parseExpression(0) ?: CExpr.IntLiteral("0", curRange())
        expectKind(CTokenKind.RPAREN)
        val body = parseStatement() ?: CStmt.Empty(curRange())
        return CStmt.Switch(cond, body, TextRange.of(start, body.range.end))
    }

    private fun parseCaseStmt(): CStmt.Case {
        val start = curStart()
        advance()
        val value = parseExpression(0)
        expectKind(CTokenKind.COLON)
        val body = parseStatement() ?: CStmt.Empty(curRange())
        return CStmt.Case(value, body, TextRange.of(start, body.range.end))
    }

    private fun parseDefaultStmt(): CStmt.Case {
        val start = curStart()
        advance()
        expectKind(CTokenKind.COLON)
        val body = parseStatement() ?: CStmt.Empty(curRange())
        return CStmt.Case(null, body, TextRange.of(start, body.range.end))
    }

    private fun parseExpression(minPrec: Int): CExpr? {
        var left = parsePrefixOrPrimary() ?: return null
        while (!isAtEnd()) {
            // Postfix operators
            when {
                atKind(CTokenKind.LPAREN) -> {
                    advance()
                    val args = ArrayList<CExpr>()
                    while (!isAtEnd() && !atKind(CTokenKind.RPAREN)) {
                        val arg = parseExpression(0)
                        if (arg != null) args.add(arg)
                        if (atKind(CTokenKind.COMMA)) advance() else break
                    }
                    val end = if (atKind(CTokenKind.RPAREN)) advanceEnd() else curStart()
                    left = CExpr.Call(left, args, TextRange.of(left.range.start, end))
                    continue
                }
                atKind(CTokenKind.LBRACKET) -> {
                    advance()
                    val index = parseExpression(0) ?: CExpr.IntLiteral("0", curRange())
                    val end = if (atKind(CTokenKind.RBRACKET)) advanceEnd() else curStart()
                    left = CExpr.Index(left, index, TextRange.of(left.range.start, end))
                    continue
                }
                atKind(CTokenKind.DOT) || atKind(CTokenKind.ARROW) -> {
                    val isArrow = atKind(CTokenKind.ARROW)
                    advance()
                    val member = if (atKind(CTokenKind.IDENTIFIER)) curText() else ""
                    val end = prevEnd()
                    if (atKind(CTokenKind.IDENTIFIER)) advance()
                    left = CExpr.Member(left, member, isArrow, TextRange.of(left.range.start, maxOf(end, prevEnd())))
                    continue
                }
                atText("++") || atText("--") -> {
                    val op = curText()
                    val end = advanceEnd()
                    left = CExpr.Unary(op, left, isPostfix = true, TextRange.of(left.range.start, end))
                    continue
                }
            }

            if (atKind(CTokenKind.QUESTION) && minPrec <= 2) {
                advance()
                val thenExpr = parseExpression(0) ?: break
                expectKind(CTokenKind.COLON)
                val elseExpr = parseExpression(2) ?: break
                left = CExpr.Ternary(left, thenExpr, elseExpr, TextRange.of(left.range.start, elseExpr.range.end))
                continue
            }

            val op = curText()
            val prec = binaryPrecedence(op)
            if (prec < minPrec || prec == 0) break
            val isRightAssoc = op == "=" || op.endsWith("=") && op != "==" && op != "!=" && op != "<=" && op != ">="
            advance()
            val right = parseExpression(if (isRightAssoc) prec else prec + 1) ?: break
            left = if (isRightAssoc) {
                CExpr.Assign(op, left, right, TextRange.of(left.range.start, right.range.end))
            } else {
                CExpr.Binary(op, left, right, TextRange.of(left.range.start, right.range.end))
            }
        }
        return left
    }

    private fun parsePrefixOrPrimary(): CExpr? {
        if (isAtEnd()) return null
        val start = curStart()
        val kind = curKind()
        val t = curText()
        return when {
            kind == CTokenKind.NUMBER -> {
                advance()
                if (t.contains('.') || t.contains('e', true) || t.contains('p', true)) {
                    CExpr.FloatLiteral(t, TextRange.of(start, prevEnd()))
                } else {
                    CExpr.IntLiteral(t, TextRange.of(start, prevEnd()))
                }
            }
            kind == CTokenKind.STRING -> {
                advance()
                CExpr.StringLiteral(t, TextRange.of(start, prevEnd()))
            }
            kind == CTokenKind.CHAR_LITERAL -> {
                advance()
                CExpr.CharLiteral(t, TextRange.of(start, prevEnd()))
            }
            t == "true" || t == "false" -> {
                advance()
                CExpr.BoolLiteral(t == "true", TextRange.of(start, prevEnd()))
            }
            t == "nullptr" -> {
                advance()
                CExpr.NullPtrLiteral(TextRange.of(start, prevEnd()))
            }
            t == "sizeof" -> {
                advance()
                if (atKind(CTokenKind.LPAREN)) {
                    advance()
                    val inner = if (atKind(CTokenKind.TYPE_KEYWORD)) {
                        val ty = parseTypeSpecifier()
                        expectKind(CTokenKind.RPAREN)
                        CExpr.Sizeof(null, ty, TextRange.of(start, prevEnd()))
                    } else {
                        val e = parseExpression(0)
                        expectKind(CTokenKind.RPAREN)
                        CExpr.Sizeof(e, null, TextRange.of(start, prevEnd()))
                    }
                    inner
                } else {
                    val e = parsePrefixOrPrimary()
                    CExpr.Sizeof(e, null, TextRange.of(start, e?.range?.end ?: prevEnd()))
                }
            }
            kind == CTokenKind.IDENTIFIER -> {
                advance()
                CExpr.Identifier(t, TextRange.of(start, prevEnd()))
            }
            kind == CTokenKind.LPAREN -> {
                advance()
                val expr = parseExpression(0)
                expectKind(CTokenKind.RPAREN)
                expr
            }
            kind == CTokenKind.LBRACE -> {
                advance()
                val elems = ArrayList<CExpr>()
                while (!isAtEnd() && !atKind(CTokenKind.RBRACE)) {
                    val e = parseExpression(0)
                    if (e != null) elems.add(e)
                    if (atKind(CTokenKind.COMMA)) advance() else break
                }
                val end = if (atKind(CTokenKind.RBRACE)) advanceEnd() else curStart()
                CExpr.InitList(elems, TextRange.of(start, end))
            }
            t in UNARY_OPS -> {
                advance()
                val operand = parsePrefixOrPrimary() ?: return null
                CExpr.Unary(t, operand, isPostfix = false, TextRange.of(start, operand.range.end))
            }
            else -> null
        }
    }

    private fun binaryPrecedence(op: String): Int = when (op) {
        "=", "+=", "-=", "*=", "/=", "%=", "&=", "|=", "^=", "<<=", ">>=" -> 1
        "||" -> 3
        "&&" -> 4
        "|" -> 5
        "^" -> 6
        "&" -> 7
        "==", "!=" -> 8
        "<", "<=", ">", ">=" -> 9
        "<<", ">>" -> 10
        "+", "-" -> 11
        "*", "/", "%" -> 12
        else -> 0
    }

    private fun skipBalancedBraces() {
        if (!atKind(CTokenKind.LBRACE)) return
        var depth = 0
        while (!isAtEnd()) {
            when (curKind()) {
                CTokenKind.LBRACE -> depth++
                CTokenKind.RBRACE -> {
                    depth--
                    advance()
                    if (depth == 0) return
                    continue
                }
            }
            advance()
        }
    }

    private fun skipToSemicolon() {
        while (!isAtEnd() && !atKind(CTokenKind.SEMICOLON)) advance()
        if (atKind(CTokenKind.SEMICOLON)) advance()
    }

    private fun isAtEnd(): Boolean = cursor >= sigIndices.size
    private fun curKind(): Int = if (isAtEnd()) CTokenKind.EOF else tokens.kindAt(sigIndices[cursor])
    private fun peekKind(offset: Int): Int {
        val idx = cursor + offset
        return if (idx >= 0 && idx < sigIndices.size) tokens.kindAt(sigIndices[idx]) else CTokenKind.EOF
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
                code = "C_PARSE_ERROR",
                message = message,
                range = curRange()
            )
        )
    }

    companion object {
        private val UNARY_OPS = setOf("+", "-", "!", "~", "*", "&", "++", "--")
    }
}
