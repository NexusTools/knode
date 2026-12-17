package com.nexustools.knode.modules.dgram

import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.model.KNodeDgramOptions
import com.nexustools.knode.model.KNodeDgramRemoteInfo
import com.nexustools.knode.model.KNodeDgramSocketType
import com.nexustools.knode.model.KNodeSocketAddress
import java.io.IOException
import java.net.DatagramPacket
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketException

internal actual object PlatformDgram {
    actual fun openSocket(type: KNodeDgramSocketType, options: KNodeDgramOptions): DgramSocketHandle =
        JvmDgramSocketHandle(type, options)

    private class JvmDgramSocketHandle(
        private val type: KNodeDgramSocketType,
        private val options: KNodeDgramOptions
    ) : DgramSocketHandle {
        private val socket: MulticastSocket = try {
            MulticastSocket(null).also { s ->
                s.reuseAddress = options.reuseAddr
                options.recvBufferSize?.let { if (it > 0) s.receiveBufferSize = it }
                options.sendBufferSize?.let { if (it > 0) s.sendBufferSize = it }
            }
        } catch (err: IOException) {
            throw mapError("socket", err)
        }

        @Volatile
        private var closed = false

        override val boundAddress: KNodeSocketAddress
            get() {
                val local = socket.localSocketAddress as? InetSocketAddress
                    ?: InetSocketAddress(if (type == KNodeDgramSocketType.UDP6) "::" else "0.0.0.0", socket.localPort.coerceAtLeast(0))
                val ip = local.address
                val fam = if (ip is Inet6Address || type == KNodeDgramSocketType.UDP6) "IPv6" else "IPv4"
                return KNodeSocketAddress(
                    address = ip?.hostAddress ?: if (type == KNodeDgramSocketType.UDP6) "::" else "0.0.0.0",
                    family = fam,
                    port = local.port
                )
            }

        private fun resolveAddress(host: String): InetAddress {
            if ('%' !in host) {
                DgramIpParser.parseIpv4(host)?.let { return InetAddress.getByAddress(it) }
                DgramIpParser.parseIpv6(host)?.let { return InetAddress.getByAddress(it) }
            }
            return InetAddress.getByName(host)
        }

        override fun bind(port: Int, address: String?) {
            try {
                val addr = address?.let { resolveAddress(it) }
                    ?: resolveAddress(if (type == KNodeDgramSocketType.UDP6) "::" else "0.0.0.0")
                socket.bind(InetSocketAddress(addr, port))
            } catch (err: IOException) {
                throw mapError("bind", err)
            }
        }

        override fun send(data: ByteArray, port: Int, address: String): Int {
            try {
                val target = resolveAddress(address)
                val packet = DatagramPacket(data, data.size, target, port)
                socket.send(packet)
                return data.size
            } catch (err: IOException) {
                throw mapError("send", err)
            }
        }

        override fun recvLoop(
            onPacket: (ByteArray, KNodeDgramRemoteInfo) -> Unit,
            onError: (Throwable) -> Unit
        ) {
            val buf = ByteArray(65536)
            while (!closed && !socket.isClosed) {
                val packet = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(packet)
                } catch (err: SocketException) {
                    if (closed || socket.isClosed) break
                    onError(mapError("recvmsg", err))
                    break
                } catch (err: IOException) {
                    if (closed || socket.isClosed) break
                    onError(mapError("recvmsg", err))
                    break
                }
                val sender = packet.address
                val fam = if (sender is Inet6Address) "IPv6" else "IPv4"
                val rinfo = KNodeDgramRemoteInfo(
                    address = sender?.hostAddress ?: "0.0.0.0",
                    family = fam,
                    port = packet.port,
                    size = packet.length
                )
                val slice = buf.copyOfRange(packet.offset, packet.offset + packet.length)
                onPacket(slice, rinfo)
            }
        }

        override fun setBroadcast(flag: Boolean) {
            try {
                socket.broadcast = flag
            } catch (err: SocketException) {
                throw mapError("setsockopt", err)
            }
        }

        override fun setTTL(ttl: Int) {
            try {
                socket.timeToLive = ttl.coerceIn(1, 255)
            } catch (err: IOException) {
                throw mapError("setsockopt", err)
            }
        }

        override fun setMulticastTTL(ttl: Int) {
            try {
                socket.timeToLive = ttl.coerceIn(0, 255)
            } catch (err: IOException) {
                throw mapError("setsockopt", err)
            }
        }

        @Suppress("DEPRECATION")
        override fun setMulticastLoopback(flag: Boolean) {
            try {
                // Legacy MulticastSocket.loopbackMode is true when loopback is DISABLED.
                socket.loopbackMode = !flag
            } catch (err: SocketException) {
                throw mapError("setsockopt", err)
            }
        }

        @Suppress("DEPRECATION")
        override fun addMembership(multicastAddress: String, multicastInterface: String?) {
            try {
                val group = resolveAddress(multicastAddress)
                if (multicastInterface != null) {
                    val netIf = NetworkInterface.getByInetAddress(resolveAddress(multicastInterface))
                    if (netIf != null) {
                        socket.joinGroup(InetSocketAddress(group, 0), netIf)
                        return
                    }
                }
                socket.joinGroup(group)
            } catch (err: IOException) {
                throw mapError("setsockopt", err)
            }
        }

        @Suppress("DEPRECATION")
        override fun dropMembership(multicastAddress: String, multicastInterface: String?) {
            try {
                val group = resolveAddress(multicastAddress)
                if (multicastInterface != null) {
                    val netIf = NetworkInterface.getByInetAddress(resolveAddress(multicastInterface))
                    if (netIf != null) {
                        socket.leaveGroup(InetSocketAddress(group, 0), netIf)
                        return
                    }
                }
                socket.leaveGroup(group)
            } catch (err: IOException) {
                throw mapError("setsockopt", err)
            }
        }

        override fun close() {
            closed = true
            socket.close()
        }

        private fun mapError(syscall: String, err: IOException): KNodeSystemException {
            val msg = err.message.orEmpty().lowercase()
            val code = when {
                "address already in use" in msg -> "EADDRINUSE"
                "permission" in msg -> "EACCES"
                else -> "EIO"
            }
            return KNodeSystemException(code, -1, syscall, message = err.message ?: "$syscall failed", cause = err)
        }
    }
}
