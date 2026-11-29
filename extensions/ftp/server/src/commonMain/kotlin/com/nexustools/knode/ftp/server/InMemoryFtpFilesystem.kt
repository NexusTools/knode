package com.nexustools.knode.ftp.server

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.ftp.common.FtpException
import com.nexustools.knode.ftp.common.FtpFileEntry
import com.nexustools.knode.ftp.common.FtpFileType
import com.nexustools.knode.ftp.common.FtpReplyCode
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.modules.stream.Readable
import com.nexustools.knode.modules.stream.Writable
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Thread-safe in-memory [FtpFilesystem] supporting directories, files, `REST` offset reads/writes,
 * `APPE` appends, and `RNFR`/`RNTO` renames.
 */
class InMemoryFtpFilesystem(
    private val eventLoop: KNodeEventLoop = KNodeEventLoop.current()
) : FtpFilesystem {
    private sealed interface Node {
        var modifiedAt: Long
        var permissions: String
    }

    private class DirNode(
        override var modifiedAt: Long,
        override var permissions: String = "drwxr-xr-x",
        val children: MutableMap<String, Node> = linkedMapOf()
    ) : Node

    private class FileNode(
        var content: ByteArray,
        override var modifiedAt: Long,
        override var permissions: String = "-rw-r--r--"
    ) : Node

    private val lock = KNodePlatformLock()
    private val root = DirNode(nowMs())

    fun putFile(path: String, data: ByteArray) {
        val norm = normalizeVirtualPath("/", path)
        val segments = norm.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return
        lock.withLock {
            var cur = root
            for (i in 0 until segments.size - 1) {
                val seg = segments[i]
                val next = cur.children[seg] as? DirNode ?: DirNode(nowMs()).also { cur.children[seg] = it }
                cur = next
            }
            cur.children[segments.last()] = FileNode(data.copyOf(), nowMs())
        }
    }

    fun getFileBytes(path: String): ByteArray? {
        val norm = normalizeVirtualPath("/", path)
        return lock.withLock {
            (resolveNodeLocked(norm) as? FileNode)?.content?.copyOf()
        }
    }

    override suspend fun resolvePath(cwd: String, target: String): String =
        normalizeVirtualPath(cwd, target)

    override suspend fun stat(path: String): FtpFileEntry? = lock.withLock {
        val norm = normalizeVirtualPath("/", path)
        val node = resolveNodeLocked(norm) ?: return@withLock null
        val name = if (norm == "/") "/" else norm.substringAfterLast('/')
        toEntry(name, node)
    }

    override suspend fun list(path: String): List<FtpFileEntry> = lock.withLock {
        val norm = normalizeVirtualPath("/", path)
        when (val node = resolveNodeLocked(norm)) {
            is DirNode -> node.children.entries
                .sortedBy { it.key }
                .map { (name, child) -> toEntry(name, child) }
            is FileNode -> listOf(toEntry(norm.substringAfterLast('/'), node))
            null -> throw FtpException("Path not found: $norm", FtpReplyCode.ACTION_NOT_TAKEN_FILE_UNAVAILABLE.code)
        }
    }

    override suspend fun openRead(path: String, offset: Long): KNodeReadable {
        val bytes = lock.withLock {
            val norm = normalizeVirtualPath("/", path)
            val file = resolveNodeLocked(norm) as? FileNode
                ?: throw FtpException("File not found: $norm", FtpReplyCode.ACTION_NOT_TAKEN_FILE_UNAVAILABLE.code)
            val start = offset.coerceIn(0L, file.content.size.toLong()).toInt()
            file.content.copyOfRange(start, file.content.size)
        }
        val stream = Readable(KNodeStreamOptions(autoDestroy = false))
        if (bytes.isNotEmpty()) {
            stream.push(KNodeBuffer.wrap(bytes))
        }
        stream.push(null)
        return stream
    }

    override suspend fun openWrite(path: String, offset: Long, append: Boolean): KNodeWritable {
        val norm = normalizeVirtualPath("/", path)
        val segments = norm.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) {
            throw FtpException("Cannot write to root directory", FtpReplyCode.ACTION_NOT_TAKEN_FILENAME_NOT_ALLOWED.code)
        }
        lock.withLock {
            val parent = resolveParentDirLocked(segments)
                ?: throw FtpException("Parent directory does not exist: $norm", FtpReplyCode.ACTION_NOT_TAKEN_FILE_UNAVAILABLE.code)
            if (parent.children[segments.last()] is DirNode) {
                throw FtpException("Target is a directory: $norm", FtpReplyCode.ACTION_NOT_TAKEN_FILE_UNAVAILABLE.code)
            }
        }

        val chunks = mutableListOf<ByteArray>()
        return object : Writable(KNodeStreamOptions(autoDestroy = false)) {
            override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
                if (chunk.length > 0) chunks.add(chunk.toByteArray())
                return KNodePromise.resolve(Unit, eventLoop)
            }

            override fun finalWrite(): KNodePromise<Unit> {
                val totalNew = chunks.sumOf { it.size }
                val newData = ByteArray(totalNew)
                var pos = 0
                for (c in chunks) {
                    c.copyInto(newData, pos)
                    pos += c.size
                }
                chunks.clear()
                lock.withLock {
                    val parent = resolveParentDirLocked(segments)
                        ?: throw FtpException("Parent directory removed: $norm", FtpReplyCode.ACTION_NOT_TAKEN_FILE_UNAVAILABLE.code)
                    val name = segments.last()
                    val existing = parent.children[name] as? FileNode
                    val finalBytes = when {
                        append && existing != null -> existing.content + newData
                        offset > 0L && existing != null -> {
                            val offInt = offset.toInt().coerceAtLeast(0)
                            val outSize = maxOf(existing.content.size, offInt + newData.size)
                            val merged = ByteArray(outSize)
                            existing.content.copyInto(merged, 0, 0, minOf(offInt, existing.content.size))
                            newData.copyInto(merged, offInt)
                            if (offInt + newData.size < existing.content.size) {
                                existing.content.copyInto(merged, offInt + newData.size, offInt + newData.size, existing.content.size)
                            }
                            merged
                        }
                        offset > 0L -> {
                            val offInt = offset.toInt()
                            val padded = ByteArray(offInt + newData.size)
                            newData.copyInto(padded, offInt)
                            padded
                        }
                        else -> newData
                    }
                    if (existing != null) {
                        existing.content = finalBytes
                        existing.modifiedAt = nowMs()
                    } else {
                        parent.children[name] = FileNode(finalBytes, nowMs())
                    }
                }
                return KNodePromise.resolve(Unit, eventLoop)
            }
        }
    }

    override suspend fun mkdir(path: String): Boolean = lock.withLock {
        val norm = normalizeVirtualPath("/", path)
        val segments = norm.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return@withLock false
        val parent = resolveParentDirLocked(segments) ?: return@withLock false
        val name = segments.last()
        if (parent.children.containsKey(name)) return@withLock false
        parent.children[name] = DirNode(nowMs())
        true
    }

    override suspend fun rmdir(path: String): Boolean = lock.withLock {
        val norm = normalizeVirtualPath("/", path)
        val segments = norm.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return@withLock false
        val parent = resolveParentDirLocked(segments) ?: return@withLock false
        val name = segments.last()
        val target = parent.children[name] as? DirNode ?: return@withLock false
        if (target.children.isNotEmpty()) return@withLock false
        parent.children.remove(name) != null
    }

    override suspend fun delete(path: String): Boolean = lock.withLock {
        val norm = normalizeVirtualPath("/", path)
        val segments = norm.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return@withLock false
        val parent = resolveParentDirLocked(segments) ?: return@withLock false
        val name = segments.last()
        val target = parent.children[name]
        if (target !is FileNode) return@withLock false
        parent.children.remove(name) != null
    }

    override suspend fun rename(fromPath: String, toPath: String): Boolean = lock.withLock {
        val fromNorm = normalizeVirtualPath("/", fromPath)
        val toNorm = normalizeVirtualPath("/", toPath)
        val fromSegs = fromNorm.split('/').filter { it.isNotEmpty() }
        val toSegs = toNorm.split('/').filter { it.isNotEmpty() }
        if (fromSegs.isEmpty() || toSegs.isEmpty()) return@withLock false
        val fromParent = resolveParentDirLocked(fromSegs) ?: return@withLock false
        val toParent = resolveParentDirLocked(toSegs) ?: return@withLock false
        val node = fromParent.children.remove(fromSegs.last()) ?: return@withLock false
        toParent.children[toSegs.last()] = node
        node.modifiedAt = nowMs()
        true
    }

    override suspend fun chmod(path: String, mode: Int): Boolean = lock.withLock {
        val norm = normalizeVirtualPath("/", path)
        val node = resolveNodeLocked(norm) ?: return@withLock false
        node.permissions = formatUnixPerms(node is DirNode, mode)
        true
    }

    private fun resolveNodeLocked(normPath: String): Node? {
        if (normPath == "/") return root
        val segments = normPath.split('/').filter { it.isNotEmpty() }
        var cur: Node = root
        for (seg in segments) {
            val dir = cur as? DirNode ?: return null
            cur = dir.children[seg] ?: return null
        }
        return cur
    }

    private fun resolveParentDirLocked(segments: List<String>): DirNode? {
        var cur = root
        for (i in 0 until segments.size - 1) {
            cur = cur.children[segments[i]] as? DirNode ?: return null
        }
        return cur
    }

    private fun toEntry(name: String, node: Node): FtpFileEntry = when (node) {
        is DirNode -> FtpFileEntry(
            name = name,
            type = FtpFileType.DIRECTORY,
            size = 0L,
            modifiedAt = node.modifiedAt,
            permissions = node.permissions
        )
        is FileNode -> FtpFileEntry(
            name = name,
            type = FtpFileType.FILE,
            size = node.content.size.toLong(),
            modifiedAt = node.modifiedAt,
            permissions = node.permissions
        )
    }

    private fun nowMs(): Long = eventLoop.hook.currentTimeMillis()

    private fun formatUnixPerms(isDir: Boolean, mode: Int): String {
        val prefix = if (isDir) 'd' else '-'
        val bits = IntArray(9) { idx -> (mode ushr (8 - idx)) and 1 }
        val chars = charArrayOf('r', 'w', 'x', 'r', 'w', 'x', 'r', 'w', 'x')
        return buildString(10) {
            append(prefix)
            for (i in 0 until 9) {
                append(if (bits[i] != 0) chars[i] else '-')
            }
        }
    }

    companion object {
        internal fun normalizeVirtualPath(cwd: String, target: String): String {
            val raw = if (target.startsWith("/")) {
                target
            } else if (cwd == "/") {
                "/$target"
            } else {
                "$cwd/$target"
            }
            val stack = ArrayDeque<String>()
            for (seg in raw.replace('\\', '/').split('/')) {
                when (seg) {
                    "", "." -> Unit
                    ".." -> if (stack.isNotEmpty()) stack.removeLast()
                    else -> stack.addLast(seg)
                }
            }
            return if (stack.isEmpty()) "/" else "/" + stack.joinToString("/")
        }
    }
}
