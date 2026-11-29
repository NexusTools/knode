package com.nexustools.knode.ftp.server

import com.nexustools.knode.api.KNodeFsModule
import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.ftp.common.FtpException
import com.nexustools.knode.ftp.common.FtpFileEntry
import com.nexustools.knode.ftp.common.FtpFileType
import com.nexustools.knode.ftp.common.FtpReplyCode
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.model.KNodeFsReadStreamOptions
import com.nexustools.knode.model.KNodeFsReaddirOptions
import com.nexustools.knode.model.KNodeFsWriteStreamOptions
import com.nexustools.knode.modules.fs.KNodeFs
import com.nexustools.knode.modules.path.KNodePath
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * Sandboxed/chrooted [FtpFilesystem] backed by `knode` `fs` and `path` modules with
 * strict path-traversal enforcement.
 */
class LocalKNodeFtpFilesystem(
    val rootDirectory: String
) : FtpFilesystem {
    private fun effectivePathModule(pathMod: KNodePathModule): KNodePathModule =
        if ((rootDirectory.length >= 2 && rootDirectory[1] == ':') || rootDirectory.startsWith("\\\\")) {
            pathMod.win32
        } else {
            pathMod
        }

    private val resolvedRoot: String by lazy {
        val p = effectivePathModule(pathModule())
        if (fsModule().existsSync(rootDirectory)) {
            fsModule().realpathSync(rootDirectory)
        } else {
            p.resolve(rootDirectory)
        }
    }

    private fun fsModule(): KNodeFsModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.FS) as? KNodeFsModule) ?: KNodeFs

    private fun pathModule(): KNodePathModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.PATH) as? KNodePathModule) ?: KNodePath

    override suspend fun resolvePath(cwd: String, target: String): String =
        InMemoryFtpFilesystem.normalizeVirtualPath(cwd, target)

    override suspend fun stat(path: String): FtpFileEntry? {
        val hostPath = toHostPath(path)
        val fs = fsModule()
        if (!fs.existsSync(hostPath)) return null
        val st = fs.stat(hostPath).await()
        val norm = InMemoryFtpFilesystem.normalizeVirtualPath("/", path)
        val name = if (norm == "/") "/" else norm.substringAfterLast('/')
        return FtpFileEntry(
            name = name,
            type = when {
                st.isDirectory -> FtpFileType.DIRECTORY
                st.isSymbolicLink -> FtpFileType.SYMLINK
                st.isFile -> FtpFileType.FILE
                else -> FtpFileType.UNKNOWN
            },
            size = if (st.isDirectory) 0L else st.size,
            modifiedAt = st.mtimeMs.toLong()
        )
    }

    override suspend fun list(path: String): List<FtpFileEntry> {
        val hostPath = toHostPath(path)
        val fs = fsModule()
        val st = fs.stat(hostPath).await()
        if (!st.isDirectory) {
            return listOfNotNull(stat(path))
        }
        val dirents = fs.readdirWithFileTypes(hostPath, KNodeFsReaddirOptions()).await()
        val out = mutableListOf<FtpFileEntry>()
        val pathMod = effectivePathModule(pathModule())
        for (d in dirents.sortedBy { it.name }) {
            val childHost = pathMod.join(hostPath, d.name)
            val childStat = if (fs.existsSync(childHost)) fs.stat(childHost).await() else null
            out.add(
                FtpFileEntry(
                    name = d.name,
                    type = when {
                        d.isDirectory -> FtpFileType.DIRECTORY
                        d.isSymbolicLink -> FtpFileType.SYMLINK
                        d.isFile -> FtpFileType.FILE
                        else -> FtpFileType.UNKNOWN
                    },
                    size = if (d.isDirectory) 0L else childStat?.size ?: 0L,
                    modifiedAt = childStat?.mtimeMs?.toLong()
                )
            )
        }
        return out
    }

    override suspend fun openRead(path: String, offset: Long): KNodeReadable {
        val hostPath = toHostPath(path)
        val fs = fsModule()
        if (!fs.existsSync(hostPath)) {
            throw FtpException("File not found: $path", FtpReplyCode.ACTION_NOT_TAKEN_FILE_UNAVAILABLE.code)
        }
        return fs.createReadStream(hostPath, KNodeFsReadStreamOptions(start = offset.coerceAtLeast(0L)))
    }

    override suspend fun openWrite(path: String, offset: Long, append: Boolean): KNodeWritable {
        val hostPath = toHostPath(path)
        val fs = fsModule()
        if (offset > 0L && !append) {
            if (!fs.existsSync(hostPath)) {
                fs.writeFile(hostPath, KNodeBuffer.EMPTY).await()
            }
            return fs.createWriteStream(hostPath, KNodeFsWriteStreamOptions(flags = "r+", start = offset))
        }
        val flags = if (append) "a" else "w"
        return fs.createWriteStream(hostPath, KNodeFsWriteStreamOptions(flags = flags))
    }

    override suspend fun mkdir(path: String): Boolean {
        val hostPath = toHostPath(path)
        val fs = fsModule()
        if (fs.existsSync(hostPath)) return false
        fs.mkdir(hostPath).await()
        return true
    }

    override suspend fun rmdir(path: String): Boolean {
        val hostPath = toHostPath(path)
        val fs = fsModule()
        if (!fs.existsSync(hostPath)) return false
        fs.rmdir(hostPath).await()
        return true
    }

    override suspend fun delete(path: String): Boolean {
        val hostPath = toHostPath(path)
        val fs = fsModule()
        if (!fs.existsSync(hostPath)) return false
        fs.unlink(hostPath).await()
        return true
    }

    override suspend fun rename(fromPath: String, toPath: String): Boolean {
        val fromHost = toHostPath(fromPath)
        val toHost = toHostPath(toPath)
        val fs = fsModule()
        if (!fs.existsSync(fromHost)) return false
        fs.rename(fromHost, toHost).await()
        return true
    }

    override suspend fun chmod(path: String, mode: Int): Boolean {
        val hostPath = toHostPath(path)
        val fs = fsModule()
        if (!fs.existsSync(hostPath)) return false
        fs.chmod(hostPath, mode).await()
        return true
    }

    private fun toHostPath(virtualPath: String): String {
        val pathMod = effectivePathModule(pathModule())
        val norm = InMemoryFtpFilesystem.normalizeVirtualPath("/", virtualPath)
        val rel = norm.trimStart('/').replace('/', pathMod.sep[0])
        val candidate = if (rel.isEmpty()) resolvedRoot else pathMod.resolve(resolvedRoot, rel)
        val rootNorm = pathMod.normalize(resolvedRoot)
        val candNorm = pathMod.normalize(candidate)
        val relCheck = pathMod.relative(rootNorm, candNorm)
        if (relCheck.startsWith("..") || pathMod.isAbsolute(relCheck)) {
            throw FtpException("Permission denied: path escapes chroot", FtpReplyCode.ACTION_NOT_TAKEN_FILE_UNAVAILABLE.code)
        }
        return candNorm
    }
}
