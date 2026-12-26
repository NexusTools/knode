package com.nexustools.knode.codeanalysis.internal

import com.nexustools.knode.ast.model.AstDiagnosticSeverity
import com.nexustools.knode.ast.model.AstLanguageId
import com.nexustools.knode.ast.model.AstOutlineSymbol
import com.nexustools.knode.ast.model.AstOutlineSymbolKind
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.registry.AstLanguageRegistry
import com.nexustools.knode.ast.registry.AstSemanticSnapshot
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange
import com.nexustools.knode.codeanalysis.CallEdge
import com.nexustools.knode.codeanalysis.ExportBinding
import com.nexustools.knode.codeanalysis.FileSemanticModel
import com.nexustools.knode.codeanalysis.ImportBinding
import com.nexustools.knode.codeanalysis.IndexedSymbol
import com.nexustools.knode.codeanalysis.InlayHint
import com.nexustools.knode.codeanalysis.InlayHintKind
import com.nexustools.knode.codeanalysis.LintCode
import com.nexustools.knode.codeanalysis.LintDiagnostic
import com.nexustools.knode.codeanalysis.LintSeverity
import com.nexustools.knode.codeanalysis.ParameterInfo
import com.nexustools.knode.codeanalysis.ReferenceKind
import com.nexustools.knode.codeanalysis.ScopeKind
import com.nexustools.knode.codeanalysis.ScopeNode
import com.nexustools.knode.codeanalysis.SemanticAnalysisContext
import com.nexustools.knode.codeanalysis.SemanticAnalyzer
import com.nexustools.knode.codeanalysis.SemanticToken
import com.nexustools.knode.codeanalysis.SemanticTokenModifier
import com.nexustools.knode.codeanalysis.SemanticTokenType
import com.nexustools.knode.codeanalysis.SymbolKind
import com.nexustools.knode.codeanalysis.SymbolReference
import com.nexustools.knode.codeanalysis.SymbolTable
import com.nexustools.knode.codeanalysis.SymbolVisibility
import com.nexustools.knode.codeanalysis.TypeHierarchyEdge
import com.nexustools.knode.codeanalysis.TypeRelationKind

internal class UniversalAstSemanticAnalyzer(
    private val profile: LanguageSemanticProfile
) : SemanticAnalyzer {

    override val id: String = "builtin:${profile.languageId}"
    override val languageIds: Set<String> = setOf(profile.languageId)
    override val priority: Int = 0

    override fun analyze(context: SemanticAnalysisContext): FileSemanticModel {
        val doc = context.document
        val text = doc.text
        val uri = context.uri
        val parseResult = context.parseResult

        val plugin = AstLanguageRegistry.getById(profile.languageId)
            ?: AstLanguageRegistry.findByPath(uri)
        val extractor = plugin?.semanticExtractor

        val astDiagnostics = parseResult.diagnostics.map { diag ->
            LintDiagnostic(
                uri = uri,
                range = clampRange(diag.range, text.length),
                severity = when (diag.severity) {
                    AstDiagnosticSeverity.ERROR -> LintSeverity.ERROR
                    AstDiagnosticSeverity.WARNING -> LintSeverity.WARNING
                    AstDiagnosticSeverity.INFO -> LintSeverity.INFO
                    AstDiagnosticSeverity.HINT -> LintSeverity.HINT
                },
                code = LintCode.SYNTAX_ERROR,
                message = diag.message,
                source = "ast:${profile.languageId}"
            )
        }

        val packageOrNamespace = extractPackageOrNamespace(text, parseResult.structuralInfo.outlineSymbols)
        val imports = extractImports(uri, text, parseResult.structuralInfo.imports)
        val exports = parseResult.structuralInfo.exports.map { exp ->
            ExportBinding(
                uri = uri,
                name = exp.name,
                isDefault = exp.isDefault,
                sourceSpecifier = exp.sourceSpecifier,
                range = clampRange(exp.range, text.length)
            )
        }

        val symbols = ArrayList<IndexedSymbol>()
        val references = ArrayList<SymbolReference>()
        val callEdges = ArrayList<CallEdge>()
        val typeEdges = ArrayList<TypeHierarchyEdge>()
        val inlayHints = ArrayList<InlayHint>()
        val localDiagnostics = ArrayList<LintDiagnostic>()
        val scopes = ArrayList<MutableScope>()

        val fileScope = MutableScope(
            id = 0,
            parentId = null,
            kind = ScopeKind.FILE,
            name = packageOrNamespace ?: uri.substringAfterLast('/'),
            range = TextRange.of(0, text.length)
        )
        scopes.add(fileScope)

        val declarationSelectionStarts = HashSet<Int>()
        val functionBodiesToScan = ArrayList<FunctionBodyTask>()
        val classLikeHeaders = HashMap<String, IndexedSymbol>()

        for (outline in parseResult.structuralInfo.outlineSymbols) {
            processOutlineSymbol(
                outline = outline,
                parentSymbol = null,
                parentScope = fileScope,
                packagePrefix = packageOrNamespace,
                uri = uri,
                doc = doc,
                symbols = symbols,
                references = references,
                typeEdges = typeEdges,
                scopes = scopes,
                declarationSelectionStarts = declarationSelectionStarts,
                functionBodiesToScan = functionBodiesToScan,
                classLikeHeaders = classLikeHeaders
            )
        }

        // Domain-specific symbol/reference enrichments
        extractDomainSpecificSemantics(
            uri = uri,
            text = text,
            fileScope = fileScope,
            symbols = symbols,
            references = references,
            imports = imports,
            localDiagnostics = localDiagnostics,
            declarationSelectionStarts = declarationSelectionStarts
        )

        // Scan function/method bodies and top-level imperative statements
        val scannedTokens = SourceTextScanner.scan(text, profile)
        if (profile.family in setOf(
                LanguageFamily.CODE_BRACE,
                LanguageFamily.CODE_INDENT,
                LanguageFamily.CODE_END,
                LanguageFamily.GLSL,
                LanguageFamily.SHELL
            )
        ) {
            for (task in functionBodiesToScan) {
                scanBodyStatementsAndExpressions(
                    uri = uri,
                    text = text,
                    bodyStart = task.bodyStart,
                    bodyEnd = task.bodyEnd,
                    enclosingCallable = task.symbol,
                    enclosingClass = task.enclosingClass,
                    scope = task.scope,
                    symbols = symbols,
                    references = references,
                    callEdges = callEdges,
                    inlayHints = inlayHints,
                    localDiagnostics = localDiagnostics,
                    declarationSelectionStarts = declarationSelectionStarts,
                    allTokens = scannedTokens
                )
            }
            // Also scan top-level executable statements outside declared functions/classes
            val coveredRanges = symbols.filter {
                it.kind == SymbolKind.FUNCTION || it.kind == SymbolKind.METHOD || it.kind == SymbolKind.CONSTRUCTOR ||
                    it.kind == SymbolKind.CLASS || it.kind == SymbolKind.INTERFACE || it.kind == SymbolKind.STRUCT ||
                    it.kind == SymbolKind.ENUM || it.kind == SymbolKind.TRAIT || it.kind == SymbolKind.PROTOCOL
            }.map { it.range }
            scanTopLevelStatements(
                uri = uri,
                text = text,
                coveredRanges = coveredRanges,
                fileScope = fileScope,
                symbols = symbols,
                references = references,
                callEdges = callEdges,
                inlayHints = inlayHints,
                localDiagnostics = localDiagnostics,
                declarationSelectionStarts = declarationSelectionStarts,
                allTokens = scannedTokens
            )
        }

        // Resolve local symbol targets within the file so local navigation & linting have immediate targets
        val frozenScopes = scopes.map { it.toScopeNode() }
        val tempTable = SymbolTable(frozenScopes, symbols)
        val symbolsByName = symbols.groupBy { it.name }
        val resolvedReferences = references.map { ref ->
            resolveLocalReference(ref, tempTable, symbolsByName, classLikeHeaders)
        }

        val resolvedCallEdges = callEdges.map { edge ->
            if (edge.calleeSymbolId != null) edge else {
                val target = symbolsByName[edge.calleeName]?.firstOrNull { it.isCallable() || it.isTypeDeclaration() }
                if (target != null) edge.copy(calleeSymbolId = target.id) else edge
            }
        }

        val semanticTokens = buildSemanticTokens(symbols, resolvedReferences)

        val baseModel = FileSemanticModel(
            uri = uri,
            languageId = profile.languageId,
            contentHash = context.contentHash,
            packageOrNamespace = packageOrNamespace,
            symbols = symbols,
            references = resolvedReferences,
            imports = imports,
            exports = exports,
            callEdges = resolvedCallEdges,
            typeEdges = typeEdges,
            symbolTable = tempTable,
            astDiagnostics = astDiagnostics,
            localDiagnostics = localDiagnostics,
            inlayHints = inlayHints,
            semanticTokens = semanticTokens
        )
        return if (extractor != null) {
            val snapshot = extractor.extract(doc, AstParseOptions(filePath = uri))
            enrichWithSemanticSnapshot(baseModel, snapshot, text)
        } else {
            baseModel
        }
    }

    private fun enrichWithSemanticSnapshot(
        base: FileSemanticModel,
        snapshot: AstSemanticSnapshot,
        text: String
    ): FileSemanticModel {
        val textLength = text.length
        val uri = base.uri
        val symbols = ArrayList(base.symbols)
        val symbolKeys = symbols.mapTo(HashSet()) { it.qualifiedName to it.selectionRange.start }
        val symbolIdByQualified = HashMap<String, String>()
        for (sym in symbols) {
            symbolIdByQualified[sym.qualifiedName] = sym.id
        }
        val typeEdges = ArrayList(base.typeEdges)

        for (raw in snapshot.symbols) {
            val range = clampRange(raw.range, textLength)
            var selRange = clampRange(raw.selectionRange, textLength)
            val key = raw.qualifiedName to selRange.start
            if (key in symbolKeys) continue

            val existingIdx = symbols.indexOfFirst { existing ->
                existing.qualifiedName == raw.qualifiedName &&
                    (existing.selectionRange.start in range.start..range.end ||
                        (existing.range.start <= range.end && range.start <= existing.range.end))
            }
            if (existingIdx >= 0) {
                val existing = symbols[existingIdx]
                val mergedParams = if (existing.parameters.isEmpty() && raw.parameterNames.isNotEmpty()) {
                    raw.parameterNames.mapIndexed { idx, pName ->
                        ParameterInfo(name = pName, typeText = raw.parameterTypes.getOrNull(idx))
                    }
                } else {
                    existing.parameters
                }
                val mergedSupers = if (existing.superTypes.isEmpty()) raw.superTypes else existing.superTypes
                symbols[existingIdx] = existing.copy(
                    typeText = existing.typeText ?: raw.typeText,
                    returnType = existing.returnType ?: raw.returnType,
                    parameters = mergedParams,
                    superTypes = mergedSupers,
                    docComment = existing.docComment ?: raw.docComment,
                    signature = existing.signature ?: raw.signature
                )
                symbolKeys.add(key)
                continue
            }

            if (selRange.end - selRange.start > raw.name.length && raw.name.isNotEmpty()) {
                val nameIdx = text.indexOf(raw.name, range.start)
                if (nameIdx in range.start..range.end && nameIdx + raw.name.length <= textLength) {
                    selRange = TextRange.of(nameIdx, nameIdx + raw.name.length)
                }
            }

            val kind = mapSemanticSymbolKind(raw.kind)
            val symbolId = "$uri#${raw.qualifiedName}@${selRange.start}"
            val containerId = raw.containerQualifiedName?.let { symbolIdByQualified[it] }
            val params = raw.parameterNames.mapIndexed { idx, pName ->
                ParameterInfo(name = pName, typeText = raw.parameterTypes.getOrNull(idx))
            }
            val signature = raw.signature ?: buildSignature(raw.name, kind, params, raw.returnType ?: raw.typeText, raw.superTypes)
            val indexed = IndexedSymbol(
                id = symbolId,
                name = raw.name,
                qualifiedName = raw.qualifiedName,
                kind = kind,
                uri = uri,
                languageId = profile.languageId,
                range = range,
                selectionRange = selRange,
                containerId = containerId,
                containerQualifiedName = raw.containerQualifiedName,
                visibility = mapSemanticVisibility(raw.visibility),
                typeText = raw.typeText ?: if (kind == SymbolKind.CLASS || kind == SymbolKind.STRUCT || kind == SymbolKind.INTERFACE || kind == SymbolKind.ENUM) raw.name else raw.returnType,
                returnType = raw.returnType,
                parameters = params,
                superTypes = raw.superTypes,
                isMutable = raw.isMutable,
                isStatic = raw.isStatic,
                isAbstract = raw.isAbstract,
                isAsync = raw.isAsync,
                docComment = raw.docComment,
                signature = signature,
                scopeId = 0
            )
            symbols.add(indexed)
            symbolKeys.add(key)
            symbolIdByQualified[raw.qualifiedName] = symbolId

            for (superName in raw.superTypes) {
                typeEdges.add(
                    TypeHierarchyEdge(
                        subTypeId = indexed.id,
                        subTypeName = indexed.name,
                        superTypeName = superName,
                        superTypeId = null,
                        uri = uri,
                        range = selRange,
                        relation = TypeRelationKind.EXTENDS
                    )
                )
            }
        }

        val updatedTable = SymbolTable(base.symbolTable.scopes, symbols)
        val symbolsByName = symbols.groupBy { it.name }
        val references = ArrayList(base.references)
        val refIndexByKey = HashMap<Triple<String, Int, Int>, Int>()
        for (i in references.indices) {
            val r = references[i]
            refIndexByKey[Triple(r.name, r.range.start, r.range.end)] = i
        }
        for (ref in snapshot.references) {
            val range = clampRange(ref.range, textLength)
            val key = Triple(ref.name, range.start, range.end)
            val scopeId = updatedTable.innermostScopeAt(range.start)?.id ?: 0
            val mappedKind = mapSemanticReferenceKind(ref.kind)
            val effectiveKind = when {
                ref.qualifier != null && mappedKind == ReferenceKind.CALL -> ReferenceKind.MEMBER_CALL
                ref.qualifier != null && mappedKind == ReferenceKind.READ -> ReferenceKind.MEMBER_ACCESS
                else -> mappedKind
            }
            val rawRef = SymbolReference(
                uri = uri,
                range = range,
                name = ref.name,
                kind = effectiveKind,
                scopeId = scopeId,
                receiverName = ref.qualifier,
                argCount = ref.argumentCount,
                isWrite = ref.isWrite
            )
            val resolved = resolveLocalReference(rawRef, updatedTable, symbolsByName, emptyMap())
            val existingIdx = refIndexByKey[key]
            if (existingIdx != null) {
                val existing = references[existingIdx]
                val mergedKind = when {
                    existing.kind == ReferenceKind.MEMBER_CALL && rawRef.kind == ReferenceKind.CALL -> ReferenceKind.MEMBER_CALL
                    existing.kind == ReferenceKind.MEMBER_ACCESS && rawRef.kind == ReferenceKind.READ -> ReferenceKind.MEMBER_ACCESS
                    rawRef.kind != ReferenceKind.READ -> rawRef.kind
                    else -> existing.kind
                }
                references[existingIdx] = existing.copy(
                    kind = mergedKind,
                    receiverName = rawRef.receiverName ?: existing.receiverName,
                    receiverType = rawRef.receiverType ?: existing.receiverType,
                    argCount = rawRef.argCount ?: existing.argCount,
                    isWrite = rawRef.isWrite || existing.isWrite,
                    targetSymbolId = existing.targetSymbolId ?: resolved.targetSymbolId
                )
            } else {
                refIndexByKey[key] = references.size
                references.add(resolved)
            }
        }

        val extraDiags = snapshot.diagnostics.map { diag ->
            LintDiagnostic(
                uri = uri,
                range = clampRange(diag.range, textLength),
                severity = when (diag.severity) {
                    AstDiagnosticSeverity.ERROR -> LintSeverity.ERROR
                    AstDiagnosticSeverity.WARNING -> LintSeverity.WARNING
                    AstDiagnosticSeverity.INFO -> LintSeverity.INFO
                    AstDiagnosticSeverity.HINT -> LintSeverity.HINT
                },
                code = LintCode.SYNTAX_ERROR,
                message = diag.message,
                source = "ast:${profile.languageId}"
            )
        }

        return base.copy(
            symbols = symbols,
            references = references,
            typeEdges = typeEdges,
            symbolTable = updatedTable,
            astDiagnostics = base.astDiagnostics + extraDiags
        )
    }

    private fun buildFromSemanticSnapshot(
        context: SemanticAnalysisContext,
        snapshot: AstSemanticSnapshot
    ): FileSemanticModel {
        val doc = context.document
        val text = doc.text
        val uri = context.uri
        val parseResult = context.parseResult

        val packageOrNamespace = extractPackageOrNamespace(text, parseResult.structuralInfo.outlineSymbols)
        val imports = extractImports(uri, text, parseResult.structuralInfo.imports)
        val exports = parseResult.structuralInfo.exports.map { exp ->
            ExportBinding(
                uri = uri,
                name = exp.name,
                isDefault = exp.isDefault,
                sourceSpecifier = exp.sourceSpecifier,
                range = clampRange(exp.range, text.length)
            )
        }

        val astDiagnostics = snapshot.diagnostics.map { diag ->
            LintDiagnostic(
                uri = uri,
                range = clampRange(diag.range, text.length),
                severity = when (diag.severity) {
                    AstDiagnosticSeverity.ERROR -> LintSeverity.ERROR
                    AstDiagnosticSeverity.WARNING -> LintSeverity.WARNING
                    AstDiagnosticSeverity.INFO -> LintSeverity.INFO
                    AstDiagnosticSeverity.HINT -> LintSeverity.HINT
                },
                code = LintCode.SYNTAX_ERROR,
                message = diag.message,
                source = "ast:${profile.languageId}"
            )
        }

        val fileScope = MutableScope(
            id = 0,
            parentId = null,
            kind = ScopeKind.FILE,
            name = packageOrNamespace ?: uri.substringAfterLast('/'),
            range = TextRange.of(0, text.length)
        )
        val scopes = arrayListOf(fileScope)
        val symbolIdByQualified = HashMap<String, String>()
        val scopeIdByQualified = HashMap<String, Int>()
        val symbols = ArrayList<IndexedSymbol>(snapshot.symbols.size)
        val typeEdges = ArrayList<TypeHierarchyEdge>()
        val classLikeHeaders = HashMap<String, IndexedSymbol>()

        for (raw in snapshot.symbols) {
            val range = clampRange(raw.range, text.length)
            val selRange = clampRange(raw.selectionRange, text.length)
            val kind = mapSemanticSymbolKind(raw.kind)
            val symbolId = "$uri#${raw.qualifiedName}@${selRange.start}"
            symbolIdByQualified[raw.qualifiedName] = symbolId

            val containerId = raw.containerQualifiedName?.let { symbolIdByQualified[it] }
            val parentScopeId = raw.containerQualifiedName?.let { scopeIdByQualified[it] } ?: fileScope.id
            val parentScope = scopes.getOrElse(parentScopeId) { fileScope }

            val params = raw.parameterNames.mapIndexed { idx, pName ->
                ParameterInfo(
                    name = pName,
                    typeText = raw.parameterTypes.getOrNull(idx)
                )
            }
            val visibility = mapSemanticVisibility(raw.visibility)
            val signature = raw.signature ?: buildSignature(raw.name, kind, params, raw.returnType ?: raw.typeText, raw.superTypes)

            val indexed = IndexedSymbol(
                id = symbolId,
                name = raw.name,
                qualifiedName = raw.qualifiedName,
                kind = kind,
                uri = uri,
                languageId = profile.languageId,
                range = range,
                selectionRange = selRange,
                containerId = containerId,
                containerQualifiedName = raw.containerQualifiedName,
                visibility = visibility,
                typeText = raw.typeText ?: if (kind == SymbolKind.CLASS || kind == SymbolKind.STRUCT || kind == SymbolKind.INTERFACE || kind == SymbolKind.ENUM) raw.name else raw.returnType,
                returnType = raw.returnType,
                parameters = params,
                superTypes = raw.superTypes,
                isMutable = raw.isMutable,
                isStatic = raw.isStatic,
                isAbstract = raw.isAbstract,
                isAsync = raw.isAsync,
                docComment = raw.docComment,
                signature = signature,
                scopeId = parentScope.id
            )
            symbols.add(indexed)
            parentScope.symbolIds.add(indexed.id)

            if (indexed.isTypeDeclaration()) {
                classLikeHeaders[indexed.name] = indexed
            }

            val childScopeKind = when (kind) {
                SymbolKind.NAMESPACE, SymbolKind.MODULE, SymbolKind.PACKAGE -> ScopeKind.NAMESPACE
                SymbolKind.CLASS, SymbolKind.INTERFACE, SymbolKind.ENUM, SymbolKind.STRUCT, SymbolKind.TRAIT, SymbolKind.PROTOCOL -> ScopeKind.CLASS
                SymbolKind.FUNCTION, SymbolKind.METHOD, SymbolKind.CONSTRUCTOR -> ScopeKind.FUNCTION
                else -> null
            }
            if (childScopeKind != null) {
                val childScope = MutableScope(scopes.size, parentScope.id, childScopeKind, raw.name, range)
                scopes.add(childScope)
                scopeIdByQualified[raw.qualifiedName] = childScope.id
            }

            for (superName in raw.superTypes) {
                typeEdges.add(
                    TypeHierarchyEdge(
                        subTypeId = indexed.id,
                        subTypeName = indexed.name,
                        superTypeName = superName,
                        superTypeId = null,
                        uri = uri,
                        range = selRange,
                        relation = TypeRelationKind.EXTENDS
                    )
                )
            }
        }

        val frozenScopes = scopes.map { it.toScopeNode() }
        val tempTable = SymbolTable(frozenScopes, symbols)
        val symbolsByName = symbols.groupBy { it.name }

        val rawRefs = snapshot.references.map { ref ->
            val range = clampRange(ref.range, text.length)
            val scopeId = tempTable.innermostScopeAt(range.start)?.id ?: fileScope.id
            SymbolReference(
                uri = uri,
                range = range,
                name = ref.name,
                kind = mapSemanticReferenceKind(ref.kind),
                scopeId = scopeId,
                receiverName = ref.qualifier,
                argCount = ref.argumentCount,
                isWrite = ref.isWrite
            )
        }
        val resolvedReferences = rawRefs.map { ref ->
            resolveLocalReference(ref, tempTable, symbolsByName, classLikeHeaders)
        }

        val semanticTokens = buildSemanticTokens(symbols, resolvedReferences)

        return FileSemanticModel(
            uri = uri,
            languageId = profile.languageId,
            contentHash = context.contentHash,
            packageOrNamespace = packageOrNamespace,
            symbols = symbols,
            references = resolvedReferences,
            imports = imports,
            exports = exports,
            callEdges = emptyList(),
            typeEdges = typeEdges,
            symbolTable = tempTable,
            astDiagnostics = astDiagnostics,
            localDiagnostics = emptyList(),
            inlayHints = emptyList(),
            semanticTokens = semanticTokens
        )
    }

    private fun mapSemanticSymbolKind(kind: String): SymbolKind = when (kind.lowercase()) {
        "package" -> SymbolKind.PACKAGE
        "namespace" -> SymbolKind.NAMESPACE
        "module" -> SymbolKind.MODULE
        "class" -> SymbolKind.CLASS
        "interface" -> SymbolKind.INTERFACE
        "struct" -> SymbolKind.STRUCT
        "enum" -> SymbolKind.ENUM
        "enum_member", "enummember" -> SymbolKind.ENUM_MEMBER
        "trait" -> SymbolKind.TRAIT
        "protocol" -> SymbolKind.PROTOCOL
        "function" -> SymbolKind.FUNCTION
        "method" -> SymbolKind.METHOD
        "constructor" -> SymbolKind.CONSTRUCTOR
        "property" -> SymbolKind.PROPERTY
        "field" -> SymbolKind.FIELD
        "constant", "const" -> SymbolKind.CONSTANT
        "parameter", "param" -> SymbolKind.PARAMETER
        "type_alias", "typealias" -> SymbolKind.TYPE_ALIAS
        else -> SymbolKind.VARIABLE
    }

    private fun mapSemanticVisibility(visibility: String): SymbolVisibility = when (visibility.lowercase()) {
        "private" -> SymbolVisibility.PRIVATE
        "protected" -> SymbolVisibility.PROTECTED
        "internal" -> SymbolVisibility.INTERNAL
        else -> SymbolVisibility.PUBLIC
    }

    private fun mapSemanticReferenceKind(kind: String): ReferenceKind = when (kind.lowercase()) {
        "call" -> ReferenceKind.CALL
        "member_call", "membercall" -> ReferenceKind.MEMBER_CALL
        "member_access", "memberaccess" -> ReferenceKind.MEMBER_ACCESS
        "instantiation", "new" -> ReferenceKind.INSTANTIATION
        "type_reference", "typeref", "type" -> ReferenceKind.TYPE_REFERENCE
        "inheritance", "extends", "implements" -> ReferenceKind.INHERITANCE
        "write", "assign" -> ReferenceKind.WRITE
        else -> ReferenceKind.READ
    }

    private data class FunctionBodyTask(
        val symbol: IndexedSymbol,
        val enclosingClass: IndexedSymbol?,
        val scope: MutableScope,
        val bodyStart: Int,
        val bodyEnd: Int
    )

    private class MutableScope(
        val id: Int,
        val parentId: Int?,
        val kind: ScopeKind,
        val name: String?,
        val range: TextRange
    ) {
        val symbolIds: ArrayList<String> = ArrayList()
        fun toScopeNode(): ScopeNode = ScopeNode(id, parentId, kind, name, range, symbolIds.toList())
    }

    private fun processOutlineSymbol(
        outline: AstOutlineSymbol,
        parentSymbol: IndexedSymbol?,
        parentScope: MutableScope,
        packagePrefix: String?,
        uri: String,
        doc: SourceDocument,
        symbols: MutableList<IndexedSymbol>,
        references: MutableList<SymbolReference>,
        typeEdges: MutableList<TypeHierarchyEdge>,
        scopes: MutableList<MutableScope>,
        declarationSelectionStarts: MutableSet<Int>,
        functionBodiesToScan: MutableList<FunctionBodyTask>,
        classLikeHeaders: MutableMap<String, IndexedSymbol>
    ) {
        val text = doc.text
        val range = clampRange(outline.range, text.length)
        val selRange = clampRange(outline.selectionRange, text.length)
        val kind = mapSymbolKind(outline.kind, parentSymbol)
        val qualifiedName = buildQualifiedName(parentSymbol?.qualifiedName ?: packagePrefix, outline.name)
        val symbolId = "$uri#$qualifiedName@${selRange.start}"

        val headerSlice = extractHeaderSlice(text, range)
        val visibility = parseVisibility(headerSlice, outline.name)
        val isMutable = parseMutability(headerSlice, kind, outline.detail)
        val isStatic = headerSlice.contains("static ") || headerSlice.contains("companion ")
        val isAbstract = headerSlice.contains("abstract ") || headerSlice.contains("interface ") || headerSlice.contains("protocol ") || headerSlice.contains("trait ")
        val isAsync = headerSlice.contains("async ") || headerSlice.contains("suspend ")
        val isDeprecated = text.substring((range.start - 80).coerceAtLeast(0), range.start).contains("@Deprecated", ignoreCase = true) ||
            text.substring((range.start - 80).coerceAtLeast(0), range.start).contains("@deprecated", ignoreCase = true)

        val docComment = SourceTextScanner.extractDocCommentBefore(text, range.start)
            ?: extractPythonDocstring(text, range)

        val params = if (kind == SymbolKind.FUNCTION || kind == SymbolKind.METHOD || kind == SymbolKind.CONSTRUCTOR || kind == SymbolKind.CLASS) {
            parseParameters(text, range, selRange)
        } else {
            emptyList()
        }

        val returnOrType = when (kind) {
            SymbolKind.FUNCTION, SymbolKind.METHOD -> parseReturnType(headerSlice, outline.detail)
            SymbolKind.CONSTRUCTOR -> parentSymbol?.name ?: outline.name
            SymbolKind.PROPERTY, SymbolKind.FIELD, SymbolKind.VARIABLE, SymbolKind.CONSTANT, SymbolKind.COLUMN ->
                parseFieldOrPropertyType(headerSlice, outline.detail)
            else -> outline.detail?.takeIf { it.isNotBlank() }
        }

        val superTypePairs = if (kind in setOf(
                SymbolKind.CLASS, SymbolKind.INTERFACE, SymbolKind.ENUM,
                SymbolKind.STRUCT, SymbolKind.TRAIT, SymbolKind.PROTOCOL
            )
        ) {
            parseSuperTypes(headerSlice, outline.name, range.start)
        } else {
            emptyList()
        }

        val signature = buildSignature(outline.name, kind, params, returnOrType, superTypePairs.map { it.first })

        val indexed = IndexedSymbol(
            id = symbolId,
            name = outline.name,
            qualifiedName = qualifiedName,
            kind = kind,
            uri = uri,
            languageId = profile.languageId,
            range = range,
            selectionRange = selRange,
            containerId = parentSymbol?.id,
            containerQualifiedName = parentSymbol?.qualifiedName,
            visibility = visibility,
            typeText = if (kind == SymbolKind.CLASS || kind == SymbolKind.STRUCT || kind == SymbolKind.INTERFACE || kind == SymbolKind.ENUM) outline.name else returnOrType,
            returnType = returnOrType,
            parameters = params,
            superTypes = superTypePairs.map { it.first },
            isMutable = isMutable,
            isStatic = isStatic,
            isAbstract = isAbstract,
            isAsync = isAsync,
            isDeprecated = isDeprecated,
            docComment = docComment,
            signature = signature,
            scopeId = parentScope.id
        )

        symbols.add(indexed)
        parentScope.symbolIds.add(indexed.id)
        declarationSelectionStarts.add(selRange.start)

        if (indexed.isTypeDeclaration()) {
            classLikeHeaders[indexed.name] = indexed
        }

        for ((superName, relation, superRange) in superTypePairs) {
            val clampedSuperRange = clampRange(superRange, text.length)
            typeEdges.add(
                TypeHierarchyEdge(
                    subTypeId = indexed.id,
                    subTypeName = indexed.name,
                    superTypeName = superName,
                    superTypeId = null,
                    uri = uri,
                    range = clampedSuperRange,
                    relation = relation
                )
            )
            references.add(
                SymbolReference(
                    uri = uri,
                    range = clampedSuperRange,
                    name = superName,
                    kind = ReferenceKind.INHERITANCE,
                    scopeId = parentScope.id
                )
            )
            declarationSelectionStarts.add(clampedSuperRange.start)
        }

        // Create child scope for namespaces, classes, functions, etc.
        val childScopeKind = when (kind) {
            SymbolKind.NAMESPACE, SymbolKind.MODULE, SymbolKind.PACKAGE -> ScopeKind.NAMESPACE
            SymbolKind.CLASS, SymbolKind.INTERFACE, SymbolKind.ENUM, SymbolKind.STRUCT, SymbolKind.TRAIT, SymbolKind.PROTOCOL -> ScopeKind.CLASS
            SymbolKind.FUNCTION, SymbolKind.METHOD, SymbolKind.CONSTRUCTOR -> ScopeKind.FUNCTION
            else -> null
        }

        val effectiveChildScope = if (childScopeKind != null) {
            val nextId = scopes.size
            val s = MutableScope(nextId, parentScope.id, childScopeKind, outline.name, range)
            scopes.add(s)
            s
        } else {
            parentScope
        }

        // Register parameters inside function/method/primary-constructor scope
        if (params.isNotEmpty() && childScopeKind != null) {
            for (param in params) {
                val pSel = clampRange(param.selectionRange, text.length)
                val pQualified = "$qualifiedName.${param.name}"
                val pId = "$uri#$pQualified@${pSel.start}"
                val pSym = IndexedSymbol(
                    id = pId,
                    name = param.name,
                    qualifiedName = pQualified,
                    kind = if (childScopeKind == ScopeKind.CLASS) SymbolKind.PROPERTY else SymbolKind.PARAMETER,
                    uri = uri,
                    languageId = profile.languageId,
                    range = pSel,
                    selectionRange = pSel,
                    containerId = indexed.id,
                    containerQualifiedName = indexed.qualifiedName,
                    visibility = SymbolVisibility.PUBLIC,
                    typeText = param.typeText,
                    returnType = param.typeText,
                    isMutable = profile.languageId !in setOf("kotlin", "rust", "swift"),
                    scopeId = effectiveChildScope.id
                )
                symbols.add(pSym)
                effectiveChildScope.symbolIds.add(pId)
                declarationSelectionStarts.add(pSel.start)
                // Also record type reference for parameter type if non-builtin
                if (!param.typeText.isNullOrBlank()) {
                    recordTypeAnnotationReference(param.typeText, range, effectiveChildScope.id, uri, text, references, declarationSelectionStarts)
                }
            }
        }

        // Record return type annotation reference
        if ((kind == SymbolKind.FUNCTION || kind == SymbolKind.METHOD) && !returnOrType.isNullOrBlank()) {
            recordTypeAnnotationReference(returnOrType, range, parentScope.id, uri, text, references, declarationSelectionStarts)
        }

        // Recurse into outline children
        for (child in outline.children) {
            processOutlineSymbol(
                outline = child,
                parentSymbol = indexed,
                parentScope = effectiveChildScope,
                packagePrefix = packagePrefix,
                uri = uri,
                doc = doc,
                symbols = symbols,
                references = references,
                typeEdges = typeEdges,
                scopes = scopes,
                declarationSelectionStarts = declarationSelectionStarts,
                functionBodiesToScan = functionBodiesToScan,
                classLikeHeaders = classLikeHeaders
            )
        }

        if (kind == SymbolKind.FUNCTION || kind == SymbolKind.METHOD || kind == SymbolKind.CONSTRUCTOR) {
            val bodyStart = findBodyStartOffset(text, selRange.end, range.end)
            if (bodyStart in 0 until range.end) {
                val enclosingCls = if (parentSymbol?.isTypeDeclaration() == true) parentSymbol else null
                functionBodiesToScan.add(FunctionBodyTask(indexed, enclosingCls, effectiveChildScope, bodyStart, range.end))
            }
        }
    }

    private fun extractPackageOrNamespace(text: String, outlines: List<AstOutlineSymbol>): String? {
        for (sym in outlines) {
            if (sym.kind == AstOutlineSymbolKind.PACKAGE || sym.kind == AstOutlineSymbolKind.NAMESPACE) {
                return sym.name
            }
        }
        val pkgRegex = Regex("""^\s*(?:package|namespace)\s+([A-Za-z_][A-Za-z0-9_.\\]*)""", RegexOption.MULTILINE)
        return pkgRegex.find(text)?.groupValues?.getOrNull(1)?.replace('\\', '.')
    }

    private fun extractImports(
        uri: String,
        text: String,
        astImports: List<com.nexustools.knode.ast.model.AstImportRef>
    ): MutableList<ImportBinding> {
        val result = ArrayList<ImportBinding>()
        for (imp in astImports) {
            val range = clampRange(imp.range, text.length)
            val slice = text.substring(range.start, range.end)
            // Named brace imports: import { A, B as C } from './mod' or use Foo\{Bar, Baz as Qux}
            val braceMatch = Regex("""\{([^}]+)\}""").find(slice)
            if (braceMatch != null) {
                val inner = braceMatch.groupValues[1]
                var cursor = 0
                for (part in inner.split(',')) {
                    val trimmed = part.trim()
                    if (trimmed.isNotEmpty()) {
                        val asParts = trimmed.split(Regex("""\s+as\s+"""))
                        val origName = asParts[0].trim().removePrefix("type ").trim()
                        val alias = asParts.getOrNull(1)?.trim()
                        val localName = alias ?: origName
                        val idx = slice.indexOf(localName, cursor)
                        val localRange = if (idx >= 0) TextRange.of(range.start + idx, range.start + idx + localName.length) else range
                        cursor = (idx + localName.length).coerceAtLeast(cursor)
                        result.add(
                            ImportBinding(
                                uri = uri,
                                specifier = imp.specifier,
                                importedName = origName,
                                localName = localName,
                                alias = alias,
                                isWildcard = imp.isWildcard,
                                isTypeOnly = imp.isTypeOnly,
                                range = range,
                                localRange = localRange
                            )
                        )
                    } else {
                        cursor += part.length + 1
                    }
                }
                continue
            }

            // Python `from x import a, b as c`
            val pyFromMatch = Regex("""^\s*from\s+\S+\s+import\s+(.+)$""").find(slice)
            if (pyFromMatch != null) {
                val namesStr = pyFromMatch.groupValues[1]
                for (part in namesStr.split(',')) {
                    val trimmed = part.trim()
                    if (trimmed.isEmpty() || trimmed == "*") continue
                    val asParts = trimmed.split(Regex("""\s+as\s+"""))
                    val orig = asParts[0].trim()
                    val alias = asParts.getOrNull(1)?.trim()
                    val localName = alias ?: orig
                    val idx = slice.lastIndexOf(localName)
                    val localRange = if (idx >= 0) TextRange.of(range.start + idx, range.start + idx + localName.length) else range
                    result.add(
                        ImportBinding(
                            uri = uri,
                            specifier = imp.specifier,
                            importedName = orig,
                            localName = localName,
                            alias = alias,
                            isWildcard = false,
                            isTypeOnly = imp.isTypeOnly,
                            range = range,
                            localRange = localRange
                        )
                    )
                }
                continue
            }

            // Single import (Kotlin/Java/PHP/TS default/Go/C/Rust)
            val cleanSpec = imp.specifier.trim().trim('"', '\'', '<', '>')
            val tailName = cleanSpec
                .substringAfterLast('\\')
                .substringAfterLast('.')
                .substringAfterLast("::")
                .substringAfterLast('/')
                .takeIf { it.isNotEmpty() && it != "*" }
            val effectiveLocal = imp.alias ?: tailName
            val localOffset = if (effectiveLocal != null) slice.lastIndexOf(effectiveLocal) else -1
            val localRange = if (localOffset >= 0 && effectiveLocal != null) {
                TextRange.of(range.start + localOffset, range.start + localOffset + effectiveLocal.length)
            } else {
                range
            }
            result.add(
                ImportBinding(
                    uri = uri,
                    specifier = cleanSpec,
                    importedName = tailName,
                    localName = effectiveLocal,
                    alias = imp.alias,
                    isWildcard = imp.isWildcard,
                    isTypeOnly = imp.isTypeOnly,
                    range = range,
                    localRange = localRange
                )
            )
        }
        return result
    }

    private fun extractDomainSpecificSemantics(
        uri: String,
        text: String,
        fileScope: MutableScope,
        symbols: MutableList<IndexedSymbol>,
        references: MutableList<SymbolReference>,
        imports: MutableList<ImportBinding>,
        localDiagnostics: MutableList<LintDiagnostic>,
        declarationSelectionStarts: MutableSet<Int>
    ) {
        when (profile.languageId) {
            AstLanguageId.CSS -> {
                // Custom properties (--foo: ...) and SCSS variables ($bar: ...)
                val varDeclRegex = Regex("""(--[A-Za-z0-9_-]+|\$[A-Za-z_][A-Za-z0-9_-]*)\s*:""")
                for (m in varDeclRegex.findAll(text)) {
                    val name = m.groupValues[1]
                    val gRange = matchGroupRange(m, 1) ?: continue
                    val start = gRange.first
                    val r = TextRange.of(start, gRange.last + 1)
                    if (start !in declarationSelectionStarts) {
                        val sym = IndexedSymbol(
                            id = "$uri#$name@$start",
                            name = name,
                            qualifiedName = name,
                            kind = SymbolKind.VARIABLE,
                            uri = uri,
                            languageId = profile.languageId,
                            range = r,
                            selectionRange = r,
                            typeText = "css-value",
                            scopeId = fileScope.id
                        )
                        symbols.add(sym)
                        fileScope.symbolIds.add(sym.id)
                        declarationSelectionStarts.add(start)
                    }
                }
                // var(--foo) and $bar usages
                val varUseRegex = Regex("""var\(\s*(--[A-Za-z0-9_-]+)\s*(?:,|\))|(\$[A-Za-z_][A-Za-z0-9_-]*)(?!\s*:)""")
                for (m in varUseRegex.findAll(text)) {
                    val groupIdx = if (m.groups[1] != null) 1 else 2
                    val g = m.groups[groupIdx] ?: continue
                    val gRange = matchGroupRange(m, groupIdx) ?: continue
                    val start = gRange.first
                    if (start !in declarationSelectionStarts) {
                        references.add(
                            SymbolReference(
                                uri = uri,
                                range = TextRange.of(start, gRange.last + 1),
                                name = g.value,
                                kind = ReferenceKind.READ,
                                scopeId = fileScope.id
                            )
                        )
                    }
                }
                // .class and #id selectors
                val selRegex = Regex("""([.#][A-Za-z_][A-Za-z0-9_-]*)\s*[{,]""")
                for (m in selRegex.findAll(text)) {
                    val g = m.groups[1] ?: continue
                    val gRange = matchGroupRange(m, 1) ?: continue
                    val start = gRange.first
                    if (start !in declarationSelectionStarts) {
                        val r = TextRange.of(start, gRange.last + 1)
                        val sym = IndexedSymbol(
                            id = "$uri#${g.value}@$start",
                            name = g.value,
                            qualifiedName = g.value,
                            kind = SymbolKind.SELECTOR,
                            uri = uri,
                            languageId = profile.languageId,
                            range = r,
                            selectionRange = r,
                            scopeId = fileScope.id
                        )
                        symbols.add(sym)
                        fileScope.symbolIds.add(sym.id)
                        declarationSelectionStarts.add(start)
                    }
                }
            }
            AstLanguageId.HTML -> {
                // id="..." and class="..." attributes + script/link imports
                val idRegex = Regex("""\bid\s*=\s*["']([^"']+)["']""")
                for (m in idRegex.findAll(text)) {
                    val g = m.groups[1] ?: continue
                    val eqPos = m.value.indexOf('=').let { if (it >= 0) it + 1 else 0 }
                    val gRange = matchGroupRange(m, 1, eqPos) ?: continue
                    val start = gRange.first
                    val r = TextRange.of(start, gRange.last + 1)
                    val sym = IndexedSymbol(
                        id = "$uri##${g.value}@$start",
                        name = "#${g.value}",
                        qualifiedName = "#${g.value}",
                        kind = SymbolKind.SELECTOR,
                        uri = uri,
                        languageId = profile.languageId,
                        range = r,
                        selectionRange = r,
                        scopeId = fileScope.id
                    )
                    symbols.add(sym)
                    fileScope.symbolIds.add(sym.id)
                }
                val srcHrefRegex = Regex("""\b(?:src|href)\s*=\s*["']([^"']+)["']""")
                for (m in srcHrefRegex.findAll(text)) {
                    val g = m.groups[1] ?: continue
                    val eqPos = m.value.indexOf('=').let { if (it >= 0) it + 1 else 0 }
                    val gRange = matchGroupRange(m, 1, eqPos) ?: continue
                    val spec = g.value
                    if (!spec.startsWith("http://") && !spec.startsWith("https://") && !spec.startsWith("#")) {
                        imports.add(
                            ImportBinding(
                                uri = uri,
                                specifier = spec,
                                range = TextRange.of(gRange.first, gRange.last + 1)
                            )
                        )
                    }
                }
            }
            AstLanguageId.MARKDOWN -> {
                // Collect heading slugs for internal anchor verification
                val headingSlugs = HashSet<String>()
                for (sym in symbols) {
                    if (sym.kind == SymbolKind.HEADING || sym.kind == SymbolKind.MODULE || sym.kind == SymbolKind.SECTION) {
                        val slug = sym.name.lowercase()
                            .replace(Regex("""[^a-z0-9\s-]"""), "")
                            .trim()
                            .replace(Regex("""\s+"""), "-")
                        if (slug.isNotEmpty()) headingSlugs.add(slug)
                    }
                }
                // [label](target) links
                val linkRegex = Regex("""\[([^\]]+)\]\(([^)]+)\)""")
                for (m in linkRegex.findAll(text)) {
                    val targetGroup = m.groups[2] ?: continue
                    val sepPos = m.value.indexOf("](").let { if (it >= 0) it + 2 else 0 }
                    val targetRange = matchGroupRange(m, 2, sepPos) ?: continue
                    val target = targetGroup.value.trim()
                    val r = TextRange.of(targetRange.first, targetRange.last + 1)
                    if (target.startsWith('#')) {
                        val anchor = target.removePrefix("#").lowercase()
                        references.add(
                            SymbolReference(
                                uri = uri,
                                range = r,
                                name = target,
                                kind = ReferenceKind.LABEL_REF,
                                scopeId = fileScope.id
                            )
                        )
                        if (anchor.isNotEmpty() && anchor !in headingSlugs) {
                            localDiagnostics.add(
                                LintDiagnostic(
                                    uri = uri,
                                    range = r,
                                    severity = LintSeverity.WARNING,
                                    code = LintCode.UNRESOLVED_LINK,
                                    message = "Unresolved Markdown anchor '$target'"
                                )
                            )
                        }
                    } else if (!target.startsWith("http://") && !target.startsWith("https://")) {
                        imports.add(ImportBinding(uri = uri, specifier = target, range = r))
                    }
                }
            }
            AstLanguageId.JSON -> {
                // JSON $ref pointers
                val refRegex = Regex(""""${'$'}ref"\s*:\s*"([^"]+)"""")
                for (m in refRegex.findAll(text)) {
                    val g = m.groups[1] ?: continue
                    val colonPos = m.value.indexOf(':').let { if (it >= 0) it + 1 else 0 }
                    val gRange = matchGroupRange(m, 1, colonPos) ?: continue
                    val target = g.value
                    val r = TextRange.of(gRange.first, gRange.last + 1)
                    if (!target.startsWith("#")) {
                        imports.add(ImportBinding(uri = uri, specifier = target, range = r))
                    } else {
                        references.add(SymbolReference(uri = uri, range = r, name = target, kind = ReferenceKind.LABEL_REF, scopeId = fileScope.id))
                    }
                }
            }
            AstLanguageId.YAML -> {
                // YAML anchors &name and aliases *name
                val anchorRegex = Regex("""&([A-Za-z_][A-Za-z0-9_-]*)""")
                for (m in anchorRegex.findAll(text)) {
                    val g = m.groups[1] ?: continue
                    val gRange = matchGroupRange(m, 1, 1) ?: continue
                    val r = TextRange.of(gRange.first, gRange.last + 1)
                    val sym = IndexedSymbol(
                        id = "$uri#&${g.value}@${r.start}",
                        name = g.value,
                        qualifiedName = g.value,
                        kind = SymbolKind.CONSTANT,
                        uri = uri,
                        languageId = profile.languageId,
                        range = r,
                        selectionRange = r,
                        scopeId = fileScope.id
                    )
                    symbols.add(sym)
                    fileScope.symbolIds.add(sym.id)
                }
                val aliasRegex = Regex("""\*([A-Za-z_][A-Za-z0-9_-]*)""")
                for (m in aliasRegex.findAll(text)) {
                    val g = m.groups[1] ?: continue
                    val gRange = matchGroupRange(m, 1, 1) ?: continue
                    references.add(
                        SymbolReference(
                            uri = uri,
                            range = TextRange.of(gRange.first, gRange.last + 1),
                            name = g.value,
                            kind = ReferenceKind.READ,
                            scopeId = fileScope.id
                        )
                    )
                }
            }
            AstLanguageId.SQL -> {
                // Extract SELECT / JOIN table & column references
                val fromJoinRegex = Regex("""\b(?:FROM|JOIN|INTO|UPDATE)\s+([A-Za-z_][A-Za-z0-9_]*)\b""", RegexOption.IGNORE_CASE)
                for (m in fromJoinRegex.findAll(text)) {
                    val g = m.groups[1] ?: continue
                    val wsPos = m.value.indexOfFirst { it.isWhitespace() }.coerceAtLeast(0)
                    val gRange = matchGroupRange(m, 1, wsPos) ?: continue
                    references.add(
                        SymbolReference(
                            uri = uri,
                            range = TextRange.of(gRange.first, gRange.last + 1),
                            name = g.value,
                            kind = ReferenceKind.TYPE_REFERENCE,
                            scopeId = fileScope.id
                        )
                    )
                }
            }
            AstLanguageId.SHELL -> {
                // $VAR and ${VAR} variable references
                val shVarRegex = Regex("""\$\{?([A-Za-z_][A-Za-z0-9_]*)\}?""")
                for (m in shVarRegex.findAll(text)) {
                    val g = m.groups[1] ?: continue
                    val gRange = matchGroupRange(m, 1, 1) ?: continue
                    if (gRange.first !in declarationSelectionStarts) {
                        references.add(
                            SymbolReference(
                                uri = uri,
                                range = TextRange.of(gRange.first, gRange.last + 1),
                                name = g.value,
                                kind = ReferenceKind.READ,
                                scopeId = fileScope.id
                            )
                        )
                    }
                }
            }
            else -> {}
        }
    }

    private fun scanTopLevelStatements(
        uri: String,
        text: String,
        coveredRanges: List<TextRange>,
        fileScope: MutableScope,
        symbols: MutableList<IndexedSymbol>,
        references: MutableList<SymbolReference>,
        callEdges: MutableList<CallEdge>,
        inlayHints: MutableList<InlayHint>,
        localDiagnostics: MutableList<LintDiagnostic>,
        declarationSelectionStarts: MutableSet<Int>,
        allTokens: List<ScannedToken>
    ) {
        val topTokens = allTokens.filter { tok ->
            tok.kind != ScannedTokenKind.COMMENT &&
                tok.kind != ScannedTokenKind.DOC_COMMENT &&
                coveredRanges.none { r -> tok.start >= r.start && tok.end <= r.end }
        }
        extractDeclsAndRefsFromTokens(
            uri = uri,
            text = text,
            tokens = topTokens,
            enclosingCallable = null,
            enclosingClass = null,
            scope = fileScope,
            symbols = symbols,
            references = references,
            callEdges = callEdges,
            inlayHints = inlayHints,
            localDiagnostics = localDiagnostics,
            declarationSelectionStarts = declarationSelectionStarts
        )
    }

    private fun scanBodyStatementsAndExpressions(
        uri: String,
        text: String,
        bodyStart: Int,
        bodyEnd: Int,
        enclosingCallable: IndexedSymbol,
        enclosingClass: IndexedSymbol?,
        scope: MutableScope,
        symbols: MutableList<IndexedSymbol>,
        references: MutableList<SymbolReference>,
        callEdges: MutableList<CallEdge>,
        inlayHints: MutableList<InlayHint>,
        localDiagnostics: MutableList<LintDiagnostic>,
        declarationSelectionStarts: MutableSet<Int>,
        allTokens: List<ScannedToken>
    ) {
        val bodyTokens = allTokens.filter { tok ->
            tok.kind != ScannedTokenKind.COMMENT &&
                tok.kind != ScannedTokenKind.DOC_COMMENT &&
                tok.start >= bodyStart &&
                tok.end <= bodyEnd
        }
        extractDeclsAndRefsFromTokens(
            uri = uri,
            text = text,
            tokens = bodyTokens,
            enclosingCallable = enclosingCallable,
            enclosingClass = enclosingClass,
            scope = scope,
            symbols = symbols,
            references = references,
            callEdges = callEdges,
            inlayHints = inlayHints,
            localDiagnostics = localDiagnostics,
            declarationSelectionStarts = declarationSelectionStarts
        )
    }

    private fun extractDeclsAndRefsFromTokens(
        uri: String,
        text: String,
        tokens: List<ScannedToken>,
        enclosingCallable: IndexedSymbol?,
        enclosingClass: IndexedSymbol?,
        scope: MutableScope,
        symbols: MutableList<IndexedSymbol>,
        references: MutableList<SymbolReference>,
        callEdges: MutableList<CallEdge>,
        inlayHints: MutableList<InlayHint>,
        localDiagnostics: MutableList<LintDiagnostic>,
        declarationSelectionStarts: MutableSet<Int>
    ) {
        var i = 0
        while (i < tokens.size) {
            val tok = tokens[i]

            // 1. Variable / constant declarations inside body
            if (tok.kind == ScannedTokenKind.IDENT) {
                val declResult = tryParseLocalVariableDeclaration(
                    uri = uri,
                    text = text,
                    tokens = tokens,
                    startIdx = i,
                    enclosingCallable = enclosingCallable,
                    scope = scope,
                    symbols = symbols,
                    references = references,
                    inlayHints = inlayHints,
                    localDiagnostics = localDiagnostics,
                    declarationSelectionStarts = declarationSelectionStarts
                )
                if (declResult > i) {
                    i = declResult
                    continue
                }
            }

            // 2. Skip import/package statements already parsed via structuralInfo
            if (tok.kind == ScannedTokenKind.IDENT && tok.text in setOf("import", "package", "use", "namespace", "from")) {
                val lineEnd = text.indexOf('\n', tok.start).let { if (it < 0) text.length else it }
                while (i < tokens.size && tokens[i].start < lineEnd) i++
                continue
            }

            // 3. Member access or member call: receiver . member  or  receiver ?. member  or  receiver -> member
            if (tok.kind == ScannedTokenKind.IDENT &&
                tok.text !in profile.keywords &&
                i + 2 < tokens.size &&
                tokens[i + 1].kind == ScannedTokenKind.PUNCT &&
                tokens[i + 1].text in setOf(".", "?.", "->", "::") &&
                tokens[i + 2].kind == ScannedTokenKind.IDENT
            ) {
                val recvTok = tok
                // Record receiver read (unless it's `this`/`self`/`super` which resolve to enclosingClass)
                if (recvTok.start !in declarationSelectionStarts && recvTok.text !in setOf("this", "self", "super")) {
                    references.add(
                        SymbolReference(
                            uri = uri,
                            range = recvTok.range,
                            name = recvTok.text,
                            kind = ReferenceKind.READ,
                            scopeId = scope.id
                        )
                    )
                }

                // Walk chained member accesses: a.b.c(...)
                var curIdx = i
                var curRecvName: String? = recvTok.text
                var curRecvType: String? = resolveReceiverType(recvTok.text, scope, symbols, enclosingClass)
                while (curIdx + 2 < tokens.size &&
                    tokens[curIdx + 1].kind == ScannedTokenKind.PUNCT &&
                    tokens[curIdx + 1].text in setOf(".", "?.", "->", "::") &&
                    tokens[curIdx + 2].kind == ScannedTokenKind.IDENT
                ) {
                    val memberTok = tokens[curIdx + 2]
                    val nextTok = tokens.getOrNull(curIdx + 3)
                    val isCall = nextTok?.kind == ScannedTokenKind.PUNCT && nextTok.text == "("
                    val isWrite = !isCall && nextTok?.kind == ScannedTokenKind.PUNCT && nextTok.text in setOf("=", "+=", "-=", "*=", "/=")

                    var argCount: Int? = null
                    var argRanges: List<TextRange> = emptyList()
                    var argTypes: List<String?> = emptyList()
                    if (isCall && nextTok != null) {
                        val closeParen = SourceTextScanner.findMatchingParen(text, nextTok.start)
                        if (closeParen > nextTok.start) {
                            val args = SourceTextScanner.splitTopLevelArgs(text, nextTok.start + 1, closeParen)
                            argCount = args.size
                            argRanges = args.map { it.range }
                            val tempTable = SymbolTable(listOf(scope.toScopeNode()), symbols)
                            val byName = symbols.groupBy { it.name }
                            argTypes = args.map { arg ->
                                SourceTextScanner.inferLiteralOrExprType(arg.text, scope.id, tempTable, byName, profile)
                            }
                        }
                    }

                    if (memberTok.start !in declarationSelectionStarts) {
                        references.add(
                            SymbolReference(
                                uri = uri,
                                range = memberTok.range,
                                name = memberTok.text,
                                kind = if (isCall) ReferenceKind.MEMBER_CALL else ReferenceKind.MEMBER_ACCESS,
                                scopeId = scope.id,
                                receiverName = curRecvName,
                                receiverType = curRecvType,
                                argCount = argCount,
                                argumentTypes = argTypes,
                                argumentRanges = argRanges,
                                isWrite = isWrite
                            )
                        )
                    }
                    if (isCall && enclosingCallable != null) {
                        callEdges.add(
                            CallEdge(
                                callerSymbolId = enclosingCallable.id,
                                calleeSymbolId = null,
                                calleeName = memberTok.text,
                                callerUri = uri,
                                callRange = memberTok.range
                            )
                        )
                    }
                    curRecvName = memberTok.text
                    curRecvType = resolveMemberReturnType(curRecvType, memberTok.text, symbols)
                    curIdx += 2
                }
                i = curIdx + 1
                continue
            }

            // 4. Standalone function/constructor call: ident(...)
            if (tok.kind == ScannedTokenKind.IDENT &&
                tok.text !in profile.keywords &&
                tok.start !in declarationSelectionStarts &&
                i + 1 < tokens.size &&
                tokens[i + 1].kind == ScannedTokenKind.PUNCT &&
                tokens[i + 1].text == "("
            ) {
                val openParen = tokens[i + 1].start
                val closeParen = SourceTextScanner.findMatchingParen(text, openParen)
                val args = if (closeParen > openParen) {
                    SourceTextScanner.splitTopLevelArgs(text, openParen + 1, closeParen)
                } else {
                    emptyList()
                }
                val tempTable = SymbolTable(listOf(scope.toScopeNode()), symbols)
                val byName = symbols.groupBy { it.name }
                val argTypes = args.map { arg ->
                    SourceTextScanner.inferLiteralOrExprType(arg.text, scope.id, tempTable, byName, profile)
                }
                references.add(
                    SymbolReference(
                        uri = uri,
                        range = tok.range,
                        name = tok.text,
                        kind = ReferenceKind.CALL,
                        scopeId = scope.id,
                        argCount = args.size,
                        argumentTypes = argTypes,
                        argumentRanges = args.map { it.range }
                    )
                )
                if (enclosingCallable != null) {
                    callEdges.add(
                        CallEdge(
                            callerSymbolId = enclosingCallable.id,
                            calleeSymbolId = null,
                            calleeName = tok.text,
                            callerUri = uri,
                            callRange = tok.range
                        )
                    )
                }
                i++
                continue
            }

            // 5. Assignment write: ident = ... or ident += ...
            if (tok.kind == ScannedTokenKind.IDENT &&
                tok.text !in profile.keywords &&
                tok.start !in declarationSelectionStarts &&
                i + 1 < tokens.size &&
                tokens[i + 1].kind == ScannedTokenKind.PUNCT &&
                tokens[i + 1].text in setOf("=", "+=", "-=", "*=", "/=")
            ) {
                val rhsStart = tokens[i + 1].end
                val rhsEnd = findStatementEnd(text, rhsStart)
                val rhsExpr = if (rhsEnd > rhsStart) text.substring(rhsStart, rhsEnd).trim() else ""
                val tempTable = SymbolTable(listOf(scope.toScopeNode()), symbols)
                val byName = symbols.groupBy { it.name }
                val rhsType = SourceTextScanner.inferLiteralOrExprType(rhsExpr, scope.id, tempTable, byName, profile)
                references.add(
                    SymbolReference(
                        uri = uri,
                        range = tok.range,
                        name = tok.text,
                        kind = ReferenceKind.WRITE,
                        scopeId = scope.id,
                        argumentTypes = listOf(rhsType),
                        isWrite = true
                    )
                )
                i++
                continue
            }

            // 6. Plain identifier read (skip named argument labels `foo(bar = 1)` and declaration headers)
            if (tok.kind == ScannedTokenKind.IDENT &&
                tok.text !in profile.keywords &&
                tok.start !in declarationSelectionStarts
            ) {
                // Skip type annotation keywords handled elsewhere, or label `name:` in object literal / named param
                val next = tokens.getOrNull(i + 1)
                val prev = tokens.getOrNull(i - 1)
                val isLabel = next?.kind == ScannedTokenKind.PUNCT && next.text == ":" && prev?.kind == ScannedTokenKind.PUNCT && prev.text in setOf("{", ",", "(")
                if (!isLabel) {
                    val isTypeRef = prev?.kind == ScannedTokenKind.PUNCT && prev.text in setOf(":", "<", "->") && tok.text.firstOrNull()?.isUpperCase() == true
                    references.add(
                        SymbolReference(
                            uri = uri,
                            range = tok.range,
                            name = tok.text,
                            kind = if (isTypeRef) ReferenceKind.TYPE_REFERENCE else ReferenceKind.READ,
                            scopeId = scope.id
                        )
                    )
                }
            }

            i++
        }
    }

    private fun tryParseLocalVariableDeclaration(
        uri: String,
        text: String,
        tokens: List<ScannedToken>,
        startIdx: Int,
        enclosingCallable: IndexedSymbol?,
        scope: MutableScope,
        symbols: MutableList<IndexedSymbol>,
        references: MutableList<SymbolReference>,
        inlayHints: MutableList<InlayHint>,
        localDiagnostics: MutableList<LintDiagnostic>,
        declarationSelectionStarts: MutableSet<Int>
    ): Int {
        val tok = tokens[startIdx]
        val lineStart = (text.lastIndexOf('\n', tok.start - 1) + 1).coerceAtLeast(0)
        val atLineStart = text.substring(lineStart, tok.start).isBlank()

        // Pattern A: keyword-introduced var/val/let/const/mut/local/export/readonly
        val isDeclKeyword = tok.text in setOf("val", "var", "let", "const", "readonly", "local", "export")
        if (isDeclKeyword) {
            var nameIdx = startIdx + 1
            if (nameIdx < tokens.size && tokens[nameIdx].text == "mut") {
                nameIdx++
            }
            if (nameIdx < tokens.size && tokens[nameIdx].kind == ScannedTokenKind.IDENT) {
                val nameTok = tokens[nameIdx]
                if (nameTok.start in declarationSelectionStarts) return startIdx
                // Skip destructuring or function/class etc.
                val afterName = tokens.getOrNull(nameIdx + 1)
                if (afterName != null && (afterName.text == ":" || afterName.text == "=" || afterName.text == ";")) {
                    var declaredType: String? = null
                    var eqIdx = nameIdx + 1
                    if (afterName.text == ":") {
                        val typeTokens = ArrayList<String>()
                        var k = nameIdx + 2
                        while (k < tokens.size && tokens[k].text != "=" && tokens[k].text != ";" && text.substring(tokens[k - 1].end, tokens[k].start).none { it == '\n' }) {
                            typeTokens.add(tokens[k].text)
                            k++
                        }
                        declaredType = typeTokens.joinToString("").trim().takeIf { it.isNotEmpty() }
                        if (declaredType != null) {
                            recordTypeAnnotationReference(declaredType, TextRange.of(afterName.start, tokens[k - 1].end), scope.id, uri, text, references, declarationSelectionStarts)
                        }
                        eqIdx = k
                    }
                    var inferredType: String? = null
                    var stmtEnd = tokens.getOrNull(eqIdx)?.end ?: nameTok.end
                    if (eqIdx < tokens.size && tokens[eqIdx].text == "=") {
                        val exprStart = tokens[eqIdx].end
                        val exprEnd = findStatementEnd(text, exprStart)
                        stmtEnd = exprEnd
                        if (exprEnd > exprStart) {
                            val exprText = text.substring(exprStart, exprEnd).trim()
                            val tempTable = SymbolTable(listOf(scope.toScopeNode()), symbols)
                            inferredType = SourceTextScanner.inferLiteralOrExprType(
                                exprText,
                                scope.id,
                                tempTable,
                                symbols.groupBy { it.name },
                                profile
                            )
                        }
                    }

                    val finalType = declaredType ?: inferredType
                    val isMut = tok.text !in profile.immutableKeywords && !(profile.languageId == "rust" && tokens.getOrNull(startIdx + 1)?.text != "mut")
                    val qName = buildQualifiedName(enclosingCallable?.qualifiedName, nameTok.text)
                    val symId = "$uri#$qName@${nameTok.start}"
                    val sym = IndexedSymbol(
                        id = symId,
                        name = nameTok.text,
                        qualifiedName = qName,
                        kind = if (tok.text == "const" || tok.text == "readonly") SymbolKind.CONSTANT else SymbolKind.VARIABLE,
                        uri = uri,
                        languageId = profile.languageId,
                        range = TextRange.of(tok.start, stmtEnd.coerceAtLeast(nameTok.end)),
                        selectionRange = nameTok.range,
                        containerId = enclosingCallable?.id,
                        containerQualifiedName = enclosingCallable?.qualifiedName,
                        typeText = finalType,
                        returnType = finalType,
                        isMutable = isMut,
                        signature = "${tok.text} ${nameTok.text}${if (finalType != null) ": $finalType" else ""}",
                        scopeId = scope.id
                    )
                    symbols.add(sym)
                    scope.symbolIds.add(symId)
                    declarationSelectionStarts.add(nameTok.start)

                    if (declaredType == null && inferredType != null) {
                        inlayHints.add(InlayHint(nameTok.end, ": $inferredType", InlayHintKind.TYPE, paddingLeft = true))
                    }
                    if (declaredType != null && inferredType != null && !profile.areTypesCompatible(declaredType, inferredType)) {
                        localDiagnostics.add(
                            LintDiagnostic(
                                uri = uri,
                                range = TextRange.of(tok.start, stmtEnd.coerceAtLeast(nameTok.end)),
                                severity = LintSeverity.ERROR,
                                code = LintCode.TYPE_MISMATCH,
                                message = "Type mismatch: cannot assign '$inferredType' to '${nameTok.text}' of type '$declaredType'"
                            )
                        )
                    }
                    // Advance past `=` so RHS tokens still get scanned for calls/refs!
                    return if (eqIdx < tokens.size && tokens[eqIdx].text == "=") eqIdx + 1 else nameIdx + 1
                }
            }
        }

        // Pattern B: Go short variable declaration `name := expr`
        if (profile.languageId == "go" && startIdx + 1 < tokens.size && tokens[startIdx + 1].text == ":=") {
            if (tok.start !in declarationSelectionStarts) {
                val exprStart = tokens[startIdx + 1].end
                val exprEnd = findStatementEnd(text, exprStart)
                val exprText = if (exprEnd > exprStart) text.substring(exprStart, exprEnd).trim() else ""
                val tempTable = SymbolTable(listOf(scope.toScopeNode()), symbols)
                val inferred = SourceTextScanner.inferLiteralOrExprType(exprText, scope.id, tempTable, symbols.groupBy { it.name }, profile)
                val qName = buildQualifiedName(enclosingCallable?.qualifiedName, tok.text)
                val symId = "$uri#$qName@${tok.start}"
                val sym = IndexedSymbol(
                    id = symId,
                    name = tok.text,
                    qualifiedName = qName,
                    kind = SymbolKind.VARIABLE,
                    uri = uri,
                    languageId = profile.languageId,
                    range = TextRange.of(tok.start, exprEnd.coerceAtLeast(tok.end)),
                    selectionRange = tok.range,
                    containerId = enclosingCallable?.id,
                    typeText = inferred,
                    isMutable = true,
                    scopeId = scope.id
                )
                symbols.add(sym)
                scope.symbolIds.add(symId)
                declarationSelectionStarts.add(tok.start)
                return startIdx + 2
            }
        }

        // Pattern C: Python/Ruby/PHP local assignment at start of line `name = expr` or `name: type = expr`
        if (atLineStart &&
            profile.languageId in setOf("python", "ruby", "php", "shell") &&
            tok.text !in profile.keywords &&
            tok.start !in declarationSelectionStarts
        ) {
            val next = tokens.getOrNull(startIdx + 1)
            val isTypedPy = profile.languageId == "python" && next?.text == ":" && tokens.getOrNull(startIdx + 2)?.kind == ScannedTokenKind.IDENT
            val isSimpleAssign = next?.text == "="
            if (isTypedPy || isSimpleAssign) {
                val alreadyDeclared = symbols.any { it.name == tok.text && it.scopeId == scope.id }
                if (!alreadyDeclared) {
                    var declaredType: String? = null
                    var eqIdx = startIdx + 1
                    if (isTypedPy) {
                        declaredType = tokens[startIdx + 2].text
                        eqIdx = startIdx + 3
                    }
                    if (eqIdx < tokens.size && tokens[eqIdx].text == "=") {
                        val exprStart = tokens[eqIdx].end
                        val exprEnd = findStatementEnd(text, exprStart)
                        val exprText = if (exprEnd > exprStart) text.substring(exprStart, exprEnd).trim() else ""
                        val tempTable = SymbolTable(listOf(scope.toScopeNode()), symbols)
                        val inferred = SourceTextScanner.inferLiteralOrExprType(exprText, scope.id, tempTable, symbols.groupBy { it.name }, profile)
                        val finalType = declaredType ?: inferred
                        val qName = buildQualifiedName(enclosingCallable?.qualifiedName, tok.text)
                        val symId = "$uri#$qName@${tok.start}"
                        val sym = IndexedSymbol(
                            id = symId,
                            name = tok.text,
                            qualifiedName = qName,
                            kind = SymbolKind.VARIABLE,
                            uri = uri,
                            languageId = profile.languageId,
                            range = TextRange.of(tok.start, exprEnd.coerceAtLeast(tok.end)),
                            selectionRange = tok.range,
                            containerId = enclosingCallable?.id,
                            typeText = finalType,
                            isMutable = true,
                            scopeId = scope.id
                        )
                        symbols.add(sym)
                        scope.symbolIds.add(symId)
                        declarationSelectionStarts.add(tok.start)
                        if (declaredType != null && inferred != null && !profile.areTypesCompatible(declaredType, inferred)) {
                            localDiagnostics.add(
                                LintDiagnostic(
                                    uri = uri,
                                    range = TextRange.of(tok.start, exprEnd.coerceAtLeast(tok.end)),
                                    severity = LintSeverity.ERROR,
                                    code = LintCode.TYPE_MISMATCH,
                                    message = "Type mismatch: cannot assign '$inferred' to '${tok.text}' of type '$declaredType'"
                                )
                            )
                        }
                        return eqIdx + 1
                    }
                }
            }
        }

        // Pattern D: C/C++/Java/C#/GLSL typed local declaration `<Type> <name> = <expr>;`
        if (atLineStart &&
            profile.languageId in setOf("java", "c", "cpp", "objc", "csharp", "dart", "glsl") &&
            startIdx + 1 < tokens.size &&
            tokens[startIdx + 1].kind == ScannedTokenKind.IDENT &&
            tokens[startIdx + 1].text !in profile.keywords &&
            tok.text != "return" && tok.text != "throw" && tok.text != "delete" && tok.text != "new" &&
            tokens[startIdx + 1].start !in declarationSelectionStarts
        ) {
            val typeTok = tok
            val nameTok = tokens[startIdx + 1]
            val afterName = tokens.getOrNull(startIdx + 2)
            if (afterName != null && (afterName.text == "=" || afterName.text == ";")) {
                var inferred: String? = null
                var stmtEnd = afterName.end
                if (afterName.text == "=") {
                    val exprStart = afterName.end
                    val exprEnd = findStatementEnd(text, exprStart)
                    stmtEnd = exprEnd
                    if (exprEnd > exprStart) {
                        val exprText = text.substring(exprStart, exprEnd).trim()
                        val tempTable = SymbolTable(listOf(scope.toScopeNode()), symbols)
                        inferred = SourceTextScanner.inferLiteralOrExprType(exprText, scope.id, tempTable, symbols.groupBy { it.name }, profile)
                    }
                }
                val declaredType = if (typeTok.text in setOf("var", "auto")) inferred else typeTok.text
                val qName = buildQualifiedName(enclosingCallable?.qualifiedName, nameTok.text)
                val symId = "$uri#$qName@${nameTok.start}"
                val sym = IndexedSymbol(
                    id = symId,
                    name = nameTok.text,
                    qualifiedName = qName,
                    kind = SymbolKind.VARIABLE,
                    uri = uri,
                    languageId = profile.languageId,
                    range = TextRange.of(typeTok.start, stmtEnd.coerceAtLeast(nameTok.end)),
                    selectionRange = nameTok.range,
                    containerId = enclosingCallable?.id,
                    typeText = declaredType,
                    isMutable = true,
                    scopeId = scope.id
                )
                symbols.add(sym)
                scope.symbolIds.add(symId)
                declarationSelectionStarts.add(nameTok.start)
                if (declaredType != null && inferred != null && !profile.areTypesCompatible(declaredType, inferred)) {
                    localDiagnostics.add(
                        LintDiagnostic(
                            uri = uri,
                            range = TextRange.of(typeTok.start, stmtEnd.coerceAtLeast(nameTok.end)),
                            severity = LintSeverity.ERROR,
                            code = LintCode.TYPE_MISMATCH,
                            message = "Type mismatch: cannot assign '$inferred' to '${nameTok.text}' of type '$declaredType'"
                        )
                    )
                }
                return if (afterName.text == "=") startIdx + 3 else startIdx + 2
            }
        }

        return startIdx
    }

    private fun resolveLocalReference(
        ref: SymbolReference,
        table: SymbolTable,
        symbolsByName: Map<String, List<IndexedSymbol>>,
        classLikeHeaders: Map<String, IndexedSymbol>
    ): SymbolReference {
        if (ref.targetSymbolId != null) return ref
        if (ref.kind == ReferenceKind.LABEL_REF && ref.name.startsWith("#")) {
            val targetSlug = ref.name.removePrefix("#").lowercase()
            for (list in symbolsByName.values) {
                for (sym in list) {
                    val symSlug = sym.name.lowercase()
                        .replace(Regex("""[^a-z0-9\s-]"""), "")
                        .trim()
                        .replace(Regex("""\s+"""), "-")
                    if (symSlug == targetSlug) {
                        return ref.copy(targetSymbolId = sym.id)
                    }
                }
            }
            return ref
        }
        if (ref.kind == ReferenceKind.MEMBER_ACCESS || ref.kind == ReferenceKind.MEMBER_CALL) {
            val recvType = ref.receiverType?.substringBefore('<')?.trimEnd('?')
            if (recvType != null) {
                val typeSym = classLikeHeaders[recvType] ?: symbolsByName[recvType]?.firstOrNull { it.isTypeDeclaration() }
                if (typeSym != null) {
                    val member = symbolsByName[ref.name]?.firstOrNull { it.containerId == typeSym.id }
                    if (member != null) {
                        return ref.copy(targetSymbolId = member.id)
                    }
                }
            }
            return ref
        }
        val scoped = table.resolveInScopeChain(ref.name, ref.scopeId, ref.range.start).firstOrNull()
        if (scoped != null) {
            return ref.copy(targetSymbolId = scoped.id)
        }
        val topLevel = symbolsByName[ref.name]?.firstOrNull { it.containerId == null || it.isCallable() || it.isTypeDeclaration() }
        return if (topLevel != null) ref.copy(targetSymbolId = topLevel.id) else ref
    }

    private fun resolveReceiverType(
        recvName: String,
        scope: MutableScope,
        symbols: List<IndexedSymbol>,
        enclosingClass: IndexedSymbol?
    ): String? {
        if (recvName == "this" || recvName == "self") {
            return enclosingClass?.name
        }
        val byName = symbols.filter { it.name == recvName }
        // Prefer closest matching scope
        var cur: Int? = scope.id
        while (cur != null) {
            val match = byName.lastOrNull { it.scopeId == cur }
            if (match != null) return match.typeText ?: match.returnType
            cur = if (cur == scope.id) scope.parentId else null
        }
        return byName.firstOrNull()?.let { it.typeText ?: it.returnType }
    }

    private fun resolveMemberReturnType(
        recvType: String?,
        memberName: String,
        symbols: List<IndexedSymbol>
    ): String? {
        if (recvType == null) return null
        val typeSym = symbols.firstOrNull { it.name == recvType && it.isTypeDeclaration() } ?: return null
        val member = symbols.firstOrNull { it.containerId == typeSym.id && it.name == memberName } ?: return null
        return member.returnType ?: member.typeText
    }

    private fun mapSymbolKind(kind: AstOutlineSymbolKind, parent: IndexedSymbol?): SymbolKind = when (kind) {
        AstOutlineSymbolKind.FILE -> SymbolKind.FILE
        AstOutlineSymbolKind.MODULE -> if (profile.languageId == AstLanguageId.MARKDOWN) SymbolKind.HEADING else SymbolKind.MODULE
        AstOutlineSymbolKind.NAMESPACE -> SymbolKind.NAMESPACE
        AstOutlineSymbolKind.PACKAGE -> SymbolKind.PACKAGE
        AstOutlineSymbolKind.CLASS -> SymbolKind.CLASS
        AstOutlineSymbolKind.INTERFACE -> SymbolKind.INTERFACE
        AstOutlineSymbolKind.ENUM -> SymbolKind.ENUM
        AstOutlineSymbolKind.STRUCT -> if (profile.languageId == AstLanguageId.SQL) SymbolKind.TABLE else SymbolKind.STRUCT
        AstOutlineSymbolKind.TRAIT -> SymbolKind.TRAIT
        AstOutlineSymbolKind.PROTOCOL -> SymbolKind.PROTOCOL
        AstOutlineSymbolKind.FUNCTION -> if (parent != null && parent.isTypeDeclaration()) SymbolKind.METHOD else SymbolKind.FUNCTION
        AstOutlineSymbolKind.METHOD -> SymbolKind.METHOD
        AstOutlineSymbolKind.CONSTRUCTOR -> SymbolKind.CONSTRUCTOR
        AstOutlineSymbolKind.PROPERTY -> SymbolKind.PROPERTY
        AstOutlineSymbolKind.FIELD -> if (profile.languageId == AstLanguageId.SQL) SymbolKind.COLUMN else SymbolKind.FIELD
        AstOutlineSymbolKind.VARIABLE -> SymbolKind.VARIABLE
        AstOutlineSymbolKind.CONSTANT -> SymbolKind.CONSTANT
        AstOutlineSymbolKind.ENUM_MEMBER -> SymbolKind.ENUM_MEMBER
        AstOutlineSymbolKind.TYPE_PARAMETER -> SymbolKind.TYPE_ALIAS
        AstOutlineSymbolKind.RULE -> SymbolKind.RULE
        AstOutlineSymbolKind.SELECTOR -> SymbolKind.SELECTOR
        AstOutlineSymbolKind.SECTION -> SymbolKind.SECTION
        AstOutlineSymbolKind.TAG -> SymbolKind.TAG
    }

    private fun buildQualifiedName(prefix: String?, name: String): String =
        if (prefix.isNullOrBlank()) name else "$prefix.$name"

    private fun extractHeaderSlice(text: String, range: TextRange): String {
        val raw = text.substring(range.start, range.end)
        val braceIdx = raw.indexOf('{')
        val lineEnd = raw.indexOf('\n')
        val cut = when {
            braceIdx >= 0 && lineEnd >= 0 -> minOf(braceIdx, lineEnd + 160).coerceAtMost(raw.length)
            braceIdx >= 0 -> braceIdx
            else -> raw.length.coerceAtMost(240)
        }
        return raw.substring(0, cut)
    }

    private fun parseVisibility(header: String, name: String): SymbolVisibility = when {
        header.contains("private ") -> SymbolVisibility.PRIVATE
        header.contains("protected ") -> SymbolVisibility.PROTECTED
        header.contains("internal ") -> SymbolVisibility.INTERNAL
        header.contains("export ") -> SymbolVisibility.EXPORTED
        profile.languageId == AstLanguageId.PYTHON && name.startsWith("__") && !name.endsWith("__") -> SymbolVisibility.PRIVATE
        profile.languageId == AstLanguageId.PYTHON && name.startsWith("_") -> SymbolVisibility.INTERNAL
        else -> SymbolVisibility.PUBLIC
    }

    private fun parseMutability(header: String, kind: SymbolKind, detail: String?): Boolean {
        if (kind == SymbolKind.CONSTANT) return false
        if (header.contains("val ") || header.contains("const ") || header.contains("readonly ") || header.contains("final ")) {
            return false
        }
        if (detail == "const" || detail == "val" || detail == "readonly") return false
        return true
    }

    private fun parseParameters(text: String, declRange: TextRange, selRange: TextRange): List<ParameterInfo> {
        val searchStart = selRange.end.coerceIn(declRange.start, declRange.end)
        val openParen = text.indexOf('(', searchStart)
        if (openParen < 0 || openParen >= declRange.end) return emptyList()
        // Make sure `(` comes before `{` or `=`
        val braceBefore = text.indexOf('{', searchStart)
        if (braceBefore in 0 until openParen) return emptyList()
        val closeParen = SourceTextScanner.findMatchingParen(text, openParen, declRange.end)
        if (closeParen <= openParen) return emptyList()
        val args = SourceTextScanner.splitTopLevelArgs(text, openParen + 1, closeParen)
        if (args.isEmpty()) return emptyList()

        val result = ArrayList<ParameterInfo>(args.size)
        for (arg in args) {
            val raw = arg.text.trim()
            if (raw.isEmpty() || raw == "self" || raw == "cls" || raw == "/" || raw == "*") continue
            val isVariadic = raw.startsWith("vararg ") || raw.startsWith("...") || raw.startsWith("*")
            val eqIdx = raw.indexOf('=')
            val defaultVal = if (eqIdx >= 0) raw.substring(eqIdx + 1).trim() else null
            val beforeDefault = (if (eqIdx >= 0) raw.substring(0, eqIdx) else raw).trim()
            val cleanPrefix = beforeDefault
                .removePrefix("val ")
                .removePrefix("var ")
                .removePrefix("vararg ")
                .removePrefix("readonly ")
                .removePrefix("public ")
                .removePrefix("private ")
                .removePrefix("protected ")
                .removePrefix("...")
                .removePrefix("**")
                .removePrefix("*")
                .trim()

            val colonIdx = cleanPrefix.indexOf(':')
            val (paramName, paramType, isOptional) = if (colonIdx >= 0) {
                // `name: Type` (Kotlin, TS, Python, Rust, Swift, Dart-named)
                val lhs = cleanPrefix.substring(0, colonIdx).trim()
                val opt = lhs.endsWith("?")
                val name = lhs.removeSuffix("?").trim()
                val type = cleanPrefix.substring(colonIdx + 1).trim()
                Triple(name, type, opt || defaultVal != null)
            } else {
                // `Type name` (Java, C, C++, C#, PHP `$name`, Go `name Type`)
                val parts = cleanPrefix.split(Regex("""\s+""")).filter { it.isNotEmpty() }
                if (parts.size >= 2) {
                    if (profile.languageId == AstLanguageId.GO) {
                        Triple(parts[0], parts.drop(1).joinToString(" "), defaultVal != null)
                    } else {
                        val name = parts.last().trimStart('*', '&')
                        val type = parts.dropLast(1).joinToString(" ")
                        Triple(name, type, defaultVal != null)
                    }
                } else {
                    Triple(cleanPrefix, null, defaultVal != null)
                }
            }

            if (paramName.isNotEmpty()) {
                val nameOffsetInArg = arg.text.indexOf(paramName)
                val sel = if (nameOffsetInArg >= 0) {
                    TextRange.of(arg.range.start + nameOffsetInArg, arg.range.start + nameOffsetInArg + paramName.length)
                } else {
                    arg.range
                }
                result.add(
                    ParameterInfo(
                        name = paramName,
                        typeText = paramType,
                        isOptional = isOptional,
                        isVariadic = isVariadic,
                        defaultValue = defaultVal,
                        selectionRange = sel
                    )
                )
            }
        }
        return result
    }

    private fun parseReturnType(headerSlice: String, outlineDetail: String?): String? {
        if (!outlineDetail.isNullOrBlank() && outlineDetail != "dsl") {
            return outlineDetail.trim()
        }
        // After `)` look for `: Type` or `-> Type`
        val closeParen = headerSlice.lastIndexOf(')')
        if (closeParen >= 0) {
            val tail = headerSlice.substring(closeParen + 1).trim()
            if (tail.startsWith("->")) {
                return tail.removePrefix("->").substringBefore('{').substringBefore('=').trim().trimEnd(':').takeIf { it.isNotEmpty() }
            }
            if (tail.startsWith(":")) {
                return tail.removePrefix(":").substringBefore('{').substringBefore('=').trim().takeIf { it.isNotEmpty() }
            }
        }
        return null
    }

    private fun parseFieldOrPropertyType(
        headerSlice: String,
        outlineDetail: String?
    ): String? {
        if (!outlineDetail.isNullOrBlank() && outlineDetail !in setOf("val", "var", "const", "let", "readonly", "property", "field")) {
            return outlineDetail.trim()
        }
        val colonIdx = headerSlice.indexOf(':')
        if (colonIdx >= 0) {
            val afterColon = headerSlice.substring(colonIdx + 1).substringBefore('=').substringBefore(';').trim()
            if (afterColon.isNotEmpty()) return afterColon
        }
        // Infer from `= expr` if present
        val eqIdx = headerSlice.indexOf('=')
        if (eqIdx >= 0) {
            val rhs = headerSlice.substring(eqIdx + 1).substringBefore(';').trim()
            return SourceTextScanner.inferLiteralOrExprType(rhs, 0, SymbolTable(emptyList(), emptyList()), emptyMap(), profile)
        }
        return null
    }

    private fun parseSuperTypes(
        headerSlice: String,
        className: String,
        baseOffset: Int
    ): List<Triple<String, TypeRelationKind, TextRange>> {
        val result = ArrayList<Triple<String, TypeRelationKind, TextRange>>()
        val nameIdx = headerSlice.indexOf(className)
        if (nameIdx < 0) return result
        val afterName = headerSlice.substring(nameIdx + className.length)

        // Skip optional type parameters `<...>` and primary constructor `(...)` (except Python bases `(Base)`)
        var scanPos = 0
        if (profile.languageId != AstLanguageId.PYTHON && profile.languageId != AstLanguageId.RUST) {
            // Skip `<...>`
            if (scanPos < afterName.length && afterName[scanPos] == '<') {
                val close = afterName.indexOf('>', scanPos)
                if (close > scanPos) scanPos = close + 1
            }
            // Skip primary constructor `(...)`
            while (scanPos < afterName.length && afterName[scanPos].isWhitespace()) scanPos++
            if (scanPos < afterName.length && afterName[scanPos] == '(') {
                val close = SourceTextScanner.findMatchingParen(afterName, scanPos)
                if (close > scanPos) scanPos = close + 1
            }
        }

        val tail = afterName.substring(scanPos)
        val tailBase = baseOffset + nameIdx + className.length + scanPos

        when (profile.languageId) {
            AstLanguageId.PYTHON -> {
                val parenMatch = Regex("""^\s*\(([^)]+)\)""").find(tail)
                if (parenMatch != null) {
                    val gRange = matchGroupRange(parenMatch, 1, parenMatch.value.indexOf('(') + 1)
                    if (gRange != null) {
                        val basesStr = parenMatch.groupValues[1]
                        val basesStart = tailBase + gRange.first
                        addSuperTypeList(basesStr, basesStart, TypeRelationKind.EXTENDS, result)
                    }
                }
            }
            AstLanguageId.RUBY -> {
                val ltMatch = Regex("""^\s*<\s*([A-Za-z_][A-Za-z0-9_:]*)""").find(tail)
                if (ltMatch != null) {
                    val g = ltMatch.groups[1]
                    val gRange = matchGroupRange(ltMatch, 1, ltMatch.value.indexOf('<') + 1)
                    if (g != null && gRange != null) {
                        result.add(Triple(g.value, TypeRelationKind.EXTENDS, TextRange.of(tailBase + gRange.first, tailBase + gRange.last + 1)))
                    }
                }
            }
            AstLanguageId.JAVA, AstLanguageId.TYPESCRIPT, AstLanguageId.JAVASCRIPT, AstLanguageId.PHP, AstLanguageId.DART -> {
                val extMatch = Regex("""\bextends\s+([A-Za-z_][A-Za-z0-9_.,\s<>\\]*)?(?=\bimplements\b|\bwith\b|\{|$)""").find(tail)
                if (extMatch != null) {
                    val extRange = matchGroupRange(extMatch, 1, extMatch.value.indexOf("extends") + 7)
                    if (extMatch.groups[1] != null && extRange != null) {
                        addSuperTypeList(extMatch.groups[1]!!.value, tailBase + extRange.first, TypeRelationKind.EXTENDS, result)
                    }
                }
                val impMatch = Regex("""\bimplements\s+([A-Za-z_][A-Za-z0-9_.,\s<>\\]*)?(?=\{|$)""").find(tail)
                if (impMatch != null) {
                    val impRange = matchGroupRange(impMatch, 1, impMatch.value.indexOf("implements") + 10)
                    if (impMatch.groups[1] != null && impRange != null) {
                        addSuperTypeList(impMatch.groups[1]!!.value, tailBase + impRange.first, TypeRelationKind.IMPLEMENTS, result)
                    }
                }
            }
            else -> {
                // Kotlin, Swift, C#, C++, Rust `: Base1(), Interface2`
                val colonMatch = Regex("""^\s*:\s*([^={;]+)""").find(tail)
                if (colonMatch != null) {
                    val colonRange = matchGroupRange(colonMatch, 1, colonMatch.value.indexOf(':') + 1)
                    if (colonMatch.groups[1] != null && colonRange != null) {
                        addSuperTypeList(colonMatch.groups[1]!!.value, tailBase + colonRange.first, TypeRelationKind.EXTENDS, result)
                    }
                }
            }
        }
        return result
    }

    private fun addSuperTypeList(
        raw: String,
        baseOffset: Int,
        relation: TypeRelationKind,
        out: MutableList<Triple<String, TypeRelationKind, TextRange>>
    ) {
        var cursor = 0
        for (part in raw.split(',')) {
            val cleaned = part.trim()
                .removePrefix("public ")
                .removePrefix("protected ")
                .removePrefix("private ")
                .substringBefore('(')
                .substringBefore('<')
                .trim()
            if (cleaned.isNotEmpty() && cleaned[0].isLetter()) {
                val idx = raw.indexOf(cleaned, cursor)
                val start = if (idx >= 0) baseOffset + idx else baseOffset + cursor
                out.add(Triple(cleaned, relation, TextRange.of(start, start + cleaned.length)))
            }
            cursor += part.length + 1
        }
    }

    private fun extractPythonDocstring(text: String, range: TextRange): String? {
        if (profile.languageId != AstLanguageId.PYTHON) return null
        val slice = text.substring(range.start, range.end)
        val colonIdx = slice.indexOf(':')
        if (colonIdx < 0) return null
        val afterColon = slice.substring(colonIdx + 1).trimStart()
        val delim = when {
            afterColon.startsWith("\"\"\"") -> "\"\"\""
            afterColon.startsWith("'''") -> "'''"
            else -> return null
        }
        val close = afterColon.indexOf(delim, 3)
        return if (close > 3) afterColon.substring(3, close).trim() else null
    }

    private fun buildSignature(
        name: String,
        kind: SymbolKind,
        params: List<ParameterInfo>,
        returnOrType: String?,
        superTypes: List<String>
    ): String = when (kind) {
        SymbolKind.FUNCTION, SymbolKind.METHOD, SymbolKind.CONSTRUCTOR -> {
            val paramStr = params.joinToString(", ") { p ->
                buildString {
                    append(p.name)
                    if (!p.typeText.isNullOrBlank()) append(": ").append(p.typeText)
                    if (!p.defaultValue.isNullOrBlank()) append(" = ").append(p.defaultValue)
                }
            }
            buildString {
                append(if (kind == SymbolKind.CONSTRUCTOR) "constructor" else "fun ")
                append(name)
                append('(').append(paramStr).append(')')
                if (!returnOrType.isNullOrBlank()) append(": ").append(returnOrType)
            }
        }
        SymbolKind.CLASS, SymbolKind.INTERFACE, SymbolKind.STRUCT, SymbolKind.ENUM, SymbolKind.TRAIT, SymbolKind.PROTOCOL -> {
            buildString {
                append(kind.name.lowercase()).append(' ').append(name)
                if (superTypes.isNotEmpty()) append(" : ").append(superTypes.joinToString(", "))
            }
        }
        else -> buildString {
            append(name)
            if (!returnOrType.isNullOrBlank()) append(": ").append(returnOrType)
        }
    }

    private fun recordTypeAnnotationReference(
        typeText: String,
        searchBounds: TextRange,
        scopeId: Int,
        uri: String,
        text: String,
        references: MutableList<SymbolReference>,
        declarationSelectionStarts: MutableSet<Int>
    ) {
        val baseType = typeText.substringBefore('<').substringBefore('[').trim().trimEnd('?', '!')
        if (baseType.isEmpty() || baseType in profile.keywords || baseType in profile.builtins) return
        val slice = text.substring(searchBounds.start, searchBounds.end)
        val idx = slice.indexOf(baseType)
        if (idx >= 0) {
            val absStart = searchBounds.start + idx
            if (absStart !in declarationSelectionStarts) {
                references.add(
                    SymbolReference(
                        uri = uri,
                        range = TextRange.of(absStart, absStart + baseType.length),
                        name = baseType,
                        kind = ReferenceKind.TYPE_REFERENCE,
                        scopeId = scopeId
                    )
                )
            }
        }
    }

    private fun findBodyStartOffset(text: String, afterSel: Int, declEnd: Int): Int {
        val limit = declEnd.coerceAtMost(text.length)
        var i = afterSel.coerceIn(0, limit)
        while (i < limit) {
            val c = text[i]
            if (c == '{' || (profile.languageId == AstLanguageId.PYTHON && c == ':') || c == '=') {
                return i + 1
            }
            i++
        }
        return -1
    }

    private fun findStatementEnd(text: String, start: Int): Int {
        var i = start.coerceIn(0, text.length)
        var paren = 0
        var bracket = 0
        var brace = 0
        var inStr: Char? = null
        while (i < text.length) {
            val c = text[i]
            if (inStr != null) {
                if (c == '\\' && i + 1 < text.length) {
                    i += 2
                    continue
                }
                if (c == inStr) inStr = null
                i++
                continue
            }
            when (c) {
                '"', '\'' -> inStr = c
                '(' -> paren++
                ')' -> if (paren > 0) paren--
                '[' -> bracket++
                ']' -> if (bracket > 0) bracket--
                '{' -> brace++
                '}' -> {
                    if (brace == 0) return i
                    brace--
                }
                ';' -> if (paren == 0 && bracket == 0 && brace == 0) return i
                '\n' -> if (paren == 0 && bracket == 0 && brace == 0) return i
            }
            i++
        }
        return i
    }

    private fun buildSemanticTokens(
        symbols: List<IndexedSymbol>,
        references: List<SymbolReference>
    ): List<SemanticToken> {
        val out = ArrayList<SemanticToken>(symbols.size + references.size)
        for (sym in symbols) {
            val tokType = when (sym.kind) {
                SymbolKind.NAMESPACE, SymbolKind.PACKAGE, SymbolKind.MODULE -> SemanticTokenType.NAMESPACE
                SymbolKind.CLASS -> SemanticTokenType.CLASS
                SymbolKind.INTERFACE, SymbolKind.PROTOCOL, SymbolKind.TRAIT -> SemanticTokenType.INTERFACE
                SymbolKind.STRUCT, SymbolKind.TABLE -> SemanticTokenType.STRUCT
                SymbolKind.ENUM -> SemanticTokenType.ENUM
                SymbolKind.ENUM_MEMBER -> SemanticTokenType.ENUM_MEMBER
                SymbolKind.TYPE_ALIAS, SymbolKind.TYPE_PARAMETER -> SemanticTokenType.TYPE
                SymbolKind.FUNCTION -> SemanticTokenType.FUNCTION
                SymbolKind.METHOD, SymbolKind.CONSTRUCTOR -> SemanticTokenType.METHOD
                SymbolKind.PROPERTY, SymbolKind.FIELD, SymbolKind.COLUMN -> SemanticTokenType.PROPERTY
                SymbolKind.PARAMETER -> SemanticTokenType.PARAMETER
                SymbolKind.MACRO -> SemanticTokenType.MACRO
                else -> SemanticTokenType.VARIABLE
            }
            val mods = LinkedHashSet<SemanticTokenModifier>().apply {
                add(SemanticTokenModifier.DECLARATION)
                if (!sym.isMutable) add(SemanticTokenModifier.READONLY)
                if (sym.isStatic) add(SemanticTokenModifier.STATIC)
                if (sym.isAbstract) add(SemanticTokenModifier.ABSTRACT)
                if (sym.isAsync) add(SemanticTokenModifier.ASYNC)
                if (sym.isDeprecated) add(SemanticTokenModifier.DEPRECATED)
            }
            out.add(SemanticToken(sym.selectionRange, tokType, mods))
        }
        for (ref in references) {
            val tokType = when (ref.kind) {
                ReferenceKind.CALL -> SemanticTokenType.FUNCTION
                ReferenceKind.MEMBER_CALL -> SemanticTokenType.METHOD
                ReferenceKind.MEMBER_ACCESS -> SemanticTokenType.PROPERTY
                ReferenceKind.TYPE_REFERENCE, ReferenceKind.INHERITANCE, ReferenceKind.INSTANTIATION -> SemanticTokenType.TYPE
                else -> SemanticTokenType.VARIABLE
            }
            val mods = if (ref.isWrite) setOf(SemanticTokenModifier.MODIFICATION) else emptySet()
            out.add(SemanticToken(ref.range, tokType, mods))
        }
        return out.sortedBy { it.range.start }
    }

    private fun matchGroupRange(
        match: MatchResult,
        groupIndex: Int,
        afterOffsetInMatch: Int = 0
    ): IntRange? {
        val group = match.groups[groupIndex] ?: return null
        if (group.value.isEmpty()) return null
        val safeAfter = afterOffsetInMatch.coerceIn(0, match.value.length)
        val relStart = match.value.indexOf(group.value, safeAfter)
        if (relStart < 0) return null
        val absStart = match.range.first + relStart
        return absStart until (absStart + group.value.length)
    }

    private fun clampRange(range: TextRange, maxLen: Int): TextRange {
        val s = range.start.coerceIn(0, maxLen)
        val e = range.end.coerceIn(s, maxLen)
        return TextRange.of(s, e)
    }
}
