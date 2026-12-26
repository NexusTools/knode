package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.lex.CanonicalKeyInterner
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.php.PhpLexer
import com.nexustools.knode.ast.php.PhpTokenKind
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange

/**
 * Compiler-grade recursive-descent + precedence-climbing PHP 7.4-8.5 parser.
 * Reads directly from [PhpLexer]'s primitive SoA `IntArray` buffers with zero
 * per-token object allocations.
 */
class PhpCompilerParser(
    private val doc: SourceDocument,
    private val tokenKinds: IntArray,
    private val tokenStarts: IntArray,
    private val tokenEnds: IntArray,
    private val tokenFlags: IntArray,
    private val tokenCount: Int,
    private val haltedOffset: Int = -1,
    private val options: AstParseOptions = AstParseOptions(errorRecovery = false)
) {
    private val src: String = doc.text
    private val interner = CanonicalKeyInterner()
    private val budgetCheck: (() -> Unit)? = options.budgetCheck
    private var budgetOps: Int = 0
    private var pos: Int = 0

    fun parse(): PhpProgram {
        skipTrivia()
        val startOffset = if (pos < tokenCount) tokenStarts[pos] else 0
        val statements = ArrayList<PhpStatement>()
        while (!isAtEnd()) {
            checkBudget()
            val stmt = parseTopLevelStatement()
            if (stmt != null) {
                statements.add(stmt)
            }
            skipTrivia()
        }
        val endOffset = if (statements.isNotEmpty()) statements.last().range.end else src.length
        return PhpProgram(
            statements = statements,
            document = doc,
            range = TextRange.of(startOffset.coerceAtMost(endOffset), endOffset.coerceAtLeast(startOffset))
        )
    }

    private fun parseTopLevelStatement(): PhpStatement? {
        skipTrivia()
        if (isAtEnd()) return null
        return when (peekKind()) {
            PhpTokenKind.OPEN_TAG -> {
                advance()
                null
            }
            PhpTokenKind.OPEN_TAG_ECHO -> parseShortEcho()
            PhpTokenKind.CLOSE_TAG -> {
                advance()
                null
            }
            PhpTokenKind.INLINE_HTML -> {
                val idx = advance()
                PhpInlineHtmlStmt(
                    value = src.substring(tokenStarts[idx], tokenEnds[idx]),
                    range = TextRange.of(tokenStarts[idx], tokenEnds[idx])
                )
            }
            else -> parseStatement()
        }
    }

    private fun parseShortEcho(): PhpEchoStmt {
        val openIdx = advance()
        val start = tokenStarts[openIdx]
        val exprs = ArrayList<PhpExpression>()
        skipTrivia()
        if (!isAtEnd() && peekKind() != PhpTokenKind.CLOSE_TAG && peekKind() != PhpTokenKind.SEMI) {
            exprs.add(parseExpression())
            while (match(PhpTokenKind.COMMA)) {
                exprs.add(parseExpression())
            }
        }
        match(PhpTokenKind.SEMI)
        val end = if (peekKind() == PhpTokenKind.CLOSE_TAG) {
            val c = advance()
            tokenEnds[c]
        } else {
            lastEnd(start)
        }
        return PhpEchoStmt(expressions = exprs, isShortTag = true, range = TextRange.of(start, end))
    }

    private fun parseStatement(): PhpStatement {
        skipTrivia()
        val k = peekKind()
        if (k == PhpTokenKind.SEMI) {
            val idx = advance()
            return PhpBlockStmt(emptyList(), TextRange.of(tokenStarts[idx], tokenEnds[idx]))
        }
        if (k == PhpTokenKind.LBRACE) {
            val start = tokenStarts[pos]
            val stmts = parseBlock()
            return PhpBlockStmt(stmts, TextRange.of(start, lastEnd(start)))
        }
        if (k == PhpTokenKind.ATTR_START) {
            val attrs = parseAttributes()
            return parseAttributedDeclaration(attrs)
        }
        return when (k) {
            PhpTokenKind.KW_NAMESPACE -> parseNamespace()
            PhpTokenKind.KW_USE -> parseUse()
            PhpTokenKind.KW_CLASS, PhpTokenKind.KW_ABSTRACT, PhpTokenKind.KW_FINAL, PhpTokenKind.KW_READONLY ->
                parseClassDecl(emptyList())
            PhpTokenKind.KW_INTERFACE -> parseInterfaceDecl(emptyList())
            PhpTokenKind.KW_TRAIT -> parseTraitDecl(emptyList())
            PhpTokenKind.KW_ENUM -> {
                if (isIdentLike(peekKind(1))) {
                    parseEnumDecl(emptyList())
                } else {
                    val start = tokenStarts[pos]
                    val expr = parseExpression()
                    expectSemiOrCloseTag("Expected ';' after expression")
                    PhpExprStmt(expr, TextRange.of(start, lastEnd(start)))
                }
            }
            PhpTokenKind.KW_FUNCTION -> {
                val next = peekKind(1)
                val isClosure = next == PhpTokenKind.LPAREN ||
                    (next == PhpTokenKind.AMP && peekKind(2) == PhpTokenKind.LPAREN)
                if (isClosure) {
                    val start = tokenStarts[pos]
                    val expr = parseClosure(isStatic = false, attrs = emptyList())
                    expectSemiOrCloseTag("Expected ';' after closure")
                    PhpExprStmt(expr, TextRange.of(start, lastEnd(start)))
                } else {
                    parseFunctionDecl(emptyList())
                }
            }
            PhpTokenKind.KW_CONST -> parseConstDecl(emptyList(), null, false)
            PhpTokenKind.KW_ECHO -> parseEcho()
            PhpTokenKind.KW_RETURN -> parseReturn()
            PhpTokenKind.KW_IF -> parseIf()
            PhpTokenKind.KW_WHILE -> parseWhile()
            PhpTokenKind.KW_DO -> parseDoWhile()
            PhpTokenKind.KW_FOR -> parseFor()
            PhpTokenKind.KW_FOREACH -> parseForeach()
            PhpTokenKind.KW_SWITCH -> parseSwitch()
            PhpTokenKind.KW_TRY -> parseTry()
            PhpTokenKind.KW_THROW -> parseThrowStmt()
            PhpTokenKind.KW_BREAK -> parseBreakStmt()
            PhpTokenKind.KW_CONTINUE -> parseContinueStmt()
            PhpTokenKind.KW_GLOBAL -> parseGlobalStmt()
            PhpTokenKind.KW_STATIC -> {
                val saved = pos
                advance()
                skipTrivia()
                if (peekKind() == PhpTokenKind.VARIABLE) {
                    pos = saved
                    parseStaticVarStmt()
                } else {
                    pos = saved
                    val start = tokenStarts[pos]
                    val expr = parseExpression()
                    expectSemiOrCloseTag("Expected ';' after expression")
                    PhpExprStmt(expr, TextRange.of(start, lastEnd(start)))
                }
            }
            PhpTokenKind.KW_UNSET -> parseUnsetStmt()
            PhpTokenKind.KW_GOTO -> parseGotoStmt()
            PhpTokenKind.KW_DECLARE -> parseDeclare()
            PhpTokenKind.KW_HALT_COMPILER -> parseHaltCompiler()
            else -> {
                if (k == PhpTokenKind.IDENT) {
                    val saved = pos
                    val labelIdx = advance()
                    skipTrivia()
                    if (match(PhpTokenKind.COLON)) {
                        val labelName = tokenText(labelIdx)
                        return PhpLabelStmt(
                            name = labelName,
                            canonicalKey = interner.canonicalizeSeparatedLower(labelName),
                            range = TextRange.of(tokenStarts[labelIdx], lastEnd(tokenStarts[labelIdx]))
                        )
                    }
                    pos = saved
                }
                val start = tokenStarts[pos]
                val expr = parseExpression()
                expectSemiOrCloseTag("Expected ';' after expression")
                PhpExprStmt(expr, TextRange.of(start, lastEnd(start)))
            }
        }
    }

    private fun parseAttributedDeclaration(attrs: List<PhpAttributeNode>): PhpStatement {
        skipTrivia()
        return when (peekKind()) {
            PhpTokenKind.KW_CLASS, PhpTokenKind.KW_ABSTRACT, PhpTokenKind.KW_FINAL, PhpTokenKind.KW_READONLY ->
                parseClassDecl(attrs)
            PhpTokenKind.KW_INTERFACE -> parseInterfaceDecl(attrs)
            PhpTokenKind.KW_TRAIT -> parseTraitDecl(attrs)
            PhpTokenKind.KW_ENUM -> parseEnumDecl(attrs)
            PhpTokenKind.KW_FUNCTION -> {
                val next = peekKind(1)
                val isClosure = next == PhpTokenKind.LPAREN ||
                    (next == PhpTokenKind.AMP && peekKind(2) == PhpTokenKind.LPAREN)
                if (isClosure) {
                    val start = if (attrs.isNotEmpty()) attrs.first().range.start else tokenStarts[pos]
                    val expr = parseClosure(isStatic = false, attrs = attrs)
                    expectSemiOrCloseTag("Expected ';' after attributed closure")
                    PhpExprStmt(expr, TextRange.of(start, lastEnd(start)))
                } else {
                    parseFunctionDecl(attrs)
                }
            }
            PhpTokenKind.KW_CONST -> parseConstDecl(attrs, null, false)
            PhpTokenKind.KW_FN -> {
                val start = if (attrs.isNotEmpty()) attrs.first().range.start else tokenStarts[pos]
                val expr = parseArrowFunction(isStatic = false, attrs = attrs)
                expectSemiOrCloseTag("Expected ';' after attributed arrow function")
                PhpExprStmt(expr, TextRange.of(start, lastEnd(start)))
            }
            PhpTokenKind.KW_STATIC -> {
                val start = if (attrs.isNotEmpty()) attrs.first().range.start else tokenStarts[pos]
                advance()
                skipTrivia()
                val expr = when (peekKind()) {
                    PhpTokenKind.KW_FN -> parseArrowFunction(isStatic = true, attrs = attrs)
                    PhpTokenKind.KW_FUNCTION -> parseClosure(isStatic = true, attrs = attrs)
                    else -> throw errorAtCurrent("Unexpected token after 'static' in attributed declaration: ${tokenTextAt(pos)}")
                }
                expectSemiOrCloseTag("Expected ';' after attributed static closure/arrow function")
                PhpExprStmt(expr, TextRange.of(start, lastEnd(start)))
            }
            else -> throw errorAtCurrent("Unexpected token after attribute: ${tokenTextAt(pos)}")
        }
    }

    private fun parseAttributes(): List<PhpAttributeNode> {
        val list = ArrayList<PhpAttributeNode>()
        while (peekKind() == PhpTokenKind.ATTR_START) {
            val start = tokenStarts[advance()]
            while (!isAtEnd()) {
                skipTrivia()
                if (peekKind() == PhpTokenKind.RBRACKET) break
                val (name, nameRange, _) = parseQualifiedName()
                val args = if (peekKind() == PhpTokenKind.LPAREN) parseArgumentList() else emptyList()
                list.add(
                    PhpAttributeNode(
                        name = name,
                        canonicalKey = interner.canonicalizeSeparatedLower(name),
                        arguments = args,
                        range = TextRange.of(nameRange.start, lastEnd(nameRange.end))
                    )
                )
                if (!match(PhpTokenKind.COMMA)) break
            }
            expect(PhpTokenKind.RBRACKET, "Expected ']' closing attribute")
            if (list.isNotEmpty() && list.last().range.start < start) {
                // noop
            }
            skipTrivia()
        }
        return list
    }

    private fun parseNamespace(): PhpNamespaceStmt {
        val start = tokenStarts[advance()]
        skipTrivia()
        val name: String?
        val key: String?
        if (peekKind() == PhpTokenKind.LBRACE || peekKind() == PhpTokenKind.SEMI) {
            name = null
            key = null
        } else {
            val (n, _, _) = parseQualifiedName()
            name = n
            key = interner.canonicalizeSeparatedLower(n)
        }
        skipTrivia()
        val body = if (peekKind() == PhpTokenKind.LBRACE) {
            parseBlock()
        } else {
            expect(PhpTokenKind.SEMI, "Expected ';' or '{' after namespace declaration")
            val stmts = ArrayList<PhpStatement>()
            while (!isAtEnd()) {
                skipTrivia()
                if (peekKind() == PhpTokenKind.KW_NAMESPACE) break
                val stmt = parseTopLevelStatement()
                if (stmt != null) {
                    stmts.add(stmt)
                }
            }
            stmts
        }
        return PhpNamespaceStmt(name, key, body, TextRange.of(start, lastEnd(start)))
    }

    private fun parseUse(): PhpUseStmt {
        val start = tokenStarts[advance()]
        skipTrivia()
        val useKind = when (peekKind()) {
            PhpTokenKind.KW_FUNCTION -> { advance(); "function" }
            PhpTokenKind.KW_CONST -> { advance(); "const" }
            else -> "class"
        }
        val (name, nameRange, _) = parseQualifiedName()
        skipTrivia()
        if (match(PhpTokenKind.LBRACE)) {
            val aliases = ArrayList<PhpUseAliasNode>()
            while (!isAtEnd()) {
                skipTrivia()
                if (peekKind() == PhpTokenKind.RBRACE) break
                val aStart = tokenStarts[pos]
                val itemKind = when (peekKind()) {
                    PhpTokenKind.KW_FUNCTION -> { advance(); "function" }
                    PhpTokenKind.KW_CONST -> { advance(); "const" }
                    else -> useKind
                }
                val (itemName, _, _) = parseQualifiedName()
                val itemAlias = if (match(PhpTokenKind.KW_AS)) {
                    val aIdx = expect(PhpTokenKind.IDENT, "Expected alias identifier after 'as'")
                    tokenText(aIdx)
                } else {
                    null
                }
                val fullName = if (name.endsWith('\\')) "$name$itemName" else "$name\\$itemName"
                val itemKey = if (itemKind == "const") {
                    interner.canonicalizePrefixLowerLeafExact(fullName)
                } else {
                    interner.canonicalizeSeparatedLower(fullName)
                }
                aliases.add(
                    PhpUseAliasNode(
                        useKind = itemKind,
                        name = itemName,
                        alias = itemAlias,
                        range = TextRange.of(aStart, lastEnd(aStart)),
                        canonicalKey = itemKey
                    )
                )
                if (!match(PhpTokenKind.COMMA)) break
            }
            expect(PhpTokenKind.RBRACE, "Expected '}' closing group use statement")
            expect(PhpTokenKind.SEMI, "Expected ';' after use statement")
            val groupKey = if (useKind == "const") {
                interner.canonicalizePrefixLowerLeafExact(name)
            } else {
                interner.canonicalizeSeparatedLower(name)
            }
            return PhpUseStmt(useKind, name, groupKey, null, TextRange.of(start, lastEnd(start)), aliases)
        }
        val alias = if (match(PhpTokenKind.KW_AS)) {
            val aIdx = expect(PhpTokenKind.IDENT, "Expected alias identifier after 'as'")
            tokenText(aIdx)
        } else {
            null
        }
        val canonicalKey = if (useKind == "const") {
            interner.canonicalizePrefixLowerLeafExact(name)
        } else {
            interner.canonicalizeSeparatedLower(name)
        }
        val extraAliases = if (peekKind() == PhpTokenKind.COMMA) {
            val list = ArrayList<PhpUseAliasNode>()
            list.add(
                PhpUseAliasNode(
                    useKind = useKind,
                    name = name,
                    alias = alias,
                    range = TextRange.of(nameRange.start, lastEnd(nameRange.end)),
                    canonicalKey = canonicalKey
                )
            )
            while (match(PhpTokenKind.COMMA)) {
                skipTrivia()
                val itemStart = tokenStarts[pos]
                val (itemName, _, _) = parseQualifiedName()
                val itemAlias = if (match(PhpTokenKind.KW_AS)) {
                    val aIdx = expect(PhpTokenKind.IDENT, "Expected alias identifier after 'as'")
                    tokenText(aIdx)
                } else {
                    null
                }
                val itemKey = if (useKind == "const") {
                    interner.canonicalizePrefixLowerLeafExact(itemName)
                } else {
                    interner.canonicalizeSeparatedLower(itemName)
                }
                list.add(
                    PhpUseAliasNode(
                        useKind = useKind,
                        name = itemName,
                        alias = itemAlias,
                        range = TextRange.of(itemStart, lastEnd(itemStart)),
                        canonicalKey = itemKey
                    )
                )
            }
            list
        } else {
            emptyList()
        }
        expectSemiOrCloseTag("Expected ';' after use statement")
        return PhpUseStmt(useKind, name, canonicalKey, alias, TextRange.of(start, lastEnd(start)), extraAliases)
    }

    private fun parseClassDecl(attrs: List<PhpAttributeNode>): PhpClassDecl {
        val start = if (attrs.isNotEmpty()) attrs.first().range.start else tokenStarts[pos]
        var isAbstract = false
        var isFinal = false
        var isReadonly = false
        loop@ while (true) {
            skipTrivia()
            when (peekKind()) {
                PhpTokenKind.KW_ABSTRACT -> { isAbstract = true; advance() }
                PhpTokenKind.KW_FINAL -> { isFinal = true; advance() }
                PhpTokenKind.KW_READONLY -> { isReadonly = true; advance() }
                else -> break@loop
            }
        }
        expect(PhpTokenKind.KW_CLASS, "Expected 'class'")
        val nameIdx = expectIdentLike("Expected class name")
        val name = tokenText(nameIdx)
        val extendsName = if (match(PhpTokenKind.KW_EXTENDS)) parseQualifiedName().first else null
        val implNames = ArrayList<String>()
        val implKeys = ArrayList<String>()
        if (match(PhpTokenKind.KW_IMPLEMENTS)) {
            do {
                val (n, _, _) = parseQualifiedName()
                implNames.add(n)
                implKeys.add(interner.canonicalizeSeparatedLower(n))
            } while (match(PhpTokenKind.COMMA))
        }
        val members = parseClassBody()
        return PhpClassDecl(
            name = name,
            canonicalKey = interner.canonicalizeSeparatedLower(name),
            isAbstract = isAbstract,
            isFinal = isFinal,
            isReadonly = isReadonly,
            extendsName = extendsName,
            extendsCanonicalKey = extendsName?.let { interner.canonicalizeSeparatedLower(it) },
            implementsNames = implNames,
            implementsCanonicalKeys = implKeys,
            members = members,
            attributes = attrs,
            range = TextRange.of(start, lastEnd(start))
        )
    }

    private fun parseInterfaceDecl(attrs: List<PhpAttributeNode>): PhpInterfaceDecl {
        val start = if (attrs.isNotEmpty()) attrs.first().range.start else tokenStarts[pos]
        expect(PhpTokenKind.KW_INTERFACE, "Expected 'interface'")
        val name = tokenText(expectIdentLike("Expected interface name"))
        val extNames = ArrayList<String>()
        val extKeys = ArrayList<String>()
        if (match(PhpTokenKind.KW_EXTENDS)) {
            do {
                val (n, _, _) = parseQualifiedName()
                extNames.add(n)
                extKeys.add(interner.canonicalizeSeparatedLower(n))
            } while (match(PhpTokenKind.COMMA))
        }
        val members = parseClassBody()
        return PhpInterfaceDecl(
            name = name,
            canonicalKey = interner.canonicalizeSeparatedLower(name),
            extendsNames = extNames,
            extendsCanonicalKeys = extKeys,
            members = members,
            attributes = attrs,
            range = TextRange.of(start, lastEnd(start))
        )
    }

    private fun parseTraitDecl(attrs: List<PhpAttributeNode>): PhpTraitDecl {
        val start = if (attrs.isNotEmpty()) attrs.first().range.start else tokenStarts[pos]
        expect(PhpTokenKind.KW_TRAIT, "Expected 'trait'")
        val name = tokenText(expectIdentLike("Expected trait name"))
        val members = parseClassBody()
        return PhpTraitDecl(
            name = name,
            canonicalKey = interner.canonicalizeSeparatedLower(name),
            members = members,
            attributes = attrs,
            range = TextRange.of(start, lastEnd(start))
        )
    }

    private fun parseEnumDecl(attrs: List<PhpAttributeNode>): PhpEnumDecl {
        val start = if (attrs.isNotEmpty()) attrs.first().range.start else tokenStarts[pos]
        expect(PhpTokenKind.KW_ENUM, "Expected 'enum'")
        val name = tokenText(expectIdentLike("Expected enum name"))
        val backingType = if (match(PhpTokenKind.COLON)) parseTypeNode() else null
        val implNames = ArrayList<String>()
        val implKeys = ArrayList<String>()
        if (match(PhpTokenKind.KW_IMPLEMENTS)) {
            do {
                val (n, _, _) = parseQualifiedName()
                implNames.add(n)
                implKeys.add(interner.canonicalizeSeparatedLower(n))
            } while (match(PhpTokenKind.COMMA))
        }
        val members = parseClassBody()
        return PhpEnumDecl(
            name = name,
            canonicalKey = interner.canonicalizeSeparatedLower(name),
            backingType = backingType,
            implementsNames = implNames,
            implementsCanonicalKeys = implKeys,
            members = members,
            attributes = attrs,
            range = TextRange.of(start, lastEnd(start))
        )
    }

    private fun parseClassBody(): List<PhpClassMember> {
        expect(PhpTokenKind.LBRACE, "Expected '{'")
        val members = ArrayList<PhpClassMember>()
        while (!isAtEnd()) {
            skipTrivia()
            if (peekKind() == PhpTokenKind.RBRACE) break
            members.add(parseClassMember())
        }
        expect(PhpTokenKind.RBRACE, "Expected '}'")
        return members
    }

    private fun parseClassMember(): PhpClassMember {
        val attrs = if (peekKind() == PhpTokenKind.ATTR_START) parseAttributes() else emptyList()
        val start = if (attrs.isNotEmpty()) attrs.first().range.start else tokenStarts[pos]
        skipTrivia()
        if (peekKind() == PhpTokenKind.KW_USE) return parseTraitUse()
        if (peekKind() == PhpTokenKind.KW_CASE) return parseEnumCase(attrs)

        var visibility: String? = null
        var setVisibility: String? = null
        var isStatic = false
        var isAbstract = false
        var isFinal = false
        var isReadonly = false

        modLoop@ while (true) {
            skipTrivia()
            when (peekKind()) {
                PhpTokenKind.KW_PUBLIC, PhpTokenKind.KW_PROTECTED, PhpTokenKind.KW_PRIVATE -> {
                    val v = tokenText(advance()).lowercase()
                    if (peekKind() == PhpTokenKind.LPAREN && peekKind(1) == PhpTokenKind.KW_SET) {
                        advance() // (
                        advance() // set
                        expect(PhpTokenKind.RPAREN, "Expected ')' after set")
                        setVisibility = v
                    } else {
                        visibility = v
                    }
                }
                PhpTokenKind.KW_VAR -> {
                    if (visibility == null) visibility = "public"
                    advance()
                }
                PhpTokenKind.KW_STATIC -> { isStatic = true; advance() }
                PhpTokenKind.KW_ABSTRACT -> { isAbstract = true; advance() }
                PhpTokenKind.KW_FINAL -> { isFinal = true; advance() }
                PhpTokenKind.KW_READONLY -> { isReadonly = true; advance() }
                else -> break@modLoop
            }
        }

        skipTrivia()
        if (peekKind() == PhpTokenKind.KW_CONST) {
            return parseClassConstDecl(attrs, visibility, isFinal)
        }
        if (peekKind() == PhpTokenKind.KW_FUNCTION) {
            advance()
            val returnsByRef = match(PhpTokenKind.AMP)
            val name = tokenText(expectIdentLike("Expected method name"))
            val params = parseParameterList()
            val returnType = if (match(PhpTokenKind.COLON)) parseTypeNode() else null
            val body = if (peekKind() == PhpTokenKind.LBRACE) {
                parseBlock()
            } else {
                expect(PhpTokenKind.SEMI, "Expected ';' or '{' after method signature")
                null
            }
            return PhpMethodDecl(
                name = name,
                canonicalKey = interner.canonicalizeSeparatedLower(name),
                visibility = visibility,
                isStatic = isStatic,
                isAbstract = isAbstract,
                isFinal = isFinal,
                returnsByRef = returnsByRef,
                params = params,
                returnType = returnType,
                body = body,
                attributes = attrs,
                range = TextRange.of(start, lastEnd(start))
            )
        }

        // Property declaration (optionally typed, multi-item, or with PHP 8.4 hooks)
        val type = if (peekKind() != PhpTokenKind.VARIABLE) parseTypeNode() else null
        val items = ArrayList<PhpPropertyItemNode>()
        var hooks: List<PhpPropertyHookNode> = emptyList()
        do {
            val vIdx = expect(PhpTokenKind.VARIABLE, "Expected property variable name")
            val vStart = tokenStarts[vIdx]
            val vName = tokenText(vIdx).removePrefix("$")
            val defaultVal = if (match(PhpTokenKind.ASSIGN)) parseExpression() else null
            items.add(PhpPropertyItemNode(vName, defaultVal, TextRange.of(vStart, lastEnd(tokenEnds[vIdx]))))
            skipTrivia()
            if (peekKind() == PhpTokenKind.LBRACE) {
                hooks = parsePropertyHooks()
                return PhpPropertyDecl(
                    visibility = visibility,
                    setVisibility = setVisibility,
                    isStatic = isStatic,
                    isReadonly = isReadonly,
                    isAbstract = isAbstract,
                    isFinal = isFinal,
                    type = type,
                    items = items,
                    hooks = hooks,
                    attributes = attrs,
                    range = TextRange.of(start, lastEnd(start))
                )
            }
        } while (match(PhpTokenKind.COMMA))
        expect(PhpTokenKind.SEMI, "Expected ';' after property declaration")
        return PhpPropertyDecl(
            visibility = visibility,
            setVisibility = setVisibility,
            isStatic = isStatic,
            isReadonly = isReadonly,
            isAbstract = isAbstract,
            isFinal = isFinal,
            type = type,
            items = items,
            hooks = hooks,
            attributes = attrs,
            range = TextRange.of(start, lastEnd(start))
        )
    }

    private fun parsePropertyHooks(): List<PhpPropertyHookNode> {
        expect(PhpTokenKind.LBRACE, "Expected '{' for property hooks")
        val hooks = ArrayList<PhpPropertyHookNode>()
        while (!isAtEnd()) {
            skipTrivia()
            if (peekKind() == PhpTokenKind.RBRACE) break
            val attrs = if (peekKind() == PhpTokenKind.ATTR_START) parseAttributes() else emptyList()
            val hStart = if (attrs.isNotEmpty()) attrs.first().range.start else tokenStarts[pos]
            val isFinal = match(PhpTokenKind.KW_FINAL)
            val byRef = match(PhpTokenKind.AMP)
            val nameIdx = expectIdentLike("Expected hook name ('get' or 'set')")
            val hookName = tokenText(nameIdx).lowercase()
            val params = if (peekKind() == PhpTokenKind.LPAREN) parseParameterList() else emptyList()
            skipTrivia()
            var body: List<PhpStatement>? = null
            var exprBody: PhpExpression? = null
            when (peekKind()) {
                PhpTokenKind.LBRACE -> body = parseBlock()
                PhpTokenKind.DOUBLE_ARROW -> {
                    advance()
                    exprBody = parseExpression()
                    expect(PhpTokenKind.SEMI, "Expected ';' after hook arrow expression")
                }
                PhpTokenKind.SEMI -> advance()
                else -> throw errorAtCurrent("Expected '{', '=>', or ';' in property hook")
            }
            hooks.add(
                PhpPropertyHookNode(
                    name = hookName,
                    params = params,
                    body = body,
                    exprBody = exprBody,
                    byRef = byRef,
                    isFinal = isFinal,
                    attributes = attrs,
                    range = TextRange.of(hStart, lastEnd(hStart))
                )
            )
        }
        expect(PhpTokenKind.RBRACE, "Expected '}' closing property hooks")
        return hooks
    }

    private fun parseEnumCase(attrs: List<PhpAttributeNode>): PhpEnumCaseDecl {
        val start = if (attrs.isNotEmpty()) attrs.first().range.start else tokenStarts[pos]
        expect(PhpTokenKind.KW_CASE, "Expected 'case'")
        val name = tokenText(expectIdentLike("Expected enum case name"))
        val value = if (match(PhpTokenKind.ASSIGN)) parseExpression() else null
        expect(PhpTokenKind.SEMI, "Expected ';' after enum case")
        return PhpEnumCaseDecl(
            name = name,
            canonicalKey = interner.canonicalizePrefixLowerLeafExact(name),
            value = value,
            attributes = attrs,
            range = TextRange.of(start, lastEnd(start))
        )
    }

    private fun parseTraitUse(): PhpTraitUseMember {
        val start = tokenStarts[advance()]
        val traits = ArrayList<String>()
        val keys = ArrayList<String>()
        do {
            val (n, _, _) = parseQualifiedName()
            traits.add(n)
            keys.add(interner.canonicalizeSeparatedLower(n))
        } while (match(PhpTokenKind.COMMA))

        val adaptations = ArrayList<PhpTraitAdaptationNode>()
        if (match(PhpTokenKind.LBRACE)) {
            while (!isAtEnd()) {
                skipTrivia()
                if (peekKind() == PhpTokenKind.RBRACE) break
                val aStart = tokenStarts[pos]
                val first = parseQualifiedName().first
                val traitName: String?
                val methodName: String
                if (match(PhpTokenKind.DOUBLE_COLON)) {
                    traitName = first
                    methodName = tokenText(expectIdentLike("Expected trait method name"))
                } else {
                    traitName = null
                    methodName = first
                }
                if (match(PhpTokenKind.KW_INSTEADOF)) {
                    val targets = ArrayList<String>()
                    do {
                        targets.add(parseQualifiedName().first)
                    } while (match(PhpTokenKind.COMMA))
                    expect(PhpTokenKind.SEMI, "Expected ';' after trait insteadof")
                    adaptations.add(
                        PhpTraitAdaptationNode(
                            traitName = traitName,
                            traitCanonicalKey = traitName?.let { interner.canonicalizeSeparatedLower(it) },
                            methodName = methodName,
                            isInsteadof = true,
                            insteadofTargets = targets,
                            range = TextRange.of(aStart, lastEnd(aStart))
                        )
                    )
                } else if (match(PhpTokenKind.KW_AS)) {
                    skipTrivia()
                    val vis = when (peekKind()) {
                        PhpTokenKind.KW_PUBLIC, PhpTokenKind.KW_PROTECTED, PhpTokenKind.KW_PRIVATE ->
                            tokenText(advance()).lowercase()
                        else -> null
                    }
                    skipTrivia()
                    val aliasName = if (peekKind() != PhpTokenKind.SEMI) {
                        tokenText(expectIdentLike("Expected alias method name"))
                    } else null
                    expect(PhpTokenKind.SEMI, "Expected ';' after trait alias")
                    adaptations.add(
                        PhpTraitAdaptationNode(
                            traitName = traitName,
                            traitCanonicalKey = traitName?.let { interner.canonicalizeSeparatedLower(it) },
                            methodName = methodName,
                            isInsteadof = false,
                            aliasVisibility = vis,
                            aliasName = aliasName,
                            range = TextRange.of(aStart, lastEnd(aStart))
                        )
                    )
                } else {
                    throw errorAtCurrent("Expected 'insteadof' or 'as' in trait adaptation")
                }
            }
            expect(PhpTokenKind.RBRACE, "Expected '}' closing trait use block")
        } else {
            expect(PhpTokenKind.SEMI, "Expected ';' or '{' after trait use")
        }
        return PhpTraitUseMember(traits, keys, adaptations, TextRange.of(start, lastEnd(start)))
    }

    private fun parseConstDecl(
        attrs: List<PhpAttributeNode>,
        visibility: String?,
        isFinal: Boolean
    ): PhpConstDecl {
        val start = if (attrs.isNotEmpty()) attrs.first().range.start else tokenStarts[pos]
        expect(PhpTokenKind.KW_CONST, "Expected 'const'")
        // Optional PHP 8.3 typed constant: check if next token followed by '=' or ','
        val type: PhpTypeNode? = if (looksLikeTypedConst()) parseTypeNode() else null
        val items = ArrayList<PhpConstItemNode>()
        do {
            val nIdx = expectIdentLike("Expected constant name")
            val nStart = tokenStarts[nIdx]
            val name = tokenText(nIdx)
            expect(PhpTokenKind.ASSIGN, "Expected '=' in constant declaration")
            val value = parseExpression()
            items.add(
                PhpConstItemNode(
                    name = name,
                    canonicalKey = interner.canonicalizePrefixLowerLeafExact(name),
                    value = value,
                    range = TextRange.of(nStart, value.range.end)
                )
            )
        } while (match(PhpTokenKind.COMMA))
        expectSemiOrCloseTag("Expected ';' after const declaration")
        return PhpConstDecl(visibility, isFinal, type, items, attrs, TextRange.of(start, lastEnd(start)))
    }

    private fun parseClassConstDecl(
        attrs: List<PhpAttributeNode>,
        visibility: String?,
        isFinal: Boolean
    ): PhpClassConstDecl {
        val decl = parseConstDecl(attrs, visibility, isFinal)
        val modifiers = buildSet {
            if (visibility != null) add(visibility)
            if (isFinal) add("final")
        }
        val canonicalKey = decl.items.firstOrNull()?.canonicalKey ?: ""
        return PhpClassConstDecl(
            modifiers = modifiers,
            type = decl.type,
            items = decl.items,
            attributes = decl.attributes,
            range = decl.range,
            canonicalKey = canonicalKey
        )
    }

    private fun looksLikeTypedConst(): Boolean {
        skipTrivia()
        val k = peekKind()
        if (k == PhpTokenKind.QUESTION || k == PhpTokenKind.LPAREN) return true
        val next = peekKind(1)
        return next != PhpTokenKind.ASSIGN
    }

    private fun parseFunctionDecl(attrs: List<PhpAttributeNode>): PhpFunctionDecl {
        val start = if (attrs.isNotEmpty()) attrs.first().range.start else tokenStarts[pos]
        expect(PhpTokenKind.KW_FUNCTION, "Expected 'function'")
        val returnsByRef = match(PhpTokenKind.AMP)
        val name = tokenText(expectIdentLike("Expected function name"))
        val params = parseParameterList()
        val returnType = if (match(PhpTokenKind.COLON)) parseTypeNode() else null
        val body = parseBlock()
        return PhpFunctionDecl(
            name = name,
            canonicalKey = interner.canonicalizeSeparatedLower(name),
            returnsByRef = returnsByRef,
            params = params,
            returnType = returnType,
            body = body,
            attributes = attrs,
            range = TextRange.of(start, lastEnd(start))
        )
    }

    private fun parseParameterList(): List<PhpParameterNode> {
        expect(PhpTokenKind.LPAREN, "Expected '('")
        val params = ArrayList<PhpParameterNode>()
        while (!isAtEnd()) {
            skipTrivia()
            if (peekKind() == PhpTokenKind.RPAREN) break
            val attrs = if (peekKind() == PhpTokenKind.ATTR_START) parseAttributes() else emptyList()
            val pStart = if (attrs.isNotEmpty()) attrs.first().range.start else tokenStarts[pos]
            var visibility: String? = null
            var setVisibility: String? = null
            var isReadonly = false
            var isFinal = false
            modLoop@ while (true) {
                skipTrivia()
                when (peekKind()) {
                    PhpTokenKind.KW_PUBLIC, PhpTokenKind.KW_PROTECTED, PhpTokenKind.KW_PRIVATE -> {
                        val v = tokenText(advance()).lowercase()
                        if (peekKind() == PhpTokenKind.LPAREN && peekKind(1) == PhpTokenKind.KW_SET) {
                            advance()
                            advance()
                            expect(PhpTokenKind.RPAREN, "Expected ')' after set")
                            setVisibility = v
                        } else {
                            visibility = v
                        }
                    }
                    PhpTokenKind.KW_READONLY -> { isReadonly = true; advance() }
                    PhpTokenKind.KW_FINAL -> { isFinal = true; advance() }
                    else -> break@modLoop
                }
            }
            val type = if (peekKind() != PhpTokenKind.VARIABLE &&
                peekKind() != PhpTokenKind.AMP &&
                peekKind() != PhpTokenKind.ELLIPSIS
            ) {
                parseTypeNode()
            } else null
            val byRef = match(PhpTokenKind.AMP)
            val isVariadic = match(PhpTokenKind.ELLIPSIS)
            val vIdx = expect(PhpTokenKind.VARIABLE, "Expected parameter variable name")
            val name = tokenText(vIdx).removePrefix("$")
            val defaultVal = if (match(PhpTokenKind.ASSIGN)) parseExpression() else null
            skipTrivia()
            val hooks = if (peekKind() == PhpTokenKind.LBRACE &&
                (visibility != null || setVisibility != null || isReadonly || isFinal)
            ) {
                parsePropertyHooks()
            } else {
                emptyList()
            }
            params.add(
                PhpParameterNode(
                    name = name,
                    type = type,
                    defaultValue = defaultVal,
                    byRef = byRef,
                    isVariadic = isVariadic,
                    visibility = visibility,
                    setVisibility = setVisibility,
                    isReadonly = isReadonly,
                    attributes = attrs,
                    hooks = hooks,
                    range = TextRange.of(pStart, lastEnd(pStart))
                )
            )
            if (!match(PhpTokenKind.COMMA)) break
        }
        expect(PhpTokenKind.RPAREN, "Expected ')'")
        return params
    }

    private fun parseTypeNode(): PhpTypeNode {
        skipTrivia()
        val unionTypes = ArrayList<PhpTypeNode>()
        unionTypes.add(parseTypeIntersectionOrPrimary())
        while (match(PhpTokenKind.PIPE)) {
            unionTypes.add(parseTypeIntersectionOrPrimary())
        }
        return if (unionTypes.size == 1) {
            unionTypes[0]
        } else {
            PhpUnionTypeNode(unionTypes, TextRange.of(unionTypes.first().range.start, unionTypes.last().range.end))
        }
    }

    private fun parseTypeIntersectionOrPrimary(): PhpTypeNode {
        skipTrivia()
        if (match(PhpTokenKind.LPAREN)) {
            val start = tokenStarts[(pos - 1).coerceAtLeast(0)]
            val inner = parseIntersectionType()
            val rp = expect(PhpTokenKind.RPAREN, "Expected ')' closing DNF type group")
            return if (inner is PhpIntersectionTypeNode) {
                inner.copy(range = TextRange.of(start, tokenEnds[rp]))
            } else {
                inner
            }
        }
        return parseIntersectionType()
    }

    private fun parseIntersectionType(): PhpTypeNode {
        val types = ArrayList<PhpTypeNode>()
        types.add(parsePrimaryType())
        while (peekKind() == PhpTokenKind.AMP &&
            peekKind(1) != PhpTokenKind.VARIABLE &&
            peekKind(1) != PhpTokenKind.ELLIPSIS
        ) {
            advance()
            types.add(parsePrimaryType())
        }
        return if (types.size == 1) {
            types[0]
        } else {
            PhpIntersectionTypeNode(types, TextRange.of(types.first().range.start, types.last().range.end))
        }
    }

    private fun parsePrimaryType(): PhpTypeNode {
        skipTrivia()
        if (match(PhpTokenKind.QUESTION)) {
            val start = tokenStarts[(pos - 1).coerceAtLeast(0)]
            val inner = parsePrimaryType()
            return PhpNullableTypeNode(inner, TextRange.of(start, inner.range.end))
        }
        val (name, range, isFqn) = parseQualifiedName()
        return PhpNamedTypeNode(
            name = name,
            canonicalKey = interner.canonicalizeSeparatedLower(name),
            isFullyQualified = isFqn,
            range = range
        )
    }

    private fun parseBlock(): List<PhpStatement> {
        expect(PhpTokenKind.LBRACE, "Expected '{'")
        val stmts = ArrayList<PhpStatement>()
        while (!isAtEnd()) {
            skipTrivia()
            if (peekKind() == PhpTokenKind.RBRACE) break
            stmts.add(parseStatement())
        }
        expect(PhpTokenKind.RBRACE, "Expected '}'")
        return stmts
    }

    private fun parseEcho(): PhpEchoStmt {
        val start = tokenStarts[advance()]
        val exprs = ArrayList<PhpExpression>()
        do {
            exprs.add(parseExpression())
        } while (match(PhpTokenKind.COMMA))
        expectSemiOrCloseTag("Expected ';' after echo")
        return PhpEchoStmt(exprs, false, TextRange.of(start, lastEnd(start)))
    }

    private fun parseReturn(): PhpReturnStmt {
        val start = tokenStarts[advance()]
        skipTrivia()
        val value = if (peekKind() != PhpTokenKind.SEMI && peekKind() != PhpTokenKind.CLOSE_TAG) {
            parseExpression()
        } else null
        expectSemiOrCloseTag("Expected ';' after return")
        return PhpReturnStmt(value, TextRange.of(start, lastEnd(start)))
    }

    private fun parseIf(): PhpIfStmt {
        val start = tokenStarts[advance()]
        expect(PhpTokenKind.LPAREN, "Expected '(' after 'if'")
        val cond = parseExpression()
        expect(PhpTokenKind.RPAREN, "Expected ')' after if condition")
        skipTrivia()
        if (match(PhpTokenKind.COLON)) {
            return parseIfAlternate(start, cond)
        }
        val thenBranch = parseSingleOrBlockBody()
        val elseBranch = when {
            peekKind() == PhpTokenKind.KW_ELSEIF -> listOf(parseIf())
            match(PhpTokenKind.KW_ELSE) -> parseSingleOrBlockBody()
            else -> null
        }
        return PhpIfStmt(cond, thenBranch, elseBranch, TextRange.of(start, lastEnd(start)))
    }

    private fun parseIfAlternate(start: Int, cond: PhpExpression): PhpIfStmt {
        val thenBranch = ArrayList<PhpStatement>()
        while (!isAtEnd()) {
            skipTrivia()
            val pk = peekKind()
            if (pk == PhpTokenKind.KW_ELSEIF || pk == PhpTokenKind.KW_ELSE || pk == PhpTokenKind.KW_ENDIF) break
            thenBranch.add(parseStatement())
        }
        skipTrivia()
        val elseBranch: List<PhpStatement>? = when (peekKind()) {
            PhpTokenKind.KW_ELSEIF -> {
                val eiStart = tokenStarts[advance()]
                expect(PhpTokenKind.LPAREN, "Expected '(' after 'elseif'")
                val eiCond = parseExpression()
                expect(PhpTokenKind.RPAREN, "Expected ')' after elseif condition")
                expect(PhpTokenKind.COLON, "Expected ':' after elseif condition")
                listOf(parseIfAlternate(eiStart, eiCond))
            }
            PhpTokenKind.KW_ELSE -> {
                advance()
                expect(PhpTokenKind.COLON, "Expected ':' after 'else'")
                val stmts = ArrayList<PhpStatement>()
                while (!isAtEnd() && peekKind() != PhpTokenKind.KW_ENDIF) {
                    stmts.add(parseStatement())
                    skipTrivia()
                }
                expect(PhpTokenKind.KW_ENDIF, "Expected 'endif'")
                match(PhpTokenKind.SEMI)
                stmts
            }
            else -> {
                expect(PhpTokenKind.KW_ENDIF, "Expected 'endif'")
                match(PhpTokenKind.SEMI)
                null
            }
        }
        return PhpIfStmt(cond, thenBranch, elseBranch, TextRange.of(start, lastEnd(start)))
    }

    private fun parseDeclare(): PhpDeclareStmt {
        val start = tokenStarts[advance()]
        expect(PhpTokenKind.LPAREN, "Expected '(' after 'declare'")
        val dirs = ArrayList<Pair<String, PhpExpression>>()
        do {
            val k = tokenText(expectIdentLike("Expected declare directive name"))
            expect(PhpTokenKind.ASSIGN, "Expected '=' in declare directive")
            val v = parseExpression()
            dirs.add(k to v)
        } while (match(PhpTokenKind.COMMA))
        expect(PhpTokenKind.RPAREN, "Expected ')' after declare directives")
        skipTrivia()
        val body = when {
            peekKind() == PhpTokenKind.LBRACE -> parseBlock()
            match(PhpTokenKind.COLON) -> {
                val stmts = ArrayList<PhpStatement>()
                while (!isAtEnd() && peekKind() != PhpTokenKind.KW_ENDDECLARE) {
                    stmts.add(parseStatement())
                    skipTrivia()
                }
                expect(PhpTokenKind.KW_ENDDECLARE, "Expected 'enddeclare'")
                match(PhpTokenKind.SEMI)
                stmts
            }
            peekKind() == PhpTokenKind.SEMI || peekKind() == PhpTokenKind.CLOSE_TAG || isAtEnd() -> {
                match(PhpTokenKind.SEMI)
                null
            }
            else -> listOf(parseStatement())
        }
        return PhpDeclareStmt(dirs, body, TextRange.of(start, lastEnd(start)))
    }

    private fun parseHaltCompiler(): PhpHaltCompilerStmt {
        val start = tokenStarts[advance()]
        match(PhpTokenKind.LPAREN)
        match(PhpTokenKind.RPAREN)
        match(PhpTokenKind.SEMI)
        val dataOffset = if (haltedOffset >= 0) haltedOffset else lastEnd(start)
        return PhpHaltCompilerStmt(dataOffset, TextRange.of(start, lastEnd(start)))
    }

    private fun parseExpression(minPrec: Int = 1): PhpExpression {
        checkBudget()
        skipTrivia()
        val startKind = peekKind()
        if (startKind == PhpTokenKind.KW_THROW) {
            val start = tokenStarts[advance()]
            val expr = parseExpression(1)
            return PhpThrowExpr(expr, TextRange.of(start, expr.range.end))
        }
        if (startKind == PhpTokenKind.KW_YIELD) {
            return parseYield()
        }
        var left = parseUnary()
        while (!isAtEnd()) {
            skipTrivia()
            val k = peekKind()
            if (k == PhpTokenKind.ASSIGN) {
                val opIdx = advance()
                val op = tokenText(opIdx)
                skipTrivia()
                val assignLeft = if (left is PhpArrayExpr || left is PhpListExpr) {
                    toListExpr(left)
                } else {
                    left
                }
                if (match(PhpTokenKind.AMP)) {
                    val right = parseExpression(1)
                    left = PhpAssignRefExpr(assignLeft, right, TextRange.of(assignLeft.range.start, right.range.end))
                } else {
                    val right = parseExpression(1)
                    left = PhpAssignExpr(assignLeft, op, right, TextRange.of(assignLeft.range.start, right.range.end))
                }
                continue
            }
            if (isCompoundAssignOp(k)) {
                val opIdx = advance()
                val op = tokenText(opIdx)
                val right = parseExpression(1)
                left = PhpCompoundAssignExpr(left, op, right, TextRange.of(left.range.start, right.range.end))
                continue
            }
            if (k == PhpTokenKind.QUESTION && minPrec <= 4) {
                advance()
                skipTrivia()
                val thenBranch = if (peekKind() != PhpTokenKind.COLON) {
                    parseExpression(1)
                } else {
                    null
                }
                expect(PhpTokenKind.COLON, "Expected ':' in ternary expression")
                val elseBranch = parseExpression(4)
                left = PhpTernaryExpr(left, thenBranch, elseBranch, TextRange.of(left.range.start, elseBranch.range.end))
                continue
            }
            if (k == PhpTokenKind.KW_INSTANCEOF && minPrec <= 10) {
                advance()
                val right = parseUnary()
                left = PhpInstanceofExpr(left, right, TextRange.of(left.range.start, right.range.end))
                continue
            }
            val prec = binaryPrecedence(k)
            if (prec < minPrec) break
            val opIdx = advance()
            val op = tokenText(opIdx)
            val nextMin = if (k == PhpTokenKind.STAR_STAR || k == PhpTokenKind.COALESCE) prec else prec + 1
            val right = parseExpression(nextMin)
            left = if (k == PhpTokenKind.PIPE_OP) {
                PhpPipeExpr(left, right, TextRange.of(left.range.start, right.range.end))
            } else {
                PhpBinaryExpr(left, op, right, TextRange.of(left.range.start, right.range.end))
            }
        }
        return left
    }

    private fun parseYield(): PhpExpression {
        val start = tokenStarts[advance()]
        skipTrivia()
        if (peekKind() == PhpTokenKind.IDENT && tokenText(pos).equals("from", ignoreCase = true)) {
            advance()
            val expr = parseExpression(1)
            return PhpYieldFromExpr(expr, TextRange.of(start, expr.range.end))
        }
        val pk = peekKind()
        if (pk == PhpTokenKind.SEMI || pk == PhpTokenKind.RPAREN || pk == PhpTokenKind.COMMA ||
            pk == PhpTokenKind.RBRACKET || pk == PhpTokenKind.RBRACE || pk == PhpTokenKind.CLOSE_TAG || isAtEnd()
        ) {
            return PhpYieldExpr(null, null, TextRange.of(start, lastEnd(start)))
        }
        val first = parseExpression(1)
        return if (match(PhpTokenKind.DOUBLE_ARROW)) {
            val value = parseExpression(1)
            PhpYieldExpr(first, value, TextRange.of(start, value.range.end))
        } else {
            PhpYieldExpr(null, first, TextRange.of(start, first.range.end))
        }
    }

    private fun parseUnary(): PhpExpression {
        skipTrivia()
        val k = peekKind()
        if (k == PhpTokenKind.AT) {
            val idx = advance()
            val operand = parseUnary()
            return PhpSilenceExpr(operand, TextRange.of(tokenStarts[idx], operand.range.end))
        }
        if (k == PhpTokenKind.KW_CLONE) {
            val idx = advance()
            val operand = parseUnary()
            return PhpCloneExpr(operand, TextRange.of(tokenStarts[idx], operand.range.end))
        }
        if (k == PhpTokenKind.KW_PRINT) {
            val idx = advance()
            val operand = parseExpression(1)
            return PhpPrintExpr(operand, TextRange.of(tokenStarts[idx], operand.range.end))
        }
        if (k == PhpTokenKind.LPAREN) {
            val castType = peekCastType()
            if (castType != null) {
                val start = tokenStarts[advance()] // (
                advance() // type name
                expect(PhpTokenKind.RPAREN, "Expected ')' after cast type")
                val operand = parseUnary()
                return PhpCastExpr(castType, operand, TextRange.of(start, operand.range.end))
            }
        }
        if (k == PhpTokenKind.BANG || k == PhpTokenKind.MINUS || k == PhpTokenKind.PLUS ||
            k == PhpTokenKind.TILDE || k == PhpTokenKind.PLUS_PLUS || k == PhpTokenKind.MINUS_MINUS
        ) {
            val idx = advance()
            val op = tokenText(idx)
            val operand = parseUnary()
            return PhpUnaryExpr(op, operand, isPostfix = false, range = TextRange.of(tokenStarts[idx], operand.range.end))
        }
        return parsePostfix()
    }

    private fun peekCastType(): String? {
        if (peekKind(0) != PhpTokenKind.LPAREN || peekKind(2) != PhpTokenKind.RPAREN) return null
        val tKind = peekKind(1)
        if (tKind == PhpTokenKind.KW_ARRAY) return "array"
        if (tKind == PhpTokenKind.KW_UNSET) return "unset"
        if (tKind != PhpTokenKind.IDENT) return null
        val idx = tokenIndexAt(1)
        if (idx < 0) return null
        val lower = tokenText(idx).lowercase()
        return when (lower) {
            "int", "integer", "float", "double", "real", "string", "binary", "bool", "boolean", "object", "array", "unset" -> lower
            else -> null
        }
    }

    private fun tokenIndexAt(offset: Int): Int {
        var idx = pos
        var remaining = offset
        while (idx < tokenCount) {
            val k = tokenKinds[idx]
            if (k == PhpTokenKind.COMMENT || k == PhpTokenKind.DOC_COMMENT) {
                idx++
                continue
            }
            if (remaining == 0) return idx
            remaining--
            idx++
        }
        return -1
    }

    private fun parsePostfix(): PhpExpression {
        var expr = parsePrimary()
        while (!isAtEnd()) {
            skipTrivia()
            when (peekKind()) {
                PhpTokenKind.LPAREN -> {
                    val (args, isFcc) = parseArgumentListWithFcc()
                    expr = PhpCallExpr(expr, args, TextRange.of(expr.range.start, lastEnd(expr.range.end)), isFirstClassCallable = isFcc)
                }
                PhpTokenKind.LBRACKET -> {
                    advance()
                    skipTrivia()
                    val dim = if (peekKind() != PhpTokenKind.RBRACKET) parseExpression() else null
                    val rb = expect(PhpTokenKind.RBRACKET, "Expected ']'")
                    expr = PhpArrayDimFetchExpr(expr, dim, TextRange.of(expr.range.start, tokenEnds[rb]))
                }
                PhpTokenKind.OBJECT_OP -> {
                    advance()
                    skipTrivia()
                    val propName: String
                    val propEnd: Int
                    if (peekKind() == PhpTokenKind.VARIABLE) {
                        val vIdx = advance()
                        propName = tokenText(vIdx)
                        propEnd = tokenEnds[vIdx]
                    } else if (peekKind() == PhpTokenKind.DOLLAR) {
                        val dStart = tokenStarts[pos]
                        val dynExpr = parsePrimary()
                        propEnd = dynExpr.range.end
                        propName = src.substring(dStart, propEnd)
                    } else if (peekKind() == PhpTokenKind.LBRACE) {
                        advance()
                        val dynExpr = parseExpression()
                        val rb = expect(PhpTokenKind.RBRACE, "Expected '}' closing dynamic property/method access")
                        propName = src.substring(dynExpr.range.start, dynExpr.range.end)
                        propEnd = tokenEnds[rb]
                    } else {
                        val propIdx = expectIdentLike("Expected property or method name after '->'")
                        propName = tokenText(propIdx)
                        propEnd = tokenEnds[propIdx]
                    }
                    skipTrivia()
                    if (peekKind() == PhpTokenKind.LPAREN) {
                        val (args, isFcc) = parseArgumentListWithFcc()
                        expr = PhpMethodCallExpr(expr, propName, args, TextRange.of(expr.range.start, lastEnd(propEnd)), isFirstClassCallable = isFcc)
                    } else {
                        expr = PhpPropertyFetchExpr(expr, propName, false, TextRange.of(expr.range.start, propEnd))
                    }
                }
                PhpTokenKind.NULLSAFE_OP -> {
                    advance()
                    skipTrivia()
                    val propName: String
                    val propEnd: Int
                    if (peekKind() == PhpTokenKind.VARIABLE) {
                        val vIdx = advance()
                        propName = tokenText(vIdx)
                        propEnd = tokenEnds[vIdx]
                    } else if (peekKind() == PhpTokenKind.DOLLAR) {
                        val dStart = tokenStarts[pos]
                        val dynExpr = parsePrimary()
                        propEnd = dynExpr.range.end
                        propName = src.substring(dStart, propEnd)
                    } else if (peekKind() == PhpTokenKind.LBRACE) {
                        advance()
                        val dynExpr = parseExpression()
                        val rb = expect(PhpTokenKind.RBRACE, "Expected '}' closing dynamic property/method access")
                        propName = src.substring(dynExpr.range.start, dynExpr.range.end)
                        propEnd = tokenEnds[rb]
                    } else {
                        val propIdx = expectIdentLike("Expected property or method name after '?->'")
                        propName = tokenText(propIdx)
                        propEnd = tokenEnds[propIdx]
                    }
                    skipTrivia()
                    if (peekKind() == PhpTokenKind.LPAREN) {
                        val (args, isFcc) = parseArgumentListWithFcc()
                        expr = PhpNullsafeMethodCallExpr(expr, propName, args, TextRange.of(expr.range.start, lastEnd(propEnd)), isFirstClassCallable = isFcc)
                    } else {
                        expr = PhpNullsafePropertyFetchExpr(expr, propName, TextRange.of(expr.range.start, propEnd))
                    }
                }
                PhpTokenKind.DOUBLE_COLON -> {
                    advance()
                    skipTrivia()
                    if (peekKind() == PhpTokenKind.VARIABLE) {
                        val vIdx = advance()
                        val vName = tokenText(vIdx)
                        skipTrivia()
                        if (peekKind() == PhpTokenKind.LPAREN) {
                            val (args, isFcc) = parseArgumentListWithFcc()
                            expr = PhpStaticCallExpr(expr, vName, args, TextRange.of(expr.range.start, lastEnd(tokenEnds[vIdx])), isFirstClassCallable = isFcc)
                        } else {
                            expr = PhpStaticPropertyFetchExpr(expr, vName, TextRange.of(expr.range.start, tokenEnds[vIdx]))
                        }
                    } else if (peekKind() == PhpTokenKind.DOLLAR) {
                        val dStart = tokenStarts[pos]
                        val dynExpr = parsePrimary()
                        val dEnd = dynExpr.range.end
                        val dText = src.substring(dStart, dEnd)
                        skipTrivia()
                        if (peekKind() == PhpTokenKind.LPAREN) {
                            val (args, isFcc) = parseArgumentListWithFcc()
                            expr = PhpStaticCallExpr(expr, dText, args, TextRange.of(expr.range.start, lastEnd(dEnd)), isFirstClassCallable = isFcc)
                        } else {
                            expr = PhpStaticPropertyFetchExpr(expr, dText, TextRange.of(expr.range.start, dEnd))
                        }
                    } else if (peekKind() == PhpTokenKind.LBRACE) {
                        advance()
                        val dynExpr = parseExpression()
                        val rb = expect(PhpTokenKind.RBRACE, "Expected '}' closing dynamic static member access")
                        val dynText = src.substring(dynExpr.range.start, dynExpr.range.end)
                        skipTrivia()
                        if (peekKind() == PhpTokenKind.LPAREN) {
                            val (args, isFcc) = parseArgumentListWithFcc()
                            expr = PhpStaticCallExpr(expr, dynText, args, TextRange.of(expr.range.start, lastEnd(tokenEnds[rb])), isFirstClassCallable = isFcc)
                        } else {
                            expr = PhpClassConstFetchExpr(
                                target = expr,
                                name = dynText,
                                range = TextRange.of(expr.range.start, tokenEnds[rb]),
                                canonicalKey = interner.canonicalizePrefixLowerLeafExact(dynText)
                            )
                        }
                    } else {
                        val mIdx = expectIdentLike("Expected member name after '::'")
                        val mName = tokenText(mIdx)
                        skipTrivia()
                        if (peekKind() == PhpTokenKind.LPAREN) {
                            val (args, isFcc) = parseArgumentListWithFcc()
                            expr = PhpStaticCallExpr(expr, mName, args, TextRange.of(expr.range.start, lastEnd(tokenEnds[mIdx])), isFirstClassCallable = isFcc)
                        } else {
                            expr = PhpClassConstFetchExpr(
                                target = expr,
                                name = mName,
                                range = TextRange.of(expr.range.start, tokenEnds[mIdx]),
                                canonicalKey = interner.canonicalizePrefixLowerLeafExact(mName)
                            )
                        }
                    }
                }
                PhpTokenKind.PLUS_PLUS, PhpTokenKind.MINUS_MINUS -> {
                    val opIdx = advance()
                    expr = PhpUnaryExpr(tokenText(opIdx), expr, isPostfix = true, range = TextRange.of(expr.range.start, tokenEnds[opIdx]))
                }
                else -> break
            }
        }
        return expr
    }

    private fun parsePrimary(): PhpExpression {
        skipTrivia()
        if (isAtEnd()) throw errorAtCurrent("Unexpected end of file while parsing expression")
        val k = peekKind()
        return when (k) {
            PhpTokenKind.NUMBER -> {
                val idx = advance()
                if ((tokenFlags[idx] and PhpTokenKind.FLAG_INVALID_OCTAL) != 0) {
                    throw errorAtIndex(idx, "Invalid numeric literal: ${tokenText(idx)}")
                }
                val raw = tokenText(idx)
                val range = TextRange.of(tokenStarts[idx], tokenEnds[idx])
                if (raw.contains('.') || raw.contains('e') || raw.contains('E')) {
                    PhpFloatLit(raw, range)
                } else {
                    PhpIntLit(raw, range)
                }
            }
            PhpTokenKind.KW_TRUE -> {
                val idx = advance()
                PhpBoolLit(true, tokenText(idx), TextRange.of(tokenStarts[idx], tokenEnds[idx]))
            }
            PhpTokenKind.KW_FALSE -> {
                val idx = advance()
                PhpBoolLit(false, tokenText(idx), TextRange.of(tokenStarts[idx], tokenEnds[idx]))
            }
            PhpTokenKind.KW_NULL -> {
                val idx = advance()
                PhpNullLit(tokenText(idx), TextRange.of(tokenStarts[idx], tokenEnds[idx]))
            }
            in PhpTokenKind.MAGIC_FILE..PhpTokenKind.MAGIC_PROPERTY -> {
                val idx = advance()
                PhpMagicConstExpr(tokenText(idx), TextRange.of(tokenStarts[idx], tokenEnds[idx]))
            }
            PhpTokenKind.STRING_SINGLE -> {
                val idx = advance()
                val isBin = (tokenFlags[idx] and PhpTokenKind.FLAG_BINARY) != 0
                val raw = tokenText(idx)
                val decoded = PhpStringDecoder.decodeSingleQuoted(src, tokenStarts[idx], tokenEnds[idx], isBin)
                PhpStringLit(decoded, raw, isBinary = isBin, range = TextRange.of(tokenStarts[idx], tokenEnds[idx]))
            }
            PhpTokenKind.STRING_OPEN -> parseInterpolatedString(PhpTokenKind.STRING_CLOSE, '"', isBacktick = false)
            PhpTokenKind.BACKTICK_OPEN -> parseInterpolatedString(PhpTokenKind.BACKTICK_CLOSE, '`', isBacktick = true)
            PhpTokenKind.HEREDOC_START -> parseHeredocOrNowdoc(isNowdoc = false)
            PhpTokenKind.NOWDOC_START -> parseHeredocOrNowdoc(isNowdoc = true)
            PhpTokenKind.VARIABLE -> {
                val idx = advance()
                PhpVariableExpr(tokenText(idx).removePrefix("$"), TextRange.of(tokenStarts[idx], tokenEnds[idx]))
            }
            PhpTokenKind.DOLLAR -> {
                val start = tokenStarts[advance()]
                skipTrivia()
                val nameExpr = if (match(PhpTokenKind.LBRACE)) {
                    val inner = parseExpression()
                    expect(PhpTokenKind.RBRACE, "Expected '}' after variable variable expression")
                    inner
                } else {
                    parsePrimary()
                }
                PhpVariableVariableExpr(nameExpr, TextRange.of(start, lastEnd(start)))
            }
            PhpTokenKind.KW_FN -> parseArrowFunction(isStatic = false, attrs = emptyList())
            PhpTokenKind.KW_FUNCTION -> parseClosure(isStatic = false, attrs = emptyList())
            PhpTokenKind.KW_STATIC -> {
                if (peekKind(1) == PhpTokenKind.KW_FN) {
                    advance()
                    parseArrowFunction(isStatic = true, attrs = emptyList())
                } else if (peekKind(1) == PhpTokenKind.KW_FUNCTION) {
                    advance()
                    parseClosure(isStatic = true, attrs = emptyList())
                } else {
                    val (name, range, isFqn) = parseQualifiedName()
                    val key = interner.canonicalizePrefixLowerLeafExact(name)
                    PhpNameExpr(name, key, isFqn, range)
                }
            }
            PhpTokenKind.KW_MATCH -> parseMatchExpr()
            PhpTokenKind.KW_EMPTY -> {
                val start = tokenStarts[advance()]
                expect(PhpTokenKind.LPAREN, "Expected '(' after 'empty'")
                val expr = parseExpression()
                expect(PhpTokenKind.RPAREN, "Expected ')' after empty expression")
                PhpEmptyExpr(expr, TextRange.of(start, lastEnd(start)))
            }
            PhpTokenKind.KW_ISSET -> {
                val start = tokenStarts[advance()]
                expect(PhpTokenKind.LPAREN, "Expected '(' after 'isset'")
                val exprs = parseOptionalExprList(PhpTokenKind.RPAREN)
                expect(PhpTokenKind.RPAREN, "Expected ')' after isset expressions")
                PhpIssetExpr(exprs, TextRange.of(start, lastEnd(start)))
            }
            PhpTokenKind.KW_EVAL -> {
                val start = tokenStarts[advance()]
                expect(PhpTokenKind.LPAREN, "Expected '(' after 'eval'")
                val expr = parseExpression()
                expect(PhpTokenKind.RPAREN, "Expected ')' after eval expression")
                PhpEvalExpr(expr, TextRange.of(start, lastEnd(start)))
            }
            PhpTokenKind.KW_EXIT, PhpTokenKind.KW_DIE -> {
                val start = tokenStarts[advance()]
                skipTrivia()
                val expr = if (match(PhpTokenKind.LPAREN)) {
                    skipTrivia()
                    val inner = if (peekKind() != PhpTokenKind.RPAREN) parseExpression() else null
                    expect(PhpTokenKind.RPAREN, "Expected ')' after exit/die")
                    inner
                } else null
                PhpExitExpr(expr, TextRange.of(start, lastEnd(start)))
            }
            PhpTokenKind.KW_INCLUDE, PhpTokenKind.KW_INCLUDE_ONCE,
            PhpTokenKind.KW_REQUIRE, PhpTokenKind.KW_REQUIRE_ONCE -> {
                val idx = advance()
                val includeKind = when (tokenKinds[idx]) {
                    PhpTokenKind.KW_INCLUDE -> PhpIncludeKind.INCLUDE
                    PhpTokenKind.KW_INCLUDE_ONCE -> PhpIncludeKind.INCLUDE_ONCE
                    PhpTokenKind.KW_REQUIRE -> PhpIncludeKind.REQUIRE
                    else -> PhpIncludeKind.REQUIRE_ONCE
                }
                val expr = parseExpression(1)
                PhpIncludeExpr(includeKind, expr, TextRange.of(tokenStarts[idx], expr.range.end))
            }
            PhpTokenKind.KW_LIST -> {
                val start = tokenStarts[advance()]
                expect(PhpTokenKind.LPAREN, "Expected '(' after 'list'")
                val items = ArrayList<PhpArrayItemNode?>()
                while (!isAtEnd()) {
                    skipTrivia()
                    if (peekKind() == PhpTokenKind.RPAREN) break
                    if (peekKind() == PhpTokenKind.COMMA) {
                        items.add(null)
                        advance()
                        continue
                    }
                    val iStart = tokenStarts[pos]
                    val firstByRef = match(PhpTokenKind.AMP)
                    val first = parseExpression()
                    if (match(PhpTokenKind.DOUBLE_ARROW)) {
                        if (firstByRef) throw errorAtCurrent("List key cannot be passed by reference")
                        val valByRef = match(PhpTokenKind.AMP)
                        val rawVal = parseExpression()
                        val value = if (rawVal is PhpArrayExpr || rawVal is PhpListExpr) toListExpr(rawVal) else rawVal
                        items.add(PhpArrayItemNode(first, value, isUnpacked = false, byRef = valByRef, range = TextRange.of(iStart, value.range.end)))
                    } else {
                        val value = if (first is PhpArrayExpr || first is PhpListExpr) toListExpr(first) else first
                        items.add(PhpArrayItemNode(null, value, isUnpacked = false, byRef = firstByRef, range = TextRange.of(iStart, value.range.end)))
                    }
                    if (!match(PhpTokenKind.COMMA)) break
                }
                expect(PhpTokenKind.RPAREN, "Expected ')' closing list")
                PhpListExpr(items, TextRange.of(start, lastEnd(start)))
            }
            PhpTokenKind.LBRACKET -> parseShortArray()
            PhpTokenKind.KW_ARRAY -> {
                val start = tokenStarts[advance()]
                expect(PhpTokenKind.LPAREN, "Expected '(' after 'array'")
                val items = parseArrayItems(PhpTokenKind.RPAREN)
                expect(PhpTokenKind.RPAREN, "Expected ')' closing array")
                PhpArrayExpr(items, TextRange.of(start, lastEnd(start)))
            }
            PhpTokenKind.KW_NEW -> parseNewExpr()
            PhpTokenKind.LPAREN -> {
                advance()
                val inner = parseExpression()
                expect(PhpTokenKind.RPAREN, "Expected ')'")
                inner
            }
            PhpTokenKind.BACKSLASH, PhpTokenKind.IDENT, PhpTokenKind.KW_SELF, PhpTokenKind.KW_PARENT, PhpTokenKind.KW_ENUM -> {
                val (name, range, isFqn) = parseQualifiedName()
                val key = interner.canonicalizePrefixLowerLeafExact(name)
                PhpNameExpr(name, key, isFqn, range)
            }
            PhpTokenKind.KW_NAMESPACE -> {
                if (peekKind(1) != PhpTokenKind.BACKSLASH) {
                    throw errorAtCurrent("Unexpected token in expression: ${tokenTextAt(pos)}")
                }
                val (name, range, isFqn) = parseQualifiedName()
                val key = interner.canonicalizePrefixLowerLeafExact(name)
                PhpNameExpr(name, key, isFqn, range)
            }
            PhpTokenKind.ATTR_START -> {
                val attrs = parseAttributes()
                val isStatic = match(PhpTokenKind.KW_STATIC)
                when (peekKind()) {
                    PhpTokenKind.KW_FN -> parseArrowFunction(isStatic = isStatic, attrs = attrs)
                    PhpTokenKind.KW_FUNCTION -> parseClosure(isStatic = isStatic, attrs = attrs)
                    else -> throw errorAtCurrent("Unexpected token after attribute in expression: ${tokenTextAt(pos)}")
                }
            }
            else -> throw errorAtCurrent("Unexpected token in expression: ${tokenTextAt(pos)}")
        }
    }

    private fun parseNewExpr(): PhpNewExpr {
        val start = tokenStarts[advance()]
        skipTrivia()
        var isAnonReadonly = false
        val isAnonClass = if (peekKind() == PhpTokenKind.KW_CLASS) {
            true
        } else if (peekKind() == PhpTokenKind.KW_READONLY && peekKind(1) == PhpTokenKind.KW_CLASS) {
            isAnonReadonly = true
            advance()
            skipTrivia()
            true
        } else {
            false
        }
        if (isAnonClass) {
            val clsStart = tokenStarts[advance()]
            val args = if (peekKind() == PhpTokenKind.LPAREN) parseArgumentList() else emptyList()
            val extendsName = if (match(PhpTokenKind.KW_EXTENDS)) parseQualifiedName().first else null
            val implNames = ArrayList<String>()
            val implKeys = ArrayList<String>()
            if (match(PhpTokenKind.KW_IMPLEMENTS)) {
                do {
                    val (n, _, _) = parseQualifiedName()
                    implNames.add(n)
                    implKeys.add(interner.canonicalizeSeparatedLower(n))
                } while (match(PhpTokenKind.COMMA))
            }
            val members = parseClassBody()
            val end = lastEnd(start)
            val anonDecl = PhpClassDecl(
                name = "",
                canonicalKey = "",
                isAbstract = false,
                isFinal = false,
                isReadonly = isAnonReadonly,
                extendsName = extendsName,
                extendsCanonicalKey = extendsName?.let { interner.canonicalizeSeparatedLower(it) },
                implementsNames = implNames,
                implementsCanonicalKeys = implKeys,
                members = members,
                attributes = emptyList(),
                range = TextRange.of(clsStart, end)
            )
            val clsExpr = PhpNameExpr("class", "class", false, TextRange.of(clsStart, clsStart + 5))
            return PhpNewExpr(clsExpr, args, TextRange.of(start, end), anonymousClass = anonDecl)
        }
        val clsExpr = when (peekKind()) {
            PhpTokenKind.VARIABLE, PhpTokenKind.DOLLAR, PhpTokenKind.LPAREN -> parsePostfixNoCallFrom(parsePrimary())
            else -> {
                val (clsName, clsRange, isFqn) = parseQualifiedName()
                val base: PhpExpression = PhpNameExpr(clsName, interner.canonicalizeSeparatedLower(clsName), isFqn, clsRange)
                if (peekKind() == PhpTokenKind.DOUBLE_COLON) parsePostfixNoCallFrom(base) else base
            }
        }
        val args = if (peekKind() == PhpTokenKind.LPAREN) parseArgumentList() else emptyList()
        return PhpNewExpr(clsExpr, args, TextRange.of(start, lastEnd(start)))
    }

    private fun parsePostfixNoCallFrom(initial: PhpExpression): PhpExpression {
        var expr = initial
        while (!isAtEnd()) {
            skipTrivia()
            when (peekKind()) {
                PhpTokenKind.LBRACKET -> {
                    advance()
                    skipTrivia()
                    val dim = if (peekKind() != PhpTokenKind.RBRACKET) parseExpression() else null
                    val rb = expect(PhpTokenKind.RBRACKET, "Expected ']'")
                    expr = PhpArrayDimFetchExpr(expr, dim, TextRange.of(expr.range.start, tokenEnds[rb]))
                }
                PhpTokenKind.OBJECT_OP -> {
                    advance()
                    val propIdx = expectIdentLike("Expected property name after '->'")
                    expr = PhpPropertyFetchExpr(expr, tokenText(propIdx), false, TextRange.of(expr.range.start, tokenEnds[propIdx]))
                }
                PhpTokenKind.NULLSAFE_OP -> {
                    advance()
                    val propIdx = expectIdentLike("Expected property name after '?->'")
                    expr = PhpNullsafePropertyFetchExpr(expr, tokenText(propIdx), TextRange.of(expr.range.start, tokenEnds[propIdx]))
                }
                PhpTokenKind.DOUBLE_COLON -> {
                    advance()
                    skipTrivia()
                    if (peekKind() == PhpTokenKind.VARIABLE) {
                        val vIdx = advance()
                        expr = PhpStaticPropertyFetchExpr(expr, tokenText(vIdx).removePrefix("$"), TextRange.of(expr.range.start, tokenEnds[vIdx]))
                    } else if (peekKind() == PhpTokenKind.DOLLAR) {
                        val dStart = tokenStarts[pos]
                        val dynExpr = parsePrimary()
                        expr = PhpStaticPropertyFetchExpr(expr, src.substring(dStart, dynExpr.range.end), TextRange.of(expr.range.start, dynExpr.range.end))
                    } else if (peekKind() == PhpTokenKind.LBRACE) {
                        advance()
                        val dynExpr = parseExpression()
                        val rb = expect(PhpTokenKind.RBRACE, "Expected '}' closing dynamic static member access")
                        val dynText = src.substring(dynExpr.range.start, dynExpr.range.end)
                        expr = PhpClassConstFetchExpr(
                            target = expr,
                            name = dynText,
                            range = TextRange.of(expr.range.start, tokenEnds[rb]),
                            canonicalKey = interner.canonicalizePrefixLowerLeafExact(dynText)
                        )
                    } else {
                        val mIdx = expectIdentLike("Expected member name after '::'")
                        val mName = tokenText(mIdx)
                        expr = PhpClassConstFetchExpr(
                            target = expr,
                            name = mName,
                            range = TextRange.of(expr.range.start, tokenEnds[mIdx]),
                            canonicalKey = interner.canonicalizePrefixLowerLeafExact(mName)
                        )
                    }
                }
                else -> break
            }
        }
        return expr
    }

    private fun parseArrowFunction(isStatic: Boolean, attrs: List<PhpAttributeNode>): PhpArrowFunctionExpr {
        val start = tokenStarts[advance()] // fn
        val byRef = match(PhpTokenKind.AMP)
        val params = parseParameterList()
        val returnType = if (match(PhpTokenKind.COLON)) parseTypeNode() else null
        expect(PhpTokenKind.DOUBLE_ARROW, "Expected '=>' in arrow function")
        val body = parseExpression(1)
        return PhpArrowFunctionExpr(
            isStatic = isStatic,
            byRef = byRef,
            params = params,
            returnType = returnType,
            body = body,
            attributes = attrs,
            range = TextRange.of(start, body.range.end)
        )
    }

    private fun parseClosure(isStatic: Boolean, attrs: List<PhpAttributeNode>): PhpClosureExpr {
        val start = tokenStarts[advance()] // function
        val byRef = match(PhpTokenKind.AMP)
        val params = parseParameterList()
        val uses = ArrayList<PhpClosureUseNode>()
        if (match(PhpTokenKind.KW_USE)) {
            expect(PhpTokenKind.LPAREN, "Expected '(' after 'use' in closure")
            while (!isAtEnd()) {
                skipTrivia()
                if (peekKind() == PhpTokenKind.RPAREN) break
                val uStart = tokenStarts[pos]
                val uByRef = match(PhpTokenKind.AMP)
                val vIdx = expect(PhpTokenKind.VARIABLE, "Expected variable in closure 'use' list")
                uses.add(PhpClosureUseNode(tokenText(vIdx).removePrefix("$"), uByRef, TextRange.of(uStart, tokenEnds[vIdx])))
                if (!match(PhpTokenKind.COMMA)) break
            }
            expect(PhpTokenKind.RPAREN, "Expected ')' after closure 'use' list")
        }
        val returnType = if (match(PhpTokenKind.COLON)) parseTypeNode() else null
        val body = parseBlock()
        return PhpClosureExpr(
            isStatic = isStatic,
            byRef = byRef,
            params = params,
            uses = uses,
            returnType = returnType,
            body = body,
            attributes = attrs,
            range = TextRange.of(start, lastEnd(start))
        )
    }

    private fun parseMatchExpr(): PhpMatchExpr {
        val start = tokenStarts[advance()] // match
        expect(PhpTokenKind.LPAREN, "Expected '(' after 'match'")
        val cond = parseExpression()
        expect(PhpTokenKind.RPAREN, "Expected ')' after match subject")
        expect(PhpTokenKind.LBRACE, "Expected '{' in match expression")
        val arms = ArrayList<PhpMatchArmNode>()
        while (!isAtEnd()) {
            skipTrivia()
            if (peekKind() == PhpTokenKind.RBRACE) break
            val aStart = tokenStarts[pos]
            val conds: List<PhpExpression>? = if (match(PhpTokenKind.KW_DEFAULT)) {
                match(PhpTokenKind.COMMA)
                null
            } else {
                val list = ArrayList<PhpExpression>()
                list.add(parseExpression())
                while (match(PhpTokenKind.COMMA)) {
                    skipTrivia()
                    if (peekKind() == PhpTokenKind.DOUBLE_ARROW) break
                    list.add(parseExpression())
                }
                list
            }
            expect(PhpTokenKind.DOUBLE_ARROW, "Expected '=>' in match arm")
            val body = parseExpression()
            arms.add(PhpMatchArmNode(conds, body, TextRange.of(aStart, body.range.end)))
            if (!match(PhpTokenKind.COMMA)) break
        }
        expect(PhpTokenKind.RBRACE, "Expected '}' closing match expression")
        return PhpMatchExpr(cond, arms, TextRange.of(start, lastEnd(start)))
    }

    private fun parseInterpolatedString(closeKind: Int, quoteChar: Char, isBacktick: Boolean): PhpExpression {
        val openIdx = advance()
        val start = tokenStarts[openIdx]
        val isBin = (tokenFlags[openIdx] and PhpTokenKind.FLAG_BINARY) != 0
        val parts = ArrayList<PhpExpression>()
        while (!isAtEnd()) {
            val k = peekKind()
            if (k == closeKind) {
                val cIdx = advance()
                val end = tokenEnds[cIdx]
                if (!isBacktick && parts.isEmpty()) {
                    return PhpStringLit("", src.substring(start, end), isBinary = isBin, range = TextRange.of(start, end))
                }
                if (!isBacktick && parts.size == 1 && parts[0] is PhpStringLit) {
                    val only = parts[0] as PhpStringLit
                    return PhpStringLit(only.value, src.substring(start, end), isBinary = isBin, range = TextRange.of(start, end))
                }
                return PhpEncapsedStringExpr(parts, isBacktick = isBacktick, isBinary = isBin, range = TextRange.of(start, end))
            }
            when (k) {
                PhpTokenKind.STRING_PART -> {
                    val pIdx = advance()
                    val rawPart = tokenText(pIdx)
                    val decoded = PhpStringDecoder.decodeDoubleQuotedPart(src, tokenStarts[pIdx], tokenEnds[pIdx], quoteChar)
                    parts.add(PhpStringLit(decoded, rawPart, isBinary = isBin, range = TextRange.of(tokenStarts[pIdx], tokenEnds[pIdx])))
                }
                PhpTokenKind.VARIABLE -> {
                    parts.add(parseInterpolatedVariable())
                }
                PhpTokenKind.INTERP_OPEN -> {
                    val oIdx = advance()
                    val isDollarBrace = tokenText(oIdx) == "\${"
                    val inner = if (isDollarBrace && isIdentLike(peekKind())) {
                        val nIdx = advance()
                        var e: PhpExpression = PhpVariableExpr(tokenText(nIdx), TextRange.of(tokenStarts[nIdx], tokenEnds[nIdx]))
                        while (peekKind() == PhpTokenKind.LBRACKET) {
                            advance()
                            val dim = parseExpression()
                            expect(PhpTokenKind.RBRACKET, "Expected ']'")
                            e = PhpArrayDimFetchExpr(e, dim, TextRange.of(e.range.start, lastEnd(e.range.start)))
                        }
                        e
                    } else {
                        parseExpression()
                    }
                    match(PhpTokenKind.INTERP_CLOSE)
                    parts.add(inner)
                }
                else -> advance()
            }
        }
        throw errorAtIndex(openIdx, "Unterminated interpolated string")
    }

    private fun parseHeredocOrNowdoc(isNowdoc: Boolean): PhpExpression {
        val openIdx = advance()
        val start = tokenStarts[openIdx]
        val endKind = if (isNowdoc) PhpTokenKind.NOWDOC_END else PhpTokenKind.HEREDOC_END
        val rawParts = ArrayList<PhpExpression>()
        while (!isAtEnd()) {
            val k = peekKind()
            if (k == endKind) {
                val cIdx = advance()
                val end = tokenEnds[cIdx]
                val endStart = tokenStarts[cIdx]
                var indentStart = endStart
                while (indentStart > 0 && (src[indentStart - 1] == ' ' || src[indentStart - 1] == '\t')) {
                    indentStart--
                }
                val closingIndent = src.substring(indentStart, endStart)
                if (rawParts.isEmpty()) {
                    return PhpStringLit("", src.substring(start, end), isBinary = false, range = TextRange.of(start, end))
                }
                if (rawParts.size == 1 && rawParts[0] is PhpStringLit) {
                    val only = rawParts[0] as PhpStringLit
                    val stripped = PhpStringDecoder.stripHeredocIndent(only.value, closingIndent, doc, TextRange.of(start, end))
                    val finalVal = if (isNowdoc) stripped else PhpStringDecoder.decodeDoubleQuotedPart(stripped, 0, stripped.length, '\u0000')
                    return PhpStringLit(finalVal, src.substring(start, end), isBinary = false, range = TextRange.of(start, end))
                }
                val lastIdx = rawParts.lastIndex
                val lastPart = rawParts[lastIdx]
                if (lastPart is PhpStringLit) {
                    val trimmed = when {
                        lastPart.value.endsWith("\r\n") -> lastPart.value.dropLast(2)
                        lastPart.value.endsWith("\n") || lastPart.value.endsWith("\r") -> lastPart.value.dropLast(1)
                        else -> lastPart.value
                    }
                    if (trimmed.isEmpty()) {
                        rawParts.removeAt(lastIdx)
                    } else if (trimmed.length != lastPart.value.length) {
                        rawParts[lastIdx] = PhpStringLit(trimmed, trimmed, isBinary = false, range = lastPart.range)
                    }
                }
                val finalParts = ArrayList<PhpExpression>(rawParts.size)
                var atLineStart = true
                if (closingIndent.isNotEmpty() && closingIndent.indexOf(' ') >= 0 && closingIndent.indexOf('\t') >= 0) {
                    throw PhpParseException(
                        "Invalid indentation - tabs and spaces cannot be mixed in heredoc/nowdoc closing marker",
                        span = doc.spanOf(TextRange.of(start, end)),
                        range = TextRange.of(start, end)
                    )
                }
                for (part in rawParts) {
                    if (part is PhpStringLit) {
                        val raw = part.value
                        val stripped = if (closingIndent.isEmpty()) {
                            raw
                        } else {
                            val sb = StringBuilder(raw.length)
                            var i = 0
                            while (i < raw.length) {
                                if (atLineStart && raw[i] != '\n' && raw[i] != '\r') {
                                    if (!raw.startsWith(closingIndent, i)) {
                                        throw PhpParseException(
                                            "Invalid body indentation level (expecting an indentation level of at least ${closingIndent.length})",
                                            span = doc.spanOf(TextRange.of(start, end)),
                                            range = TextRange.of(start, end)
                                        )
                                    }
                                    i += closingIndent.length
                                    atLineStart = false
                                    continue
                                }
                                val ch = raw[i]
                                sb.append(ch)
                                atLineStart = ch == '\n' || (ch == '\r' && (i + 1 >= raw.length || raw[i + 1] != '\n'))
                                i++
                            }
                            sb.toString()
                        }
                        val decoded = if (isNowdoc) stripped else PhpStringDecoder.decodeDoubleQuotedPart(stripped, 0, stripped.length, '\u0000')
                        if (decoded.isNotEmpty()) {
                            finalParts.add(PhpStringLit(decoded, part.raw, isBinary = false, range = part.range))
                        }
                    } else {
                        atLineStart = false
                        finalParts.add(part)
                    }
                }
                return PhpEncapsedStringExpr(finalParts, isHeredoc = !isNowdoc, range = TextRange.of(start, end))
            }
            when (k) {
                PhpTokenKind.STRING_PART -> {
                    val pIdx = advance()
                    val rawPart = src.substring(tokenStarts[pIdx], tokenEnds[pIdx])
                    rawParts.add(
                        PhpStringLit(
                            rawPart,
                            rawPart,
                            isBinary = false,
                            range = TextRange.of(tokenStarts[pIdx], tokenEnds[pIdx])
                        )
                    )
                }
                PhpTokenKind.VARIABLE -> {
                    rawParts.add(parseInterpolatedVariable())
                }
                PhpTokenKind.INTERP_OPEN -> {
                    val oIdx = advance()
                    val isDollarBrace = tokenText(oIdx) == "\${"
                    val inner = if (isDollarBrace && isIdentLike(peekKind())) {
                        val nIdx = advance()
                        var e: PhpExpression = PhpVariableExpr(tokenText(nIdx), TextRange.of(tokenStarts[nIdx], tokenEnds[nIdx]))
                        while (peekKind() == PhpTokenKind.LBRACKET) {
                            advance()
                            val dim = parseExpression()
                            expect(PhpTokenKind.RBRACKET, "Expected ']'")
                            e = PhpArrayDimFetchExpr(e, dim, TextRange.of(e.range.start, lastEnd(e.range.start)))
                        }
                        e
                    } else {
                        parseExpression()
                    }
                    match(PhpTokenKind.INTERP_CLOSE)
                    rawParts.add(inner)
                }
                else -> advance()
            }
        }
        throw errorAtIndex(openIdx, "Unterminated heredoc/nowdoc")
    }

    private fun parseInterpolatedVariable(): PhpExpression {
        val vIdx = advance()
        val varExpr: PhpExpression = PhpVariableExpr(
            tokenText(vIdx).removePrefix("$"),
            TextRange.of(tokenStarts[vIdx], tokenEnds[vIdx])
        )
        return when (peekKind()) {
            PhpTokenKind.OBJECT_OP -> {
                advance()
                val propIdx = expectIdentLike("Expected property name after '->' in interpolated string")
                PhpPropertyFetchExpr(varExpr, tokenText(propIdx), false, TextRange.of(varExpr.range.start, tokenEnds[propIdx]))
            }
            PhpTokenKind.NULLSAFE_OP -> {
                advance()
                val propIdx = expectIdentLike("Expected property name after '?->' in interpolated string")
                PhpNullsafePropertyFetchExpr(varExpr, tokenText(propIdx), TextRange.of(varExpr.range.start, tokenEnds[propIdx]))
            }
            PhpTokenKind.LBRACKET -> {
                advance()
                skipTrivia()
                val dim: PhpExpression = when (peekKind()) {
                    PhpTokenKind.MINUS -> {
                        val mIdx = advance()
                        val nIdx = expect(PhpTokenKind.NUMBER, "Expected numeric offset after '-' in interpolated string")
                        val nRange = TextRange.of(tokenStarts[nIdx], tokenEnds[nIdx])
                        PhpUnaryExpr("-", PhpIntLit(tokenText(nIdx), nRange), isPostfix = false, range = TextRange.of(tokenStarts[mIdx], tokenEnds[nIdx]))
                    }
                    PhpTokenKind.NUMBER -> {
                        val nIdx = advance()
                        PhpIntLit(tokenText(nIdx), TextRange.of(tokenStarts[nIdx], tokenEnds[nIdx]))
                    }
                    PhpTokenKind.VARIABLE -> {
                        val idx = advance()
                        PhpVariableExpr(tokenText(idx).removePrefix("$"), TextRange.of(tokenStarts[idx], tokenEnds[idx]))
                    }
                    else -> {
                        val idx = expectIdentLike("Expected array offset in interpolated string")
                        val name = tokenText(idx)
                        PhpNameExpr(name, interner.canonicalizePrefixLowerLeafExact(name), isFullyQualified = false, range = TextRange.of(tokenStarts[idx], tokenEnds[idx]))
                    }
                }
                val rb = expect(PhpTokenKind.RBRACKET, "Expected ']' in interpolated string")
                PhpArrayDimFetchExpr(varExpr, dim, TextRange.of(varExpr.range.start, tokenEnds[rb]))
            }
            else -> varExpr
        }
    }

    private fun parseShortArray(): PhpExpression {
        val start = tokenStarts[advance()]
        val items = parseArrayItemsNullable(PhpTokenKind.RBRACKET)
        expect(PhpTokenKind.RBRACKET, "Expected ']' closing array")
        val range = TextRange.of(start, lastEnd(start))
        if (items.any { it == null }) {
            return PhpListExpr(items, range)
        }
        @Suppress("UNCHECKED_CAST")
        return PhpArrayExpr(items as List<PhpArrayItemNode>, range)
    }

    private fun parseArrayItems(closeKind: Int): List<PhpArrayItemNode> {
        @Suppress("UNCHECKED_CAST")
        return parseArrayItemsNullable(closeKind) as List<PhpArrayItemNode>
    }

    private fun parseArrayItemsNullable(closeKind: Int): List<PhpArrayItemNode?> {
        val items = ArrayList<PhpArrayItemNode?>()
        while (!isAtEnd()) {
            skipTrivia()
            if (peekKind() == closeKind) break
            if (closeKind == PhpTokenKind.RBRACKET && peekKind() == PhpTokenKind.COMMA) {
                advance()
                items.add(null)
                continue
            }
            val iStart = tokenStarts[pos]
            val unpacked = match(PhpTokenKind.ELLIPSIS)
            val firstByRef = !unpacked && match(PhpTokenKind.AMP)
            val first = parseExpression()
            if (match(PhpTokenKind.DOUBLE_ARROW)) {
                if (firstByRef) throw errorAtCurrent("Array key cannot be passed by reference")
                val valByRef = match(PhpTokenKind.AMP)
                val value = parseExpression()
                items.add(PhpArrayItemNode(first, value, isUnpacked = unpacked, byRef = valByRef, range = TextRange.of(iStart, value.range.end)))
            } else {
                items.add(PhpArrayItemNode(null, first, isUnpacked = unpacked, byRef = firstByRef, range = TextRange.of(iStart, first.range.end)))
            }
            if (!match(PhpTokenKind.COMMA)) break
        }
        return items
    }

    private fun toListExpr(expr: PhpExpression): PhpListExpr = when (expr) {
        is PhpListExpr -> PhpListExpr(
            items = expr.items.map { item ->
                if (item == null) {
                    null
                } else {
                    val v = if (item.value is PhpArrayExpr || item.value is PhpListExpr) toListExpr(item.value) else item.value
                    if (v === item.value) item else item.copy(value = v)
                }
            },
            range = expr.range
        )
        is PhpArrayExpr -> PhpListExpr(
            items = expr.items.map { item ->
                val v = if (item.value is PhpArrayExpr || item.value is PhpListExpr) toListExpr(item.value) else item.value
                if (v === item.value) item else item.copy(value = v)
            },
            range = expr.range
        )
        else -> throw errorAtCurrent("Expected destructuring target")
    }

    private fun parseArgumentList(): List<PhpArgumentNode> = parseArgumentListWithFcc().first

    private fun parseArgumentListWithFcc(): Pair<List<PhpArgumentNode>, Boolean> {
        expect(PhpTokenKind.LPAREN, "Expected '('")
        skipTrivia()
        if (peekKind() == PhpTokenKind.ELLIPSIS && peekKind(1) == PhpTokenKind.RPAREN) {
            advance() // ...
            expect(PhpTokenKind.RPAREN, "Expected ')'")
            return Pair(emptyList(), true)
        }
        val args = ArrayList<PhpArgumentNode>()
        while (!isAtEnd()) {
            skipTrivia()
            if (peekKind() == PhpTokenKind.RPAREN) break
            val aStart = tokenStarts[pos]
            var argName: String? = null
            if (isIdentLike(peekKind()) && peekKind(1) == PhpTokenKind.COLON) {
                argName = tokenText(advance())
                advance() // :
            }
            val unpacked = match(PhpTokenKind.ELLIPSIS)
            if (!unpacked) match(PhpTokenKind.AMP)
            val value = parseExpression()
            args.add(PhpArgumentNode(value, argName, unpacked, TextRange.of(aStart, value.range.end)))
            if (!match(PhpTokenKind.COMMA)) break
        }
        expect(PhpTokenKind.RPAREN, "Expected ')'")
        return Pair(args, false)
    }

    private fun parseQualifiedName(): Triple<String, TextRange, Boolean> {
        skipTrivia()
        val start = tokenStarts[pos]
        val sb = StringBuilder()
        var isFqn = false
        if (match(PhpTokenKind.BACKSLASH)) {
            isFqn = true
            sb.append('\\')
        }
        val firstIdx = expectIdentLike("Expected identifier")
        sb.append(tokenText(firstIdx))
        var end = tokenEnds[firstIdx]
        while (match(PhpTokenKind.BACKSLASH)) {
            skipTrivia()
            if (peekKind() == PhpTokenKind.LBRACE) {
                break
            }
            sb.append('\\')
            val partIdx = expectIdentLike("Expected identifier after '\\'")
            sb.append(tokenText(partIdx))
            end = tokenEnds[partIdx]
        }
        return Triple(sb.toString(), TextRange.of(start, end), isFqn)
    }

    private fun isCompoundAssignOp(k: Int): Boolean = when (k) {
        PhpTokenKind.PLUS_ASSIGN,
        PhpTokenKind.MINUS_ASSIGN,
        PhpTokenKind.STAR_ASSIGN,
        PhpTokenKind.SLASH_ASSIGN,
        PhpTokenKind.PERCENT_ASSIGN,
        PhpTokenKind.STAR_STAR_ASSIGN,
        PhpTokenKind.DOT_ASSIGN,
        PhpTokenKind.AMP_ASSIGN,
        PhpTokenKind.PIPE_ASSIGN,
        PhpTokenKind.CARET_ASSIGN,
        PhpTokenKind.SHL_ASSIGN,
        PhpTokenKind.SHR_ASSIGN,
        PhpTokenKind.COALESCE_ASSIGN -> true
        else -> false
    }

    private fun binaryPrecedence(k: Int): Int = when (k) {
        PhpTokenKind.KW_OR -> 1
        PhpTokenKind.KW_XOR -> 2
        PhpTokenKind.KW_AND -> 3
        PhpTokenKind.OR_OR -> 4
        PhpTokenKind.AND_AND -> 5
        PhpTokenKind.PIPE -> 6
        PhpTokenKind.CARET -> 7
        PhpTokenKind.AMP -> 8
        PhpTokenKind.EQ, PhpTokenKind.IDENTICAL, PhpTokenKind.NEQ, PhpTokenKind.NOT_IDENTICAL, PhpTokenKind.SPACESHIP -> 9
        PhpTokenKind.LT, PhpTokenKind.GT, PhpTokenKind.LTE, PhpTokenKind.GTE -> 10
        PhpTokenKind.SHL, PhpTokenKind.SHR -> 11
        PhpTokenKind.PIPE_OP -> 12
        PhpTokenKind.PLUS, PhpTokenKind.MINUS, PhpTokenKind.DOT -> 13
        PhpTokenKind.STAR, PhpTokenKind.SLASH, PhpTokenKind.PERCENT -> 14
        PhpTokenKind.COALESCE -> 15
        PhpTokenKind.STAR_STAR -> 16
        else -> 0
    }

    private fun skipTrivia() {
        while (pos < tokenCount) {
            val k = tokenKinds[pos]
            if (k == PhpTokenKind.COMMENT || k == PhpTokenKind.DOC_COMMENT) {
                pos++
            } else {
                break
            }
        }
    }

    private fun peekKind(offset: Int = 0): Int {
        var idx = pos
        var remaining = offset
        while (idx < tokenCount) {
            val k = tokenKinds[idx]
            if (k == PhpTokenKind.COMMENT || k == PhpTokenKind.DOC_COMMENT) {
                idx++
                continue
            }
            if (remaining == 0) return k
            remaining--
            idx++
        }
        return PhpTokenKind.EOF
    }

    private fun isAtEnd(): Boolean {
        skipTrivia()
        return pos >= tokenCount || tokenKinds[pos] == PhpTokenKind.EOF
    }

    private fun advance(): Int {
        skipTrivia()
        val idx = pos
        if (pos < tokenCount) pos++
        return idx
    }

    private fun match(kind: Int): Boolean {
        skipTrivia()
        if (pos < tokenCount && tokenKinds[pos] == kind) {
            pos++
            return true
        }
        return false
    }

    private fun expect(kind: Int, message: String): Int {
        skipTrivia()
        if (pos < tokenCount && tokenKinds[pos] == kind) {
            return pos++
        }
        throw errorAtCurrent(message)
    }

    private fun expectSemiOrCloseTag(message: String) {
        if (!match(PhpTokenKind.SEMI) && peekKind() != PhpTokenKind.CLOSE_TAG && !isAtEnd()) {
            throw errorAtCurrent(message)
        }
    }

    private fun isIdentLike(k: Int): Boolean =
        k == PhpTokenKind.IDENT || (k in PhpTokenKind.KW_IF..PhpTokenKind.KW_HALT_COMPILER)

    private fun expectIdentLike(message: String): Int {
        skipTrivia()
        if (pos < tokenCount && isIdentLike(tokenKinds[pos])) {
            return pos++
        }
        throw errorAtCurrent(message)
    }

    private fun tokenText(idx: Int): String =
        src.substring(tokenStarts[idx], tokenEnds[idx])

    private fun tokenTextAt(idx: Int): String =
        if (idx < tokenCount) src.substring(tokenStarts[idx], tokenEnds[idx]) else "<EOF>"

    private fun lastEnd(fallback: Int): Int =
        if (pos > 0 && pos - 1 < tokenCount) tokenEnds[pos - 1] else fallback

    private fun errorAtCurrent(message: String): PhpParseException {
        val idx = pos.coerceAtMost((tokenCount - 1).coerceAtLeast(0))
        return errorAtIndex(idx, message)
    }

    private fun errorAtIndex(idx: Int, message: String): PhpParseException {
        val range = if (idx < tokenCount) {
            TextRange.of(tokenStarts[idx], tokenEnds[idx])
        } else {
            TextRange.of(src.length, src.length)
        }
        return PhpParseException(message, doc.spanOf(range), range)
    }

    private fun checkBudget() {
        val check = budgetCheck ?: return
        if ((++budgetOps and 0xFF) == 0) {
            check.invoke()
        }
    }

    private fun parseWhile(): PhpWhileStmt {
        val start = tokenStarts[advance()]
        expect(PhpTokenKind.LPAREN, "Expected '(' after 'while'")
        val cond = parseExpression()
        expect(PhpTokenKind.RPAREN, "Expected ')' after while condition")
        skipTrivia()
        val body = if (match(PhpTokenKind.COLON)) {
            val stmts = ArrayList<PhpStatement>()
            while (!isAtEnd() && peekKind() != PhpTokenKind.KW_ENDWHILE) {
                stmts.add(parseStatement())
                skipTrivia()
            }
            expect(PhpTokenKind.KW_ENDWHILE, "Expected 'endwhile'")
            match(PhpTokenKind.SEMI)
            stmts
        } else {
            parseSingleOrBlockBody()
        }
        return PhpWhileStmt(cond, body, TextRange.of(start, lastEnd(start)))
    }

    private fun parseDoWhile(): PhpDoWhileStmt {
        val start = tokenStarts[advance()]
        val body = parseSingleOrBlockBody()
        expect(PhpTokenKind.KW_WHILE, "Expected 'while' after 'do' body")
        expect(PhpTokenKind.LPAREN, "Expected '(' after 'while'")
        val cond = parseExpression()
        expect(PhpTokenKind.RPAREN, "Expected ')' after do-while condition")
        match(PhpTokenKind.SEMI)
        return PhpDoWhileStmt(body, cond, TextRange.of(start, lastEnd(start)))
    }

    private fun parseFor(): PhpForStmt {
        val start = tokenStarts[advance()]
        expect(PhpTokenKind.LPAREN, "Expected '(' after 'for'")
        val init = parseOptionalExprList(PhpTokenKind.SEMI)
        expect(PhpTokenKind.SEMI, "Expected ';' after for-init")
        val cond = parseOptionalExprList(PhpTokenKind.SEMI)
        expect(PhpTokenKind.SEMI, "Expected ';' after for-condition")
        val update = parseOptionalExprList(PhpTokenKind.RPAREN)
        expect(PhpTokenKind.RPAREN, "Expected ')' after for clauses")
        skipTrivia()
        val body = if (match(PhpTokenKind.COLON)) {
            val stmts = ArrayList<PhpStatement>()
            while (!isAtEnd() && peekKind() != PhpTokenKind.KW_ENDFOR) {
                stmts.add(parseStatement())
                skipTrivia()
            }
            expect(PhpTokenKind.KW_ENDFOR, "Expected 'endfor'")
            match(PhpTokenKind.SEMI)
            stmts
        } else {
            parseSingleOrBlockBody()
        }
        return PhpForStmt(init, cond, update, body, TextRange.of(start, lastEnd(start)))
    }

    private fun parseForeach(): PhpForeachStmt {
        val start = tokenStarts[advance()]
        expect(PhpTokenKind.LPAREN, "Expected '(' after 'foreach'")
        val expr = parseExpression()
        expect(PhpTokenKind.KW_AS, "Expected 'as' in foreach")
        skipTrivia()
        var byRef = match(PhpTokenKind.AMP)
        val first = parseExpression()
        skipTrivia()
        val keyVar: PhpExpression?
        val valueVar: PhpExpression
        if (match(PhpTokenKind.DOUBLE_ARROW)) {
            if (byRef) throw errorAtCurrent("Foreach key cannot be passed by reference")
            keyVar = first
            skipTrivia()
            byRef = match(PhpTokenKind.AMP)
            val rawVal = parseExpression()
            valueVar = if (rawVal is PhpArrayExpr || rawVal is PhpListExpr) toListExpr(rawVal) else rawVal
        } else {
            keyVar = null
            valueVar = if (first is PhpArrayExpr || first is PhpListExpr) toListExpr(first) else first
        }
        expect(PhpTokenKind.RPAREN, "Expected ')' after foreach header")
        skipTrivia()
        val body = if (match(PhpTokenKind.COLON)) {
            val stmts = ArrayList<PhpStatement>()
            while (!isAtEnd() && peekKind() != PhpTokenKind.KW_ENDFOREACH) {
                stmts.add(parseStatement())
                skipTrivia()
            }
            expect(PhpTokenKind.KW_ENDFOREACH, "Expected 'endforeach'")
            match(PhpTokenKind.SEMI)
            stmts
        } else {
            parseSingleOrBlockBody()
        }
        return PhpForeachStmt(expr, keyVar, valueVar, byRef, body, TextRange.of(start, lastEnd(start)))
    }

    private fun parseSwitch(): PhpSwitchStmt {
        val start = tokenStarts[advance()]
        expect(PhpTokenKind.LPAREN, "Expected '(' after 'switch'")
        val expr = parseExpression()
        expect(PhpTokenKind.RPAREN, "Expected ')' after switch expression")
        skipTrivia()
        val isColon = match(PhpTokenKind.COLON)
        if (!isColon) {
            expect(PhpTokenKind.LBRACE, "Expected '{' or ':' after switch")
        }
        match(PhpTokenKind.SEMI)
        val cases = ArrayList<PhpSwitchCaseNode>()
        while (!isAtEnd()) {
            skipTrivia()
            val outerPk = peekKind()
            if (outerPk == PhpTokenKind.CLOSE_TAG || outerPk == PhpTokenKind.OPEN_TAG || outerPk == PhpTokenKind.INLINE_HTML) {
                advance()
                continue
            }
            if (isColon && outerPk == PhpTokenKind.KW_ENDSWITCH) {
                advance()
                match(PhpTokenKind.SEMI)
                break
            }
            if (!isColon && outerPk == PhpTokenKind.RBRACE) {
                advance()
                break
            }
            val cStart = tokenStarts[pos]
            val cond = when {
                match(PhpTokenKind.KW_CASE) -> parseExpression()
                match(PhpTokenKind.KW_DEFAULT) -> null
                else -> throw errorAtCurrent("Expected 'case' or 'default' in switch")
            }
            if (!match(PhpTokenKind.COLON)) {
                expect(PhpTokenKind.SEMI, "Expected ':' or ';' after switch case")
            }
            val body = ArrayList<PhpStatement>()
            while (!isAtEnd()) {
                skipTrivia()
                val pk = peekKind()
                if (pk == PhpTokenKind.CLOSE_TAG || pk == PhpTokenKind.OPEN_TAG) {
                    advance()
                    continue
                }
                if (pk == PhpTokenKind.INLINE_HTML) {
                    val hIdx = advance()
                    body.add(
                        PhpInlineHtmlStmt(
                            value = src.substring(tokenStarts[hIdx], tokenEnds[hIdx]),
                            range = TextRange.of(tokenStarts[hIdx], tokenEnds[hIdx])
                        )
                    )
                    continue
                }
                if (pk == PhpTokenKind.KW_CASE || pk == PhpTokenKind.KW_DEFAULT) break
                if (isColon && pk == PhpTokenKind.KW_ENDSWITCH) break
                if (!isColon && pk == PhpTokenKind.RBRACE) break
                body.add(parseStatement())
            }
            cases.add(PhpSwitchCaseNode(cond, body, TextRange.of(cStart, lastEnd(cStart))))
        }
        return PhpSwitchStmt(expr, cases, TextRange.of(start, lastEnd(start)))
    }

    private fun parseTry(): PhpTryStmt {
        val start = tokenStarts[advance()]
        val body = parseBlock()
        val catches = ArrayList<PhpCatchClauseNode>()
        skipTrivia()
        while (peekKind() == PhpTokenKind.KW_CATCH) {
            val cStart = tokenStarts[advance()]
            expect(PhpTokenKind.LPAREN, "Expected '(' after 'catch'")
            val types = ArrayList<String>()
            val (firstType, _, _) = parseQualifiedName()
            types.add(firstType)
            while (match(PhpTokenKind.PIPE)) {
                val (nextType, _, _) = parseQualifiedName()
                types.add(nextType)
            }
            skipTrivia()
            val varName = if (peekKind() == PhpTokenKind.VARIABLE) {
                tokenText(advance()).removePrefix("$")
            } else {
                null
            }
            expect(PhpTokenKind.RPAREN, "Expected ')' after catch header")
            val cBody = parseBlock()
            catches.add(PhpCatchClauseNode(types, varName, cBody, TextRange.of(cStart, lastEnd(cStart))))
            skipTrivia()
        }
        val finallyBody = if (match(PhpTokenKind.KW_FINALLY)) {
            parseBlock()
        } else {
            null
        }
        if (catches.isEmpty() && finallyBody == null) {
            throw errorAtCurrent("Cannot use 'try' without 'catch' or 'finally'")
        }
        return PhpTryStmt(body, catches, finallyBody, TextRange.of(start, lastEnd(start)))
    }

    private fun parseThrowStmt(): PhpThrowStmt {
        val start = tokenStarts[advance()]
        val expr = parseExpression()
        expectSemiOrCloseTag("Expected ';' after throw")
        return PhpThrowStmt(expr, TextRange.of(start, lastEnd(start)))
    }

    private fun parseBreakStmt(): PhpBreakStmt {
        val start = tokenStarts[advance()]
        skipTrivia()
        val level = if (!isAtEnd() && peekKind() != PhpTokenKind.SEMI && peekKind() != PhpTokenKind.CLOSE_TAG) {
            parseExpression()
        } else {
            null
        }
        expectSemiOrCloseTag("Expected ';' after break")
        return PhpBreakStmt(level, TextRange.of(start, lastEnd(start)))
    }

    private fun parseContinueStmt(): PhpContinueStmt {
        val start = tokenStarts[advance()]
        skipTrivia()
        val level = if (!isAtEnd() && peekKind() != PhpTokenKind.SEMI && peekKind() != PhpTokenKind.CLOSE_TAG) {
            parseExpression()
        } else {
            null
        }
        expectSemiOrCloseTag("Expected ';' after continue")
        return PhpContinueStmt(level, TextRange.of(start, lastEnd(start)))
    }

    private fun parseGlobalStmt(): PhpGlobalStmt {
        val start = tokenStarts[advance()]
        val vars = ArrayList<PhpExpression>()
        do {
            skipTrivia()
            val v = when (peekKind()) {
                PhpTokenKind.VARIABLE, PhpTokenKind.DOLLAR -> parsePrimary()
                else -> throw errorAtCurrent("Expected variable after 'global'")
            }
            vars.add(v)
        } while (match(PhpTokenKind.COMMA))
        expectSemiOrCloseTag("Expected ';' after global")
        return PhpGlobalStmt(vars, TextRange.of(start, lastEnd(start)))
    }

    private fun parseStaticVarStmt(): PhpStaticVarStmt {
        val start = tokenStarts[advance()]
        val items = ArrayList<PhpStaticVarItemNode>()
        do {
            skipTrivia()
            val vIdx = expect(PhpTokenKind.VARIABLE, "Expected variable in static declaration")
            val vName = tokenText(vIdx).removePrefix("$")
            val vStart = tokenStarts[vIdx]
            val defaultVal = if (match(PhpTokenKind.ASSIGN)) parseExpression() else null
            items.add(
                PhpStaticVarItemNode(
                    name = vName,
                    defaultValue = defaultVal,
                    canonicalKey = interner.canonicalizeSeparatedLower(vName),
                    range = TextRange.of(vStart, lastEnd(vStart))
                )
            )
        } while (match(PhpTokenKind.COMMA))
        expectSemiOrCloseTag("Expected ';' after static")
        return PhpStaticVarStmt(items, TextRange.of(start, lastEnd(start)))
    }

    private fun parseUnsetStmt(): PhpUnsetStmt {
        val start = tokenStarts[advance()]
        expect(PhpTokenKind.LPAREN, "Expected '(' after 'unset'")
        val vars = parseOptionalExprList(PhpTokenKind.RPAREN)
        expect(PhpTokenKind.RPAREN, "Expected ')' after unset arguments")
        expectSemiOrCloseTag("Expected ';' after unset")
        return PhpUnsetStmt(vars, TextRange.of(start, lastEnd(start)))
    }

    private fun parseGotoStmt(): PhpGotoStmt {
        val start = tokenStarts[advance()]
        val labelIdx = expectIdentLike("Expected label name after 'goto'")
        val label = tokenText(labelIdx)
        expectSemiOrCloseTag("Expected ';' after goto")
        return PhpGotoStmt(label, TextRange.of(start, lastEnd(start)))
    }

    private fun parseSingleOrBlockBody(): List<PhpStatement> {
        skipTrivia()
        return when (peekKind()) {
            PhpTokenKind.LBRACE -> parseBlock()
            PhpTokenKind.SEMI -> {
                advance()
                emptyList()
            }
            else -> listOf(parseStatement())
        }
    }

    private fun parseOptionalExprList(terminator: Int): List<PhpExpression> {
        val list = ArrayList<PhpExpression>()
        skipTrivia()
        if (!isAtEnd() && peekKind() != terminator) {
            list.add(parseExpression())
            while (match(PhpTokenKind.COMMA)) {
                skipTrivia()
                if (peekKind() == terminator) break
                list.add(parseExpression())
            }
        }
        return list
    }

    companion object {
        fun parse(
            doc: SourceDocument,
            shortOpenTag: Boolean = true,
            options: AstParseOptions = AstParseOptions(errorRecovery = false)
        ): PhpProgram {
            val lexer = PhpLexer(doc.text, options.budgetCheck, shortOpenTag = shortOpenTag)
            lexer.tokenizeAll()
            return PhpCompilerParser(
                doc = doc,
                tokenKinds = lexer.rawKinds,
                tokenStarts = lexer.rawStarts,
                tokenEnds = lexer.rawEnds,
                tokenFlags = lexer.rawFlags,
                tokenCount = lexer.tokenCount,
                haltedOffset = lexer.haltedOffset,
                options = options
            ).parse()
        }
    }
}
