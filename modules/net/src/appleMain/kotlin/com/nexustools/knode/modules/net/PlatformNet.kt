@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.net

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UShortVar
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
import platform.posix.AF_UNIX
import platform.posix.AF_UNSPEC
import platform.posix.AI_NUMERICHOST
import platform.posix.AI_NUMERICSERV
import platform.posix.AI_PASSIVE
import platform.posix.EINTR
import platform.posix.ENOENT
import platform.posix.IPPROTO_IPV6
import platform.posix.IPPROTO_TCP
import platform.posix.IPV6_V6ONLY
import platform.posix.NI_NUMERICHOST
import platform.posix.NI_NUMERICSERV
import platform.posix.POLLERR
import platform.posix.POLLHUP
import platform.posix.POLLIN
import platform.posix.SHUT_RDWR
import platform.posix.SHUT_WR
import platform.posix.SOCK_STREAM
import platform.posix.SOL_SOCKET
import platform.posix.SO_KEEPALIVE
import platform.posix.SO_NOSIGPIPE
import platform.posix.SO_REUSEADDR
import platform.posix.TCP_NODELAY
import platform.posix.accept
import platform.posix.addrinfo
import platform.posix.bind
import platform.posix.close
import platform.posix.connect
import platform.posix.freeaddrinfo
import platform.posix.getaddrinfo
import platform.posix.getnameinfo
import platform.posix.getpeername
import platform.posix.getsockname
import platform.darwin.inet_pton
import platform.posix.listen
import platform.posix.pipe
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.posix_errno
import platform.posix.recv
import platform.posix.send
import platform.posix.setsockopt
import platform.posix.shutdown
import platform.posix.sockaddr
import platform.posix.sockaddr_in
import platform.posix.sockaddr_in6
import platform.posix.sockaddr_storage
import platform.posix.socket
import platform.posix.socklen_tVar
import platform.posix.strerror
import platform.posix.unlink
import platform.posix.write

internal actual object PlatformNet {
    actual fun connectTcp(host: String, port: Int, options: KNodeNetConnectOptions): NetTransportConnection {
        tryConnectNumericIp(host, port, options)?.let { return it }
        return memScoped {
            val hints = alloc<addrinfo>()
            hints.ai_family = when (options.family) {
                4 -> AF_INET
                6 -> AF_INET6
                else -> AF_UNSPEC
            }
            hints.ai_socktype = SOCK_STREAM
            hints.ai_protocol = IPPROTO_TCP
            hints.ai_flags = AI_NUMERICSERV or (if (IpAddressValidator.isIP(host) != 0) AI_NUMERICHOST else 0)
            val resVar = alloc<CPointerVar<addrinfo>>()
            val rc = getaddrinfo(host, port.toString(), hints.ptr, resVar.ptr)
            if (rc != 0) throw KNodeException("DNS lookup failed for $host:$port", code = "EAI_NONAME")
            val head = resVar.value ?: throw KNodeException("Unable to resolve $host:$port", code = "EAI_NONAME")
            var fd = -1
            try {
                var cur = head
                var lastErr = 0
                while (true) {
                    val info = cur.pointed
                    val s = socket(info.ai_family, info.ai_socktype, info.ai_protocol)
                    if (s >= 0) {
                        enableNoSigPipe(s)
                        val localHost = options.localAddress
                        val localPort = options.localPort
                        if (localHost != null || localPort != null) {
                            bindLocal(s, info.ai_family, localHost ?: if (info.ai_family == AF_INET6) "::" else "0.0.0.0", localPort ?: 0)
                        }
                        if (connect(s, info.ai_addr, info.ai_addrlen) == 0) {
                            fd = s
                            break
                        }
                        lastErr = posix_errno()
                        close(s)
                    } else {
                        lastErr = posix_errno()
                    }
                    val next = info.ai_next ?: break
                    cur = next
                }
                if (fd < 0) {
                    throw posixError("connect", lastErr)
                }
                val conn = AppleSocketConnection(fd, isUnix = false)
                fd = -1
                conn
            } finally {
                freeaddrinfo(head)
                if (fd >= 0) close(fd)
            }
        }
    }

    private fun tryConnectNumericIp(
        host: String,
        port: Int,
        options: KNodeNetConnectOptions
    ): NetTransportConnection? {
        if (port !in 0..65535 || '%' in host) return null
        val netPort: UShort = memScoped {
            val p = alloc<UShortVar>()
            val b = p.ptr.reinterpret<ByteVar>()
            b[0] = (port ushr 8).toByte()
            b[1] = (port and 0xFF).toByte()
            p.value
        }
        return memScoped {
            if (options.family != 6 && ':' !in host) {
                val sin = alloc<sockaddr_in>()
                if (inet_pton(AF_INET, host, sin.sin_addr.ptr) == 1) {
                    sin.sin_len = sizeOf<sockaddr_in>().convert()
                    sin.sin_family = AF_INET.convert()
                    sin.sin_port = netPort
                    val s = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP)
                    if (s < 0) throw posixError("socket", posix_errno())
                    try {
                        enableNoSigPipe(s)
                        val localHost = options.localAddress
                        val localPort = options.localPort
                        if (localHost != null || localPort != null) {
                            bindLocal(s, AF_INET, localHost ?: "0.0.0.0", localPort ?: 0)
                        }
                        if (connect(s, sin.ptr.reinterpret(), sizeOf<sockaddr_in>().convert()) != 0) {
                            throw posixError("connect", posix_errno())
                        }
                        return@memScoped AppleSocketConnection(s, isUnix = false)
                    } catch (err: Throwable) {
                        close(s)
                        throw err
                    }
                }
            } else if (options.family != 4 && ':' in host) {
                val sin6 = alloc<sockaddr_in6>()
                if (inet_pton(AF_INET6, host, sin6.sin6_addr.ptr) == 1) {
                    sin6.sin6_len = sizeOf<sockaddr_in6>().convert()
                    sin6.sin6_family = AF_INET6.convert()
                    sin6.sin6_port = netPort
                    val s = socket(AF_INET6, SOCK_STREAM, IPPROTO_TCP)
                    if (s < 0) throw posixError("socket", posix_errno())
                    try {
                        enableNoSigPipe(s)
                        val localHost = options.localAddress
                        val localPort = options.localPort
                        if (localHost != null || localPort != null) {
                            bindLocal(s, AF_INET6, localHost ?: "::", localPort ?: 0)
                        }
                        if (connect(s, sin6.ptr.reinterpret(), sizeOf<sockaddr_in6>().convert()) != 0) {
                            throw posixError("connect", posix_errno())
                        }
                        return@memScoped AppleSocketConnection(s, isUnix = false)
                    } catch (err: Throwable) {
                        close(s)
                        throw err
                    }
                }
            }
            null
        }
    }

    actual fun connectIpc(path: String): NetTransportConnection = memScoped {
        val pathBytes = path.encodeToByteArray()
        if (pathBytes.size > 103) {
            throw KNodeException("UNIX socket path too long: $path", code = "ENAMETOOLONG")
        }
        val fd = socket(AF_UNIX, SOCK_STREAM, 0)
        if (fd < 0) {
            throw posixError("socket", posix_errno(), path)
        }
        try {
            enableNoSigPipe(fd)
            val addrLen = 2 + pathBytes.size + 1
            val raw = allocArray<ByteVar>(106)
            for (i in 0 until 106) raw[i] = 0
            raw[0] = addrLen.toByte()
            raw[1] = AF_UNIX.toByte()
            for (i in pathBytes.indices) raw[2 + i] = pathBytes[i]
            if (connect(fd, raw.reinterpret(), addrLen.toUInt()) != 0) {
                throw posixError("connect", posix_errno(), path)
            }
            AppleSocketConnection(fd, isUnix = true)
        } catch (err: Throwable) {
            close(fd)
            throw err
        }
    }

    actual fun listenTcp(options: KNodeNetListenOptions): NetTransportListener = memScoped {
        val hostStr = options.host ?: "0.0.0.0"
        val hints = alloc<addrinfo>()
        hints.ai_family = when {
            ':' in hostStr -> AF_INET6
            options.ipv6Only -> AF_INET6
            else -> AF_UNSPEC
        }
        hints.ai_socktype = SOCK_STREAM
        hints.ai_protocol = IPPROTO_TCP
        hints.ai_flags = AI_PASSIVE or AI_NUMERICSERV or (if (IpAddressValidator.isIP(hostStr) != 0) AI_NUMERICHOST else 0)
        val resVar = alloc<CPointerVar<addrinfo>>()
        val rc = getaddrinfo(hostStr, options.port.toString(), hints.ptr, resVar.ptr)
        if (rc != 0) throw KNodeException("Invalid listen address $hostStr", code = "EINVAL")
        val head = resVar.value ?: throw KNodeException("Invalid listen address $hostStr", code = "EINVAL")
        var fd = -1
        try {
            val info = head.pointed
            fd = socket(info.ai_family, info.ai_socktype, info.ai_protocol)
            if (fd < 0) {
                throw posixError("socket", posix_errno())
            }
            val reuseVar = alloc<IntVar>()
            reuseVar.value = if (!options.exclusive) 1 else 0
            setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, reuseVar.ptr, 4u)
            if (info.ai_family == AF_INET6 && options.ipv6Only) {
                val v6Var = alloc<IntVar>()
                v6Var.value = 1
                setsockopt(fd, IPPROTO_IPV6, IPV6_V6ONLY, v6Var.ptr, 4u)
            }
            if (bind(fd, info.ai_addr, info.ai_addrlen) != 0) {
                throw posixError("bind", posix_errno())
            }
            if (listen(fd, options.backlog.coerceAtLeast(1)) != 0) {
                throw posixError("listen", posix_errno())
            }
            val bound = queryLocalSocketAddress(fd) ?: KNodeSocketAddress(
                address = hostStr,
                family = if (info.ai_family == AF_INET6) "IPv6" else "IPv4",
                port = options.port
            )
            val listener = AppleSocketListener(fd, bound, unlinkPath = null)
            fd = -1
            listener
        } finally {
            freeaddrinfo(head)
            if (fd >= 0) close(fd)
        }
    }

    actual fun listenIpc(path: String, backlog: Int): NetTransportListener = memScoped {
        val pathBytes = path.encodeToByteArray()
        if (pathBytes.size > 103) {
            throw KNodeException("UNIX socket path too long: $path", code = "ENAMETOOLONG")
        }
        val fd = socket(AF_UNIX, SOCK_STREAM, 0)
        if (fd < 0) {
            throw posixError("socket", posix_errno(), path)
        }
        try {
            if (unlink(path) != 0 && posix_errno() != ENOENT) {
                // Ignore only missing prior socket path; real bind error surfaces in bind() below.
            }
            val addrLen = 2 + pathBytes.size + 1
            val raw = allocArray<ByteVar>(106)
            for (i in 0 until 106) raw[i] = 0
            raw[0] = addrLen.toByte()
            raw[1] = AF_UNIX.toByte()
            for (i in pathBytes.indices) raw[2 + i] = pathBytes[i]
            if (bind(fd, raw.reinterpret(), addrLen.toUInt()) != 0) {
                throw posixError("bind", posix_errno(), path)
            }
            if (listen(fd, backlog.coerceAtLeast(1)) != 0) {
                throw posixError("listen", posix_errno(), path)
            }
            AppleSocketListener(
                listenFd = fd,
                boundAddress = KNodeSocketAddress(address = path, family = "UNIX", port = 0),
                unlinkPath = path
            )
        } catch (err: Throwable) {
            close(fd)
            throw err
        }
    }

    private fun bindLocal(fd: Int, family: Int, host: String, port: Int) = memScoped {
        if (port in 0..65535 && '%' !in host) {
            val netPort: UShort = run {
                val p = alloc<UShortVar>()
                val b = p.ptr.reinterpret<ByteVar>()
                b[0] = (port ushr 8).toByte()
                b[1] = (port and 0xFF).toByte()
                p.value
            }
            if (family == AF_INET && ':' !in host) {
                val sin = alloc<sockaddr_in>()
                if (inet_pton(AF_INET, host, sin.sin_addr.ptr) == 1) {
                    sin.sin_len = sizeOf<sockaddr_in>().convert()
                    sin.sin_family = AF_INET.convert()
                    sin.sin_port = netPort
                    if (bind(fd, sin.ptr.reinterpret(), sizeOf<sockaddr_in>().convert()) != 0) {
                        throw posixError("bind", posix_errno())
                    }
                    return@memScoped
                }
            } else if (family == AF_INET6 && ':' in host) {
                val sin6 = alloc<sockaddr_in6>()
                if (inet_pton(AF_INET6, host, sin6.sin6_addr.ptr) == 1) {
                    sin6.sin6_len = sizeOf<sockaddr_in6>().convert()
                    sin6.sin6_family = AF_INET6.convert()
                    sin6.sin6_port = netPort
                    if (bind(fd, sin6.ptr.reinterpret(), sizeOf<sockaddr_in6>().convert()) != 0) {
                        throw posixError("bind", posix_errno())
                    }
                    return@memScoped
                }
            }
        }
        val hints = alloc<addrinfo>()
        hints.ai_family = family
        hints.ai_socktype = SOCK_STREAM
        hints.ai_protocol = IPPROTO_TCP
        hints.ai_flags = AI_NUMERICSERV or (if (IpAddressValidator.isIP(host) != 0) AI_NUMERICHOST else 0)
        val resVar = alloc<CPointerVar<addrinfo>>()
        val rc = getaddrinfo(host, port.toString(), hints.ptr, resVar.ptr)
        if (rc != 0) throw KNodeException("Invalid bind address $host:$port", code = "EINVAL")
        val head = resVar.value ?: return@memScoped
        try {
            val info = head.pointed
            if (bind(fd, info.ai_addr, info.ai_addrlen) != 0) {
                throw posixError("bind", posix_errno())
            }
        } finally {
            freeaddrinfo(head)
        }
    }

    private class AppleSocketListener(
        private val listenFd: Int,
        override val boundAddress: KNodeSocketAddress,
        private val unlinkPath: String?
    ) : NetTransportListener {
        private val closeLock = KNodePlatformLock()
        private var closed = false
        private var activeOps = 0
        private var fdsClosed = false
        private val wakeReadFd: Int
        private val wakeWriteFd: Int

        init {
            val pair = memScoped {
                val fds = allocArray<IntVar>(2)
                if (pipe(fds) != 0) {
                    throw posixError("pipe", posix_errno())
                }
                fds[0] to fds[1]
            }
            wakeReadFd = pair.first
            wakeWriteFd = pair.second
        }

        private inline fun <T> withActiveFd(defaultValue: T, block: () -> T): T {
            val acquired = closeLock.withLock {
                if (closed || fdsClosed) false else {
                    activeOps++
                    true
                }
            }
            if (!acquired) return defaultValue
            return try {
                block()
            } finally {
                releaseOp()
            }
        }

        private fun releaseOp() {
            val closeNow = closeLock.withLock {
                activeOps--
                if (closed && activeOps == 0 && !fdsClosed) {
                    fdsClosed = true
                    true
                } else {
                    false
                }
            }
            if (closeNow) {
                close(listenFd)
                close(wakeReadFd)
                close(wakeWriteFd)
            }
        }

        override fun acceptNext(): NetTransportConnection? = withActiveFd(null) {
            memScoped {
                while (!closeLock.withLock { closed }) {
                    val pfds = allocArray<pollfd>(2)
                    pfds[0].fd = listenFd
                    pfds[0].events = POLLIN.convert()
                    pfds[0].revents = 0
                    pfds[1].fd = wakeReadFd
                    pfds[1].events = POLLIN.convert()
                    pfds[1].revents = 0
                    val prc = poll(pfds, 2u, -1)
                    if (prc < 0) {
                        val err = posix_errno()
                        if (err == EINTR) continue
                        if (closeLock.withLock { closed }) return@memScoped null
                        throw posixError("poll", err)
                    }
                    if (closeLock.withLock { closed } || (pfds[1].revents.toInt() and (POLLIN or POLLHUP or POLLERR)) != 0) {
                        return@memScoped null
                    }
                    val storage = alloc<sockaddr_storage>()
                    val lenVar = alloc<socklen_tVar>()
                    lenVar.value = sizeOf<sockaddr_storage>().convert()
                    val client = accept(listenFd, storage.ptr.reinterpret(), lenVar.ptr)
                    if (client < 0) {
                        val err = posix_errno()
                        if (err == EINTR) continue
                        if (closeLock.withLock { closed }) return@memScoped null
                        throw posixError("accept", err)
                    }
                    enableNoSigPipe(client)
                    return@memScoped AppleSocketConnection(client, isUnix = unlinkPath != null)
                }
                null
            }
        }

        override fun close() {
            val doClose = closeLock.withLock {
                if (closed) false else {
                    closed = true
                    activeOps++
                    true
                }
            }
            if (!doClose) return
            try {
                memScoped {
                    val b = alloc<ByteVar>()
                    b.value = 1
                    write(wakeWriteFd, b.ptr, 1u)
                }
                shutdown(listenFd, SHUT_RDWR)
                if (unlinkPath != null) {
                    unlink(unlinkPath)
                }
            } finally {
                releaseOp()
            }
        }
    }

    private class AppleSocketConnection(
        private val fd: Int,
        private val isUnix: Boolean
    ) : NetTransportConnection {
        private val closeLock = KNodePlatformLock()
        private var closed = false
        private var activeOps = 0
        private var fdsClosed = false
        private val wakeReadFd: Int
        private val wakeWriteFd: Int

        init {
            val pair = memScoped {
                val fds = allocArray<IntVar>(2)
                if (pipe(fds) != 0) {
                    throw posixError("pipe", posix_errno())
                }
                fds[0] to fds[1]
            }
            wakeReadFd = pair.first
            wakeWriteFd = pair.second
        }

        private inline fun <T> withActiveFd(defaultValue: T, block: () -> T): T {
            val acquired = closeLock.withLock {
                if (closed || fdsClosed) false else {
                    activeOps++
                    true
                }
            }
            if (!acquired) return defaultValue
            return try {
                block()
            } finally {
                releaseOp()
            }
        }

        private fun releaseOp() {
            val closeNow = closeLock.withLock {
                activeOps--
                if (closed && activeOps == 0 && !fdsClosed) {
                    fdsClosed = true
                    true
                } else {
                    false
                }
            }
            if (closeNow) {
                close(fd)
                close(wakeReadFd)
                close(wakeWriteFd)
            }
        }

        override val localAddress: String?
            get() = if (isUnix) null else withActiveFd(null) { queryLocalSocketAddress(fd)?.address }

        override val localPort: Int?
            get() = if (isUnix) null else withActiveFd(null) { queryLocalSocketAddress(fd)?.port }

        override val remoteAddress: String?
            get() = if (isUnix) null else withActiveFd(null) { queryPeerSocketAddress(fd)?.address }

        override val remotePort: Int?
            get() = if (isUnix) null else withActiveFd(null) { queryPeerSocketAddress(fd)?.port }

        override val remoteFamily: String?
            get() = if (isUnix) "UNIX" else withActiveFd(null) { queryPeerSocketAddress(fd)?.family }

        override fun readChunk(maxBytes: Int): ByteArray? = withActiveFd(null) {
            memScoped {
                while (!closeLock.withLock { closed }) {
                    val pfds = allocArray<pollfd>(2)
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
                        if (closeLock.withLock { closed }) return@memScoped null
                        throw posixError("poll", err)
                    }
                    if (closeLock.withLock { closed } || (pfds[1].revents.toInt() and (POLLIN or POLLHUP or POLLERR)) != 0) {
                        return@memScoped null
                    }
                    val buf = ByteArray(maxBytes.coerceAtLeast(1024))
                    val n = buf.usePinned { pin ->
                        recv(fd, pin.addressOf(0), buf.size.convert(), 0)
                    }.toInt()
                    if (n == 0) return@memScoped null
                    if (n < 0) {
                        val err = posix_errno()
                        if (err == EINTR) continue
                        if (closeLock.withLock { closed }) return@memScoped null
                        throw posixError("recv", err)
                    }
                    return@memScoped buf.copyOf(n)
                }
                null
            }
        }

        override fun writeBytes(data: ByteArray) {
            if (data.isEmpty()) return
            withActiveFd(Unit) {
                var offset = 0
                data.usePinned { pin ->
                    while (offset < data.size) {
                        val sent = send(fd, pin.addressOf(offset), (data.size - offset).convert(), 0).toInt()
                        if (sent <= 0) {
                            val err = posix_errno()
                            if (err == EINTR) continue
                            throw posixError("send", err)
                        }
                        offset += sent
                    }
                }
            }
        }

        override fun shutdownWrite() {
            withActiveFd(Unit) {
                shutdown(fd, SHUT_WR)
            }
        }

        override fun close() {
            val doClose = closeLock.withLock {
                if (closed) false else {
                    closed = true
                    activeOps++
                    true
                }
            }
            if (!doClose) return
            try {
                memScoped {
                    val b = alloc<ByteVar>()
                    b.value = 1
                    write(wakeWriteFd, b.ptr, 1u)
                }
                shutdown(fd, SHUT_RDWR)
            } finally {
                releaseOp()
            }
        }

        override fun setNoDelay(noDelay: Boolean) {
            if (isUnix) return
            withActiveFd(Unit) {
                memScoped {
                    val flag = alloc<IntVar>()
                    flag.value = if (noDelay) 1 else 0
                    setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, flag.ptr, 4u)
                }
            }
        }

        override fun setKeepAlive(enable: Boolean, initialDelayMs: Long) {
            if (isUnix) return
            withActiveFd(Unit) {
                memScoped {
                    val flag = alloc<IntVar>()
                    flag.value = if (enable) 1 else 0
                    setsockopt(fd, SOL_SOCKET, SO_KEEPALIVE, flag.ptr, 4u)
                }
            }
        }
    }

    private fun enableNoSigPipe(fd: Int) = memScoped {
        val flag = alloc<IntVar>()
        flag.value = 1
        setsockopt(fd, SOL_SOCKET, SO_NOSIGPIPE, flag.ptr, 4u)
    }

    private fun posixError(syscall: String, err: Int, path: String? = null): KNodeSystemException {
        val msg = strerror(err)?.toKString() ?: "POSIX errno $err"
        val code = when (err) {
            2 -> "ENOENT"
            13 -> "EACCES"
            32 -> "EPIPE"
            48 -> "EADDRINUSE"
            49 -> "EADDRNOTAVAIL"
            54 -> "ECONNRESET"
            57 -> "ENOTCONN"
            60 -> "ETIMEDOUT"
            61 -> "ECONNREFUSED"
            63 -> "ENAMETOOLONG"
            else -> "POSIX_$err"
        }
        return KNodeSystemException(
            code = code,
            errno = -err,
            syscall = syscall,
            path = path,
            message = "$code: $msg, $syscall${if (path != null) ", '$path'" else ""}"
        )
    }

    private fun queryLocalSocketAddress(fd: Int): KNodeSocketAddress? = memScoped {
        val storage = alloc<sockaddr_storage>()
        val lenVar = alloc<socklen_tVar>()
        lenVar.value = sizeOf<sockaddr_storage>().convert()
        if (getsockname(fd, storage.ptr.reinterpret(), lenVar.ptr) != 0) return@memScoped null
        decodeSockAddr(storage.ptr.reinterpret(), lenVar.value, storage.ss_family.toInt())
    }

    private fun queryPeerSocketAddress(fd: Int): KNodeSocketAddress? = memScoped {
        val storage = alloc<sockaddr_storage>()
        val lenVar = alloc<socklen_tVar>()
        lenVar.value = sizeOf<sockaddr_storage>().convert()
        if (getpeername(fd, storage.ptr.reinterpret(), lenVar.ptr) != 0) return@memScoped null
        decodeSockAddr(storage.ptr.reinterpret(), lenVar.value, storage.ss_family.toInt())
    }

    private fun decodeSockAddr(sa: CPointer<sockaddr>, saLen: UInt, family: Int): KNodeSocketAddress? = memScoped {
        val hostBuf = allocArray<ByteVar>(128)
        val servBuf = allocArray<ByteVar>(16)
        val rc = getnameinfo(sa, saLen, hostBuf, 128u, servBuf, 16u, NI_NUMERICHOST or NI_NUMERICSERV)
        if (rc != 0) return@memScoped null
        KNodeSocketAddress(
            address = hostBuf.toKString(),
            family = if (family == AF_INET6) "IPv6" else "IPv4",
            port = servBuf.toKString().toIntOrNull() ?: 0
        )
    }
}
