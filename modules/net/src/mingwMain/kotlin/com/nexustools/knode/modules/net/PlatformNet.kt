@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.net

import com.nexustools.knode.desktop.windows.Win32ErrorTranslator
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UIntVar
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
import platform.posix.AF_INET6
import platform.posix.INVALID_SOCKET
import platform.posix.SOCKET
import platform.posix.WSADATA
import platform.posix.sockaddr
import platform.posix.sockaddr_storage
import platform.windows.ADDRINFOA
import platform.windows.AF_INET
import platform.windows.AF_UNSPEC
import platform.windows.AI_NUMERICHOST
import platform.windows.AI_NUMERICSERV
import platform.windows.AI_PASSIVE
import platform.windows.CancelIoEx
import platform.windows.CloseHandle
import platform.windows.ConnectNamedPipe
import platform.windows.CreateEventW
import platform.windows.CreateFileW
import platform.windows.CreateNamedPipeW
import platform.windows.ERROR_BROKEN_PIPE
import platform.windows.ERROR_IO_PENDING
import platform.windows.ERROR_NO_DATA
import platform.windows.ERROR_PIPE_BUSY
import platform.windows.ERROR_PIPE_CONNECTED
import platform.windows.FALSE
import platform.windows.FILE_FLAG_OVERLAPPED
import platform.windows.FlushFileBuffers
import platform.windows.GENERIC_READ
import platform.windows.GENERIC_WRITE
import platform.windows.GetLastError
import platform.windows.GetOverlappedResult
import platform.windows.HANDLE
import platform.windows.HANDLEVar
import platform.windows.INFINITE
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.IPPROTO_TCP
import platform.windows.NI_NUMERICHOST
import platform.windows.NI_NUMERICSERV
import platform.windows.OPEN_EXISTING
import platform.windows.OVERLAPPED
import platform.windows.PIPE_ACCESS_DUPLEX
import platform.windows.PIPE_READMODE_BYTE
import platform.windows.PIPE_TYPE_BYTE
import platform.windows.PIPE_UNLIMITED_INSTANCES
import platform.windows.PIPE_WAIT
import platform.windows.ReadFile
import platform.windows.SOCK_STREAM
import platform.windows.SOL_SOCKET
import platform.windows.SO_KEEPALIVE
import platform.windows.SO_REUSEADDR
import platform.windows.SetEvent
import platform.windows.TRUE
import platform.windows.WAIT_OBJECT_0
import platform.windows.WSAGetLastError
import platform.windows.WSAStartup
import platform.windows.WaitForMultipleObjects
import platform.windows.WaitNamedPipeW
import platform.windows.WriteFile
import platform.windows.accept
import platform.windows.bind
import platform.windows.closesocket
import platform.windows.connect
import platform.windows.freeaddrinfo
import platform.windows.getaddrinfo
import platform.windows.getnameinfo
import platform.windows.getpeername
import platform.windows.getsockname
import platform.windows.listen
import platform.windows.recv
import platform.windows.send
import platform.windows.setsockopt
import platform.windows.shutdown
import platform.windows.socket

internal actual object PlatformNet {
    actual fun connectTcp(host: String, port: Int, options: KNodeNetConnectOptions): NetTransportConnection {
        ensureWsaInitialized()
        return memScoped {
        val hints = alloc<ADDRINFOA>()
        hints.ai_family = when (options.family) {
            4 -> AF_INET
            6 -> AF_INET6
            else -> AF_UNSPEC
        }
        hints.ai_socktype = SOCK_STREAM
        hints.ai_protocol = IPPROTO_TCP
        hints.ai_flags = AI_NUMERICSERV or (if (IpAddressValidator.isIP(host) != 0) AI_NUMERICHOST else 0)
        val resVar = alloc<CPointerVar<ADDRINFOA>>()
        val rc = getaddrinfo(host, port.toString(), hints.ptr, resVar.ptr)
        if (rc != 0) throw Win32ErrorTranslator.toSystemException("getaddrinfo", rc.toUInt())
        val head = resVar.value ?: throw KNodeException("Unable to resolve $host:$port", code = "EAI_NONAME")
        var sock: SOCKET = INVALID_SOCKET
        try {
            var cur = head
            var lastErr = 0u
            while (true) {
                val info = cur.pointed
                val s = socket(info.ai_family, info.ai_socktype, info.ai_protocol)
                if (s != INVALID_SOCKET) {
                    val localHost = options.localAddress
                    val localPort = options.localPort
                    if (localHost != null || localPort != null) {
                        bindLocal(s, info.ai_family, localHost ?: if (info.ai_family == AF_INET6) "::" else "0.0.0.0", localPort ?: 0)
                    }
                    if (connect(s, info.ai_addr, info.ai_addrlen.toInt()) == 0) {
                        sock = s
                        break
                    }
                    lastErr = WSAGetLastError().toUInt()
                    closesocket(s)
                } else {
                    lastErr = WSAGetLastError().toUInt()
                }
                val next = info.ai_next ?: break
                cur = next
            }
            if (sock == INVALID_SOCKET) {
                throw Win32ErrorTranslator.toSystemException("connect", lastErr)
            }
            val conn = Win32SocketConnection(sock)
            sock = INVALID_SOCKET
            conn
        } finally {
            freeaddrinfo(head)
            if (sock != INVALID_SOCKET) closesocket(sock)
        }
        }
    }

    actual fun connectIpc(path: String): NetTransportConnection {
        if (!isNamedPipePath(path)) {
            return connectWin32AfUnix(path)
        }
        val pipePath = normalizePipePath(path)
        while (true) {
            val handle = CreateFileW(
                lpFileName = pipePath,
                dwDesiredAccess = (GENERIC_READ.toUInt() or GENERIC_WRITE.toUInt()),
                dwShareMode = 0u,
                lpSecurityAttributes = null,
                dwCreationDisposition = OPEN_EXISTING.toUInt(),
                dwFlagsAndAttributes = FILE_FLAG_OVERLAPPED.toUInt(),
                hTemplateFile = null
            )
            if (handle != INVALID_HANDLE_VALUE && handle != null) {
                return Win32NamedPipeConnection(handle)
            }
            val err = GetLastError().toInt()
            if (err == ERROR_PIPE_BUSY) {
                if (WaitNamedPipeW(pipePath, 5000u) == 0) {
                    throw Win32ErrorTranslator.toSystemException("connect", GetLastError(), pipePath)
                }
                continue
            }
            throw Win32ErrorTranslator.toSystemException("connect", err.toUInt(), pipePath)
        }
    }

    actual fun listenTcp(options: KNodeNetListenOptions): NetTransportListener {
        ensureWsaInitialized()
        return memScoped {
        val hostStr = options.host ?: "0.0.0.0"
        val hints = alloc<ADDRINFOA>()
        hints.ai_family = when {
            ':' in hostStr -> AF_INET6
            options.ipv6Only -> AF_INET6
            else -> AF_UNSPEC
        }
        hints.ai_socktype = SOCK_STREAM
        hints.ai_protocol = IPPROTO_TCP
        hints.ai_flags = AI_PASSIVE or AI_NUMERICSERV or (if (IpAddressValidator.isIP(hostStr) != 0) AI_NUMERICHOST else 0)
        val resVar = alloc<CPointerVar<ADDRINFOA>>()
        val rc = getaddrinfo(hostStr, options.port.toString(), hints.ptr, resVar.ptr)
        if (rc != 0) throw Win32ErrorTranslator.toSystemException("getaddrinfo", rc.toUInt())
        val head = resVar.value ?: throw KNodeException("Invalid listen address $hostStr", code = "EINVAL")
        var sock: SOCKET = INVALID_SOCKET
        try {
            val info = head.pointed
            sock = socket(info.ai_family, info.ai_socktype, info.ai_protocol)
            if (sock == INVALID_SOCKET) {
                throw Win32ErrorTranslator.toSystemException("socket", WSAGetLastError().toUInt())
            }
            val reuseVar = alloc<IntVar>()
            reuseVar.value = if (!options.exclusive) 1 else 0
            setsockopt(sock, SOL_SOCKET, SO_REUSEADDR, reuseVar.ptr.reinterpret(), 4)
            if (info.ai_family == AF_INET6 && options.ipv6Only) {
                val v6Var = alloc<IntVar>()
                v6Var.value = 1
                setsockopt(sock, WIN32_IPPROTO_IPV6, WIN32_IPV6_V6ONLY, v6Var.ptr.reinterpret(), 4)
            }
            if (bind(sock, info.ai_addr, info.ai_addrlen.toInt()) != 0) {
                throw Win32ErrorTranslator.toSystemException("bind", WSAGetLastError().toUInt())
            }
            if (listen(sock, options.backlog.coerceAtLeast(1)) != 0) {
                throw Win32ErrorTranslator.toSystemException("listen", WSAGetLastError().toUInt())
            }
            val bound = queryLocalSocketAddress(sock) ?: KNodeSocketAddress(
                address = hostStr,
                family = if (info.ai_family == AF_INET6) "IPv6" else "IPv4",
                port = options.port
            )
            val listener = Win32TcpListener(sock, bound)
            sock = INVALID_SOCKET
            listener
        } finally {
            freeaddrinfo(head)
            if (sock != INVALID_SOCKET) closesocket(sock)
        }
        }
    }

    actual fun listenIpc(path: String, backlog: Int): NetTransportListener {
        if (!isNamedPipePath(path)) {
            return listenWin32AfUnix(path, backlog)
        }
        val pipePath = normalizePipePath(path)
        return Win32NamedPipeListener(pipePath)
    }

    private fun connectWin32AfUnix(path: String): NetTransportConnection {
        ensureWsaInitialized()
        return memScoped {
        val pathBytes = path.encodeToByteArray()
        if (pathBytes.size > 107) {
            throw KNodeException("UNIX socket path too long: $path", code = "ENAMETOOLONG")
        }
        val s = socket(WIN32_AF_UNIX, SOCK_STREAM, 0)
        if (s == INVALID_SOCKET) {
            throw Win32ErrorTranslator.toSystemException("socket", WSAGetLastError().toUInt(), path)
        }
        try {
            val raw = allocArray<ByteVar>(110)
            for (i in 0 until 110) raw[i] = 0
            raw[0] = (WIN32_AF_UNIX and 0xFF).toByte()
            raw[1] = ((WIN32_AF_UNIX ushr 8) and 0xFF).toByte()
            for (i in pathBytes.indices) raw[2 + i] = pathBytes[i]
            val addrLen = 2 + pathBytes.size + 1
            if (connect(s, raw.reinterpret(), addrLen) != 0) {
                throw Win32ErrorTranslator.toSystemException("connect", WSAGetLastError().toUInt(), path)
            }
            Win32SocketConnection(s, isIpc = true)
        } catch (err: Throwable) {
            closesocket(s)
            throw err
        }
        }
    }

    private fun listenWin32AfUnix(path: String, backlog: Int): NetTransportListener {
        ensureWsaInitialized()
        return memScoped {
        val pathBytes = path.encodeToByteArray()
        if (pathBytes.size > 107) {
            throw KNodeException("UNIX socket path too long: $path", code = "ENAMETOOLONG")
        }
        platform.windows.DeleteFileW(path)
        val s = socket(WIN32_AF_UNIX, SOCK_STREAM, 0)
        if (s == INVALID_SOCKET) {
            throw Win32ErrorTranslator.toSystemException("socket", WSAGetLastError().toUInt(), path)
        }
        try {
            val raw = allocArray<ByteVar>(110)
            for (i in 0 until 110) raw[i] = 0
            raw[0] = (WIN32_AF_UNIX and 0xFF).toByte()
            raw[1] = ((WIN32_AF_UNIX ushr 8) and 0xFF).toByte()
            for (i in pathBytes.indices) raw[2 + i] = pathBytes[i]
            val addrLen = 2 + pathBytes.size + 1
            if (bind(s, raw.reinterpret(), addrLen) != 0) {
                throw Win32ErrorTranslator.toSystemException("bind", WSAGetLastError().toUInt(), path)
            }
            if (listen(s, backlog.coerceAtLeast(1)) != 0) {
                throw Win32ErrorTranslator.toSystemException("listen", WSAGetLastError().toUInt(), path)
            }
            Win32TcpListener(
                listenSock = s,
                boundAddress = KNodeSocketAddress(address = path, family = "UNIX", port = 0),
                isIpc = true,
                unlinkIpcPath = path
            )
        } catch (err: Throwable) {
            closesocket(s)
            throw err
        }
        }
    }

    private fun bindLocal(sock: SOCKET, family: Int, host: String, port: Int) = memScoped {
        val hints = alloc<ADDRINFOA>()
        hints.ai_family = family
        hints.ai_socktype = SOCK_STREAM
        hints.ai_protocol = IPPROTO_TCP
        hints.ai_flags = AI_NUMERICSERV or (if (IpAddressValidator.isIP(host) != 0) AI_NUMERICHOST else 0)
        val resVar = alloc<CPointerVar<ADDRINFOA>>()
        val rc = getaddrinfo(host, port.toString(), hints.ptr, resVar.ptr)
        if (rc != 0) throw Win32ErrorTranslator.toSystemException("bind", rc.toUInt())
        val head = resVar.value ?: return@memScoped
        try {
            val info = head.pointed
            if (bind(sock, info.ai_addr, info.ai_addrlen.toInt()) != 0) {
                throw Win32ErrorTranslator.toSystemException("bind", WSAGetLastError().toUInt())
            }
        } finally {
            freeaddrinfo(head)
        }
    }

    private class Win32TcpListener(
        private val listenSock: SOCKET,
        override val boundAddress: KNodeSocketAddress,
        private val isIpc: Boolean = false,
        private val unlinkIpcPath: String? = null
    ) : NetTransportListener {
        private val closeLock = KNodePlatformLock()
        private var closed = false

        override fun acceptNext(): NetTransportConnection? = memScoped {
            val storage = alloc<sockaddr_storage>()
            val lenVar = alloc<IntVar>()
            lenVar.value = sizeOf<sockaddr_storage>().toInt()
            val client = accept(listenSock, storage.ptr.reinterpret(), lenVar.ptr)
            if (client == INVALID_SOCKET) {
                if (closeLock.withLock { closed }) return@memScoped null
                val err = WSAGetLastError().toUInt()
                if (err.toInt() == 10004 || err.toInt() == 10038) return@memScoped null
                throw Win32ErrorTranslator.toSystemException("accept", err)
            }
            Win32SocketConnection(client, isIpc = isIpc)
        }

        override fun close() {
            val doClose = closeLock.withLock {
                if (closed) false else {
                    closed = true
                    true
                }
            }
            if (doClose) {
                closesocket(listenSock)
                if (unlinkIpcPath != null) {
                    platform.windows.DeleteFileW(unlinkIpcPath)
                }
            }
        }
    }

    private class Win32SocketConnection(
        private val sock: SOCKET,
        private val isIpc: Boolean = false
    ) : NetTransportConnection {
        private val closeLock = KNodePlatformLock()
        private var closed = false

        override val localAddress: String?
            get() = if (isIpc || closeLock.withLock { closed }) null else queryLocalSocketAddress(sock)?.address

        override val localPort: Int?
            get() = if (isIpc || closeLock.withLock { closed }) null else queryLocalSocketAddress(sock)?.port

        override val remoteAddress: String?
            get() = if (isIpc || closeLock.withLock { closed }) null else queryPeerSocketAddress(sock)?.address

        override val remotePort: Int?
            get() = if (isIpc || closeLock.withLock { closed }) null else queryPeerSocketAddress(sock)?.port

        override val remoteFamily: String?
            get() = if (isIpc) "UNIX" else if (closeLock.withLock { closed }) null else queryPeerSocketAddress(sock)?.family

        override fun readChunk(maxBytes: Int): ByteArray? {
            val buf = ByteArray(maxBytes.coerceAtLeast(1024))
            val n = buf.usePinned { pin ->
                recv(sock, pin.addressOf(0), buf.size, 0)
            }
            if (n == 0) return null
            if (n < 0) {
                if (closeLock.withLock { closed }) return null
                val err = WSAGetLastError().toInt()
                if (err == 10004 || err == 10038 || err == 10053) return null
                throw Win32ErrorTranslator.toSystemException("recv", err.toUInt())
            }
            return buf.copyOf(n)
        }

        override fun writeBytes(data: ByteArray) {
            if (data.isEmpty()) return
            var offset = 0
            data.usePinned { pin ->
                while (offset < data.size) {
                    val sent = send(sock, pin.addressOf(offset), data.size - offset, 0)
                    if (sent <= 0) {
                        throw Win32ErrorTranslator.toSystemException("send", WSAGetLastError().toUInt())
                    }
                    offset += sent
                }
            }
        }

        override fun shutdownWrite() {
            if (!closeLock.withLock { closed }) {
                shutdown(sock, WIN32_SD_SEND)
            }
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

        override fun setNoDelay(noDelay: Boolean) {
            if (isIpc || closeLock.withLock { closed }) return
            memScoped {
                val flag = alloc<IntVar>()
                flag.value = if (noDelay) 1 else 0
                setsockopt(sock, IPPROTO_TCP, WIN32_TCP_NODELAY, flag.ptr.reinterpret(), 4)
            }
        }

        override fun setKeepAlive(enable: Boolean, initialDelayMs: Long) {
            if (isIpc || closeLock.withLock { closed }) return
            memScoped {
                val flag = alloc<IntVar>()
                flag.value = if (enable) 1 else 0
                setsockopt(sock, SOL_SOCKET, SO_KEEPALIVE, flag.ptr.reinterpret(), 4)
            }
        }
    }

    private class Win32NamedPipeListener(
        private val pipePath: String
    ) : NetTransportListener {
        private val closeLock = KNodePlatformLock()
        private var closed = false
        private var activeWaiters = 0
        private var handlesClosed = false
        private val closeEvent: HANDLE = CreateEventW(null, TRUE, FALSE, null)
            ?: throw Win32ErrorTranslator.toSystemException("CreateEventW", GetLastError(), pipePath)
        private val connectEvent: HANDLE = CreateEventW(null, TRUE, FALSE, null)
            ?: throw Win32ErrorTranslator.toSystemException("CreateEventW", GetLastError(), pipePath)

        override val boundAddress: KNodeSocketAddress =
            KNodeSocketAddress(address = pipePath, family = "PIPE", port = 0)

        init {
            // Validate initial pipe server creation synchronously so listen errors surface immediately.
            val probe = createPipeInstance()
            CloseHandle(probe)
        }

        private fun createPipeInstance(): HANDLE {
            val handle = CreateNamedPipeW(
                lpName = pipePath,
                dwOpenMode = (PIPE_ACCESS_DUPLEX.toUInt() or FILE_FLAG_OVERLAPPED.toUInt()),
                dwPipeMode = (PIPE_TYPE_BYTE.toUInt() or PIPE_READMODE_BYTE.toUInt() or PIPE_WAIT.toUInt()),
                nMaxInstances = PIPE_UNLIMITED_INSTANCES.toUInt(),
                nOutBufferSize = 65536u,
                nInBufferSize = 65536u,
                nDefaultTimeOut = 0u,
                lpSecurityAttributes = null
            )
            if (handle == null || handle == INVALID_HANDLE_VALUE) {
                throw Win32ErrorTranslator.toSystemException("CreateNamedPipeW", GetLastError(), pipePath)
            }
            return handle
        }

        private fun maybeCloseEvents() {
            val closeNow = closeLock.withLock {
                if (closed && activeWaiters == 0 && !handlesClosed) {
                    handlesClosed = true
                    true
                } else {
                    false
                }
            }
            if (closeNow) {
                CloseHandle(closeEvent)
                CloseHandle(connectEvent)
            }
        }

        override fun acceptNext(): NetTransportConnection? = memScoped {
            val acquired = closeLock.withLock {
                if (closed) false else {
                    activeWaiters++
                    true
                }
            }
            if (!acquired) return@memScoped null
            try {
                val pipe = createPipeInstance()
                val ov = alloc<OVERLAPPED>()
                ov.hEvent = connectEvent
                platform.windows.ResetEvent(connectEvent)
                val ok = ConnectNamedPipe(pipe, ov.ptr)
                if (ok != 0) {
                    return@memScoped Win32NamedPipeConnection(pipe)
                }
                val err = GetLastError().toInt()
                when (err) {
                    ERROR_PIPE_CONNECTED -> return@memScoped Win32NamedPipeConnection(pipe)
                    ERROR_IO_PENDING -> {
                        val handles = allocArray<HANDLEVar>(2)
                        handles[0] = connectEvent
                        handles[1] = closeEvent
                        val waitRes = WaitForMultipleObjects(2u, handles, FALSE, INFINITE)
                        if (waitRes == WAIT_OBJECT_0.toUInt()) {
                            val transferred = alloc<UIntVar>()
                            val ovOk = GetOverlappedResult(pipe, ov.ptr, transferred.ptr, FALSE)
                            if (ovOk == 0) {
                                CloseHandle(pipe)
                                if (closeLock.withLock { closed }) return@memScoped null
                                throw Win32ErrorTranslator.toSystemException("ConnectNamedPipe", GetLastError(), pipePath)
                            }
                            return@memScoped Win32NamedPipeConnection(pipe)
                        }
                        CancelIoEx(pipe, ov.ptr)
                        CloseHandle(pipe)
                        return@memScoped null
                    }
                    else -> {
                        CloseHandle(pipe)
                        if (closeLock.withLock { closed }) return@memScoped null
                        throw Win32ErrorTranslator.toSystemException("ConnectNamedPipe", err.toUInt(), pipePath)
                    }
                }
            } finally {
                closeLock.withLock { activeWaiters-- }
                maybeCloseEvents()
            }
        }

        override fun close() {
            val doClose = closeLock.withLock {
                if (closed) false else {
                    closed = true
                    true
                }
            }
            if (doClose) {
                SetEvent(closeEvent)
                maybeCloseEvents()
            }
        }
    }

    private class Win32NamedPipeConnection(
        private val handle: HANDLE
    ) : NetTransportConnection {
        private val closeLock = KNodePlatformLock()
        private var closed = false
        private var activeWaiters = 0
        private var handlesClosed = false
        private val closeEvent: HANDLE = CreateEventW(null, TRUE, FALSE, null)
            ?: throw Win32ErrorTranslator.toSystemException("CreateEventW", GetLastError())
        private val readEvent: HANDLE = CreateEventW(null, TRUE, FALSE, null)
            ?: throw Win32ErrorTranslator.toSystemException("CreateEventW", GetLastError())
        private val writeEvent: HANDLE = CreateEventW(null, TRUE, FALSE, null)
            ?: throw Win32ErrorTranslator.toSystemException("CreateEventW", GetLastError())

        override val localAddress: String? get() = null
        override val localPort: Int? get() = null
        override val remoteAddress: String? get() = null
        override val remotePort: Int? get() = null
        override val remoteFamily: String? get() = "PIPE"

        private fun maybeCloseHandles() {
            val closeNow = closeLock.withLock {
                if (closed && activeWaiters == 0 && !handlesClosed) {
                    handlesClosed = true
                    true
                } else {
                    false
                }
            }
            if (closeNow) {
                CloseHandle(handle)
                CloseHandle(closeEvent)
                CloseHandle(readEvent)
                CloseHandle(writeEvent)
            }
        }

        override fun readChunk(maxBytes: Int): ByteArray? = memScoped {
            val acquired = closeLock.withLock {
                if (closed) false else {
                    activeWaiters++
                    true
                }
            }
            if (!acquired) return@memScoped null
            try {
                val buf = ByteArray(maxBytes.coerceAtLeast(1024))
                val ov = alloc<OVERLAPPED>()
                ov.hEvent = readEvent
                platform.windows.ResetEvent(readEvent)
                val bytesRead = alloc<UIntVar>()
                val ok = buf.usePinned { pin ->
                    ReadFile(handle, pin.addressOf(0), buf.size.toUInt(), bytesRead.ptr, ov.ptr)
                }
                if (ok != 0) {
                    val n = bytesRead.value.toInt()
                    return@memScoped if (n <= 0) null else buf.copyOf(n)
                }
                val err = GetLastError().toInt()
                if (err == ERROR_BROKEN_PIPE || err == ERROR_NO_DATA) {
                    return@memScoped null
                }
                if (err != ERROR_IO_PENDING) {
                    if (closeLock.withLock { closed }) return@memScoped null
                    throw Win32ErrorTranslator.toSystemException("ReadFile", err.toUInt())
                }
                val handles = allocArray<HANDLEVar>(2)
                handles[0] = readEvent
                handles[1] = closeEvent
                val waitRes = WaitForMultipleObjects(2u, handles, FALSE, INFINITE)
                if (waitRes != WAIT_OBJECT_0.toUInt()) {
                    CancelIoEx(handle, ov.ptr)
                    return@memScoped null
                }
                val transferred = alloc<UIntVar>()
                val ovOk = GetOverlappedResult(handle, ov.ptr, transferred.ptr, FALSE)
                if (ovOk == 0) {
                    val ovErr = GetLastError().toInt()
                    if (ovErr == ERROR_BROKEN_PIPE || ovErr == ERROR_NO_DATA || closeLock.withLock { closed }) {
                        return@memScoped null
                    }
                    throw Win32ErrorTranslator.toSystemException("ReadFile", ovErr.toUInt())
                }
                val n = transferred.value.toInt()
                if (n <= 0) null else buf.copyOf(n)
            } finally {
                closeLock.withLock { activeWaiters-- }
                maybeCloseHandles()
            }
        }

        override fun writeBytes(data: ByteArray) {
            if (data.isEmpty()) return
            memScoped {
                var offset = 0
                while (offset < data.size) {
                    val acquired = closeLock.withLock {
                        if (closed) false else {
                            activeWaiters++
                            true
                        }
                    }
                    if (!acquired) {
                        throw Win32ErrorTranslator.toSystemException("WriteFile", ERROR_BROKEN_PIPE.toUInt())
                    }
                    try {
                        val ov = alloc<OVERLAPPED>()
                        ov.hEvent = writeEvent
                        platform.windows.ResetEvent(writeEvent)
                        val written = alloc<UIntVar>()
                        val ok = data.usePinned { pin ->
                            WriteFile(handle, pin.addressOf(offset), (data.size - offset).toUInt(), written.ptr, ov.ptr)
                        }
                        val step = if (ok != 0) {
                            written.value.toInt()
                        } else {
                            val err = GetLastError().toInt()
                            if (err != ERROR_IO_PENDING) {
                                throw Win32ErrorTranslator.toSystemException("WriteFile", err.toUInt())
                            }
                            val transferred = alloc<UIntVar>()
                            val ovOk = GetOverlappedResult(handle, ov.ptr, transferred.ptr, TRUE)
                            if (ovOk == 0) {
                                throw Win32ErrorTranslator.toSystemException("WriteFile", GetLastError())
                            }
                            transferred.value.toInt()
                        }
                        if (step <= 0) {
                            throw Win32ErrorTranslator.toSystemException("WriteFile", ERROR_BROKEN_PIPE.toUInt())
                        }
                        offset += step
                    } finally {
                        closeLock.withLock { activeWaiters-- }
                        maybeCloseHandles()
                    }
                }
            }
        }

        override fun shutdownWrite() {
            val acquired = closeLock.withLock {
                if (closed) false else {
                    activeWaiters++
                    true
                }
            }
            if (!acquired) return
            try {
                // Win32 Named Pipes do not support unidirectional write half-close while preserving reads;
                // flush buffered outbound bytes to the peer instead.
                FlushFileBuffers(handle)
            } finally {
                closeLock.withLock { activeWaiters-- }
                maybeCloseHandles()
            }
        }

        override fun close() {
            val doClose = closeLock.withLock {
                if (closed) false else {
                    closed = true
                    true
                }
            }
            if (doClose) {
                SetEvent(closeEvent)
                CancelIoEx(handle, null)
                maybeCloseHandles()
            }
        }

        override fun setNoDelay(noDelay: Boolean) {}

        override fun setKeepAlive(enable: Boolean, initialDelayMs: Long) {}
    }

    private const val WIN32_AF_UNIX = 1
    private const val WIN32_SD_SEND = 1
    private const val WIN32_TCP_NODELAY = 1
    private const val WIN32_IPPROTO_IPV6 = 41
    private const val WIN32_IPV6_V6ONLY = 27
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

    private fun isNamedPipePath(path: String): Boolean {
        val slashNorm = path.replace('/', '\\')
        return slashNorm.startsWith("\\\\.\\pipe\\", ignoreCase = true) ||
            slashNorm.startsWith("\\\\?\\pipe\\", ignoreCase = true)
    }

    private fun normalizePipePath(path: String): String {
        val slashNorm = path.replace('/', '\\')
        return when {
            slashNorm.startsWith("\\\\.\\pipe\\", ignoreCase = true) -> slashNorm
            slashNorm.startsWith("\\\\?\\pipe\\", ignoreCase = true) -> slashNorm
            slashNorm.startsWith("\\") -> "\\\\.\\pipe$slashNorm"
            else -> "\\\\.\\pipe\\$slashNorm"
        }
    }

    private fun queryLocalSocketAddress(sock: SOCKET): KNodeSocketAddress? = memScoped {
        val storage = alloc<sockaddr_storage>()
        val lenVar = alloc<IntVar>()
        lenVar.value = sizeOf<sockaddr_storage>().toInt()
        if (getsockname(sock, storage.ptr.reinterpret(), lenVar.ptr) != 0) return@memScoped null
        decodeSockAddr(storage.ptr.reinterpret(), lenVar.value, storage.ss_family.toInt())
    }

    private fun queryPeerSocketAddress(sock: SOCKET): KNodeSocketAddress? = memScoped {
        val storage = alloc<sockaddr_storage>()
        val lenVar = alloc<IntVar>()
        lenVar.value = sizeOf<sockaddr_storage>().toInt()
        if (getpeername(sock, storage.ptr.reinterpret(), lenVar.ptr) != 0) return@memScoped null
        decodeSockAddr(storage.ptr.reinterpret(), lenVar.value, storage.ss_family.toInt())
    }

    private fun decodeSockAddr(sa: CPointer<sockaddr>, saLen: Int, family: Int): KNodeSocketAddress? = memScoped {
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
