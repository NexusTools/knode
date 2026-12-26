package com.nexustools.knode.codeanalysis

import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Thread-safe registry for [CodeFormatter] implementations keyed by language ID and priority.
 */
object CodeFormatterRegistry {
    private val lock = KNodePlatformLock()
    private val byId = LinkedHashMap<String, CodeFormatter>()
    private var defaultsRegistered = false

    fun register(formatter: CodeFormatter) {
        lock.withLock {
            byId[formatter.id] = formatter
        }
    }

    fun unregister(id: String): Boolean = lock.withLock {
        byId.remove(id) != null
    }

    fun findForLanguage(languageId: String): CodeFormatter? {
        ensureDefaultsRegistered()
        val normalized = languageId.trim().lowercase()
        return lock.withLock {
            byId.values
                .filter { formatter -> formatter.languageIds.any { it.equals(normalized, ignoreCase = true) } }
                .maxByOrNull { it.priority }
        }
    }

    fun all(): List<CodeFormatter> {
        ensureDefaultsRegistered()
        return lock.withLock { byId.values.toList() }
    }

    fun ensureDefaultsRegistered() {
        lock.withLock {
            if (!defaultsRegistered) {
                defaultsRegistered = true
                val defaultFormatter = DefaultBlockCodeFormatter()
                if (!byId.containsKey(defaultFormatter.id)) {
                    byId[defaultFormatter.id] = defaultFormatter
                }
            }
        }
    }

    fun clear() {
        lock.withLock {
            byId.clear()
            defaultsRegistered = false
        }
    }
}
