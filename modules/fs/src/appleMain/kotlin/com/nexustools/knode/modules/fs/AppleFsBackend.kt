@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.fs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFsDirent
import com.nexustools.knode.model.KNodeFsStats
import com.nexustools.knode.model.KNodeFsWatchEvent
import com.nexustools.knode.model.KNodeFsWatchOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.system.io.KNodeIoDispatcher
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.set
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import platform.darwin.EVFILT_USER
import platform.darwin.EVFILT_VNODE
import platform.darwin.EV_ADD
import platform.darwin.EV_CLEAR
import platform.darwin.EV_ENABLE
import platform.darwin.NOTE_ATTRIB
import platform.darwin.NOTE_DELETE
import platform.darwin.NOTE_EXTEND
import platform.darwin.NOTE_RENAME
import platform.darwin.NOTE_TRIGGER
import platform.darwin.NOTE_WRITE
import platform.darwin.kevent
import platform.darwin.kqueue
import platform.posix.EEXIST
import platform.posix.EINTR
import platform.posix.ENAMETOOLONG
import platform.posix.ERANGE
import platform.posix.F_FULLFSYNC
import platform.posix.O_APPEND
import platform.posix.O_CREAT
import platform.posix.O_EVTONLY
import platform.posix.O_EXCL
import platform.posix.O_RDONLY
import platform.posix.O_RDWR
import platform.posix.O_TRUNC
import platform.posix.O_WRONLY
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
import platform.posix.fcntl
import platform.posix.fstat
import platform.posix.fsync
import platform.posix.ftruncate
import platform.posix.lstat
import platform.posix.mkdir
import platform.posix.open
import platform.posix.opendir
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
import platform.posix.strerror
import platform.posix.symlink
import platform.posix.truncate
import platform.posix.unlink
import platform.posix.usleep
import platform.posix.write

internal class AppleFsBackend : FsPlatformBackend {
    private val watchScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun readFileSync(path: String): ByteArray {
        val fd = open(path, O_RDONLY)
        if (fd < 0) throw posixError("open", posix_errno(), path)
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
                    throw posixError("read", err, path)
                }
                if (n == 0) break
                chunks.add(buf.copyOf(n))
            }
            return combineChunks(chunks)
        } finally {
            close(fd)
        }
    }

    override fun writeFileSync(path: String, data: ByteArray, mode: Int) {
        val fd = open(path, O_WRONLY or O_CREAT or O_TRUNC, mode)
        if (fd < 0) throw posixError("open", posix_errno(), path)
        try {
            writeSliceFd(fd, data, data.size, path)
        } finally {
            close(fd)
        }
    }

    override fun appendFileSync(path: String, data: ByteArray) {
        val fd = open(path, O_WRONLY or O_CREAT or O_APPEND, 0x1B6)
        if (fd < 0) throw posixError("open", posix_errno(), path)
        try {
            writeSliceFd(fd, data, data.size, path)
        } finally {
            close(fd)
        }
    }

    override fun accessSync(path: String, mode: Int) {
        if (access(path, mode) != 0) {
            throw posixError("access", posix_errno(), path)
        }
    }

    override fun statSync(path: String): KNodeFsStats = memScoped {
        val st = alloc<stat>()
        if (stat(path, st.ptr) != 0) throw posixError("stat", posix_errno(), path)
        fromStat(st)
    }

    override fun lstatSync(path: String): KNodeFsStats = memScoped {
        val st = alloc<stat>()
        if (lstat(path, st.ptr) != 0) throw posixError("lstat", posix_errno(), path)
        fromStat(st)
    }

    override fun mkdirSync(path: String, mode: Int) {
        if (mkdir(path, mode.convert()) != 0) {
            throw posixError("mkdir", posix_errno(), path)
        }
    }

    override fun createTempDirectorySync(candidatePath: String): Boolean {
        if (mkdir(candidatePath, 0x1C0u) == 0) return true
        val err = posix_errno()
        if (err == EEXIST) return false
        throw posixError("mkdtemp", err, candidatePath)
    }

    override fun readdirWithFileTypesSync(path: String): List<KNodeFsDirent> {
        val dir = opendir(path) ?: throw posixError("scandir", posix_errno(), path)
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

    override fun unlinkSync(path: String) {
        if (unlink(path) != 0) {
            throw posixError("unlink", posix_errno(), path)
        }
    }

    override fun rmdirSync(path: String) {
        if (rmdir(path) != 0) {
            throw posixError("rmdir", posix_errno(), path)
        }
    }

    override fun renameSync(oldPath: String, newPath: String) {
        if (rename(oldPath, newPath) != 0) {
            throw posixError("rename", posix_errno(), oldPath, newPath)
        }
    }

    override fun copyFileSync(src: String, dest: String, exclusive: Boolean) {
        val inFd = open(src, O_RDONLY)
        if (inFd < 0) throw posixError("open", posix_errno(), src)
        try {
            val st = statFdSync(inFd)
            val flags = O_WRONLY or O_CREAT or (if (exclusive) O_EXCL else O_TRUNC)
            val outFd = open(dest, flags, st.mode and 0x1FF)
            if (outFd < 0) throw posixError("open", posix_errno(), dest)
            try {
                val buf = ByteArray(65536)
                while (true) {
                    val n = buf.usePinned { pin ->
                        read(inFd, pin.addressOf(0), buf.size.convert())
                    }.toInt()
                    if (n < 0) {
                        val err = posix_errno()
                        if (err == EINTR) continue
                        throw posixError("read", err, src)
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

    override fun symlinkSync(target: String, path: String, type: String?) {
        if (symlink(target, path) != 0) {
            throw posixError("symlink", posix_errno(), target, path)
        }
    }

    override fun readlinkSync(path: String): String {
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
                throw posixError("readlink", err, path)
            }
            if (n < cap) return buf.copyOf(n).decodeToString()
            cap *= 2
        }
        throw KNodeSystemException("ENAMETOOLONG", -63, "readlink", path = path)
    }

    override fun realpathSync(path: String): String = memScoped {
        val out = allocArray<ByteVar>(4096)
        val res = realpath(path, out) ?: throw posixError("realpath", posix_errno(), path)
        res.toKString()
    }

    override fun chmodSync(path: String, mode: Int) {
        if (chmod(path, mode.convert()) != 0) {
            throw posixError("chmod", posix_errno(), path)
        }
    }

    override fun chownSync(path: String, uid: Int, gid: Int) {
        if (chown(path, uid.convert(), gid.convert()) != 0) {
            throw posixError("chown", posix_errno(), path)
        }
    }

    override fun truncatePathSync(path: String, length: Long) {
        if (truncate(path, length.coerceAtLeast(0L)) != 0) {
            throw posixError("truncate", posix_errno(), path)
        }
    }

    override fun openSync(path: String, flags: FsOpenFlags, mode: Int): Int {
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
        if (fd < 0) throw posixError("open", posix_errno(), path)
        return fd
    }

    override fun closeSync(fd: Int) {
        if (close(fd) != 0) {
            throw posixError("close", posix_errno())
        }
    }

    override fun readSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int {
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
                throw posixError("read", err)
            }
            return n
        }
    }

    override fun writeSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int {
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
                throw posixError("write", err)
            }
            if (step == 0) break
            written += step
        }
        return written
    }

    override fun statFdSync(fd: Int): KNodeFsStats = memScoped {
        val st = alloc<stat>()
        if (fstat(fd, st.ptr) != 0) throw posixError("fstat", posix_errno())
        fromStat(st)
    }

    override fun truncateFdSync(fd: Int, length: Long) {
        if (ftruncate(fd, length.coerceAtLeast(0L)) != 0) {
            throw posixError("ftruncate", posix_errno())
        }
    }

    override fun syncFdSync(fd: Int, dataOnly: Boolean) {
        if (dataOnly && fcntl(fd, F_FULLFSYNC, 0) == 0) {
            return
        }
        if (fsync(fd) != 0) {
            throw posixError(if (dataOnly) "fdatasync" else "fsync", posix_errno())
        }
    }

    override fun startWatch(
        filename: String,
        options: KNodeFsWatchOptions,
        onEvent: (KNodeFsWatchEvent) -> Unit,
        onError: (Throwable) -> Unit
    ): FsWatchSession {
        val kq = kqueue()
        if (kq < 0) throw posixError("kqueue", posix_errno(), filename)
        val vnodeFd = open(filename, O_EVTONLY)
        if (vnodeFd < 0) {
            val err = posix_errno()
            close(kq)
            throw posixError("open", err, filename)
        }
        val stateLock = KNodePlatformLock()
        var closed = false
        val leafName = filename.substringAfterLast('/')

        memScoped {
            val changes = allocArray<kevent>(2)
            changes[0].ident = vnodeFd.convert()
            changes[0].filter = EVFILT_VNODE.convert()
            changes[0].flags = (EV_ADD or EV_ENABLE or EV_CLEAR).convert()
            changes[0].fflags = (NOTE_WRITE or NOTE_EXTEND or NOTE_ATTRIB or NOTE_RENAME or NOTE_DELETE).convert()
            changes[0].data = 0
            changes[0].udata = null

            changes[1].ident = 1u
            changes[1].filter = EVFILT_USER.convert()
            changes[1].flags = (EV_ADD or EV_ENABLE or EV_CLEAR).convert()
            changes[1].fflags = 0u
            changes[1].data = 0
            changes[1].udata = null

            if (kevent(kq, changes, 2, null, 0, null) < 0) {
                val err = posix_errno()
                close(vnodeFd)
                close(kq)
                throw posixError("kevent", err, filename)
            }
        }

        watchScope.launch {
            memScoped {
                val events = allocArray<kevent>(4)
                while (!stateLock.withLock { closed }) {
                    val count = kevent(kq, null, 0, events, 4, null)
                    if (count < 0) {
                        val err = posix_errno()
                        if (err == EINTR) continue
                        if (!stateLock.withLock { closed }) {
                            onError(posixError("kevent", err, filename))
                        }
                        break
                    }
                    for (i in 0 until count) {
                        val ev = events[i]
                        if (ev.filter.toInt() == EVFILT_USER) {
                            break
                        }
                        val fflags = ev.fflags.toInt()
                        val evType = if ((fflags and (NOTE_DELETE or NOTE_RENAME)) != 0) "rename" else "change"
                        onEvent(KNodeFsWatchEvent(eventType = evType, filename = leafName))
                    }
                    if (stateLock.withLock { closed }) break
                }
            }
            close(vnodeFd)
            close(kq)
        }

        return object : FsWatchSession {
            override fun close() {
                val doClose = stateLock.withLock {
                    if (closed) false else {
                        closed = true
                        true
                    }
                }
                if (doClose) {
                    memScoped {
                        val trigger = alloc<kevent>()
                        trigger.ident = 1u
                        trigger.filter = EVFILT_USER.convert()
                        trigger.flags = 0u
                        trigger.fflags = NOTE_TRIGGER.convert()
                        trigger.data = 0
                        trigger.udata = null
                        kevent(kq, trigger.ptr, 1, null, 0, null)
                    }
                }
            }
        }
    }

    override fun <T> submitAsync(work: () -> T): KNodePromise<T> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current(), work)

    override fun sleepMsSync(ms: Long) {
        if (ms > 0L) {
            usleep((ms * 1000L).toUInt())
        }
    }

    override fun joinPath(parent: String, child: String): String {
        if (parent.isEmpty()) return child
        if (child.isEmpty()) return parent
        return parent.trimEnd('/') + "/" + child.trimStart('/')
    }

    override fun parentDirectory(path: String): String? {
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
            nlink = st.st_nlink.toLong(),
            uid = st.st_uid.toInt(),
            gid = st.st_gid.toInt(),
            rdev = st.st_rdev.toLong(),
            size = st.st_size,
            blksize = st.st_blksize.toLong(),
            blocks = st.st_blocks,
            atimeMs = st.st_atimespec.tv_sec * 1000.0 + st.st_atimespec.tv_nsec / 1_000_000.0,
            mtimeMs = st.st_mtimespec.tv_sec * 1000.0 + st.st_mtimespec.tv_nsec / 1_000_000.0,
            ctimeMs = st.st_ctimespec.tv_sec * 1000.0 + st.st_ctimespec.tv_nsec / 1_000_000.0,
            birthtimeMs = AppleStatBirthtime.birthtimeMs(st)
        )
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
                    throw posixError("write", err, path)
                }
                if (n == 0) break
                off += n
            }
        }
    }

    private fun posixError(syscall: String, err: Int, path: String? = null, dest: String? = null): KNodeSystemException {
        val code = when (err) {
            1 -> "EPERM"
            2 -> "ENOENT"
            9 -> "EBADF"
            13 -> "EACCES"
            17 -> "EEXIST"
            20 -> "ENOTDIR"
            21 -> "EISDIR"
            22 -> "EINVAL"
            63 -> "ENAMETOOLONG"
            66 -> "ENOTEMPTY"
            else -> "POSIX_$err"
        }
        val msg = strerror(err)?.toKString() ?: "POSIX errno $err"
        return KNodeSystemException(
            code = code,
            errno = -err,
            syscall = syscall,
            path = path,
            dest = dest,
            message = "$code: $msg, $syscall${if (path != null) ", '$path'" else ""}"
        )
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
