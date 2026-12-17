@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.fs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.desktop.linux.PosixErrnoTranslator
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.model.KNodeFsDirent
import com.nexustools.knode.model.KNodeFsStats
import com.nexustools.knode.model.KNodeFsWatchEvent
import com.nexustools.knode.model.KNodeFsWatchOptions
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.runtime.knodeBlockingIoDispatcher
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.plus
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import platform.linux.IN_ATTRIB
import platform.linux.IN_CLOEXEC
import platform.linux.IN_CREATE
import platform.linux.IN_DELETE
import platform.linux.IN_DELETE_SELF
import platform.linux.IN_IGNORED
import platform.linux.IN_ISDIR
import platform.linux.IN_MODIFY
import platform.linux.IN_MOVED_FROM
import platform.linux.IN_MOVED_TO
import platform.linux.IN_MOVE_SELF
import platform.linux.inotify_add_watch
import platform.linux.inotify_event
import platform.linux.inotify_init1
import platform.posix.EEXIST
import platform.posix.EINTR
import platform.posix.ENAMETOOLONG
import platform.posix.ERANGE
import platform.posix.O_APPEND
import platform.posix.O_CREAT
import platform.posix.O_EXCL
import platform.posix.O_RDONLY
import platform.posix.O_RDWR
import platform.posix.O_TRUNC
import platform.posix.O_WRONLY
import platform.posix.POLLIN
import platform.posix.S_IFBLK
import platform.posix.S_IFCHR
import platform.posix.S_IFDIR
import platform.posix.S_IFIFO
import platform.posix.S_IFLNK
import platform.posix.S_IFMT
import platform.posix.S_IFREG
import platform.posix.S_IFSOCK
import platform.posix.access
import platform.posix.chmod
import platform.posix.chown
import platform.posix.close
import platform.posix.closedir
import platform.posix.fdatasync
import platform.posix.fstat
import platform.posix.fsync
import platform.posix.ftruncate
import platform.posix.lstat
import platform.posix.mkdir
import platform.posix.nanosleep
import platform.posix.open
import platform.posix.opendir
import platform.posix.pipe
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.posix_errno
import platform.posix.pread
import platform.posix.pwrite
import platform.posix.read
import platform.posix.readdir
import platform.posix.readlink
import platform.posix.realpath
import platform.posix.rename
import platform.posix.rmdir
import platform.posix.stat
import platform.posix.symlink
import platform.posix.timespec
import platform.posix.truncate
import platform.posix.unlink
import platform.posix.write

internal actual object PlatformFs {
    private val watchScope by lazy { CoroutineScope(SupervisorJob() + knodeBlockingIoDispatcher) }

    actual fun readFileSync(path: String): ByteArray {
        val fd = open(path, O_RDONLY)
        if (fd < 0) throw PosixErrnoTranslator.toSystemException("open", posix_errno(), path)
        try {
            val st = statFdSync(fd)
            if (st.isDirectory) {
                throw KNodeSystemException("EISDIR", -21, "read", path = path)
            }
            val buf = ByteArray(65536)
            val chunks = mutableListOf<ByteArray>()
            while (true) {
                val n = buf.usePinned { pin ->
                    read(fd, pin.addressOf(0), buf.size.convert())
                }.toInt()
                if (n < 0) {
                    val err = posix_errno()
                    if (err == EINTR) continue
                    throw PosixErrnoTranslator.toSystemException("read", err, path)
                }
                if (n == 0) break
                chunks.add(buf.copyOf(n))
            }
            return combineChunks(chunks)
        } finally {
            close(fd)
        }
    }

    actual fun writeFileSync(path: String, data: ByteArray, mode: Int) {
        val fd = open(path, O_WRONLY or O_CREAT or O_TRUNC, mode)
        if (fd < 0) throw PosixErrnoTranslator.toSystemException("open", posix_errno(), path)
        try {
            writeAllFd(fd, data, path)
        } finally {
            close(fd)
        }
    }

    actual fun appendFileSync(path: String, data: ByteArray) {
        val fd = open(path, O_WRONLY or O_CREAT or O_APPEND, 0x1B6)
        if (fd < 0) throw PosixErrnoTranslator.toSystemException("open", posix_errno(), path)
        try {
            writeAllFd(fd, data, path)
        } finally {
            close(fd)
        }
    }

    actual fun accessSync(path: String, mode: Int) {
        if (access(path, mode) != 0) {
            throw PosixErrnoTranslator.toSystemException("access", posix_errno(), path)
        }
    }

    actual fun statSync(path: String): KNodeFsStats = kotlinx.cinterop.memScoped {
        val st = alloc<stat>()
        if (stat(path, st.ptr) != 0) throw PosixErrnoTranslator.toSystemException("stat", posix_errno(), path)
        fromStat(st)
    }

    actual fun lstatSync(path: String): KNodeFsStats = kotlinx.cinterop.memScoped {
        val st = alloc<stat>()
        if (lstat(path, st.ptr) != 0) throw PosixErrnoTranslator.toSystemException("lstat", posix_errno(), path)
        fromStat(st)
    }

    actual fun mkdirSync(path: String, mode: Int) {
        if (mkdir(path, mode.convert()) != 0) {
            throw PosixErrnoTranslator.toSystemException("mkdir", posix_errno(), path)
        }
    }

    actual fun createTempDirectorySync(candidatePath: String): Boolean {
        if (mkdir(candidatePath, 0x1C0u) == 0) return true
        val err = posix_errno()
        if (err == EEXIST) return false
        throw PosixErrnoTranslator.toSystemException("mkdtemp", err, candidatePath)
    }

    actual fun readdirWithFileTypesSync(path: String): List<KNodeFsDirent> {
        val dir = opendir(path) ?: throw PosixErrnoTranslator.toSystemException("scandir", posix_errno(), path)
        val entries = mutableListOf<KNodeFsDirent>()
        try {
            while (true) {
                val ent = readdir(dir) ?: break
                val name = ent.pointed.d_name.toKString()
                if (name == "." || name == "..") continue
                val child = joinPath(path, name)
                val st = lstatSync(child)
                entries.add(
                    KNodeFsDirent(
                        name = name,
                        parentPath = path,
                        isFile = st.isFile,
                        isDirectory = st.isDirectory,
                        isSymbolicLink = st.isSymbolicLink,
                        isBlockDevice = st.isBlockDevice,
                        isCharacterDevice = st.isCharacterDevice,
                        isFifo = st.isFifo,
                        isSocket = st.isSocket
                    )
                )
            }
        } finally {
            closedir(dir)
        }
        return entries
    }

    actual fun unlinkSync(path: String) {
        if (unlink(path) != 0) {
            throw PosixErrnoTranslator.toSystemException("unlink", posix_errno(), path)
        }
    }

    actual fun rmdirSync(path: String) {
        if (rmdir(path) != 0) {
            throw PosixErrnoTranslator.toSystemException("rmdir", posix_errno(), path)
        }
    }

    actual fun renameSync(oldPath: String, newPath: String) {
        if (rename(oldPath, newPath) != 0) {
            throw PosixErrnoTranslator.toSystemException("rename", posix_errno(), oldPath, newPath)
        }
    }

    actual fun copyFileSync(src: String, dest: String, exclusive: Boolean) {
        val inFd = open(src, O_RDONLY)
        if (inFd < 0) throw PosixErrnoTranslator.toSystemException("open", posix_errno(), src)
        try {
            val st = statFdSync(inFd)
            val flags = O_WRONLY or O_CREAT or (if (exclusive) O_EXCL else O_TRUNC)
            val outFd = open(dest, flags, st.mode and 0x1FF)
            if (outFd < 0) throw PosixErrnoTranslator.toSystemException("open", posix_errno(), dest)
            try {
                val buf = ByteArray(65536)
                while (true) {
                    val n = buf.usePinned { pin ->
                        read(inFd, pin.addressOf(0), buf.size.convert())
                    }.toInt()
                    if (n < 0) {
                        val err = posix_errno()
                        if (err == EINTR) continue
                        throw PosixErrnoTranslator.toSystemException("read", err, src)
                    }
                    if (n == 0) break
                    writeSliceFd(outFd, buf, n, dest)
                }
            } finally {
                close(outFd)
            }
        } finally {
            close(inFd)
        }
    }

    actual fun symlinkSync(target: String, path: String, type: String?) {
        if (symlink(target, path) != 0) {
            throw PosixErrnoTranslator.toSystemException("symlink", posix_errno(), target, path)
        }
    }

    actual fun readlinkSync(path: String): String {
        var cap = 256
        while (cap <= 65536) {
            val buf = ByteArray(cap)
            val n = buf.usePinned { pin ->
                readlink(path, pin.addressOf(0), buf.size.convert())
            }.toInt()
            if (n < 0) {
                val err = posix_errno()
                if (err == ENAMETOOLONG || err == ERANGE) {
                    cap *= 2
                    continue
                }
                throw PosixErrnoTranslator.toSystemException("readlink", err, path)
            }
            if (n < cap) return buf.copyOf(n).decodeToString()
            cap *= 2
        }
        throw KNodeSystemException("ENAMETOOLONG", -36, "readlink", path = path)
    }

    actual fun realpathSync(path: String): String = kotlinx.cinterop.memScoped {
        val out = allocArray<ByteVar>(4096)
        val res = realpath(path, out) ?: throw PosixErrnoTranslator.toSystemException("realpath", posix_errno(), path)
        res.toKString()
    }

    actual fun chmodSync(path: String, mode: Int) {
        if (chmod(path, mode.convert()) != 0) {
            throw PosixErrnoTranslator.toSystemException("chmod", posix_errno(), path)
        }
    }

    actual fun chownSync(path: String, uid: Int, gid: Int) {
        if (chown(path, uid.convert(), gid.convert()) != 0) {
            throw PosixErrnoTranslator.toSystemException("chown", posix_errno(), path)
        }
    }

    actual fun truncatePathSync(path: String, length: Long) {
        if (truncate(path, length.coerceAtLeast(0L)) != 0) {
            throw PosixErrnoTranslator.toSystemException("truncate", posix_errno(), path)
        }
    }

    actual fun openSync(path: String, flags: FsOpenFlags, mode: Int): Int {
        var posixFlags = when {
            flags.read && flags.write -> O_RDWR
            flags.write -> O_WRONLY
            else -> O_RDONLY
        }
        if (flags.create) posixFlags = posixFlags or O_CREAT
        if (flags.exclusive) posixFlags = posixFlags or O_EXCL
        if (flags.truncate && !flags.exclusive) posixFlags = posixFlags or O_TRUNC
        if (flags.append) posixFlags = posixFlags or O_APPEND
        val fd = open(path, posixFlags, mode)
        if (fd < 0) throw PosixErrnoTranslator.toSystemException("open", posix_errno(), path)
        return fd
    }

    actual fun closeSync(fd: Int) {
        if (close(fd) != 0) {
            throw PosixErrnoTranslator.toSystemException("close", posix_errno())
        }
    }

    actual fun readSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int {
        if (length == 0) return 0
        while (true) {
            val n = buffer.backing.usePinned { pin ->
                val ptr = pin.addressOf(buffer.byteOffset + offset)
                if (position != null) {
                    pread(fd, ptr, length.convert(), position)
                } else {
                    read(fd, ptr, length.convert())
                }
            }.toInt()
            if (n < 0) {
                val err = posix_errno()
                if (err == EINTR) continue
                throw PosixErrnoTranslator.toSystemException("read", err)
            }
            return n
        }
    }

    actual fun writeSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int {
        if (length == 0) return 0
        var written = 0
        while (written < length) {
            val step = buffer.backing.usePinned { pin ->
                val ptr = pin.addressOf(buffer.byteOffset + offset + written)
                if (position != null) {
                    pwrite(fd, ptr, (length - written).convert(), position + written.toLong())
                } else {
                    write(fd, ptr, (length - written).convert())
                }
            }.toInt()
            if (step < 0) {
                val err = posix_errno()
                if (err == EINTR) continue
                throw PosixErrnoTranslator.toSystemException("write", err)
            }
            if (step == 0) break
            written += step
        }
        return written
    }

    actual fun statFdSync(fd: Int): KNodeFsStats = kotlinx.cinterop.memScoped {
        val st = alloc<stat>()
        if (fstat(fd, st.ptr) != 0) throw PosixErrnoTranslator.toSystemException("fstat", posix_errno())
        fromStat(st)
    }

    actual fun truncateFdSync(fd: Int, length: Long) {
        if (ftruncate(fd, length.coerceAtLeast(0L)) != 0) {
            throw PosixErrnoTranslator.toSystemException("ftruncate", posix_errno())
        }
    }

    actual fun syncFdSync(fd: Int, dataOnly: Boolean) {
        val rc = if (dataOnly) fdatasync(fd) else fsync(fd)
        if (rc != 0) {
            throw PosixErrnoTranslator.toSystemException(if (dataOnly) "fdatasync" else "fsync", posix_errno())
        }
    }

    actual fun startWatch(
        filename: String,
        options: KNodeFsWatchOptions,
        onEvent: (KNodeFsWatchEvent) -> Unit,
        onError: (Throwable) -> Unit
    ): FsWatchSession {
        val st = statSync(filename)
        val isDir = st.isDirectory
        val inotifyFd = inotify_init1(IN_CLOEXEC)
        if (inotifyFd < 0) throw PosixErrnoTranslator.toSystemException("inotify_init1", posix_errno(), filename)
        val mask = (IN_MODIFY or IN_ATTRIB or IN_CREATE or IN_DELETE or IN_DELETE_SELF or IN_MOVED_FROM or IN_MOVED_TO or IN_MOVE_SELF).toUInt()

        val stateLock = KNodePlatformLock()
        val wdToRelPath = HashMap<Int, String>()
        val wdToAbsPath = HashMap<Int, String>()

        fun registerDirectoryTree(startAbs: String, startRel: String, throwOnRootFail: Boolean) {
            val queue = ArrayDeque<Pair<String, String>>()
            queue.addLast(startAbs to startRel)
            while (queue.isNotEmpty()) {
                val (absDir, relDir) = queue.removeFirst()
                val wd = inotify_add_watch(inotifyFd, absDir, mask)
                if (wd < 0) {
                    val err = posix_errno()
                    if (throwOnRootFail && absDir == startAbs) {
                        close(inotifyFd)
                        throw PosixErrnoTranslator.toSystemException("inotify_add_watch", err, absDir)
                    }
                    continue
                }
                stateLock.withLock {
                    wdToRelPath[wd] = relDir
                    wdToAbsPath[wd] = absDir
                }
                if (isDir && options.recursive) {
                    val entries = try {
                        readdirWithFileTypesSync(absDir)
                    } catch (_: KNodeSystemException) {
                        emptyList()
                    }
                    for (entry in entries) {
                        if (entry.isDirectory && !entry.isSymbolicLink) {
                            val childAbs = joinPath(absDir, entry.name)
                            val childRel = if (relDir.isEmpty()) entry.name else "$relDir/${entry.name}"
                            queue.addLast(childAbs to childRel)
                        }
                    }
                }
            }
        }

        registerDirectoryTree(filename, "", throwOnRootFail = true)

        val (wakeReadFd, wakeWriteFd) = kotlinx.cinterop.memScoped {
            val fds = allocArray<IntVar>(2)
            if (pipe(fds) != 0) {
                val err = posix_errno()
                close(inotifyFd)
                throw PosixErrnoTranslator.toSystemException("pipe", err, filename)
            }
            fds[0] to fds[1]
        }

        var closed = false
        var activeWaiters = 1
        var fdsClosed = false

        fun maybeCloseFds() {
            val closeNow = stateLock.withLock {
                if (closed && activeWaiters == 0 && !fdsClosed) {
                    fdsClosed = true
                    true
                } else {
                    false
                }
            }
            if (closeNow) {
                close(inotifyFd)
                close(wakeReadFd)
                close(wakeWriteFd)
            }
        }

        watchScope.launch {
            try {
                kotlinx.cinterop.memScoped {
                    val pfds = allocArray<pollfd>(2)
                    val buf = allocArray<ByteVar>(16384)
                    while (!stateLock.withLock { closed }) {
                        pfds[0].fd = inotifyFd
                        pfds[0].events = POLLIN.convert()
                        pfds[0].revents = 0
                        pfds[1].fd = wakeReadFd
                        pfds[1].events = POLLIN.convert()
                        pfds[1].revents = 0
                        val prc = poll(pfds, 2u, -1)
                        if (prc < 0) {
                            val err = posix_errno()
                            if (err == EINTR) continue
                            if (!stateLock.withLock { closed }) {
                                onError(PosixErrnoTranslator.toSystemException("poll", err, filename))
                            }
                            break
                        }
                        if (stateLock.withLock { closed } || pfds[1].revents.toInt() != 0) break
                        val n = read(inotifyFd, buf, 16384u).toInt()
                        if (n <= 0) break
                        var off = 0
                        while (off < n) {
                            val ev = (buf + off)!!.reinterpret<inotify_event>().pointed
                            val evMask = ev.mask.toInt()
                            val wd = ev.wd
                            if ((evMask and IN_IGNORED) != 0) {
                                stateLock.withLock {
                                    wdToRelPath.remove(wd)
                                    wdToAbsPath.remove(wd)
                                }
                                off += kotlinx.cinterop.sizeOf<inotify_event>().toInt() + ev.len.toInt()
                                continue
                            }
                            val rawName = if (ev.len > 0u) {
                                (buf + off + kotlinx.cinterop.sizeOf<inotify_event>().toInt())!!.toKString()
                            } else {
                                ""
                            }
                            val (dirRel, dirAbs) = stateLock.withLock {
                                wdToRelPath[wd] to wdToAbsPath[wd]
                            }
                            val reportedName = if (!isDir) {
                                filename.substringAfterLast('/')
                            } else if (dirRel.isNullOrEmpty()) {
                                rawName.ifEmpty { filename.substringAfterLast('/') }
                            } else if (rawName.isNotEmpty()) {
                                "$dirRel/$rawName"
                            } else {
                                dirRel
                            }
                            val evType = if ((evMask and (IN_CREATE or IN_DELETE or IN_DELETE_SELF or IN_MOVED_FROM or IN_MOVED_TO or IN_MOVE_SELF)) != 0) {
                                "rename"
                            } else {
                                "change"
                            }
                            onEvent(KNodeFsWatchEvent(eventType = evType, filename = reportedName))

                            if (isDir && options.recursive &&
                                (evMask and IN_ISDIR) != 0 &&
                                (evMask and (IN_CREATE or IN_MOVED_TO)) != 0 &&
                                rawName.isNotEmpty() && dirAbs != null
                            ) {
                                val subAbs = joinPath(dirAbs, rawName)
                                val subRel = if (dirRel.isNullOrEmpty()) rawName else "$dirRel/$rawName"
                                registerDirectoryTree(subAbs, subRel, throwOnRootFail = false)
                            }
                            off += kotlinx.cinterop.sizeOf<inotify_event>().toInt() + ev.len.toInt()
                        }
                    }
                }
            } finally {
                stateLock.withLock { activeWaiters-- }
                maybeCloseFds()
            }
        }

        return object : FsWatchSession {
            override fun close() {
                val doClose = stateLock.withLock {
                    if (closed) false else {
                        closed = true
                        kotlinx.cinterop.memScoped {
                            val b = alloc<ByteVar>()
                            b.value = 1
                            write(wakeWriteFd, b.ptr, 1u)
                        }
                        true
                    }
                }
                if (doClose) {
                    maybeCloseFds()
                }
            }
        }
    }

    actual fun sleepMsSync(ms: Long) {
        if (ms <= 0L) return
        kotlinx.cinterop.memScoped {
            val req = alloc<timespec>()
            val rem = alloc<timespec>()
            req.tv_sec = ms / 1000L
            req.tv_nsec = (ms % 1000L) * 1_000_000L
            while (nanosleep(req.ptr, rem.ptr) != 0) {
                if (posix_errno() == EINTR) {
                    req.tv_sec = rem.tv_sec
                    req.tv_nsec = rem.tv_nsec
                } else {
                    break
                }
            }
        }
    }

    actual fun joinPath(parent: String, child: String): String {
        if (parent.isEmpty()) return child
        if (child.isEmpty()) return parent
        return parent.trimEnd('/') + "/" + child.trimStart('/')
    }

    actual fun parentDirectory(path: String): String? {
        val norm = path.trimEnd('/')
        if (norm.isEmpty()) return null
        val idx = norm.lastIndexOf('/')
        return when {
            idx < 0 -> null
            idx == 0 -> "/"
            else -> norm.substring(0, idx)
        }
    }

    private fun fromStat(st: stat): KNodeFsStats {
        val m = st.st_mode.toInt()
        val fmt = m and S_IFMT
        return KNodeFsStats(
            isFile = fmt == S_IFREG,
            isDirectory = fmt == S_IFDIR,
            isSymbolicLink = fmt == S_IFLNK,
            isBlockDevice = fmt == S_IFBLK,
            isCharacterDevice = fmt == S_IFCHR,
            isFifo = fmt == S_IFIFO,
            isSocket = fmt == S_IFSOCK,
            dev = st.st_dev.toLong(),
            mode = m,
            nlink = linuxStatNlink(st),
            uid = st.st_uid.toInt(),
            gid = st.st_gid.toInt(),
            rdev = st.st_rdev.toLong(),
            size = st.st_size,
            blksize = linuxStatBlksize(st),
            blocks = st.st_blocks,
            atimeMs = st.st_atim.tv_sec * 1000.0 + st.st_atim.tv_nsec / 1_000_000.0,
            mtimeMs = st.st_mtim.tv_sec * 1000.0 + st.st_mtim.tv_nsec / 1_000_000.0,
            ctimeMs = st.st_ctim.tv_sec * 1000.0 + st.st_ctim.tv_nsec / 1_000_000.0,
            birthtimeMs = st.st_ctim.tv_sec * 1000.0 + st.st_ctim.tv_nsec / 1_000_000.0
        )
    }

    private fun writeAllFd(fd: Int, data: ByteArray, path: String) {
        writeSliceFd(fd, data, data.size, path)
    }

    private fun writeSliceFd(fd: Int, data: ByteArray, length: Int, path: String) {
        if (length == 0) return
        var off = 0
        data.usePinned { pin ->
            while (off < length) {
                val n = write(fd, pin.addressOf(off), (length - off).convert()).toInt()
                if (n < 0) {
                    val err = posix_errno()
                    if (err == EINTR) continue
                    throw PosixErrnoTranslator.toSystemException("write", err, path)
                }
                if (n == 0) break
                off += n
            }
        }
    }

    private fun combineChunks(chunks: List<ByteArray>): ByteArray {
        val total = chunks.sumOf { it.size }
        val out = ByteArray(total)
        var off = 0
        for (c in chunks) {
            c.copyInto(out, off)
            off += c.size
        }
        return out
    }
}
