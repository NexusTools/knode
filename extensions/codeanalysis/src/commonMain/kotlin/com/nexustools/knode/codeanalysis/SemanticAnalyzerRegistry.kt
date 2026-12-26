package com.nexustools.knode.codeanalysis

import com.nexustools.knode.codeanalysis.internal.BuiltinSemanticAnalyzers
import com.nexustools.knode.nulllogger.NullLogger
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Thread-safe runtime registry for [SemanticAnalyzer] implementations, supporting hot-loading
 * and unloading of custom or `.jdp` plugin analyzers without restarting.
 */
object SemanticAnalyzerRegistry {
    private val logger = NullLogger("codeanalysis", "analyzer-registry")
    private val lock = KNodePlatformLock()
    private val analyzersById = LinkedHashMap<String, SemanticAnalyzer>()
    private var defaultsInitialized: Boolean = false

    fun register(analyzer: SemanticAnalyzer) {
        val normId = analyzer.id.trim()
        if (normId.isEmpty()) {
            throw CodeAnalysisException("SemanticAnalyzer id must not be blank", code = "CA_INVALID_ANALYZER_ID")
        }
        lock.withLock {
            analyzersById[normId] = analyzer
        }
        logger.debug("Registered SemanticAnalyzer:", normId, analyzer.languageIds)
    }

    fun unregister(id: String): Boolean {
        val normId = id.trim()
        if (normId.isEmpty()) return false
        val removed = lock.withLock {
            analyzersById.remove(normId) != null
        }
        if (removed) {
            logger.debug("Unregistered SemanticAnalyzer:", normId)
        }
        return removed
    }

    fun getById(id: String): SemanticAnalyzer? = lock.withLock {
        analyzersById[id.trim()]
    }

    fun findForLanguage(languageId: String): SemanticAnalyzer? {
        ensureDefaultsRegistered()
        val normLang = languageId.trim().lowercase()
        if (normLang.isEmpty()) return null
        return lock.withLock {
            var best: SemanticAnalyzer? = null
            for (analyzer in analyzersById.values) {
                if (analyzer.supports(normLang)) {
                    if (best == null || analyzer.priority >= best.priority) {
                        best = analyzer
                    }
                }
            }
            best
        }
    }

    fun allAnalyzers(): List<SemanticAnalyzer> {
        ensureDefaultsRegistered()
        return lock.withLock { analyzersById.values.toList() }
    }

    fun registerDefaults() {
        val builtins = BuiltinSemanticAnalyzers.createAll()
        lock.withLock {
            for (analyzer in builtins) {
                if (analyzer.id !in analyzersById) {
                    analyzersById[analyzer.id] = analyzer
                }
            }
            defaultsInitialized = true
        }
        logger.debug("Registered default SemanticAnalyzers count=", builtins.size)
    }

    fun ensureDefaultsRegistered() {
        val needsInit = lock.withLock { !defaultsInitialized && analyzersById.isEmpty() }
        if (needsInit) {
            registerDefaults()
        }
    }

    fun clear() {
        lock.withLock {
            analyzersById.clear()
            defaultsInitialized = false
        }
        logger.debug("Cleared SemanticAnalyzerRegistry")
    }
}
