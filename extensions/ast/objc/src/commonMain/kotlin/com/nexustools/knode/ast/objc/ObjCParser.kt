package com.nexustools.knode.ast.objc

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

internal class ObjCParser(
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
            cst.startNode(ObjCSyntaxKind.TRANSLATION_UNIT, 0)
            cstDepth++
        }

        collectBracketPairsAndCommentFolds()

        val decls = mutableListOf<ObjCAstNode>()
        val importGroup = mutableListOf<TextRange>()

        while (!isAtEof()) {
            skipTrivia()
            if (isAtEof()) break
            val node = parseTopLevelItem()
            decls.add(node)
            if (node is ObjCAstNode.ImportDirective) {
                importGroup.add(node.range)
            } else if (importGroup.size >= 2) {
                addFoldingIfMultiline(importGroup.first().start, importGroup.last().end, AstFoldingKind.IMPORTS)
                importGroup.clear()
            } else {
                importGroup.clear()
            }
        }
        if (importGroup.size >= 2) {
            addFoldingIfMultiline(importGroup.first().start, importGroup.last().end, AstFoldingKind.IMPORTS)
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

        val program = AstProgram(doc, AstLanguageId.OBJC, decls)
        val structural = AstStructuralInfo(
            foldingRanges = foldingRanges,
            bracketPairs = bracketPairs,
            outlineSymbols = buildOutlineSymbols(decls),
            imports = imports
        )
        return AstParseResult(
            languageId = AstLanguageId.OBJC,
            document = doc,
            program = program,
            tokens = tokens,
            syntaxTree = cst?.build(),
            diagnostics = diagnostics,
            structuralInfo = structural
        )
    }

    private fun parseTopLevelItem(): ObjCAstNode {
        if (peekKind() == ObjCTokenKind.PREPROCESSOR_DIRECTIVE) {
            return parsePreprocessorDirective()
        }
        if (peekKind() == ObjCTokenKind.AT_KEYWORD) {
            return when {
                kw("@import") -> parseModuleImport()
                kw("@interface") -> parseInterfaceDecl()
                kw("@implementation") -> parseImplementationDecl()
                kw("@protocol") -> parseProtocolDecl()
                kw("@end") -> {
                    val r = peekRange()
                    reportError(r, "OBJC_UNEXPECTED_END", "Unexpected '@end' at top level")
                    advanceToken()
                    ObjCAstNode.ErrorNode("Unexpected '@end'", r)
                }
                kw("@class") || kw("@compatibility_alias") -> parseSimpleStatement(sliceCurrent())
                else -> parseSimpleStatement(sliceCurrent())
            }
        }
        if (kw("struct") || kw("union") || kw("enum")) {
            return parseStructOrEnumDecl()
        }
        if (peekKind() == ObjCTokenKind.RBRACE) {
            val r = peekRange()
            reportError(r, "OBJC_UNEXPECTED_RBRACE", "Unexpected '}'")
            advanceToken()
            return ObjCAstNode.ErrorNode("Unexpected '}'", r)
        }
        return parseCFunctionOrStatement()
    }

    private fun parseModuleImport(): ObjCAstNode.ImportDirective {
        val start = peekStart()
        val cstOpen = startCst(ObjCSyntaxKind.MODULE_IMPORT, start)
        advanceToken() // '@import'
        val modStart = peekStart()
        var modEnd = modStart
        while (!isAtEof() && peekKind() != ObjCTokenKind.SEMICOLON) {
            modEnd = peekEnd()
            advanceToken()
        }
        val specifier = safeSlice(modStart, modEnd).trim()
        if (peekKind() == ObjCTokenKind.SEMICOLON) advanceToken()
        val fullRange = TextRange.of(start, previousEnd().coerceAtLeast(modEnd))
        finishCst(cstOpen, fullRange.end)
        if (specifier.isNotEmpty()) {
            imports.add(AstImportRef(specifier = specifier, range = fullRange))
        }
        return ObjCAstNode.ImportDirective(specifier, isModuleImport = true, isSystemHeader = true, range = fullRange)
    }

    private fun parseInterfaceDecl(): ObjCAstNode.InterfaceDecl {
        val start = peekStart()
        val cstOpen = startCst(ObjCSyntaxKind.INTERFACE_DECL, start)
        advanceToken() // '@interface'

        var className = "<anonymous>"
        var nameRange = TextRange.of(peekStart(), peekStart())
        if (peekKind() == ObjCTokenKind.IDENTIFIER) {
            className = internCurrent()
            nameRange = peekRange()
            advanceToken()
        }

        // Lightweight generics: `<__covariant ObjectType : id<Proto>>`
        val typeParams = if (peekKind() == ObjCTokenKind.LT) parseAngleList() else emptyList()

        // Category or class extension: `(CategoryName)` or `()`
        var categoryName: String? = null
        if (peekKind() == ObjCTokenKind.LPAREN) {
            advanceToken()
            val cStart = peekStart()
            var cEnd = cStart
            while (!isAtEof() && peekKind() != ObjCTokenKind.RPAREN) {
                cEnd = peekEnd()
                advanceToken()
            }
            categoryName = safeSlice(cStart, cEnd).trim()
            if (peekKind() == ObjCTokenKind.RPAREN) advanceToken()
        }

        var superClass: String? = null
        var firstAngleList: List<String> = emptyList()
        if (peekKind() == ObjCTokenKind.COLON) {
            advanceToken()
            if (peekKind() == ObjCTokenKind.IDENTIFIER) {
                superClass = internCurrent()
                advanceToken()
                if (peekKind() == ObjCTokenKind.LT) {
                    firstAngleList = parseAngleList()
                }
            }
        }

        val protocols = if (peekKind() == ObjCTokenKind.LT) parseAngleList() else firstAngleList

        // Optional ivar block `{ ... }`
        if (peekKind() == ObjCTokenKind.LBRACE) {
            skipBracedBlock()
        }

        val members = parseObjCContainerMembers()
        val endOffset = previousEnd().coerceAtLeast(nameRange.end)
        finishCst(cstOpen, endOffset)
        addFoldingIfMultiline(start, endOffset, AstFoldingKind.CLASS)
        return ObjCAstNode.InterfaceDecl(
            className = className,
            nameRange = nameRange,
            superClass = superClass,
            categoryName = categoryName,
            typeParams = typeParams,
            protocols = protocols,
            members = members,
            range = TextRange.of(start, endOffset)
        )
    }

    private fun parseImplementationDecl(): ObjCAstNode.ImplementationDecl {
        val start = peekStart()
        val cstOpen = startCst(ObjCSyntaxKind.IMPLEMENTATION_DECL, start)
        advanceToken() // '@implementation'

        var className = "<anonymous>"
        var nameRange = TextRange.of(peekStart(), peekStart())
        if (peekKind() == ObjCTokenKind.IDENTIFIER) {
            className = internCurrent()
            nameRange = peekRange()
            advanceToken()
        }

        var categoryName: String? = null
        if (peekKind() == ObjCTokenKind.LPAREN) {
            advanceToken()
            val cStart = peekStart()
            var cEnd = cStart
            while (!isAtEof() && peekKind() != ObjCTokenKind.RPAREN) {
                cEnd = peekEnd()
                advanceToken()
            }
            categoryName = safeSlice(cStart, cEnd).trim()
            if (peekKind() == ObjCTokenKind.RPAREN) advanceToken()
        }

        if (peekKind() == ObjCTokenKind.LBRACE) {
            skipBracedBlock()
        }

        val members = parseObjCContainerMembers()
        val endOffset = previousEnd().coerceAtLeast(nameRange.end)
        finishCst(cstOpen, endOffset)
        addFoldingIfMultiline(start, endOffset, AstFoldingKind.CLASS)
        return ObjCAstNode.ImplementationDecl(className, nameRange, categoryName, members, TextRange.of(start, endOffset))
    }

    private fun parseProtocolDecl(): ObjCAstNode {
        val start = peekStart()
        val cstOpen = startCst(ObjCSyntaxKind.PROTOCOL_DECL, start)
        advanceToken() // '@protocol'

        var name = "<anonymous>"
        var nameRange = TextRange.of(peekStart(), peekStart())
        if (peekKind() == ObjCTokenKind.IDENTIFIER) {
            name = internCurrent()
            nameRange = peekRange()
            advanceToken()
        }

        // Forward declaration: `@protocol Foo, Bar;`
        if (peekKind() == ObjCTokenKind.SEMICOLON || peekKind() == ObjCTokenKind.COMMA) {
            while (!isAtEof() && peekKind() != ObjCTokenKind.SEMICOLON) advanceToken()
            if (peekKind() == ObjCTokenKind.SEMICOLON) advanceToken()
            val endOff = previousEnd().coerceAtLeast(nameRange.end)
            finishCst(cstOpen, endOff)
            return ObjCAstNode.Statement("forward_protocol", safeSlice(start, endOff).trim(), TextRange.of(start, endOff))
        }

        val inherited = if (peekKind() == ObjCTokenKind.LT) parseAngleList() else emptyList()
        val members = parseObjCContainerMembers()
        val endOffset = previousEnd().coerceAtLeast(nameRange.end)
        finishCst(cstOpen, endOffset)
        addFoldingIfMultiline(start, endOffset, AstFoldingKind.CLASS)
        return ObjCAstNode.ProtocolDecl(name, nameRange, inherited, members, TextRange.of(start, endOffset))
    }

    private fun parseObjCContainerMembers(): List<ObjCAstNode> {
        val members = mutableListOf<ObjCAstNode>()
        while (!isAtEof()) {
            if (peekKind() == ObjCTokenKind.AT_KEYWORD && kw("@end")) {
                advanceToken()
                break
            }
            if (peekKind() == ObjCTokenKind.PREPROCESSOR_DIRECTIVE) {
                members.add(parsePreprocessorDirective())
                continue
            }
            if (peekKind() == ObjCTokenKind.AT_KEYWORD) {
                when {
                    kw("@property") -> members.add(parsePropertyDecl())
                    kw("@optional") || kw("@required") -> {
                        val r = peekRange()
                        val kwName = sliceCurrent()
                        advanceToken()
                        members.add(ObjCAstNode.Statement("visibility", kwName, r))
                    }
                    else -> members.add(parseSimpleStatement(sliceCurrent()))
                }
                continue
            }
            if (peekKind() == ObjCTokenKind.MINUS || peekKind() == ObjCTokenKind.PLUS) {
                members.add(parseObjCMethodDecl())
                continue
            }
            members.add(parseCFunctionOrStatement())
        }
        return members
    }

    private fun parsePropertyDecl(): ObjCAstNode.PropertyDecl {
        val start = peekStart()
        val cstOpen = startCst(ObjCSyntaxKind.PROPERTY_DECL, start)
        advanceToken() // '@property'
        val attrs = mutableListOf<String>()
        if (peekKind() == ObjCTokenKind.LPAREN) {
            advanceToken()
            var aStart = peekStart()
            var aEnd = aStart
            var depth = 1
            while (!isAtEof() && depth > 0) {
                val k = peekKind()
                if (k == ObjCTokenKind.LPAREN) depth++
                else if (k == ObjCTokenKind.RPAREN) {
                    depth--
                    if (depth == 0) {
                        val attr = safeSlice(aStart, aEnd).trim()
                        if (attr.isNotEmpty()) attrs.add(attr)
                        advanceToken()
                        break
                    }
                } else if (k == ObjCTokenKind.COMMA && depth == 1) {
                    val attr = safeSlice(aStart, aEnd).trim()
                    if (attr.isNotEmpty()) attrs.add(attr)
                    advanceToken()
                    aStart = peekStart()
                    aEnd = aStart
                    continue
                }
                aEnd = peekEnd()
                advanceToken()
            }
        }
        val typeStart = peekStart()
        var propName = "<anonymous>"
        var propRange = TextRange.of(typeStart, typeStart)
        var parenDepth = 0
        while (!isAtEof() && peekKind() != ObjCTokenKind.SEMICOLON) {
            val k = peekKind()
            if (k == ObjCTokenKind.LPAREN) parenDepth++
            else if (k == ObjCTokenKind.RPAREN && parenDepth > 0) parenDepth--
            else if (k == ObjCTokenKind.IDENTIFIER && parenDepth == 0) {
                propName = internCurrent()
                propRange = peekRange()
            }
            advanceToken()
        }
        if (peekKind() == ObjCTokenKind.SEMICOLON) advanceToken()
        val endOffset = previousEnd().coerceAtLeast(propRange.end)
        finishCst(cstOpen, endOffset)
        return ObjCAstNode.PropertyDecl(
            name = propName,
            nameRange = propRange,
            attributes = attrs,
            typeText = safeSlice(typeStart, propRange.start.coerceAtLeast(typeStart)).trim(),
            range = TextRange.of(start, endOffset)
        )
    }

    private fun parseObjCMethodDecl(): ObjCAstNode.MethodDecl {
        val start = peekStart()
        val cstOpen = startCst(ObjCSyntaxKind.METHOD_DECL, start)
        val isClassMethod = peekKind() == ObjCTokenKind.PLUS
        advanceToken() // '-' or '+'

        var returnType = "id"
        if (peekKind() == ObjCTokenKind.LPAREN) {
            advanceToken()
            val rtStart = peekStart()
            var rtEnd = rtStart
            var depth = 1
            while (!isAtEof() && depth > 0) {
                val k = peekKind()
                if (k == ObjCTokenKind.LPAREN) depth++
                else if (k == ObjCTokenKind.RPAREN) {
                    depth--
                    if (depth == 0) {
                        advanceToken()
                        break
                    }
                }
                rtEnd = peekEnd()
                advanceToken()
            }
            returnType = safeSlice(rtStart, rtEnd).trim().ifEmpty { "id" }
        }

        val selectorBuilder = StringBuilder()
        var selStart = -1
        var selEnd = -1
        val params = mutableListOf<ObjCAstNode.MethodParameter>()

        while (!isAtEof() && peekKind() != ObjCTokenKind.SEMICOLON && peekKind() != ObjCTokenKind.LBRACE) {
            if (peekKind() == ObjCTokenKind.AT_KEYWORD && kw("@end")) break
            if (peekKind() == ObjCTokenKind.COMMA) {
                // Variadic `, ...`
                advanceToken()
                continue
            }
            if (peekKind() == ObjCTokenKind.ELLIPSIS) {
                advanceToken()
                continue
            }
            if (peekKind() == ObjCTokenKind.IDENTIFIER || peekKind() == ObjCTokenKind.KEYWORD || peekKind() == ObjCTokenKind.TYPE_KEYWORD) {
                val partStart = peekStart()
                val partName = sliceCurrent()
                val partEnd = peekEnd()
                if (selStart < 0) selStart = partStart
                selEnd = partEnd
                advanceToken()
                if (peekKind() == ObjCTokenKind.COLON) {
                    selEnd = peekEnd()
                    advanceToken()
                    selectorBuilder.append(partName).append(':')
                    var pType = "id"
                    if (peekKind() == ObjCTokenKind.LPAREN) {
                        advanceToken()
                        val ptStart = peekStart()
                        var ptEnd = ptStart
                        var depth = 1
                        while (!isAtEof() && depth > 0) {
                            val k = peekKind()
                            if (k == ObjCTokenKind.LPAREN) depth++
                            else if (k == ObjCTokenKind.RPAREN) {
                                depth--
                                if (depth == 0) {
                                    advanceToken()
                                    break
                                }
                            }
                            ptEnd = peekEnd()
                            advanceToken()
                        }
                        pType = safeSlice(ptStart, ptEnd).trim().ifEmpty { "id" }
                    }
                    var pName = ""
                    var pEnd = previousEnd()
                    if (peekKind() == ObjCTokenKind.IDENTIFIER) {
                        pName = internCurrent()
                        pEnd = peekEnd()
                        advanceToken()
                    }
                    params.add(ObjCAstNode.MethodParameter(partName, pType, pName, TextRange.of(partStart, pEnd.coerceAtLeast(partStart))))
                } else {
                    selectorBuilder.append(partName)
                }
            } else if (peekKind() == ObjCTokenKind.COLON) {
                // Anonymous selector part `:(Type)name`
                advanceToken()
                selectorBuilder.append(':')
                if (peekKind() == ObjCTokenKind.LPAREN) skipBalancedParens()
                if (peekKind() == ObjCTokenKind.IDENTIFIER) advanceToken()
            } else {
                advanceToken()
            }
        }

        val body = if (peekKind() == ObjCTokenKind.LBRACE) {
            parseBlockStmt()
        } else {
            if (peekKind() == ObjCTokenKind.SEMICOLON) advanceToken()
            null
        }
        val selector = selectorBuilder.toString().ifEmpty { "<anonymous>" }
        val selRange = if (selStart >= 0) TextRange.of(selStart, selEnd.coerceAtLeast(selStart)) else TextRange.of(start, start + 1)
        val endOffset = (body?.range?.end ?: previousEnd()).coerceAtLeast(selRange.end)
        finishCst(cstOpen, endOffset)
        addFoldingIfMultiline(start, endOffset, AstFoldingKind.FUNCTION)
        return ObjCAstNode.MethodDecl(selector, selRange, isClassMethod, returnType, params, body, TextRange.of(start, endOffset))
    }

    private fun parseStructOrEnumDecl(): ObjCAstNode {
        val start = peekStart()
        val declKind = sliceCurrent()
        advanceToken()
        var name: String? = null
        var nameRange: TextRange? = null
        if (peekKind() == ObjCTokenKind.IDENTIFIER) {
            name = internCurrent()
            nameRange = peekRange()
            advanceToken()
        }
        if (peekKind() == ObjCTokenKind.LBRACE) {
            skipBracedBlock()
        }
        if (peekKind() == ObjCTokenKind.SEMICOLON) advanceToken()
        val endOffset = previousEnd().coerceAtLeast(start)
        addFoldingIfMultiline(start, endOffset, AstFoldingKind.CLASS)
        return ObjCAstNode.StructOrEnumDecl(name, nameRange, declKind, TextRange.of(start, endOffset))
    }

    private fun parseCFunctionOrStatement(): ObjCAstNode {
        val start = peekStart()
        var name = ""
        var nameRange = TextRange.of(start, start)
        while (!isAtEof()) {
            val k = peekKind()
            if (k == ObjCTokenKind.SEMICOLON || k == ObjCTokenKind.LBRACE || k == ObjCTokenKind.LPAREN || k == ObjCTokenKind.ASSIGN) {
                break
            }
            if (k == ObjCTokenKind.AT_KEYWORD && kw("@end")) break
            if (k == ObjCTokenKind.IDENTIFIER) {
                name = internCurrent()
                nameRange = peekRange()
            }
            advanceToken()
        }
        if (peekKind() == ObjCTokenKind.LPAREN && name.isNotEmpty()) {
            val cstOpen = startCst(ObjCSyntaxKind.FUNCTION_DECL, start)
            val retType = safeSlice(start, nameRange.start.coerceAtLeast(start)).trim()
            skipBalancedParens()
            val body = if (peekKind() == ObjCTokenKind.LBRACE) parseBlockStmt() else {
                if (peekKind() == ObjCTokenKind.SEMICOLON) advanceToken()
                null
            }
            val endOffset = (body?.range?.end ?: previousEnd()).coerceAtLeast(nameRange.end)
            finishCst(cstOpen, endOffset)
            addFoldingIfMultiline(start, endOffset, AstFoldingKind.FUNCTION)
            return ObjCAstNode.FunctionDecl(name, nameRange, retType, body, TextRange.of(start, endOffset))
        }
        while (!isAtEof() && peekKind() != ObjCTokenKind.SEMICOLON && peekKind() != ObjCTokenKind.LBRACE) {
            if (peekKind() == ObjCTokenKind.AT_KEYWORD && kw("@end")) break
            advanceToken()
        }
        if (peekKind() == ObjCTokenKind.LBRACE) parseBlockStmt()
        else if (peekKind() == ObjCTokenKind.SEMICOLON) advanceToken()
        val endOffset = previousEnd().coerceAtLeast(start)
        return ObjCAstNode.Statement("stmt", safeSlice(start, endOffset).trim(), TextRange.of(start, endOffset))
    }

    private fun parseBlockStmt(): ObjCAstNode.BlockStmt {
        val start = peekStart()
        val cstOpen = startCst(ObjCSyntaxKind.BLOCK, start)
        advanceToken() // '{'
        val stmts = mutableListOf<ObjCAstNode>()
        while (!isAtEof() && peekKind() != ObjCTokenKind.RBRACE) {
            stmts.add(parseStatementInBlock())
        }
        if (peekKind() == ObjCTokenKind.RBRACE) advanceToken()
        else reportError(peekRange(), "OBJC_UNCLOSED_BLOCK", "Expected '}' to close block")
        val endOffset = previousEnd().coerceAtLeast(start)
        finishCst(cstOpen, endOffset)
        addFoldingIfMultiline(start, endOffset, AstFoldingKind.BLOCK)
        return ObjCAstNode.BlockStmt(stmts, TextRange.of(start, endOffset))
    }

    private fun parseStatementInBlock(): ObjCAstNode {
        if (peekKind() == ObjCTokenKind.PREPROCESSOR_DIRECTIVE) {
            return parsePreprocessorDirective()
        }
        if (peekKind() == ObjCTokenKind.LBRACE) {
            return parseBlockStmt()
        }
        val start = peekStart()
        val cstOpen = startCst(ObjCSyntaxKind.STATEMENT, start)
        var depth = 0
        while (!isAtEof()) {
            val k = peekKind()
            if (depth == 0 && k == ObjCTokenKind.SEMICOLON) {
                advanceToken()
                break
            }
            if (depth == 0 && k == ObjCTokenKind.RBRACE) break
            if (k == ObjCTokenKind.LBRACE) {
                // Parses ^block bodies, @try { ... }, @autoreleasepool { ... }, etc.
                parseBlockStmt()
                if (depth == 0 && (peekKind() == ObjCTokenKind.SEMICOLON || (!kw("@catch") && !kw("@finally") && !kw("else")))) {
                    if (peekKind() == ObjCTokenKind.SEMICOLON) advanceToken()
                    if (depth == 0) break
                }
                continue
            }
            if (k == ObjCTokenKind.LPAREN || k == ObjCTokenKind.LBRACKET) depth++
            else if ((k == ObjCTokenKind.RPAREN || k == ObjCTokenKind.RBRACKET) && depth > 0) depth--
            advanceToken()
        }
        val endOffset = previousEnd().coerceAtLeast(start)
        finishCst(cstOpen, endOffset)
        return ObjCAstNode.Statement("stmt", safeSlice(start, endOffset).trim(), TextRange.of(start, endOffset))
    }

    private fun parseSimpleStatement(stmtKind: String): ObjCAstNode.Statement {
        val start = peekStart()
        val startPos = pos
        val cstOpen = startCst(ObjCSyntaxKind.STATEMENT, start)
        while (!isAtEof() && peekKind() != ObjCTokenKind.SEMICOLON) {
            if (pos > startPos && peekKind() == ObjCTokenKind.AT_KEYWORD && kw("@end")) break
            if (peekKind() == ObjCTokenKind.LBRACE) {
                parseBlockStmt()
                break
            }
            advanceToken()
        }
        if (peekKind() == ObjCTokenKind.SEMICOLON) advanceToken()
        val endOffset = previousEnd().coerceAtLeast(start)
        finishCst(cstOpen, endOffset)
        return ObjCAstNode.Statement(stmtKind, safeSlice(start, endOffset).trim(), TextRange.of(start, endOffset))
    }

    private fun parsePreprocessorDirective(): ObjCAstNode {
        val start = peekStart()
        val cstOpen = startCst(ObjCSyntaxKind.PREPROCESSOR, start)
        val dirRaw = sliceCurrent()
        val dirName = dirRaw.removePrefix("#").trim()
        advanceRaw()

        if (dirName == "if" || dirName == "ifdef" || dirName == "ifndef") {
            if (ppIfTop < ppIfStack.size) ppIfStack[ppIfTop++] = start
        } else if (dirName == "endif" && ppIfTop > 0) {
            val openOff = ppIfStack[--ppIfTop]
            addFoldingIfMultiline(openOff, findLineEndOffset(), AstFoldingKind.REGION)
        }

        var headerPath: String? = null
        var isSys = false
        val bodyStart = peekStartRaw()
        var bodyEnd = bodyStart
        while (!isAtEof() && peekKindRaw() != ObjCTokenKind.NEWLINE) {
            if (peekKindRaw() == ObjCTokenKind.PREPROCESSOR_HEADER && headerPath == null) {
                val rawH = sliceRaw()
                isSys = rawH.startsWith("<")
                headerPath = rawH.trim('<', '>', '"')
            }
            bodyEnd = peekEndRaw()
            advanceRaw()
        }
        if (peekKindRaw() == ObjCTokenKind.NEWLINE) advanceRaw()
        val fullRange = TextRange.of(start, bodyEnd.coerceAtLeast(start + dirRaw.length))
        finishCst(cstOpen, fullRange.end)
        if ((dirName == "import" || dirName == "include") && headerPath != null) {
            imports.add(AstImportRef(specifier = headerPath, range = fullRange))
            return ObjCAstNode.ImportDirective(headerPath, isModuleImport = false, isSystemHeader = isSys, range = fullRange)
        }
        return ObjCAstNode.PreprocessorDirective(dirName, safeSlice(bodyStart, bodyEnd).trim(), fullRange)
    }

    private fun parseAngleList(): List<String> {
        val items = mutableListOf<String>()
        if (peekKind() != ObjCTokenKind.LT) return items
        advanceToken() // '<'
        var iStart = peekStart()
        var iEnd = iStart
        var depth = 1
        while (!isAtEof() && depth > 0) {
            val k = peekKind()
            if (k == ObjCTokenKind.SEMICOLON || k == ObjCTokenKind.LBRACE || (k == ObjCTokenKind.AT_KEYWORD && kw("@end"))) {
                break
            }
            if (k == ObjCTokenKind.LT) depth++
            else if (k == ObjCTokenKind.GT) {
                depth--
                if (depth == 0) {
                    val s = safeSlice(iStart, iEnd).trim()
                    if (s.isNotEmpty()) items.add(s)
                    advanceToken()
                    break
                }
            } else if (k == ObjCTokenKind.RSHIFT) {
                depth -= 2
                if (depth <= 0) {
                    val s = safeSlice(iStart, iEnd).trim()
                    if (s.isNotEmpty()) items.add(s)
                    advanceToken()
                    break
                }
            } else if (k == ObjCTokenKind.COMMA && depth == 1) {
                val s = safeSlice(iStart, iEnd).trim()
                if (s.isNotEmpty()) items.add(s)
                advanceToken()
                iStart = peekStart()
                iEnd = iStart
                continue
            }
            iEnd = peekEnd()
            advanceToken()
        }
        return items
    }

    private fun skipBalancedParens() {
        if (peekKind() != ObjCTokenKind.LPAREN) return
        var depth = 0
        while (!isAtEof()) {
            val k = peekKind()
            if (k == ObjCTokenKind.LPAREN) depth++
            else if (k == ObjCTokenKind.RPAREN) {
                depth--
                advanceToken()
                if (depth <= 0) return
                continue
            }
            advanceToken()
        }
    }

    private fun skipBracedBlock() {
        if (peekKind() != ObjCTokenKind.LBRACE) return
        var depth = 0
        while (!isAtEof()) {
            val k = peekKind()
            if (k == ObjCTokenKind.LBRACE) depth++
            else if (k == ObjCTokenKind.RBRACE) {
                depth--
                advanceToken()
                if (depth <= 0) return
                continue
            }
            advanceToken()
        }
    }

    private fun buildOutlineSymbols(nodes: List<ObjCAstNode>): List<AstOutlineSymbol> {
        val result = mutableListOf<AstOutlineSymbol>()
        for (node in nodes) {
            when (node) {
                is ObjCAstNode.InterfaceDecl -> {
                    val displayName = if (node.categoryName != null) "${node.className}(${node.categoryName})" else node.className
                    result.add(
                        AstOutlineSymbol(
                            name = displayName,
                            detail = node.superClass,
                            kind = AstOutlineSymbolKind.CLASS,
                            range = node.range,
                            selectionRange = node.nameRange,
                            children = buildOutlineSymbols(node.members)
                        )
                    )
                }
                is ObjCAstNode.ImplementationDecl -> {
                    val displayName = if (node.categoryName != null) "${node.className}(${node.categoryName})" else node.className
                    result.add(
                        AstOutlineSymbol(
                            name = displayName,
                            detail = "@implementation",
                            kind = AstOutlineSymbolKind.CLASS,
                            range = node.range,
                            selectionRange = node.nameRange,
                            children = buildOutlineSymbols(node.members)
                        )
                    )
                }
                is ObjCAstNode.ProtocolDecl -> result.add(
                    AstOutlineSymbol(
                        name = node.name,
                        detail = "@protocol",
                        kind = AstOutlineSymbolKind.PROTOCOL,
                        range = node.range,
                        selectionRange = node.nameRange,
                        children = buildOutlineSymbols(node.members)
                    )
                )
                is ObjCAstNode.PropertyDecl -> result.add(
                    AstOutlineSymbol(node.name, node.typeText, AstOutlineSymbolKind.PROPERTY, node.range, node.nameRange)
                )
                is ObjCAstNode.MethodDecl -> result.add(
                    AstOutlineSymbol(
                        name = node.selector,
                        detail = "${if (node.isClassMethod) "+" else "-"} (${node.returnType})",
                        kind = AstOutlineSymbolKind.METHOD,
                        range = node.range,
                        selectionRange = node.selectorRange
                    )
                )
                is ObjCAstNode.FunctionDecl -> result.add(
                    AstOutlineSymbol(node.name, node.returnType, AstOutlineSymbolKind.FUNCTION, node.range, node.nameRange)
                )
                is ObjCAstNode.StructOrEnumDecl -> if (node.name != null && node.nameRange != null) {
                    val kind = if (node.declKind == "enum") AstOutlineSymbolKind.ENUM else AstOutlineSymbolKind.STRUCT
                    result.add(AstOutlineSymbol(node.name, node.declKind, kind, node.range, node.nameRange))
                }
                else -> Unit
            }
        }
        return result
    }

    private fun collectBracketPairsAndCommentFolds() {
        var stack = IntArray(128)
        var kinds = IntArray(128)
        var stackTop = 0
        val count = totalTokens
        for (i in 0 until count) {
            val k = tokenKinds[i]
            when (k) {
                ObjCTokenKind.LPAREN, ObjCTokenKind.LBRACKET, ObjCTokenKind.LBRACE -> {
                    if (stackTop == stack.size) {
                        stack = stack.copyOf(stack.size shl 1)
                        kinds = kinds.copyOf(kinds.size shl 1)
                    }
                    stack[stackTop] = i
                    kinds[stackTop] = k
                    stackTop++
                }
                ObjCTokenKind.RPAREN, ObjCTokenKind.RBRACKET, ObjCTokenKind.RBRACE -> {
                    val expected = when (k) {
                        ObjCTokenKind.RPAREN -> ObjCTokenKind.LPAREN
                        ObjCTokenKind.RBRACKET -> ObjCTokenKind.LBRACKET
                        else -> ObjCTokenKind.LBRACE
                    }
                    if (stackTop > 0 && kinds[stackTop - 1] == expected) {
                        stackTop--
                        val openIdx = stack[stackTop]
                        val oc = when (expected) { ObjCTokenKind.LPAREN -> '('; ObjCTokenKind.LBRACKET -> '['; else -> '{' }
                        val cc = when (k) { ObjCTokenKind.RPAREN -> ')'; ObjCTokenKind.RBRACKET -> ']'; else -> '}' }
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
                ObjCTokenKind.COMMENT, ObjCTokenKind.DOC_COMMENT -> {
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
        while (look < totalTokens && tokenKinds[look] != ObjCTokenKind.NEWLINE && tokenKinds[look] != ObjCTokenKind.EOF) {
            look++
        }
        return if (look > 0) tokenEnds[(look - 1).coerceAtLeast(0)] else doc.length
    }

    private fun skipTrivia() {
        while (pos < totalTokens) {
            val k = tokenKinds[pos]
            if (k == ObjCTokenKind.COMMENT || k == ObjCTokenKind.DOC_COMMENT || k == ObjCTokenKind.WHITESPACE || k == ObjCTokenKind.NEWLINE) {
                if (cst != null) {
                    cst.addLeaf(ObjCSyntaxKind.LEAF_TOKEN, tokenStarts[pos], tokenEnds[pos], k)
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
            cst.addLeaf(ObjCSyntaxKind.LEAF_TOKEN, tokenStarts[pos], tokenEnds[pos], tokenKinds[pos])
        }
        pos++
    }

    private fun advanceToken() {
        advanceRaw()
        skipTrivia()
    }

    private fun isAtEof(): Boolean = resolveNonTriviaIndex(0) >= totalTokens || peekKind() == ObjCTokenKind.EOF
    private fun peekKindRaw(): Int = if (pos < totalTokens) tokenKinds[pos] else ObjCTokenKind.EOF
    private fun peekStartRaw(): Int = if (pos < totalTokens) tokenStarts[pos] else doc.length
    private fun peekEndRaw(): Int = if (pos < totalTokens) tokenEnds[pos] else doc.length
    private fun sliceRaw(): String = if (pos < totalTokens) text.substring(tokenStarts[pos], tokenEnds[pos]) else ""

    private fun peekKind(offset: Int = 0): Int {
        val idx = resolveNonTriviaIndex(offset)
        return if (idx < totalTokens) tokenKinds[idx] else ObjCTokenKind.EOF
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
            if (k != ObjCTokenKind.WHITESPACE && k != ObjCTokenKind.NEWLINE && k != ObjCTokenKind.EOF) {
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
            if (k == ObjCTokenKind.COMMENT || k == ObjCTokenKind.DOC_COMMENT || k == ObjCTokenKind.WHITESPACE || k == ObjCTokenKind.NEWLINE) {
                idx++
                continue
            }
            if (rem == 0) return idx
            rem--
            idx++
        }
        return totalTokens
    }

    private fun kw(keyword: String): Boolean {
        val idx = resolveNonTriviaIndex(0)
        if (idx >= totalTokens) return false
        return KeywordMatcher.equalsRange(text, tokenStarts[idx], tokenEnds[idx], keyword)
    }

    private fun sliceCurrent(): String {
        val idx = resolveNonTriviaIndex(0)
        return if (idx < totalTokens) text.substring(tokenStarts[idx], tokenEnds[idx]) else ""
    }

    private fun internCurrent(): String {
        val idx = resolveNonTriviaIndex(0)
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

internal class ObjCIncrementalSession(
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
        val lineLexer = ObjCLexer(doc.text)
        for (i in startLine until count) {
            val res = lineLexer.tokenizeLineRange(doc, i, i, prev)
            out[i] = res.endState
            prev = res.endState
        }
        return out
    }

    private fun parseDoc(doc: SourceDocument): AstParseResult {
        val lexer = ObjCLexer(doc.text, options.maxDiagnostics, options.budgetCheck)
        val tokens = lexer.tokenizeAll()
        return ObjCParser(doc, tokens, options, lexer.diagnosticsList ?: emptyList()).parseProgram()
    }
}
