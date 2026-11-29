package com.nexustools.knode.mail.pop3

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
 * Asynchronous [KNodeEventEmitter]-based RFC 1939 / 2449 / 2595 POP3 / POP3S server
 * supporting `STLS`, `CAPA`, `USER`/`PASS`, `APOP`, `AUTH`, `STAT`, `LIST`, `UIDL`,
 * `RETR`, `TOP`, `DELE`, `RSET`, `NOOP`, and transactional `QUIT`.
 */
open class Pop3Server(
    val options: Pop3ServerOptions = Pop3ServerOptions(),
    val authProvider: MailAuthProvider = MailAuthProvider.inMemory(emptyMap()),
    val mailboxStore: Pop3MailboxStore = InMemoryPop3MailboxStore(),
    val eventLoop: KNodeEventLoop = KNodeEventLoop.current()
) : KNodeEventEmitter() {
    private val lock = KNodePlatformLock()
    private var server: KNodeNetServer? = null
    private val sessions = linkedSetOf<Pop3ServerSession>()

    val activeSessions: Set<Pop3ServerSession>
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

    private fun acceptIncoming(socket: KNodeDuplex) {
        val session = Pop3ServerSession(
            initialSocket = socket,
            server = this,
            options = options,
            authProvider = authProvider,
            mailboxStore = mailboxStore,
            eventLoop = eventLoop
        )
        lock.withLock { sessions.add(session) }
        emit("session", session)
        session.start()
    }

    internal fun onSessionClosed(session: Pop3ServerSession) {
        lock.withLock { sessions.remove(session) }
    }
}
