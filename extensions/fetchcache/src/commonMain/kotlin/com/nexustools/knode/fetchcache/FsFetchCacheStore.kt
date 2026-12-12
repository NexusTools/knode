package com.nexustools.knode.fetchcache

import com.nexustools.knode.api.KNodeCryptoModule
import com.nexustools.knode.api.KNodeFsFileHandle
import com.nexustools.knode.api.KNodeFsModule
import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.fetchcache.internal.FetchCacheMetaCodec
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.model.KNodeFsMkdirOptions
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.modules.fs.KNodeFs
import com.nexustools.knode.modules.path.KNodePath
import com.nexustools.knode.nulllogger.NullLogger
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * Persistent disk-backed [SynchronousFetchCacheStore] storing entries under
 * `<rootDir>/v1/<sha256(primaryKey)>/<sha256(variantKey)>.meta.json` and `.body`
 * using temporary-file writes and atomic rename.
 */
@OptIn(ExperimentalAtomicApi::class)
class FsFetchCacheStore(
    val rootDir: String,
    private val logger: NullLogger = NullLogger("fetchcache:fs"),
    private val fs: KNodeFsModule = KNodeFs,
    private val path: KNodePathModule = KNodePath,
    private val crypto: KNodeCryptoModule = KNodeCrypto
) : SynchronousFetchCacheStore {
    private val lock = KNodePlatformLock()
    private val txSeq = AtomicLong(0L)

    init {
        if (rootDir.isBlank()) {
            throw KNodeException("FsFetchCacheStore rootDir must not be blank", code = "ERR_INVALID_ARG_VALUE")
        }
    }

    private fun v1Root(): String = path.join(rootDir, "v1")

    private fun sha256Hex(value: String): String =
        crypto.createHash("sha256").update(value, KNodeBufferEncoding.UTF8).digest(KNodeBufferEncoding.HEX)

    private fun primaryDir(primaryKey: String): String =
        path.join(v1Root(), sha256Hex(primaryKey))

    private fun metaPath(dir: String, variantHash: String): String =
        path.join(dir, "$variantHash.meta.json")

    private fun bodyPath(dir: String, variantHash: String): String =
        path.join(dir, "$variantHash.body")

    override suspend fun readMeta(primaryKey: String, variantKey: String): FetchCacheEntry? {
        val dir = primaryDir(primaryKey)
        val varHash = sha256Hex(variantKey)
        return readMetaByPathAsync(metaPath(dir, varHash), bodyPath(dir, varHash))
    }

    override suspend fun openBody(primaryKey: String, variantKey: String): KNodeReadable? {
        val dir = primaryDir(primaryKey)
        val bPath = bodyPath(dir, sha256Hex(variantKey))
        if (!fs.existsSync(bPath)) return null
        return fs.createReadStream(bPath)
    }

    override suspend fun beginWrite(primaryKey: String, variantKey: String): FetchCacheWriteTransaction {
        val dir = primaryDir(primaryKey)
        val varHash = sha256Hex(variantKey)
        val nonce = txSeq.fetchAndAdd(1L) + 1L
        val mPath = metaPath(dir, varHash)
        val bPath = bodyPath(dir, varHash)
        val bTmp = path.join(dir, "$varHash.$nonce.body.tmp")
        val mTmp = path.join(dir, "$varHash.$nonce.meta.tmp")
        fs.mkdir(dir, KNodeFsMkdirOptions(recursive = true)).await()

        return object : FetchCacheWriteTransaction {
            private var handle: KNodeFsFileHandle? = null
            private var writtenBytes = 0L
            private var finalized = false

            override suspend fun writeBody(chunk: KNodeBuffer) {
                if (finalized) {
                    throw KNodeException("Cannot write to finalized FsFetchCacheStore transaction", code = "ERR_INVALID_STATE")
                }
                if (chunk.length == 0) return
                try {
                    val h = handle ?: fs.open(bTmp, "w").await().also { handle = it }
                    var offset = 0
                    while (offset < chunk.length) {
                        val n = h.write(chunk, offset, chunk.length - offset, writtenBytes).await()
                        if (n <= 0) {
                            throw KNodeException("Short write to cache body temp file '$bTmp'", code = "ERR_CACHE_IO")
                        }
                        offset += n
                        writtenBytes += n.toLong()
                    }
                } catch (err: Throwable) {
                    cleanupTempFiles()
                    throw err
                }
            }

            override suspend fun commit(entry: FetchCacheEntry) {
                if (finalized) {
                    throw KNodeException("FsFetchCacheStore transaction already finalized", code = "ERR_INVALID_STATE")
                }
                finalized = true
                try {
                    val h = handle
                    if (h != null) {
                        handle = null
                        h.close().await()
                    } else {
                        fs.writeFile(bTmp, KNodeBuffer.EMPTY).await()
                    }
                    val committed = entry.copy(bodySizeBytes = writtenBytes)
                    val encoded = FetchCacheMetaCodec.encode(committed)
                    fs.writeTextFile(mTmp, encoded, KNodeBufferEncoding.UTF8).await()
                    fs.rename(bTmp, bPath).await()
                    fs.rename(mTmp, mPath).await()
                } catch (err: Throwable) {
                    cleanupTempFiles()
                    throw err
                }
            }

            override suspend fun abort() {
                if (finalized) return
                finalized = true
                cleanupTempFiles()
            }

            private suspend fun cleanupTempFiles() {
                val h = handle
                if (h != null) {
                    handle = null
                    try {
                        h.close().await()
                    } catch (closeErr: Throwable) {
                        logger.warn("Failed closing cache temp handle '$bTmp': ${closeErr.message}")
                    }
                }
                unlinkIgnoreMissingAsync(bTmp)
                unlinkIgnoreMissingAsync(mTmp)
            }
        }
    }

    override suspend fun updateMeta(entry: FetchCacheEntry) {
        val dir = primaryDir(entry.primaryKey)
        val varHash = sha256Hex(entry.variantKey)
        val mPath = metaPath(dir, varHash)
        val bPath = bodyPath(dir, varHash)
        if (!fs.existsSync(mPath) || !fs.existsSync(bPath)) return
        val nonce = txSeq.fetchAndAdd(1L) + 1L
        val mTmp = path.join(dir, "$varHash.$nonce.meta.tmp")
        try {
            fs.writeTextFile(mTmp, FetchCacheMetaCodec.encode(entry), KNodeBufferEncoding.UTF8).await()
            fs.rename(mTmp, mPath).await()
        } catch (err: Throwable) {
            unlinkIgnoreMissingAsync(mTmp)
            throw err
        }
    }

    override suspend fun delete(primaryKey: String, variantKey: String) {
        val dir = primaryDir(primaryKey)
        val varHash = sha256Hex(variantKey)
        unlinkIgnoreMissingAsync(metaPath(dir, varHash))
        unlinkIgnoreMissingAsync(bodyPath(dir, varHash))
    }

    override suspend fun listMeta(primaryKey: String?): List<FetchCacheEntry> {
        if (primaryKey != null) {
            val dir = primaryDir(primaryKey)
            return listMetaInDirAsync(dir)
        }
        val root = v1Root()
        if (!fs.existsSync(root)) return emptyList()
        val entries = fs.readdirWithFileTypes(root).await()
        val out = mutableListOf<FetchCacheEntry>()
        for (dirent in entries) {
            if (dirent.isDirectory) {
                out.addAll(listMetaInDirAsync(path.join(root, dirent.name)))
            }
        }
        return out
    }

    override suspend fun clear() {
        val root = v1Root()
        if (!fs.existsSync(root)) return
        fs.rm(root, KNodeFsRmOptions(recursive = true, force = true)).await()
    }

    override fun listMetaSync(primaryKey: String): List<FetchCacheEntry> = lock.withLock {
        val dir = primaryDir(primaryKey)
        if (!fs.existsSync(dir)) return@withLock emptyList()
        val names = try {
            fs.readdirSync(dir)
        } catch (err: Throwable) {
            if (isEnoent(err)) return@withLock emptyList()
            throw err
        }
        val out = mutableListOf<FetchCacheEntry>()
        for (name in names) {
            if (!name.endsWith(".meta.json")) continue
            val stem = name.removeSuffix(".meta.json")
            val entry = readMetaByPathSync(path.join(dir, name), path.join(dir, "$stem.body"))
            if (entry != null) {
                out.add(entry)
            }
        }
        out
    }

    override fun readMetaSync(primaryKey: String, variantKey: String): FetchCacheEntry? = lock.withLock {
        val dir = primaryDir(primaryKey)
        val varHash = sha256Hex(variantKey)
        readMetaByPathSync(metaPath(dir, varHash), bodyPath(dir, varHash))
    }

    override fun readBodySync(primaryKey: String, variantKey: String): ByteArray? = lock.withLock {
        val dir = primaryDir(primaryKey)
        val bPath = bodyPath(dir, sha256Hex(variantKey))
        if (!fs.existsSync(bPath)) return@withLock null
        try {
            fs.readFileSync(bPath).toByteArray()
        } catch (err: Throwable) {
            if (isEnoent(err)) null else throw err
        }
    }

    private suspend fun listMetaInDirAsync(dir: String): List<FetchCacheEntry> {
        if (!fs.existsSync(dir)) return emptyList()
        val names = try {
            fs.readdir(dir).await()
        } catch (err: Throwable) {
            if (isEnoent(err)) return emptyList()
            throw err
        }
        val out = mutableListOf<FetchCacheEntry>()
        for (name in names) {
            if (!name.endsWith(".meta.json")) continue
            val stem = name.removeSuffix(".meta.json")
            val entry = readMetaByPathAsync(path.join(dir, name), path.join(dir, "$stem.body"))
            if (entry != null) {
                out.add(entry)
            }
        }
        return out
    }

    private suspend fun readMetaByPathAsync(mPath: String, bPath: String): FetchCacheEntry? {
        if (!fs.existsSync(mPath)) return null
        val text = try {
            fs.readTextFile(mPath, KNodeBufferEncoding.UTF8).await()
        } catch (err: Throwable) {
            if (isEnoent(err)) return null
            throw err
        }
        if (!fs.existsSync(bPath)) {
            logger.warn("Cache body missing for '$mPath'; removing orphaned metadata")
            unlinkIgnoreMissingAsync(mPath)
            return null
        }
        return try {
            FetchCacheMetaCodec.decode(text)
        } catch (err: KNodeException) {
            if (err.code == "ERR_CACHE_CORRUPT_META") {
                logger.warn("Corrupt cache metadata at '$mPath': ${err.message}; evicting entry")
                unlinkIgnoreMissingAsync(mPath)
                unlinkIgnoreMissingAsync(bPath)
                null
            } else {
                throw err
            }
        }
    }

    private fun readMetaByPathSync(mPath: String, bPath: String): FetchCacheEntry? {
        if (!fs.existsSync(mPath)) return null
        val text = try {
            fs.readTextFileSync(mPath, KNodeBufferEncoding.UTF8)
        } catch (err: Throwable) {
            if (isEnoent(err)) return null
            throw err
        }
        if (!fs.existsSync(bPath)) {
            logger.warn("Cache body missing for '$mPath'; removing orphaned metadata")
            unlinkIgnoreMissingSync(mPath)
            return null
        }
        return try {
            FetchCacheMetaCodec.decode(text)
        } catch (err: KNodeException) {
            if (err.code == "ERR_CACHE_CORRUPT_META") {
                logger.warn("Corrupt cache metadata at '$mPath': ${err.message}; evicting entry")
                unlinkIgnoreMissingSync(mPath)
                unlinkIgnoreMissingSync(bPath)
                null
            } else {
                throw err
            }
        }
    }

    private suspend fun unlinkIgnoreMissingAsync(target: String) {
        try {
            fs.unlink(target).await()
        } catch (err: Throwable) {
            if (!isEnoent(err)) throw err
        }
    }

    private fun unlinkIgnoreMissingSync(target: String) {
        try {
            fs.unlinkSync(target)
        } catch (err: Throwable) {
            if (!isEnoent(err)) throw err
        }
    }

    private fun isEnoent(err: Throwable): Boolean =
        err is KNodeException && err.code == "ENOENT"
}
