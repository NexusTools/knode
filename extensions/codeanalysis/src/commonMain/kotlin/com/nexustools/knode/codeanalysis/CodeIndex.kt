package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.registry.AstLanguageRegistry
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.nulllogger.NullLogger
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Thread-safe incremental multi-file semantic index maintaining symbol tables, cross-file
 * reference bindings, call graphs, type hierarchies, and forward/reverse dependency graphs.
 */
class CodeIndex(
    val workspace: AnalysisWorkspace
) {
    private val logger = NullLogger("codeanalysis", "index")
    private val lock = KNodePlatformLock()

    private val rawModels = LinkedHashMap<String, FileSemanticModel>()
    private val resolvedModels = LinkedHashMap<String, FileSemanticModel>()
    private val forwardDeps = LinkedHashMap<String, LinkedHashSet<String>>()
    private val reverseDeps = LinkedHashMap<String, LinkedHashSet<String>>()

    private val symbolsById = LinkedHashMap<String, IndexedSymbol>()
    private val symbolsByName = LinkedHashMap<String, ArrayList<IndexedSymbol>>()
    private val membersByContainerId = LinkedHashMap<String, ArrayList<IndexedSymbol>>()
    private val referencesByTargetId = LinkedHashMap<String, ArrayList<SymbolReference>>()
    private val callersByCalleeId = LinkedHashMap<String, ArrayList<CallEdge>>()
    private val calleesByCallerId = LinkedHashMap<String, ArrayList<CallEdge>>()
    private val subTypesBySuperId = LinkedHashMap<String, ArrayList<TypeHierarchyEdge>>()
    private val superTypesBySubId = LinkedHashMap<String, ArrayList<TypeHierarchyEdge>>()

    fun indexWorkspace(force: Boolean = false): List<String> {
        val docs = workspace.allSnapshots()
        val currentUris = docs.map { it.uri }.toSet()
        val changed = ArrayList<String>()

        val removedUris = lock.withLock {
            rawModels.keys.filter { it !in currentUris }
        }
        for (uri in removedUris) {
            removeFileInternal(uri)
            changed.add(uri)
        }

        for (doc in docs) {
            val existingHash = lock.withLock { rawModels[doc.uri]?.contentHash }
            if (force || existingHash != doc.contentHash) {
                val model = analyzeDocument(doc)
                if (model != null) {
                    lock.withLock {
                        rawModels[doc.uri] = model
                    }
                    changed.add(doc.uri)
                }
            }
        }

        if (changed.isNotEmpty() || force) {
            rebuildCrossFileLinks()
        }
        return changed
    }

    fun indexDocument(uri: String, force: Boolean = false): Boolean {
        val norm = workspace.normalizeUri(uri)
        val doc = workspace.snapshot(norm)
        if (doc == null) {
            val existed = lock.withLock { rawModels.containsKey(norm) }
            if (existed) {
                removeFileInternal(norm)
                rebuildCrossFileLinks()
            }
            return existed
        }
        val existingHash = lock.withLock { rawModels[norm]?.contentHash }
        if (!force && existingHash == doc.contentHash) {
            return false
        }
        val model = analyzeDocument(doc) ?: return false
        lock.withLock {
            rawModels[norm] = model
        }
        rebuildCrossFileLinks()
        return true
    }

    fun removeDocument(uri: String) {
        val norm = workspace.normalizeUri(uri)
        removeFileInternal(norm)
        rebuildCrossFileLinks()
    }

    fun putCachedModels(models: List<FileSemanticModel>) {
        lock.withLock {
            rawModels.clear()
            for (m in models) {
                rawModels[m.uri] = m
            }
        }
        rebuildCrossFileLinks()
    }

    fun rawFileModels(): List<FileSemanticModel> = lock.withLock { rawModels.values.toList() }

    fun fileModel(uri: String): FileSemanticModel? {
        val norm = workspace.normalizeUri(uri)
        return lock.withLock { resolvedModels[norm] ?: rawModels[norm] }
    }

    fun allFileModels(): List<FileSemanticModel> = lock.withLock { resolvedModels.values.toList() }

    fun dependenciesOf(uri: String): Set<String> {
        val norm = workspace.normalizeUri(uri)
        return lock.withLock { forwardDeps[norm]?.toSet() ?: emptySet() }
    }

    fun dependentUrisOf(uri: String): Set<String> {
        val norm = workspace.normalizeUri(uri)
        return lock.withLock { reverseDeps[norm]?.toSet() ?: emptySet() }
    }

    fun transitiveDependentUrisOf(roots: Collection<String>): Set<String> {
        val result = LinkedHashSet<String>()
        val queue = ArrayDeque<String>()
        for (r in roots) {
            val norm = workspace.normalizeUri(r)
            if (result.add(norm)) {
                queue.addLast(norm)
            }
        }
        lock.withLock {
            while (queue.isNotEmpty()) {
                val cur = queue.removeFirst()
                val deps = reverseDeps[cur] ?: continue
                for (d in deps) {
                    if (result.add(d)) {
                        queue.addLast(d)
                    }
                }
            }
        }
        return result
    }

    fun symbolById(id: String): IndexedSymbol? = lock.withLock { symbolsById[id] }

    fun symbolsByName(name: String): List<IndexedSymbol> =
        lock.withLock { symbolsByName[name]?.toList() ?: emptyList() }

    fun symbolsInFile(uri: String): List<IndexedSymbol> =
        fileModel(uri)?.symbols ?: emptyList()

    fun allSymbols(): List<IndexedSymbol> = lock.withLock { symbolsById.values.toList() }

    fun membersOf(typeSymbolId: String): List<IndexedSymbol> =
        lock.withLock { membersByContainerId[typeSymbolId]?.toList() ?: emptyList() }

    fun membersOfTypeName(typeName: String): List<IndexedSymbol> {
        val clean = typeName.substringBefore('<').trimEnd('?', '!')
        val typeSyms = symbolsByName(clean).filter { it.isTypeDeclaration() }
        if (typeSyms.isEmpty()) return emptyList()
        val visited = HashSet<String>()
        val result = ArrayList<IndexedSymbol>()
        val queue = ArrayDeque<IndexedSymbol>()
        queue.addAll(typeSyms)
        lock.withLock {
            while (queue.isNotEmpty()) {
                val t = queue.removeFirst()
                if (!visited.add(t.id)) continue
                membersByContainerId[t.id]?.let { result.addAll(it) }
                for (edge in superTypesBySubId[t.id].orEmpty()) {
                    val parentSym = edge.superTypeId?.let { symbolsById[it] }
                        ?: symbolsByName[edge.superTypeName]?.firstOrNull { it.isTypeDeclaration() }
                    if (parentSym != null) {
                        queue.addLast(parentSym)
                    }
                }
            }
        }
        return result
    }

    fun referencesTo(symbolId: String): List<SymbolReference> =
        lock.withLock { referencesByTargetId[symbolId]?.toList() ?: emptyList() }

    fun callersOf(symbolId: String): List<CallEdge> =
        lock.withLock { callersByCalleeId[symbolId]?.toList() ?: emptyList() }

    fun calleesOf(symbolId: String): List<CallEdge> =
        lock.withLock { calleesByCallerId[symbolId]?.toList() ?: emptyList() }

    fun subTypesOf(symbolId: String): List<TypeHierarchyEdge> =
        lock.withLock { subTypesBySuperId[symbolId]?.toList() ?: emptyList() }

    fun superTypesOf(symbolId: String): List<TypeHierarchyEdge> =
        lock.withLock { superTypesBySubId[symbolId]?.toList() ?: emptyList() }

    fun resolveVisibleImportedSymbols(model: FileSemanticModel): Map<String, List<IndexedSymbol>> {
        val result = LinkedHashMap<String, MutableList<IndexedSymbol>>()
        lock.withLock {
            // 1. Explicit imports
            for (imp in model.imports) {
                val targetUris = resolveImportTargetsLocked(model.uri, imp, model.languageId)
                if (imp.isWildcard) {
                    val pkgPrefix = imp.specifier.removeSuffix(".*").removeSuffix("/*").trimEnd('.')
                    for (tUri in targetUris) {
                        val tModel = rawModels[tUri] ?: continue
                        for (sym in tModel.symbols) {
                            if (sym.containerId == null || sym.qualifiedName.startsWith("$pkgPrefix.")) {
                                result.getOrPut(sym.name) { ArrayList() }.add(sym)
                            }
                        }
                    }
                    // Also match symbols whose qualifiedName starts with wildcard package prefix
                    for (sym in symbolsById.values) {
                        if (sym.uri != model.uri && sym.containerId == null &&
                            sym.qualifiedName.startsWith("$pkgPrefix.")
                        ) {
                            result.getOrPut(sym.name) { ArrayList() }.add(sym)
                        }
                    }
                } else {
                    val importedName = imp.importedName
                    val localName = imp.effectiveLocalName
                    if (localName != null) {
                        val matched = ArrayList<IndexedSymbol>()
                        for (tUri in targetUris) {
                            val tModel = rawModels[tUri] ?: continue
                            for (sym in tModel.symbols) {
                                if (sym.containerId == null && (sym.name == importedName || sym.name == localName)) {
                                    matched.add(sym)
                                }
                            }
                        }
                        // Fallback by qualified name (Kotlin/Java/PHP/C++)
                        if (matched.isEmpty()) {
                            val dotSpec = imp.specifier.replace('\\', '.').replace("::", ".")
                            for (sym in symbolsById.values) {
                                if (sym.uri != model.uri && (sym.qualifiedName == dotSpec || (importedName != null && sym.name == importedName && sym.qualifiedName.endsWith(".$importedName")))) {
                                    matched.add(sym)
                                }
                            }
                        }
                        if (matched.isNotEmpty()) {
                            result.getOrPut(localName) { ArrayList() }.addAll(matched)
                        }
                    }
                }
            }

            // 2. Same package / namespace visibility (Kotlin, Java, C#, Go, PHP, C/C++)
            val pkg = model.packageOrNamespace
            if (!pkg.isNullOrBlank()) {
                for ((otherUri, otherModel) in rawModels) {
                    if (otherUri == model.uri) continue
                    if (otherModel.packageOrNamespace == pkg) {
                        for (sym in otherModel.symbols) {
                            if (sym.containerId == null && sym.visibility != SymbolVisibility.PRIVATE) {
                                result.getOrPut(sym.name) { ArrayList() }.add(sym)
                            }
                        }
                    }
                }
            }
        }
        return result
    }

    private fun analyzeDocument(doc: WorkspaceDocument): FileSemanticModel? {
        val analyzer = SemanticAnalyzerRegistry.findForLanguage(doc.languageId)
        if (analyzer == null) {
            logger.debug("No SemanticAnalyzer registered for language:", doc.languageId, doc.uri)
            return null
        }
        val plugin = AstLanguageRegistry.getById(doc.languageId)
            ?: AstLanguageRegistry.findByPath(doc.uri)
            ?: throw CodeAnalysisException(
                "No AstLanguagePlugin registered for language '${doc.languageId}' (${doc.uri})",
                code = "CA_MISSING_AST_PLUGIN"
            )
        val sourceDoc = SourceDocument(doc.uri, doc.text)
        val parseResult = plugin.parse(sourceDoc, AstParseOptions(filePath = doc.uri))
        val ctx = SemanticAnalysisContext(
            uri = doc.uri,
            languageId = doc.languageId,
            contentHash = doc.contentHash,
            document = sourceDoc,
            parseResult = parseResult,
            workspace = workspace
        )
        return analyzer.analyze(ctx)
    }

    private fun removeFileInternal(uri: String) {
        lock.withLock {
            rawModels.remove(uri)
            resolvedModels.remove(uri)
        }
    }

    private fun rebuildCrossFileLinks() {
        lock.withLock {
            resolvedModels.clear()
            forwardDeps.clear()
            reverseDeps.clear()
            symbolsById.clear()
            symbolsByName.clear()
            membersByContainerId.clear()
            referencesByTargetId.clear()
            callersByCalleeId.clear()
            calleesByCallerId.clear()
            subTypesBySuperId.clear()
            superTypesBySubId.clear()

            // Pass 1: Index all symbols and containers
            for (model in rawModels.values) {
                forwardDeps[model.uri] = LinkedHashSet()
                reverseDeps.getOrPut(model.uri) { LinkedHashSet() }
                for (sym in model.symbols) {
                    symbolsById[sym.id] = sym
                    symbolsByName.getOrPut(sym.name) { ArrayList() }.add(sym)
                    val container = sym.containerId
                    if (container != null) {
                        membersByContainerId.getOrPut(container) { ArrayList() }.add(sym)
                    }
                }
            }

            // Pass 2: Build dependency graph and resolve cross-file type edges, references, call edges
            val rawList = rawModels.values.toList()
            for (model in rawList) {
                val importedMap = resolveVisibleImportedSymbolsLocked(model)
                val deps = forwardDeps.getOrPut(model.uri) { LinkedHashSet() }

                // Record dependencies from imports & same-package files
                for (imp in model.imports) {
                    val targets = resolveImportTargetsLocked(model.uri, imp, model.languageId)
                    for (tUri in targets) {
                        if (tUri != model.uri) {
                            deps.add(tUri)
                            reverseDeps.getOrPut(tUri) { LinkedHashSet() }.add(model.uri)
                        }
                    }
                }
                if (!model.packageOrNamespace.isNullOrBlank()) {
                    for (other in rawList) {
                        if (other.uri != model.uri && other.packageOrNamespace == model.packageOrNamespace) {
                            deps.add(other.uri)
                            reverseDeps.getOrPut(other.uri) { LinkedHashSet() }.add(model.uri)
                        }
                    }
                }

                // Also add dependency edges for any symbol referenced from another file (e.g. global C/PHP/CSS/SQL)
                val resolvedTypeEdges = model.typeEdges.map { edge ->
                    val target = importedMap[edge.superTypeName]?.firstOrNull { it.isTypeDeclaration() }
                        ?: model.symbols.firstOrNull { it.name == edge.superTypeName && it.isTypeDeclaration() }
                        ?: symbolsByName[edge.superTypeName]?.firstOrNull { it.isTypeDeclaration() }
                    val finalEdge = if (target != null) edge.copy(superTypeId = target.id) else edge
                    if (target != null && target.uri != model.uri) {
                        deps.add(target.uri)
                        reverseDeps.getOrPut(target.uri) { LinkedHashSet() }.add(model.uri)
                    }
                    superTypesBySubId.getOrPut(finalEdge.subTypeId) { ArrayList() }.add(finalEdge)
                    finalEdge.superTypeId?.let { sId ->
                        subTypesBySuperId.getOrPut(sId) { ArrayList() }.add(finalEdge)
                    }
                    finalEdge
                }

                val resolvedRefs = model.references.map { ref ->
                    val resolved = resolveCrossFileReferenceLocked(ref, model, importedMap)
                    val tId = resolved.targetSymbolId
                    if (tId != null) {
                        referencesByTargetId.getOrPut(tId) { ArrayList() }.add(resolved)
                        val targetSym = symbolsById[tId]
                        if (targetSym != null && targetSym.uri != model.uri) {
                            deps.add(targetSym.uri)
                            reverseDeps.getOrPut(targetSym.uri) { LinkedHashSet() }.add(model.uri)
                        }
                    }
                    resolved
                }

                val resolvedCalls = model.callEdges.map { edge ->
                    val matchingRef = resolvedRefs.firstOrNull { it.range == edge.callRange }
                    val calleeId = matchingRef?.targetSymbolId ?: edge.calleeSymbolId
                    val finalEdge = if (calleeId != null) edge.copy(calleeSymbolId = calleeId) else edge
                    calleesByCallerId.getOrPut(finalEdge.callerSymbolId) { ArrayList() }.add(finalEdge)
                    finalEdge.calleeSymbolId?.let { cId ->
                        callersByCalleeId.getOrPut(cId) { ArrayList() }.add(finalEdge)
                    }
                    finalEdge
                }

                resolvedModels[model.uri] = model.copy(
                    references = resolvedRefs,
                    callEdges = resolvedCalls,
                    typeEdges = resolvedTypeEdges
                )
            }
        }
    }

    private fun resolveVisibleImportedSymbolsLocked(model: FileSemanticModel): Map<String, List<IndexedSymbol>> {
        val result = LinkedHashMap<String, MutableList<IndexedSymbol>>()
        for (imp in model.imports) {
            val targetUris = resolveImportTargetsLocked(model.uri, imp, model.languageId)
            if (imp.isWildcard) {
                val pkgPrefix = imp.specifier.removeSuffix(".*").removeSuffix("/*").trimEnd('.')
                for (tUri in targetUris) {
                    val tModel = rawModels[tUri] ?: continue
                    for (sym in tModel.symbols) {
                        if (sym.containerId == null) {
                            result.getOrPut(sym.name) { ArrayList() }.add(sym)
                        }
                    }
                }
                for (sym in symbolsById.values) {
                    if (sym.uri != model.uri && sym.containerId == null && sym.qualifiedName.startsWith("$pkgPrefix.")) {
                        result.getOrPut(sym.name) { ArrayList() }.add(sym)
                    }
                }
            } else {
                val importedName = imp.importedName
                val localName = imp.effectiveLocalName
                if (localName != null) {
                    val matched = ArrayList<IndexedSymbol>()
                    for (tUri in targetUris) {
                        val tModel = rawModels[tUri] ?: continue
                        for (sym in tModel.symbols) {
                            if (sym.containerId == null && (sym.name == importedName || sym.name == localName)) {
                                matched.add(sym)
                            }
                        }
                    }
                    if (matched.isEmpty()) {
                        val dotSpec = imp.specifier.replace('\\', '.').replace("::", ".")
                        for (sym in symbolsById.values) {
                            if (sym.uri != model.uri && (sym.qualifiedName == dotSpec || (importedName != null && sym.name == importedName && sym.qualifiedName.endsWith(".$importedName")))) {
                                matched.add(sym)
                            }
                        }
                    }
                    if (matched.isNotEmpty()) {
                        result.getOrPut(localName) { ArrayList() }.addAll(matched)
                    }
                }
            }
        }
        val pkg = model.packageOrNamespace
        if (!pkg.isNullOrBlank()) {
            for ((otherUri, otherModel) in rawModels) {
                if (otherUri == model.uri) continue
                if (otherModel.packageOrNamespace == pkg) {
                    for (sym in otherModel.symbols) {
                        if (sym.containerId == null && sym.visibility != SymbolVisibility.PRIVATE) {
                            result.getOrPut(sym.name) { ArrayList() }.add(sym)
                        }
                    }
                }
            }
        }
        return result
    }

    private fun resolveImportTargetsLocked(
        fromUri: String,
        imp: ImportBinding,
        languageId: String
    ): List<String> {
        val resolvedUri = workspace.resolveImportUri(fromUri, imp.specifier, languageId)
        if (resolvedUri != null && resolvedUri in rawModels) {
            return listOf(resolvedUri)
        }
        val cleanSpec = imp.specifier.replace('\\', '.').replace("::", ".")
        val pkg = cleanSpec.substringBeforeLast('.', "")
        val targetName = imp.importedName
        val matches = LinkedHashSet<String>()
        for ((otherUri, otherModel) in rawModels) {
            if (otherUri == fromUri) continue
            if (pkg.isNotEmpty() && otherModel.packageOrNamespace == pkg) {
                matches.add(otherUri)
            } else if (imp.isWildcard && otherModel.packageOrNamespace == cleanSpec.removeSuffix(".*")) {
                matches.add(otherUri)
            } else if (targetName != null && otherModel.symbols.any { it.qualifiedName == cleanSpec || (it.name == targetName && it.qualifiedName.endsWith(".$targetName")) }) {
                matches.add(otherUri)
            }
        }
        return matches.toList()
    }

    private fun resolveCrossFileReferenceLocked(
        ref: SymbolReference,
        model: FileSemanticModel,
        importedMap: Map<String, List<IndexedSymbol>>
    ): SymbolReference {
        // 1. Member access / member call -> resolve receiver type across workspace (including imported types)
        if (ref.kind == ReferenceKind.MEMBER_ACCESS || ref.kind == ReferenceKind.MEMBER_CALL) {
            var recvType = ref.receiverType?.substringBefore('<')?.trimEnd('?', '!')
            if (recvType == null && ref.receiverName != null) {
                val recvSym = model.symbolTable.resolveInScopeChain(ref.receiverName, ref.scopeId, ref.range.start).firstOrNull()
                    ?: importedMap[ref.receiverName]?.firstOrNull()
                if (recvSym != null) {
                    recvType = if (recvSym.isTypeDeclaration()) recvSym.name else (recvSym.typeText ?: recvSym.returnType)?.substringBefore('<')?.trimEnd('?', '!')
                }
            }
            if (recvType != null) {
                val typeSym = importedMap[recvType]?.firstOrNull { it.isTypeDeclaration() }
                    ?: model.symbols.firstOrNull { it.name == recvType && it.isTypeDeclaration() }
                    ?: symbolsByName[recvType]?.firstOrNull { it.isTypeDeclaration() }
                if (typeSym != null) {
                    val member = findMemberInHierarchyLocked(typeSym, ref.name)
                    if (member != null) {
                        return ref.copy(receiverType = recvType, targetSymbolId = member.id)
                    }
                    // Also check extension functions/properties on recvType (e.g., Kotlin `fun Foo.bar()`)
                    val extMember = symbolsByName[ref.name]?.firstOrNull {
                        it.signature?.contains("$recvType.") == true || it.qualifiedName.contains("$recvType.")
                    }
                    if (extMember != null) {
                        return ref.copy(receiverType = recvType, targetSymbolId = extMember.id)
                    }
                    return ref.copy(receiverType = recvType)
                }
            }
            // Also check namespace-qualified calls like `ModuleAlias.fn()`
            if (ref.receiverName != null) {
                val importedNs = model.imports.firstOrNull { it.alias == ref.receiverName || it.localName == ref.receiverName }
                if (importedNs != null) {
                    val targets = resolveImportTargetsLocked(model.uri, importedNs, model.languageId)
                    for (tUri in targets) {
                        val m = rawModels[tUri] ?: continue
                        val sym = m.symbols.firstOrNull { it.name == ref.name && it.containerId == null }
                        if (sym != null) return ref.copy(targetSymbolId = sym.id)
                    }
                }
            }
            return ref
        }

        // 2. If already resolved to a symbol in the same file, keep unless it's a call needing overload arity match
        if (ref.targetSymbolId != null && ref.kind != ReferenceKind.CALL) {
            return ref
        }

        // 3. Check local scope chain first
        val localCandidates = model.symbolTable.resolveInScopeChain(ref.name, ref.scopeId, ref.range.start)
        if (localCandidates.isNotEmpty()) {
            val best = pickBestCallCandidate(localCandidates, ref.argCount)
            return ref.copy(targetSymbolId = best.id)
        }

        // 4. Check imported / same-package symbols
        val importedCandidates = importedMap[ref.name].orEmpty()
        if (importedCandidates.isNotEmpty()) {
            val best = pickBestCallCandidate(importedCandidates, ref.argCount)
            return ref.copy(targetSymbolId = best.id)
        }

        // 5. Same-file top-level declarations (forward references for functions/classes)
        val sameFileTop = model.symbols.filter { it.name == ref.name && it.containerId == null }
        if (sameFileTop.isNotEmpty()) {
            val best = pickBestCallCandidate(sameFileTop, ref.argCount)
            return ref.copy(targetSymbolId = best.id)
        }

        // 6. Global workspace symbols for global-scope languages (C, C++, SQL, CSS, Shell, PHP)
        if (model.languageId in setOf("c", "cpp", "objc", "sql", "css", "shell", "php", "glsl")) {
            val globalCandidates = symbolsByName[ref.name].orEmpty().filter { it.languageId == model.languageId }
            if (globalCandidates.isNotEmpty()) {
                val best = pickBestCallCandidate(globalCandidates, ref.argCount)
                return ref.copy(targetSymbolId = best.id)
            }
        }

        return ref
    }

    private fun pickBestCallCandidate(candidates: List<IndexedSymbol>, argCount: Int?): IndexedSymbol {
        if (argCount == null || candidates.size == 1) return candidates.first()
        return candidates.firstOrNull { sym ->
            val minArgs = sym.parameters.count { !it.isOptional && !it.isVariadic }
            val hasVar = sym.parameters.any { it.isVariadic }
            argCount >= minArgs && (hasVar || argCount <= sym.parameters.size)
        } ?: candidates.first()
    }

    private fun findMemberInHierarchyLocked(typeSym: IndexedSymbol, memberName: String): IndexedSymbol? {
        val visited = HashSet<String>()
        val queue = ArrayDeque<IndexedSymbol>()
        queue.add(typeSym)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (!visited.add(cur.id)) continue
            val direct = membersByContainerId[cur.id]?.firstOrNull { it.name == memberName }
            if (direct != null) return direct
            for (superName in cur.superTypes) {
                val clean = superName.substringBefore('<').trim()
                val superSym = symbolsByName[clean]?.firstOrNull { it.isTypeDeclaration() }
                if (superSym != null) {
                    queue.add(superSym)
                }
            }
        }
        return null
    }
}
