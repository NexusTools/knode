package com.nexustools.knode.modules.fs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.jvm.KNodeJvmIoSupport
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.system.io.KNodeIoDispatcher
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AccessDeniedException
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.NoSuchFileException
import java.nio.file.NotDirectoryException
import java.nio.file.NotLinkException
import java.nio.file.OpenOption
import java.nio.file.Paths
import java.nio.file.StandardOpenOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

internal object JvmCommonFsSupport {
    private val nextFd = AtomicInteger(3)
    private val openChannels = ConcurrentHashMap<Int, FileChannel>()

    fun buildOpenOptions(flags: FsOpenFlags): Array<OpenOption> {
        val opts = mutableListOf<OpenOption>()
        if (flags.read) opts.add(StandardOpenOption.READ)
        if (flags.write || flags.append) opts.add(StandardOpenOption.WRITE)
        if (flags.create) {
            if (flags.exclusive) {
                opts.add(StandardOpenOption.CREATE_NEW)
            } else {
                opts.add(StandardOpenOption.CREATE)
            }
        }
        if (flags.truncate && !flags.exclusive) {
            opts.add(StandardOpenOption.TRUNCATE_EXISTING)
        }
        if (flags.append) {
            opts.add(StandardOpenOption.APPEND)
        }
        return opts.toTypedArray()
    }

    fun registerChannel(channel: FileChannel): Int {
        val fd = nextFd.getAndIncrement()
        openChannels[fd] = channel
        return fd
    }

    fun getChannel(fd: Int): FileChannel =
        openChannels[fd] ?: throw KNodeSystemException("EBADF", -9, "fs", message = "Bad file descriptor: $fd")

    fun closeFd(fd: Int) {
        val channel = openChannels.remove(fd)
            ?: throw KNodeSystemException("EBADF", -9, "close", message = "Bad file descriptor: $fd")
        try {
            channel.close()
        } catch (err: IOException) {
            throw mapIoException("close", err)
        }
    }

    fun readFd(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int {
        if (length == 0) return 0
        val channel = getChannel(fd)
        val nio = ByteBuffer.wrap(buffer.backing, buffer.byteOffset + offset, length).slice()
        return try {
            val n = if (position != null) channel.read(nio, position) else channel.read(nio)
            if (n < 0) 0 else n
        } catch (err: IOException) {
            throw mapIoException("read", err)
        }
    }

    fun writeFd(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int {
        if (length == 0) return 0
        val channel = getChannel(fd)
        val nio = ByteBuffer.wrap(buffer.backing, buffer.byteOffset + offset, length).slice()
        return try {
            var written = 0
            var pos = position
            while (nio.hasRemaining()) {
                val n = if (pos != null) {
                    val step = channel.write(nio, pos)
                    pos += step.toLong()
                    step
                } else {
                    channel.write(nio)
                }
                if (n <= 0) break
                written += n
            }
            written
        } catch (err: IOException) {
            throw mapIoException("write", err)
        }
    }

    fun truncateFd(fd: Int, length: Long) {
        val channel = getChannel(fd)
        try {
            val clamped = length.coerceAtLeast(0L)
            if (clamped < channel.size()) {
                channel.truncate(clamped)
            } else if (clamped > channel.size()) {
                val prev = channel.position()
                try {
                    channel.write(ByteBuffer.allocate(1), clamped - 1L)
                } finally {
                    channel.position(prev)
                }
            }
        } catch (err: IOException) {
            throw mapIoException("ftruncate", err)
        }
    }

    fun syncFd(fd: Int, dataOnly: Boolean) {
        val channel = getChannel(fd)
        try {
            channel.force(!dataOnly)
        } catch (err: IOException) {
            throw mapIoException(if (dataOnly) "fdatasync" else "fsync", err)
        }
    }

    fun <T> submitAsync(work: () -> T): KNodePromise<T> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current(), work)

    fun joinPath(parent: String, child: String): String {
        if (parent.isEmpty()) return child
        if (child.isEmpty()) return parent
        val cleanParent = parent.trimEnd('/', '\\')
        val cleanChild = child.trimStart('/', '\\')
        val sep = if (java.io.File.separatorChar == '\\' && ('\\' in parent || (parent.length >= 2 && parent[1] == ':'))) '\\' else java.io.File.separatorChar
        return "$cleanParent$sep$cleanChild"
    }

    fun parentDirectory(path: String): String? =
        java.io.File(path).parent

    fun toNioRead(buf: KNodeBuffer): ByteBuffer = KNodeJvmIoSupport.toNioByteBuffer(buf)

    fun openChannel(path: String, flags: FsOpenFlags): Int {
        val nioPath = Paths.get(path)
        val ch = try {
            FileChannel.open(nioPath, *buildOpenOptions(flags))
        } catch (err: IOException) {
            throw mapIoException("open", err, path)
        }
        return registerChannel(ch)
    }

    fun mapIoException(syscall: String, err: IOException, path: String? = null, dest: String? = null): KNodeSystemException {
        val (code, errno) = when (err) {
            is NoSuchFileException -> "ENOENT" to -2
            is AccessDeniedException -> "EACCES" to -13
            is FileAlreadyExistsException -> "EEXIST" to -17
            is NotDirectoryException -> "ENOTDIR" to -20
            is DirectoryNotEmptyException -> "ENOTEMPTY" to -39
            is NotLinkException -> "EINVAL" to -22
            else -> {
                val msg = err.message.orEmpty().lowercase()
                when {
                    "no such file" in msg || "cannot find the file" in msg || "cannot find the path" in msg -> "ENOENT" to -2
                    "already exists" in msg -> "EEXIST" to -17
                    "is a directory" in msg -> "EISDIR" to -21
                    "not a directory" in msg -> "ENOTDIR" to -20
                    "not empty" in msg -> "ENOTEMPTY" to -39
                    "permission denied" in msg || "access is denied" in msg -> "EACCES" to -13
                    else -> "EIO" to -5
                }
            }
        }
        return KNodeSystemException(
            code = code,
            errno = errno,
            syscall = syscall,
            path = path,
            dest = dest,
            message = err.message ?: "$syscall failed ($code)",
            cause = err
        )
    }
}
