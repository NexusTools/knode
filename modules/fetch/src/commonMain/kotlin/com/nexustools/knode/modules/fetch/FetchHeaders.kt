package com.nexustools.knode.modules.fetch

import com.nexustools.knode.api.KNodeFetchHeaders
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Case-insensitive WHATWG [KNodeFetchHeaders] implementation.
 */
open class FetchHeaders(
    initial: Map<String, String> = emptyMap()
) : KNodeFetchHeaders {
    private val lock = KNodePlatformLock()
    private val entriesMap = LinkedHashMap<String, String>()

    init {
        for ((k, v) in initial) {
            append(k, v)
        }
    }

    override fun append(name: String, value: String) {
        val key = name.trim().lowercase()
        val cleanVal = value.trim()
        lock.withLock {
            val existing = entriesMap[key]
            entriesMap[key] = if (existing == null) cleanVal else "$existing, $cleanVal"
        }
    }

    override fun delete(name: String) {
        lock.withLock {
            entriesMap.remove(name.trim().lowercase())
        }
    }

    override fun get(name: String): String? =
        lock.withLock { entriesMap[name.trim().lowercase()] }

    override fun has(name: String): Boolean =
        lock.withLock { entriesMap.containsKey(name.trim().lowercase()) }

    override fun set(name: String, value: String) {
        lock.withLock {
            entriesMap[name.trim().lowercase()] = value.trim()
        }
    }

    override fun entries(): List<Pair<String, String>> =
        lock.withLock { entriesMap.entries.map { it.key to it.value } }

    override fun keys(): List<String> =
        lock.withLock { entriesMap.keys.toList() }

    override fun values(): List<String> =
        lock.withLock { entriesMap.values.toList() }
}
