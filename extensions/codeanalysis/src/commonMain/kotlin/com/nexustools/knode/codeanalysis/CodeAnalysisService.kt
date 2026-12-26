package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.source.TextRange
import com.nexustools.knode.codeanalysis.internal.LanguageSemanticProfile
import com.nexustools.knode.codeanalysis.internal.SourceTextScanner
import com.nexustools.knode.nulllogger.NullLogger

/**
 * Unified IDE semantic analysis, navigation (`Ctrl+Click`), completion, hover,
 * signature help, linting, post-edit diffing, and refactoring facade.
 */
class CodeAnalysisService(
    val workspace: AnalysisWorkspace = AnalysisWorkspace()
) {
    private val logger = NullLogger("codeanalysis", "service")

    val index: CodeIndex = CodeIndex(workspace)
    val lintEngine: SemanticLintEngine = SemanticLintEngine(index)
    val editTracker: EditDiagnosticTracker = EditDiagnosticTracker(workspace, index, lintEngine)
    val externalDiagnostics: ExternalDiagnosticBridge = ExternalDiagnosticBridge(workspace)
    val refactoring: CodeRefactoringService = CodeRefactoringService(workspace, index, lintEngine)
    val editApplier: WorkspaceEditApplier = WorkspaceEditApplier(workspace, index)

    init {
        SemanticAnalyzerRegistry.ensureDefaultsRegistered()
    }

    fun openDocument(uri: String, text: String, languageId: String? = null): WorkspaceDocument {
        val doc = workspace.openDocument(uri, text, languageId)
        index.indexDocument(doc.uri)
        return doc
    }

    fun updateDocument(uri: String, text: String, languageId: String? = null): WorkspaceDocument {
        val doc = workspace.updateDocument(uri, text, languageId)
        index.indexDocument(doc.uri)
        return doc
    }

    fun closeDocument(uri: String) {
        workspace.closeDocument(uri)
        index.indexDocument(uri)
    }

    fun refreshIndex(force: Boolean = false): List<String> = index.indexWorkspace(force = force)

    fun definitionAt(uri: String, offset: Int): List<DocumentLocation> {
        val normUri = workspace.normalizeUri(uri)
        val model = index.fileModel(normUri) ?: return emptyList()

        // 1. Check references containing offset (exclusive or inclusive end for caret convenience)
        val ref = findReferenceAt(model, offset)
        if (ref != null) {
            if (ref.kind == ReferenceKind.LABEL_REF && ref.name.startsWith('#')) {
                val slug = ref.name.removePrefix("#").lowercase()
                val heading = model.symbols.firstOrNull { sym ->
                    val symSlug = sym.name.lowercase().replace(Regex("""[^a-z0-9\s-]"""), "").trim().replace(Regex("""\s+"""), "-")
                    symSlug == slug
                }
                if (heading != null) return listOf(heading.location())
            }
            if (ref.targetSymbolId != null) {
                val target = index.symbolById(ref.targetSymbolId)
                if (target != null) return listOf(target.location())
            }
        }

        // 2. Check import bindings containing offset (Ctrl+Click on import specifier / imported name)
        val imp = model.imports.firstOrNull { offset in it.range.start..it.range.end }
        if (imp != null) {
            val targetUri = workspace.resolveImportUri(normUri, imp.specifier, model.languageId)
            val importedName = imp.importedName
            if (targetUri != null) {
                if (importedName != null) {
                    val sym = index.symbolsInFile(targetUri).firstOrNull { it.name == importedName }
                    if (sym != null) return listOf(sym.location())
                }
                return listOf(DocumentLocation(targetUri, TextRange.EMPTY))
            }
            if (importedName != null) {
                val dotSpec = imp.specifier.replace('\\', '.').replace("::", ".")
                val sym = index.symbolsByName(importedName).firstOrNull { it.qualifiedName == dotSpec }
                    ?: index.symbolsByName(importedName).firstOrNull()
                if (sym != null) return listOf(sym.location())
            }
        }

        // 3. Check declaration selectionRange (or range header)
        val decl = findDeclarationAt(model, offset)
        if (decl != null) {
            return listOf(decl.location())
        }
        return emptyList()
    }

    fun declarationAt(uri: String, offset: Int): List<DocumentLocation> =
        definitionAt(uri, offset)

    fun typeDefinitionAt(uri: String, offset: Int): List<DocumentLocation> {
        val sym = resolveSymbolAt(uri, offset) ?: return emptyList()
        if (sym.isTypeDeclaration()) return listOf(sym.location())
        val rawType = (sym.typeText ?: sym.returnType)
            ?.substringBefore('<')
            ?.substringBefore('[')
            ?.trimEnd('?', '!')
            ?.trim()
            ?: return emptyList()
        val typeSym = index.symbolsByName(rawType).firstOrNull { it.isTypeDeclaration() }
            ?: return emptyList()
        return listOf(typeSym.location())
    }

    fun referencesAt(uri: String, offset: Int, includeDeclaration: Boolean = true): List<DocumentLocation> {
        val target = resolveSymbolAt(uri, offset) ?: return emptyList()
        val locations = LinkedHashSet<DocumentLocation>()
        if (includeDeclaration) {
            locations.add(target.location())
        }
        for (ref in index.referencesTo(target.id)) {
            locations.add(ref.location())
        }
        return locations.toList()
    }

    fun implementationsAt(uri: String, offset: Int): List<DocumentLocation> {
        val sym = resolveSymbolAt(uri, offset) ?: return emptyList()
        val locations = LinkedHashSet<DocumentLocation>()
        if (sym.isTypeDeclaration()) {
            val visited = HashSet<String>()
            val queue = ArrayDeque<String>()
            queue.add(sym.id)
            while (queue.isNotEmpty()) {
                val curId = queue.removeFirst()
                if (!visited.add(curId)) continue
                for (edge in index.subTypesOf(curId)) {
                    val sub = index.symbolById(edge.subTypeId) ?: continue
                    locations.add(sub.location())
                    queue.add(sub.id)
                }
            }
        } else if (sym.kind == SymbolKind.METHOD && sym.containerId != null) {
            val ownerType = index.symbolById(sym.containerId)
            if (ownerType != null) {
                val visited = HashSet<String>()
                val queue = ArrayDeque<String>()
                queue.add(ownerType.id)
                while (queue.isNotEmpty()) {
                    val curId = queue.removeFirst()
                    if (!visited.add(curId)) continue
                    for (edge in index.subTypesOf(curId)) {
                        val subMembers = index.membersOf(edge.subTypeId)
                        subMembers.firstOrNull { it.name == sym.name && it.kind == SymbolKind.METHOD }?.let {
                            locations.add(it.location())
                        }
                        queue.add(edge.subTypeId)
                    }
                }
            }
        }
        return locations.toList()
    }

    fun hoverAt(uri: String, offset: Int): HoverInfo? {
        val normUri = workspace.normalizeUri(uri)
        val model = index.fileModel(normUri) ?: return null
        val ref = findReferenceAt(model, offset)
        val sym = if (ref?.targetSymbolId != null) {
            index.symbolById(ref.targetSymbolId)
        } else {
            findDeclarationAt(model, offset)
        } ?: return null

        val hoverRange = ref?.range ?: sym.selectionRange
        val content = buildString {
            append("```").append(sym.languageId).append('\n')
            append(sym.signature ?: "${sym.kind.name.lowercase()} ${sym.qualifiedName}")
            append("\n```")
            if (!sym.typeText.isNullOrBlank() && sym.signature?.contains(sym.typeText) != true) {
                append("\n\nType: `").append(sym.typeText).append('`')
            }
            if (!sym.docComment.isNullOrBlank()) {
                append("\n\n").append(sym.docComment)
            }
        }
        return HoverInfo(contents = content, range = hoverRange, symbol = sym)
    }

    fun signatureHelpAt(uri: String, offset: Int): SignatureHelpInfo? {
        val normUri = workspace.normalizeUri(uri)
        val doc = workspace.snapshot(normUri) ?: return null
        val model = index.fileModel(normUri) ?: return null
        val clampedOffset = offset.coerceIn(0, doc.text.length)

        // Scan backward to find unmatched '('
        var parenDepth = 0
        var openParen = -1
        var commaCount = 0
        var inStr: Char? = null
        var i = clampedOffset - 1
        while (i >= 0) {
            val c = doc.text[i]
            if (inStr != null) {
                if (c == inStr && (i == 0 || doc.text[i - 1] != '\\')) inStr = null
                i--
                continue
            }
            when (c) {
                '"', '\'' -> inStr = c
                ')' -> parenDepth++
                '(' -> {
                    if (parenDepth == 0) {
                        openParen = i
                        break
                    }
                    parenDepth--
                }
                ',' -> if (parenDepth == 0) commaCount++
                ';', '{', '}' -> if (parenDepth == 0) break
            }
            i--
        }
        if (openParen <= 0) return null

        // Extract callee identifier just before `openParen`
        var endIdent = openParen
        while (endIdent > 0 && doc.text[endIdent - 1].isWhitespace()) endIdent--
        var startIdent = endIdent
        while (startIdent > 0 && SourceTextScanner.isIdentPart(doc.text[startIdent - 1])) startIdent--
        if (startIdent >= endIdent) return null
        val calleeName = doc.text.substring(startIdent, endIdent)

        // Check if member call `recv.calleeName(`
        var beforeIdent = startIdent
        while (beforeIdent > 0 && doc.text[beforeIdent - 1].isWhitespace()) beforeIdent--
        val isMember = beforeIdent > 0 && doc.text[beforeIdent - 1] == '.'

        val candidates = ArrayList<IndexedSymbol>()
        if (isMember) {
            var recvEnd = beforeIdent - 1
            while (recvEnd > 0 && doc.text[recvEnd - 1].isWhitespace()) recvEnd--
            var recvStart = recvEnd
            while (recvStart > 0 && SourceTextScanner.isIdentPart(doc.text[recvStart - 1])) recvStart--
            val recvName = doc.text.substring(recvStart, recvEnd)
            val scope = model.symbolTable.innermostScopeAt(clampedOffset)
            val recvSym = scope?.let { model.symbolTable.resolveInScopeChain(recvName, it.id, clampedOffset).firstOrNull() }
                ?: index.symbolsByName(recvName).firstOrNull()
            val recvType = recvSym?.let { if (it.isTypeDeclaration()) it.name else it.typeText ?: it.returnType }
                ?.substringBefore('<')?.trimEnd('?', '!')
            if (recvType != null) {
                candidates.addAll(index.membersOfTypeName(recvType).filter { it.name == calleeName && it.isCallable() })
            }
        }
        if (candidates.isEmpty()) {
            val callRef = model.references.firstOrNull { startIdent in it.range.start..it.range.end }
            callRef?.targetSymbolId?.let { id -> index.symbolById(id)?.let { candidates.add(it) } }
        }
        if (candidates.isEmpty()) {
            val imported = index.resolveVisibleImportedSymbols(model)[calleeName].orEmpty()
            candidates.addAll(imported.filter { it.isCallable() || it.parameters.isNotEmpty() })
        }
        if (candidates.isEmpty()) {
            candidates.addAll(index.symbolsByName(calleeName).filter { it.isCallable() || it.parameters.isNotEmpty() })
        }
        if (candidates.isEmpty()) return null

        val signatures = candidates.distinctBy { it.id }.map { sym ->
            val paramsInfo = sym.parameters.map { p ->
                val label = buildString {
                    append(p.name)
                    if (!p.typeText.isNullOrBlank()) append(": ").append(p.typeText)
                    if (!p.defaultValue.isNullOrBlank()) append(" = ").append(p.defaultValue)
                }
                ParameterInformation(label = label, documentation = p.typeText)
            }
            val activeIdx = if (paramsInfo.isEmpty()) 0 else commaCount.coerceIn(0, paramsInfo.size - 1)
            SignatureInformation(
                label = sym.signature ?: "${sym.name}(${paramsInfo.joinToString(", ") { it.label }})",
                documentation = sym.docComment,
                parameters = paramsInfo,
                activeParameter = activeIdx
            )
        }
        val activeParam = if (signatures.first().parameters.isEmpty()) 0 else commaCount.coerceIn(0, signatures.first().parameters.size - 1)
        return SignatureHelpInfo(signatures = signatures, activeSignature = 0, activeParameter = activeParam)
    }

    fun completionsAt(uri: String, offset: Int): List<CompletionItem> {
        val normUri = workspace.normalizeUri(uri)
        val doc = workspace.snapshot(normUri) ?: return emptyList()
        val model = index.fileModel(normUri) ?: return emptyList()
        val profile = LanguageSemanticProfile.forLanguage(model.languageId)
        val clamped = offset.coerceIn(0, doc.text.length)

        // Extract prefix word being typed
        var prefixStart = clamped
        while (prefixStart > 0 && (SourceTextScanner.isIdentPart(doc.text[prefixStart - 1]) || doc.text[prefixStart - 1] == '-' || doc.text[prefixStart - 1] == '$')) {
            prefixStart--
        }
        val prefix = doc.text.substring(prefixStart, clamped)

        // Check for member completion right after `.`, `?.`, `->`, `::`
        var dotCheck = prefixStart
        while (dotCheck > 0 && doc.text[dotCheck - 1].isWhitespace()) dotCheck--
        val isMemberAccess = (dotCheck >= 1 && doc.text[dotCheck - 1] == '.') ||
            (dotCheck >= 2 && doc.text.substring(dotCheck - 2, dotCheck) in setOf("->", "::", "?."))

        if (isMemberAccess) {
            val opLen = if (dotCheck >= 2 && doc.text.substring(dotCheck - 2, dotCheck) in setOf("->", "::", "?.")) 2 else 1
            var recvEnd = dotCheck - opLen
            while (recvEnd > 0 && doc.text[recvEnd - 1].isWhitespace()) recvEnd--
            var recvStart = recvEnd
            while (recvStart > 0 && (SourceTextScanner.isIdentPart(doc.text[recvStart - 1]) || doc.text[recvStart - 1] == '$')) recvStart--
            val recvName = doc.text.substring(recvStart, recvEnd)
            val scope = model.symbolTable.innermostScopeAt(clamped)
            val recvSym = scope?.let { model.symbolTable.resolveInScopeChain(recvName, it.id, clamped).firstOrNull() }
                ?: index.resolveVisibleImportedSymbols(model)[recvName]?.firstOrNull()
                ?: index.symbolsByName(recvName).firstOrNull()
            val recvType = recvSym?.let { if (it.isTypeDeclaration()) it.name else it.typeText ?: it.returnType }
                ?.substringBefore('<')?.trimEnd('?', '!')
            if (recvType != null) {
                val members = index.membersOfTypeName(recvType)
                return members
                    .filter { prefix.isEmpty() || it.name.startsWith(prefix, ignoreCase = true) }
                    .distinctBy { it.name to it.kind }
                    .map { symbolToCompletion(it) }
                    .sortedBy { it.label }
            }
        }

        val items = LinkedHashMap<String, CompletionItem>()
        val scope = model.symbolTable.innermostScopeAt(clamped)
        if (scope != null) {
            for (sym in model.symbolTable.visibleSymbols(scope.id)) {
                if (prefix.isEmpty() || sym.name.startsWith(prefix, ignoreCase = true)) {
                    if (!items.containsKey(sym.name)) {
                        items[sym.name] = symbolToCompletion(sym)
                    }
                }
            }
        }
        for (sym in model.symbols) {
            if (sym.containerId == null && (prefix.isEmpty() || sym.name.startsWith(prefix, ignoreCase = true))) {
                if (!items.containsKey(sym.name)) {
                    items[sym.name] = symbolToCompletion(sym)
                }
            }
        }
        for ((name, list) in index.resolveVisibleImportedSymbols(model)) {
            if (prefix.isEmpty() || name.startsWith(prefix, ignoreCase = true)) {
                val sym = list.firstOrNull() ?: continue
                if (!items.containsKey(name)) {
                    items[name] = symbolToCompletion(sym)
                }
            }
        }
        for (sym in index.allSymbols()) {
            if (sym.containerId == null && sym.languageId == model.languageId &&
                (prefix.isEmpty() || sym.name.startsWith(prefix, ignoreCase = true))
            ) {
                if (!items.containsKey(sym.name)) {
                    items[sym.name] = symbolToCompletion(sym)
                }
            }
        }
        for (kw in profile.keywords) {
            if (prefix.isEmpty() || kw.startsWith(prefix, ignoreCase = true)) {
                if (!items.containsKey(kw)) {
                    items[kw] = CompletionItem(kw, CompletionItemKind.KEYWORD, detail = "keyword", sortText = "z_$kw")
                }
            }
        }
        return items.values.sortedBy { it.sortText }
    }

    fun documentSymbols(uri: String): List<DocumentSymbolNode> {
        val normUri = workspace.normalizeUri(uri)
        val model = index.fileModel(normUri) ?: return emptyList()
        val childrenByParent = model.symbols.groupBy { it.containerId }
        fun buildNode(sym: IndexedSymbol): DocumentSymbolNode {
            val kids = childrenByParent[sym.id].orEmpty()
                .filter { it.kind != SymbolKind.PARAMETER }
                .map { buildNode(it) }
            return DocumentSymbolNode(sym, kids)
        }
        return childrenByParent[null].orEmpty().map { buildNode(it) }
    }

    fun workspaceSymbols(query: String = ""): List<IndexedSymbol> {
        val q = query.trim()
        val all = index.allSymbols()
        if (q.isEmpty()) return all
        return all.filter {
            it.name.contains(q, ignoreCase = true) || it.qualifiedName.contains(q, ignoreCase = true)
        }.sortedWith(
            compareByDescending<IndexedSymbol> { it.name.equals(q, ignoreCase = true) }
                .thenByDescending { it.name.startsWith(q, ignoreCase = true) }
                .thenBy { it.name }
        )
    }

    fun typeHierarchy(uri: String, offset: Int): TypeHierarchyItem? {
        val sym = resolveSymbolAt(uri, offset) ?: return null
        val typeSym = if (sym.isTypeDeclaration()) sym else {
            val tName = (sym.typeText ?: sym.returnType)?.substringBefore('<')?.trimEnd('?', '!') ?: return null
            index.symbolsByName(tName).firstOrNull { it.isTypeDeclaration() } ?: return null
        }

        fun buildParents(cur: IndexedSymbol, visited: MutableSet<String>): List<TypeHierarchyItem> {
            val out = ArrayList<TypeHierarchyItem>()
            for (edge in index.superTypesOf(cur.id)) {
                val parentSym = edge.superTypeId?.let { index.symbolById(it) }
                    ?: index.symbolsByName(edge.superTypeName).firstOrNull { it.isTypeDeclaration() }
                    ?: continue
                if (visited.add(parentSym.id)) {
                    out.add(TypeHierarchyItem(parentSym, parents = buildParents(parentSym, visited)))
                }
            }
            return out
        }

        fun buildChildren(cur: IndexedSymbol, visited: MutableSet<String>): List<TypeHierarchyItem> {
            val out = ArrayList<TypeHierarchyItem>()
            for (edge in index.subTypesOf(cur.id)) {
                val subSym = index.symbolById(edge.subTypeId) ?: continue
                if (visited.add(subSym.id)) {
                    out.add(TypeHierarchyItem(subSym, children = buildChildren(subSym, visited)))
                }
            }
            return out
        }

        return TypeHierarchyItem(
            symbol = typeSym,
            parents = buildParents(typeSym, hashSetOf(typeSym.id)),
            children = buildChildren(typeSym, hashSetOf(typeSym.id))
        )
    }

    fun callHierarchy(uri: String, offset: Int): CallHierarchyResult? {
        val sym = resolveSymbolAt(uri, offset) ?: return null
        if (!sym.isCallable() && sym.kind != SymbolKind.CLASS) return null

        val incoming = index.callersOf(sym.id)
            .groupBy { it.callerSymbolId }
            .mapNotNull { (callerId, edges) ->
                val callerSym = index.symbolById(callerId) ?: return@mapNotNull null
                CallHierarchyIncomingCall(
                    from = CallHierarchyItem(callerSym),
                    fromRanges = edges.map { it.callRange }
                )
            }

        val outgoing = index.calleesOf(sym.id)
            .filter { it.calleeSymbolId != null }
            .groupBy { it.calleeSymbolId!! }
            .mapNotNull { (calleeId, edges) ->
                val calleeSym = index.symbolById(calleeId) ?: return@mapNotNull null
                CallHierarchyOutgoingCall(
                    to = CallHierarchyItem(calleeSym),
                    fromRanges = edges.map { it.callRange }
                )
            }

        return CallHierarchyResult(
            item = CallHierarchyItem(sym),
            incomingCalls = incoming,
            outgoingCalls = outgoing
        )
    }

    fun inlayHints(uri: String, range: TextRange? = null): List<InlayHint> {
        val normUri = workspace.normalizeUri(uri)
        val model = index.fileModel(normUri) ?: return emptyList()
        val hints = ArrayList<InlayHint>(model.inlayHints)

        // Add parameter name inlay hints for multi-argument calls
        for (ref in model.references) {
            if (ref.kind in setOf(ReferenceKind.CALL, ReferenceKind.MEMBER_CALL, ReferenceKind.INSTANTIATION) &&
                ref.targetSymbolId != null &&
                ref.argumentRanges.size >= 2
            ) {
                val target = index.symbolById(ref.targetSymbolId) ?: continue
                for (i in 0 until minOf(ref.argumentRanges.size, target.parameters.size)) {
                    val argRange = ref.argumentRanges[i]
                    val param = target.parameters[i]
                    hints.add(InlayHint(argRange.start, "${param.name}:", InlayHintKind.PARAMETER, paddingRight = true))
                }
            }
        }

        val filtered = if (range != null) {
            hints.filter { it.offset >= range.start && it.offset <= range.end }
        } else {
            hints
        }
        return filtered.sortedBy { it.offset }
    }

    fun semanticTokens(uri: String): List<SemanticToken> {
        val normUri = workspace.normalizeUri(uri)
        return index.fileModel(normUri)?.semanticTokens ?: emptyList()
    }

    fun codeActionsAt(uri: String, range: TextRange): List<CodeAction> {
        val normUri = workspace.normalizeUri(uri)
        val actions = ArrayList<CodeAction>()
        for (diag in diagnosticsFor(normUri)) {
            if (rangesOverlap(diag.range, range)) {
                actions.addAll(diag.quickFixes)
            }
        }
        val model = index.fileModel(normUri)
        if (model != null && model.imports.isNotEmpty()) {
            val orgEdit = refactoring.organizeImports(normUri)
            if (!orgEdit.isEmpty) {
                actions.add(
                    CodeAction(
                        title = "Organize Imports",
                        kind = CodeActionKind.SOURCE_ORGANIZE_IMPORTS,
                        edit = orgEdit
                    )
                )
            }
        }
        if (!range.isEmpty) {
            val doc = workspace.snapshot(normUri)
            if (doc != null && range.end <= doc.text.length) {
                val selected = doc.text.substring(range.start, range.end).trim()
                if (selected.isNotEmpty() && !selected.contains('\n')) {
                    actions.add(
                        CodeAction(
                            title = "Extract to local variable",
                            kind = CodeActionKind.REFACTOR_EXTRACT,
                            edit = refactoring.extractVariable(normUri, range, "extracted")
                        )
                    )
                }
                if (selected.isNotEmpty()) {
                    actions.add(
                        CodeAction(
                            title = "Extract to function",
                            kind = CodeActionKind.REFACTOR_EXTRACT,
                            edit = refactoring.extractFunction(normUri, range, "extractedFunction")
                        )
                    )
                }
            }
        }
        logger.debug("Computed codeActionsAt count=", actions.size, normUri)
        return actions
    }

    fun diagnosticsFor(uri: String): List<LintDiagnostic> {
        val normUri = workspace.normalizeUri(uri)
        val internal = lintEngine.lintFile(normUri)
        return externalDiagnostics.mergeWithInternal(normUri, internal)
    }

    fun workspaceDiagnostics(): Map<String, List<LintDiagnostic>> {
        val result = LinkedHashMap<String, List<LintDiagnostic>>()
        for (uri in workspace.allUris()) {
            if (workspace.isVirtualSdkUri(uri)) continue
            result[uri] = diagnosticsFor(uri)
        }
        return result
    }

    fun formatDocument(
        uri: String,
        options: CodeFormatOptions = CodeFormatOptions()
    ): List<TextEdit> {
        val normUri = workspace.normalizeUri(uri)
        val doc = workspace.snapshot(normUri) ?: return emptyList()
        val formatter = CodeFormatterRegistry.findForLanguage(doc.languageId) ?: return emptyList()
        return formatter.formatDocument(normUri, doc.text, options)
    }

    fun formatRange(
        uri: String,
        range: TextRange,
        options: CodeFormatOptions = CodeFormatOptions()
    ): List<TextEdit> {
        val normUri = workspace.normalizeUri(uri)
        val doc = workspace.snapshot(normUri) ?: return emptyList()
        val formatter = CodeFormatterRegistry.findForLanguage(doc.languageId) ?: return emptyList()
        return formatter.formatRange(normUri, doc.text, range, options)
    }

    private fun resolveSymbolAt(uri: String, offset: Int): IndexedSymbol? {
        val normUri = workspace.normalizeUri(uri)
        val model = index.fileModel(normUri) ?: return null
        val ref = findReferenceAt(model, offset)
        if (ref?.targetSymbolId != null) {
            return index.symbolById(ref.targetSymbolId)
        }
        return findDeclarationAt(model, offset)
    }

    private fun findReferenceAt(model: FileSemanticModel, offset: Int): SymbolReference? =
        model.references.firstOrNull { offset >= it.range.start && offset <= it.range.end }

    private fun findDeclarationAt(model: FileSemanticModel, offset: Int): IndexedSymbol? =
        model.symbols.firstOrNull { offset >= it.selectionRange.start && offset <= it.selectionRange.end }
            ?: model.symbols
                .filter { offset >= it.range.start && offset <= it.range.end }
                .minByOrNull { it.range.length }

    private fun symbolToCompletion(sym: IndexedSymbol): CompletionItem {
        val cKind = when (sym.kind) {
            SymbolKind.CLASS -> CompletionItemKind.CLASS
            SymbolKind.INTERFACE, SymbolKind.PROTOCOL, SymbolKind.TRAIT -> CompletionItemKind.INTERFACE
            SymbolKind.STRUCT, SymbolKind.TABLE -> CompletionItemKind.STRUCT
            SymbolKind.ENUM -> CompletionItemKind.ENUM
            SymbolKind.ENUM_MEMBER -> CompletionItemKind.ENUM_MEMBER
            SymbolKind.FUNCTION -> CompletionItemKind.FUNCTION
            SymbolKind.METHOD -> CompletionItemKind.METHOD
            SymbolKind.CONSTRUCTOR -> CompletionItemKind.CONSTRUCTOR
            SymbolKind.PROPERTY, SymbolKind.COLUMN -> CompletionItemKind.PROPERTY
            SymbolKind.FIELD -> CompletionItemKind.FIELD
            SymbolKind.CONSTANT -> CompletionItemKind.CONSTANT
            SymbolKind.MODULE, SymbolKind.NAMESPACE, SymbolKind.PACKAGE -> CompletionItemKind.MODULE
            SymbolKind.TYPE_PARAMETER, SymbolKind.TYPE_ALIAS -> CompletionItemKind.TYPE_PARAMETER
            else -> CompletionItemKind.VARIABLE
        }
        return CompletionItem(
            label = sym.name,
            kind = cKind,
            detail = sym.signature ?: sym.typeText,
            documentation = sym.docComment,
            sortText = "a_${sym.name}"
        )
    }

    private fun rangesOverlap(a: TextRange, b: TextRange): Boolean {
        if (b.isEmpty) {
            return b.start in a.start..a.end
        }
        return a.start <= b.end && b.start <= a.end
    }
}
