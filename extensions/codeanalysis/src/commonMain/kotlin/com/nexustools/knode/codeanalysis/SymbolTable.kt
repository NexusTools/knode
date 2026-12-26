package com.nexustools.knode.codeanalysis

/**
 * Per-document lexical scope tree and fast symbol resolution table.
 */
class SymbolTable(
    val scopes: List<ScopeNode>,
    symbols: List<IndexedSymbol>
) {
    private val scopeById: Map<Int, ScopeNode> = scopes.associateBy { it.id }
    private val symbolsById: Map<String, IndexedSymbol> = symbols.associateBy { it.id }
    private val symbolsByScopeAndName: Map<Int, Map<String, List<IndexedSymbol>>> = buildMap<Int, MutableMap<String, MutableList<IndexedSymbol>>> {
        for (sym in symbols) {
            val byName = getOrPut(sym.scopeId) { LinkedHashMap() }
            byName.getOrPut(sym.name) { ArrayList() }.add(sym)
        }
    }

    fun scopeAt(scopeId: Int): ScopeNode? = scopeById[scopeId]

    fun symbolById(id: String): IndexedSymbol? = symbolsById[id]

    fun symbolsInScope(scopeId: Int): List<IndexedSymbol> {
        val scope = scopeById[scopeId] ?: return emptyList()
        return scope.symbolIds.mapNotNull { symbolsById[it] }
    }

    fun innermostScopeAt(offset: Int): ScopeNode? {
        var best: ScopeNode? = null
        var bestSpan = Int.MAX_VALUE
        for (scope in scopes) {
            if (offset >= scope.range.start && offset <= scope.range.end) {
                val span = scope.range.length
                if (best == null || span < bestSpan || (span == bestSpan && scope.id > best.id)) {
                    best = scope
                    bestSpan = span
                }
            }
        }
        return best ?: scopes.firstOrNull()
    }

    fun visibleSymbols(scopeId: Int): List<IndexedSymbol> {
        val result = ArrayList<IndexedSymbol>()
        var currentId: Int? = scopeId
        while (currentId != null) {
            val scope = scopeById[currentId] ?: break
            for (symId in scope.symbolIds) {
                symbolsById[symId]?.let { result.add(it) }
            }
            currentId = scope.parentId
        }
        return result
    }

    fun resolveInScopeChain(name: String, startScopeId: Int, offsetLimit: Int? = null): List<IndexedSymbol> {
        var currentId: Int? = startScopeId
        while (currentId != null) {
            val scope = scopeById[currentId] ?: break
            val candidates = symbolsByScopeAndName[currentId]?.get(name).orEmpty()
            val filtered = if (offsetLimit != null && (scope.kind == ScopeKind.FUNCTION || scope.kind == ScopeKind.BLOCK || scope.kind == ScopeKind.LOOP)) {
                candidates.filter { it.selectionRange.start <= offsetLimit || it.isCallable() }
            } else {
                candidates
            }
            if (filtered.isNotEmpty()) {
                return filtered
            }
            currentId = scope.parentId
        }
        return emptyList()
    }
}
