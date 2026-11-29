@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.dgram

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.model.KNodeDgramOptions
import com.nexustools.knode.model.KNodeDgramRemoteInfo
import com.nexustools.knode.model.KNodeDgramSocketType
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.posix.AF_INET
import platform.posix.AF_INET6
import platform.posix.AI_PASSIVE
import platform.posix.EINTR
import platform.posix.IPPROTO_IP
import platform.posix.IPPROTO_IPV6
import platform.posix.IPPROTO_UDP
import platform.posix.IPV6_JOIN_GROUP
import platform.posix.IPV6_LEAVE_GROUP
import platform.posix.IPV6_MULTICAST_HOPS
import platform.posix.IPV6_MULTICAST_LOOP
import platform.posix.IPV6_UNICAST_HOPS
import platform.posix.IPV6_V6ONLY
import platform.posix.IP_ADD_MEMBERSHIP
import platform.posix.IP_DROP_MEMBERSHIP
import platform.posix.IP_MULTICAST_LOOP
import platform.posix.IP_MULTICAST_TTL
import platform.posix.IP_TTL
import platform.posix.NI_NUMERICHOST
import platform.posix.NI_NUMERICSERV
import platform.posix.POLLIN
import platform.posix.SOCK_DGRAM
import platform.posix.SOL_SOCKET
import platform.posix.SO_BROADCAST
import platform.posix.SO_RCVBUF
import platform.posix.SO_REUSEADDR
import platform.posix.SO_SNDBUF
import platform.posix.addrinfo
import platform.posix.bind
import platform.posix.close
import platform.posix.freeaddrinfo
import platform.posix.getaddrinfo
import platform.posix.getnameinfo
import platform.posix.getsockname
import platform.posix.pipe
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.posix_errno
import platform.posix.recvfrom
import platform.posix.sendto
import platform.posix.setsockopt
import platform.posix.sockaddr_storage
import platform.posix.socket
import platform.posix.socklen_tVar
import platform.posix.strerror
import platform.posix.write

internal class AppleDgramBackend : DgramPlatformBackend {
    override fun openSocket(type: KNodeDgramSocketType, options: KNodeDgramOptions): DgramSocketHandle =
        AppleDgramSocketHandle(type, options)

    private class AppleDgramSocketHandle(
        private val type: KNodeDgramSocketType,
        private val options: KNodeDgramOptions
    ) : DgramSocketHandle {
        private val closeLock = KNodePlatformLock()
        private var closed = false
        private val af = if (type == KNodeDgramSocketType.UDP6) AF_INET6 else AF_INET
        private val wakeReadFd: Int
        private val wakeWriteFd: Int
        private val fd: Int = socket(af, SOCK_DGRAM, IPPROTO_UDP).also { s ->
            if (s < 0) throw posixError("socket", posix_errno())
            memScoped {
                if (options.reuseAddr) {
                    val v = alloc<IntVar>()
                    v.value = 1
                    setsockopt(s, SOL_SOCKET, SO_REUSEADDR, v.ptr, 4u)
                }
                if (af == AF_INET6 && options.ipv6Only) {
                    val v6 = alloc<IntVar>()
                    v6.value = 1
                    setsockopt(s, IPPROTO_IPV6, IPV6_V6ONLY, v6.ptr, 4u)
                }
                options.recvBufferSize?.let { sz ->
                    if (sz > 0) {
                        val v = alloc<IntVar>()
                        v.value = sz
                        setsockopt(s, SOL_SOCKET, SO_RCVBUF, v.ptr, 4u)
                    }
                }
                options.sendBufferSize?.let { sz ->
                    if (sz > 0) {
                        val v = alloc<IntVar>()
                        v.value = sz
                        setsockopt(s, SOL_SOCKET, SO_SNDBUF, v.ptr, 4u)
                    }
                }
            }
        }

        init {
            val pair = memScoped {
                val fds = allocArray<IntVar>(2)
                if (pipe(fds) != 0) {
                    close(fd)
                    throw posixError("pipe", posix_errno())
                }
                fds[0] to fds[1]
            }
            wakeReadFd = pair.first
            wakeWriteFd = pair.second
        }

        override val boundAddress: KNodeSocketAddress
            get() = memScoped {
                val storage = alloc<sockaddr_storage>()
                val lenVar = alloc<socklen_tVar>()
                lenVar.value = sizeOf<sockaddr_storage>().convert()
                if (getsockname(fd, storage.ptr.reinterpret(), lenVar.ptr) != 0) {
                    throw posixError("getsockname", posix_errno())
                }
                val hostBuf = allocArray<ByteVar>(128)
                val servBuf = allocArray<ByteVar>(16)
                val rc = getnameinfo(storage.ptr.reinterpret(), lenVar.value, hostBuf, 128u, servBuf, 16u, NI_NUMERICHOST or NI_NUMERICSERV)
                if (rc != 0) throw KNodeException("getnameinfo failed", code = "EINVAL")
                KNodeSocketAddress(
                    address = hostBuf.toKString(),
                    family = if (storage.ss_family.toInt() == AF_INET6) "IPv6" else "IPv4",
                    port = servBuf.toKString().toIntOrNull() ?: 0
                )
            }

        override fun bind(port: Int, address: String?) {
            memScoped {
                val bindHost = address ?: if (af == AF_INET6) "::" else "0.0.0.0"
                val hints = alloc<addrinfo>()
                hints.ai_family = af
                hints.ai_socktype = SOCK_DGRAM
                hints.ai_protocol = IPPROTO_UDP
                hints.ai_flags = AI_PASSIVE
                val resVar = alloc<CPointerVar<addrinfo>>()
                val rc = getaddrinfo(bindHost, port.toString(), hints.ptr, resVar.ptr)
                if (rc != 0) throw KNodeException("Invalid bind address $bindHost", code = "EINVAL")
                val head = resVar.value ?: throw KNodeException("Invalid bind address $bindHost", code = "EINVAL")
                try {
                    val info = head.pointed
                    if (bind(fd, info.ai_addr, info.ai_addrlen) != 0) {
                        throw posixError("bind", posix_errno())
                    }
                } finally {
                    freeaddrinfo(head)
                }
            }
        }

        override fun send(data: ByteArray, port: Int, address: String): Int = memScoped {
            val hints = alloc<addrinfo>()
            hints.ai_family = af
            hints.ai_socktype = SOCK_DGRAM
            hints.ai_protocol = IPPROTO_UDP
            val resVar = alloc<CPointerVar<addrinfo>>()
            val rc = getaddrinfo(address, port.toString(), hints.ptr, resVar.ptr)
            if (rc != 0) throw KNodeException("Unable to resolve $address:$port", code = "ENOTFOUND")
            val head = resVar.value ?: throw KNodeException("Unable to resolve $address:$port", code = "ENOTFOUND")
            try {
                val info = head.pointed
                val sent = data.usePinned { pin ->
                    val ptr = if (data.isEmpty()) allocArray<ByteVar>(1) else pin.addressOf(0)
                    sendto(fd, ptr, data.size.convert(), 0, info.ai_addr, info.ai_addrlen).toInt()
                }
                if (sent < 0) throw posixError("sendto", posix_errno())
                sent
            } finally {
                freeaddrinfo(head)
            }
        }

        override fun recvLoop(
            onPacket: (ByteArray, KNodeDgramRemoteInfo) -> Unit,
            onError: (Throwable) -> Unit
        ) {
            val buf = ByteArray(65536)
            memScoped {
                val pfds = allocArray<pollfd>(2)
                val storage = alloc<sockaddr_storage>()
                val lenVar = alloc<socklen_tVar>()
                val hostBuf = allocArray<ByteVar>(128)
                val servBuf = allocArray<ByteVar>(16)
                while (!closeLock.withLock { closed }) {
                    pfds[0].fd = fd
                    pfds[0].events = POLLIN.convert()
                    pfds[0].revents = 0
                    pfds[1].fd = wakeReadFd
                    pfds[1].events = POLLIN.convert()
                    pfds[1].revents = 0
                    val prc = poll(pfds, 2u, -1)
                    if (prc < 0) {
                        val err = posix_errno()
                        if (err == EINTR) continue
                        onError(posixError("poll", err))
                        break
                    }
                    if (closeLock.withLock { closed } || pfds[1].revents.toInt() != 0) break
                    lenVar.value = sizeOf<sockaddr_storage>().convert()
                    val n = buf.usePinned { pin ->
                        recvfrom(fd, pin.addressOf(0), buf.size.convert(), 0, storage.ptr.reinterpret(), lenVar.ptr)
                    }.toInt()
                    if (n < 0) {
                        val err = posix_errno()
                        if (err == EINTR) continue
                        if (closeLock.withLock { closed }) break
                        onError(posixError("recvfrom", err))
                        break
                    }
                    val rc = getnameinfo(storage.ptr.reinterpret(), lenVar.value, hostBuf, 128u, servBuf, 16u, NI_NUMERICHOST or NI_NUMERICSERV)
                    val addrStr = if (rc == 0) hostBuf.toKString() else "0.0.0.0"
                    val portNum = if (rc == 0) servBuf.toKString().toIntOrNull() ?: 0 else 0
                    val fam = if (storage.ss_family.toInt() == AF_INET6) "IPv6" else "IPv4"
                    onPacket(buf.copyOf(n), KNodeDgramRemoteInfo(addrStr, fam, portNum, n))
                }
            }
        }

        override fun setBroadcast(flag: Boolean) {
            setIntOpt(SOL_SOCKET, SO_BROADCAST, if (flag) 1 else 0)
        }

        override fun setTTL(ttl: Int) {
            val v = ttl.coerceIn(1, 255)
            if (af == AF_INET6) setIntOpt(IPPROTO_IPV6, IPV6_UNICAST_HOPS, v) else setIntOpt(IPPROTO_IP, IP_TTL, v)
        }

        override fun setMulticastTTL(ttl: Int) {
            val v = ttl.coerceIn(0, 255)
            if (af == AF_INET6) setIntOpt(IPPROTO_IPV6, IPV6_MULTICAST_HOPS, v) else setIntOpt(IPPROTO_IP, IP_MULTICAST_TTL, v)
        }

        override fun setMulticastLoopback(flag: Boolean) {
            val v = if (flag) 1 else 0
            if (af == AF_INET6) setIntOpt(IPPROTO_IPV6, IPV6_MULTICAST_LOOP, v) else setIntOpt(IPPROTO_IP, IP_MULTICAST_LOOP, v)
        }

        override fun addMembership(multicastAddress: String, multicastInterface: String?) {
            updateMembership(multicastAddress, multicastInterface, add = true)
        }

        override fun dropMembership(multicastAddress: String, multicastInterface: String?) {
            updateMembership(multicastAddress, multicastInterface, add = false)
        }

        override fun close() {
            val doClose = closeLock.withLock {
                if (closed) false else {
                    closed = true
                    true
                }
            }
            if (doClose) {
                memScoped {
                    val b = alloc<ByteVar>()
                    b.value = 1
                    write(wakeWriteFd, b.ptr, 1u)
                }
                close(fd)
                close(wakeReadFd)
                close(wakeWriteFd)
            }
        }

        private fun setIntOpt(level: Int, opt: Int, value: Int) = memScoped {
            val v = alloc<IntVar>()
            v.value = value
            if (setsockopt(fd, level, opt, v.ptr, 4u) != 0) {
                throw posixError("setsockopt", posix_errno())
            }
        }

        private fun updateMembership(multicastAddress: String, multicastInterface: String?, add: Boolean) = memScoped {
            if (af == AF_INET6) {
                val mcastBytes = DgramIpParser.parseIpv6(multicastAddress)
                    ?: throw KNodeException("Invalid IPv6 multicast address: $multicastAddress", code = "EINVAL")
                val mreq = ByteArray(20)
                mcastBytes.copyInto(mreq, 0)
                mreq.usePinned { pin ->
                    val opt = if (add) IPV6_JOIN_GROUP else IPV6_LEAVE_GROUP
                    if (setsockopt(fd, IPPROTO_IPV6, opt, pin.addressOf(0), 20u) != 0) {
                        throw posixError("setsockopt", posix_errno())
                    }
                }
            } else {
                val mcastBytes = DgramIpParser.parseIpv4(multicastAddress)
                    ?: throw KNodeException("Invalid IPv4 multicast address: $multicastAddress", code = "EINVAL")
                val mreq = ByteArray(8)
                mcastBytes.copyInto(mreq, 0)
                if (multicastInterface != null) {
                    val ifaceBytes = DgramIpParser.parseIpv4(multicastInterface)
                        ?: throw KNodeException("Invalid IPv4 interface address: $multicastInterface", code = "EINVAL")
                    ifaceBytes.copyInto(mreq, 4)
                }
                mreq.usePinned { pin ->
                    val opt = if (add) IP_ADD_MEMBERSHIP else IP_DROP_MEMBERSHIP
                    if (setsockopt(fd, IPPROTO_IP, opt, pin.addressOf(0), 8u) != 0) {
                        throw posixError("setsockopt", posix_errno())
                    }
                }
            }
        }

        private fun posixError(syscall: String, err: Int): KNodeSystemException {
            val msg = strerror(err)?.toKString() ?: "POSIX errno $err"
            val code = when (err) {
                13 -> "EACCES"
                48 -> "EADDRINUSE"
                49 -> "EADDRNOTAVAIL"
                else -> "POSIX_$err"
            }
            return KNodeSystemException(code, -err, syscall, message = "$code: $msg, $syscall")
        }
    }
}
