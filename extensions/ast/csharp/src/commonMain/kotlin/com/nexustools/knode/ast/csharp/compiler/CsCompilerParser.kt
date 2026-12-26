package com.nexustools.knode.ast.csharp.compiler

import com.nexustools.knode.ast.csharp.CSharpTokenKind
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstDiagnostic
import com.nexustools.knode.ast.model.AstDiagnosticSeverity
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange

/**
 * Recursive-descent and Pratt compiler parser for C# 13 consuming [CSharpLexer]'s [TokenBuffer].
 */
class CsCompilerParser(
    private val doc: SourceDocument,
    private val tokens: TokenBuffer,
    lexerDiagnostics: List<AstDiagnostic> = emptyList(),
    private val maxDiagnostics: Int = 256
) {
    private val text: String = doc.text
    private val diagnostics: MutableList<AstDiagnostic> = lexerDiagnostics.toMutableList()
    private val significantIndices: IntArray
    private val docComments: Array<String?>
    private var cursor: Int = 0
    private var pendingDocComment: String? = null

    init {
        val count = tokens.size
        val sig = IntArray(count)
        val docs = arrayOfNulls<String>(count)
        var sigCount = 0
        var lastDoc: String? = null
        for (i in 0 until count) {
            val kind = tokens.kindAt(i)
            val flags = tokens.flagsAt(i)
            when {
                kind == CSharpTokenKind.WHITESPACE || kind == CSharpTokenKind.NEWLINE -> {}
                kind == CSharpTokenKind.COMMENT -> {}
                kind == CSharpTokenKind.DOC_COMMENT -> {
                    val raw = text.substring(tokens.startAt(i), tokens.endAt(i))
                    lastDoc = if (lastDoc == null) raw else "$lastDoc\n$raw"
                }
                kind == CSharpTokenKind.PREPROCESSOR_DIRECTIVE ||
                    (flags and CSharpTokenKind.FLAG_PREPROCESSOR_LINE) != 0 -> {}
                else -> {
                    sig[sigCount] = i
                    docs[sigCount] = lastDoc
                    sigCount++
                    lastDoc = null
                }
            }
        }
        significantIndices = sig.copyOf(sigCount)
        docComments = docs.copyOf(sigCount)
    }

    fun parseCompilationUnit(): CsCompilationUnit {
        val usings = mutableListOf<CsDecl.UsingDirective>()
        val attrs = mutableListOf<CsDecl.AttributeSpec>()
        val members = mutableListOf<CsDecl>()
        val topLevel = mutableListOf<CsStmt>()

        while (!isAtEnd()) {
            val before = cursor
            pendingDocComment = currentDocComment()

            if (isUsingDirective()) {
                usings.add(parseUsingDirective())
                continue
            }

            if (checkKind(CSharpTokenKind.LBRACKET) && isAttributeListStart()) {
                val parsed = parseAttributeLists()
                if (isGlobalAttributeTarget(parsed)) {
                    attrs.addAll(parsed)
                    continue
                }
                val decl = parseMemberOrNamespace(parsed)
                if (decl != null) {
                    members.add(decl)
                } else {
                    attrs.addAll(parsed)
                }
                continue
            }

            if (isNamespaceStart()) {
                members.add(parseNamespaceDecl())
                continue
            }

            if (isTopLevelDeclarationStart()) {
                val decl = parseMemberOrNamespace(emptyList())
                if (decl != null) {
                    members.add(decl)
                    continue
                }
            }

            topLevel.add(parseStatement())
            if (cursor == before && !isAtEnd()) {
                val bad = advanceText()
                reportError(currentRange(), "CS_UNEXPECTED_TOKEN", "Unexpected token '$bad'")
            }
        }

        return CsCompilationUnit(
            usings = usings,
            attributes = attrs,
            members = members,
            topLevelStatements = topLevel,
            diagnostics = diagnostics,
            range = TextRange.of(0, doc.length)
        )
    }

    // -------------------------------------------------------------------------
    // Token helpers
    // -------------------------------------------------------------------------

    private fun isAtEnd(): Boolean =
        cursor >= significantIndices.size || peekKind() == CSharpTokenKind.EOF

    private fun rawIndex(offset: Int = 0): Int {
        val idx = cursor + offset
        return if (idx in significantIndices.indices) significantIndices[idx] else -1
    }

    private fun peekKind(offset: Int = 0): Int {
        val r = rawIndex(offset)
        return if (r >= 0) tokens.kindAt(r) else CSharpTokenKind.EOF
    }

    private fun peekText(offset: Int = 0): String {
        val r = rawIndex(offset)
        if (r < 0) return ""
        return text.substring(tokens.startAt(r), tokens.endAt(r))
    }

    private fun peekRange(offset: Int = 0): TextRange {
        val r = rawIndex(offset)
        return if (r >= 0) TextRange.of(tokens.startAt(r), tokens.endAt(r)) else TextRange.of(doc.length, doc.length)
    }

    private fun currentDocComment(): String? =
        if (cursor in docComments.indices) docComments[cursor] else null

    private fun currentStart(): Int = peekRange().start

    private fun prevEnd(): Int {
        val idx = cursor - 1
        return if (idx in significantIndices.indices) tokens.endAt(significantIndices[idx]) else 0
    }

    private fun currentRange(): TextRange = peekRange()

    private fun rangeFrom(start: Int): TextRange {
        val end = prevEnd().coerceAtLeast(start)
        return TextRange.of(start, end)
    }

    private fun checkKind(kind: Int, offset: Int = 0): Boolean = peekKind(offset) == kind

    private fun checkText(value: String, offset: Int = 0): Boolean = peekText(offset) == value

    private fun advanceRaw(): Int {
        val r = rawIndex()
        if (cursor < significantIndices.size) cursor++
        return r
    }

    private fun advanceText(): String {
        val r = advanceRaw()
        return if (r >= 0) text.substring(tokens.startAt(r), tokens.endAt(r)) else ""
    }

    private fun matchKind(kind: Int): Boolean {
        if (checkKind(kind)) {
            advanceRaw()
            return true
        }
        return false
    }

    private fun matchText(value: String): Boolean {
        if (checkText(value)) {
            advanceRaw()
            return true
        }
        return false
    }

    private fun expectKind(kind: Int, expectedDesc: String): Boolean {
        if (checkKind(kind)) {
            advanceRaw()
            return true
        }
        reportError(currentRange(), "CS_EXPECTED_TOKEN", "Expected $expectedDesc, found '${peekText()}'")
        return false
    }

    private fun expectText(value: String): Boolean {
        if (checkText(value)) {
            advanceRaw()
            return true
        }
        reportError(currentRange(), "CS_EXPECTED_TOKEN", "Expected '$value', found '${peekText()}'")
        return false
    }

    private fun isIdentifierLike(offset: Int = 0): Boolean {
        val kind = peekKind(offset)
        return kind == CSharpTokenKind.IDENTIFIER || kind == CSharpTokenKind.SOFT_KEYWORD
    }

    private fun reportError(range: TextRange, code: String, message: String) {
        if (diagnostics.size < maxDiagnostics) {
            diagnostics.add(AstDiagnostic(range, AstDiagnosticSeverity.ERROR, code, message))
        }
    }

    // -------------------------------------------------------------------------
    // Declarations
    // -------------------------------------------------------------------------

    private fun isUsingDirective(): Boolean {
        if (checkText("global") && checkText("using", 1)) return true
        if (!checkText("using")) return false
        val next = peekKind(1)
        return next != CSharpTokenKind.LPAREN && !isUsingLocalDecl()
    }

    private fun isUsingLocalDecl(): Boolean {
        if (!checkText("using")) return false
        // using var x = ... or using Type x = ...
        if (checkText("var", 1)) return true
        var i = 1
        if (checkKind(CSharpTokenKind.TYPE_KEYWORD, i)) {
            return true
        }
        if (checkText("static", i)) return false
        while (isIdentifierLike(i) && checkKind(CSharpTokenKind.DOT, i + 1)) i += 2
        if (isIdentifierLike(i) && checkKind(CSharpTokenKind.ASSIGN, i + 1)) return false // alias
        if (isIdentifierLike(i) && isIdentifierLike(i + 1) && checkKind(CSharpTokenKind.ASSIGN, i + 2)) return true
        return false
    }

    private fun parseUsingDirective(): CsDecl.UsingDirective {
        val start = currentStart()
        val isGlobal = matchText("global")
        expectText("using")
        val isStatic = matchText("static")
        var alias: String? = null
        val target = StringBuilder()

        if (!isStatic && isIdentifierLike() && checkKind(CSharpTokenKind.ASSIGN, 1)) {
            alias = advanceText()
            advanceRaw() // =
        }

        if (checkKind(CSharpTokenKind.SEMICOLON)) {
            reportError(currentRange(), "CS_EXPECTED_USING", "Expected namespace or type name in using directive")
        } else {
            while (!isAtEnd() && !checkKind(CSharpTokenKind.SEMICOLON)) {
                target.append(advanceText())
            }
        }
        matchKind(CSharpTokenKind.SEMICOLON)
        return CsDecl.UsingDirective(isGlobal, isStatic, alias, target.toString(), rangeFrom(start))
    }

    private fun isNamespaceStart(): Boolean = checkText("namespace")

    private fun parseNamespaceDecl(): CsDecl.NamespaceDecl {
        val start = currentStart()
        expectText("namespace")
        val name = parseQualifiedName()
        val usings = mutableListOf<CsDecl.UsingDirective>()
        val members = mutableListOf<CsDecl>()

        if (matchKind(CSharpTokenKind.SEMICOLON)) {
            while (!isAtEnd()) {
                val before = cursor
                pendingDocComment = currentDocComment()
                if (isUsingDirective()) {
                    usings.add(parseUsingDirective())
                } else {
                    val attrs = parseAttributeLists()
                    val decl = parseMemberOrNamespace(attrs)
                    if (decl != null) members.add(decl)
                    else if (cursor == before && !isAtEnd()) {
                        members.add(CsDecl.Error(advanceText(), currentRange()))
                    }
                }
            }
            return CsDecl.NamespaceDecl(name, true, usings, members, rangeFrom(start))
        }

        expectKind(CSharpTokenKind.LBRACE, "'{'")
        while (!isAtEnd() && !checkKind(CSharpTokenKind.RBRACE)) {
            val before = cursor
            pendingDocComment = currentDocComment()
            if (isUsingDirective()) {
                usings.add(parseUsingDirective())
            } else {
                val attrs = parseAttributeLists()
                val decl = parseMemberOrNamespace(attrs)
                if (decl != null) members.add(decl)
                else if (cursor == before && !isAtEnd()) {
                    val bad = advanceText()
                    reportError(currentRange(), "CS_UNEXPECTED_TOKEN", "Unexpected token '$bad' in namespace")
                    members.add(CsDecl.Error(bad, currentRange()))
                }
            }
        }
        matchKind(CSharpTokenKind.RBRACE)
        return CsDecl.NamespaceDecl(name, false, usings, members, rangeFrom(start))
    }

    private fun parseQualifiedName(): String {
        val sb = StringBuilder()
        if (isIdentifierLike() || checkKind(CSharpTokenKind.KEYWORD)) {
            sb.append(advanceText())
        }
        while (matchKind(CSharpTokenKind.DOT)) {
            sb.append('.')
            if (isIdentifierLike() || checkKind(CSharpTokenKind.KEYWORD)) {
                sb.append(advanceText())
            }
        }
        return sb.toString()
    }

    private fun isGlobalAttributeTarget(attrs: List<CsDecl.AttributeSpec>): Boolean =
        attrs.any { it.target == "assembly" || it.target == "module" }

    private fun isAttributeListStart(): Boolean {
        if (!checkKind(CSharpTokenKind.LBRACKET)) return false
        val k1 = peekKind(1)
        return k1 == CSharpTokenKind.IDENTIFIER || k1 == CSharpTokenKind.SOFT_KEYWORD ||
            peekText(1) in ATTR_TARGETS
    }

    private fun parseAttributeLists(): List<CsDecl.AttributeSpec> {
        val result = mutableListOf<CsDecl.AttributeSpec>()
        while (isAttributeListStart()) {
            val start = currentStart()
            advanceRaw() // [
            var target: String? = null
            if ((isIdentifierLike() || peekText() in ATTR_TARGETS) && checkKind(CSharpTokenKind.COLON, 1)) {
                target = advanceText()
                advanceRaw() // :
            }
            while (!isAtEnd() && !checkKind(CSharpTokenKind.RBRACKET)) {
                val aStart = currentStart()
                val type = parseTypeRef()
                val args = if (checkKind(CSharpTokenKind.LPAREN)) parseArgumentList() else emptyList()
                result.add(CsDecl.AttributeSpec(target, type, args, rangeFrom(aStart)))
                if (!matchKind(CSharpTokenKind.COMMA)) break
            }
            matchKind(CSharpTokenKind.RBRACKET)
            if (result.isEmpty()) break
            if (start == currentStart()) break
        }
        return result
    }

    private fun isModifier(text: String): Boolean = text in MODIFIERS

    private fun parseModifiers(): List<String> {
        val mods = mutableListOf<String>()
        while (isModifier(peekText())) {
            mods.add(advanceText())
        }
        return mods
    }

    private fun isTopLevelDeclarationStart(): Boolean {
        var i = 0
        while (isModifier(peekText(i))) i++
        val kw = peekText(i)
        return kw == "class" || kw == "struct" || kw == "interface" || kw == "record" ||
            kw == "enum" || kw == "delegate" || kw == "namespace"
    }

    private fun parseMemberOrNamespace(attrs: List<CsDecl.AttributeSpec>): CsDecl? {
        val start = if (attrs.isNotEmpty()) attrs.first().range.start else currentStart()
        val docText = pendingDocComment
        pendingDocComment = null

        if (checkText("namespace")) return parseNamespaceDecl()

        val mods = parseModifiers()
        return when (peekText()) {
            "class" -> parseTypeDecl(CsDecl.TypeKind.CLASS, start, attrs, mods, docText)
            "struct" -> parseTypeDecl(CsDecl.TypeKind.STRUCT, start, attrs, mods, docText)
            "interface" -> parseTypeDecl(CsDecl.TypeKind.INTERFACE, start, attrs, mods, docText)
            "record" -> {
                advanceRaw()
                val kind = when {
                    matchText("struct") -> CsDecl.TypeKind.RECORD_STRUCT
                    matchText("class") -> CsDecl.TypeKind.RECORD
                    else -> CsDecl.TypeKind.RECORD
                }
                parseTypeDeclBody(kind, start, attrs, mods, docText)
            }
            "enum" -> parseEnumDecl(start, attrs, mods, docText)
            "delegate" -> parseDelegateDecl(start, attrs, mods, docText)
            else -> parseTypeMemberAfterModifiers(start, attrs, mods, docText)
        }
    }

    private fun parseTypeDecl(
        kind: CsDecl.TypeKind,
        start: Int,
        attrs: List<CsDecl.AttributeSpec>,
        mods: List<String>,
        docText: String?
    ): CsDecl.TypeDecl {
        advanceRaw() // class / struct / interface
        return parseTypeDeclBody(kind, start, attrs, mods, docText)
    }

    private fun parseTypeDeclBody(
        kind: CsDecl.TypeKind,
        start: Int,
        attrs: List<CsDecl.AttributeSpec>,
        mods: List<String>,
        docText: String?
    ): CsDecl.TypeDecl {
        val nameRange = currentRange()
        val name = if (isIdentifierLike()) advanceText() else {
            reportError(currentRange(), "CS_EXPECTED_IDENT", "Expected type name, found '${peekText()}'")
            ""
        }
        val typeParams = if (checkKind(CSharpTokenKind.LT)) parseTypeParameterList() else emptyList()
        val primaryCtor = if (checkKind(CSharpTokenKind.LPAREN)) parseParameterList() else emptyList()
        val baseTypes = mutableListOf<CsTypeRef>()
        if (matchKind(CSharpTokenKind.COLON)) {
            while (!isAtEnd() && !checkKind(CSharpTokenKind.LBRACE) &&
                !checkKind(CSharpTokenKind.SEMICOLON) && !checkText("where")
            ) {
                baseTypes.add(parseTypeRef())
                if (!matchKind(CSharpTokenKind.COMMA)) break
            }
        }
        val constrainedParams = parseWhereClauses(typeParams)
        val members = mutableListOf<CsDecl>()
        if (matchKind(CSharpTokenKind.LBRACE)) {
            while (!isAtEnd() && !checkKind(CSharpTokenKind.RBRACE)) {
                val before = cursor
                pendingDocComment = currentDocComment()
                val memberAttrs = parseAttributeLists()
                val member = parseMemberOrNamespace(memberAttrs)
                if (member != null) {
                    members.add(member)
                } else if (cursor == before && !isAtEnd()) {
                    val bad = advanceText()
                    reportError(currentRange(), "CS_UNEXPECTED_TOKEN", "Unexpected token '$bad' in type body")
                    members.add(CsDecl.Error(bad, currentRange()))
                }
            }
            matchKind(CSharpTokenKind.RBRACE)
        } else {
            matchKind(CSharpTokenKind.SEMICOLON)
        }
        return CsDecl.TypeDecl(
            kind = kind,
            name = name,
            attributes = attrs,
            modifiers = mods,
            typeParameters = constrainedParams,
            primaryConstructorParams = primaryCtor,
            baseTypes = baseTypes,
            members = members,
            range = rangeFrom(start),
            nameRange = nameRange,
            docComment = docText
        )
    }

    private fun parseTypeParameterList(): List<CsDecl.TypeParamDecl> {
        expectKind(CSharpTokenKind.LT, "'<'")
        val params = mutableListOf<CsDecl.TypeParamDecl>()
        while (!isAtEnd() && !checkKind(CSharpTokenKind.GT) && !checkKind(CSharpTokenKind.RSHIFT)) {
            val start = currentStart()
            val attrs = parseAttributeLists()
            val variance = if (checkText("in") || checkText("out")) advanceText() else null
            val name = if (isIdentifierLike()) advanceText() else ""
            params.add(CsDecl.TypeParamDecl(variance, name, attrs, emptyList(), rangeFrom(start)))
            if (!matchKind(CSharpTokenKind.COMMA)) break
        }
        consumeClosingAngle()
        return params
    }

    private fun parseWhereClauses(existing: List<CsDecl.TypeParamDecl>): List<CsDecl.TypeParamDecl> {
        if (!checkText("where")) return existing
        val map = existing.associateBy { it.name }.toMutableMap()
        val order = existing.map { it.name }.toMutableList()
        while (matchText("where")) {
            val tpName = if (isIdentifierLike()) advanceText() else break
            expectKind(CSharpTokenKind.COLON, "':'")
            val constraints = mutableListOf<String>()
            while (!isAtEnd() && !checkKind(CSharpTokenKind.LBRACE) &&
                !checkKind(CSharpTokenKind.SEMICOLON) && !checkText("where") &&
                !checkKind(CSharpTokenKind.LAMBDA_ARROW)
            ) {
                val c = StringBuilder()
                while (!isAtEnd() && !checkKind(CSharpTokenKind.COMMA) &&
                    !checkKind(CSharpTokenKind.LBRACE) && !checkKind(CSharpTokenKind.SEMICOLON) &&
                    !checkText("where") && !checkKind(CSharpTokenKind.LAMBDA_ARROW)
                ) {
                    if (c.isNotEmpty()) c.append(' ')
                    c.append(advanceText())
                }
                if (c.isNotEmpty()) constraints.add(c.toString())
                if (!matchKind(CSharpTokenKind.COMMA)) break
            }
            val prev = map[tpName]
            if (prev != null) {
                map[tpName] = prev.copy(constraints = prev.constraints + constraints)
            } else {
                map[tpName] = CsDecl.TypeParamDecl(null, tpName, emptyList(), constraints, currentRange())
                order.add(tpName)
            }
        }
        return order.mapNotNull { map[it] }
    }

    private fun parseEnumDecl(
        start: Int,
        attrs: List<CsDecl.AttributeSpec>,
        mods: List<String>,
        docText: String?
    ): CsDecl.EnumDecl {
        advanceRaw() // enum
        val nameRange = currentRange()
        val name = if (isIdentifierLike()) advanceText() else ""
        val underlying = if (matchKind(CSharpTokenKind.COLON)) parseTypeRef() else null
        val members = mutableListOf<CsDecl.EnumMember>()
        if (matchKind(CSharpTokenKind.LBRACE)) {
            while (!isAtEnd() && !checkKind(CSharpTokenKind.RBRACE)) {
                val mStart = currentStart()
                val mAttrs = parseAttributeLists()
                if (!isIdentifierLike()) {
                    if (!checkKind(CSharpTokenKind.RBRACE)) advanceRaw()
                    continue
                }
                val mName = advanceText()
                val mVal = if (matchKind(CSharpTokenKind.ASSIGN)) parseExpression() else null
                members.add(CsDecl.EnumMember(mAttrs, mName, mVal, rangeFrom(mStart)))
                if (!matchKind(CSharpTokenKind.COMMA)) break
            }
            matchKind(CSharpTokenKind.RBRACE)
        }
        matchKind(CSharpTokenKind.SEMICOLON)
        return CsDecl.EnumDecl(name, attrs, mods, underlying, members, rangeFrom(start), nameRange, docText)
    }

    private fun parseDelegateDecl(
        start: Int,
        attrs: List<CsDecl.AttributeSpec>,
        mods: List<String>,
        docText: String?
    ): CsDecl.DelegateDecl {
        advanceRaw() // delegate
        val retType = parseTypeRef()
        val nameRange = currentRange()
        val name = if (isIdentifierLike()) advanceText() else ""
        val typeParams = if (checkKind(CSharpTokenKind.LT)) parseTypeParameterList() else emptyList()
        val params = if (checkKind(CSharpTokenKind.LPAREN)) parseParameterList() else emptyList()
        val constrained = parseWhereClauses(typeParams)
        matchKind(CSharpTokenKind.SEMICOLON)
        return CsDecl.DelegateDecl(
            name, attrs, mods, retType, constrained, params, rangeFrom(start), nameRange, docText
        )
    }

    private fun parseTypeMemberAfterModifiers(
        start: Int,
        attrs: List<CsDecl.AttributeSpec>,
        mods: List<String>,
        docText: String?
    ): CsDecl? {
        // Destructor: ~Name() { ... }
        if (matchKind(CSharpTokenKind.TILDE)) {
            val nameRange = currentRange()
            val name = "~" + if (isIdentifierLike()) advanceText() else ""
            val params = if (checkKind(CSharpTokenKind.LPAREN)) parseParameterList() else emptyList()
            val (body, exprBody) = parseOptionalMethodBody()
            return CsDecl.ConstructorDecl(name, attrs, mods, params, null, emptyList(), body, exprBody, rangeFrom(start), nameRange, docText)
        }

        // Event: event Type Name { ... } or event Type Name;
        if (matchText("event")) {
            val type = parseTypeRef()
            val nameRange = currentRange()
            val name = if (isIdentifierLike()) advanceText() else ""
            val accessors = if (checkKind(CSharpTokenKind.LBRACE)) parseAccessors() else emptyList()
            if (accessors.isEmpty()) matchKind(CSharpTokenKind.SEMICOLON)
            return CsDecl.EventDecl(name, attrs, mods, type, accessors, rangeFrom(start), nameRange)
        }

        // Conversion operator: implicit/explicit operator TargetType(params)
        if ((checkText("implicit") || checkText("explicit")) && checkText("operator", 1)) {
            val isImplicit = checkText("implicit")
            advanceRaw()
            advanceRaw() // operator
            val retType = parseTypeRef()
            val params = if (checkKind(CSharpTokenKind.LPAREN)) parseParameterList() else emptyList()
            val (body, exprBody) = parseOptionalMethodBody()
            return CsDecl.OperatorDecl(
                if (isImplicit) "implicit" else "explicit",
                attrs, mods, retType, isImplicit, !isImplicit, params, body, exprBody, rangeFrom(start)
            )
        }

        // Constructor: Name(params) [: base(...)|this(...)] { ... }
        if (isIdentifierLike() && checkKind(CSharpTokenKind.LPAREN, 1)) {
            val nameRange = currentRange()
            val name = advanceText()
            val params = parseParameterList()
            var initKind: String? = null
            var initArgs: List<CsExpr.Argument> = emptyList()
            if (matchKind(CSharpTokenKind.COLON)) {
                initKind = if (checkText("base") || checkText("this")) advanceText() else null
                if (checkKind(CSharpTokenKind.LPAREN)) initArgs = parseArgumentList()
            }
            val (body, exprBody) = parseOptionalMethodBody()
            return CsDecl.ConstructorDecl(name, attrs, mods, params, initKind, initArgs, body, exprBody, rangeFrom(start), nameRange, docText)
        }

        if (isAtEnd() || checkKind(CSharpTokenKind.RBRACE)) return null

        val memberType = parseTypeRef()

        // Operator overload: Type operator +(params)
        if (matchText("operator")) {
            val opSym = advanceText()
            val params = if (checkKind(CSharpTokenKind.LPAREN)) parseParameterList() else emptyList()
            val (body, exprBody) = parseOptionalMethodBody()
            return CsDecl.OperatorDecl(opSym, attrs, mods, memberType, false, false, params, body, exprBody, rangeFrom(start))
        }

        // Indexer: Type this[params] { ... }
        if (checkText("this") && checkKind(CSharpTokenKind.LBRACKET, 1)) {
            advanceRaw() // this
            val params = parseBracketParameterList()
            if (matchKind(CSharpTokenKind.LAMBDA_ARROW)) {
                val expr = parseExpression()
                matchKind(CSharpTokenKind.SEMICOLON)
                return CsDecl.IndexerDecl(attrs, mods, memberType, null, params, emptyList(), expr, rangeFrom(start))
            }
            val accessors = if (checkKind(CSharpTokenKind.LBRACE)) parseAccessors() else emptyList()
            return CsDecl.IndexerDecl(attrs, mods, memberType, null, params, accessors, null, rangeFrom(start))
        }

        // Member name (possibly explicit interface: IFace.Name)
        val firstRange = currentRange()
        if (!isIdentifierLike() && !checkKind(CSharpTokenKind.KEYWORD)) {
            reportError(currentRange(), "CS_EXPECTED_MEMBER", "Expected member name, found '${peekText()}'")
            return null
        }
        var explicitIface: CsTypeRef? = null
        var nameRange = firstRange
        var name = advanceText()
        if (matchKind(CSharpTokenKind.DOT)) {
            explicitIface = CsTypeRef.Named(name, range = firstRange)
            nameRange = currentRange()
            name = if (isIdentifierLike() || checkKind(CSharpTokenKind.KEYWORD)) advanceText() else ""
        }

        // Method: Name<T>(params) where ... { ... } | => expr; | ;
        if (checkKind(CSharpTokenKind.LT) || checkKind(CSharpTokenKind.LPAREN)) {
            val typeParams = if (checkKind(CSharpTokenKind.LT)) parseTypeParameterList() else emptyList()
            val params = if (checkKind(CSharpTokenKind.LPAREN)) parseParameterList() else emptyList()
            val constrained = parseWhereClauses(typeParams)
            val (body, exprBody) = parseOptionalMethodBody()
            return CsDecl.MethodDecl(
                name, attrs, mods, memberType, explicitIface, constrained, params, body, exprBody,
                rangeFrom(start), nameRange, docText
            )
        }

        // Property: Name { get; init; set; } [= init;] | Name => expr;
        if (checkKind(CSharpTokenKind.LBRACE)) {
            val accessors = parseAccessors()
            val init = if (matchKind(CSharpTokenKind.ASSIGN)) {
                val e = parseExpression()
                matchKind(CSharpTokenKind.SEMICOLON)
                e
            } else null
            return CsDecl.PropertyDecl(
                name, attrs, mods, memberType, explicitIface, accessors, null, init,
                rangeFrom(start), nameRange, docText
            )
        }

        if (matchKind(CSharpTokenKind.LAMBDA_ARROW)) {
            val expr = parseExpression()
            matchKind(CSharpTokenKind.SEMICOLON)
            return CsDecl.PropertyDecl(
                name, attrs, mods, memberType, explicitIface, emptyList(), expr, null,
                rangeFrom(start), nameRange, docText
            )
        }

        // Field(s): Type name [= init][, name2 [= init]];
        val declarators = mutableListOf<CsDecl.FieldDeclarator>()
        val firstInit = if (matchKind(CSharpTokenKind.ASSIGN)) parseExpression() else null
        declarators.add(CsDecl.FieldDeclarator(name, firstInit, rangeFrom(nameRange.start)))
        while (matchKind(CSharpTokenKind.COMMA)) {
            val dStart = currentStart()
            val dName = if (isIdentifierLike()) advanceText() else break
            val dInit = if (matchKind(CSharpTokenKind.ASSIGN)) parseExpression() else null
            declarators.add(CsDecl.FieldDeclarator(dName, dInit, rangeFrom(dStart)))
        }
        matchKind(CSharpTokenKind.SEMICOLON)
        return CsDecl.FieldDecl(attrs, mods, memberType, declarators, rangeFrom(start), docText)
    }

    private fun parseOptionalMethodBody(): Pair<CsStmt.Block?, CsExpr?> = when {
        checkKind(CSharpTokenKind.LBRACE) -> parseBlock() to null
        matchKind(CSharpTokenKind.LAMBDA_ARROW) -> {
            val expr = parseExpression()
            matchKind(CSharpTokenKind.SEMICOLON)
            null to expr
        }
        else -> {
            matchKind(CSharpTokenKind.SEMICOLON)
            null to null
        }
    }

    private fun parseAccessors(): List<CsDecl.AccessorDecl> {
        expectKind(CSharpTokenKind.LBRACE, "'{'")
        val list = mutableListOf<CsDecl.AccessorDecl>()
        while (!isAtEnd() && !checkKind(CSharpTokenKind.RBRACE)) {
            val aStart = currentStart()
            parseAttributeLists()
            val mods = parseModifiers()
            val kind = if (isIdentifierLike() || checkKind(CSharpTokenKind.KEYWORD)) advanceText() else break
            val (body, exprBody) = parseOptionalMethodBody()
            list.add(CsDecl.AccessorDecl(kind, mods, body, exprBody, rangeFrom(aStart)))
        }
        matchKind(CSharpTokenKind.RBRACE)
        return list
    }

    private fun parseParameterList(): List<CsDecl.ParameterDecl> {
        expectKind(CSharpTokenKind.LPAREN, "'('")
        val params = mutableListOf<CsDecl.ParameterDecl>()
        while (!isAtEnd() && !checkKind(CSharpTokenKind.RPAREN)) {
            val pStart = currentStart()
            val attrs = parseAttributeLists()
            val mods = mutableListOf<String>()
            while (peekText() in PARAM_MODIFIERS) {
                mods.add(advanceText())
            }
            val type = parseTypeRef()
            val name = if (isIdentifierLike()) advanceText() else ""
            val defaultVal = if (matchKind(CSharpTokenKind.ASSIGN)) parseExpression() else null
            params.add(CsDecl.ParameterDecl(attrs, mods, type, name, defaultVal, rangeFrom(pStart)))
            if (!matchKind(CSharpTokenKind.COMMA)) break
        }
        matchKind(CSharpTokenKind.RPAREN)
        return params
    }

    private fun parseBracketParameterList(): List<CsDecl.ParameterDecl> {
        expectKind(CSharpTokenKind.LBRACKET, "'['")
        val params = mutableListOf<CsDecl.ParameterDecl>()
        while (!isAtEnd() && !checkKind(CSharpTokenKind.RBRACKET)) {
            val pStart = currentStart()
            val attrs = parseAttributeLists()
            val type = parseTypeRef()
            val name = if (isIdentifierLike()) advanceText() else ""
            val defaultVal = if (matchKind(CSharpTokenKind.ASSIGN)) parseExpression() else null
            params.add(CsDecl.ParameterDecl(attrs, emptyList(), type, name, defaultVal, rangeFrom(pStart)))
            if (!matchKind(CSharpTokenKind.COMMA)) break
        }
        matchKind(CSharpTokenKind.RBRACKET)
        return params
    }

    // -------------------------------------------------------------------------
    // Types
    // -------------------------------------------------------------------------

    fun parseTypeRef(): CsTypeRef {
        val start = currentStart()
        if (matchText("ref")) {
            val isRo = matchText("readonly")
            val elem = parseTypeRef()
            return CsTypeRef.RefType(elem, isRo, rangeFrom(start))
        }

        var base: CsTypeRef = when {
            checkKind(CSharpTokenKind.LPAREN) -> parseTupleType()
            checkKind(CSharpTokenKind.TYPE_KEYWORD) -> {
                val name = advanceText()
                CsTypeRef.Predefined(name, rangeFrom(start))
            }
            checkText("var") -> {
                val name = advanceText()
                CsTypeRef.Predefined(name, rangeFrom(start))
            }
            isIdentifierLike() || checkKind(CSharpTokenKind.KEYWORD) -> {
                var aliasQual: String? = null
                var name = advanceText()
                if (checkText("::")) {
                    advanceRaw()
                    aliasQual = name
                    name = if (isIdentifierLike()) advanceText() else ""
                }
                var node: CsTypeRef = CsTypeRef.Named(name, null, aliasQual, rangeFrom(start))
                if (checkKind(CSharpTokenKind.LT) && looksLikeGenericArgs()) {
                    val args = parseTypeArgumentList()
                    node = CsTypeRef.Generic(node, args, rangeFrom(start))
                }
                while (matchKind(CSharpTokenKind.DOT)) {
                    val part = if (isIdentifierLike()) advanceText() else ""
                    node = CsTypeRef.Named(part, node, null, rangeFrom(start))
                    if (checkKind(CSharpTokenKind.LT) && looksLikeGenericArgs()) {
                        val args = parseTypeArgumentList()
                        node = CsTypeRef.Generic(node, args, rangeFrom(start))
                    }
                }
                node
            }
            else -> CsTypeRef.Error(advanceText(), rangeFrom(start))
        }

        // Postfix type modifiers: ?, *, [...]
        while (true) {
            when {
                matchKind(CSharpTokenKind.QUESTION) -> {
                    base = CsTypeRef.Nullable(base, rangeFrom(start))
                }
                checkText("*") && !checkKind(CSharpTokenKind.ASSIGN, 1) -> {
                    advanceRaw()
                    base = CsTypeRef.Pointer(base, rangeFrom(start))
                }
                checkKind(CSharpTokenKind.LBRACKET) && isArrayRankSpecifier() -> {
                    val ranks = mutableListOf<Int>()
                    while (checkKind(CSharpTokenKind.LBRACKET) && isArrayRankSpecifier()) {
                        advanceRaw()
                        var rank = 1
                        while (matchKind(CSharpTokenKind.COMMA)) rank++
                        expectKind(CSharpTokenKind.RBRACKET, "']'")
                        ranks.add(rank)
                    }
                    base = CsTypeRef.Array(base, ranks, rangeFrom(start))
                }
                else -> break
            }
        }
        return base
    }

    private fun parseTupleType(): CsTypeRef.Tuple {
        val start = currentStart()
        expectKind(CSharpTokenKind.LPAREN, "'('")
        val elements = mutableListOf<CsTypeRef.TupleElement>()
        while (!isAtEnd() && !checkKind(CSharpTokenKind.RPAREN)) {
            val eStart = currentStart()
            val t = parseTypeRef()
            val n = if (isIdentifierLike()) advanceText() else null
            elements.add(CsTypeRef.TupleElement(t, n, rangeFrom(eStart)))
            if (!matchKind(CSharpTokenKind.COMMA)) break
        }
        matchKind(CSharpTokenKind.RPAREN)
        return CsTypeRef.Tuple(elements, rangeFrom(start))
    }

    private fun isArrayRankSpecifier(): Boolean {
        var i = 1
        while (checkKind(CSharpTokenKind.COMMA, i)) i++
        return checkKind(CSharpTokenKind.RBRACKET, i)
    }

    private fun looksLikeGenericArgs(): Boolean {
        if (!checkKind(CSharpTokenKind.LT)) return false
        var depth = 0
        var i = 0
        while (true) {
            val k = peekKind(i)
            when (k) {
                CSharpTokenKind.EOF, CSharpTokenKind.SEMICOLON, CSharpTokenKind.LBRACE, CSharpTokenKind.RBRACE -> return false
                CSharpTokenKind.LT -> depth++
                CSharpTokenKind.GT -> {
                    depth--
                    if (depth == 0) return true
                }
                CSharpTokenKind.RSHIFT -> {
                    depth -= 2
                    if (depth <= 0) return true
                }
                CSharpTokenKind.IDENTIFIER, CSharpTokenKind.SOFT_KEYWORD, CSharpTokenKind.TYPE_KEYWORD,
                CSharpTokenKind.COMMA, CSharpTokenKind.DOT, CSharpTokenKind.QUESTION,
                CSharpTokenKind.LBRACKET, CSharpTokenKind.RBRACKET, CSharpTokenKind.COLON -> {}
                else -> return false
            }
            i++
            if (i > 128) return false
        }
    }

    private fun parseTypeArgumentList(): List<CsTypeRef> {
        expectKind(CSharpTokenKind.LT, "'<'")
        val args = mutableListOf<CsTypeRef>()
        while (!isAtEnd() && !checkKind(CSharpTokenKind.GT) && !checkKind(CSharpTokenKind.RSHIFT)) {
            args.add(parseTypeRef())
            if (!matchKind(CSharpTokenKind.COMMA)) break
        }
        consumeClosingAngle()
        return args
    }

    private fun consumeClosingAngle() {
        when {
            matchKind(CSharpTokenKind.GT) -> {}
            matchKind(CSharpTokenKind.RSHIFT) -> {} // simplified nested generic close
            else -> reportError(currentRange(), "CS_EXPECTED_GT", "Expected '>', found '${peekText()}'")
        }
    }

    // -------------------------------------------------------------------------
    // Statements
    // -------------------------------------------------------------------------

    fun parseBlock(): CsStmt.Block {
        val start = currentStart()
        expectKind(CSharpTokenKind.LBRACE, "'{'")
        val stmts = mutableListOf<CsStmt>()
        while (!isAtEnd() && !checkKind(CSharpTokenKind.RBRACE)) {
            val before = cursor
            stmts.add(parseStatement())
            if (cursor == before && !isAtEnd()) {
                val bad = advanceText()
                stmts.add(CsStmt.Error(bad, currentRange()))
            }
        }
        matchKind(CSharpTokenKind.RBRACE)
        return CsStmt.Block(stmts, rangeFrom(start))
    }

    fun parseStatement(): CsStmt {
        val start = currentStart()
        return when {
            checkKind(CSharpTokenKind.LBRACE) -> parseBlock()
            matchKind(CSharpTokenKind.SEMICOLON) -> CsStmt.Empty(rangeFrom(start))
            checkText("if") -> parseIfStmt()
            checkText("switch") -> parseSwitchStmt()
            checkText("while") -> parseWhileStmt()
            checkText("do") -> parseDoWhileStmt()
            checkText("for") -> parseForStmt()
            checkText("foreach") -> parseForEachStmt(false)
            checkText("await") && checkText("foreach", 1) -> { advanceRaw(); parseForEachStmt(true) }
            checkText("await") && checkText("using", 1) -> { advanceRaw(); parseUsingStmt(true) }
            checkText("using") -> parseUsingStmt(false)
            checkText("try") -> parseTryStmt()
            checkText("throw") -> {
                advanceRaw()
                val expr = if (!checkKind(CSharpTokenKind.SEMICOLON)) parseExpression() else null
                matchKind(CSharpTokenKind.SEMICOLON)
                CsStmt.Throw(expr, rangeFrom(start))
            }
            checkText("return") -> {
                advanceRaw()
                val expr = if (!checkKind(CSharpTokenKind.SEMICOLON)) parseExpression() else null
                matchKind(CSharpTokenKind.SEMICOLON)
                CsStmt.Return(expr, rangeFrom(start))
            }
            checkText("yield") -> {
                advanceRaw()
                if (matchText("break")) {
                    matchKind(CSharpTokenKind.SEMICOLON)
                    CsStmt.YieldBreak(rangeFrom(start))
                } else {
                    expectText("return")
                    val expr = parseExpression()
                    matchKind(CSharpTokenKind.SEMICOLON)
                    CsStmt.YieldReturn(expr, rangeFrom(start))
                }
            }
            matchText("break") -> {
                matchKind(CSharpTokenKind.SEMICOLON)
                CsStmt.Break(rangeFrom(start))
            }
            matchText("continue") -> {
                matchKind(CSharpTokenKind.SEMICOLON)
                CsStmt.Continue(rangeFrom(start))
            }
            checkText("lock") -> {
                advanceRaw()
                expectKind(CSharpTokenKind.LPAREN, "'('")
                val target = parseExpression()
                matchKind(CSharpTokenKind.RPAREN)
                val body = parseStatement()
                CsStmt.Lock(target, body, rangeFrom(start))
            }
            checkText("checked") || checkText("unchecked") -> {
                val isUnchecked = checkText("unchecked")
                advanceRaw()
                val block = parseBlock()
                CsStmt.Checked(isUnchecked, block, rangeFrom(start))
            }
            isLocalVarDeclStart() -> parseLocalVarDecl(false, true)
            else -> {
                val expr = parseExpression()
                matchKind(CSharpTokenKind.SEMICOLON)
                CsStmt.ExprStmt(expr, rangeFrom(start))
            }
        }
    }

    private fun parseIfStmt(): CsStmt.If {
        val start = currentStart()
        expectText("if")
        expectKind(CSharpTokenKind.LPAREN, "'('")
        val cond = parseExpression()
        matchKind(CSharpTokenKind.RPAREN)
        val thenBranch = parseStatement()
        val elseBranch = if (matchText("else")) parseStatement() else null
        return CsStmt.If(cond, thenBranch, elseBranch, rangeFrom(start))
    }

    private fun parseSwitchStmt(): CsStmt.Switch {
        val start = currentStart()
        expectText("switch")
        expectKind(CSharpTokenKind.LPAREN, "'('")
        val expr = parseExpression()
        matchKind(CSharpTokenKind.RPAREN)
        expectKind(CSharpTokenKind.LBRACE, "'{'")
        val sections = mutableListOf<CsStmt.SwitchSection>()
        while (!isAtEnd() && !checkKind(CSharpTokenKind.RBRACE)) {
            val sStart = currentStart()
            val labels = mutableListOf<String>()
            while (checkText("case") || checkText("default")) {
                val lbl = StringBuilder()
                lbl.append(advanceText())
                while (!isAtEnd() && !checkKind(CSharpTokenKind.COLON)) {
                    lbl.append(' ').append(advanceText())
                }
                matchKind(CSharpTokenKind.COLON)
                labels.add(lbl.toString())
            }
            val stmts = mutableListOf<CsStmt>()
            while (!isAtEnd() && !checkText("case") && !checkText("default") && !checkKind(CSharpTokenKind.RBRACE)) {
                val before = cursor
                stmts.add(parseStatement())
                if (cursor == before && !isAtEnd()) advanceRaw()
            }
            sections.add(CsStmt.SwitchSection(labels, stmts, rangeFrom(sStart)))
        }
        matchKind(CSharpTokenKind.RBRACE)
        return CsStmt.Switch(expr, sections, rangeFrom(start))
    }

    private fun parseWhileStmt(): CsStmt.While {
        val start = currentStart()
        expectText("while")
        expectKind(CSharpTokenKind.LPAREN, "'('")
        val cond = parseExpression()
        matchKind(CSharpTokenKind.RPAREN)
        val body = parseStatement()
        return CsStmt.While(cond, body, rangeFrom(start))
    }

    private fun parseDoWhileStmt(): CsStmt.DoWhile {
        val start = currentStart()
        expectText("do")
        val body = parseStatement()
        expectText("while")
        expectKind(CSharpTokenKind.LPAREN, "'('")
        val cond = parseExpression()
        matchKind(CSharpTokenKind.RPAREN)
        matchKind(CSharpTokenKind.SEMICOLON)
        return CsStmt.DoWhile(body, cond, rangeFrom(start))
    }

    private fun parseForStmt(): CsStmt.For {
        val start = currentStart()
        expectText("for")
        expectKind(CSharpTokenKind.LPAREN, "'('")
        var initStmt: CsStmt? = null
        val initExprs = mutableListOf<CsExpr>()
        if (!checkKind(CSharpTokenKind.SEMICOLON)) {
            if (isLocalVarDeclStart()) {
                initStmt = parseLocalVarDecl(false, false)
            } else {
                initExprs.add(parseExpression())
                while (matchKind(CSharpTokenKind.COMMA)) initExprs.add(parseExpression())
            }
        }
        matchKind(CSharpTokenKind.SEMICOLON)
        val cond = if (!checkKind(CSharpTokenKind.SEMICOLON)) parseExpression() else null
        matchKind(CSharpTokenKind.SEMICOLON)
        val iters = mutableListOf<CsExpr>()
        if (!checkKind(CSharpTokenKind.RPAREN)) {
            iters.add(parseExpression())
            while (matchKind(CSharpTokenKind.COMMA)) iters.add(parseExpression())
        }
        matchKind(CSharpTokenKind.RPAREN)
        val body = parseStatement()
        return CsStmt.For(initStmt, initExprs, cond, iters, body, rangeFrom(start))
    }

    private fun parseForEachStmt(isAwait: Boolean): CsStmt.ForEach {
        val start = currentStart()
        expectText("foreach")
        expectKind(CSharpTokenKind.LPAREN, "'('")
        val elemType = parseTypeRef()
        val varName = if (isIdentifierLike()) advanceText() else ""
        expectText("in")
        val collection = parseExpression()
        matchKind(CSharpTokenKind.RPAREN)
        val body = parseStatement()
        return CsStmt.ForEach(isAwait, elemType, varName, collection, body, rangeFrom(start))
    }

    private fun parseUsingStmt(isAwait: Boolean): CsStmt {
        val start = currentStart()
        expectText("using")
        if (matchKind(CSharpTokenKind.LPAREN)) {
            val resDecl = if (isLocalVarDeclStart()) parseLocalVarDecl(true, false) else null
            val resExpr = if (resDecl == null) parseExpression() else null
            matchKind(CSharpTokenKind.RPAREN)
            val body = parseStatement()
            return CsStmt.UsingStmt(isAwait, resDecl, resExpr, body, rangeFrom(start))
        }
        return parseLocalVarDecl(true, true)
    }

    private fun parseTryStmt(): CsStmt.TryCatchFinally {
        val start = currentStart()
        expectText("try")
        val tryBlock = parseBlock()
        val catches = mutableListOf<CsStmt.CatchClause>()
        while (matchText("catch")) {
            val cStart = currentStart()
            var exType: CsTypeRef? = null
            var varName: String? = null
            if (matchKind(CSharpTokenKind.LPAREN)) {
                exType = parseTypeRef()
                if (isIdentifierLike()) varName = advanceText()
                matchKind(CSharpTokenKind.RPAREN)
            }
            val filter = if (matchText("when")) {
                expectKind(CSharpTokenKind.LPAREN, "'('")
                val e = parseExpression()
                matchKind(CSharpTokenKind.RPAREN)
                e
            } else null
            val block = parseBlock()
            catches.add(CsStmt.CatchClause(exType, varName, filter, block, rangeFrom(cStart)))
        }
        val finallyBlock = if (matchText("finally")) parseBlock() else null
        return CsStmt.TryCatchFinally(tryBlock, catches, finallyBlock, rangeFrom(start))
    }

    private fun isLocalVarDeclStart(): Boolean {
        var i = 0
        if (checkText("const", i) || checkText("ref", i)) i++
        if (checkText("var", i) && isIdentifierLike(i + 1)) return true
        if (checkKind(CSharpTokenKind.TYPE_KEYWORD, i)) {
            var j = i + 1
            while (checkKind(CSharpTokenKind.QUESTION, j) || checkKind(CSharpTokenKind.LBRACKET, j) || checkKind(CSharpTokenKind.RBRACKET, j) || checkKind(CSharpTokenKind.COMMA, j)) j++
            return isIdentifierLike(j)
        }
        if (isIdentifierLike(i)) {
            var j = i + 1
            while (checkKind(CSharpTokenKind.DOT, j) && isIdentifierLike(j + 1)) j += 2
            if (checkKind(CSharpTokenKind.LT, j)) {
                var depth = 0
                while (j < i + 64) {
                    when (peekKind(j)) {
                        CSharpTokenKind.LT -> depth++
                        CSharpTokenKind.GT -> { depth--; if (depth == 0) { j++; break } }
                        CSharpTokenKind.RSHIFT -> { depth -= 2; if (depth <= 0) { j++; break } }
                        CSharpTokenKind.EOF, CSharpTokenKind.SEMICOLON, CSharpTokenKind.LPAREN -> return false
                    }
                    j++
                }
            }
            while (checkKind(CSharpTokenKind.QUESTION, j) || checkKind(CSharpTokenKind.LBRACKET, j) || checkKind(CSharpTokenKind.RBRACKET, j) || checkKind(CSharpTokenKind.COMMA, j)) j++
            if (isIdentifierLike(j)) {
                val after = peekKind(j + 1)
                return after == CSharpTokenKind.ASSIGN || after == CSharpTokenKind.SEMICOLON || after == CSharpTokenKind.COMMA
            }
        }
        return false
    }

    private fun parseLocalVarDecl(isUsing: Boolean, consumeSemi: Boolean): CsStmt.LocalVarDecl {
        val start = currentStart()
        val isConst = matchText("const")
        val isRef = matchText("ref")
        val type = parseTypeRef()
        val decls = mutableListOf<CsStmt.LocalVarDeclarator>()
        while (!isAtEnd()) {
            val dStart = currentStart()
            val name = if (isIdentifierLike()) advanceText() else break
            val init = if (matchKind(CSharpTokenKind.ASSIGN)) parseExpression() else null
            decls.add(CsStmt.LocalVarDeclarator(name, init, rangeFrom(dStart)))
            if (!matchKind(CSharpTokenKind.COMMA)) break
        }
        if (consumeSemi) matchKind(CSharpTokenKind.SEMICOLON)
        return CsStmt.LocalVarDecl(isConst, isUsing, isRef, type, decls, rangeFrom(start))
    }

    // -------------------------------------------------------------------------
    // Expressions (Pratt parser)
    // -------------------------------------------------------------------------

    fun parseExpression(minPrec: Int = 0): CsExpr {
        var left = parsePrefix()

        while (!isAtEnd()) {
            // Assignment operators (right-associative, precedence 1)
            val assignOp = peekAssignOperator()
            if (assignOp != null && 1 >= minPrec) {
                advanceRaw()
                val right = parseExpression(1)
                left = CsExpr.Assign(assignOp, left, right, TextRange.of(left.range.start, right.range.end))
                continue
            }

            // Ternary ?: (right-associative, precedence 2)
            if (checkKind(CSharpTokenKind.QUESTION) && !checkKind(CSharpTokenKind.DOT, 1) && !checkKind(CSharpTokenKind.LBRACKET, 1) && 2 >= minPrec) {
                advanceRaw()
                val whenTrue = parseExpression(0)
                expectKind(CSharpTokenKind.COLON, "':'")
                val whenFalse = parseExpression(2)
                left = CsExpr.Conditional(left, whenTrue, whenFalse, TextRange.of(left.range.start, whenFalse.range.end))
                continue
            }

            // Switch expression: expr switch { arm => val, ... }
            if (checkText("switch") && checkKind(CSharpTokenKind.LBRACE, 1) && 13 >= minPrec) {
                left = parseSwitchExpr(left)
                continue
            }

            // With expression: expr with { Prop = val }
            if (checkText("with") && checkKind(CSharpTokenKind.LBRACE, 1) && 14 >= minPrec) {
                left = parseWithExpr(left)
                continue
            }

            // Type check / cast: is / as
            if ((checkText("is") || checkText("as")) && 9 >= minPrec) {
                val op = advanceText()
                val type = parseTypeRef()
                val designation = if (op == "is" && isIdentifierLike()) advanceText() else null
                left = CsExpr.TypeCheck(left, op, type, designation, rangeFrom(left.range.start))
                continue
            }

            // Range operator: a..b
            if (checkText("..") && 12 >= minPrec) {
                advanceRaw()
                val right = if (isExpressionStart()) parseExpression(13) else null
                val end = right?.range?.end ?: prevEnd()
                left = CsExpr.RangeExpr(left, right, TextRange.of(left.range.start, end))
                continue
            }

            // Binary operator
            val binPrec = binaryPrecedence(peekText())
            if (binPrec > 0 && binPrec >= minPrec) {
                val op = advanceText()
                val nextMin = if (op == "??") binPrec else binPrec + 1
                val right = parseExpression(nextMin)
                left = CsExpr.Binary(op, left, right, TextRange.of(left.range.start, right.range.end))
                continue
            }

            break
        }
        return left
    }

    private fun parsePrefix(): CsExpr {
        val start = currentStart()
        val expr: CsExpr = when {
            matchText("await") -> {
                val operand = parsePrefix()
                CsExpr.AwaitExpr(operand, rangeFrom(start))
            }
            checkText("ref") || checkText("out") || checkText("in") -> {
                val mod = advanceText()
                val operand = parsePrefix()
                CsExpr.RefExpr(mod, operand, rangeFrom(start))
            }
            matchText("throw") -> {
                val operand = parseExpression(0)
                CsExpr.ThrowExpr(operand, rangeFrom(start))
            }
            checkText("^") -> {
                advanceRaw()
                val operand = parsePrefix()
                CsExpr.IndexFromEnd(operand, rangeFrom(start))
            }
            checkText("..") -> {
                advanceRaw()
                val end = if (isExpressionStart()) parseExpression(13) else null
                CsExpr.RangeExpr(null, end, rangeFrom(start))
            }
            checkText("!") || checkText("~") || checkText("+") || checkText("-") || checkText("++") || checkText("--") -> {
                val op = advanceText()
                val operand = parsePrefix()
                CsExpr.Prefix(op, operand, rangeFrom(start))
            }
            checkText("new") -> parseNewExpr()
            checkText("typeof") -> {
                advanceRaw()
                expectKind(CSharpTokenKind.LPAREN, "'('")
                val t = parseTypeRef()
                matchKind(CSharpTokenKind.RPAREN)
                CsExpr.TypeOfExpr(t, rangeFrom(start))
            }
            checkText("sizeof") -> {
                advanceRaw()
                expectKind(CSharpTokenKind.LPAREN, "'('")
                val t = parseTypeRef()
                matchKind(CSharpTokenKind.RPAREN)
                CsExpr.SizeOfExpr(t, rangeFrom(start))
            }
            checkText("default") -> {
                advanceRaw()
                if (matchKind(CSharpTokenKind.LPAREN)) {
                    val t = parseTypeRef()
                    matchKind(CSharpTokenKind.RPAREN)
                    CsExpr.DefaultExpr(t, rangeFrom(start))
                } else {
                    CsExpr.Literal("default", CsExpr.LiteralKind.DEFAULT, rangeFrom(start))
                }
            }
            checkText("nameof") -> {
                advanceRaw()
                expectKind(CSharpTokenKind.LPAREN, "'('")
                val target = parseExpression(0)
                matchKind(CSharpTokenKind.RPAREN)
                CsExpr.NameOfExpr(target, rangeFrom(start))
            }
            checkText("async") && isLambdaStart(1) -> parseLambda(true, false)
            checkText("static") && checkText("async", 1) && isLambdaStart(2) -> {
                advanceRaw(); parseLambda(true, true)
            }
            checkText("static") && isLambdaStart(1) -> {
                advanceRaw(); parseLambda(false, true)
            }
            isIdentifierLike() && checkKind(CSharpTokenKind.LAMBDA_ARROW, 1) -> parseLambda(false, false)
            checkKind(CSharpTokenKind.LPAREN) && isLambdaStart(0) -> parseLambda(false, false)
            checkKind(CSharpTokenKind.LPAREN) -> parseParenOrCastOrTuple()
            checkKind(CSharpTokenKind.LBRACKET) -> parseCollectionExpr()
            checkKind(CSharpTokenKind.INTERP_START) -> parseInterpolatedString()
            checkKind(CSharpTokenKind.NUMBER) -> CsExpr.Literal(advanceText(), CsExpr.LiteralKind.NUMBER, rangeFrom(start))
            checkKind(CSharpTokenKind.STRING) -> CsExpr.Literal(advanceText(), CsExpr.LiteralKind.STRING, rangeFrom(start))
            checkKind(CSharpTokenKind.RAW_STRING) -> CsExpr.Literal(advanceText(), CsExpr.LiteralKind.RAW_STRING, rangeFrom(start))
            checkKind(CSharpTokenKind.CHAR_LITERAL) -> CsExpr.Literal(advanceText(), CsExpr.LiteralKind.CHAR, rangeFrom(start))
            checkText("true") || checkText("false") -> CsExpr.Literal(advanceText(), CsExpr.LiteralKind.BOOL, rangeFrom(start))
            matchText("null") -> CsExpr.Literal("null", CsExpr.LiteralKind.NULL, rangeFrom(start))
            matchText("this") -> CsExpr.ThisExpr(rangeFrom(start))
            matchText("base") -> CsExpr.BaseExpr(rangeFrom(start))
            checkKind(CSharpTokenKind.TYPE_KEYWORD) -> {
                val t = CsTypeRef.Predefined(advanceText(), rangeFrom(start))
                CsExpr.TypeRefExpr(t, rangeFrom(start))
            }
            isIdentifierLike() -> CsExpr.Identifier(advanceText(), rangeFrom(start))
            else -> CsExpr.Error(advanceText(), rangeFrom(start))
        }
        return parsePostfix(expr)
    }

    private fun parsePostfix(initial: CsExpr): CsExpr {
        var expr = initial
        while (!isAtEnd()) {
            when {
                checkKind(CSharpTokenKind.DOT) -> {
                    advanceRaw()
                    val name = if (isIdentifierLike() || checkKind(CSharpTokenKind.KEYWORD)) advanceText() else ""
                    val typeArgs = if (checkKind(CSharpTokenKind.LT) && looksLikeGenericArgs()) parseTypeArgumentList() else emptyList()
                    expr = CsExpr.MemberAccess(expr, name, typeArgs, false, rangeFrom(expr.range.start))
                }
                checkKind(CSharpTokenKind.QUESTION) && checkKind(CSharpTokenKind.DOT, 1) -> {
                    advanceRaw(); advanceRaw()
                    val name = if (isIdentifierLike() || checkKind(CSharpTokenKind.KEYWORD)) advanceText() else ""
                    val typeArgs = if (checkKind(CSharpTokenKind.LT) && looksLikeGenericArgs()) parseTypeArgumentList() else emptyList()
                    expr = CsExpr.MemberAccess(expr, name, typeArgs, true, rangeFrom(expr.range.start))
                }
                checkKind(CSharpTokenKind.QUESTION) && checkKind(CSharpTokenKind.LBRACKET, 1) -> {
                    advanceRaw()
                    val args = parseBracketArgumentList()
                    expr = CsExpr.ElementAccess(expr, args, true, rangeFrom(expr.range.start))
                }
                checkKind(CSharpTokenKind.LPAREN) -> {
                    val args = parseArgumentList()
                    expr = CsExpr.Invocation(expr, args, rangeFrom(expr.range.start))
                }
                checkKind(CSharpTokenKind.LBRACKET) -> {
                    val args = parseBracketArgumentList()
                    expr = CsExpr.ElementAccess(expr, args, false, rangeFrom(expr.range.start))
                }
                checkText("++") || checkText("--") || checkText("!") -> {
                    val op = advanceText()
                    expr = CsExpr.Postfix(expr, op, rangeFrom(expr.range.start))
                }
                else -> break
            }
        }
        return expr
    }

    private fun parseNewExpr(): CsExpr {
        val start = currentStart()
        expectText("new")
        // Target-typed new(...)
        if (checkKind(CSharpTokenKind.LPAREN)) {
            val args = parseArgumentList()
            val init = if (checkKind(CSharpTokenKind.LBRACE)) parseInitializerList() else emptyList()
            return CsExpr.NewObject(null, args, init, rangeFrom(start))
        }
        // Implicitly typed array new[] { ... }
        if (checkKind(CSharpTokenKind.LBRACKET)) {
            advanceRaw()
            while (matchKind(CSharpTokenKind.COMMA)) {}
            matchKind(CSharpTokenKind.RBRACKET)
            val init = if (checkKind(CSharpTokenKind.LBRACE)) parseInitializerList() else emptyList()
            return CsExpr.NewArray(null, emptyList(), init, rangeFrom(start))
        }
        // Anonymous object new { ... }
        if (checkKind(CSharpTokenKind.LBRACE)) {
            val init = parseInitializerList()
            return CsExpr.NewObject(null, emptyList(), init, rangeFrom(start))
        }
        val type = parseTypeRef()
        if (checkKind(CSharpTokenKind.LBRACKET)) {
            val sizes = mutableListOf<CsExpr>()
            advanceRaw()
            while (!isAtEnd() && !checkKind(CSharpTokenKind.RBRACKET)) {
                sizes.add(parseExpression(0))
                if (!matchKind(CSharpTokenKind.COMMA)) break
            }
            matchKind(CSharpTokenKind.RBRACKET)
            val init = if (checkKind(CSharpTokenKind.LBRACE)) parseInitializerList() else emptyList()
            return CsExpr.NewArray(type, sizes, init, rangeFrom(start))
        }
        val args = if (checkKind(CSharpTokenKind.LPAREN)) parseArgumentList() else emptyList()
        val init = if (checkKind(CSharpTokenKind.LBRACE)) parseInitializerList() else emptyList()
        return CsExpr.NewObject(type, args, init, rangeFrom(start))
    }

    private fun parseInitializerList(): List<CsExpr> {
        expectKind(CSharpTokenKind.LBRACE, "'{'")
        val items = mutableListOf<CsExpr>()
        while (!isAtEnd() && !checkKind(CSharpTokenKind.RBRACE)) {
            items.add(parseExpression(0))
            if (!matchKind(CSharpTokenKind.COMMA)) break
        }
        matchKind(CSharpTokenKind.RBRACE)
        return items
    }

    private fun parseCollectionExpr(): CsExpr.CollectionExpr {
        val start = currentStart()
        expectKind(CSharpTokenKind.LBRACKET, "'['")
        val elements = mutableListOf<CsExpr>()
        while (!isAtEnd() && !checkKind(CSharpTokenKind.RBRACKET)) {
            if (checkText("..")) {
                val sStart = currentStart()
                advanceRaw()
                val inner = parseExpression(0)
                elements.add(CsExpr.Spread(inner, rangeFrom(sStart)))
            } else {
                elements.add(parseExpression(0))
            }
            if (!matchKind(CSharpTokenKind.COMMA)) break
        }
        matchKind(CSharpTokenKind.RBRACKET)
        return CsExpr.CollectionExpr(elements, rangeFrom(start))
    }

    private fun parseInterpolatedString(): CsExpr.InterpolatedString {
        val start = currentStart()
        advanceRaw() // INTERP_START
        val parts = mutableListOf<CsExpr.InterpolatedStringPart>()
        while (!isAtEnd() && !checkKind(CSharpTokenKind.INTERP_END)) {
            val pStart = currentStart()
            when {
                matchKind(CSharpTokenKind.INTERP_EXPR_START) -> {
                    val expr = parseExpression(0)
                    val fmt = if (checkKind(CSharpTokenKind.INTERP_FORMAT_SPEC)) advanceText() else null
                    matchKind(CSharpTokenKind.INTERP_EXPR_END)
                    parts.add(CsExpr.InterpolatedStringPart(expression = expr, formatSpec = fmt, range = rangeFrom(pStart)))
                }
                else -> {
                    val txt = advanceText()
                    parts.add(CsExpr.InterpolatedStringPart(text = txt, range = rangeFrom(pStart)))
                }
            }
        }
        matchKind(CSharpTokenKind.INTERP_END)
        return CsExpr.InterpolatedString(parts, rangeFrom(start))
    }

    private fun parseSwitchExpr(subject: CsExpr): CsExpr.SwitchExpr {
        expectText("switch")
        expectKind(CSharpTokenKind.LBRACE, "'{'")
        val arms = mutableListOf<CsExpr.SwitchArm>()
        while (!isAtEnd() && !checkKind(CSharpTokenKind.RBRACE)) {
            val aStart = currentStart()
            val pat = StringBuilder()
            while (!isAtEnd() && !checkKind(CSharpTokenKind.LAMBDA_ARROW) && !checkText("when") && !checkKind(CSharpTokenKind.RBRACE)) {
                if (pat.isNotEmpty()) pat.append(' ')
                pat.append(advanceText())
            }
            val guard = if (matchText("when")) parseExpression(0) else null
            expectKind(CSharpTokenKind.LAMBDA_ARROW, "'=>'")
            val body = parseExpression(0)
            arms.add(CsExpr.SwitchArm(pat.toString(), guard, body, rangeFrom(aStart)))
            if (!matchKind(CSharpTokenKind.COMMA)) break
        }
        matchKind(CSharpTokenKind.RBRACE)
        return CsExpr.SwitchExpr(subject, arms, rangeFrom(subject.range.start))
    }

    private fun parseWithExpr(target: CsExpr): CsExpr.WithExpr {
        expectText("with")
        val init = parseInitializerList()
        return CsExpr.WithExpr(target, init, rangeFrom(target.range.start))
    }

    private fun isLambdaStart(offset: Int): Boolean {
        if (isIdentifierLike(offset) && checkKind(CSharpTokenKind.LAMBDA_ARROW, offset + 1)) return true
        if (!checkKind(CSharpTokenKind.LPAREN, offset)) return false
        var depth = 0
        var i = offset
        while (i < offset + 128) {
            when (peekKind(i)) {
                CSharpTokenKind.EOF -> return false
                CSharpTokenKind.LPAREN -> depth++
                CSharpTokenKind.RPAREN -> {
                    depth--
                    if (depth == 0) return checkKind(CSharpTokenKind.LAMBDA_ARROW, i + 1)
                }
            }
            i++
        }
        return false
    }

    private fun parseLambda(isAsync: Boolean, isStatic: Boolean): CsExpr.Lambda {
        val start = currentStart()
        if (isAsync) matchText("async")
        val params = mutableListOf<CsExpr.LambdaParam>()
        if (matchKind(CSharpTokenKind.LPAREN)) {
            while (!isAtEnd() && !checkKind(CSharpTokenKind.RPAREN)) {
                val pStart = currentStart()
                val mod = if (peekText() in PARAM_MODIFIERS) advanceText() else null
                if (isIdentifierLike() && (checkKind(CSharpTokenKind.COMMA, 1) || checkKind(CSharpTokenKind.RPAREN, 1))) {
                    params.add(CsExpr.LambdaParam(mod, null, advanceText(), rangeFrom(pStart)))
                } else {
                    val t = parseTypeRef()
                    val n = if (isIdentifierLike()) advanceText() else ""
                    params.add(CsExpr.LambdaParam(mod, t, n, rangeFrom(pStart)))
                }
                if (!matchKind(CSharpTokenKind.COMMA)) break
            }
            matchKind(CSharpTokenKind.RPAREN)
        } else {
            val pStart = currentStart()
            params.add(CsExpr.LambdaParam(null, null, advanceText(), rangeFrom(pStart)))
        }
        expectKind(CSharpTokenKind.LAMBDA_ARROW, "'=>'")
        return if (checkKind(CSharpTokenKind.LBRACE)) {
            val block = parseBlock()
            CsExpr.Lambda(isAsync, isStatic, params, null, block, rangeFrom(start))
        } else {
            val body = parseExpression(0)
            CsExpr.Lambda(isAsync, isStatic, params, body, null, rangeFrom(start))
        }
    }

    private fun parseParenOrCastOrTuple(): CsExpr {
        val start = currentStart()
        val saved = cursor
        // Try C# cast: (Type)expr
        if (looksLikeCast()) {
            advanceRaw() // (
            val targetType = parseTypeRef()
            if (matchKind(CSharpTokenKind.RPAREN) && isExpressionStart()) {
                val operand = parsePrefix()
                return CsExpr.Cast(targetType, operand, rangeFrom(start))
            }
            cursor = saved
        }
        expectKind(CSharpTokenKind.LPAREN, "'('")
        val first = parseExpression(0)
        if (matchKind(CSharpTokenKind.COMMA)) {
            val elems = mutableListOf(first)
            while (!isAtEnd() && !checkKind(CSharpTokenKind.RPAREN)) {
                elems.add(parseExpression(0))
                if (!matchKind(CSharpTokenKind.COMMA)) break
            }
            matchKind(CSharpTokenKind.RPAREN)
            return CsExpr.TupleExpr(elems, rangeFrom(start))
        }
        matchKind(CSharpTokenKind.RPAREN)
        return CsExpr.Parenthesized(first, rangeFrom(start))
    }

    private fun looksLikeCast(): Boolean {
        if (!checkKind(CSharpTokenKind.LPAREN)) return false
        var depth = 0
        var i = 0
        while (i < 64) {
            val k = peekKind(i)
            when (k) {
                CSharpTokenKind.EOF, CSharpTokenKind.SEMICOLON -> return false
                CSharpTokenKind.LPAREN -> depth++
                CSharpTokenKind.RPAREN -> {
                    depth--
                    if (depth == 0) {
                        val after = peekKind(i + 1)
                        return after == CSharpTokenKind.IDENTIFIER ||
                            after == CSharpTokenKind.NUMBER ||
                            after == CSharpTokenKind.STRING ||
                            after == CSharpTokenKind.CHAR_LITERAL ||
                            after == CSharpTokenKind.LPAREN ||
                            after == CSharpTokenKind.SOFT_KEYWORD ||
                            peekText(i + 1) == "this" || peekText(i + 1) == "base" ||
                            peekText(i + 1) == "new" || peekText(i + 1) == "null" ||
                            peekText(i + 1) == "true" || peekText(i + 1) == "false" ||
                            peekText(i + 1) == "!" || peekText(i + 1) == "~"
                    }
                }
                CSharpTokenKind.TYPE_KEYWORD -> {}
                CSharpTokenKind.IDENTIFIER, CSharpTokenKind.DOT, CSharpTokenKind.LT, CSharpTokenKind.GT,
                CSharpTokenKind.QUESTION, CSharpTokenKind.LBRACKET, CSharpTokenKind.RBRACKET -> {}
                else -> return false
            }
            i++
        }
        return false
    }

    private fun parseArgumentList(): List<CsExpr.Argument> {
        expectKind(CSharpTokenKind.LPAREN, "'('")
        val args = mutableListOf<CsExpr.Argument>()
        while (!isAtEnd() && !checkKind(CSharpTokenKind.RPAREN)) {
            args.add(parseArgument())
            if (!matchKind(CSharpTokenKind.COMMA)) break
        }
        matchKind(CSharpTokenKind.RPAREN)
        return args
    }

    private fun parseBracketArgumentList(): List<CsExpr.Argument> {
        expectKind(CSharpTokenKind.LBRACKET, "'['")
        val args = mutableListOf<CsExpr.Argument>()
        while (!isAtEnd() && !checkKind(CSharpTokenKind.RBRACKET)) {
            args.add(parseArgument())
            if (!matchKind(CSharpTokenKind.COMMA)) break
        }
        matchKind(CSharpTokenKind.RBRACKET)
        return args
    }

    private fun parseArgument(): CsExpr.Argument {
        val start = currentStart()
        var name: String? = null
        if (isIdentifierLike() && checkKind(CSharpTokenKind.COLON, 1)) {
            name = advanceText()
            advanceRaw() // :
        }
        val mod = if (checkText("ref") || checkText("out") || checkText("in")) advanceText() else null
        val expr = parseExpression(0)
        return CsExpr.Argument(name, mod, expr, rangeFrom(start))
    }

    private fun isExpressionStart(): Boolean {
        val k = peekKind()
        return k == CSharpTokenKind.IDENTIFIER || k == CSharpTokenKind.SOFT_KEYWORD ||
            k == CSharpTokenKind.TYPE_KEYWORD || k == CSharpTokenKind.NUMBER ||
            k == CSharpTokenKind.STRING || k == CSharpTokenKind.RAW_STRING ||
            k == CSharpTokenKind.CHAR_LITERAL || k == CSharpTokenKind.INTERP_START ||
            k == CSharpTokenKind.LPAREN || k == CSharpTokenKind.LBRACKET ||
            peekText() in EXPR_START_KEYWORDS
    }

    private fun peekAssignOperator(): String? {
        val t = peekText()
        return if (t in ASSIGN_OPS) t else null
    }

    private fun binaryPrecedence(op: String): Int = when (op) {
        "??" -> 3
        "||" -> 4
        "&&" -> 5
        "|" -> 6
        "^" -> 7
        "&" -> 8
        "==", "!=" -> 9
        "<", ">", "<=", ">=" -> 10
        "<<", ">>", ">>>" -> 11
        "+", "-" -> 12
        "*", "/", "%" -> 13
        else -> 0
    }

    companion object {
        private val MODIFIERS = setOf(
            "public", "private", "protected", "internal",
            "static", "abstract", "virtual", "override", "sealed",
            "readonly", "required", "async", "partial", "unsafe",
            "extern", "new", "const", "volatile", "file", "scoped", "ref"
        )
        private val PARAM_MODIFIERS = setOf("ref", "out", "in", "params", "this", "scoped")
        private val ATTR_TARGETS = setOf("assembly", "module", "field", "event", "method", "param", "property", "return", "type")
        private val ASSIGN_OPS = setOf(
            "=", "+=", "-=", "*=", "/=", "%=", "&=", "|=", "^=", "<<=", ">>=", ">>>=", "??="
        )
        private val EXPR_START_KEYWORDS = setOf(
            "new", "typeof", "sizeof", "default", "nameof", "await", "ref", "out", "in",
            "throw", "this", "base", "true", "false", "null", "async", "static",
            "!", "~", "+", "-", "++", "--", "^", ".."
        )
    }
}
