package com.nexustools.knode.fetchcache

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.modules.stream.KNodeStream
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * In-memory [SynchronousFetchCacheStore] backed by an internal map guarded by [KNodePlatformLock].
 */
class MemoryFetchCacheStore : SynchronousFetchCacheStore {
    private class StoredRecord(
        var entry: FetchCacheEntry,
        val body: ByteArray
    )

    private val lock = KNodePlatformLock()
    private val records = LinkedHashMap<Pair<String, String>, StoredRecord>()

    override suspend fun readMeta(primaryKey: String, variantKey: String): FetchCacheEntry? =
        readMetaSync(primaryKey, variantKey)

    override suspend fun openBody(primaryKey: String, variantKey: String): KNodeReadable? {
        val bytes = readBodySync(primaryKey, variantKey) ?: return null
        return KNodeStream.readableFromBytes(bytes)
    }

    override suspend fun beginWrite(primaryKey: String, variantKey: String): FetchCacheWriteTransaction {
        return object : FetchCacheWriteTransaction {
            private val chunks = mutableListOf<ByteArray>()
            private var total = 0
            private var finished = false

            override suspend fun writeBody(chunk: KNodeBuffer) {
                if (finished) {
                    throw KNodeException("Cannot write to closed FetchCacheWriteTransaction", code = "ERR_INVALID_STATE")
                }
                if (chunk.length == 0) return
                val bytes = chunk.toByteArray()
                chunks.add(bytes)
                total += bytes.size
            }

            override suspend fun commit(entry: FetchCacheEntry) {
                if (finished) {
                    throw KNodeException("Transaction already finalized", code = "ERR_INVALID_STATE")
                }
                finished = true
                val combined = ByteArray(total)
                var offset = 0
                for (c in chunks) {
                    c.copyInto(combined, offset)
                    offset += c.size
                }
                chunks.clear()
                val committedEntry = entry.copy(bodySizeBytes = combined.size.toLong())
                lock.withLock {
                    records[primaryKey to variantKey] = StoredRecord(committedEntry, combined)
                }
            }

            override suspend fun abort() {
                finished = true
                chunks.clear()
            }
        }
    }

    override suspend fun updateMeta(entry: FetchCacheEntry) {
        lock.withLock {
            val key = entry.primaryKey to entry.variantKey
            val existing = records[key]
            if (existing != null) {
                existing.entry = entry
            }
        }
    }

    override suspend fun delete(primaryKey: String, variantKey: String) {
        lock.withLock {
            records.remove(primaryKey to variantKey)
        }
    }

    override suspend fun listMeta(primaryKey: String?): List<FetchCacheEntry> = lock.withLock {
        if (primaryKey == null) {
            records.values.map { it.entry }
        } else {
            records.entries
                .filter { it.key.first == primaryKey }
                .map { it.value.entry }
        }
    }

    override suspend fun clear() {
        lock.withLock {
            records.clear()
        }
    }

    override fun listMetaSync(primaryKey: String): List<FetchCacheEntry> = lock.withLock {
        records.entries
            .filter { it.key.first == primaryKey }
            .map { it.value.entry }
    }

    override fun readMetaSync(primaryKey: String, variantKey: String): FetchCacheEntry? = lock.withLock {
        records[primaryKey to variantKey]?.entry
    }

    override fun readBodySync(primaryKey: String, variantKey: String): ByteArray? = lock.withLock {
        records[primaryKey to variantKey]?.body?.copyOf()
    }
}
