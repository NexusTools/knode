package com.nexustools.knode.ast.go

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
 * Recursive-descent + Pratt parser for Go 1.24 with ASI, error recovery, and opt-in CST emission.
 */
internal class GoParser(
    private val doc: SourceDocument,
    private val tokens: TokenBuffer,
    private val options: AstParseOptions
) {
    private val text = doc.text
    private val interner = options.symbolInterner ?: SymbolInterner()
    private val diagnostics = ArrayList<AstDiagnostic>()
    private val comments = ArrayList<GoAstNode.CommentNode>()
    private val cst = if (options.mode == AstParseMode.LOSSLESS_CST_AND_AST) SyntaxTreeBuilder() else null

    private val tokenKinds = tokens.rawKinds()
    private val tokenStarts = tokens.rawStarts()
    private val tokenEnds = tokens.rawEnds()
    private val tokenFlags = tokens.rawFlags()
    private var tokenIdx: Int = 0
    private val tokenCount: Int = tokens.size
    private var lastNonCommentIdx: Int = -1
    private var sawNewlineSinceLastSignificant: Boolean = false
    private var haltOnError: Boolean = false
    private var ops: Int = 0

    init {
        skipComments()
    }

    fun parseProgram(): ParsedGoOutput {
        cst?.startNode(GoSyntaxKind.SOURCE_FILE, 0)
        val children = ArrayList<GoAstNode>((tokenCount ushr 4).coerceAtLeast(16))

        if (!isEof() && peekKind() == GoTokenKind.KW_PACKAGE) {
            children.add(parsePackageClause())
            consumeStatementTerminator()
        } else if (!isEof()) {
            reportError(
                currentRange(),
                "GO_EXPECTED_PACKAGE",
                "Expected 'package' declaration at start of Go file",
                listOf("package")
            )
        }

        while (!isEof() && !haltOnError) {
            checkBudget()
            val kind = peekKind()
            if (kind == GoTokenKind.SEMI) {
                advanceToken()
                continue
            }
            val decl = when (kind) {
                GoTokenKind.KW_IMPORT -> parseImportDecl()
                GoTokenKind.KW_FUNC -> parseFuncDecl()
                GoTokenKind.KW_TYPE -> parseTypeDecl()
                GoTokenKind.KW_VAR -> parseVarOrConstDecl(isConst = false)
                GoTokenKind.KW_CONST -> parseVarOrConstDecl(isConst = true)
                GoTokenKind.KW_PACKAGE -> parsePackageClause()
                else -> {
                    val errStart = currentStart()
                    reportError(
                        currentRange(),
                        "GO_EXPECTED_TOP_LEVEL_DECL",
                        "Expected top-level declaration (import, func, type, var, const)",
                        listOf("import", "func", "type", "var", "const")
                    )
                    if (!options.errorRecovery) {
                        haltOnError = true
                        GoAstNode.ErrorNode("Unexpected token at top level", currentRange())
                    } else {
                        synchronizeTopLevel()
                        val errEnd = prevEnd().coerceAtLeast(errStart)
                        GoAstNode.ErrorNode("Unexpected top-level tokens", TextRange.of(errStart, errEnd))
                    }
                }
            }
            children.add(decl)
            consumeStatementTerminator()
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

        val program = AstProgram(
            document = doc,
            languageId = GoAstLanguagePlugin.id,
            children = children,
            range = TextRange.of(0, doc.length)
        )
        return ParsedGoOutput(program, syntaxTree, diagnostics)
    }

    private fun parsePackageClause(): GoAstNode.PackageClause {
        val start = currentStart()
        cst?.startNode(GoSyntaxKind.PACKAGE_CLAUSE, start)
        advanceToken() // 'package'
        val nameRange: TextRange
        val name: String
        if (peekKind() == GoTokenKind.IDENTIFIER) {
            nameRange = currentRange()
            name = internCurrent()
            advanceToken()
        } else {
            nameRange = TextRange.of(currentStart(), currentStart())
            name = "<missing>"
            reportError(currentRange(), "GO_EXPECTED_PKG_NAME", "Expected package identifier", listOf("identifier"))
        }
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return GoAstNode.PackageClause(name, nameRange, TextRange.of(start, end))
    }

    private fun parseImportDecl(): GoAstNode.ImportDecl {
        val start = currentStart()
        cst?.startNode(GoSyntaxKind.IMPORT_DECL, start)
        advanceToken() // 'import'
        val specs = ArrayList<GoAstNode.ImportSpec>()
        val isGrouped = peekKind() == GoTokenKind.LPAREN
        if (isGrouped) {
            advanceToken() // '('
            while (!isEof() && peekKind() != GoTokenKind.RPAREN && !haltOnError) {
                checkBudget()
                if (peekKind() == GoTokenKind.SEMI) {
                    advanceToken()
                    continue
                }
                val spec = parseImportSpec()
                if (spec != null) {
                    specs.add(spec)
                } else if (!options.errorRecovery) {
                    haltOnError = true
                    break
                } else {
                    advanceToken()
                }
                if (peekKind() == GoTokenKind.SEMI) advanceToken()
            }
            expectKind(GoTokenKind.RPAREN, "GO_EXPECTED_RPAREN", "Expected ')' to close import group", ")")
        } else {
            val spec = parseImportSpec()
            if (spec != null) specs.add(spec)
        }
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return GoAstNode.ImportDecl(specs, isGrouped, TextRange.of(start, end))
    }

    private fun parseImportSpec(): GoAstNode.ImportSpec? {
        val start = currentStart()
        var alias: String? = null
        var aliasRange: TextRange? = null
        var isDot = false
        var isBlank = false

        when (peekKind()) {
            GoTokenKind.DOT -> {
                isDot = true
                alias = "."
                aliasRange = currentRange()
                advanceToken()
            }
            GoTokenKind.IDENTIFIER -> {
                alias = internCurrent()
                aliasRange = currentRange()
                isBlank = alias == "_"
                advanceToken()
            }
        }

        val kind = peekKind()
        if (kind != GoTokenKind.STRING_LITERAL && kind != GoTokenKind.RAW_STRING_LITERAL) {
            reportError(currentRange(), "GO_EXPECTED_IMPORT_PATH", "Expected import path string", listOf("string"))
            return null
        }
        cst?.startNode(GoSyntaxKind.IMPORT_SPEC, start)
        val pathRange = currentRange()
        val rawPath = sliceCurrent()
        val path = unquoteGoString(rawPath)
        advanceToken()
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return GoAstNode.ImportSpec(
            alias = alias,
            aliasRange = aliasRange,
            path = path,
            pathRange = pathRange,
            isDotImport = isDot,
            isBlankImport = isBlank,
            range = TextRange.of(start, end)
        )
    }

    private fun parseFuncDecl(): GoAstNode.FuncDecl {
        val start = currentStart()
        cst?.startNode(GoSyntaxKind.FUNC_DECL, start)
        advanceToken() // 'func'

        var receiver: GoAstNode.ParameterDecl? = null
        if (peekKind() == GoTokenKind.LPAREN) {
            cst?.startNode(GoSyntaxKind.RECEIVER, currentStart())
            val recvList = parseParamList(allowUnnamed = true)
            receiver = recvList.firstOrNull()
            cst?.finishNode(prevEnd().coerceAtLeast(start))
        }

        val nameRange: TextRange
        val name: String
        if (peekKind() == GoTokenKind.IDENTIFIER) {
            nameRange = currentRange()
            name = internCurrent()
            advanceToken()
        } else {
            nameRange = TextRange.of(currentStart(), currentStart())
            name = "<anonymous>"
            reportError(currentRange(), "GO_EXPECTED_FUNC_NAME", "Expected function name", listOf("identifier"))
        }

        val typeParams = if (peekKind() == GoTokenKind.LBRACK) parseTypeParamList() else emptyList()
        val params = if (peekKind() == GoTokenKind.LPAREN) parseParamList(allowUnnamed = true) else emptyList()
        val results = parseResultList()
        val body = if (peekKind() == GoTokenKind.LBRACE) parseBlockStmt() else null

        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return GoAstNode.FuncDecl(
            name = name,
            nameRange = nameRange,
            receiver = receiver,
            typeParams = typeParams,
            params = params,
            results = results,
            body = body,
            range = TextRange.of(start, end)
        )
    }

    private fun parseTypeParamList(): List<GoAstNode.TypeParam> {
        val start = currentStart()
        cst?.startNode(GoSyntaxKind.TYPE_PARAM_LIST, start)
        advanceToken() // '['
        val list = ArrayList<GoAstNode.TypeParam>()
        while (!isEof() && peekKind() != GoTokenKind.RBRACK && !haltOnError) {
            checkBudget()
            val pStart = currentStart()
            cst?.startNode(GoSyntaxKind.TYPE_PARAM, pStart)
            val names = ArrayList<Pair<String, TextRange>>()
            while (peekKind() == GoTokenKind.IDENTIFIER) {
                names.add(internCurrent() to currentRange())
                advanceToken()
                if (peekKind() == GoTokenKind.COMMA) {
                    // Check if comma separates names in `T, U comparable` or separates different params `T any, U comparable`
                    val nextK = peekKind(1)
                    if (nextK == GoTokenKind.IDENTIFIER && (peekKind(2) == GoTokenKind.COMMA || isTypeStart(peekKind(2)))) {
                        advanceToken()
                    } else {
                        break
                    }
                } else {
                    break
                }
            }
            val constraint = if (peekKind() != GoTokenKind.COMMA && peekKind() != GoTokenKind.RBRACK) {
                parseTypeRef()
            } else {
                null
            }
            val pEnd = prevEnd().coerceAtLeast(pStart)
            cst?.finishNode(pEnd)
            for ((n, nr) in names) {
                list.add(GoAstNode.TypeParam(n, nr, constraint, TextRange.of(pStart, pEnd)))
            }
            if (peekKind() == GoTokenKind.COMMA) {
                advanceToken()
            } else if (peekKind() != GoTokenKind.RBRACK) {
                reportError(currentRange(), "GO_EXPECTED_RBRACK", "Expected ']' in type parameter list", listOf("]", ","))
                if (!options.errorRecovery) { haltOnError = true; break }
                synchronizeUntil(GoTokenKind.RBRACK, GoTokenKind.COMMA)
                if (peekKind() == GoTokenKind.COMMA) advanceToken()
            }
        }
        expectKind(GoTokenKind.RBRACK, "GO_EXPECTED_RBRACK", "Expected ']' after type parameters", "]")
        cst?.finishNode(prevEnd().coerceAtLeast(start))
        return list
    }

    private fun parseParamList(allowUnnamed: Boolean): List<GoAstNode.ParameterDecl> {
        val start = currentStart()
        cst?.startNode(GoSyntaxKind.PARAM_LIST, start)
        advanceToken() // '('
        val params = ArrayList<GoAstNode.ParameterDecl>()

        while (!isEof() && peekKind() != GoTokenKind.RPAREN && !haltOnError) {
            checkBudget()
            val pStart = currentStart()
            cst?.startNode(GoSyntaxKind.PARAM_DECL, pStart)
            val param = parseSingleParamGroup(allowUnnamed)
            cst?.finishNode(prevEnd().coerceAtLeast(pStart))
            params.add(param)
            if (peekKind() == GoTokenKind.COMMA) {
                advanceToken()
            } else {
                break
            }
        }
        expectKind(GoTokenKind.RPAREN, "GO_EXPECTED_RPAREN", "Expected ')' after parameter list", ")")
        cst?.finishNode(prevEnd().coerceAtLeast(start))
        return params
    }

    private fun parseSingleParamGroup(allowUnnamed: Boolean): GoAstNode.ParameterDecl {
        val start = currentStart()
        // Could be: `a, b int`, `a ...string`, `int`, `*Receiver`, `<-chan int`, `func(...)`
        val names = ArrayList<String>()
        val nameRanges = ArrayList<TextRange>()
        var isVariadic = false
        var typeRef: GoAstNode.TypeRefNode? = null

        if (peekKind() == GoTokenKind.IDENTIFIER) {
            val k1 = peekKind(1)
            when {
                // `a int`, `a ...int`, `a *int`, `a []int`, `a map[...]`, `a <-chan`, `a chan`, `a func`, `a struct`, `a interface`, `a (int)`
                k1 == GoTokenKind.ELLIPSIS || (k1 != GoTokenKind.DOT && k1 != GoTokenKind.LBRACK && k1 != GoTokenKind.COMMA && k1 != GoTokenKind.RPAREN && isTypeStart(k1)) -> {
                    names.add(internCurrent())
                    nameRanges.add(currentRange())
                    advanceToken()
                }
                k1 == GoTokenKind.COMMA -> {
                    // Could be `a, b int` OR unnamed `(int, string)`!
                    // Look ahead across `ident, ident, ...` to see if a type immediately follows before `)` or `...`
                    if (allowUnnamed && looksLikeUnnamedParamList()) {
                        typeRef = parseTypeRef()
                    } else {
                        while (peekKind() == GoTokenKind.IDENTIFIER) {
                            names.add(internCurrent())
                            nameRanges.add(currentRange())
                            advanceToken()
                            if (peekKind() == GoTokenKind.COMMA) advanceToken() else break
                        }
                    }
                }
                else -> {
                    // Unnamed single identifier type e.g. `(error)` or `(string)`
                    typeRef = parseTypeRef()
                }
            }
        }

        if (typeRef == null) {
            if (peekKind() == GoTokenKind.ELLIPSIS) {
                isVariadic = true
                advanceToken()
            }
            if (isTypeStart(peekKind())) {
                typeRef = parseTypeRef()
            }
        }
        val end = prevEnd().coerceAtLeast(start)
        return GoAstNode.ParameterDecl(names, nameRanges, typeRef, isVariadic, TextRange.of(start, end))
    }

    private fun looksLikeUnnamedParamList(): Boolean {
        // Scan forward while `IDENTIFIER ,` and check what follows the last identifier before `)`
        var offset = 0
        while (peekKind(offset) == GoTokenKind.IDENTIFIER) {
            val after = peekKind(offset + 1)
            if (after == GoTokenKind.COMMA) {
                offset += 2
                continue
            }
            if (after == GoTokenKind.RPAREN) {
                return true
            }
            return false
        }
        return false
    }

    private fun parseResultList(): List<GoAstNode.ParameterDecl> {
        if (peekKind() == GoTokenKind.LPAREN) {
            return parseParamList(allowUnnamed = true)
        }
        if (!isAtStatementEnd() && peekKind() != GoTokenKind.LBRACE && isTypeStart(peekKind())) {
            val t = parseTypeRef()
            return listOf(GoAstNode.ParameterDecl(emptyList(), emptyList(), t, false, t.range))
        }
        return emptyList()
    }

    private fun parseTypeDecl(): GoAstNode.TypeDecl {
        val start = currentStart()
        cst?.startNode(GoSyntaxKind.TYPE_DECL, start)
        advanceToken() // 'type'
        val specs = ArrayList<GoAstNode.TypeSpec>()
        val isGrouped = peekKind() == GoTokenKind.LPAREN
        if (isGrouped) {
            advanceToken() // '('
            while (!isEof() && peekKind() != GoTokenKind.RPAREN && !haltOnError) {
                checkBudget()
                if (peekKind() == GoTokenKind.SEMI) {
                    advanceToken()
                    continue
                }
                specs.add(parseTypeSpec())
                if (peekKind() == GoTokenKind.SEMI) advanceToken()
            }
            expectKind(GoTokenKind.RPAREN, "GO_EXPECTED_RPAREN", "Expected ')' to close type group", ")")
        } else {
            specs.add(parseTypeSpec())
        }
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return GoAstNode.TypeDecl(specs, isGrouped, TextRange.of(start, end))
    }

    private fun parseTypeSpec(): GoAstNode.TypeSpec {
        val start = currentStart()
        cst?.startNode(GoSyntaxKind.TYPE_SPEC, start)
        val nameRange: TextRange
        val name: String
        if (peekKind() == GoTokenKind.IDENTIFIER) {
            nameRange = currentRange()
            name = internCurrent()
            advanceToken()
        } else {
            nameRange = TextRange.of(currentStart(), currentStart())
            name = "<missing>"
            reportError(currentRange(), "GO_EXPECTED_TYPE_NAME", "Expected type name", listOf("identifier"))
        }
        val typeParams = if (peekKind() == GoTokenKind.LBRACK) parseTypeParamList() else emptyList()
        val isAlias = peekKind() == GoTokenKind.ASSIGN
        if (isAlias) advanceToken()
        val typeRef = parseTypeRef()
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return GoAstNode.TypeSpec(name, nameRange, typeParams, isAlias, typeRef, range = TextRange.of(start, end))
    }

    private fun parseVarOrConstDecl(isConst: Boolean): GoAstNode.VarOrConstDecl {
        val start = currentStart()
        cst?.startNode(if (isConst) GoSyntaxKind.CONST_DECL else GoSyntaxKind.VAR_DECL, start)
        advanceToken() // 'var' or 'const'
        val specs = ArrayList<GoAstNode.ValueSpec>()
        val isGrouped = peekKind() == GoTokenKind.LPAREN
        if (isGrouped) {
            advanceToken()
            while (!isEof() && peekKind() != GoTokenKind.RPAREN && !haltOnError) {
                checkBudget()
                if (peekKind() == GoTokenKind.SEMI) {
                    advanceToken()
                    continue
                }
                specs.add(parseValueSpec(isConst))
                if (peekKind() == GoTokenKind.SEMI) advanceToken()
            }
            expectKind(GoTokenKind.RPAREN, "GO_EXPECTED_RPAREN", "Expected ')' to close declaration group", ")")
        } else {
            specs.add(parseValueSpec(isConst))
        }
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return GoAstNode.VarOrConstDecl(isConst, isGrouped, specs, TextRange.of(start, end))
    }

    private fun parseValueSpec(isConst: Boolean): GoAstNode.ValueSpec {
        val start = currentStart()
        cst?.startNode(GoSyntaxKind.VALUE_SPEC, start)
        val names = ArrayList<String>()
        val nameRanges = ArrayList<TextRange>()
        while (peekKind() == GoTokenKind.IDENTIFIER) {
            names.add(internCurrent())
            nameRanges.add(currentRange())
            advanceToken()
            if (peekKind() == GoTokenKind.COMMA) advanceToken() else break
        }
        val typeRef = if (peekKind() != GoTokenKind.ASSIGN && !isAtStatementEnd() && isTypeStart(peekKind())) {
            parseTypeRef()
        } else {
            null
        }
        val values = ArrayList<GoAstNode.ExprNode>()
        if (peekKind() == GoTokenKind.ASSIGN) {
            advanceToken()
            values.addAll(parseExprList())
        }
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return GoAstNode.ValueSpec(names, nameRanges, typeRef, values, isConst, TextRange.of(start, end))
    }

    private fun parseTypeRef(): GoAstNode.TypeRefNode {
        val first = parseSingleTypeRef()
        if (peekKind() != GoTokenKind.PIPE) return first
        val terms = ArrayList<GoAstNode.TypeRefNode>()
        terms.add(first)
        while (peekKind() == GoTokenKind.PIPE) {
            advanceToken()
            terms.add(parseSingleTypeRef())
        }
        return GoAstNode.UnionTypeNode(terms, isTilde = false, range = first.range.merge(terms.last().range))
    }

    private fun parseSingleTypeRef(): GoAstNode.TypeRefNode {
        val start = currentStart()
        cst?.startNode(GoSyntaxKind.TYPE_EXPR, start)
        val node: GoAstNode.TypeRefNode = when (peekKind()) {
            GoTokenKind.TILDE -> {
                advanceToken()
                val inner = parseSingleTypeRef()
                GoAstNode.UnionTypeNode(listOf(inner), isTilde = true, range = TextRange.of(start, inner.range.end))
            }
            GoTokenKind.STAR -> {
                advanceToken()
                val elem = parseSingleTypeRef()
                GoAstNode.PointerTypeNode(elem, TextRange.of(start, elem.range.end))
            }
            GoTokenKind.LBRACK -> {
                advanceToken() // '['
                if (peekKind() == GoTokenKind.RBRACK) {
                    advanceToken()
                    val elem = parseSingleTypeRef()
                    GoAstNode.SliceTypeNode(elem, TextRange.of(start, elem.range.end))
                } else {
                    val lenExpr = if (peekKind() == GoTokenKind.ELLIPSIS) {
                        val r = currentRange()
                        advanceToken()
                        GoAstNode.LiteralExpr("...", GoTokenKind.ELLIPSIS, r)
                    } else {
                        parseExpr()
                    }
                    expectKind(GoTokenKind.RBRACK, "GO_EXPECTED_RBRACK", "Expected ']' in array type", "]")
                    val elem = parseSingleTypeRef()
                    GoAstNode.ArrayTypeNode(lenExpr, elem, TextRange.of(start, elem.range.end))
                }
            }
            GoTokenKind.KW_MAP -> {
                advanceToken()
                expectKind(GoTokenKind.LBRACK, "GO_EXPECTED_LBRACK", "Expected '[' after 'map'", "[")
                val keyType = parseTypeRef()
                expectKind(GoTokenKind.RBRACK, "GO_EXPECTED_RBRACK", "Expected ']' after map key type", "]")
                val valType = parseSingleTypeRef()
                GoAstNode.MapTypeNode(keyType, valType, TextRange.of(start, valType.range.end))
            }
            GoTokenKind.KW_CHAN -> {
                advanceToken()
                val dir = if (peekKind() == GoTokenKind.ARROW) {
                    advanceToken()
                    "send"
                } else {
                    "both"
                }
                val elem = parseSingleTypeRef()
                GoAstNode.ChanTypeNode(dir, elem, TextRange.of(start, elem.range.end))
            }
            GoTokenKind.ARROW -> {
                advanceToken() // '<-'
                expectKind(GoTokenKind.KW_CHAN, "GO_EXPECTED_CHAN", "Expected 'chan' after '<-'", "chan")
                val elem = parseSingleTypeRef()
                GoAstNode.ChanTypeNode("recv", elem, TextRange.of(start, elem.range.end))
            }
            GoTokenKind.KW_FUNC -> {
                advanceToken()
                val params = if (peekKind() == GoTokenKind.LPAREN) parseParamList(allowUnnamed = true) else emptyList()
                val results = parseResultList()
                GoAstNode.FuncTypeNode(params, results, TextRange.of(start, prevEnd().coerceAtLeast(start)))
            }
            GoTokenKind.KW_STRUCT -> parseStructType()
            GoTokenKind.KW_INTERFACE -> parseInterfaceType()
            GoTokenKind.LPAREN -> {
                advanceToken()
                val inner = parseTypeRef()
                expectKind(GoTokenKind.RPAREN, "GO_EXPECTED_RPAREN", "Expected ')' in parenthesized type", ")")
                inner
            }
            GoTokenKind.IDENTIFIER -> {
                var qual: String? = null
                var name = internCurrent()
                advanceToken()
                if (peekKind() == GoTokenKind.DOT && peekKind(1) == GoTokenKind.IDENTIFIER) {
                    qual = name
                    advanceToken() // '.'
                    name = internCurrent()
                    advanceToken()
                }
                val typeArgs = ArrayList<GoAstNode.TypeRefNode>()
                if (peekKind() == GoTokenKind.LBRACK) {
                    advanceToken()
                    while (!isEof() && peekKind() != GoTokenKind.RBRACK && !haltOnError) {
                        checkBudget()
                        typeArgs.add(parseTypeRef())
                        if (peekKind() == GoTokenKind.COMMA) advanceToken() else break
                    }
                    expectKind(GoTokenKind.RBRACK, "GO_EXPECTED_RBRACK", "Expected ']' after type arguments", "]")
                }
                GoAstNode.NamedTypeNode(qual, name, typeArgs, TextRange.of(start, prevEnd().coerceAtLeast(start)))
            }
            else -> {
                reportError(currentRange(), "GO_EXPECTED_TYPE", "Expected Go type", listOf("type"))
                if (options.errorRecovery && !isEof() && peekKind() != GoTokenKind.RBRACE && peekKind() != GoTokenKind.RPAREN) {
                    advanceToken()
                }
                GoAstNode.NamedTypeNode(null, "<invalid>", emptyList(), TextRange.of(start, prevEnd().coerceAtLeast(start)))
            }
        }
        cst?.finishNode(prevEnd().coerceAtLeast(start))
        return node
    }

    private fun parseStructType(): GoAstNode.StructTypeNode {
        val start = currentStart()
        cst?.startNode(GoSyntaxKind.STRUCT_TYPE, start)
        advanceToken() // 'struct'
        expectKind(GoTokenKind.LBRACE, "GO_EXPECTED_LBRACE", "Expected '{' in struct type", "{")
        val fields = ArrayList<GoAstNode.FieldDecl>()
        while (!isEof() && peekKind() != GoTokenKind.RBRACE && !haltOnError) {
            checkBudget()
            if (peekKind() == GoTokenKind.SEMI) {
                advanceToken()
                continue
            }
            val fStart = currentStart()
            cst?.startNode(GoSyntaxKind.FIELD_DECL, fStart)
            val names = ArrayList<String>()
            val nameRanges = ArrayList<TextRange>()
            var typeRef: GoAstNode.TypeRefNode? = null
            var isEmbedded = false

            if (peekKind() == GoTokenKind.STAR) {
                isEmbedded = true
                typeRef = parseTypeRef()
            } else if (peekKind() == GoTokenKind.IDENTIFIER) {
                val k1 = peekKind(1)
                if (k1 == GoTokenKind.DOT || k1 == GoTokenKind.LBRACK ||
                    k1 == GoTokenKind.STRING_LITERAL || k1 == GoTokenKind.RAW_STRING_LITERAL ||
                    k1 == GoTokenKind.SEMI || k1 == GoTokenKind.RBRACE || isFollowedByNewlineAt(tokenIdx)
                ) {
                    isEmbedded = true
                    typeRef = parseTypeRef()
                } else {
                    while (peekKind() == GoTokenKind.IDENTIFIER) {
                        names.add(internCurrent())
                        nameRanges.add(currentRange())
                        advanceToken()
                        if (peekKind() == GoTokenKind.COMMA) advanceToken() else break
                    }
                    typeRef = parseTypeRef()
                }
            } else {
                reportError(currentRange(), "GO_EXPECTED_FIELD", "Expected struct field", listOf("identifier"))
                if (!options.errorRecovery) { haltOnError = true; cst?.finishNode(prevEnd().coerceAtLeast(fStart)); break }
                synchronizeUntil(GoTokenKind.SEMI, GoTokenKind.RBRACE)
            }

            var tag: String? = null
            var tagRange: TextRange? = null
            if (peekKind() == GoTokenKind.RAW_STRING_LITERAL || peekKind() == GoTokenKind.STRING_LITERAL) {
                tagRange = currentRange()
                tag = unquoteGoString(sliceCurrent())
                advanceToken()
            }
            val fEnd = prevEnd().coerceAtLeast(fStart)
            cst?.finishNode(fEnd)
            fields.add(GoAstNode.FieldDecl(names, nameRanges, typeRef, tag, tagRange, isEmbedded, TextRange.of(fStart, fEnd)))
            if (peekKind() == GoTokenKind.SEMI) advanceToken()
        }
        expectKind(GoTokenKind.RBRACE, "GO_EXPECTED_RBRACE", "Expected '}' to close struct", "}")
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return GoAstNode.StructTypeNode(fields, TextRange.of(start, end))
    }

    private fun parseInterfaceType(): GoAstNode.InterfaceTypeNode {
        val start = currentStart()
        cst?.startNode(GoSyntaxKind.INTERFACE_TYPE, start)
        advanceToken() // 'interface'
        expectKind(GoTokenKind.LBRACE, "GO_EXPECTED_LBRACE", "Expected '{' in interface type", "{")
        val members = ArrayList<GoAstNode.MethodSpec>()
        while (!isEof() && peekKind() != GoTokenKind.RBRACE && !haltOnError) {
            checkBudget()
            if (peekKind() == GoTokenKind.SEMI) {
                advanceToken()
                continue
            }
            val mStart = currentStart()
            cst?.startNode(GoSyntaxKind.METHOD_SPEC, mStart)
            if (peekKind() == GoTokenKind.IDENTIFIER &&
                (peekKind(1) == GoTokenKind.LPAREN || peekKind(1) == GoTokenKind.LBRACK && looksLikeMethodSig())
            ) {
                val mName = internCurrent()
                val mRange = currentRange()
                advanceToken()
                val params = if (peekKind() == GoTokenKind.LPAREN) parseParamList(allowUnnamed = true) else emptyList()
                val results = parseResultList()
                val mEnd = prevEnd().coerceAtLeast(mStart)
                cst?.finishNode(mEnd)
                members.add(GoAstNode.MethodSpec(mName, mRange, params, results, null, TextRange.of(mStart, mEnd)))
            } else {
                val embedded = parseTypeRef()
                val mEnd = prevEnd().coerceAtLeast(mStart)
                cst?.finishNode(mEnd)
                members.add(GoAstNode.MethodSpec(null, null, emptyList(), emptyList(), embedded, TextRange.of(mStart, mEnd)))
            }
            if (peekKind() == GoTokenKind.SEMI) advanceToken()
        }
        expectKind(GoTokenKind.RBRACE, "GO_EXPECTED_RBRACE", "Expected '}' to close interface", "}")
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return GoAstNode.InterfaceTypeNode(members, TextRange.of(start, end))
    }

    private fun looksLikeMethodSig(): Boolean {
        // Basic heuristic: only treat `ident(` as method; `ident[T]` in interface is generic embedded type
        return peekKind(1) == GoTokenKind.LPAREN
    }

    private fun parseBlockStmt(): GoAstNode.BlockStmt {
        val start = currentStart()
        cst?.startNode(GoSyntaxKind.BLOCK, start)
        expectKind(GoTokenKind.LBRACE, "GO_EXPECTED_LBRACE", "Expected '{'", "{")
        val stmts = ArrayList<GoAstNode.StmtNode>()
        while (!isEof() && peekKind() != GoTokenKind.RBRACE && !haltOnError) {
            checkBudget()
            if (peekKind() == GoTokenKind.SEMI) {
                advanceToken()
                continue
            }
            stmts.add(parseStmt())
            consumeStatementTerminator()
        }
        expectKind(GoTokenKind.RBRACE, "GO_EXPECTED_RBRACE", "Expected '}'", "}")
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return GoAstNode.BlockStmt(stmts, TextRange.of(start, end))
    }

    private fun parseStmt(): GoAstNode.StmtNode {
        val start = currentStart()
        cst?.startNode(GoSyntaxKind.STATEMENT, start)
        val stmt: GoAstNode.StmtNode = when (peekKind()) {
            GoTokenKind.LBRACE -> parseBlockStmt()
            GoTokenKind.KW_VAR -> {
                val d = parseVarOrConstDecl(false)
                GoAstNode.DeclStmt(d, d.range)
            }
            GoTokenKind.KW_CONST -> {
                val d = parseVarOrConstDecl(true)
                GoAstNode.DeclStmt(d, d.range)
            }
            GoTokenKind.KW_TYPE -> {
                val d = parseTypeDecl()
                GoAstNode.DeclStmt(d, d.range)
            }
            GoTokenKind.KW_IF -> parseIfStmt()
            GoTokenKind.KW_FOR -> parseForStmt()
            GoTokenKind.KW_SWITCH -> parseSwitchStmt()
            GoTokenKind.KW_SELECT -> parseSelectStmt()
            GoTokenKind.KW_GO -> {
                advanceToken()
                val expr = parseExpr()
                GoAstNode.GoStmt(expr, TextRange.of(start, prevEnd().coerceAtLeast(start)))
            }
            GoTokenKind.KW_DEFER -> {
                advanceToken()
                val expr = parseExpr()
                GoAstNode.DeferStmt(expr, TextRange.of(start, prevEnd().coerceAtLeast(start)))
            }
            GoTokenKind.KW_RETURN -> {
                advanceToken()
                val results = if (!isAtStatementEnd() && peekKind() != GoTokenKind.RBRACE) parseExprList() else emptyList()
                GoAstNode.ReturnStmt(results, TextRange.of(start, prevEnd().coerceAtLeast(start)))
            }
            GoTokenKind.KW_BREAK, GoTokenKind.KW_CONTINUE, GoTokenKind.KW_GOTO, GoTokenKind.KW_FALLTHROUGH -> {
                val kw = sliceCurrent()
                advanceToken()
                val label = if (!isAtStatementEnd() && peekKind() == GoTokenKind.IDENTIFIER) {
                    val l = internCurrent()
                    advanceToken()
                    l
                } else {
                    null
                }
                GoAstNode.BranchStmt(kw, label, TextRange.of(start, prevEnd().coerceAtLeast(start)))
            }
            else -> parseSimpleStmt(allowLabel = true)
        }
        cst?.finishNode(prevEnd().coerceAtLeast(start))
        return stmt
    }

    private fun parseIfStmt(): GoAstNode.IfStmt {
        val start = currentStart()
        advanceToken() // 'if'
        var init: GoAstNode.StmtNode? = null
        var cond: GoAstNode.ExprNode? = null
        val first = parseSimpleStmt(allowLabel = false, stopAtBrace = true)
        if (peekKind() == GoTokenKind.SEMI) {
            advanceToken()
            init = first
            if (peekKind() != GoTokenKind.LBRACE) {
                cond = parseExpr(stopAtBrace = true)
            }
        } else if (first is GoAstNode.ExprStmt) {
            cond = first.expr
        } else {
            init = first
        }
        val thenBranch = parseBlockStmt()
        val elseBranch = if (peekKind() == GoTokenKind.KW_ELSE) {
            advanceToken()
            if (peekKind() == GoTokenKind.KW_IF) parseIfStmt() else parseBlockStmt()
        } else {
            null
        }
        return GoAstNode.IfStmt(init, cond, thenBranch, elseBranch, TextRange.of(start, prevEnd().coerceAtLeast(start)))
    }

    private fun parseForStmt(): GoAstNode.ForStmt {
        val start = currentStart()
        advanceToken() // 'for'
        if (peekKind() == GoTokenKind.LBRACE) {
            val body = parseBlockStmt()
            return GoAstNode.ForStmt("infinite", null, null, null, null, body, TextRange.of(start, body.range.end))
        }
        if (peekKind() == GoTokenKind.KW_RANGE) {
            advanceToken()
            val rangeExpr = parseExpr(stopAtBrace = true)
            val body = parseBlockStmt()
            return GoAstNode.ForStmt("range", null, null, null, rangeExpr, body, TextRange.of(start, body.range.end))
        }

        var init: GoAstNode.StmtNode? = null
        var cond: GoAstNode.ExprNode? = null
        var post: GoAstNode.StmtNode? = null
        var rangeExpr: GoAstNode.ExprNode? = null
        var headerKind = "cond"

        if (peekKind() != GoTokenKind.SEMI) {
            val first = parseSimpleStmt(allowLabel = false, stopAtBrace = true, allowRange = true)
            if (peekKind() == GoTokenKind.KW_RANGE) {
                headerKind = "range"
                init = first
                advanceToken()
                rangeExpr = parseExpr(stopAtBrace = true)
            } else if (peekKind() == GoTokenKind.SEMI) {
                headerKind = "clause"
                init = first
            } else if (first is GoAstNode.ExprStmt) {
                cond = first.expr
            } else {
                init = first
            }
        } else {
            headerKind = "clause"
        }

        if (headerKind == "clause") {
            expectKind(GoTokenKind.SEMI, "GO_EXPECTED_SEMI", "Expected ';' in for clause", ";")
            if (peekKind() != GoTokenKind.SEMI && peekKind() != GoTokenKind.LBRACE) {
                cond = parseExpr(stopAtBrace = true)
            }
            expectKind(GoTokenKind.SEMI, "GO_EXPECTED_SEMI", "Expected ';' after for condition", ";")
            if (peekKind() != GoTokenKind.LBRACE) {
                post = parseSimpleStmt(allowLabel = false, stopAtBrace = true)
            }
        }

        val body = parseBlockStmt()
        return GoAstNode.ForStmt(headerKind, init, cond, post, rangeExpr, body, TextRange.of(start, body.range.end))
    }

    private fun parseSwitchStmt(): GoAstNode.SwitchStmt {
        val start = currentStart()
        advanceToken() // 'switch'
        var init: GoAstNode.StmtNode? = null
        var tag: GoAstNode.ExprNode? = null
        var isTypeSwitch = false

        if (peekKind() != GoTokenKind.LBRACE) {
            val first = if (peekKind() != GoTokenKind.SEMI) parseSimpleStmt(allowLabel = false, stopAtBrace = true) else null
            if (peekKind() == GoTokenKind.SEMI) {
                advanceToken()
                init = first
                if (peekKind() != GoTokenKind.LBRACE) {
                    tag = parseExpr(stopAtBrace = true)
                }
            } else if (first is GoAstNode.ExprStmt) {
                tag = first.expr
            } else {
                init = first
            }
        }
        if (tag is GoAstNode.TypeAssertExpr && tag.assertedType == null) isTypeSwitch = true
        if (init is GoAstNode.AssignStmt && init.rhs.firstOrNull().let { it is GoAstNode.TypeAssertExpr && it.assertedType == null }) {
            isTypeSwitch = true
        }

        expectKind(GoTokenKind.LBRACE, "GO_EXPECTED_LBRACE", "Expected '{' in switch statement", "{")
        val cases = ArrayList<GoAstNode.CaseClause>()
        while (!isEof() && peekKind() != GoTokenKind.RBRACE && !haltOnError) {
            checkBudget()
            val cStart = currentStart()
            val isDefault = peekKind() == GoTokenKind.KW_DEFAULT
            if (isDefault || peekKind() == GoTokenKind.KW_CASE) {
                advanceToken()
                val exprs = if (!isDefault) parseExprList(stopAtColon = true) else emptyList()
                expectKind(GoTokenKind.COLON, "GO_EXPECTED_COLON", "Expected ':' after case", ":")
                val body = ArrayList<GoAstNode.StmtNode>()
                while (!isEof() && peekKind() != GoTokenKind.KW_CASE && peekKind() != GoTokenKind.KW_DEFAULT && peekKind() != GoTokenKind.RBRACE) {
                    checkBudget()
                    if (peekKind() == GoTokenKind.SEMI) { advanceToken(); continue }
                    body.add(parseStmt())
                    consumeStatementTerminator()
                }
                cases.add(GoAstNode.CaseClause(isDefault, exprs, null, body, TextRange.of(cStart, prevEnd().coerceAtLeast(cStart))))
            } else {
                reportError(currentRange(), "GO_EXPECTED_CASE", "Expected 'case' or 'default'", listOf("case", "default"))
                if (!options.errorRecovery) { haltOnError = true; break }
                advanceToken()
            }
        }
        expectKind(GoTokenKind.RBRACE, "GO_EXPECTED_RBRACE", "Expected '}' to close switch", "}")
        return GoAstNode.SwitchStmt(isTypeSwitch, init, tag, cases, TextRange.of(start, prevEnd().coerceAtLeast(start)))
    }

    private fun parseSelectStmt(): GoAstNode.SelectStmt {
        val start = currentStart()
        advanceToken() // 'select'
        expectKind(GoTokenKind.LBRACE, "GO_EXPECTED_LBRACE", "Expected '{' in select statement", "{")
        val cases = ArrayList<GoAstNode.CaseClause>()
        while (!isEof() && peekKind() != GoTokenKind.RBRACE && !haltOnError) {
            checkBudget()
            val cStart = currentStart()
            val isDefault = peekKind() == GoTokenKind.KW_DEFAULT
            if (isDefault || peekKind() == GoTokenKind.KW_CASE) {
                advanceToken()
                val commStmt = if (!isDefault) parseSimpleStmt(allowLabel = false, stopAtColon = true) else null
                expectKind(GoTokenKind.COLON, "GO_EXPECTED_COLON", "Expected ':' after select case", ":")
                val body = ArrayList<GoAstNode.StmtNode>()
                while (!isEof() && peekKind() != GoTokenKind.KW_CASE && peekKind() != GoTokenKind.KW_DEFAULT && peekKind() != GoTokenKind.RBRACE) {
                    checkBudget()
                    if (peekKind() == GoTokenKind.SEMI) { advanceToken(); continue }
                    body.add(parseStmt())
                    consumeStatementTerminator()
                }
                cases.add(GoAstNode.CaseClause(isDefault, emptyList(), commStmt, body, TextRange.of(cStart, prevEnd().coerceAtLeast(cStart))))
            } else {
                reportError(currentRange(), "GO_EXPECTED_CASE", "Expected 'case' or 'default' in select", listOf("case", "default"))
                if (!options.errorRecovery) { haltOnError = true; break }
                advanceToken()
            }
        }
        expectKind(GoTokenKind.RBRACE, "GO_EXPECTED_RBRACE", "Expected '}' to close select", "}")
        return GoAstNode.SelectStmt(cases, TextRange.of(start, prevEnd().coerceAtLeast(start)))
    }

    private fun parseSimpleStmt(
        allowLabel: Boolean,
        stopAtBrace: Boolean = false,
        stopAtColon: Boolean = false,
        allowRange: Boolean = false
    ): GoAstNode.StmtNode {
        val start = currentStart()
        val lhs = parseExprList(stopAtBrace = stopAtBrace, stopAtColon = stopAtColon)
        val first = lhs.firstOrNull()
        if (allowLabel && lhs.size == 1 && first is GoAstNode.IdentExpr && peekKind() == GoTokenKind.COLON) {
            advanceToken() // ':'
            val labeled = if (!isAtStatementEnd() && peekKind() != GoTokenKind.RBRACE) parseStmt() else null
            return GoAstNode.LabelStmt(first.name, labeled, TextRange.of(start, prevEnd().coerceAtLeast(start)))
        }
        val opKind = peekKind()
        if (opKind == GoTokenKind.ARROW && lhs.size == 1) {
            advanceToken()
            val value = parseExpr(stopAtBrace = stopAtBrace, stopAtColon = stopAtColon)
            return GoAstNode.SendStmt(lhs[0], value, TextRange.of(start, prevEnd().coerceAtLeast(start)))
        }
        if ((opKind == GoTokenKind.INC || opKind == GoTokenKind.DEC) && lhs.size == 1) {
            val op = sliceCurrent()
            advanceToken()
            return GoAstNode.IncDecStmt(lhs[0], op, TextRange.of(start, prevEnd().coerceAtLeast(start)))
        }
        if (isAssignOperator(opKind)) {
            val op = sliceCurrent()
            advanceToken()
            if (allowRange && peekKind() == GoTokenKind.KW_RANGE) {
                return GoAstNode.AssignStmt(op, lhs, emptyList(), TextRange.of(start, prevEnd().coerceAtLeast(start)))
            }
            val rhs = parseExprList(stopAtBrace = stopAtBrace, stopAtColon = stopAtColon)
            return GoAstNode.AssignStmt(op, lhs, rhs, TextRange.of(start, prevEnd().coerceAtLeast(start)))
        }
        val expr = first ?: GoAstNode.ErrorNode("Empty expression", TextRange.of(start, start))
        return GoAstNode.ExprStmt(expr as GoAstNode.ExprNode, TextRange.of(start, prevEnd().coerceAtLeast(start)))
    }

    private fun parseExprList(
        stopAtBrace: Boolean = false,
        stopAtColon: Boolean = false
    ): List<GoAstNode.ExprNode> {
        val list = ArrayList<GoAstNode.ExprNode>()
        list.add(parseExpr(stopAtBrace = stopAtBrace, stopAtColon = stopAtColon))
        while (peekKind() == GoTokenKind.COMMA) {
            if (peekKind(1) == GoTokenKind.RPAREN || peekKind(1) == GoTokenKind.RBRACK || peekKind(1) == GoTokenKind.RBRACE) break
            advanceToken()
            list.add(parseExpr(stopAtBrace = stopAtBrace, stopAtColon = stopAtColon))
        }
        return list
    }

    private fun parseExpr(
        minBp: Int = 0,
        stopAtBrace: Boolean = false,
        stopAtColon: Boolean = false
    ): GoAstNode.ExprNode {
        var left = parseUnaryOrPrimary(stopAtBrace, stopAtColon)
        while (!isEof() && !haltOnError) {
            val opKind = peekKind()
            if (stopAtBrace && opKind == GoTokenKind.LBRACE) break
            if (stopAtColon && opKind == GoTokenKind.COLON) break
            val prec = infixPrecedence(opKind)
            if (prec == PrattPrecedence.NONE) break
            val leftBp = PrattPrecedence.left(prec)
            if (leftBp < minBp) break
            val rightBp = PrattPrecedence.right(prec)
            val op = sliceCurrent()
            advanceToken()
            val right = parseExpr(rightBp, stopAtBrace, stopAtColon)
            left = GoAstNode.BinaryExpr(op, left, right, left.range.merge(right.range))
        }
        return left
    }

    private fun parseUnaryOrPrimary(stopAtBrace: Boolean, stopAtColon: Boolean): GoAstNode.ExprNode {
        val start = currentStart()
        return when (peekKind()) {
            GoTokenKind.PLUS, GoTokenKind.MINUS, GoTokenKind.BANG,
            GoTokenKind.CARET, GoTokenKind.STAR, GoTokenKind.AMP, GoTokenKind.ARROW -> {
                if (peekKind() == GoTokenKind.ARROW && peekKind(1) == GoTokenKind.KW_CHAN) {
                    val typeRef = parseTypeRef()
                    if (peekKind() == GoTokenKind.LPAREN) {
                        advanceToken()
                        val arg = parseExpr()
                        expectKind(GoTokenKind.RPAREN, "GO_EXPECTED_RPAREN", "Expected ')'", ")")
                        return GoAstNode.CallExpr(
                            GoAstNode.IdentExpr("<-chan", typeRef.range),
                            listOf(arg),
                            false,
                            TextRange.of(start, prevEnd().coerceAtLeast(start))
                        )
                    }
                }
                val op = sliceCurrent()
                advanceToken()
                val operand = parseUnaryOrPrimary(stopAtBrace, stopAtColon)
                GoAstNode.UnaryExpr(op, operand, TextRange.of(start, operand.range.end))
            }
            else -> parsePostfix(stopAtBrace, stopAtColon)
        }
    }

    private fun parsePostfix(stopAtBrace: Boolean, stopAtColon: Boolean): GoAstNode.ExprNode {
        var expr = parsePrimary(stopAtBrace)
        while (!isEof() && !haltOnError) {
            when (peekKind()) {
                GoTokenKind.DOT -> {
                    advanceToken()
                    if (peekKind() == GoTokenKind.LPAREN) {
                        advanceToken()
                        val asserted = if (peekKind() == GoTokenKind.KW_TYPE) {
                            advanceToken()
                            null
                        } else {
                            parseTypeRef()
                        }
                        expectKind(GoTokenKind.RPAREN, "GO_EXPECTED_RPAREN", "Expected ')' in type assertion", ")")
                        expr = GoAstNode.TypeAssertExpr(expr, asserted, expr.range.merge(TextRange.of(expr.range.start, prevEnd())))
                    } else if (peekKind() == GoTokenKind.IDENTIFIER) {
                        val field = internCurrent()
                        val end = currentEnd()
                        advanceToken()
                        expr = GoAstNode.SelectorExpr(expr, field, TextRange.of(expr.range.start, end))
                    } else {
                        reportError(currentRange(), "GO_EXPECTED_SELECTOR", "Expected field or method name after '.'", listOf("identifier"))
                        break
                    }
                }
                GoTokenKind.LPAREN -> {
                    advanceToken()
                    val args = ArrayList<GoAstNode.ExprNode>()
                    var hasEllipsis = false
                    while (!isEof() && peekKind() != GoTokenKind.RPAREN && !haltOnError) {
                        checkBudget()
                        args.add(parseExpr())
                        if (peekKind() == GoTokenKind.ELLIPSIS) {
                            hasEllipsis = true
                            advanceToken()
                        }
                        if (peekKind() == GoTokenKind.COMMA) advanceToken() else break
                    }
                    expectKind(GoTokenKind.RPAREN, "GO_EXPECTED_RPAREN", "Expected ')' after call arguments", ")")
                    expr = GoAstNode.CallExpr(expr, args, hasEllipsis, TextRange.of(expr.range.start, prevEnd().coerceAtLeast(expr.range.start)))
                }
                GoTokenKind.LBRACK -> {
                    advanceToken()
                    var low: GoAstNode.ExprNode? = null
                    var high: GoAstNode.ExprNode? = null
                    var max: GoAstNode.ExprNode? = null
                    var isSlice = false
                    if (peekKind() != GoTokenKind.COLON && peekKind() != GoTokenKind.RBRACK) {
                        low = parseExpr()
                    }
                    if (peekKind() == GoTokenKind.COLON) {
                        isSlice = true
                        advanceToken()
                        if (peekKind() != GoTokenKind.COLON && peekKind() != GoTokenKind.RBRACK) {
                            high = parseExpr()
                        }
                        if (peekKind() == GoTokenKind.COLON) {
                            advanceToken()
                            if (peekKind() != GoTokenKind.RBRACK) {
                                max = parseExpr()
                            }
                        }
                    }
                    expectKind(GoTokenKind.RBRACK, "GO_EXPECTED_RBRACK", "Expected ']'", "]")
                    expr = GoAstNode.IndexOrSliceExpr(expr, low, high, max, isSlice, TextRange.of(expr.range.start, prevEnd().coerceAtLeast(expr.range.start)))
                }
                GoTokenKind.LBRACE -> {
                    if (stopAtBrace) break
                    if (expr is GoAstNode.IdentExpr || expr is GoAstNode.SelectorExpr || expr is GoAstNode.IndexOrSliceExpr) {
                        val comp = parseCompositeLitBody(null, expr.range.start)
                        expr = comp
                    } else {
                        break
                    }
                }
                else -> break
            }
        }
        return expr
    }

    private fun parsePrimary(stopAtBrace: Boolean): GoAstNode.ExprNode {
        val start = currentStart()
        return when (peekKind()) {
            GoTokenKind.IDENTIFIER -> {
                val name = internCurrent()
                val r = currentRange()
                advanceToken()
                GoAstNode.IdentExpr(name, r)
            }
            GoTokenKind.INT_LITERAL, GoTokenKind.FLOAT_LITERAL, GoTokenKind.IMAG_LITERAL,
            GoTokenKind.RUNE_LITERAL, GoTokenKind.STRING_LITERAL, GoTokenKind.RAW_STRING_LITERAL -> {
                val raw = sliceCurrent()
                val k = peekKind()
                val r = currentRange()
                advanceToken()
                GoAstNode.LiteralExpr(raw, k, r)
            }
            GoTokenKind.LPAREN -> {
                advanceToken()
                val inner = parseExpr()
                expectKind(GoTokenKind.RPAREN, "GO_EXPECTED_RPAREN", "Expected ')'", ")")
                inner
            }
            GoTokenKind.KW_FUNC -> {
                advanceToken()
                val params = if (peekKind() == GoTokenKind.LPAREN) parseParamList(allowUnnamed = true) else emptyList()
                val results = parseResultList()
                val body = parseBlockStmt()
                GoAstNode.FuncLitExpr(params, results, body, TextRange.of(start, body.range.end))
            }
            GoTokenKind.LBRACK, GoTokenKind.KW_MAP, GoTokenKind.KW_STRUCT -> {
                val typeRef = parseTypeRef()
                if (!stopAtBrace && peekKind() == GoTokenKind.LBRACE) {
                    parseCompositeLitBody(typeRef, start)
                } else {
                    GoAstNode.CompositeLitExpr(typeRef, emptyList(), typeRef.range)
                }
            }
            GoTokenKind.LBRACE -> {
                parseCompositeLitBody(null, start)
            }
            else -> {
                val r = currentRange()
                reportError(r, "GO_EXPECTED_EXPR", "Expected expression", listOf("expression"))
                if (options.errorRecovery && !isEof() && peekKind() != GoTokenKind.RBRACE && peekKind() != GoTokenKind.RPAREN && peekKind() != GoTokenKind.SEMI) {
                    advanceToken()
                }
                GoAstNode.LiteralExpr("<error>", GoTokenKind.INVALID, r)
            }
        }
    }

    private fun parseCompositeLitBody(typeRef: GoAstNode.TypeRefNode?, start: Int): GoAstNode.CompositeLitExpr {
        advanceToken() // '{'
        val elements = ArrayList<GoAstNode.ExprNode>()
        while (!isEof() && peekKind() != GoTokenKind.RBRACE && !haltOnError) {
            checkBudget()
            val elemStart = currentStart()
            val keyOrVal = parseExpr(stopAtColon = true)
            if (peekKind() == GoTokenKind.COLON) {
                advanceToken()
                val value = parseExpr()
                elements.add(GoAstNode.KeyValueExpr(keyOrVal, value, TextRange.of(elemStart, value.range.end)))
            } else {
                elements.add(keyOrVal)
            }
            if (peekKind() == GoTokenKind.COMMA) advanceToken() else break
        }
        expectKind(GoTokenKind.RBRACE, "GO_EXPECTED_RBRACE", "Expected '}' in composite literal", "}")
        return GoAstNode.CompositeLitExpr(typeRef, elements, TextRange.of(start, prevEnd().coerceAtLeast(start)))
    }

    private fun infixPrecedence(kind: Int): Int = when (kind) {
        GoTokenKind.LOR -> PrattPrecedence.leftAssoc(10)
        GoTokenKind.LAND -> PrattPrecedence.leftAssoc(20)
        GoTokenKind.EQ, GoTokenKind.NEQ, GoTokenKind.LT, GoTokenKind.LTE, GoTokenKind.GT, GoTokenKind.GTE -> PrattPrecedence.leftAssoc(30)
        GoTokenKind.PLUS, GoTokenKind.MINUS, GoTokenKind.PIPE, GoTokenKind.CARET -> PrattPrecedence.leftAssoc(40)
        GoTokenKind.STAR, GoTokenKind.SLASH, GoTokenKind.PERCENT, GoTokenKind.SHL, GoTokenKind.SHR, GoTokenKind.AMP, GoTokenKind.AMP_CARET -> PrattPrecedence.leftAssoc(50)
        else -> PrattPrecedence.NONE
    }

    private fun isAssignOperator(kind: Int): Boolean = when (kind) {
        GoTokenKind.ASSIGN, GoTokenKind.DEFINE,
        GoTokenKind.PLUS_ASSIGN, GoTokenKind.MINUS_ASSIGN,
        GoTokenKind.STAR_ASSIGN, GoTokenKind.SLASH_ASSIGN, GoTokenKind.PERCENT_ASSIGN,
        GoTokenKind.AMP_ASSIGN, GoTokenKind.PIPE_ASSIGN, GoTokenKind.CARET_ASSIGN,
        GoTokenKind.SHL_ASSIGN, GoTokenKind.SHR_ASSIGN, GoTokenKind.AMP_CARET_ASSIGN -> true
        else -> false
    }

    private fun isTypeStart(kind: Int): Boolean = when (kind) {
        GoTokenKind.IDENTIFIER, GoTokenKind.STAR, GoTokenKind.LBRACK,
        GoTokenKind.KW_MAP, GoTokenKind.KW_CHAN, GoTokenKind.ARROW,
        GoTokenKind.KW_FUNC, GoTokenKind.KW_STRUCT, GoTokenKind.KW_INTERFACE,
        GoTokenKind.LPAREN, GoTokenKind.TILDE -> true
        else -> false
    }

    private fun consumeStatementTerminator() {
        while (peekKind() == GoTokenKind.SEMI) {
            advanceToken()
        }
    }

    private fun isAtStatementEnd(): Boolean {
        if (isEof()) return true
        val k = peekKind()
        if (k == GoTokenKind.SEMI || k == GoTokenKind.RBRACE) return true
        if (sawNewlineSinceLastSignificant && lastNonCommentIdx >= 0) {
            return GoTokenKind.canEndStatementAsi(tokenKinds[lastNonCommentIdx])
        }
        return false
    }

    private fun isFollowedByNewlineAt(idx: Int): Boolean {
        var next = idx + 1
        while (next < tokenCount) {
            val k = tokenKinds[next]
            if ((tokenFlags[next] and GoTokenKind.FLAG_PRECEDED_BY_NEWLINE) != 0) return true
            if (k != GoTokenKind.LINE_COMMENT && k != GoTokenKind.BLOCK_COMMENT) return false
            next++
        }
        return true
    }

    private fun synchronizeTopLevel() {
        while (!isEof()) {
            when (peekKind()) {
                GoTokenKind.KW_FUNC, GoTokenKind.KW_TYPE, GoTokenKind.KW_VAR,
                GoTokenKind.KW_CONST, GoTokenKind.KW_IMPORT, GoTokenKind.KW_PACKAGE -> return
                GoTokenKind.SEMI -> { advanceToken(); return }
                else -> advanceToken()
            }
        }
    }

    private fun synchronizeUntil(stopA: Int, stopB: Int) {
        while (!isEof()) {
            val k = peekKind()
            if (k == stopA || k == stopB) return
            advanceToken()
        }
    }

    private fun expectKind(expected: Int, code: String, message: String, label: String): Boolean {
        if (peekKind() == expected) {
            advanceToken()
            return true
        }
        reportError(currentRange(), code, message, listOf(label))
        if (!options.errorRecovery) {
            haltOnError = true
        }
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
        var remaining = lookahead
        while (idx < tokenCount) {
            val k = tokenKinds[idx]
            if (k != GoTokenKind.LINE_COMMENT && k != GoTokenKind.BLOCK_COMMENT) {
                if (remaining == 0) return k
                remaining--
            }
            idx++
        }
        return GoTokenKind.EOF
    }

    private fun advanceToken() {
        if (tokenIdx >= tokenCount) return
        val k = tokenKinds[tokenIdx]
        val s = tokenStarts[tokenIdx]
        val e = tokenEnds[tokenIdx]
        cst?.addLeaf(GoSyntaxKind.TOKEN, s, e, k)
        lastNonCommentIdx = tokenIdx
        tokenIdx++
        sawNewlineSinceLastSignificant = false
        skipComments()
    }

    private fun skipComments() {
        while (tokenIdx < tokenCount) {
            val k = tokenKinds[tokenIdx]
            val flags = tokenFlags[tokenIdx]
            if ((flags and GoTokenKind.FLAG_PRECEDED_BY_NEWLINE) != 0) {
                sawNewlineSinceLastSignificant = true
            }
            if (k == GoTokenKind.LINE_COMMENT || k == GoTokenKind.BLOCK_COMMENT) {
                val s = tokenStarts[tokenIdx]
                val e = tokenEnds[tokenIdx]
                cst?.addLeaf(GoSyntaxKind.COMMENT, s, e, k)
                if (options.collectComments) {
                    val raw = text.substring(s, e)
                    comments.add(GoAstNode.CommentNode(raw, isDoc = k == GoTokenKind.LINE_COMMENT && raw.startsWith("///"), TextRange.of(s, e)))
                }
                if ((flags and GoTokenKind.FLAG_MULTILINE) != 0) {
                    sawNewlineSinceLastSignificant = true
                }
                tokenIdx++
            } else {
                break
            }
        }
        if (tokenIdx >= tokenCount) {
            sawNewlineSinceLastSignificant = true
        }
    }

    private fun currentStart(): Int = if (tokenIdx < tokenCount) tokenStarts[tokenIdx] else doc.length

    private fun currentEnd(): Int = if (tokenIdx < tokenCount) tokenEnds[tokenIdx] else doc.length

    private fun currentRange(): TextRange =
        if (tokenIdx < tokenCount) TextRange.of(tokenStarts[tokenIdx], tokenEnds[tokenIdx]) else TextRange.of(doc.length, doc.length)

    private fun prevEnd(): Int =
        if (lastNonCommentIdx >= 0) tokenEnds[lastNonCommentIdx] else 0

    private fun sliceCurrent(): String = text.substring(tokenStarts[tokenIdx], tokenEnds[tokenIdx])

    private fun internCurrent(): String = interner.intern(text, tokenStarts[tokenIdx], tokenEnds[tokenIdx])

    private fun unquoteGoString(raw: String): String {
        if (raw.length >= 2 && ((raw.startsWith("\"") && raw.endsWith("\"")) || (raw.startsWith("`") && raw.endsWith("`")))) {
            return raw.substring(1, raw.length - 1)
        }
        return raw
    }

    private fun checkBudget() {
        val check = options.budgetCheck ?: return
        if ((++ops and 0xFF) == 0) check.invoke()
    }
}

internal data class ParsedGoOutput(
    val program: AstProgram,
    val syntaxTree: SyntaxTree?,
    val diagnostics: List<AstDiagnostic>
)
