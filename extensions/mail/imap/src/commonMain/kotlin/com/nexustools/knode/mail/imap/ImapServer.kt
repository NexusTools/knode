package com.nexustools.knode.mail.imap

import com.nexustools.knode.api.KNodeNetModule
import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeTlsModule
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.mail.common.MailAuthProvider
import com.nexustools.knode.mail.common.MailSecurityMode
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.modules.net.KNodeNet
import com.nexustools.knode.modules.tls.KNodeTls
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Asynchronous [KNodeEventEmitter]-based IMAP4rev1 / IMAPS server supporting `STARTTLS`,
 * Implicit TLS, `LOGIN`/`AUTHENTICATE`, `UIDPLUS`, `APPEND`, and real-time `IDLE` notifications.
 */
open class ImapServer(
    val options: ImapServerOptions = ImapServerOptions(),
    val authProvider: MailAuthProvider = MailAuthProvider.inMemory(emptyMap()),
    val mailboxStore: ImapMailboxStore = InMemoryImapMailboxStore(),
    val eventLoop: KNodeEventLoop = KNodeEventLoop.current()
) : KNodeEventEmitter() {
    private val lock = KNodePlatformLock()
    private var server: KNodeNetServer? = null
    private val sessions = linkedSetOf<ImapServerSession>()

    val activeSessions: Set<ImapServerSession>
        get() = lock.withLock { sessions.toSet() }

    val listening: Boolean
        get() = lock.withLock { server?.listening == true }

    fun address(): KNodeSocketAddress? = lock.withLock { server?.address() }

    private fun netModule(): KNodeNetModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.NET) as? KNodeNetModule) ?: KNodeNet

    private fun tlsModule(): KNodeTlsModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.TLS) as? KNodeTlsModule) ?: KNodeTls

    fun listen(): KNodePromise<KNodeSocketAddress> {
        val resolvers = KNodePromise.withResolvers<KNodeSocketAddress>(eventLoop)
        val srv: KNodeNetServer = if (options.security == MailSecurityMode.IMPLICIT_TLS) {
            tlsModule().createServer(options.tlsOptions) { tlsSock -> acceptIncoming(tlsSock) }
        } else {
            netModule().createServer { netSock -> acceptIncoming(netSock) }
        }
        srv.maxConnections = options.maxConnections
        lock.withLock { server = srv }

        var settled = false
        srv.onListening {
            val addr = srv.address() ?: KNodeSocketAddress(options.host, "IPv4", options.port)
            emit("listening", addr)
            if (!settled) {
                settled = true
                resolvers.resolve(addr)
            }
        }
        srv.onError { err ->
            emit("error", err)
            if (!settled) {
                settled = true
                resolvers.reject(err)
            }
        }
        srv.onClose { emit("close") }
        srv.listen(KNodeNetListenOptions(port = options.port, host = options.host))
        return resolvers.promise
    }

    suspend fun listenAwait(): KNodeSocketAddress = listen().await()

    fun close(): KNodePromise<Unit> {
        val srv = lock.withLock {
            val s = server
            server = null
            s
        }
        val closeList = activeSessions.map { it.close() }.toMutableList()
        srv?.let { closeList.add(it.close()) }
        return if (closeList.isEmpty()) {
            KNodePromise.resolve(Unit, eventLoop)
        } else {
            KNodePromise.all(closeList, eventLoop).then { Unit }
        }
    }

    suspend fun closeAwait(): Unit = close().await()

    private fun acceptIncoming(sock: KNodeDuplex) {
        val session = ImapServerSession(
            initialSocket = sock,
            server = this,
            options = options,
            authProvider = authProvider,
            store = mailboxStore,
            eventLoop = eventLoop
        )
        lock.withLock { sessions.add(session) }
        emit("connection", session)
        session.start()
    }

    internal fun onSessionClosed(session: ImapServerSession) {
        lock.withLock { sessions.remove(session) }
    }
}
