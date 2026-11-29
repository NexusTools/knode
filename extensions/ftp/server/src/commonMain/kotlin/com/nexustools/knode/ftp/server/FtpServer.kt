package com.nexustools.knode.ftp.server

import com.nexustools.knode.api.KNodeNetModule
import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeTlsModule
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.ftp.common.FtpSecurityMode
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.modules.net.KNodeNet
import com.nexustools.knode.modules.tls.KNodeTls
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Asynchronous [KNodeEventEmitter]-based FTP/FTPS server running over `knode` `net` / `tls`.
 * Emits: `listening`, `connection`, `login`, `command`, `transferStart`, `transferComplete`, `error`, `close`.
 */
open class FtpServer(
    val options: FtpServerOptions = FtpServerOptions(),
    val authenticator: FtpAuthenticator = FtpAuthenticator { username, _, _ ->
        FtpAuthResult.success(username)
    },
    val filesystem: FtpFilesystem = InMemoryFtpFilesystem(),
    val eventLoop: KNodeEventLoop = KNodeEventLoop.current()
) : KNodeEventEmitter() {
    private val lock = KNodePlatformLock()
    private var underlyingServer: KNodeNetServer? = null
    private val sessions = linkedSetOf<FtpServerSession>()

    val activeSessions: Set<FtpServerSession>
        get() = lock.withLock { sessions.toSet() }

    val listening: Boolean
        get() = lock.withLock { underlyingServer?.listening == true }

    fun address(): KNodeSocketAddress? = lock.withLock { underlyingServer?.address() }

    private fun netModule(): KNodeNetModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.NET) as? KNodeNetModule) ?: KNodeNet

    private fun tlsModule(): KNodeTlsModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.TLS) as? KNodeTlsModule) ?: KNodeTls

    fun listen(): KNodePromise<KNodeSocketAddress> {
        val resolvers = KNodePromise.withResolvers<KNodeSocketAddress>(eventLoop)
        val server: KNodeNetServer = if (options.security == FtpSecurityMode.IMPLICIT_TLS) {
            tlsModule().createServer(options.tlsOptions) { tlsSock ->
                acceptIncoming(tlsSock)
            }
        } else {
            netModule().createServer { netSock ->
                acceptIncoming(netSock)
            }
        }
        server.maxConnections = options.maxConnections
        lock.withLock { underlyingServer = server }

        var resolved = false
        server.onListening {
            val addr = server.address() ?: KNodeSocketAddress(options.host, "IPv4", options.port)
            emit("listening", addr)
            if (!resolved) {
                resolved = true
                resolvers.resolve(addr)
            }
        }
        server.onError { err ->
            emit("error", err)
            if (!resolved) {
                resolved = true
                resolvers.reject(err)
            }
        }
        server.onClose {
            emit("close")
        }
        server.listen(KNodeNetListenOptions(port = options.port, host = options.host))
        return resolvers.promise
    }

    suspend fun listenAwait(): KNodeSocketAddress = listen().await()

    fun close(): KNodePromise<Unit> {
        val srv = lock.withLock {
            val s = underlyingServer
            underlyingServer = null
            s
        }
        val active = activeSessions
        val closePromises = active.map { it.close() }.toMutableList()
        srv?.let { closePromises.add(it.close()) }
        return if (closePromises.isEmpty()) {
            KNodePromise.resolve(Unit, eventLoop)
        } else {
            KNodePromise.all(closePromises, eventLoop).then { Unit }
        }
    }

    suspend fun closeAwait(): Unit = close().await()

    private fun acceptIncoming(socket: KNodeDuplex) {
        val session = FtpServerSession(
            initialSocket = socket,
            server = this,
            options = options,
            authenticator = authenticator,
            filesystem = filesystem,
            eventLoop = eventLoop
        )
        lock.withLock { sessions.add(session) }
        emit("connection", session)
        session.start()
    }

    internal fun onSessionClosed(session: FtpServerSession) {
        lock.withLock { sessions.remove(session) }
    }
}
