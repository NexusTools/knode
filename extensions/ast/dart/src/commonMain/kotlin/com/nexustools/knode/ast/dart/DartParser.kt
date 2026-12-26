package com.nexustools.knode.ast.dart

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
 * Recursive-descent + Pratt parser for Dart 3.7 with sound null-safety, cascades,
 * generators (`async*`/`sync*`), extension types, sealed classes, error recovery, and CST emission.
 */
internal class DartParser(
    private val doc: SourceDocument,
    private val tokens: TokenBuffer,
    private val options: AstParseOptions
) {
    private val text = doc.text
    private val interner = options.symbolInterner ?: SymbolInterner()
    private val diagnostics = ArrayList<AstDiagnostic>()
    private val comments = ArrayList<DartAstNode.CommentNode>()
    private val cst = if (options.mode == AstParseMode.LOSSLESS_CST_AND_AST) SyntaxTreeBuilder() else null

    private val tokenKinds = tokens.rawKinds()
    private val tokenStarts = tokens.rawStarts()
    private val tokenEnds = tokens.rawEnds()
    private val tokenFlags = tokens.rawFlags()
    private var tokenIdx: Int = 0
    private val tokenCount: Int = tokens.size
    private var lastNonCommentIdx: Int = -1
    private var haltOnError: Boolean = false
    private var ops: Int = 0

    init {
        skipComments()
    }

    fun parseCompilationUnit(): ParsedDartOutput {
        cst?.startNode(DartSyntaxKind.COMPILATION_UNIT, 0)
        val children = ArrayList<DartAstNode>((tokenCount ushr 4).coerceAtLeast(16))

        while (!isEof() && !haltOnError) {
            checkBudget()
            if (peekKind() == DartTokenKind.SEMI) {
                advanceToken()
                continue
            }
            val metadata = parseAnnotations()
            if (isEof()) break
            val decl = parseTopLevelDecl(metadata)
            children.add(decl)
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
        val program = AstProgram(doc, DartAstLanguagePlugin.id, children, TextRange.of(0, doc.length))
        return ParsedDartOutput(program, syntaxTree, diagnostics)
    }

    private fun parseAnnotations(): List<DartAstNode.AnnotationNode> {
        val list = ArrayList<DartAstNode.AnnotationNode>()
        while (peekKind() == DartTokenKind.AT && !haltOnError) {
            checkBudget()
            val start = currentStart()
            cst?.startNode(DartSyntaxKind.METADATA, start)
            advanceToken() // '@'
            val nameBuf = StringBuilder()
            if (isIdentifierLike(peekKind())) {
                nameBuf.append(internCurrent())
                advanceToken()
                while (peekKind() == DartTokenKind.DOT && isIdentifierLike(peekKind(1))) {
                    nameBuf.append('.')
                    advanceToken()
                    nameBuf.append(internCurrent())
                    advanceToken()
                }
            } else {
                reportError(currentRange(), "DART_EXPECTED_ANNOTATION", "Expected annotation name after '@'", listOf("identifier"))
            }
            val args = if (peekKind() == DartTokenKind.LPAREN) parseCallArgs() else emptyList()
            val end = prevEnd().coerceAtLeast(start)
            cst?.finishNode(end)
            list.add(DartAstNode.AnnotationNode(nameBuf.toString(), args, TextRange.of(start, end)))
        }
        return list
    }

    private fun parseTopLevelDecl(metadata: List<DartAstNode.AnnotationNode>): DartAstNode {
        return when (peekKind()) {
            DartTokenKind.KW_LIBRARY -> parseLibraryDirective()
            DartTokenKind.KW_IMPORT -> parseImportDirective()
            DartTokenKind.KW_EXPORT -> parseExportDirective()
            DartTokenKind.KW_PART -> parsePartDirective()
            DartTokenKind.KW_TYPEDEF -> parseTypedefDecl(metadata)
            DartTokenKind.KW_ENUM -> parseEnumDecl(metadata)
            DartTokenKind.KW_EXTENSION -> {
                if (peekKind(1) == DartTokenKind.KW_TYPE) {
                    parseExtensionTypeDecl(metadata)
                } else {
                    parseExtensionDecl(metadata)
                }
            }
            DartTokenKind.KW_MIXIN -> {
                if (isClassDeclarationAhead()) parseClassDecl(metadata) else parseMixinDecl(metadata)
            }
            DartTokenKind.KW_CLASS, DartTokenKind.KW_ABSTRACT, DartTokenKind.KW_BASE,
            DartTokenKind.KW_FINAL, DartTokenKind.KW_INTERFACE, DartTokenKind.KW_SEALED -> {
                if (isClassDeclarationAhead()) {
                    parseClassDecl(metadata)
                } else if (peekKind() == DartTokenKind.KW_BASE && peekKind(1) == DartTokenKind.KW_MIXIN) {
                    parseMixinDecl(metadata)
                } else {
                    parseFunctionOrVarDecl(metadata, isMember = false, ownerClassName = null)
                }
            }
            else -> parseFunctionOrVarDecl(metadata, isMember = false, ownerClassName = null)
        }
    }

    private fun isClassDeclarationAhead(): Boolean {
        var offset = 0
        while (offset < 6) {
            val k = peekKind(offset)
            if (k == DartTokenKind.KW_CLASS) return true
            if (k != DartTokenKind.KW_ABSTRACT && k != DartTokenKind.KW_BASE &&
                k != DartTokenKind.KW_FINAL && k != DartTokenKind.KW_INTERFACE &&
                k != DartTokenKind.KW_SEALED && k != DartTokenKind.KW_MIXIN
            ) {
                return false
            }
            offset++
        }
        return false
    }

    private fun parseLibraryDirective(): DartAstNode.LibraryDirective {
        val start = currentStart()
        cst?.startNode(DartSyntaxKind.DIRECTIVE, start)
        advanceToken() // 'library'
        val name = if (peekKind() != DartTokenKind.SEMI) parseDottedName() else null
        expectKind(DartTokenKind.SEMI, "DART_EXPECTED_SEMI", "Expected ';' after library directive", ";")
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return DartAstNode.LibraryDirective(name, TextRange.of(start, end))
    }

    private fun parseImportDirective(): DartAstNode.ImportDirective {
        val start = currentStart()
        cst?.startNode(DartSyntaxKind.DIRECTIVE, start)
        advanceToken() // 'import'
        val uriRange = currentRange()
        val uri = readStringLiteralValue()
        var isDeferred = false
        var alias: String? = null
        var aliasRange: TextRange? = null
        if (peekKind() == DartTokenKind.KW_DEFERRED) {
            isDeferred = true
            advanceToken()
        }
        if (peekKind() == DartTokenKind.KW_AS) {
            advanceToken()
            if (isIdentifierLike(peekKind())) {
                aliasRange = currentRange()
                alias = internCurrent()
                advanceToken()
            }
        }
        val (shows, hides) = parseCombinators()
        expectKind(DartTokenKind.SEMI, "DART_EXPECTED_SEMI", "Expected ';' after import directive", ";")
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return DartAstNode.ImportDirective(uri, uriRange, isDeferred, alias, aliasRange, shows, hides, TextRange.of(start, end))
    }

    private fun parseExportDirective(): DartAstNode.ExportDirective {
        val start = currentStart()
        cst?.startNode(DartSyntaxKind.DIRECTIVE, start)
        advanceToken() // 'export'
        val uriRange = currentRange()
        val uri = readStringLiteralValue()
        val (shows, hides) = parseCombinators()
        expectKind(DartTokenKind.SEMI, "DART_EXPECTED_SEMI", "Expected ';' after export directive", ";")
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return DartAstNode.ExportDirective(uri, uriRange, shows, hides, TextRange.of(start, end))
    }

    private fun parsePartDirective(): DartAstNode.PartDirective {
        val start = currentStart()
        cst?.startNode(DartSyntaxKind.DIRECTIVE, start)
        advanceToken() // 'part'
        val isPartOf = peekKind() == DartTokenKind.KW_OF
        if (isPartOf) advanceToken()
        val target = if (peekKind() == DartTokenKind.STRING_LITERAL) readStringLiteralValue() else parseDottedName()
        expectKind(DartTokenKind.SEMI, "DART_EXPECTED_SEMI", "Expected ';' after part directive", ";")
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return DartAstNode.PartDirective(isPartOf, target, TextRange.of(start, end))
    }

    private fun parseCombinators(): Pair<List<String>, List<String>> {
        val shows = ArrayList<String>()
        val hides = ArrayList<String>()
        while (peekKind() == DartTokenKind.KW_SHOW || peekKind() == DartTokenKind.KW_HIDE) {
            val isShow = peekKind() == DartTokenKind.KW_SHOW
            advanceToken()
            while (isIdentifierLike(peekKind())) {
                val n = internCurrent()
                if (isShow) shows.add(n) else hides.add(n)
                advanceToken()
                if (peekKind() == DartTokenKind.COMMA) advanceToken() else break
            }
        }
        return shows to hides
    }

    private fun parseClassDecl(metadata: List<DartAstNode.AnnotationNode>): DartAstNode.ClassDecl {
        val start = metadata.firstOrNull()?.range?.start ?: currentStart()
        cst?.startNode(DartSyntaxKind.CLASS_DECL, start)
        val modifiers = LinkedHashSet<String>()
        while (peekKind() == DartTokenKind.KW_ABSTRACT || peekKind() == DartTokenKind.KW_BASE ||
            peekKind() == DartTokenKind.KW_FINAL || peekKind() == DartTokenKind.KW_INTERFACE ||
            peekKind() == DartTokenKind.KW_SEALED || peekKind() == DartTokenKind.KW_MIXIN
        ) {
            modifiers.add(sliceCurrent())
            advanceToken()
        }
        expectKind(DartTokenKind.KW_CLASS, "DART_EXPECTED_CLASS", "Expected 'class'", "class")
        val (name, nameRange) = expectIdentifier("DART_EXPECTED_CLASS_NAME", "Expected class name")
        val typeParams = if (peekKind() == DartTokenKind.LT) parseTypeParams() else emptyList()

        var superclass: DartAstNode.TypeRefNode? = null
        val mixins = ArrayList<DartAstNode.TypeRefNode>()
        val interfaces = ArrayList<DartAstNode.TypeRefNode>()

        if (peekKind() == DartTokenKind.KW_EXTENDS) {
            advanceToken()
            superclass = parseTypeRef()
        }
        if (peekKind() == DartTokenKind.KW_WITH) {
            advanceToken()
            mixins.addAll(parseTypeRefList())
        }
        if (peekKind() == DartTokenKind.KW_IMPLEMENTS) {
            advanceToken()
            interfaces.addAll(parseTypeRefList())
        }

        // Handle `class C = S with M implements I;` mixin application
        val members = if (peekKind() == DartTokenKind.ASSIGN) {
            advanceToken()
            superclass = parseTypeRef()
            if (peekKind() == DartTokenKind.KW_WITH) {
                advanceToken()
                mixins.addAll(parseTypeRefList())
            }
            if (peekKind() == DartTokenKind.KW_IMPLEMENTS) {
                advanceToken()
                interfaces.addAll(parseTypeRefList())
            }
            expectKind(DartTokenKind.SEMI, "DART_EXPECTED_SEMI", "Expected ';'", ";")
            emptyList()
        } else {
            parseClassBody(name)
        }

        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return DartAstNode.ClassDecl(name, nameRange, modifiers, typeParams, superclass, mixins, interfaces, members, metadata, TextRange.of(start, end))
    }

    private fun parseMixinDecl(metadata: List<DartAstNode.AnnotationNode>): DartAstNode.MixinDecl {
        val start = metadata.firstOrNull()?.range?.start ?: currentStart()
        cst?.startNode(DartSyntaxKind.MIXIN_DECL, start)
        val isBase = peekKind() == DartTokenKind.KW_BASE
        if (isBase) advanceToken()
        expectKind(DartTokenKind.KW_MIXIN, "DART_EXPECTED_MIXIN", "Expected 'mixin'", "mixin")
        val (name, nameRange) = expectIdentifier("DART_EXPECTED_MIXIN_NAME", "Expected mixin name")
        val typeParams = if (peekKind() == DartTokenKind.LT) parseTypeParams() else emptyList()
        val onTypes = if (peekKind() == DartTokenKind.KW_ON) {
            advanceToken()
            parseTypeRefList()
        } else {
            emptyList()
        }
        val interfaces = if (peekKind() == DartTokenKind.KW_IMPLEMENTS) {
            advanceToken()
            parseTypeRefList()
        } else {
            emptyList()
        }
        val members = parseClassBody(name)
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return DartAstNode.MixinDecl(name, nameRange, isBase, typeParams, onTypes, interfaces, members, metadata, TextRange.of(start, end))
    }

    private fun parseExtensionDecl(metadata: List<DartAstNode.AnnotationNode>): DartAstNode.ExtensionDecl {
        val start = metadata.firstOrNull()?.range?.start ?: currentStart()
        cst?.startNode(DartSyntaxKind.EXTENSION_DECL, start)
        advanceToken() // 'extension'
        var name: String? = null
        var nameRange: TextRange? = null
        if (peekKind() != DartTokenKind.KW_ON && peekKind() != DartTokenKind.LT && isIdentifierLike(peekKind())) {
            nameRange = currentRange()
            name = internCurrent()
            advanceToken()
        }
        val typeParams = if (peekKind() == DartTokenKind.LT) parseTypeParams() else emptyList()
        expectKind(DartTokenKind.KW_ON, "DART_EXPECTED_ON", "Expected 'on' in extension", "on")
        val onType = parseTypeRef()
        val members = parseClassBody(name ?: "<extension>")
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return DartAstNode.ExtensionDecl(name, nameRange, typeParams, onType, members, metadata, TextRange.of(start, end))
    }

    private fun parseExtensionTypeDecl(metadata: List<DartAstNode.AnnotationNode>): DartAstNode.ExtensionTypeDecl {
        val start = metadata.firstOrNull()?.range?.start ?: currentStart()
        cst?.startNode(DartSyntaxKind.EXTENSION_TYPE_DECL, start)
        advanceToken() // 'extension'
        advanceToken() // 'type'
        val isConst = peekKind() == DartTokenKind.KW_CONST
        if (isConst) advanceToken()
        val (name, nameRange) = expectIdentifier("DART_EXPECTED_EXT_TYPE_NAME", "Expected extension type name")
        val typeParams = if (peekKind() == DartTokenKind.LT) parseTypeParams() else emptyList()
        var primaryCtor: String? = null
        if (peekKind() == DartTokenKind.DOT) {
            advanceToken()
            if (isIdentifierLike(peekKind())) {
                primaryCtor = internCurrent()
                advanceToken()
            }
        }
        var repType: DartAstNode.TypeRefNode? = null
        var repField: String? = null
        if (peekKind() == DartTokenKind.LPAREN) {
            advanceToken()
            if (peekKind() != DartTokenKind.RPAREN) {
                repType = parseTypeRef()
                if (isIdentifierLike(peekKind())) {
                    repField = internCurrent()
                    advanceToken()
                }
            }
            expectKind(DartTokenKind.RPAREN, "DART_EXPECTED_RPAREN", "Expected ')' in representation declaration", ")")
        }
        val interfaces = if (peekKind() == DartTokenKind.KW_IMPLEMENTS) {
            advanceToken()
            parseTypeRefList()
        } else {
            emptyList()
        }
        val members = parseClassBody(name)
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return DartAstNode.ExtensionTypeDecl(
            name, nameRange, isConst, typeParams, primaryCtor, repType, repField, interfaces, members, metadata, TextRange.of(start, end)
        )
    }

    private fun parseEnumDecl(metadata: List<DartAstNode.AnnotationNode>): DartAstNode.EnumDecl {
        val start = metadata.firstOrNull()?.range?.start ?: currentStart()
        cst?.startNode(DartSyntaxKind.ENUM_DECL, start)
        advanceToken() // 'enum'
        val (name, nameRange) = expectIdentifier("DART_EXPECTED_ENUM_NAME", "Expected enum name")
        val typeParams = if (peekKind() == DartTokenKind.LT) parseTypeParams() else emptyList()
        val mixins = if (peekKind() == DartTokenKind.KW_WITH) { advanceToken(); parseTypeRefList() } else emptyList()
        val interfaces = if (peekKind() == DartTokenKind.KW_IMPLEMENTS) { advanceToken(); parseTypeRefList() } else emptyList()

        expectKind(DartTokenKind.LBRACE, "DART_EXPECTED_LBRACE", "Expected '{' in enum", "{")
        val constants = ArrayList<DartAstNode.EnumConstant>()
        while (!isEof() && peekKind() != DartTokenKind.RBRACE && peekKind() != DartTokenKind.SEMI && !haltOnError) {
            checkBudget()
            val cStart = currentStart()
            val (cName, cRange) = expectIdentifier("DART_EXPECTED_ENUM_CONST", "Expected enum constant")
            if (peekKind() == DartTokenKind.LT) skipBalanced(DartTokenKind.LT, DartTokenKind.GT)
            val args = if (peekKind() == DartTokenKind.LPAREN) parseCallArgs() else emptyList()
            constants.add(DartAstNode.EnumConstant(cName, cRange, args, TextRange.of(cStart, prevEnd().coerceAtLeast(cStart))))
            if (peekKind() == DartTokenKind.COMMA) advanceToken() else break
        }
        val members = ArrayList<DartAstNode>()
        if (peekKind() == DartTokenKind.SEMI) {
            advanceToken()
            while (!isEof() && peekKind() != DartTokenKind.RBRACE && !haltOnError) {
                checkBudget()
                if (peekKind() == DartTokenKind.SEMI) { advanceToken(); continue }
                val mMeta = parseAnnotations()
                if (peekKind() == DartTokenKind.RBRACE) break
                members.add(parseFunctionOrVarDecl(mMeta, isMember = true, ownerClassName = name))
            }
        }
        expectKind(DartTokenKind.RBRACE, "DART_EXPECTED_RBRACE", "Expected '}' to close enum", "}")
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return DartAstNode.EnumDecl(name, nameRange, typeParams, mixins, interfaces, constants, members, metadata, TextRange.of(start, end))
    }

    private fun parseTypedefDecl(metadata: List<DartAstNode.AnnotationNode>): DartAstNode.TypedefDecl {
        val start = metadata.firstOrNull()?.range?.start ?: currentStart()
        cst?.startNode(DartSyntaxKind.TYPEDEF_DECL, start)
        advanceToken() // 'typedef'
        val (name, nameRange) = expectIdentifier("DART_EXPECTED_TYPEDEF_NAME", "Expected typedef name")
        val typeParams = if (peekKind() == DartTokenKind.LT) parseTypeParams() else emptyList()
        val aliasedType = if (peekKind() == DartTokenKind.ASSIGN) {
            advanceToken()
            parseTypeRef()
        } else {
            // Legacy function typedef `typedef void Foo(int x);`
            DartAstNode.NamedTypeNode("Function", emptyList(), isNullable = false, range = currentRange())
        }
        expectKind(DartTokenKind.SEMI, "DART_EXPECTED_SEMI", "Expected ';' after typedef", ";")
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return DartAstNode.TypedefDecl(name, nameRange, typeParams, aliasedType, metadata, TextRange.of(start, end))
    }

    private fun parseClassBody(ownerName: String): List<DartAstNode> {
        expectKind(DartTokenKind.LBRACE, "DART_EXPECTED_LBRACE", "Expected '{' in declaration body", "{")
        val members = ArrayList<DartAstNode>()
        while (!isEof() && peekKind() != DartTokenKind.RBRACE && !haltOnError) {
            checkBudget()
            if (peekKind() == DartTokenKind.SEMI) {
                advanceToken()
                continue
            }
            val meta = parseAnnotations()
            if (peekKind() == DartTokenKind.RBRACE) break
            members.add(parseFunctionOrVarDecl(meta, isMember = true, ownerClassName = ownerName))
        }
        expectKind(DartTokenKind.RBRACE, "DART_EXPECTED_RBRACE", "Expected '}' to close body", "}")
        return members
    }

    private fun parseFunctionOrVarDecl(
        metadata: List<DartAstNode.AnnotationNode>,
        isMember: Boolean,
        ownerClassName: String?
    ): DartAstNode {
        val start = metadata.firstOrNull()?.range?.start ?: currentStart()
        var isExternal = false
        var isStatic = false
        var isAbstract = false
        var isCovariant = false
        var isLate = false
        var isFinal = false
        var isConst = false
        var isFactory = false
        var isVar = false

        var loopGuard = true
        while (loopGuard && !isEof()) {
            when (peekKind()) {
                DartTokenKind.KW_EXTERNAL -> { isExternal = true; advanceToken() }
                DartTokenKind.KW_STATIC -> { isStatic = true; advanceToken() }
                DartTokenKind.KW_ABSTRACT -> { isAbstract = true; advanceToken() }
                DartTokenKind.KW_COVARIANT -> { isCovariant = true; advanceToken() }
                DartTokenKind.KW_LATE -> { isLate = true; advanceToken() }
                DartTokenKind.KW_FINAL -> { isFinal = true; advanceToken() }
                DartTokenKind.KW_CONST -> { isConst = true; advanceToken() }
                DartTokenKind.KW_FACTORY -> { isFactory = true; advanceToken() }
                DartTokenKind.KW_VAR -> { isVar = true; advanceToken() }
                else -> loopGuard = false
            }
        }

        // Constructor check: `ClassName(...)` or `ClassName.named(...)` or `factory ClassName...`
        if (isMember && ownerClassName != null && (isFactory || (isIdentifierLike(peekKind()) &&
                internCurrent() == ownerClassName &&
                (peekKind(1) == DartTokenKind.LPAREN || peekKind(1) == DartTokenKind.DOT)))
        ) {
            return parseConstructorDecl(start, ownerClassName, isConst, isFactory, metadata)
        }

        // Getter / Setter / Operator
        val isGetter = peekKind() == DartTokenKind.KW_GET && isIdentifierLike(peekKind(1))
        val isSetter = peekKind() == DartTokenKind.KW_SET && isIdentifierLike(peekKind(1))
        if (isGetter || isSetter) {
            advanceToken()
            val (name, nameRange) = expectIdentifier("DART_EXPECTED_NAME", "Expected accessor name")
            val params = if (isSetter && peekKind() == DartTokenKind.LPAREN) parseParamList() else emptyList()
            val (genKind, body) = parseFunctionBody()
            val end = prevEnd().coerceAtLeast(start)
            return DartAstNode.FunctionDecl(
                name = name,
                nameRange = nameRange,
                returnType = null,
                typeParams = emptyList(),
                params = params,
                isExternal = isExternal,
                isStatic = isStatic,
                isAbstract = isAbstract,
                isGetter = isGetter,
                isSetter = isSetter,
                isOperator = false,
                isAsync = genKind?.startsWith("async") == true,
                isGenerator = genKind?.endsWith("*") == true,
                generatorKind = genKind,
                body = body,
                metadata = metadata,
                isMember = isMember,
                range = TextRange.of(start, end)
            )
        }

        // Parse optional return/field type
        var typeRef: DartAstNode.TypeRefNode? = null
        if (!isVar && !(isFinal && isDeclNameNext()) && !(isConst && isDeclNameNext()) && looksLikeTypeBeforeName()) {
            typeRef = parseTypeRef()
        }

        // Could be `ReturnType get name`, `ReturnType set name(...)`, `ReturnType operator +(...)`
        if (peekKind() == DartTokenKind.KW_GET || peekKind() == DartTokenKind.KW_SET) {
            val g = peekKind() == DartTokenKind.KW_GET
            advanceToken()
            val (name, nameRange) = expectIdentifier("DART_EXPECTED_NAME", "Expected accessor name")
            val params = if (!g && peekKind() == DartTokenKind.LPAREN) parseParamList() else emptyList()
            val (genKind, body) = parseFunctionBody()
            val end = prevEnd().coerceAtLeast(start)
            return DartAstNode.FunctionDecl(
                name, nameRange, typeRef, emptyList(), params, isExternal, isStatic, isAbstract,
                isGetter = g, isSetter = !g, isOperator = false,
                isAsync = genKind?.startsWith("async") == true,
                isGenerator = genKind?.endsWith("*") == true,
                generatorKind = genKind, body = body, metadata = metadata, isMember = isMember,
                range = TextRange.of(start, end)
            )
        }
        if (peekKind() == DartTokenKind.KW_OPERATOR) {
            advanceToken()
            val opRange = currentRange()
            val opName = if (peekKind() == DartTokenKind.LBRACK && peekKind(1) == DartTokenKind.RBRACK) {
                advanceToken(); advanceToken()
                if (peekKind() == DartTokenKind.ASSIGN) { advanceToken(); "[]=" } else "[]"
            } else {
                val s = sliceCurrent()
                advanceToken()
                s
            }
            val params = if (peekKind() == DartTokenKind.LPAREN) parseParamList() else emptyList()
            val (genKind, body) = parseFunctionBody()
            val end = prevEnd().coerceAtLeast(start)
            return DartAstNode.FunctionDecl(
                "operator $opName", opRange, typeRef, emptyList(), params, isExternal, isStatic, isAbstract,
                isGetter = false, isSetter = false, isOperator = true,
                isAsync = genKind?.startsWith("async") == true,
                isGenerator = genKind?.endsWith("*") == true,
                generatorKind = genKind, body = body, metadata = metadata, isMember = isMember,
                range = TextRange.of(start, end)
            )
        }

        if (!isIdentifierLike(peekKind())) {
            val errRange = currentRange()
            reportError(errRange, "DART_EXPECTED_DECL", "Expected declaration identifier", listOf("identifier"))
            if (!options.errorRecovery) {
                haltOnError = true
                return DartAstNode.ErrorNode("Expected declaration", errRange)
            }
            synchronizeToSemiOrBrace()
            return DartAstNode.ErrorNode("Recovered declaration error", TextRange.of(start, prevEnd().coerceAtLeast(start)))
        }

        val nameRange = currentRange()
        val name = internCurrent()
        advanceToken()

        val typeParams = if (peekKind() == DartTokenKind.LT && isFuncParamsAfterTypeArgs()) {
            parseTypeParams()
        } else {
            emptyList()
        }

        if (peekKind() == DartTokenKind.LPAREN) {
            cst?.startNode(if (isMember) DartSyntaxKind.METHOD_DECL else DartSyntaxKind.FUNCTION_DECL, start)
            val params = parseParamList()
            val (genKind, body) = parseFunctionBody()
            val end = prevEnd().coerceAtLeast(start)
            cst?.finishNode(end)
            return DartAstNode.FunctionDecl(
                name, nameRange, typeRef, typeParams, params, isExternal, isStatic, isAbstract,
                isGetter = false, isSetter = false, isOperator = false,
                isAsync = genKind?.startsWith("async") == true,
                isGenerator = genKind?.endsWith("*") == true,
                generatorKind = genKind, body = body, metadata = metadata, isMember = isMember,
                range = TextRange.of(start, end)
            )
        }

        // Variable / Field declaration
        cst?.startNode(DartSyntaxKind.FIELD_DECL, start)
        var init: DartAstNode.ExprNode? = null
        if (peekKind() == DartTokenKind.ASSIGN) {
            advanceToken()
            init = parseExpr()
        }
        // Skip extra comma-separated declarators on same line if any
        while (peekKind() == DartTokenKind.COMMA) {
            advanceToken()
            if (isIdentifierLike(peekKind())) advanceToken()
            if (peekKind() == DartTokenKind.ASSIGN) {
                advanceToken()
                parseExpr()
            }
        }
        expectKind(DartTokenKind.SEMI, "DART_EXPECTED_SEMI", "Expected ';' after variable declaration", ";")
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return DartAstNode.VariableDecl(
            name, nameRange, typeRef, init, isLate, isFinal, isConst, isStatic, isCovariant, isMember, metadata, TextRange.of(start, end)
        )
    }

    private fun parseConstructorDecl(
        start: Int,
        ownerClassName: String,
        isConst: Boolean,
        isFactory: Boolean,
        metadata: List<DartAstNode.AnnotationNode>
    ): DartAstNode.ConstructorDecl {
        cst?.startNode(DartSyntaxKind.CONSTRUCTOR_DECL, start)
        val classRange = currentRange()
        if (isIdentifierLike(peekKind())) advanceToken()
        var ctorName: String? = null
        var nameRange = classRange
        if (peekKind() == DartTokenKind.DOT) {
            advanceToken()
            if (isIdentifierLike(peekKind())) {
                ctorName = internCurrent()
                nameRange = currentRange()
                advanceToken()
            }
        }
        val params = if (peekKind() == DartTokenKind.LPAREN) parseParamList() else emptyList()
        if (peekKind() == DartTokenKind.COLON) {
            advanceToken()
            while (!isEof() && peekKind() != DartTokenKind.LBRACE && peekKind() != DartTokenKind.ARROW && peekKind() != DartTokenKind.SEMI) {
                checkBudget()
                parseExpr()
                if (peekKind() == DartTokenKind.COMMA) advanceToken() else break
            }
        }
        if (peekKind() == DartTokenKind.ASSIGN) {
            advanceToken()
            parseTypeRef()
            if (peekKind() == DartTokenKind.DOT && isIdentifierLike(peekKind(1))) {
                advanceToken()
                advanceToken()
            }
        }
        val (_, body) = parseFunctionBody()
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return DartAstNode.ConstructorDecl(ownerClassName, ctorName, nameRange, isConst, isFactory, params, body, metadata, TextRange.of(start, end))
    }

    private fun parseFunctionBody(): Pair<String?, DartAstNode.StmtNode?> {
        var genKind: String? = null
        if (peekKind() == DartTokenKind.KW_ASYNC || peekKind() == DartTokenKind.KW_SYNC) {
            val kw = sliceCurrent()
            advanceToken()
            genKind = if (peekKind() == DartTokenKind.STAR) {
                advanceToken()
                "$kw*"
            } else {
                kw
            }
        }
        return when (peekKind()) {
            DartTokenKind.LBRACE -> genKind to parseBlockStmt()
            DartTokenKind.ARROW -> {
                val start = currentStart()
                advanceToken()
                val expr = parseExpr()
                expectKind(DartTokenKind.SEMI, "DART_EXPECTED_SEMI", "Expected ';' after arrow body", ";")
                genKind to DartAstNode.ArrowBodyStmt(expr, TextRange.of(start, prevEnd().coerceAtLeast(start)))
            }
            DartTokenKind.SEMI -> {
                advanceToken()
                genKind to null
            }
            else -> genKind to null
        }
    }

    private fun parseTypeParams(): List<DartAstNode.TypeParam> {
        val start = currentStart()
        cst?.startNode(DartSyntaxKind.TYPE_PARAMS, start)
        advanceToken() // '<'
        val list = ArrayList<DartAstNode.TypeParam>()
        while (!isEof() && peekKind() != DartTokenKind.GT && !haltOnError) {
            checkBudget()
            val pStart = currentStart()
            val (name, nameRange) = expectIdentifier("DART_EXPECTED_TYPE_PARAM", "Expected type parameter name")
            val bound = if (peekKind() == DartTokenKind.KW_EXTENDS) {
                advanceToken()
                parseTypeRef()
            } else {
                null
            }
            list.add(DartAstNode.TypeParam(name, nameRange, bound, TextRange.of(pStart, prevEnd().coerceAtLeast(pStart))))
            if (peekKind() == DartTokenKind.COMMA) advanceToken() else break
        }
        expectKind(DartTokenKind.GT, "DART_EXPECTED_GT", "Expected '>' after type parameters", ">")
        cst?.finishNode(prevEnd().coerceAtLeast(start))
        return list
    }

    private fun parseTypeRefList(): List<DartAstNode.TypeRefNode> {
        val list = ArrayList<DartAstNode.TypeRefNode>()
        list.add(parseTypeRef())
        while (peekKind() == DartTokenKind.COMMA) {
            advanceToken()
            list.add(parseTypeRef())
        }
        return list
    }

    private fun parseTypeRef(): DartAstNode.TypeRefNode {
        val start = currentStart()
        cst?.startNode(DartSyntaxKind.TYPE_REF, start)
        val base: DartAstNode.TypeRefNode = if (peekKind() == DartTokenKind.LPAREN) {
            advanceToken()
            val pos = ArrayList<DartAstNode.TypeRefNode>()
            val named = ArrayList<Pair<String, DartAstNode.TypeRefNode>>()
            while (!isEof() && peekKind() != DartTokenKind.RPAREN && !haltOnError) {
                checkBudget()
                if (peekKind() == DartTokenKind.LBRACE) {
                    advanceToken()
                    while (!isEof() && peekKind() != DartTokenKind.RBRACE) {
                        val t = parseTypeRef()
                        val n = if (isIdentifierLike(peekKind())) { val s = internCurrent(); advanceToken(); s } else ""
                        named.add(n to t)
                        if (peekKind() == DartTokenKind.COMMA) advanceToken() else break
                    }
                    expectKind(DartTokenKind.RBRACE, "DART_EXPECTED_RBRACE", "Expected '}'", "}")
                } else {
                    val t = parseTypeRef()
                    if (isIdentifierLike(peekKind())) advanceToken() // optional positional field name
                    pos.add(t)
                }
                if (peekKind() == DartTokenKind.COMMA) advanceToken() else break
            }
            expectKind(DartTokenKind.RPAREN, "DART_EXPECTED_RPAREN", "Expected ')' in record type", ")")
            val isNull = consumeNullableSuffix()
            DartAstNode.RecordTypeNode(pos, named, isNull, TextRange.of(start, prevEnd().coerceAtLeast(start)))
        } else {
            val nameBuf = StringBuilder()
            if (isTypeKeywordOrIdent(peekKind())) {
                nameBuf.append(sliceCurrent())
                advanceToken()
                if (peekKind() == DartTokenKind.DOT && isIdentifierLike(peekKind(1))) {
                    nameBuf.append('.')
                    advanceToken()
                    nameBuf.append(internCurrent())
                    advanceToken()
                }
            } else {
                nameBuf.append("<invalid>")
                reportError(currentRange(), "DART_EXPECTED_TYPE", "Expected type name", listOf("type"))
            }
            val typeArgs = ArrayList<DartAstNode.TypeRefNode>()
            if (peekKind() == DartTokenKind.LT) {
                advanceToken()
                while (!isEof() && peekKind() != DartTokenKind.GT && !haltOnError) {
                    checkBudget()
                    typeArgs.add(parseTypeRef())
                    if (peekKind() == DartTokenKind.COMMA) advanceToken() else break
                }
                consumeClosingTypeAngle()
            }
            val isNull = consumeNullableSuffix()
            DartAstNode.NamedTypeNode(nameBuf.toString(), typeArgs, isNull, TextRange.of(start, prevEnd().coerceAtLeast(start)))
        }

        // Check inline function type suffix: `T Function<A>(B)`
        var result = base
        while (peekKind() == DartTokenKind.KW_FUNCTION) {
            advanceToken()
            val tParams = if (peekKind() == DartTokenKind.LT) parseTypeParams() else emptyList()
            val params = if (peekKind() == DartTokenKind.LPAREN) parseParamList() else emptyList()
            val isNull = consumeNullableSuffix()
            result = DartAstNode.FunctionTypeNode(result, tParams, params, isNull, TextRange.of(start, prevEnd().coerceAtLeast(start)))
        }
        cst?.finishNode(prevEnd().coerceAtLeast(start))
        return result
    }

    private fun consumeNullableSuffix(): Boolean {
        if (peekKind() == DartTokenKind.QUESTION) {
            advanceToken()
            return true
        }
        return false
    }

    private fun consumeClosingTypeAngle() {
        // Handle `>>` closing nested generics like `List<List<int>>` cleanly
        if (peekKind() == DartTokenKind.GT) {
            advanceToken()
        } else {
            expectKind(DartTokenKind.GT, "DART_EXPECTED_GT", "Expected '>' to close type arguments", ">")
        }
    }

    private fun parseParamList(): List<DartAstNode.ParameterDecl> {
        val start = currentStart()
        cst?.startNode(DartSyntaxKind.PARAM_LIST, start)
        advanceToken() // '('
        val params = ArrayList<DartAstNode.ParameterDecl>()
        var inNamed = false
        var inOptionalPos = false

        while (!isEof() && peekKind() != DartTokenKind.RPAREN && !haltOnError) {
            checkBudget()
            if (peekKind() == DartTokenKind.LBRACE) {
                inNamed = true
                advanceToken()
                continue
            }
            if (peekKind() == DartTokenKind.RBRACE) {
                inNamed = false
                advanceToken()
                if (peekKind() == DartTokenKind.COMMA) advanceToken()
                continue
            }
            if (peekKind() == DartTokenKind.LBRACK) {
                inOptionalPos = true
                advanceToken()
                continue
            }
            if (peekKind() == DartTokenKind.RBRACK) {
                inOptionalPos = false
                advanceToken()
                if (peekKind() == DartTokenKind.COMMA) advanceToken()
                continue
            }

            params.add(parseSingleParam(inNamed, inOptionalPos))
            if (peekKind() == DartTokenKind.COMMA) {
                advanceToken()
            } else if (peekKind() != DartTokenKind.RBRACE && peekKind() != DartTokenKind.RBRACK && peekKind() != DartTokenKind.RPAREN) {
                break
            }
        }
        expectKind(DartTokenKind.RPAREN, "DART_EXPECTED_RPAREN", "Expected ')' after parameter list", ")")
        cst?.finishNode(prevEnd().coerceAtLeast(start))
        return params
    }

    private fun parseSingleParam(isNamed: Boolean, isOptionalPos: Boolean): DartAstNode.ParameterDecl {
        val start = currentStart()
        cst?.startNode(DartSyntaxKind.PARAM_DECL, start)
        if (peekKind() == DartTokenKind.AT) parseAnnotations()

        var isRequired = false
        var isFinal = false
        var isCovariant = false
        while (peekKind() == DartTokenKind.KW_REQUIRED || peekKind() == DartTokenKind.KW_FINAL ||
            peekKind() == DartTokenKind.KW_COVARIANT || peekKind() == DartTokenKind.KW_VAR
        ) {
            when (peekKind()) {
                DartTokenKind.KW_REQUIRED -> isRequired = true
                DartTokenKind.KW_FINAL -> isFinal = true
                DartTokenKind.KW_COVARIANT -> isCovariant = true
            }
            advanceToken()
        }

        var typeRef: DartAstNode.TypeRefNode? = null
        var isThis = false
        var isSuper = false
        if (peekKind() != DartTokenKind.KW_THIS && peekKind() != DartTokenKind.KW_SUPER && looksLikeTypeBeforeParamName()) {
            typeRef = parseTypeRef()
        }
        if (peekKind() == DartTokenKind.KW_THIS && peekKind(1) == DartTokenKind.DOT) {
            isThis = true
            advanceToken(); advanceToken()
        } else if (peekKind() == DartTokenKind.KW_SUPER && peekKind(1) == DartTokenKind.DOT) {
            isSuper = true
            advanceToken(); advanceToken()
        }

        val (name, nameRange) = if (isIdentifierLike(peekKind())) {
            val r = currentRange()
            val n = internCurrent()
            advanceToken()
            n to r
        } else {
            "" to TextRange.of(start, start)
        }

        if (peekKind() == DartTokenKind.LPAREN) {
            // Function-typed parameter `void cb(int x)`
            parseParamList()
            consumeNullableSuffix()
        }

        var defaultValue: DartAstNode.ExprNode? = null
        if (peekKind() == DartTokenKind.ASSIGN || peekKind() == DartTokenKind.COLON) {
            advanceToken()
            defaultValue = parseExpr()
        }
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return DartAstNode.ParameterDecl(
            name, nameRange, typeRef, isRequired, isFinal, isCovariant, isThis, isSuper, isNamed, isOptionalPos, defaultValue, TextRange.of(start, end)
        )
    }

    private fun parseBlockStmt(): DartAstNode.BlockStmt {
        val start = currentStart()
        cst?.startNode(DartSyntaxKind.BLOCK, start)
        expectKind(DartTokenKind.LBRACE, "DART_EXPECTED_LBRACE", "Expected '{'", "{")
        val stmts = ArrayList<DartAstNode.StmtNode>()
        while (!isEof() && peekKind() != DartTokenKind.RBRACE && !haltOnError) {
            checkBudget()
            if (peekKind() == DartTokenKind.SEMI) {
                advanceToken()
                continue
            }
            stmts.add(parseStmt())
        }
        expectKind(DartTokenKind.RBRACE, "DART_EXPECTED_RBRACE", "Expected '}'", "}")
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return DartAstNode.BlockStmt(stmts, TextRange.of(start, end))
    }

    private fun parseStmt(): DartAstNode.StmtNode {
        val start = currentStart()
        cst?.startNode(DartSyntaxKind.STATEMENT, start)
        val stmt: DartAstNode.StmtNode = when (peekKind()) {
            DartTokenKind.LBRACE -> parseBlockStmt()
            DartTokenKind.KW_IF -> parseIfStmt()
            DartTokenKind.KW_AWAIT, DartTokenKind.KW_FOR -> {
                if (peekKind() == DartTokenKind.KW_AWAIT && peekKind(1) != DartTokenKind.KW_FOR) {
                    val expr = parseExpr()
                    expectKind(DartTokenKind.SEMI, "DART_EXPECTED_SEMI", "Expected ';'", ";")
                    DartAstNode.ExprStmt(expr, TextRange.of(start, prevEnd().coerceAtLeast(start)))
                } else {
                    parseForStmt()
                }
            }
            DartTokenKind.KW_WHILE -> {
                advanceToken()
                expectKind(DartTokenKind.LPAREN, "DART_EXPECTED_LPAREN", "Expected '('", "(")
                val cond = parseExpr()
                expectKind(DartTokenKind.RPAREN, "DART_EXPECTED_RPAREN", "Expected ')'", ")")
                val body = parseStmt()
                DartAstNode.WhileStmt(cond, body, isDoWhile = false, TextRange.of(start, body.range.end))
            }
            DartTokenKind.KW_DO -> {
                advanceToken()
                val body = parseStmt()
                expectKind(DartTokenKind.KW_WHILE, "DART_EXPECTED_WHILE", "Expected 'while'", "while")
                expectKind(DartTokenKind.LPAREN, "DART_EXPECTED_LPAREN", "Expected '('", "(")
                val cond = parseExpr()
                expectKind(DartTokenKind.RPAREN, "DART_EXPECTED_RPAREN", "Expected ')'", ")")
                expectKind(DartTokenKind.SEMI, "DART_EXPECTED_SEMI", "Expected ';'", ";")
                DartAstNode.WhileStmt(cond, body, isDoWhile = true, TextRange.of(start, prevEnd().coerceAtLeast(start)))
            }
            DartTokenKind.KW_SWITCH -> parseSwitchStmt()
            DartTokenKind.KW_TRY -> parseTryStmt()
            DartTokenKind.KW_RETURN -> {
                advanceToken()
                val value = if (peekKind() != DartTokenKind.SEMI) parseExpr() else null
                expectKind(DartTokenKind.SEMI, "DART_EXPECTED_SEMI", "Expected ';'", ";")
                DartAstNode.ReturnStmt(value, TextRange.of(start, prevEnd().coerceAtLeast(start)))
            }
            DartTokenKind.KW_YIELD -> {
                advanceToken()
                val isStar = peekKind() == DartTokenKind.STAR
                if (isStar) advanceToken()
                val value = parseExpr()
                expectKind(DartTokenKind.SEMI, "DART_EXPECTED_SEMI", "Expected ';'", ";")
                DartAstNode.YieldStmt(isStar, value, TextRange.of(start, prevEnd().coerceAtLeast(start)))
            }
            DartTokenKind.KW_VAR, DartTokenKind.KW_FINAL, DartTokenKind.KW_CONST, DartTokenKind.KW_LATE -> {
                val decl = parseFunctionOrVarDecl(emptyList(), isMember = false, ownerClassName = null)
                DartAstNode.DeclStmt(decl, decl.range)
            }
            else -> {
                if (looksLikeLocalTypedVarDecl()) {
                    val decl = parseFunctionOrVarDecl(emptyList(), isMember = false, ownerClassName = null)
                    DartAstNode.DeclStmt(decl, decl.range)
                } else {
                    val expr = parseExpr()
                    expectKind(DartTokenKind.SEMI, "DART_EXPECTED_SEMI", "Expected ';' after statement", ";")
                    DartAstNode.ExprStmt(expr, TextRange.of(start, prevEnd().coerceAtLeast(start)))
                }
            }
        }
        cst?.finishNode(prevEnd().coerceAtLeast(start))
        return stmt
    }

    private fun parseIfStmt(): DartAstNode.IfStmt {
        val start = currentStart()
        advanceToken() // 'if'
        expectKind(DartTokenKind.LPAREN, "DART_EXPECTED_LPAREN", "Expected '('", "(")
        val cond = parseExpr()
        var casePattern: String? = null
        if (peekKind() == DartTokenKind.KW_CASE) {
            advanceToken()
            val patStart = currentStart()
            skipUntilMatchingParen()
            casePattern = text.substring(patStart, prevEnd().coerceAtLeast(patStart)).trim()
        }
        expectKind(DartTokenKind.RPAREN, "DART_EXPECTED_RPAREN", "Expected ')'", ")")
        val thenBranch = parseStmt()
        val elseBranch = if (peekKind() == DartTokenKind.KW_ELSE) {
            advanceToken()
            parseStmt()
        } else {
            null
        }
        return DartAstNode.IfStmt(cond, casePattern, thenBranch, elseBranch, TextRange.of(start, prevEnd().coerceAtLeast(start)))
    }

    private fun parseForStmt(): DartAstNode.ForStmt {
        val start = currentStart()
        val isAsync = peekKind() == DartTokenKind.KW_AWAIT
        if (isAsync) advanceToken()
        advanceToken() // 'for'
        expectKind(DartTokenKind.LPAREN, "DART_EXPECTED_LPAREN", "Expected '('", "(")
        var isForIn = false
        var depth = 0
        while (!isEof() && !haltOnError) {
            val k = peekKind()
            if (k == DartTokenKind.LPAREN) depth++
            else if (k == DartTokenKind.RPAREN) {
                if (depth == 0) break
                depth--
            } else if (k == DartTokenKind.KW_IN && depth == 0) {
                isForIn = true
            }
            advanceToken()
        }
        expectKind(DartTokenKind.RPAREN, "DART_EXPECTED_RPAREN", "Expected ')'", ")")
        val body = parseStmt()
        return DartAstNode.ForStmt(isAsync, isForIn, body, TextRange.of(start, body.range.end))
    }

    private fun parseSwitchStmt(): DartAstNode.SwitchStmt {
        val start = currentStart()
        advanceToken() // 'switch'
        expectKind(DartTokenKind.LPAREN, "DART_EXPECTED_LPAREN", "Expected '('", "(")
        val expr = parseExpr()
        expectKind(DartTokenKind.RPAREN, "DART_EXPECTED_RPAREN", "Expected ')'", ")")
        expectKind(DartTokenKind.LBRACE, "DART_EXPECTED_LBRACE", "Expected '{'", "{")
        var cases = 0
        while (!isEof() && peekKind() != DartTokenKind.RBRACE && !haltOnError) {
            checkBudget()
            if (peekKind() == DartTokenKind.KW_CASE || peekKind() == DartTokenKind.KW_DEFAULT) {
                cases++
                advanceToken()
                while (!isEof() && peekKind() != DartTokenKind.COLON && peekKind() != DartTokenKind.RBRACE) {
                    advanceToken()
                }
                if (peekKind() == DartTokenKind.COLON) advanceToken()
            } else {
                parseStmt()
            }
        }
        expectKind(DartTokenKind.RBRACE, "DART_EXPECTED_RBRACE", "Expected '}'", "}")
        return DartAstNode.SwitchStmt(expr, cases, TextRange.of(start, prevEnd().coerceAtLeast(start)))
    }

    private fun parseTryStmt(): DartAstNode.TryStmt {
        val start = currentStart()
        advanceToken() // 'try'
        val tryBlock = parseBlockStmt()
        var catchCount = 0
        while (peekKind() == DartTokenKind.KW_ON || peekKind() == DartTokenKind.KW_CATCH) {
            catchCount++
            if (peekKind() == DartTokenKind.KW_ON) {
                advanceToken()
                parseTypeRef()
            }
            if (peekKind() == DartTokenKind.KW_CATCH) {
                advanceToken()
                if (peekKind() == DartTokenKind.LPAREN) skipBalanced(DartTokenKind.LPAREN, DartTokenKind.RPAREN)
            }
            parseBlockStmt()
        }
        val finallyBlock = if (peekKind() == DartTokenKind.KW_FINALLY) {
            advanceToken()
            parseBlockStmt()
        } else {
            null
        }
        return DartAstNode.TryStmt(tryBlock, catchCount, finallyBlock, TextRange.of(start, prevEnd().coerceAtLeast(start)))
    }

    private fun parseExpr(minBp: Int = 0): DartAstNode.ExprNode {
        var left = parseUnaryOrPrimary()
        while (!isEof() && !haltOnError) {
            val k = peekKind()
            if (k == DartTokenKind.CASCADE || k == DartTokenKind.QUESTION_CASCADE) {
                val cascadeBp = 2
                if (cascadeBp < minBp) break
                val isNullAware = k == DartTokenKind.QUESTION_CASCADE
                val sections = ArrayList<DartAstNode.ExprNode>()
                while (peekKind() == DartTokenKind.CASCADE || peekKind() == DartTokenKind.QUESTION_CASCADE) {
                    advanceToken()
                    val secStart = currentStart()
                    val baseTarget = DartAstNode.IdentExpr("<cascade>", TextRange.of(secStart, secStart))
                    val secHead = if (isIdentifierLike(peekKind())) {
                        val mName = internCurrent()
                        val mRange = currentRange()
                        advanceToken()
                        DartAstNode.MemberAccessExpr(baseTarget, mName, isNullAware, mRange)
                    } else {
                        baseTarget
                    }
                    var secExpr = parsePostfixChain(secHead)
                    if (isAssignOperator(peekKind())) {
                        val assignOp = sliceCurrent()
                        advanceToken()
                        val rhs = parseExpr(minBp = 2)
                        secExpr = DartAstNode.BinaryExpr(assignOp, secExpr, rhs, secExpr.range.merge(rhs.range))
                    }
                    sections.add(secExpr)
                }
                left = DartAstNode.CascadeExpr(left, isNullAware, sections, TextRange.of(left.range.start, prevEnd().coerceAtLeast(left.range.end)))
                continue
            }
            if (k == DartTokenKind.QUESTION) {
                val condBp = 4
                if (condBp < minBp) break
                advanceToken()
                val thenExpr = parseExpr()
                expectKind(DartTokenKind.COLON, "DART_EXPECTED_COLON", "Expected ':' in conditional expression", ":")
                val elseExpr = parseExpr(condBp)
                left = DartAstNode.ConditionalExpr(left, thenExpr, elseExpr, left.range.merge(elseExpr.range))
                continue
            }
            if (k == DartTokenKind.KW_IS || k == DartTokenKind.KW_AS) {
                val typeBp = 35
                if (typeBp < minBp) break
                var op = sliceCurrent()
                advanceToken()
                if (k == DartTokenKind.KW_IS && peekKind() == DartTokenKind.BANG) {
                    op = "is!"
                    advanceToken()
                }
                val t = parseTypeRef()
                left = DartAstNode.BinaryExpr(op, left, DartAstNode.IdentExpr(t.toString(), t.range), left.range.merge(t.range))
                continue
            }
            val prec = infixPrecedence(k)
            if (prec == PrattPrecedence.NONE) break
            val leftBp = PrattPrecedence.left(prec)
            if (leftBp < minBp) break
            val op = sliceCurrent()
            advanceToken()
            val right = parseExpr(PrattPrecedence.right(prec))
            left = DartAstNode.BinaryExpr(op, left, right, left.range.merge(right.range))
        }
        return left
    }

    private fun parseUnaryOrPrimary(): DartAstNode.ExprNode {
        val start = currentStart()
        return when (peekKind()) {
            DartTokenKind.KW_AWAIT, DartTokenKind.KW_THROW, DartTokenKind.BANG,
            DartTokenKind.TILDE, DartTokenKind.MINUS, DartTokenKind.PLUS_PLUS, DartTokenKind.MINUS_MINUS -> {
                val op = sliceCurrent()
                advanceToken()
                val operand = parseUnaryOrPrimary()
                DartAstNode.UnaryExpr(op, operand, isPostfix = false, TextRange.of(start, operand.range.end))
            }
            else -> parsePostfixChain(parsePrimary())
        }
    }

    private fun parsePostfixChain(initial: DartAstNode.ExprNode): DartAstNode.ExprNode {
        var expr = initial
        while (!isEof() && !haltOnError) {
            when (peekKind()) {
                DartTokenKind.DOT, DartTokenKind.QUESTION_DOT -> {
                    val isNullAware = peekKind() == DartTokenKind.QUESTION_DOT
                    advanceToken()
                    val name = if (isIdentifierLike(peekKind())) {
                        val n = internCurrent(); advanceToken(); n
                    } else {
                        "<missing>"
                    }
                    expr = DartAstNode.MemberAccessExpr(expr, name, isNullAware, TextRange.of(expr.range.start, prevEnd().coerceAtLeast(expr.range.end)))
                }
                DartTokenKind.LPAREN -> {
                    val args = parseCallArgs()
                    expr = DartAstNode.CallExpr(expr, args, TextRange.of(expr.range.start, prevEnd().coerceAtLeast(expr.range.end)))
                }
                DartTokenKind.LBRACK -> {
                    advanceToken()
                    val idx = parseExpr()
                    expectKind(DartTokenKind.RBRACK, "DART_EXPECTED_RBRACK", "Expected ']'", "]")
                    expr = DartAstNode.IndexExpr(expr, idx, isNullAware = false, TextRange.of(expr.range.start, prevEnd().coerceAtLeast(expr.range.end)))
                }
                DartTokenKind.BANG, DartTokenKind.PLUS_PLUS, DartTokenKind.MINUS_MINUS -> {
                    val op = sliceCurrent()
                    val end = currentEnd()
                    advanceToken()
                    expr = DartAstNode.UnaryExpr(op, expr, isPostfix = true, TextRange.of(expr.range.start, end))
                }
                else -> break
            }
        }
        return expr
    }

    private fun parsePrimary(): DartAstNode.ExprNode {
        val start = currentStart()
        return when (peekKind()) {
            DartTokenKind.NUMBER_LITERAL, DartTokenKind.STRING_LITERAL,
            DartTokenKind.KW_TRUE, DartTokenKind.KW_FALSE, DartTokenKind.KW_NULL -> {
                val raw = sliceCurrent()
                val k = peekKind()
                val r = currentRange()
                advanceToken()
                DartAstNode.LiteralExpr(raw, k, r)
            }
            DartTokenKind.STRING_PART, DartTokenKind.INTERP_START -> parseInterpolatedString()
            DartTokenKind.KW_THIS, DartTokenKind.KW_SUPER -> {
                val name = sliceCurrent()
                val r = currentRange()
                advanceToken()
                DartAstNode.IdentExpr(name, r)
            }
            DartTokenKind.KW_NEW, DartTokenKind.KW_CONST -> {
                advanceToken()
                parseExpr()
            }
            DartTokenKind.KW_ASYNC -> {
                if (peekKind(1) == DartTokenKind.LPAREN) {
                    advanceToken()
                    val params = parseParamList()
                    val body = parseLambdaBody()
                    DartAstNode.LambdaExpr(params, isAsync = true, body, TextRange.of(start, body.range.end))
                } else {
                    val r = currentRange()
                    advanceToken()
                    DartAstNode.IdentExpr("async", r)
                }
            }
            DartTokenKind.LPAREN -> {
                if (looksLikeLambdaParams()) {
                    val params = parseParamList()
                    val isAsync = peekKind() == DartTokenKind.KW_ASYNC
                    if (isAsync) advanceToken()
                    val body = parseLambdaBody()
                    DartAstNode.LambdaExpr(params, isAsync, body, TextRange.of(start, body.range.end))
                } else {
                    advanceToken()
                    val items = ArrayList<DartAstNode.ExprNode>()
                    if (peekKind() != DartTokenKind.RPAREN) {
                        while (!isEof() && peekKind() != DartTokenKind.RPAREN && !haltOnError) {
                            checkBudget()
                            items.add(parseRecordOrArgExpr())
                            if (peekKind() == DartTokenKind.COMMA) advanceToken() else break
                        }
                    }
                    expectKind(DartTokenKind.RPAREN, "DART_EXPECTED_RPAREN", "Expected ')'", ")")
                    if (items.size == 1) items[0] else DartAstNode.CollectionOrRecordExpr(items, TextRange.of(start, prevEnd().coerceAtLeast(start)))
                }
            }
            DartTokenKind.LBRACK -> {
                advanceToken()
                val items = ArrayList<DartAstNode.ExprNode>()
                while (!isEof() && peekKind() != DartTokenKind.RBRACK && !haltOnError) {
                    checkBudget()
                    items.add(parseCollectionElement())
                    if (peekKind() == DartTokenKind.COMMA) advanceToken() else break
                }
                expectKind(DartTokenKind.RBRACK, "DART_EXPECTED_RBRACK", "Expected ']'", "]")
                DartAstNode.CollectionOrRecordExpr(items, TextRange.of(start, prevEnd().coerceAtLeast(start)))
            }
            DartTokenKind.LBRACE -> {
                advanceToken()
                val items = ArrayList<DartAstNode.ExprNode>()
                while (!isEof() && peekKind() != DartTokenKind.RBRACE && !haltOnError) {
                    checkBudget()
                    items.add(parseCollectionElement())
                    if (peekKind() == DartTokenKind.COMMA) advanceToken() else break
                }
                expectKind(DartTokenKind.RBRACE, "DART_EXPECTED_RBRACE", "Expected '}'", "}")
                DartAstNode.CollectionOrRecordExpr(items, TextRange.of(start, prevEnd().coerceAtLeast(start)))
            }
            DartTokenKind.KW_SWITCH -> {
                val sw = parseSwitchStmt()
                DartAstNode.IdentExpr("switch", sw.range)
            }
            else -> {
                if (isIdentifierLike(peekKind())) {
                    val name = internCurrent()
                    val r = currentRange()
                    advanceToken()
                    DartAstNode.IdentExpr(name, r)
                } else {
                    val r = currentRange()
                    reportError(r, "DART_EXPECTED_EXPR", "Expected expression", listOf("expression"))
                    if (options.errorRecovery && !isEof() && peekKind() != DartTokenKind.SEMI && peekKind() != DartTokenKind.RBRACE && peekKind() != DartTokenKind.RPAREN) {
                        advanceToken()
                    }
                    DartAstNode.LiteralExpr("<error>", DartTokenKind.INVALID, r)
                }
            }
        }
    }

    private fun parseInterpolatedString(): DartAstNode.InterpolatedStringExpr {
        val start = currentStart()
        val parts = ArrayList<DartAstNode.ExprNode>()
        while (!isEof() && (peekKind() == DartTokenKind.STRING_PART || peekKind() == DartTokenKind.INTERP_START)) {
            if (peekKind() == DartTokenKind.STRING_PART) {
                parts.add(DartAstNode.LiteralExpr(sliceCurrent(), DartTokenKind.STRING_PART, currentRange()))
                advanceToken()
            } else {
                val isBraced = sliceCurrent() == "\${"
                advanceToken() // INTERP_START
                if (isBraced) {
                    if (peekKind() != DartTokenKind.INTERP_END) {
                        parts.add(parseExpr())
                    }
                    if (peekKind() == DartTokenKind.INTERP_END) advanceToken()
                } else if (isIdentifierLike(peekKind())) {
                    parts.add(DartAstNode.IdentExpr(internCurrent(), currentRange()))
                    advanceToken()
                }
            }
        }
        return DartAstNode.InterpolatedStringExpr(parts, TextRange.of(start, prevEnd().coerceAtLeast(start)))
    }

    private fun parseCollectionElement(): DartAstNode.ExprNode {
        val k = peekKind()
        if (k == DartTokenKind.SPREAD || k == DartTokenKind.SPREAD_NULL) {
            val start = currentStart()
            val op = sliceCurrent()
            advanceToken()
            val inner = parseExpr()
            return DartAstNode.UnaryExpr(op, inner, isPostfix = false, TextRange.of(start, inner.range.end))
        }
        val first = parseExpr()
        if (peekKind() == DartTokenKind.COLON) {
            advanceToken()
            val value = parseExpr()
            return DartAstNode.BinaryExpr(":", first, value, first.range.merge(value.range))
        }
        return first
    }

    private fun parseRecordOrArgExpr(): DartAstNode.ExprNode {
        val first = parseExpr()
        if (peekKind() == DartTokenKind.COLON) {
            advanceToken()
            val value = parseExpr()
            return DartAstNode.BinaryExpr(":", first, value, first.range.merge(value.range))
        }
        return first
    }

    private fun parseCallArgs(): List<DartAstNode.ExprNode> {
        advanceToken() // '('
        val args = ArrayList<DartAstNode.ExprNode>()
        while (!isEof() && peekKind() != DartTokenKind.RPAREN && !haltOnError) {
            checkBudget()
            args.add(parseRecordOrArgExpr())
            if (peekKind() == DartTokenKind.COMMA) advanceToken() else break
        }
        expectKind(DartTokenKind.RPAREN, "DART_EXPECTED_RPAREN", "Expected ')'", ")")
        return args
    }

    private fun parseLambdaBody(): DartAstNode.StmtNode {
        return if (peekKind() == DartTokenKind.ARROW) {
            val s = currentStart()
            advanceToken()
            val e = parseExpr()
            DartAstNode.ArrowBodyStmt(e, TextRange.of(s, e.range.end))
        } else {
            parseBlockStmt()
        }
    }

    private fun looksLikeLambdaParams(): Boolean {
        var idx = tokenIdx
        var depth = 0
        while (idx < tokenCount) {
            val k = tokenKinds[idx]
            if (k == DartTokenKind.LINE_COMMENT || k == DartTokenKind.DOC_COMMENT || k == DartTokenKind.BLOCK_COMMENT) {
                idx++; continue
            }
            if (k == DartTokenKind.LPAREN) depth++
            else if (k == DartTokenKind.RPAREN) {
                depth--
                if (depth == 0) {
                    var next = idx + 1
                    while (next < tokenCount && (tokenKinds[next] == DartTokenKind.LINE_COMMENT ||
                            tokenKinds[next] == DartTokenKind.DOC_COMMENT ||
                            tokenKinds[next] == DartTokenKind.BLOCK_COMMENT)) {
                        next++
                    }
                    if (next >= tokenCount) return false
                    val nk = tokenKinds[next]
                    return nk == DartTokenKind.ARROW || nk == DartTokenKind.LBRACE || nk == DartTokenKind.KW_ASYNC
                }
            }
            idx++
        }
        return false
    }

    private fun infixPrecedence(kind: Int): Int = when (kind) {
        DartTokenKind.ASSIGN, DartTokenKind.PLUS_ASSIGN, DartTokenKind.MINUS_ASSIGN,
        DartTokenKind.STAR_ASSIGN, DartTokenKind.SLASH_ASSIGN, DartTokenKind.TILDE_SLASH_ASSIGN,
        DartTokenKind.PERCENT_ASSIGN, DartTokenKind.QUESTION_QUESTION_ASSIGN,
        DartTokenKind.AMP_ASSIGN, DartTokenKind.PIPE_ASSIGN, DartTokenKind.CARET_ASSIGN,
        DartTokenKind.SHL_ASSIGN, DartTokenKind.SHR_ASSIGN, DartTokenKind.USHR_ASSIGN -> PrattPrecedence.rightAssoc(2)
        DartTokenKind.QUESTION_QUESTION -> PrattPrecedence.leftAssoc(6)
        DartTokenKind.LOR -> PrattPrecedence.leftAssoc(10)
        DartTokenKind.LAND -> PrattPrecedence.leftAssoc(15)
        DartTokenKind.EQ, DartTokenKind.NEQ -> PrattPrecedence.leftAssoc(25)
        DartTokenKind.LT, DartTokenKind.GT, DartTokenKind.LTE, DartTokenKind.GTE -> PrattPrecedence.leftAssoc(30)
        DartTokenKind.PIPE -> PrattPrecedence.leftAssoc(40)
        DartTokenKind.CARET -> PrattPrecedence.leftAssoc(45)
        DartTokenKind.AMP -> PrattPrecedence.leftAssoc(50)
        DartTokenKind.SHL, DartTokenKind.SHR, DartTokenKind.USHR -> PrattPrecedence.leftAssoc(55)
        DartTokenKind.PLUS, DartTokenKind.MINUS -> PrattPrecedence.leftAssoc(60)
        DartTokenKind.STAR, DartTokenKind.SLASH, DartTokenKind.TILDE_SLASH, DartTokenKind.PERCENT -> PrattPrecedence.leftAssoc(70)
        else -> PrattPrecedence.NONE
    }

    private fun isAssignOperator(kind: Int): Boolean = when (kind) {
        DartTokenKind.ASSIGN, DartTokenKind.PLUS_ASSIGN, DartTokenKind.MINUS_ASSIGN,
        DartTokenKind.STAR_ASSIGN, DartTokenKind.SLASH_ASSIGN, DartTokenKind.TILDE_SLASH_ASSIGN,
        DartTokenKind.PERCENT_ASSIGN, DartTokenKind.QUESTION_QUESTION_ASSIGN,
        DartTokenKind.AMP_ASSIGN, DartTokenKind.PIPE_ASSIGN, DartTokenKind.CARET_ASSIGN,
        DartTokenKind.SHL_ASSIGN, DartTokenKind.SHR_ASSIGN, DartTokenKind.USHR_ASSIGN -> true
        else -> false
    }

    private fun isDeclNameNext(): Boolean =
        isIdentifierLike(peekKind()) && (peekKind(1) == DartTokenKind.ASSIGN || peekKind(1) == DartTokenKind.SEMI || peekKind(1) == DartTokenKind.COMMA)

    private fun looksLikeTypeBeforeName(): Boolean {
        val k0 = peekKind()
        if (!isTypeKeywordOrIdent(k0)) return false
        val k1 = peekKind(1)
        if (k0 == DartTokenKind.KW_VOID || k0 == DartTokenKind.KW_DYNAMIC) return true
        if (k1 == DartTokenKind.QUESTION || k1 == DartTokenKind.KW_OPERATOR || k1 == DartTokenKind.KW_GET || k1 == DartTokenKind.KW_SET) return true
        if (isIdentifierLike(k1)) return true
        if (k1 == DartTokenKind.DOT && isIdentifierLike(peekKind(2)) && (isIdentifierLike(peekKind(3)) || peekKind(3) == DartTokenKind.LT || peekKind(3) == DartTokenKind.QUESTION)) {
            return true
        }
        if (k1 == DartTokenKind.LT) {
            // Check if `<...>` is followed by `?` or an identifier (e.g. `List<int> x` vs `foo<T>(x)`)
            var depth = 0
            var offset = 1
            while (offset < 40) {
                val tk = peekKind(offset)
                if (tk == DartTokenKind.EOF) return false
                if (tk == DartTokenKind.LT) depth++
                else if (tk == DartTokenKind.GT) {
                    depth--
                    if (depth == 0) {
                        val after = peekKind(offset + 1)
                        return isIdentifierLike(after) || after == DartTokenKind.QUESTION || after == DartTokenKind.KW_FUNCTION
                    }
                }
                offset++
            }
        }
        return false
    }

    private fun looksLikeTypeBeforeParamName(): Boolean {
        val k0 = peekKind()
        if (k0 == DartTokenKind.KW_VOID || k0 == DartTokenKind.KW_DYNAMIC) return true
        if (!isTypeKeywordOrIdent(k0)) return false
        val k1 = peekKind(1)
        return isIdentifierLike(k1) || k1 == DartTokenKind.QUESTION || k1 == DartTokenKind.LT || k1 == DartTokenKind.KW_THIS || k1 == DartTokenKind.KW_SUPER
    }

    private fun looksLikeLocalTypedVarDecl(): Boolean {
        if (!looksLikeTypeBeforeName()) return false
        // Make sure it's not a function call like `foo(bar)`
        return peekKind(1) != DartTokenKind.LPAREN
    }

    private fun isFuncParamsAfterTypeArgs(): Boolean {
        var depth = 0
        var offset = 0
        while (offset < 40) {
            val k = peekKind(offset)
            if (k == DartTokenKind.EOF) return false
            if (k == DartTokenKind.LT) depth++
            else if (k == DartTokenKind.GT) {
                depth--
                if (depth == 0) return peekKind(offset + 1) == DartTokenKind.LPAREN
            }
            offset++
        }
        return false
    }

    private fun isIdentifierLike(kind: Int): Boolean = when (kind) {
        DartTokenKind.IDENTIFIER, DartTokenKind.KW_ASYNC, DartTokenKind.KW_SYNC,
        DartTokenKind.KW_HIDE, DartTokenKind.KW_SHOW, DartTokenKind.KW_ON,
        DartTokenKind.KW_TYPE, DartTokenKind.KW_OF, DartTokenKind.KW_GET,
        DartTokenKind.KW_SET, DartTokenKind.KW_REQUIRED, DartTokenKind.KW_LATE,
        DartTokenKind.KW_BASE, DartTokenKind.KW_INTERFACE, DartTokenKind.KW_SEALED,
        DartTokenKind.KW_WHEN, DartTokenKind.KW_FACTORY, DartTokenKind.KW_PART -> true
        else -> false
    }

    private fun isTypeKeywordOrIdent(kind: Int): Boolean =
        isIdentifierLike(kind) || kind == DartTokenKind.KW_VOID || kind == DartTokenKind.KW_DYNAMIC || kind == DartTokenKind.KW_FUNCTION

    private fun parseDottedName(): String {
        val sb = StringBuilder()
        if (isIdentifierLike(peekKind())) {
            sb.append(internCurrent())
            advanceToken()
            while (peekKind() == DartTokenKind.DOT && isIdentifierLike(peekKind(1))) {
                sb.append('.')
                advanceToken()
                sb.append(internCurrent())
                advanceToken()
            }
        }
        return sb.toString()
    }

    private fun readStringLiteralValue(): String {
        val k = peekKind()
        if (k == DartTokenKind.STRING_LITERAL) {
            val raw = sliceCurrent()
            advanceToken()
            return raw.removePrefix("r").removePrefix("\"\"\"").removeSuffix("\"\"\"")
                .removePrefix("'''").removeSuffix("'''")
                .removePrefix("\"").removeSuffix("\"")
                .removePrefix("'").removeSuffix("'")
        }
        reportError(currentRange(), "DART_EXPECTED_STRING", "Expected string literal", listOf("string"))
        return ""
    }

    private fun expectIdentifier(code: String, message: String): Pair<String, TextRange> {
        if (isIdentifierLike(peekKind())) {
            val n = internCurrent()
            val r = currentRange()
            advanceToken()
            return n to r
        }
        val r = currentRange()
        reportError(r, code, message, listOf("identifier"))
        if (!options.errorRecovery) haltOnError = true
        return "<missing>" to r
    }

    private fun skipBalanced(open: Int, close: Int) {
        if (peekKind() != open) return
        var depth = 0
        while (!isEof()) {
            val k = peekKind()
            if (k == open) depth++
            else if (k == close) {
                depth--
                advanceToken()
                if (depth <= 0) break
                continue
            }
            advanceToken()
        }
    }

    private fun skipUntilMatchingParen() {
        var depth = 0
        while (!isEof()) {
            val k = peekKind()
            if (k == DartTokenKind.LPAREN) depth++
            else if (k == DartTokenKind.RPAREN) {
                if (depth == 0) break
                depth--
            }
            advanceToken()
        }
    }

    private fun synchronizeToSemiOrBrace() {
        while (!isEof()) {
            val k = peekKind()
            if (k == DartTokenKind.SEMI) { advanceToken(); return }
            if (k == DartTokenKind.RBRACE || k == DartTokenKind.KW_CLASS || k == DartTokenKind.KW_MIXIN || k == DartTokenKind.KW_ENUM) return
            advanceToken()
        }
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
            if (k != DartTokenKind.LINE_COMMENT && k != DartTokenKind.DOC_COMMENT && k != DartTokenKind.BLOCK_COMMENT) {
                if (rem == 0) return k
                rem--
            }
            idx++
        }
        return DartTokenKind.EOF
    }

    private fun advanceToken() {
        if (tokenIdx >= tokenCount) return
        val k = tokenKinds[tokenIdx]
        cst?.addLeaf(DartSyntaxKind.TOKEN, tokenStarts[tokenIdx], tokenEnds[tokenIdx], k)
        lastNonCommentIdx = tokenIdx
        tokenIdx++
        skipComments()
    }

    private fun skipComments() {
        while (tokenIdx < tokenCount) {
            val k = tokenKinds[tokenIdx]
            if (k == DartTokenKind.LINE_COMMENT || k == DartTokenKind.DOC_COMMENT || k == DartTokenKind.BLOCK_COMMENT) {
                val s = tokenStarts[tokenIdx]
                val e = tokenEnds[tokenIdx]
                cst?.addLeaf(DartSyntaxKind.COMMENT, s, e, k)
                if (options.collectComments) {
                    comments.add(DartAstNode.CommentNode(text.substring(s, e), k == DartTokenKind.DOC_COMMENT, TextRange.of(s, e)))
                }
                tokenIdx++
            } else {
                break
            }
        }
    }

    private fun currentStart(): Int = if (tokenIdx < tokenCount) tokenStarts[tokenIdx] else doc.length
    private fun currentEnd(): Int = if (tokenIdx < tokenCount) tokenEnds[tokenIdx] else doc.length
    private fun currentRange(): TextRange = if (tokenIdx < tokenCount) TextRange.of(tokenStarts[tokenIdx], tokenEnds[tokenIdx]) else TextRange.of(doc.length, doc.length)
    private fun prevEnd(): Int = if (lastNonCommentIdx >= 0) tokenEnds[lastNonCommentIdx] else 0
    private fun sliceCurrent(): String = text.substring(tokenStarts[tokenIdx], tokenEnds[tokenIdx])
    private fun internCurrent(): String = interner.intern(text, tokenStarts[tokenIdx], tokenEnds[tokenIdx])
    private fun checkBudget() {
        val check = options.budgetCheck ?: return
        if ((++ops and 0xFF) == 0) check.invoke()
    }
}

internal data class ParsedDartOutput(
    val program: AstProgram,
    val syntaxTree: SyntaxTree?,
    val diagnostics: List<AstDiagnostic>
)
