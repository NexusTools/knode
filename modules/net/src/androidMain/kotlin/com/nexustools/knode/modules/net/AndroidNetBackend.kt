package com.nexustools.knode.modules.net

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jvm.KNodeJvmIoSupport
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeSocketAddress
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

internal class AndroidNetBackend : NetPlatformBackend {
    override fun connectTcp(host: String, port: Int, options: KNodeNetConnectOptions): NetTransportConnection =
        JvmCommonNetSupport.connectTcp(host, port, options)

    override fun connectIpc(path: String): NetTransportConnection {
        if (KNodeJvmIoSupport.isUnixDomainSocketSupported()) {
            return JvmCommonNetSupport.connectUnix(path)
        }
        val sock = LocalSocket(LocalSocket.SOCKET_STREAM)
        try {
            val ns = if (path.startsWith('/')) {
                LocalSocketAddress.Namespace.FILESYSTEM
            } else {
                LocalSocketAddress.Namespace.ABSTRACT
            }
            sock.connect(LocalSocketAddress(path, ns))
        } catch (err: IOException) {
            try {
                sock.close()
            } catch (_: IOException) {
                // Close cleanup after failed connect
            }
            throw JvmCommonNetSupport.mapIoException("connect", err, path)
        }
        return AndroidLocalConnection(sock)
    }

    override fun listenTcp(options: KNodeNetListenOptions): NetTransportListener =
        JvmCommonNetSupport.listenTcp(options)

    override fun listenIpc(path: String, backlog: Int): NetTransportListener {
        if (KNodeJvmIoSupport.isUnixDomainSocketSupported()) {
            return JvmCommonNetSupport.listenUnix(path, backlog)
        }
        if (path.startsWith('/')) {
            throw KNodeUnsupportedCapabilityException(
                capability = "net.ipc.filesystem",
                message = "Filesystem UNIX domain server sockets require JDK 16+ / API 33+"
            )
        }
        val server = try {
            LocalServerSocket(path)
        } catch (err: IOException) {
            throw JvmCommonNetSupport.mapIoException("listen", err, path)
        }
        return AndroidLocalListener(server, path)
    }

    override fun formatIpFromBytes(raw: ByteArray, ipv6: Boolean): String =
        JvmCommonNetSupport.formatIpFromBytes(raw)

    private class AndroidLocalConnection(
        private val sock: LocalSocket
    ) : NetTransportConnection {
        private val input = sock.inputStream
        private val output = sock.outputStream

        override val localAddress: String? get() = null
        override val localPort: Int? get() = null
        override val remoteAddress: String? get() = null
        override val remotePort: Int? get() = null
        override val remoteFamily: String? get() = "UNIX"

        override fun readChunk(maxBytes: Int): ByteArray? {
            val buf = ByteArray(maxBytes.coerceAtLeast(1024))
            val n = try {
                input.read(buf)
            } catch (err: IOException) {
                if (!sock.isConnected) return null
                throw JvmCommonNetSupport.mapIoException("read", err)
            }
            if (n < 0) return null
            return buf.copyOf(n)
        }

        override fun writeBytes(data: ByteArray) {
            try {
                output.write(data)
                output.flush()
            } catch (err: IOException) {
                throw JvmCommonNetSupport.mapIoException("write", err)
            }
        }

        override fun shutdownWrite() {
            try {
                sock.shutdownOutput()
            } catch (err: IOException) {
                throw JvmCommonNetSupport.mapIoException("shutdown", err)
            }
        }

        override fun close() {
            try {
                sock.close()
            } catch (err: IOException) {
                throw JvmCommonNetSupport.mapIoException("close", err)
            }
        }

        override fun setNoDelay(noDelay: Boolean) {}

        override fun setKeepAlive(enable: Boolean, initialDelayMs: Long) {}
    }

    private class AndroidLocalListener(
        private val server: LocalServerSocket,
        private val path: String
    ) : NetTransportListener {
        private val closed = AtomicBoolean(false)

        override val boundAddress: KNodeSocketAddress =
            KNodeSocketAddress(address = path, family = "UNIX", port = 0)

        override fun acceptNext(): NetTransportConnection? {
            if (closed.get()) return null
            val client = try {
                server.accept()
            } catch (err: IOException) {
                if (closed.get()) return null
                throw JvmCommonNetSupport.mapIoException("accept", err, path)
            }
            return AndroidLocalConnection(client)
        }

        override fun close() {
            if (closed.compareAndSet(false, true)) {
                try {
                    server.close()
                } catch (err: IOException) {
                    throw JvmCommonNetSupport.mapIoException("close", err, path)
                }
            }
        }
    }
}
