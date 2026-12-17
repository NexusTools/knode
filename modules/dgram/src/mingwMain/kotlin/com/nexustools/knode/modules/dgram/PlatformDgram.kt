@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.dgram

import com.nexustools.knode.desktop.windows.Win32ErrorTranslator
import com.nexustools.knode.exception.KNodeException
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
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.posix.AF_INET6
import platform.posix.INVALID_SOCKET
import platform.posix.SOCKET
import platform.posix.WSADATA
import platform.posix.sockaddr
import platform.posix.sockaddr_storage
import platform.windows.ADDRINFOA
import platform.windows.AF_INET
import platform.windows.AI_NUMERICHOST
import platform.windows.AI_PASSIVE
import platform.windows.IPPROTO_IP
import platform.windows.IPPROTO_UDP
import platform.windows.NI_NUMERICHOST
import platform.windows.NI_NUMERICSERV
import platform.windows.SOCK_DGRAM
import platform.windows.SOL_SOCKET
import platform.windows.SO_BROADCAST
import platform.windows.SO_RCVBUF
import platform.windows.SO_REUSEADDR
import platform.windows.SO_SNDBUF
import platform.windows.WSAGetLastError
import platform.windows.WSAStartup
import platform.windows.bind
import platform.windows.closesocket
import platform.windows.freeaddrinfo
import platform.windows.getaddrinfo
import platform.windows.getnameinfo
import platform.windows.getsockname
import platform.windows.inet_pton
import platform.windows.recvfrom
import platform.windows.sendto
import platform.windows.setsockopt
import platform.windows.socket

internal actual object PlatformDgram {
    actual fun openSocket(type: KNodeDgramSocketType, options: KNodeDgramOptions): DgramSocketHandle {
        ensureWsaInitialized()
        return Win32DgramSocketHandle(type, options)
    }

    private class Win32DgramSocketHandle(
        private val type: KNodeDgramSocketType,
        private val options: KNodeDgramOptions
    ) : DgramSocketHandle {
        private val closeLock = KNodePlatformLock()
        private var closed = false
        private val af = if (type == KNodeDgramSocketType.UDP6) AF_INET6 else AF_INET
        private val sock: SOCKET = socket(af, SOCK_DGRAM, IPPROTO_UDP).also { s ->
            if (s == INVALID_SOCKET) {
                throw Win32ErrorTranslator.toSystemException("socket", WSAGetLastError().toUInt())
            }
            memScoped {
                if (options.reuseAddr) {
                    val v = alloc<IntVar>()
                    v.value = 1
                    setsockopt(s, SOL_SOCKET, SO_REUSEADDR, v.ptr.reinterpret(), 4)
                }
                if (af == AF_INET6 && options.ipv6Only) {
                    val v6 = alloc<IntVar>()
                    v6.value = 1
                    setsockopt(s, WIN32_IPPROTO_IPV6, WIN32_IPV6_V6ONLY, v6.ptr.reinterpret(), 4)
                }
                options.recvBufferSize?.let { sz ->
                    if (sz > 0) {
                        val v = alloc<IntVar>()
                        v.value = sz
                        setsockopt(s, SOL_SOCKET, SO_RCVBUF, v.ptr.reinterpret(), 4)
                    }
                }
                options.sendBufferSize?.let { sz ->
                    if (sz > 0) {
                        val v = alloc<IntVar>()
                        v.value = sz
                        setsockopt(s, SOL_SOCKET, SO_SNDBUF, v.ptr.reinterpret(), 4)
                    }
                }
            }
        }

        override val boundAddress: KNodeSocketAddress
            get() = memScoped {
                val storage = alloc<sockaddr_storage>()
                val lenVar = alloc<IntVar>()
                lenVar.value = sizeOf<sockaddr_storage>().toInt()
                if (getsockname(sock, storage.ptr.reinterpret(), lenVar.ptr) != 0) {
                    throw Win32ErrorTranslator.toSystemException("getsockname", WSAGetLastError().toUInt())
                }
                val hostBuf = allocArray<ByteVar>(128)
                val servBuf = allocArray<ByteVar>(16)
                val rc = getnameinfo(storage.ptr.reinterpret(), lenVar.value, hostBuf, 128u, servBuf, 16u, NI_NUMERICHOST or NI_NUMERICSERV)
                if (rc != 0) {
                    throw Win32ErrorTranslator.toSystemException("getnameinfo", rc.toUInt())
                }
                KNodeSocketAddress(
                    address = hostBuf.toKString(),
                    family = if (storage.ss_family.toInt() == AF_INET6) "IPv6" else "IPv4",
                    port = servBuf.toKString().toIntOrNull() ?: 0
                )
            }

        override fun bind(port: Int, address: String?) {
            memScoped {
                val bindHost = address ?: if (af == AF_INET6) "::" else "0.0.0.0"
                val hints = alloc<ADDRINFOA>()
                hints.ai_family = af
                hints.ai_socktype = SOCK_DGRAM
                hints.ai_protocol = IPPROTO_UDP
                hints.ai_flags = AI_PASSIVE
                val resVar = alloc<CPointerVar<ADDRINFOA>>()
                val rc = getaddrinfo(bindHost, port.toString(), hints.ptr, resVar.ptr)
                if (rc != 0) throw Win32ErrorTranslator.toSystemException("getaddrinfo", rc.toUInt())
                val head = resVar.value ?: throw KNodeException("Invalid bind address $bindHost", code = "EINVAL")
                try {
                    val info = head.pointed
                    if (bind(sock, info.ai_addr, info.ai_addrlen.toInt()) != 0) {
                        throw Win32ErrorTranslator.toSystemException("bind", WSAGetLastError().toUInt())
                    }
                } finally {
                    freeaddrinfo(head)
                }
            }
        }

        override fun send(data: ByteArray, port: Int, address: String): Int = memScoped {
            val hints = alloc<ADDRINFOA>()
            hints.ai_family = af
            hints.ai_socktype = SOCK_DGRAM
            hints.ai_protocol = IPPROTO_UDP
            val resVar = alloc<CPointerVar<ADDRINFOA>>()
            val rc = getaddrinfo(address, port.toString(), hints.ptr, resVar.ptr)
            if (rc != 0) throw Win32ErrorTranslator.toSystemException("getaddrinfo", rc.toUInt())
            val head = resVar.value ?: throw KNodeException("Unable to resolve $address:$port", code = "ENOTFOUND")
            try {
                val info = head.pointed
                val sent = data.usePinned { pin ->
                    val ptr = if (data.isEmpty()) allocArray<ByteVar>(1) else pin.addressOf(0)
                    sendto(sock, ptr, data.size, 0, info.ai_addr, info.ai_addrlen.toInt())
                }
                if (sent < 0) throw Win32ErrorTranslator.toSystemException("sendto", WSAGetLastError().toUInt())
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
                val storage = alloc<sockaddr_storage>()
                val lenVar = alloc<IntVar>()
                val hostBuf = allocArray<ByteVar>(128)
                val servBuf = allocArray<ByteVar>(16)
                while (!closeLock.withLock { closed }) {
                    lenVar.value = sizeOf<sockaddr_storage>().toInt()
                    val n = buf.usePinned { pin ->
                        recvfrom(sock, pin.addressOf(0), buf.size, 0, storage.ptr.reinterpret(), lenVar.ptr)
                    }
                    if (n < 0) {
                        if (closeLock.withLock { closed }) break
                        val err = WSAGetLastError()
                        if (err == 10004 || err == 10038) break
                        onError(Win32ErrorTranslator.toSystemException("recvfrom", err.toUInt()))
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
            if (af == AF_INET6) {
                setIntOpt(WIN32_IPPROTO_IPV6, WIN32_IPV6_UNICAST_HOPS, v)
            } else {
                setIntOpt(IPPROTO_IP, WIN32_IP_TTL, v)
            }
        }

        override fun setMulticastTTL(ttl: Int) {
            val v = ttl.coerceIn(0, 255)
            if (af == AF_INET6) {
                setIntOpt(WIN32_IPPROTO_IPV6, WIN32_IPV6_MULTICAST_HOPS, v)
            } else {
                setIntOpt(IPPROTO_IP, WIN32_IP_MULTICAST_TTL, v)
            }
        }

        override fun setMulticastLoopback(flag: Boolean) {
            val v = if (flag) 1 else 0
            if (af == AF_INET6) {
                setIntOpt(WIN32_IPPROTO_IPV6, WIN32_IPV6_MULTICAST_LOOP, v)
            } else {
                setIntOpt(IPPROTO_IP, WIN32_IP_MULTICAST_LOOP, v)
            }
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
                closesocket(sock)
            }
        }

        private fun setIntOpt(level: Int, opt: Int, value: Int) = memScoped {
            val v = alloc<IntVar>()
            v.value = value
            if (setsockopt(sock, level, opt, v.ptr.reinterpret(), 4) != 0) {
                throw Win32ErrorTranslator.toSystemException("setsockopt", WSAGetLastError().toUInt())
            }
        }

        private fun updateMembership(multicastAddress: String, multicastInterface: String?, add: Boolean) = memScoped {
            if (af == AF_INET6) {
                val mreq = ByteArray(20) // 16B ipv6_multiaddr + 4B ipv6mr_interface (0 = default)
                mreq.usePinned { pin ->
                    if (inet_pton(AF_INET6, multicastAddress, pin.addressOf(0)) != 1) {
                        throw KNodeException("Invalid IPv6 multicast address: $multicastAddress", code = "EINVAL")
                    }
                    val opt = if (add) WIN32_IPV6_JOIN_GROUP else WIN32_IPV6_LEAVE_GROUP
                    if (setsockopt(sock, WIN32_IPPROTO_IPV6, opt, pin.addressOf(0).reinterpret(), 20) != 0) {
                        throw Win32ErrorTranslator.toSystemException("setsockopt", WSAGetLastError().toUInt())
                    }
                }
            } else {
                val mreq = ByteArray(8) // 4B imr_multiaddr + 4B imr_interface
                mreq.usePinned { pin ->
                    if (inet_pton(AF_INET, multicastAddress, pin.addressOf(0)) != 1) {
                        throw KNodeException("Invalid IPv4 multicast address: $multicastAddress", code = "EINVAL")
                    }
                    if (multicastInterface != null && inet_pton(AF_INET, multicastInterface, pin.addressOf(4)) != 1) {
                        throw KNodeException("Invalid IPv4 interface address: $multicastInterface", code = "EINVAL")
                    }
                    val opt = if (add) WIN32_IP_ADD_MEMBERSHIP else WIN32_IP_DROP_MEMBERSHIP
                    if (setsockopt(sock, IPPROTO_IP, opt, pin.addressOf(0).reinterpret(), 8) != 0) {
                        throw Win32ErrorTranslator.toSystemException("setsockopt", WSAGetLastError().toUInt())
                    }
                }
            }
        }
    }

    private const val WIN32_IPPROTO_IPV6 = 41
    private const val WIN32_IPV6_UNICAST_HOPS = 4
    private const val WIN32_IPV6_MULTICAST_HOPS = 10
    private const val WIN32_IPV6_MULTICAST_LOOP = 11
    private const val WIN32_IPV6_JOIN_GROUP = 12
    private const val WIN32_IPV6_LEAVE_GROUP = 13
    private const val WIN32_IPV6_V6ONLY = 27
    private const val WIN32_IP_TTL = 4
    private const val WIN32_IP_MULTICAST_TTL = 10
    private const val WIN32_IP_MULTICAST_LOOP = 11
    private const val WIN32_IP_ADD_MEMBERSHIP = 12
    private const val WIN32_IP_DROP_MEMBERSHIP = 13
    private val wsaLock = KNodePlatformLock()
    private var wsaStarted = false

    private fun ensureWsaInitialized() {
        wsaLock.withLock {
            if (!wsaStarted) {
                memScoped {
                    val wsa = alloc<WSADATA>()
                    val rc = WSAStartup(0x0202u, wsa.ptr)
                    if (rc != 0) {
                        throw Win32ErrorTranslator.toSystemException("WSAStartup", rc.toUInt())
                    }
                    wsaStarted = true
                }
            }
        }
    }
}
