package com.nexustools.knode.ast.c

import com.nexustools.knode.ast.lex.KeywordMatcher
import com.nexustools.knode.ast.lex.SymbolInterner
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstBracketPair
import com.nexustools.knode.ast.model.AstDiagnostic
import com.nexustools.knode.ast.model.AstDiagnosticSeverity
import com.nexustools.knode.ast.model.AstFoldingKind
import com.nexustools.knode.ast.model.AstFoldingRange
import com.nexustools.knode.ast.model.AstImportRef
import com.nexustools.knode.ast.model.AstIncrementalEdit
import com.nexustools.knode.ast.model.AstIncrementalSession
import com.nexustools.knode.ast.model.AstLanguageId
import com.nexustools.knode.ast.model.AstLineLexState
import com.nexustools.knode.ast.model.AstOutlineSymbol
import com.nexustools.knode.ast.model.AstOutlineSymbolKind
import com.nexustools.knode.ast.model.AstParseMode
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.model.AstParseResult
import com.nexustools.knode.ast.model.AstProgram
import com.nexustools.knode.ast.model.AstStructuralInfo
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange
import com.nexustools.knode.ast.syntax.SyntaxTreeBuilder

internal class CParser(
    private val doc: SourceDocument,
    private val tokens: TokenBuffer,
    private val options: AstParseOptions,
    initialDiagnostics: List<AstDiagnostic>
) {
    private val text: String = doc.text
    private val totalTokens: Int = tokens.size
    private val tokenKinds: IntArray = tokens.rawKinds()
    private val tokenStarts: IntArray = tokens.rawStarts()
    private val tokenEnds: IntArray = tokens.rawEnds()
    private val interner: SymbolInterner = options.symbolInterner ?: SymbolInterner()
    private val diagnostics: MutableList<AstDiagnostic> = initialDiagnostics.toMutableList()
    private val cst: SyntaxTreeBuilder? =
        if (options.mode == AstParseMode.LOSSLESS_CST_AND_AST) SyntaxTreeBuilder() else null

    private val foldingRanges = ArrayList<AstFoldingRange>((totalTokens / 16).coerceAtLeast(16))
    private val bracketPairs = ArrayList<AstBracketPair>((totalTokens / 8).coerceAtLeast(16))
    private val imports = ArrayList<AstImportRef>(16)
    private val ppIfStack = IntArray(64)
    private var ppIfTop = 0
    private var cstDepth = 0
    private var pos = 0

    fun parseProgram(): AstParseResult {
        if (cst != null) {
            cst.startNode(CSyntaxKind.TRANSLATION_UNIT, 0)
            cstDepth++
        }

        collectBracketPairsAndCommentFolds()

        val decls = mutableListOf<CAstNode>()
        val includeGroup = mutableListOf<TextRange>()

        while (!isAtEof()) {
            skipTrivia()
            if (isAtEof()) break
            val node = parseTopLevelItem()
            decls.add(node)
            if (node is CAstNode.PreprocessorDirective && (node.directive == "include" || node.directive == "embed")) {
                includeGroup.add(node.range)
            } else if (includeGroup.size >= 2) {
                addFoldingIfMultiline(includeGroup.first().start, includeGroup.last().end, AstFoldingKind.IMPORTS)
                includeGroup.clear()
            } else {
                includeGroup.clear()
            }
        }
        if (includeGroup.size >= 2) {
            addFoldingIfMultiline(includeGroup.first().start, includeGroup.last().end, AstFoldingKind.IMPORTS)
        }

        if (cst != null) {
            while (cstDepth > 1) {
                cst.finishNode(doc.length)
                cstDepth--
            }
            if (cstDepth == 1) {
                cst.finishNode(doc.length)
                cstDepth--
            }
        }

        val program = AstProgram(doc, AstLanguageId.C, decls)
        val structural = AstStructuralInfo(
            foldingRanges = foldingRanges,
            bracketPairs = bracketPairs,
            outlineSymbols = buildOutlineSymbols(decls),
            imports = imports
        )
        return AstParseResult(
            languageId = AstLanguageId.C,
            document = doc,
            program = program,
            tokens = tokens,
            syntaxTree = cst?.build(),
            diagnostics = diagnostics,
            structuralInfo = structural
        )
    }

    private fun parseTopLevelItem(): CAstNode {
        if (peekKind() == CTokenKind.PREPROCESSOR_DIRECTIVE) {
            return parsePreprocessorDirective()
        }
        val attrs = parseAttributes()
        if (isAtEof()) {
            return CAstNode.ErrorNode("Dangling attribute", attrs.lastOrNull()?.let { TextRange.of(0, doc.length) } ?: TextRange.EMPTY)
        }
        if (kw("typedef")) {
            return parseTypedefDecl()
        }
        if (kw("static_assert") || kw("_Static_assert")) {
            return parseSimpleDeclarationOrStmt("static_assert")
        }
        if (isStandaloneRecordOrEnum()) {
            return if (kw("enum")) parseEnumDecl(consumeSemicolon = true) else parseStructOrUnionDecl(consumeSemicolon = true)
        }
        return parseFunctionOrVariableDecl(attrs)
    }

    private fun parsePreprocessorDirective(): CAstNode {
        val start = peekStart()
        val cstOpen = startCst(CSyntaxKind.PREPROCESSOR, start)
        val dirRaw = sliceCurrent()
        val dirName = dirRaw.removePrefix("#").removePrefix("%:").trim()
        advanceRaw()

        if (dirName == "if" || dirName == "ifdef" || dirName == "ifndef") {
            if (ppIfTop < ppIfStack.size) {
                ppIfStack[ppIfTop++] = start
            }
        } else if (dirName == "endif" && ppIfTop > 0) {
            val openOffset = ppIfStack[--ppIfTop]
            val lineEndOffset = findLineEndOffset()
            addFoldingIfMultiline(openOffset, lineEndOffset, AstFoldingKind.REGION)
        }

        if (dirName == "define") {
            var name = "<macro>"
            var nameRange = TextRange.of(start, peekStart())
            if (peekKindRaw() == CTokenKind.IDENTIFIER || peekKindRaw() == CTokenKind.KEYWORD) {
                name = internRaw()
                nameRange = peekRangeRaw()
                advanceRaw()
            }
            var params: MutableList<String>? = null
            var isFnLike = false
            // Function-like macro requires '(' immediately adjacent to macro name (no space)
            if (peekKindRaw() == CTokenKind.LPAREN && peekStartRaw() == nameRange.end) {
                isFnLike = true
                params = mutableListOf()
                advanceRaw()
                while (!isAtEof() && peekKindRaw() != CTokenKind.NEWLINE && peekKindRaw() != CTokenKind.RPAREN) {
                    if (peekKindRaw() == CTokenKind.IDENTIFIER || peekKindRaw() == CTokenKind.ELLIPSIS) {
                        params.add(sliceRaw())
                    }
                    advanceRaw()
                }
                if (peekKindRaw() == CTokenKind.RPAREN) advanceRaw()
            }
            val bodyStart = peekStartRaw()
            var bodyEnd = bodyStart
            while (!isAtEof() && peekKindRaw() != CTokenKind.NEWLINE) {
                bodyEnd = peekEndRaw()
                advanceRaw()
            }
            if (peekKindRaw() == CTokenKind.NEWLINE) advanceRaw()
            val fullEnd = bodyEnd.coerceAtLeast(nameRange.end)
            finishCst(cstOpen, fullEnd)
            addFoldingIfMultiline(start, fullEnd, AstFoldingKind.REGION)
            return CAstNode.MacroDefinition(
                name = name,
                nameRange = nameRange,
                parameters = params,
                isFunctionLike = isFnLike,
                bodyText = safeSlice(bodyStart, bodyEnd).trim(),
                range = TextRange.of(start, fullEnd)
            )
        }

        var headerPath: String? = null
        var isSysHeader = false
        val bodyStart = peekStartRaw()
        var bodyEnd = bodyStart
        while (!isAtEof() && peekKindRaw() != CTokenKind.NEWLINE) {
            if (peekKindRaw() == CTokenKind.PREPROCESSOR_HEADER && headerPath == null) {
                val rawHeader = sliceRaw()
                isSysHeader = rawHeader.startsWith("<")
                headerPath = rawHeader.trim('<', '>', '"')
            }
            bodyEnd = peekEndRaw()
            advanceRaw()
        }
        if (peekKindRaw() == CTokenKind.NEWLINE) advanceRaw()
        val fullEnd = bodyEnd.coerceAtLeast(start + dirRaw.length)
        val fullRange = TextRange.of(start, fullEnd)
        finishCst(cstOpen, fullEnd)
        if ((dirName == "include" || dirName == "embed") && headerPath != null) {
            imports.add(AstImportRef(specifier = headerPath, range = fullRange))
        }
        return CAstNode.PreprocessorDirective(
            directive = dirName,
            headerPath = headerPath,
            isSystemHeader = isSysHeader,
            bodyText = safeSlice(bodyStart, bodyEnd).trim(),
            range = fullRange
        )
    }

    private fun parseAttributes(): List<String> {
        val list = mutableListOf<String>()
        while (!isAtEof()) {
            if (peekKind() == CTokenKind.DOUBLE_LBRACKET) {
                val start = peekStart()
                val cstOpen = startCst(CSyntaxKind.ATTRIBUTE, start)
                advanceToken()
                var depth = 1
                while (!isAtEof() && depth > 0) {
                    if (peekKind() == CTokenKind.DOUBLE_LBRACKET) depth++
                    else if (peekKind() == CTokenKind.DOUBLE_RBRACKET) {
                        depth--
                        if (depth == 0) {
                            val end = peekEnd()
                            advanceToken()
                            list.add(safeSlice(start, end))
                            finishCst(cstOpen, end)
                            break
                        }
                    }
                    advanceToken()
                }
                if (depth > 0) finishCst(cstOpen, previousEnd())
            } else if (kw("__attribute__") || kw("__declspec")) {
                val start = peekStart()
                val cstOpen = startCst(CSyntaxKind.ATTRIBUTE, start)
                advanceToken()
                if (peekKind() == CTokenKind.LPAREN) skipBalancedParens()
                val end = previousEnd().coerceAtLeast(start)
                list.add(safeSlice(start, end))
                finishCst(cstOpen, end)
            } else {
                break
            }
        }
        return list
    }

    private fun parseTypedefDecl(): CAstNode.TypedefDecl {
        val start = peekStart()
        val cstOpen = startCst(CSyntaxKind.TYPEDEF_DECL, start)
        advanceToken() // 'typedef'

        var nestedRecord: CAstNode? = null
        val typeStart = peekStart()
        if ((kw("struct") || kw("union")) && hasBracedBodyAhead()) {
            nestedRecord = parseStructOrUnionDecl(consumeSemicolon = false)
        } else if (kw("enum") && hasBracedBodyAhead()) {
            nestedRecord = parseEnumDecl(consumeSemicolon = false)
        }

        // Scan tokens up to ';' to extract alias name (handles function pointers `typedef int (*Cb)(int);`)
        var aliasName = "<anonymous>"
        var aliasRange = TextRange.of(start, start)
        var isFnPtr = false
        var depth = 0
        var lastIdent = ""
        var lastIdentRange: TextRange? = null
        var parenIdent = ""
        var parenIdentRange: TextRange? = null

        while (!isAtEof() && peekKind() != CTokenKind.SEMICOLON) {
            val k = peekKind()
            if (k == CTokenKind.LPAREN) {
                depth++
                // Check for `(*name)` function pointer declarator
                if (peekKind(1) == CTokenKind.STAR && peekKind(2) == CTokenKind.IDENTIFIER) {
                    isFnPtr = true
                    parenIdent = internAt(2)
                    parenIdentRange = peekRange(2)
                }
            } else if (k == CTokenKind.RPAREN && depth > 0) {
                depth--
            } else if (depth == 0 && k == CTokenKind.IDENTIFIER) {
                lastIdent = internCurrent()
                lastIdentRange = peekRange()
            }
            advanceToken()
        }

        if (isFnPtr && parenIdent.isNotEmpty() && parenIdentRange != null) {
            aliasName = parenIdent
            aliasRange = parenIdentRange
        } else if (lastIdent.isNotEmpty() && lastIdentRange != null) {
            aliasName = lastIdent
            aliasRange = lastIdentRange
        }

        val targetEnd = previousEnd().coerceAtLeast(typeStart)
        if (peekKind() == CTokenKind.SEMICOLON) {
            advanceToken()
        } else {
            reportError(peekRange(), "C_EXPECTED_SEMICOLON", "Expected ';' after typedef")
        }
        val fullEnd = previousEnd().coerceAtLeast(targetEnd)
        finishCst(cstOpen, fullEnd)
        return CAstNode.TypedefDecl(
            aliasName = aliasName,
            aliasRange = aliasRange,
            targetTypeText = safeSlice(typeStart, targetEnd).trim(),
            isFunctionPointer = isFnPtr,
            nestedRecord = nestedRecord,
            range = TextRange.of(start, fullEnd)
        )
    }

    private fun parseStructOrUnionDecl(consumeSemicolon: Boolean): CAstNode.StructOrUnionDecl {
        val start = peekStart()
        val cstOpen = startCst(CSyntaxKind.STRUCT_OR_UNION, start)
        val isUnion = kw("union")
        advanceToken() // 'struct' or 'union'

        var name: String? = null
        var nameRange: TextRange? = null
        if (peekKind() == CTokenKind.IDENTIFIER) {
            name = internCurrent()
            nameRange = peekRange()
            advanceToken()
        }

        val fields = mutableListOf<CAstNode.FieldDecl>()
        if (peekKind() == CTokenKind.LBRACE) {
            advanceToken()
            while (!isAtEof() && peekKind() != CTokenKind.RBRACE) {
                if (peekKind() == CTokenKind.PREPROCESSOR_DIRECTIVE) {
                    parsePreprocessorDirective()
                    continue
                }
                val fStart = peekStart()
                var fName = ""
                var fNameRange = TextRange.of(fStart, fStart)
                var bitWidth: String? = null
                var typeEnd = fStart
                var parenDepth = 0
                while (!isAtEof() && peekKind() != CTokenKind.SEMICOLON && peekKind() != CTokenKind.RBRACE) {
                    val k = peekKind()
                    if (k == CTokenKind.LPAREN) parenDepth++
                    else if (k == CTokenKind.RPAREN && parenDepth > 0) parenDepth--
                    else if (k == CTokenKind.COLON && parenDepth == 0) {
                        advanceToken()
                        val bStart = peekStart()
                        var bEnd = bStart
                        while (!isAtEof() && peekKind() != CTokenKind.SEMICOLON && peekKind() != CTokenKind.RBRACE) {
                            bEnd = peekEnd()
                            advanceToken()
                        }
                        bitWidth = safeSlice(bStart, bEnd).trim()
                        break
                    } else if (k == CTokenKind.IDENTIFIER && parenDepth == 0) {
                        fName = internCurrent()
                        fNameRange = peekRange()
                    }
                    typeEnd = peekEnd()
                    advanceToken()
                }
                if (peekKind() == CTokenKind.SEMICOLON) advanceToken()
                val fEnd = previousEnd().coerceAtLeast(fStart)
                if (fName.isNotEmpty()) {
                    val tEnd = fNameRange.start.coerceAtLeast(fStart)
                    fields.add(
                        CAstNode.FieldDecl(
                            name = fName,
                            nameRange = fNameRange,
                            typeText = safeSlice(fStart, tEnd).trim(),
                            bitWidth = bitWidth,
                            range = TextRange.of(fStart, fEnd)
                        )
                    )
                } else if (typeEnd == fStart && !isAtEof()) {
                    advanceToken()
                }
            }
            if (peekKind() == CTokenKind.RBRACE) advanceToken()
        }

        if (consumeSemicolon && peekKind() == CTokenKind.SEMICOLON) {
            advanceToken()
        }
        val endOffset = previousEnd().coerceAtLeast(start)
        finishCst(cstOpen, endOffset)
        addFoldingIfMultiline(start, endOffset, AstFoldingKind.CLASS)
        return CAstNode.StructOrUnionDecl(
            name = name,
            nameRange = nameRange,
            isUnion = isUnion,
            fields = fields,
            range = TextRange.of(start, endOffset)
        )
    }

    private fun parseEnumDecl(consumeSemicolon: Boolean): CAstNode.EnumDecl {
        val start = peekStart()
        val cstOpen = startCst(CSyntaxKind.ENUM_DECL, start)
        advanceToken() // 'enum'

        var name: String? = null
        var nameRange: TextRange? = null
        if (peekKind() == CTokenKind.IDENTIFIER) {
            name = internCurrent()
            nameRange = peekRange()
            advanceToken()
        }

        var underlyingType: String? = null
        if (peekKind() == CTokenKind.COLON) {
            advanceToken()
            val uStart = peekStart()
            var uEnd = uStart
            while (!isAtEof() && peekKind() != CTokenKind.LBRACE && peekKind() != CTokenKind.SEMICOLON) {
                uEnd = peekEnd()
                advanceToken()
            }
            underlyingType = safeSlice(uStart, uEnd).trim().ifEmpty { null }
        }

        val members = mutableListOf<CAstNode.EnumMember>()
        if (peekKind() == CTokenKind.LBRACE) {
            advanceToken()
            while (!isAtEof() && peekKind() != CTokenKind.RBRACE) {
                if (peekKind() == CTokenKind.PREPROCESSOR_DIRECTIVE) {
                    parsePreprocessorDirective()
                    continue
                }
                if (peekKind() == CTokenKind.IDENTIFIER) {
                    val mStart = peekStart()
                    val mName = internCurrent()
                    val mRange = peekRange()
                    advanceToken()
                    var valText: String? = null
                    if (peekKind() == CTokenKind.ASSIGN) {
                        advanceToken()
                        val vStart = peekStart()
                        var vEnd = vStart
                        var depth = 0
                        while (!isAtEof()) {
                            val k = peekKind()
                            if (depth == 0 && (k == CTokenKind.COMMA || k == CTokenKind.RBRACE)) break
                            if (k == CTokenKind.LPAREN) depth++
                            else if (k == CTokenKind.RPAREN && depth > 0) depth--
                            vEnd = peekEnd()
                            advanceToken()
                        }
                        valText = safeSlice(vStart, vEnd).trim()
                    }
                    val mEnd = previousEnd().coerceAtLeast(mRange.end)
                    members.add(CAstNode.EnumMember(mName, mRange, valText, TextRange.of(mStart, mEnd)))
                    if (peekKind() == CTokenKind.COMMA) advanceToken()
                } else {
                    advanceToken()
                }
            }
            if (peekKind() == CTokenKind.RBRACE) advanceToken()
        }

        if (consumeSemicolon && peekKind() == CTokenKind.SEMICOLON) advanceToken()
        val endOffset = previousEnd().coerceAtLeast(start)
        finishCst(cstOpen, endOffset)
        addFoldingIfMultiline(start, endOffset, AstFoldingKind.CLASS)
        return CAstNode.EnumDecl(
            name = name,
            nameRange = nameRange,
            underlyingType = underlyingType,
            members = members,
            range = TextRange.of(start, endOffset)
        )
    }

    private fun parseFunctionOrVariableDecl(attributes: List<String>): CAstNode {
        val start = peekStart()
        val storageSpecs = mutableListOf<String>()
        var declName = ""
        var declNameRange = TextRange.of(start, start)
        var typeEnd = start
        var isFnPtr = false

        // Scan declarator header up to '(', ';', '=', or '{'
        while (!isAtEof()) {
            val k = peekKind()
            if (k == CTokenKind.SEMICOLON || k == CTokenKind.ASSIGN || k == CTokenKind.LBRACE) {
                break
            }
            if (k == CTokenKind.LPAREN) {
                if (peekKind(1) == CTokenKind.STAR && peekKind(2) == CTokenKind.IDENTIFIER) {
                    isFnPtr = true
                    declName = internAt(2)
                    declNameRange = peekRange(2)
                    skipBalancedParens()
                    continue
                }
                break
            }
            if (kw("static") || kw("extern") || kw("inline") || kw("register") || kw("auto") || kw("thread_local") || kw("_Thread_local") || kw("constexpr")) {
                storageSpecs.add(sliceCurrent())
            } else if (k == CTokenKind.IDENTIFIER) {
                declName = internCurrent()
                declNameRange = peekRange()
            }
            typeEnd = peekEnd()
            advanceToken()
        }

        // Function declaration or definition: `retType name(params...) { ... }` or `;`
        if (peekKind() == CTokenKind.LPAREN && declName.isNotEmpty() && !isFnPtr) {
            val cstOpen = startCst(CSyntaxKind.FUNCTION_DECL, start)
            val retTypeEnd = declNameRange.start.coerceAtLeast(start)
            val returnType = safeSlice(start, retTypeEnd).trim()
            val params = parseParameterList()
            val isVariadic = params.any { it.isVariadic }
            // Skip trailing pointer/function-pointer return suffix or attributes before '{' / ';'
            while (!isAtEof() && peekKind() != CTokenKind.LBRACE && peekKind() != CTokenKind.SEMICOLON) {
                if (peekKind() == CTokenKind.PREPROCESSOR_DIRECTIVE) break
                advanceToken()
            }
            val body = if (peekKind() == CTokenKind.LBRACE) {
                parseBlockStmt()
            } else {
                if (peekKind() == CTokenKind.SEMICOLON) {
                    advanceToken()
                } else {
                    reportError(peekRange(), "C_EXPECTED_SEMI_OR_BODY", "Expected ';' or '{' after function signature")
                }
                null
            }
            val endOffset = (body?.range?.end ?: previousEnd()).coerceAtLeast(declNameRange.end)
            finishCst(cstOpen, endOffset)
            addFoldingIfMultiline(start, endOffset, AstFoldingKind.FUNCTION)
            return CAstNode.FunctionDecl(
                name = declName,
                nameRange = declNameRange,
                returnType = returnType,
                storageSpecifiers = storageSpecs,
                attributes = attributes,
                parameters = params,
                isVariadic = isVariadic,
                body = body,
                range = TextRange.of(start, endOffset)
            )
        }

        // Variable declaration (or error statement)
        val cstOpen = startCst(CSyntaxKind.VARIABLE_DECL, start)
        var initText: String? = null
        if (peekKind() == CTokenKind.ASSIGN) {
            advanceToken()
            val initStart = peekStart()
            var initEnd = initStart
            var depth = 0
            while (!isAtEof()) {
                val k = peekKind()
                if (depth == 0 && k == CTokenKind.SEMICOLON) break
                if (k == CTokenKind.LPAREN || k == CTokenKind.LBRACE || k == CTokenKind.LBRACKET) depth++
                else if ((k == CTokenKind.RPAREN || k == CTokenKind.RBRACE || k == CTokenKind.RBRACKET) && depth > 0) depth--
                initEnd = peekEnd()
                advanceToken()
            }
            initText = safeSlice(initStart, initEnd).trim()
        } else {
            while (!isAtEof() && peekKind() != CTokenKind.SEMICOLON && peekKind() != CTokenKind.LBRACE) {
                advanceToken()
            }
        }
        if (peekKind() == CTokenKind.SEMICOLON) {
            advanceToken()
        } else if (peekKind() == CTokenKind.LBRACE) {
            parseBlockStmt()
        } else if (isAtEof()) {
            reportError(TextRange.of(start, doc.length), "C_UNEXPECTED_EOF", "Unexpected end of file in declaration")
        }
        val fullEnd = previousEnd().coerceAtLeast(typeEnd)
        finishCst(cstOpen, fullEnd)
        return if (declName.isNotEmpty()) {
            val tEnd = declNameRange.start.coerceAtLeast(start)
            CAstNode.VariableDecl(
                name = declName,
                nameRange = declNameRange,
                typeText = safeSlice(start, tEnd).trim(),
                storageSpecifiers = storageSpecs,
                initializerText = initText,
                isFunctionPointer = isFnPtr,
                range = TextRange.of(start, fullEnd)
            )
        } else {
            CAstNode.Statement("decl", safeSlice(start, fullEnd).trim(), range = TextRange.of(start, fullEnd))
        }
    }

    private fun parseParameterList(): List<CAstNode.Parameter> {
        val start = peekStart()
        val cstOpen = startCst(CSyntaxKind.PARAMETER_LIST, start)
        advanceToken() // '('
        val params = mutableListOf<CAstNode.Parameter>()
        while (!isAtEof() && peekKind() != CTokenKind.RPAREN) {
            val pStart = peekStart()
            val pCst = startCst(CSyntaxKind.PARAMETER, pStart)
            if (peekKind() == CTokenKind.ELLIPSIS) {
                val r = peekRange()
                advanceToken()
                finishCst(pCst, r.end)
                params.add(CAstNode.Parameter(null, null, "...", isVariadic = true, range = r))
                if (peekKind() == CTokenKind.COMMA) advanceToken()
                continue
            }
            var pName: String? = null
            var pNameRange: TextRange? = null
            var isFnPtr = false
            var depth = 0
            while (!isAtEof()) {
                val k = peekKind()
                if (depth == 0 && (k == CTokenKind.COMMA || k == CTokenKind.RPAREN)) break
                if (k == CTokenKind.LPAREN) {
                    if (peekKind(1) == CTokenKind.STAR && peekKind(2) == CTokenKind.IDENTIFIER) {
                        isFnPtr = true
                        pName = internAt(2)
                        pNameRange = peekRange(2)
                    }
                    depth++
                } else if (k == CTokenKind.RPAREN && depth > 0) {
                    depth--
                } else if (depth == 0 && k == CTokenKind.IDENTIFIER) {
                    pName = internCurrent()
                    pNameRange = peekRange()
                }
                advanceToken()
            }
            val pEnd = previousEnd().coerceAtLeast(pStart)
            finishCst(pCst, pEnd)
            val typeEnd = if (!isFnPtr && pNameRange != null) pNameRange.start else pEnd
            val typeText = safeSlice(pStart, typeEnd.coerceAtLeast(pStart)).trim()
            if (typeText.isNotEmpty() || pName != null) {
                params.add(
                    CAstNode.Parameter(
                        name = pName,
                        nameRange = pNameRange,
                        typeText = typeText,
                        isVariadic = false,
                        isFunctionPointer = isFnPtr,
                        range = TextRange.of(pStart, pEnd)
                    )
                )
            }
            if (peekKind() == CTokenKind.COMMA) advanceToken()
        }
        if (peekKind() == CTokenKind.RPAREN) {
            advanceToken()
        } else {
            reportError(peekRange(), "C_UNCLOSED_PARAMS", "Expected ')' to close parameter list")
        }
        finishCst(cstOpen, previousEnd().coerceAtLeast(start))
        return params
    }

    private fun parseBlockStmt(): CAstNode.BlockStmt {
        val start = peekStart()
        val cstOpen = startCst(CSyntaxKind.BLOCK, start)
        advanceToken() // '{'
        val stmts = mutableListOf<CAstNode>()
        while (!isAtEof() && peekKind() != CTokenKind.RBRACE) {
            if (peekKind() == CTokenKind.PREPROCESSOR_DIRECTIVE) {
                stmts.add(parsePreprocessorDirective())
            } else if (peekKind() == CTokenKind.LBRACE) {
                stmts.add(parseBlockStmt())
            } else {
                stmts.add(parseSimpleDeclarationOrStmt("stmt"))
            }
        }
        if (peekKind() == CTokenKind.RBRACE) {
            advanceToken()
        } else {
            reportError(peekRange(), "C_UNCLOSED_BLOCK", "Expected '}' to close block")
        }
        val endOffset = previousEnd().coerceAtLeast(start)
        finishCst(cstOpen, endOffset)
        addFoldingIfMultiline(start, endOffset, AstFoldingKind.BLOCK)
        return CAstNode.BlockStmt(stmts, TextRange.of(start, endOffset))
    }

    private fun parseSimpleDeclarationOrStmt(stmtKind: String): CAstNode {
        val start = peekStart()
        val cstOpen = startCst(CSyntaxKind.STATEMENT, start)
        var depth = 0
        while (!isAtEof()) {
            val k = peekKind()
            if (depth == 0 && k == CTokenKind.SEMICOLON) {
                advanceToken()
                break
            }
            if (depth == 0 && k == CTokenKind.RBRACE) {
                break
            }
            if (k == CTokenKind.LBRACE) {
                parseBlockStmt()
                break
            }
            if (k == CTokenKind.LPAREN || k == CTokenKind.LBRACKET) depth++
            else if ((k == CTokenKind.RPAREN || k == CTokenKind.RBRACKET) && depth > 0) depth--
            advanceToken()
        }
        val endOffset = previousEnd().coerceAtLeast(start)
        finishCst(cstOpen, endOffset)
        return CAstNode.Statement(stmtKind, safeSlice(start, endOffset).trim(), range = TextRange.of(start, endOffset))
    }

    private fun buildOutlineSymbols(nodes: List<CAstNode>): List<AstOutlineSymbol> {
        val result = mutableListOf<AstOutlineSymbol>()
        for (node in nodes) {
            when (node) {
                is CAstNode.MacroDefinition -> result.add(
                    AstOutlineSymbol(
                        name = node.name,
                        detail = if (node.isFunctionLike) "(${node.parameters.orEmpty().joinToString(", ")})" else null,
                        kind = if (node.isFunctionLike) AstOutlineSymbolKind.FUNCTION else AstOutlineSymbolKind.CONSTANT,
                        range = node.range,
                        selectionRange = node.nameRange
                    )
                )
                is CAstNode.StructOrUnionDecl -> {
                    if (node.name != null && node.nameRange != null) {
                        val children = node.fields.map { f ->
                            AstOutlineSymbol(f.name, f.typeText, AstOutlineSymbolKind.FIELD, f.range, f.nameRange)
                        }
                        result.add(
                            AstOutlineSymbol(
                                name = node.name,
                                detail = if (node.isUnion) "union" else "struct",
                                kind = AstOutlineSymbolKind.STRUCT,
                                range = node.range,
                                selectionRange = node.nameRange,
                                children = children
                            )
                        )
                    }
                }
                is CAstNode.EnumDecl -> {
                    if (node.name != null && node.nameRange != null) {
                        val children = node.members.map { m ->
                            AstOutlineSymbol(m.name, m.valueText, AstOutlineSymbolKind.ENUM_MEMBER, m.range, m.nameRange)
                        }
                        result.add(
                            AstOutlineSymbol(
                                name = node.name,
                                detail = node.underlyingType,
                                kind = AstOutlineSymbolKind.ENUM,
                                range = node.range,
                                selectionRange = node.nameRange,
                                children = children
                            )
                        )
                    }
                }
                is CAstNode.TypedefDecl -> result.add(
                    AstOutlineSymbol(
                        name = node.aliasName,
                        detail = node.targetTypeText,
                        kind = AstOutlineSymbolKind.TYPE_PARAMETER,
                        range = node.range,
                        selectionRange = node.aliasRange
                    )
                )
                is CAstNode.FunctionDecl -> {
                    val sig = "(${node.parameters.joinToString(", ") { it.typeText + (if (it.name != null) " ${it.name}" else "") }}) -> ${node.returnType}"
                    result.add(
                        AstOutlineSymbol(
                            name = node.name,
                            detail = sig,
                            kind = AstOutlineSymbolKind.FUNCTION,
                            range = node.range,
                            selectionRange = node.nameRange
                        )
                    )
                }
                is CAstNode.VariableDecl -> result.add(
                    AstOutlineSymbol(
                        name = node.name,
                        detail = node.typeText,
                        kind = AstOutlineSymbolKind.VARIABLE,
                        range = node.range,
                        selectionRange = node.nameRange
                    )
                )
                else -> Unit
            }
        }
        return result
    }

    private fun isStandaloneRecordOrEnum(): Boolean {
        if (!kw("struct") && !kw("union") && !kw("enum")) return false
        var look = 1
        if (peekKind(look) == CTokenKind.IDENTIFIER) look++
        if (peekKind(look) == CTokenKind.COLON) {
            while (pos + look < tokens.size && peekKind(look) != CTokenKind.LBRACE && peekKind(look) != CTokenKind.SEMICOLON) {
                look++
            }
        }
        if (peekKind(look) != CTokenKind.LBRACE) return false
        // Skip balanced braces to check if followed directly by ';' (standalone) vs identifier/declarator
        var depth = 0
        while (pos + look < tokens.size) {
            val k = peekKind(look)
            if (k == CTokenKind.LBRACE) depth++
            else if (k == CTokenKind.RBRACE) {
                depth--
                if (depth == 0) {
                    return peekKind(look + 1) == CTokenKind.SEMICOLON
                }
            }
            look++
        }
        return false
    }

    private fun hasBracedBodyAhead(): Boolean {
        var look = 1
        while (pos + look < tokens.size && look < 12) {
            val k = peekKind(look)
            if (k == CTokenKind.LBRACE) return true
            if (k == CTokenKind.SEMICOLON || k == CTokenKind.LPAREN) return false
            look++
        }
        return false
    }

    private fun skipBalancedParens() {
        if (peekKind() != CTokenKind.LPAREN) return
        var depth = 0
        while (!isAtEof()) {
            val k = peekKind()
            if (k == CTokenKind.LPAREN) depth++
            else if (k == CTokenKind.RPAREN) {
                depth--
                advanceToken()
                if (depth <= 0) return
                continue
            }
            advanceToken()
        }
    }

    private fun collectBracketPairsAndCommentFolds() {
        var stack = IntArray(128)
        var kinds = IntArray(128)
        var stackTop = 0
        val count = totalTokens
        for (i in 0 until count) {
            val k = tokenKinds[i]
            when (k) {
                CTokenKind.LPAREN, CTokenKind.LBRACKET, CTokenKind.LBRACE -> {
                    if (stackTop == stack.size) {
                        stack = stack.copyOf(stack.size shl 1)
                        kinds = kinds.copyOf(kinds.size shl 1)
                    }
                    stack[stackTop] = i
                    kinds[stackTop] = k
                    stackTop++
                }
                CTokenKind.RPAREN, CTokenKind.RBRACKET, CTokenKind.RBRACE -> {
                    val expected = when (k) {
                        CTokenKind.RPAREN -> CTokenKind.LPAREN
                        CTokenKind.RBRACKET -> CTokenKind.LBRACKET
                        else -> CTokenKind.LBRACE
                    }
                    if (stackTop > 0 && kinds[stackTop - 1] == expected) {
                        stackTop--
                        val openIdx = stack[stackTop]
                        val oc = when (expected) {
                            CTokenKind.LPAREN -> '('
                            CTokenKind.LBRACKET -> '['
                            else -> '{'
                        }
                        val cc = when (k) {
                            CTokenKind.RPAREN -> ')'
                            CTokenKind.RBRACKET -> ']'
                            else -> '}'
                        }
                        bracketPairs.add(
                            AstBracketPair(
                                TextRange.of(tokenStarts[openIdx], tokenEnds[openIdx]),
                                TextRange.of(tokenStarts[i], tokenEnds[i]),
                                oc,
                                cc
                            )
                        )
                    }
                }
                CTokenKind.COMMENT, CTokenKind.DOC_COMMENT -> {
                    addFoldingIfMultiline(tokenStarts[i], tokenEnds[i], AstFoldingKind.COMMENT)
                }
                else -> Unit
            }
        }
    }

    private fun addFoldingIfMultiline(startOffset: Int, endOffset: Int, kind: AstFoldingKind) {
        if (endOffset <= startOffset || endOffset > doc.length) return
        val sLine = doc.positionAt(startOffset).line
        val eLine = doc.positionAt(endOffset).line
        if (eLine > sLine) {
            foldingRanges.add(AstFoldingRange(TextRange.of(startOffset, endOffset), sLine, eLine, kind))
        }
    }

    private fun findLineEndOffset(): Int {
        var look = pos
        while (look < totalTokens && tokenKinds[look] != CTokenKind.NEWLINE && tokenKinds[look] != CTokenKind.EOF) {
            look++
        }
        return if (look > 0) tokenEnds[(look - 1).coerceAtLeast(0)] else doc.length
    }

    private fun skipTrivia() {
        while (pos < totalTokens) {
            val k = tokenKinds[pos]
            if (k == CTokenKind.COMMENT || k == CTokenKind.DOC_COMMENT || k == CTokenKind.WHITESPACE || k == CTokenKind.NEWLINE) {
                if (cst != null) {
                    cst.addLeaf(CSyntaxKind.LEAF_TOKEN, tokenStarts[pos], tokenEnds[pos], k)
                }
                pos++
            } else {
                break
            }
        }
    }

    private fun advanceRaw() {
        if (pos >= totalTokens) return
        if (cst != null) {
            cst.addLeaf(CSyntaxKind.LEAF_TOKEN, tokenStarts[pos], tokenEnds[pos], tokenKinds[pos])
        }
        pos++
    }

    private fun advanceToken() {
        advanceRaw()
        skipTrivia()
    }

    private fun isAtEof(): Boolean = resolveNonTriviaIndex(0) >= totalTokens || peekKind() == CTokenKind.EOF
    private fun peekKindRaw(): Int = if (pos < totalTokens) tokenKinds[pos] else CTokenKind.EOF
    private fun peekStartRaw(): Int = if (pos < totalTokens) tokenStarts[pos] else doc.length
    private fun peekEndRaw(): Int = if (pos < totalTokens) tokenEnds[pos] else doc.length
    private fun peekRangeRaw(): TextRange = if (pos < totalTokens) TextRange.of(tokenStarts[pos], tokenEnds[pos]) else TextRange.of(doc.length, doc.length)
    private fun sliceRaw(): String = if (pos < totalTokens) text.substring(tokenStarts[pos], tokenEnds[pos]) else ""
    private fun internRaw(): String = if (pos < totalTokens) interner.intern(text, tokenStarts[pos], tokenEnds[pos]) else ""

    private fun peekKind(offset: Int = 0): Int {
        val idx = resolveNonTriviaIndex(offset)
        return if (idx < totalTokens) tokenKinds[idx] else CTokenKind.EOF
    }

    private fun peekStart(offset: Int = 0): Int {
        val idx = resolveNonTriviaIndex(offset)
        return if (idx < totalTokens) tokenStarts[idx] else doc.length
    }

    private fun peekEnd(offset: Int = 0): Int {
        val idx = resolveNonTriviaIndex(offset)
        return if (idx < totalTokens) tokenEnds[idx] else doc.length
    }

    private fun peekRange(offset: Int = 0): TextRange {
        val idx = resolveNonTriviaIndex(offset)
        return if (idx < totalTokens) TextRange.of(tokenStarts[idx], tokenEnds[idx]) else TextRange.of(doc.length, doc.length)
    }

    private fun previousEnd(): Int {
        var i = (pos - 1).coerceAtMost(totalTokens - 1)
        while (i >= 0) {
            val k = tokenKinds[i]
            if (k != CTokenKind.WHITESPACE && k != CTokenKind.NEWLINE && k != CTokenKind.EOF) {
                return tokenEnds[i]
            }
            i--
        }
        return 0
    }

    private fun resolveNonTriviaIndex(offset: Int): Int {
        var idx = pos
        var rem = offset
        while (idx < totalTokens) {
            val k = tokenKinds[idx]
            if (k == CTokenKind.COMMENT || k == CTokenKind.DOC_COMMENT || k == CTokenKind.WHITESPACE || k == CTokenKind.NEWLINE) {
                idx++
                continue
            }
            if (rem == 0) return idx
            rem--
            idx++
        }
        return totalTokens
    }

    private fun kw(keyword: String): Boolean = isKeywordAt(0, keyword)

    private fun isKeywordAt(offset: Int, keyword: String): Boolean {
        val idx = resolveNonTriviaIndex(offset)
        if (idx >= totalTokens) return false
        return KeywordMatcher.equalsRange(text, tokenStarts[idx], tokenEnds[idx], keyword)
    }

    private fun sliceCurrent(): String {
        val idx = resolveNonTriviaIndex(0)
        return if (idx < totalTokens) text.substring(tokenStarts[idx], tokenEnds[idx]) else ""
    }

    private fun internCurrent(): String = internAt(0)

    private fun internAt(offset: Int): String {
        val idx = resolveNonTriviaIndex(offset)
        return if (idx < totalTokens) interner.intern(text, tokenStarts[idx], tokenEnds[idx]) else ""
    }

    private fun safeSlice(start: Int, end: Int): String {
        val s = start.coerceIn(0, text.length)
        val e = end.coerceIn(s, text.length)
        return text.substring(s, e)
    }

    private fun reportError(range: TextRange, code: String, message: String) {
        if (diagnostics.size < options.maxDiagnostics) {
            diagnostics.add(AstDiagnostic(range, AstDiagnosticSeverity.ERROR, code, message))
        }
    }

    private fun startCst(kind: Int, startOffset: Int): Boolean {
        val builder = cst ?: return false
        builder.startNode(kind, startOffset.coerceIn(0, doc.length))
        cstDepth++
        return true
    }

    private fun finishCst(opened: Boolean, endOffset: Int) {
        if (!opened) return
        val builder = cst ?: return
        if (cstDepth > 1) {
            builder.finishNode(endOffset.coerceIn(0, doc.length))
            cstDepth--
        }
    }
}

internal class CIncrementalSession(
    initialDoc: SourceDocument,
    private val options: AstParseOptions
) : AstIncrementalSession {
    private var lineStates: Array<AstLineLexState> = computeStates(initialDoc)
    override var currentResult: AstParseResult = parseDoc(initialDoc)
        private set

    override fun applyEdit(edit: AstIncrementalEdit): AstParseResult {
        val oldDoc = currentResult.document
        val dirtyLine = (oldDoc.positionAt(edit.startOffset.coerceAtMost(oldDoc.length)).line - 1).coerceAtLeast(0)
        val updated = edit.applyTo(oldDoc.text)
        val newDoc = SourceDocument(oldDoc.path, updated)
        lineStates = recomputeStatesFrom(newDoc, dirtyLine, lineStates)
        currentResult = parseDoc(newDoc)
        return currentResult
    }

    override fun replaceDocument(text: String): AstParseResult {
        val newDoc = SourceDocument(currentResult.document.path, text)
        lineStates = computeStates(newDoc)
        currentResult = parseDoc(newDoc)
        return currentResult
    }

    private fun computeStates(doc: SourceDocument): Array<AstLineLexState> =
        recomputeStatesFrom(doc, 0, emptyArray())

    private fun recomputeStatesFrom(
        doc: SourceDocument,
        startLine: Int,
        prevStates: Array<AstLineLexState>
    ): Array<AstLineLexState> {
        val count = doc.lineCount.coerceAtLeast(1)
        val out = Array(count) { idx ->
            if (idx < startLine && idx < prevStates.size) prevStates[idx] else AstLineLexState(idx, 0L, 0)
        }
        var prev: AstLineLexState? = if (startLine > 0 && startLine - 1 < out.size) out[startLine - 1] else null
        val lineLexer = CLexer(doc.text)
        for (i in startLine until count) {
            val res = lineLexer.tokenizeLineRange(doc, i, i, prev)
            out[i] = res.endState
            prev = res.endState
        }
        return out
    }

    private fun parseDoc(doc: SourceDocument): AstParseResult {
        val lexer = CLexer(doc.text, options.maxDiagnostics, options.budgetCheck)
        val tokens = lexer.tokenizeAll()
        return CParser(doc, tokens, options, lexer.diagnosticsList ?: emptyList()).parseProgram()
    }
}
