@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, KNodeInternalNativeSpi::class)

package com.nexustools.knode.modules.dns

import com.nexustools.knode.desktop.windows.Win32DynamicLibraryLoader
import com.nexustools.knode.desktop.windows.Win32ErrorTranslator
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.model.KNodeDnsLookupAddress
import com.nexustools.knode.model.KNodeDnsLookupOptions
import com.nexustools.knode.model.KNodeDnsServiceInfo
import com.nexustools.knode.runtime.KNodeInternalNativeSpi
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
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
import platform.windows.ADDRINFOA
import platform.windows.AF_INET
import platform.windows.AF_UNSPEC
import platform.windows.IPPROTO_TCP
import platform.windows.IPPROTO_UDP
import platform.windows.SOCK_DGRAM
import platform.windows.SOCK_STREAM
import platform.windows.SOL_SOCKET
import platform.windows.SO_RCVTIMEO
import platform.windows.SO_SNDTIMEO
import platform.windows.WSAGetLastError
import platform.windows.WSAStartup
import platform.windows.closesocket
import platform.windows.connect
import platform.windows.freeaddrinfo
import platform.windows.getaddrinfo
import platform.windows.getnameinfo
import platform.windows.recv
import platform.windows.recvfrom
import platform.windows.send
import platform.windows.sendto
import platform.windows.setsockopt
import platform.windows.socket

internal actual object PlatformDns {
    actual fun lookup(hostname: String, options: KNodeDnsLookupOptions): List<KNodeDnsLookupAddress> {
        ensureWsaInitialized()
        return memScoped {
        val hints = alloc<ADDRINFOA>()
        hints.ai_family = when (options.family) {
            4 -> AF_INET
            6 -> AF_INET6
            else -> AF_UNSPEC
        }
        hints.ai_socktype = SOCK_STREAM
        hints.ai_flags = options.hints

        val resVar = alloc<CPointerVar<ADDRINFOA>>()
        val rc = getaddrinfo(hostname, null, hints.ptr, resVar.ptr)
        if (rc != 0) {
            throw KNodeSystemException(
                code = "ENOTFOUND",
                errno = -rc,
                syscall = "getaddrinfo",
                message = "getaddrinfo ENOTFOUND $hostname (WSA=$rc)"
            )
        }
        val head = resVar.value
        try {
            val out = mutableListOf<KNodeDnsLookupAddress>()
            val seen = HashSet<String>()
            var cur = head
            while (cur != null) {
                val info = cur.pointed
                val sa = info.ai_addr?.reinterpret<ByteVar>()
                if (sa != null) {
                    val fam = info.ai_family
                    if (fam == AF_INET) {
                        val b = ByteArray(4) { i -> (sa + 4 + i)!!.pointed.value }
                        val str = DnsServerParser.formatIpv4(b)
                        if (seen.add("4:$str")) out.add(KNodeDnsLookupAddress(str, 4))
                    } else if (fam == AF_INET6) {
                        val b = ByteArray(16) { i -> (sa + 8 + i)!!.pointed.value }
                        val str = DnsServerParser.formatIpv6(b)
                        if (seen.add("6:$str")) out.add(KNodeDnsLookupAddress(str, 6))
                    }
                }
                cur = info.ai_next
            }
            if (out.isEmpty()) {
                throw KNodeSystemException("ENOTFOUND", -3008, "getaddrinfo", "getaddrinfo ENOTFOUND $hostname")
            }
            if (options.all) out else listOf(out.first())
        } finally {
            if (head != null) freeaddrinfo(head)
        }
        }
    }

    actual fun lookupService(address: String, port: Int): KNodeDnsServiceInfo {
        ensureWsaInitialized()
        return memScoped {
        val hints = alloc<ADDRINFOA>()
        hints.ai_family = AF_UNSPEC
        hints.ai_socktype = SOCK_STREAM
        val resVar = alloc<CPointerVar<ADDRINFOA>>()
        val rc = getaddrinfo(address, port.toString(), hints.ptr, resVar.ptr)
        if (rc != 0) {
            throw Win32ErrorTranslator.toSystemException("getaddrinfo", rc.toUInt())
        }
        val head = resVar.value
        try {
            val info = head?.pointed
                ?: throw KNodeSystemException("ENOTFOUND", -3008, "lookupService", "No address found for $address:$port")
            val hostBuf = allocArray<ByteVar>(1025)
            val servBuf = allocArray<ByteVar>(64)
            val niRc = getnameinfo(
                info.ai_addr,
                info.ai_addrlen.convert(),
                hostBuf,
                1025u,
                servBuf,
                64u,
                0
            )
            if (niRc != 0) {
                throw Win32ErrorTranslator.toSystemException("getnameinfo", niRc.toUInt())
            }
            KNodeDnsServiceInfo(
                hostname = hostBuf.toKString(),
                service = servBuf.toKString()
            )
        } finally {
            if (head != null) freeaddrinfo(head)
        }
        }
    }

    actual fun defaultServers(): List<String> {
        val fn = fnGetNetworkParams ?: return emptyList()
        return memScoped {
            val sizeVar = alloc<UIntVar>()
            sizeVar.value = 4096u
            var buf = ByteArray(sizeVar.value.toInt())
            var rc = buf.usePinned { pinned -> fn(pinned.addressOf(0), sizeVar.ptr) }
            if (rc == 111u) {
                buf = ByteArray(sizeVar.value.toInt().coerceIn(512, 1024 * 1024))
                rc = buf.usePinned { pinned -> fn(pinned.addressOf(0), sizeVar.ptr) }
            }
            if (rc != 0u) return@memScoped emptyList()
            // FIXED_INFO (64-bit): DnsServerList (IP_ADDR_STRING) starts at offset 272 (aligned after CurrentDnsServerPtr @264):
            // 264: CurrentDnsServer (8), 272: Next (8), 280: IpAddress (char[16])
            val list = mutableListOf<String>()
            buf.usePinned { pinned ->
                var cur: CPointer<ByteVar>? = (pinned.addressOf(0) + 272)
                var guard = 0
                while (cur != null && guard < 32) {
                    guard++
                    val ip = (cur + 8)!!.toKString().trim()
                    if (ip.isNotEmpty() && ip != "0.0.0.0") {
                        list.add(ip)
                    }
                    cur = cur.reinterpret<COpaquePointerVar>().pointed.value?.reinterpret()
                }
            }
            list
        }
    }

    actual fun queryWire(
        serverHost: String,
        serverPort: Int,
        hostname: String,
        rrtype: String,
        timeoutMs: Int
    ): List<DnsWireAnswer> {
        ensureWsaInitialized()
        val qId = NativeDnsWireMapper.nextQueryId()
        val query = NativeDnsWireMapper.encodeQueryPacket(qId, hostname, rrtype)
        val rawResp = sendUdp(serverHost, serverPort, query, timeoutMs)
        val (truncated, answers) = NativeDnsWireMapper.decodeResponse(rawResp, rawResp.size, qId, hostname, rrtype)
        if (!truncated) return answers
        val tcpResp = sendTcp(serverHost, serverPort, query, timeoutMs) ?: return answers
        return NativeDnsWireMapper.decodeResponse(tcpResp, tcpResp.size, qId, hostname, rrtype).second
    }

    private fun sendUdp(host: String, port: Int, query: ByteArray, timeoutMs: Int): ByteArray = memScoped {
        val hints = alloc<ADDRINFOA>()
        hints.ai_family = AF_UNSPEC
        hints.ai_socktype = SOCK_DGRAM
        hints.ai_protocol = IPPROTO_UDP
        val resVar = alloc<CPointerVar<ADDRINFOA>>()
        val rc = getaddrinfo(host, port.toString(), hints.ptr, resVar.ptr)
        if (rc != 0) throw Win32ErrorTranslator.toSystemException("getaddrinfo", rc.toUInt())
        val head = resVar.value ?: throw KNodeException("Unable to resolve DNS server $host", code = "EINVAL")
        var sock: SOCKET = INVALID_SOCKET
        try {
            val info = head.pointed
            sock = socket(info.ai_family, SOCK_DGRAM, IPPROTO_UDP)
            if (sock == INVALID_SOCKET) {
                throw Win32ErrorTranslator.toSystemException("socket", WSAGetLastError().toUInt())
            }
            val tvVar = alloc<UIntVar>()
            tvVar.value = timeoutMs.toUInt()
            setsockopt(sock, SOL_SOCKET, SO_RCVTIMEO, tvVar.ptr.reinterpret(), 4)
            query.usePinned { qPin ->
                val sent = sendto(
                    sock,
                    qPin.addressOf(0),
                    query.size,
                    0,
                    info.ai_addr,
                    info.ai_addrlen.toInt()
                )
                if (sent < 0) throw Win32ErrorTranslator.toSystemException("sendto", WSAGetLastError().toUInt())
            }
            val rxBuf = ByteArray(4096)
            val rxLen = rxBuf.usePinned { rPin ->
                recvfrom(sock, rPin.addressOf(0), rxBuf.size, 0, null, null)
            }
            if (rxLen <= 0) {
                throw Win32ErrorTranslator.toSystemException("recvfrom", WSAGetLastError().toUInt())
            }
            rxBuf.copyOf(rxLen)
        } finally {
            if (sock != INVALID_SOCKET) closesocket(sock)
            freeaddrinfo(head)
        }
    }

    private fun sendTcp(host: String, port: Int, query: ByteArray, timeoutMs: Int): ByteArray? = memScoped {
        val hints = alloc<ADDRINFOA>()
        hints.ai_family = AF_UNSPEC
        hints.ai_socktype = SOCK_STREAM
        hints.ai_protocol = IPPROTO_TCP
        val resVar = alloc<CPointerVar<ADDRINFOA>>()
        if (getaddrinfo(host, port.toString(), hints.ptr, resVar.ptr) != 0) return@memScoped null
        val head = resVar.value ?: return@memScoped null
        var sock: SOCKET = INVALID_SOCKET
        try {
            val info = head.pointed
            sock = socket(info.ai_family, SOCK_STREAM, IPPROTO_TCP)
            if (sock == INVALID_SOCKET) return@memScoped null
            val tvVar = alloc<UIntVar>()
            tvVar.value = timeoutMs.toUInt()
            setsockopt(sock, SOL_SOCKET, SO_RCVTIMEO, tvVar.ptr.reinterpret(), 4)
            setsockopt(sock, SOL_SOCKET, SO_SNDTIMEO, tvVar.ptr.reinterpret(), 4)
            if (connect(sock, info.ai_addr, info.ai_addrlen.toInt()) != 0) return@memScoped null
            val framed = ByteArray(2 + query.size)
            framed[0] = ((query.size ushr 8) and 0xFF).toByte()
            framed[1] = (query.size and 0xFF).toByte()
            query.copyInto(framed, 2)
            if (!sendAllTcp(sock, framed)) return@memScoped null
            val lenBuf = readExactlyTcp(sock, 2) ?: return@memScoped null
            val msgLen = ((lenBuf[0].toInt() and 0xFF) shl 8) or (lenBuf[1].toInt() and 0xFF)
            readExactlyTcp(sock, msgLen)
        } finally {
            if (sock != INVALID_SOCKET) closesocket(sock)
            freeaddrinfo(head)
        }
    }

    private fun sendAllTcp(sock: SOCKET, data: ByteArray): Boolean {
        var off = 0
        data.usePinned { pin ->
            while (off < data.size) {
                val n = send(sock, pin.addressOf(off), data.size - off, 0)
                if (n <= 0) return false
                off += n
            }
        }
        return true
    }

    private fun readExactlyTcp(sock: SOCKET, len: Int): ByteArray? {
        if (len == 0) return ByteArray(0)
        val buf = ByteArray(len)
        var off = 0
        buf.usePinned { pin ->
            while (off < len) {
                val n = recv(sock, pin.addressOf(off), len - off, 0)
                if (n <= 0) return null
                off += n
            }
        }
        return buf
    }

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

    private val iphlpapi by lazy { Win32DynamicLibraryLoader.openLibraryOrNull("iphlpapi") }

    private val fnGetNetworkParams: CPointer<
        CFunction<(COpaquePointer, CPointer<UIntVar>) -> UInt>
    >? by lazy {
        iphlpapi?.let { Win32DynamicLibraryLoader.getProcAddress(it, "GetNetworkParams")?.reinterpret() }
    }
}
