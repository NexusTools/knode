package com.nexustools.knode.jvm

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import java.io.IOException
import java.lang.reflect.InvocationTargetException
import java.net.BindException
import java.net.ConnectException
import java.net.ProtocolFamily
import java.net.SocketAddress
import java.net.StandardProtocolFamily
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import java.nio.channels.FileChannel
import java.nio.channels.Pipe
import java.nio.channels.ReadableByteChannel
import java.nio.channels.Selector
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.channels.WritableByteChannel
import java.nio.file.AccessDeniedException
import java.nio.file.NoSuchFileException

/**
 * Headless NIO channel/buffer helpers, JDK 16+ reflective `UnixDomainSocketAddress` support,
 * and JDK 22+ FFM lookup bridge safe across JVM 11+ and Android minSdk 24.
 */
object KNodeJvmIoSupport {
    fun toNioByteBuffer(buffer: KNodeBuffer): ByteBuffer =
        ByteBuffer.wrap(buffer.backing, buffer.byteOffset, buffer.length).slice()

    fun fromNioByteBuffer(nioBuffer: ByteBuffer): KNodeBuffer {
        val dup = nioBuffer.duplicate()
        val remaining = dup.remaining()
        if (remaining <= 0) return KNodeBuffer.EMPTY
        val bytes = ByteArray(remaining)
        dup.get(bytes)
        return KNodeBuffer.wrap(bytes)
    }

    fun readFully(channel: ReadableByteChannel, maxBytes: Int): KNodeBuffer {
        if (maxBytes <= 0) return KNodeBuffer.EMPTY
        val nio = ByteBuffer.allocate(maxBytes)
        while (nio.hasRemaining()) {
            val read = try {
                channel.read(nio)
            } catch (err: IOException) {
                throw KNodeSystemException("EIO", -5, "read", message = err.message ?: "Channel read failed", cause = err)
            }
            if (read < 0) break
        }
        nio.flip()
        return fromNioByteBuffer(nio)
    }

    fun writeFully(channel: WritableByteChannel, buffer: KNodeBuffer): Int {
        if (buffer.length == 0) return 0
        val nio = toNioByteBuffer(buffer)
        var written = 0
        while (nio.hasRemaining()) {
            val n = try {
                channel.write(nio)
            } catch (err: IOException) {
                throw KNodeSystemException("EIO", -5, "write", message = err.message ?: "Channel write failed", cause = err)
            }
            if (n <= 0) break
            written += n
        }
        return written
    }

    fun openSelector(): Selector = try {
        Selector.open()
    } catch (err: IOException) {
        throw KNodeSystemException("EIO", -5, "selector_open", message = err.message ?: "Selector.open failed", cause = err)
    }

    fun openPipe(): Pipe = try {
        Pipe.open()
    } catch (err: IOException) {
        throw KNodeSystemException("EIO", -5, "pipe", message = err.message ?: "Pipe.open failed", cause = err)
    }

    fun openDatagramChannel(family: ProtocolFamily? = null): DatagramChannel = try {
        if (family == null) DatagramChannel.open() else DatagramChannel.open(family)
    } catch (err: IOException) {
        throw KNodeSystemException("EIO", -5, "socket", message = err.message ?: "DatagramChannel.open failed", cause = err)
    }

    fun isUnixDomainSocketSupported(): Boolean {
        return try {
            Class.forName("java.net.UnixDomainSocketAddress")
            StandardProtocolFamily.valueOf("UNIX")
            true
        } catch (_: ClassNotFoundException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    fun createUnixDomainSocketAddress(path: String): SocketAddress {
        try {
            val addrClass = Class.forName("java.net.UnixDomainSocketAddress")
            val ofMethod = addrClass.getMethod("of", String::class.java)
            return ofMethod.invoke(null, path) as SocketAddress
        } catch (err: ClassNotFoundException) {
            throw KNodeUnsupportedCapabilityException(
                capability = "net.unixDomainSockets",
                message = "JDK 16+ java.net.UnixDomainSocketAddress is unavailable on this runtime",
                cause = err
            )
        } catch (err: InvocationTargetException) {
            throw KNodeSystemException(
                code = "EINVAL",
                errno = -22,
                syscall = "unixDomainSocketAddress",
                path = path,
                message = err.targetException?.message ?: "Invalid UNIX domain socket path '$path'",
                cause = err.targetException ?: err
            )
        } catch (err: ReflectiveOperationException) {
            throw KNodeUnsupportedCapabilityException(
                capability = "net.unixDomainSockets",
                message = "Failed to resolve java.net.UnixDomainSocketAddress",
                cause = err
            )
        }
    }

    fun openUnixSocketChannel(path: String? = null): SocketChannel {
        val family = resolveUnixProtocolFamily()
        return try {
            val openMethod = SocketChannel::class.java.getMethod("open", ProtocolFamily::class.java)
            val channel = openMethod.invoke(null, family) as SocketChannel
            if (path != null) {
                try {
                    channel.connect(createUnixDomainSocketAddress(path))
                } catch (err: Throwable) {
                    try {
                        channel.close()
                    } catch (closeErr: IOException) {
                        err.addSuppressed(closeErr)
                    }
                    throw err
                }
            }
            channel
        } catch (err: NoSuchMethodException) {
            throw KNodeUnsupportedCapabilityException(
                capability = "net.unixDomainSockets",
                message = "SocketChannel.open(ProtocolFamily) requires JDK 16+",
                cause = err
            )
        } catch (err: InvocationTargetException) {
            throw mapUnixSocketError(
                err.targetException ?: err,
                syscall = "connect",
                path = path,
                fallbackMessage = "Failed to open/connect UNIX SocketChannel"
            )
        } catch (err: IOException) {
            throw mapUnixSocketError(
                err,
                syscall = "connect",
                path = path,
                fallbackMessage = "Failed to open/connect UNIX SocketChannel"
            )
        }
    }

    fun openUnixServerSocketChannel(bindPath: String? = null): ServerSocketChannel {
        val family = resolveUnixProtocolFamily()
        return try {
            val openMethod = ServerSocketChannel::class.java.getMethod("open", ProtocolFamily::class.java)
            val server = openMethod.invoke(null, family) as ServerSocketChannel
            if (bindPath != null) {
                try {
                    server.bind(createUnixDomainSocketAddress(bindPath))
                } catch (err: Throwable) {
                    try {
                        server.close()
                    } catch (closeErr: IOException) {
                        err.addSuppressed(closeErr)
                    }
                    throw err
                }
            }
            server
        } catch (err: NoSuchMethodException) {
            throw KNodeUnsupportedCapabilityException(
                capability = "net.unixDomainSockets",
                message = "ServerSocketChannel.open(ProtocolFamily) requires JDK 16+",
                cause = err
            )
        } catch (err: InvocationTargetException) {
            throw mapUnixSocketError(
                err.targetException ?: err,
                syscall = "bind",
                path = bindPath,
                fallbackMessage = "Failed to bind UNIX ServerSocketChannel"
            )
        } catch (err: IOException) {
            throw mapUnixSocketError(
                err,
                syscall = "bind",
                path = bindPath,
                fallbackMessage = "Failed to bind UNIX ServerSocketChannel"
            )
        }
    }

    fun isFfmSupported(): Boolean = KNodeJvmFfmLookup.isSupported()

    fun openFfmLookup(): KNodeJvmFfmLookup = KNodeJvmFfmLookup.open()

    fun transferAll(source: FileChannel, destination: WritableByteChannel): Long {
        var transferred = 0L
        return try {
            val size = source.size()
            while (transferred < size) {
                val step = source.transferTo(transferred, size - transferred, destination)
                if (step <= 0L) break
                transferred += step
            }
            transferred
        } catch (err: IOException) {
            throw KNodeSystemException("EIO", -5, "transferTo", message = err.message ?: "FileChannel.transferTo failed", cause = err)
        }
    }

    private fun mapUnixSocketError(
        cause: Throwable,
        syscall: String,
        path: String?,
        fallbackMessage: String
    ): RuntimeException {
        if (cause is UnsupportedOperationException) {
            return KNodeUnsupportedCapabilityException(
                capability = "net.unixDomainSockets",
                message = cause.message ?: fallbackMessage,
                cause = cause
            )
        }
        val (code, errno) = when (cause) {
            is NoSuchFileException -> "ENOENT" to -2
            is AccessDeniedException -> "EACCES" to -13
            is BindException -> "EADDRINUSE" to -98
            is ConnectException -> "ECONNREFUSED" to -111
            else -> "EIO" to -5
        }
        return KNodeSystemException(
            code = code,
            errno = errno,
            syscall = syscall,
            path = path,
            message = cause.message ?: fallbackMessage,
            cause = cause
        )
    }

    private fun resolveUnixProtocolFamily(): ProtocolFamily {
        return try {
            StandardProtocolFamily.valueOf("UNIX")
        } catch (err: IllegalArgumentException) {
            throw KNodeUnsupportedCapabilityException(
                capability = "net.unixDomainSockets",
                message = "StandardProtocolFamily.UNIX requires JDK 16+",
                cause = err
            )
        }
    }
}
