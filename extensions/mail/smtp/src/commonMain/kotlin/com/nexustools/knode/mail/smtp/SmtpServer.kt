package com.nexustools.knode.mail.smtp

import com.nexustools.knode.api.KNodeNetModule
import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeTlsModule
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.mail.common.MailAuthMechanism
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
 * Asynchronous [KNodeEventEmitter]-based ESMTP / SMTPS server supporting `STARTTLS`,
 * Implicit TLS, SASL authentication, and streaming message delivery.
 */
open class SmtpServer(
    val options: SmtpServerOptions = SmtpServerOptions(),
    val authenticator: SmtpAuthenticator = SmtpAuthenticator { _, _, _ -> true },
    val deliveryHandler: SmtpDeliveryHandler = SmtpDeliveryHandler { _, _, _, _ ->
        SmtpResponse.single(250, "2.0.0 Ok: queued")
    },
    val eventLoop: KNodeEventLoop = KNodeEventLoop.current(),
    val recipientValidator: SmtpRecipientValidator? = null
) : KNodeEventEmitter() {
    private val lock = KNodePlatformLock()
    private var server: KNodeNetServer? = null
    private val sessions = linkedSetOf<SmtpServerSession>()

    val activeSessions: Set<SmtpServerSession>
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
        val session = SmtpServerSession(
            initialSocket = sock,
            server = this,
            options = options,
            authenticator = authenticator,
            deliveryHandler = deliveryHandler,
            eventLoop = eventLoop,
            recipientValidator = recipientValidator
        )
        lock.withLock { sessions.add(session) }
        emit("connection", session)
        session.start()
    }

    internal fun onSessionClosed(session: SmtpServerSession) {
        lock.withLock { sessions.remove(session) }
    }

    companion object {
        fun authenticatorFrom(provider: MailAuthProvider): SmtpAuthenticator =
            SmtpAuthenticator { mechanism, username, secret ->
                when (mechanism) {
                    MailAuthMechanism.PLAIN,
                    MailAuthMechanism.LOGIN -> provider.authenticatePlain(username, secret)
                    MailAuthMechanism.XOAUTH2 -> provider.authenticateOAuth2(username, secret)
                    MailAuthMechanism.CRAM_MD5 -> {
                        val parts = secret.split('\u0000', limit = 2)
                        val challenge = parts.getOrNull(0).orEmpty()
                        val providedHex = parts.getOrNull(1).orEmpty().lowercase()
                        val expectedPwd = provider.getPasswordForChallenge(username) ?: return@SmtpAuthenticator false
                        MailAuthMechanism.verifyCramMd5Digest(challenge, providedHex, expectedPwd)
                    }
                    else -> false
                }
            }
    }
}
