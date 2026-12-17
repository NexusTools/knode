package com.nexustools.knode.modules.net

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.jvm.KNodeJvmIoSupport
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeSocketAddress
import java.io.EOFException
import java.io.FileNotFoundException
import java.io.IOException
import java.net.BindException
import java.net.ConnectException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.StandardSocketOptions
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.channels.AsynchronousCloseException
import java.nio.channels.ClosedByInterruptException
import java.nio.channels.ClosedChannelException
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel

internal object JvmCommonNetSupport {
    fun connectTcp(host: String, port: Int, options: KNodeNetConnectOptions): NetTransportConnection {
        val target = try {
            InetSocketAddress(InetAddress.getByName(host), port)
        } catch (err: IOException) {
            throw mapIoException("connect", err)
        }
        val channel = try {
            val ch = SocketChannel.open()
            try {
                ch.configureBlocking(true)
                val localHost = options.localAddress
                if (localHost != null || options.localPort != null) {
                    val bindAddr = InetSocketAddress(
                        localHost?.let { InetAddress.getByName(it) },
                        options.localPort ?: 0
                    )
                    ch.bind(bindAddr)
                }
                if (options.timeoutMs > 0L) {
                    val sock = ch.socket()
                    sock.connect(target, options.timeoutMs.toInt().coerceAtLeast(1))
                } else {
                    ch.connect(target)
                }
                ch
            } catch (err: Throwable) {
                try {
                    ch.close()
                } catch (closeErr: IOException) {
                    err.addSuppressed(closeErr)
                }
                throw err
            }
        } catch (err: IOException) {
            throw mapIoException("connect", err)
        }
        return JvmChannelConnection(channel)
    }

    fun listenTcp(options: KNodeNetListenOptions): NetTransportListener {
        val hostStr = options.host ?: "0.0.0.0"
        val bindAddr = try {
            InetSocketAddress(InetAddress.getByName(hostStr), options.port)
        } catch (err: IOException) {
            throw mapIoException("listen", err)
        }
        val server = try {
            val srv = ServerSocketChannel.open()
            try {
                srv.configureBlocking(true)
                srv.setOption(StandardSocketOptions.SO_REUSEADDR, !options.exclusive)
                srv.bind(bindAddr, options.backlog.coerceAtLeast(1))
                srv
            } catch (err: Throwable) {
                try {
                    srv.close()
                } catch (closeErr: IOException) {
                    err.addSuppressed(closeErr)
                }
                throw err
            }
        } catch (err: IOException) {
            throw mapIoException("listen", err)
        }
        return JvmServerChannelListener(server, boundIpcPath = null)
    }

    fun connectUnix(path: String): NetTransportConnection {
        val channel = try {
            val ch = KNodeJvmIoSupport.openUnixSocketChannel(path)
            try {
                ch.configureBlocking(true)
                ch
            } catch (err: Throwable) {
                try {
                    ch.close()
                } catch (closeErr: IOException) {
                    err.addSuppressed(closeErr)
                }
                throw err
            }
        } catch (err: IOException) {
            throw mapIoException("connect", err, path)
        }
        return JvmChannelConnection(channel)
    }

    fun listenUnix(path: String, backlog: Int): NetTransportListener {
        val server = KNodeJvmIoSupport.openUnixServerSocketChannel()
        server.configureBlocking(true)
        try {
            server.bind(KNodeJvmIoSupport.createUnixDomainSocketAddress(path), backlog.coerceAtLeast(1))
        } catch (err: IOException) {
            server.close()
            throw mapIoException("listen", err, path)
        }
        return JvmServerChannelListener(server, boundIpcPath = path)
    }

    fun formatIpFromBytes(raw: ByteArray): String =
        InetAddress.getByAddress(raw).hostAddress
            ?: throw KNodeException("Invalid IP bytes", code = "ERR_INVALID_IP")

    fun mapIoException(syscall: String, err: IOException, path: String? = null): KNodeSystemException {
        val code = when (err) {
            is BindException -> "EADDRINUSE"
            is ConnectException -> "ECONNREFUSED"
            is SocketTimeoutException -> "ETIMEDOUT"
            is UnknownHostException -> "ENOTFOUND"
            is FileNotFoundException -> "ENOENT"
            is EOFException -> "EOF"
            else -> when (err.javaClass.name) {
                "java.nio.file.NoSuchFileException" -> "ENOENT"
                "java.nio.file.AccessDeniedException" -> "EACCES"
                else -> {
                    val msg = err.message.orEmpty().lowercase()
                    when {
                        "reset" in msg -> "ECONNRESET"
                        "broken pipe" in msg -> "EPIPE"
                        "address already in use" in msg -> "EADDRINUSE"
                        "connection refused" in msg -> "ECONNREFUSED"
                        "no such file" in msg -> "ENOENT"
                        "permission denied" in msg || "access denied" in msg -> "EACCES"
                        else -> "EIO"
                    }
                }
            }
        }
        return KNodeSystemException(
            code = code,
            errno = -1,
            syscall = syscall,
            path = path,
            message = err.message ?: "$syscall failed ($code)",
            cause = err
        )
    }

    private class JvmChannelConnection(
        private val channel: SocketChannel
    ) : NetTransportConnection {
        override val localAddress: String?
            get() = try {
                (channel.localAddress as? InetSocketAddress)?.address?.hostAddress
            } catch (_: IOException) {
                null
            }

        override val localPort: Int?
            get() = try {
                (channel.localAddress as? InetSocketAddress)?.port
            } catch (_: IOException) {
                null
            }

        override val remoteAddress: String?
            get() = try {
                (channel.remoteAddress as? InetSocketAddress)?.address?.hostAddress
            } catch (_: IOException) {
                null
            }

        override val remotePort: Int?
            get() = try {
                (channel.remoteAddress as? InetSocketAddress)?.port
            } catch (_: IOException) {
                null
            }

        override val remoteFamily: String?
            get() = try {
                when ((channel.remoteAddress as? InetSocketAddress)?.address) {
                    is Inet6Address -> "IPv6"
                    is InetAddress -> "IPv4"
                    else -> null
                }
            } catch (_: IOException) {
                null
            }

        override fun readChunk(maxBytes: Int): ByteArray? {
            val buf = ByteBuffer.allocate(maxBytes.coerceAtLeast(1024))
            val n = try {
                channel.read(buf)
            } catch (_: AsynchronousCloseException) {
                return null
            } catch (_: ClosedByInterruptException) {
                return null
            } catch (_: ClosedChannelException) {
                return null
            } catch (err: IOException) {
                throw mapIoException("read", err)
            }
            if (n < 0) return null
            if (n == 0) return ByteArray(0)
            buf.flip()
            val out = ByteArray(buf.remaining())
            buf.get(out)
            return out
        }

        override fun writeBytes(data: ByteArray) {
            val buf = ByteBuffer.wrap(data)
            try {
                while (buf.hasRemaining()) {
                    channel.write(buf)
                }
            } catch (err: IOException) {
                throw mapIoException("write", err)
            }
        }

        override fun shutdownWrite() {
            try {
                if (channel.isOpen) {
                    channel.shutdownOutput()
                }
            } catch (_: ClosedChannelException) {
                return
            } catch (err: IOException) {
                throw mapIoException("shutdown", err)
            }
        }

        override fun close() {
            try {
                channel.close()
            } catch (err: IOException) {
                throw mapIoException("close", err)
            }
        }

        override fun setNoDelay(noDelay: Boolean) {
            try {
                if (channel.localAddress is InetSocketAddress) {
                    channel.setOption(StandardSocketOptions.TCP_NODELAY, noDelay)
                }
            } catch (err: IOException) {
                throw mapIoException("setsockopt", err)
            }
        }

        override fun setKeepAlive(enable: Boolean, initialDelayMs: Long) {
            try {
                if (channel.localAddress is InetSocketAddress) {
                    channel.setOption(StandardSocketOptions.SO_KEEPALIVE, enable)
                }
            } catch (err: IOException) {
                throw mapIoException("setsockopt", err)
            }
        }
    }

    private class JvmServerChannelListener(
        private val server: ServerSocketChannel,
        private val boundIpcPath: String?
    ) : NetTransportListener {
        override val boundAddress: KNodeSocketAddress by lazy {
            if (boundIpcPath != null) {
                KNodeSocketAddress(address = boundIpcPath, family = "UNIX", port = 0)
            } else {
                val addr = server.localAddress as? InetSocketAddress
                val ip = addr?.address
                val fam = if (ip is Inet6Address) "IPv6" else "IPv4"
                KNodeSocketAddress(
                    address = ip?.hostAddress ?: "0.0.0.0",
                    family = fam,
                    port = addr?.port ?: 0
                )
            }
        }

        override fun acceptNext(): NetTransportConnection? {
            val client = try {
                server.accept()
            } catch (_: AsynchronousCloseException) {
                return null
            } catch (_: ClosedByInterruptException) {
                return null
            } catch (_: ClosedChannelException) {
                return null
            } catch (err: IOException) {
                throw mapIoException("accept", err)
            } ?: return null
            client.configureBlocking(true)
            return JvmChannelConnection(client)
        }

        override fun close() {
            try {
                server.close()
            } catch (err: IOException) {
                throw mapIoException("close", err, boundIpcPath)
            }
        }
    }
}
