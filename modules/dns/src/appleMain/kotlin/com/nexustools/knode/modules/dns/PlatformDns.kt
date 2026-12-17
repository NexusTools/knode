@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, KNodeInternalNativeSpi::class)

package com.nexustools.knode.modules.dns

import com.nexustools.knode.apple.AppleDynamicLibraryLoader
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.model.KNodeDnsLookupAddress
import com.nexustools.knode.model.KNodeDnsLookupOptions
import com.nexustools.knode.model.KNodeDnsServiceInfo
import com.nexustools.knode.runtime.KNodeInternalNativeSpi
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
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
import platform.posix.AF_INET
import platform.posix.AF_INET6
import platform.posix.AF_UNSPEC
import platform.posix.EINTR
import platform.posix.IPPROTO_TCP
import platform.posix.IPPROTO_UDP
import platform.posix.SOCK_DGRAM
import platform.posix.SOCK_STREAM
import platform.posix.SOL_SOCKET
import platform.posix.SO_RCVTIMEO
import platform.posix.SO_SNDTIMEO
import platform.posix.addrinfo
import platform.posix.close
import platform.posix.connect
import platform.posix.fclose
import platform.posix.fgets
import platform.posix.fopen
import platform.posix.freeaddrinfo
import platform.posix.getaddrinfo
import platform.posix.getnameinfo
import platform.posix.posix_errno
import platform.posix.recv
import platform.posix.recvfrom
import platform.posix.send
import platform.posix.sendto
import platform.posix.setsockopt
import platform.posix.socket
import platform.posix.strerror
import platform.posix.timeval

internal actual object PlatformDns {
    actual fun lookup(hostname: String, options: KNodeDnsLookupOptions): List<KNodeDnsLookupAddress> = memScoped {
        val hints = alloc<addrinfo>()
        hints.ai_family = when (options.family) {
            4 -> AF_INET
            6 -> AF_INET6
            else -> AF_UNSPEC
        }
        hints.ai_socktype = SOCK_STREAM
        hints.ai_flags = options.hints

        val resVar = alloc<CPointerVar<addrinfo>>()
        val rc = getaddrinfo(hostname, null, hints.ptr, resVar.ptr)
        if (rc != 0) throw KNodeSystemException("ENOTFOUND", -rc, "getaddrinfo", "getaddrinfo ENOTFOUND $hostname")
        val head = resVar.value
        try {
            val out = mutableListOf<KNodeDnsLookupAddress>()
            val seen = HashSet<String>()
            var cur = head
            while (cur != null) {
                val info = cur.pointed
                val sa = info.ai_addr?.reinterpret<ByteVar>()
                if (sa != null) {
                    if (info.ai_family == AF_INET) {
                        val b = ByteArray(4) { i -> (sa + 4 + i)!!.pointed.value }
                        val s = DnsServerParser.formatIpv4(b)
                        if (seen.add("4:$s")) out.add(KNodeDnsLookupAddress(s, 4))
                    } else if (info.ai_family == AF_INET6) {
                        val b = ByteArray(16) { i -> (sa + 8 + i)!!.pointed.value }
                        val s = DnsServerParser.formatIpv6(b)
                        if (seen.add("6:$s")) out.add(KNodeDnsLookupAddress(s, 6))
                    }
                }
                cur = info.ai_next
            }
            if (out.isEmpty()) throw KNodeSystemException("ENOTFOUND", -3008, "getaddrinfo", "getaddrinfo ENOTFOUND $hostname")
            if (options.all) out else listOf(out.first())
        } finally {
            if (head != null) freeaddrinfo(head)
        }
    }

    actual fun lookupService(address: String, port: Int): KNodeDnsServiceInfo = memScoped {
        val hints = alloc<addrinfo>()
        hints.ai_family = AF_UNSPEC
        hints.ai_socktype = SOCK_STREAM
        val resVar = alloc<CPointerVar<addrinfo>>()
        val rc = getaddrinfo(address, port.toString(), hints.ptr, resVar.ptr)
        if (rc != 0) throw KNodeSystemException("ENOTFOUND", -rc, "lookupService", "getaddrinfo failed")
        val head = resVar.value
        try {
            val info = head?.pointed ?: throw KNodeSystemException("ENOTFOUND", -3008, "lookupService", "Not found")
            val hostBuf = allocArray<ByteVar>(1025)
            val servBuf = allocArray<ByteVar>(64)
            val niRc = getnameinfo(info.ai_addr, info.ai_addrlen, hostBuf, 1025u, servBuf, 64u, 0)
            if (niRc != 0) throw KNodeSystemException("ENOTFOUND", -niRc, "getnameinfo", "getnameinfo failed")
            KNodeDnsServiceInfo(hostBuf.toKString(), servBuf.toKString())
        } finally {
            if (head != null) freeaddrinfo(head)
        }
    }

    actual fun defaultServers(): List<String> {
        val fromResolver = readAppleSystemDnsServers()
        if (fromResolver.isNotEmpty()) return fromResolver
        return memScoped {
            val file = fopen("/etc/resolv.conf", "r") ?: return@memScoped emptyList()
            val sb = StringBuilder()
            try {
                val buf = allocArray<ByteVar>(1024)
                while (fgets(buf, 1024, file) != null) {
                    sb.append(buf.toKString())
                }
            } finally {
                fclose(file)
            }
            DnsServerParser.parseResolvConfText(sb.toString())
        }
    }

    private fun readAppleSystemDnsServers(): List<String> {
        val ninit = fnRes9Ninit ?: return emptyList()
        val getServers = fnRes9GetServers ?: return emptyList()
        val ndestroy = fnRes9NDestroy ?: return emptyList()
        val stateBuf = ByteArray(1024)
        val addrsBuf = ByteArray(16 * 128)
        return stateBuf.usePinned { statePin ->
            val statePtr = statePin.addressOf(0)
            if (ninit(statePtr) != 0) return emptyList()
            try {
                val count = addrsBuf.usePinned { addrsPin ->
                    getServers(statePtr, addrsPin.addressOf(0), 16)
                }.coerceIn(0, 16)
                val out = mutableListOf<String>()
                for (i in 0 until count) {
                    val base = i * 128
                    val family = addrsBuf[base + 1].toInt() and 0xFF
                    val port = ((addrsBuf[base + 2].toInt() and 0xFF) shl 8) or (addrsBuf[base + 3].toInt() and 0xFF)
                    if (family == AF_INET) {
                        val ip = DnsServerParser.formatIpv4(addrsBuf.copyOfRange(base + 4, base + 8))
                        if (ip != "0.0.0.0") {
                            out.add(if (port != 0 && port != 53) "$ip:$port" else ip)
                        }
                    } else if (family == AF_INET6) {
                        val ip = DnsServerParser.formatIpv6(addrsBuf.copyOfRange(base + 8, base + 24))
                        if (ip != "::") {
                            out.add(if (port != 0 && port != 53) "[$ip]:$port" else ip)
                        }
                    }
                }
                out
            } finally {
                ndestroy(statePtr)
            }
        }
    }

    actual fun queryWire(
        serverHost: String,
        serverPort: Int,
        hostname: String,
        rrtype: String,
        timeoutMs: Int
    ): List<DnsWireAnswer> {
        val qId = NativeDnsWireMapper.nextQueryId()
        val query = NativeDnsWireMapper.encodeQueryPacket(qId, hostname, rrtype)
        val rawResp = sendUdp(serverHost, serverPort, query, timeoutMs)
        val (truncated, answers) = NativeDnsWireMapper.decodeResponse(rawResp, rawResp.size, qId, hostname, rrtype)
        if (!truncated) return answers
        val tcpResp = sendTcp(serverHost, serverPort, query, timeoutMs) ?: return answers
        return NativeDnsWireMapper.decodeResponse(tcpResp, tcpResp.size, qId, hostname, rrtype).second
    }

    private fun sendUdp(host: String, port: Int, query: ByteArray, timeoutMs: Int): ByteArray = memScoped {
        val hints = alloc<addrinfo>()
        hints.ai_family = AF_UNSPEC
        hints.ai_socktype = SOCK_DGRAM
        hints.ai_protocol = IPPROTO_UDP
        val resVar = alloc<CPointerVar<addrinfo>>()
        val rc = getaddrinfo(host, port.toString(), hints.ptr, resVar.ptr)
        if (rc != 0) throw KNodeException("Cannot resolve DNS server $host", code = "EINVAL")
        val head = resVar.value!!
        var fd = -1
        try {
            val info = head.pointed
            fd = socket(info.ai_family, SOCK_DGRAM, IPPROTO_UDP)
            if (fd < 0) throw posixError("socket")
            val tv = alloc<timeval>()
            tv.tv_sec = (timeoutMs / 1000).convert()
            tv.tv_usec = ((timeoutMs % 1000) * 1000).convert()
            setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, tv.ptr, sizeOf<timeval>().convert())
            query.usePinned { qPin ->
                val sent = sendto(fd, qPin.addressOf(0), query.size.convert(), 0, info.ai_addr, info.ai_addrlen)
                if (sent < 0) throw posixError("sendto")
            }
            val rxBuf = ByteArray(4096)
            val rxLen = rxBuf.usePinned { rPin ->
                recvfrom(fd, rPin.addressOf(0), rxBuf.size.convert(), 0, null, null).toInt()
            }
            if (rxLen <= 0) throw posixError("recvfrom")
            rxBuf.copyOf(rxLen)
        } finally {
            if (fd >= 0) close(fd)
            freeaddrinfo(head)
        }
    }

    private fun sendTcp(host: String, port: Int, query: ByteArray, timeoutMs: Int): ByteArray? = memScoped {
        val hints = alloc<addrinfo>()
        hints.ai_family = AF_UNSPEC
        hints.ai_socktype = SOCK_STREAM
        hints.ai_protocol = IPPROTO_TCP
        val resVar = alloc<CPointerVar<addrinfo>>()
        if (getaddrinfo(host, port.toString(), hints.ptr, resVar.ptr) != 0) return@memScoped null
        val head = resVar.value ?: return@memScoped null
        var fd = -1
        try {
            val info = head.pointed
            fd = socket(info.ai_family, SOCK_STREAM, IPPROTO_TCP)
            if (fd < 0) return@memScoped null
            val tv = alloc<timeval>()
            tv.tv_sec = (timeoutMs / 1000).convert()
            tv.tv_usec = ((timeoutMs % 1000) * 1000).convert()
            setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, tv.ptr, sizeOf<timeval>().convert())
            setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, tv.ptr, sizeOf<timeval>().convert())
            if (connect(fd, info.ai_addr, info.ai_addrlen) != 0) return@memScoped null
            val framed = ByteArray(2 + query.size)
            framed[0] = ((query.size ushr 8) and 0xFF).toByte()
            framed[1] = (query.size and 0xFF).toByte()
            query.copyInto(framed, 2)
            if (!sendAllTcp(fd, framed)) return@memScoped null
            val lenBuf = readExactlyTcp(fd, 2) ?: return@memScoped null
            val msgLen = ((lenBuf[0].toInt() and 0xFF) shl 8) or (lenBuf[1].toInt() and 0xFF)
            readExactlyTcp(fd, msgLen)
        } finally {
            if (fd >= 0) close(fd)
            freeaddrinfo(head)
        }
    }

    private fun sendAllTcp(fd: Int, data: ByteArray): Boolean {
        var off = 0
        data.usePinned { pin ->
            while (off < data.size) {
                val n = send(fd, pin.addressOf(off), (data.size - off).convert(), 0).toInt()
                if (n < 0) {
                    if (posix_errno() == EINTR) continue
                    return false
                }
                if (n == 0) return false
                off += n
            }
        }
        return true
    }

    private fun readExactlyTcp(fd: Int, len: Int): ByteArray? {
        if (len == 0) return ByteArray(0)
        val buf = ByteArray(len)
        var off = 0
        buf.usePinned { pin ->
            while (off < len) {
                val n = recv(fd, pin.addressOf(off), (len - off).convert(), 0).toInt()
                if (n < 0) {
                    if (posix_errno() == EINTR) continue
                    return null
                }
                if (n == 0) return null
                off += n
            }
        }
        return buf
    }

    private fun posixError(syscall: String, err: Int = posix_errno()): KNodeSystemException =
        KNodeSystemException(
            code = "ERRNO_$err",
            errno = -err,
            syscall = syscall,
            message = "ERRNO_$err: ${strerror(err)?.toKString() ?: "errno=$err"}, $syscall"
        )

    private val libresolv by lazy {
        AppleDynamicLibraryLoader.openLibraryOrNull("/usr/lib/libresolv.9.dylib")
    }

    private val fnRes9Ninit: CPointer<CFunction<(COpaquePointer) -> Int>>? by lazy {
        libresolv?.let { AppleDynamicLibraryLoader.findSymbol(it, "res_9_ninit")?.reinterpret() }
    }

    private val fnRes9GetServers: CPointer<CFunction<(COpaquePointer, COpaquePointer, Int) -> Int>>? by lazy {
        libresolv?.let { AppleDynamicLibraryLoader.findSymbol(it, "res_9_getservers")?.reinterpret() }
    }

    private val fnRes9NDestroy: CPointer<CFunction<(COpaquePointer) -> Unit>>? by lazy {
        libresolv?.let { AppleDynamicLibraryLoader.findSymbol(it, "res_9_ndestroy")?.reinterpret() }
    }
}
