package com.nexustools.knode.mail.pop3

import com.nexustools.knode.api.KNodeNetModule
import com.nexustools.knode.api.KNodeTlsModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.mail.common.MailAuthMechanism
import com.nexustools.knode.mail.common.MailException
import com.nexustools.knode.mail.common.MailMessage
import com.nexustools.knode.mail.common.MailSecurityMode
import com.nexustools.knode.mail.common.MimeParser
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.modules.net.KNodeNet
import com.nexustools.knode.modules.stream.Readable
import com.nexustools.knode.modules.tls.KNodeTls
import com.nexustools.knode.modules.tls.KNodeTlsUpgrade
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.promise.KNodePromiseResolvers
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Promise- and coroutine-first RFC 1939 / 2449 / 2595 POP3 / POP3S client supporting
 * `STLS` in-place TLS upgrade and Implicit POP3S, `CAPA`, `USER`/`PASS`, `APOP`,
 * SASL `AUTH` (`PLAIN`/`LOGIN`/`CRAM-MD5`/`XOAUTH2`), `STAT`, `LIST`, `UIDL`,
 * streaming and buffered `RETR` with dot-unstuffing, `TOP`, `DELE`, `RSET`, `NOOP`, and `QUIT`.
 */
open class Pop3Client(
    val options: Pop3ClientOptions = Pop3ClientOptions(),
    val eventLoop: KNodeEventLoop = KNodeEventLoop.current()
) : KNodeEventEmitter() {
    data class StatResult(
        val messageCount: Int,
        val totalOctets: Int
    )

    data class ListEntry(
        val messageNumber: Int,
        val sizeOctets: Int
    )

    data class UidlEntry(
        val messageNumber: Int,
        val uid: String
    )

    private class PendingWireOp(
        val wireLine: String?,
        val commandLabel: String,
        val expectMultiline: Boolean,
        val allowContinuation: Boolean = false,
        val pauseOnOk: Boolean = false,
        val onBodyChunk: ((ByteArray) -> Unit)? = null,
        val resolvers: KNodePromiseResolvers<Pop3Response>
    )

    private class BodyReadable(
        options: KNodeStreamOptions = KNodeStreamOptions(autoDestroy = true)
    ) : Readable(options) {
        fun emitChunk(bytes: ByteArray) {
            if (bytes.isNotEmpty()) {
                push(KNodeBuffer.wrap(bytes))
            }
        }

        fun completeEnd() {
            push(null)
        }

        fun failStream(error: Throwable) {
            destroy(error)
        }
    }

    private val lock = KNodePlatformLock()
    private val wireQueue = ArrayDeque<PendingWireOp>()
    private var activeOp: PendingWireOp? = null
    private val lineBuffer = mutableListOf<Byte>()
    private val leftoverTlsBytes = mutableListOf<Byte>()

    private var readingMultilineBody = false
    private var pausedForTlsUpgrade = false
    private var multilineStatusText = ""
    private val multilineLines = mutableListOf<String>()
    private val multilineRawChunks = mutableListOf<ByteArray>()

    private var transport: KNodeDuplex? = null
    private val transportDisposables = mutableListOf<KNodeDisposable>()
    private var connectedFlag = false
    private var tlsActiveFlag = false
    private var serverGreeting: Pop3Response? = null
    private var apopTimestampToken: String? = null
    private var capabilitySet: Set<String> = emptySet()
    private var saslMechanisms: Set<MailAuthMechanism> = emptySet()
    private var activeAuthLock = false
    private val authWaiters = ArrayDeque<() -> Unit>()

    val isConnected: Boolean
        get() = lock.withLock { connectedFlag }

    val isTlsActive: Boolean
        get() = lock.withLock { tlsActiveFlag }

    val greeting: Pop3Response?
        get() = lock.withLock { serverGreeting }

    val apopTimestamp: String?
        get() = lock.withLock { apopTimestampToken }

    val capabilities: Set<String>
        get() = lock.withLock { capabilitySet }

    val supportedAuthMechanisms: Set<MailAuthMechanism>
        get() = lock.withLock { saslMechanisms }

    private fun netModule(): KNodeNetModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.NET) as? KNodeNetModule) ?: KNodeNet

    private fun tlsModule(): KNodeTlsModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.TLS) as? KNodeTlsModule) ?: KNodeTls

    fun connect(): KNodePromise<Pop3Response> {
        val greetingResolvers = KNodePromise.withResolvers<Pop3Response>(eventLoop)
        lock.withLock {
            wireQueue.clear()
            activeOp = PendingWireOp(
                wireLine = null,
                commandLabel = "GREETING",
                expectMultiline = false,
                resolvers = greetingResolvers
            )
            pausedForTlsUpgrade = false
            readingMultilineBody = false
            lineBuffer.clear()
            leftoverTlsBytes.clear()
        }

        val openPromise = if (options.security == MailSecurityMode.IMPLICIT_TLS) {
            connectImplicitTls()
        } else {
            connectPlainTcp()
        }

        return openPromise.thenCompose { sock ->
            attachTransport(sock)
            if (options.security == MailSecurityMode.IMPLICIT_TLS) {
                lock.withLock { tlsActiveFlag = true }
            }
            greetingResolvers.promise.thenCompose { greetingResp ->
                if (!greetingResp.isOk) {
                    throw MailException("POP3 server rejected connection: ${greetingResp.statusText}", command = "GREETING")
                }
                lock.withLock {
                    serverGreeting = greetingResp
                    apopTimestampToken = greetingResp.extractApopTimestamp()
                }
                refreshCapabilitiesBestEffort().thenCompose { caps ->
                    val shouldStartTls = !isTlsActive && (
                        options.security == MailSecurityMode.STARTTLS_REQUIRED ||
                            (options.security == MailSecurityMode.STARTTLS_OPTIONAL && "STLS" in caps)
                        )
                    if (shouldStartTls) {
                        if ("STLS" !in caps && options.security == MailSecurityMode.STARTTLS_REQUIRED) {
                            throw MailException("POP3 server does not advertise STLS capability", command = "STLS")
                        }
                        stls().thenCompose { refreshCapabilitiesBestEffort() }
                    } else {
                        KNodePromise.resolve(caps, eventLoop)
                    }
                }.thenCompose {
                    val user = options.username
                    if (user != null && (options.password != null || options.accessToken != null)) {
                        autoAuthenticate(user, options.password, options.accessToken).then { greetingResp }
                    } else {
                        KNodePromise.resolve(greetingResp, eventLoop)
                    }
                }
            }
        }
    }

    suspend fun connectAwait(): Pop3Response = connect().await()

    fun capa(): KNodePromise<Set<String>> =
        enqueueCommand("CAPA", "CAPA", expectMultiline = true).then { resp ->
            ensureOk(resp, "CAPA")
            parseCapabilities(resp.lines)
        }

    suspend fun capaAwait(): Set<String> = capa().await()

    fun stls(): KNodePromise<Unit> =
        enqueueCommand("STLS", "STLS", expectMultiline = false, pauseOnOk = true).thenCompose { resp ->
            ensureOk(resp, "STLS")
            val rawSock = lock.withLock { transport }
                ?: throw MailException("POP3 socket closed before STLS", command = "STLS")
            detachTransport()
            val leftover = drainLeftoverBytes()
            KNodeTlsUpgrade.upgradeClient(
                socket = rawSock,
                initialBufferedBytes = leftover,
                tlsOptions = options.tlsOptions.copy(
                    port = options.port,
                    host = options.host,
                    servername = options.tlsOptions.servername ?: options.host
                ),
                eventLoop = eventLoop
            ).then { upgraded ->
                lock.withLock {
                    tlsActiveFlag = true
                    pausedForTlsUpgrade = false
                }
                attachTransport(upgraded)
            }
        }

    suspend fun stlsAwait(): Unit = stls().await()

    fun user(username: String): KNodePromise<Pop3Response> =
        enqueueCommand("USER $username", "USER", expectMultiline = false).then { resp ->
            ensureOk(resp, "USER")
            resp
        }

    suspend fun userAwait(username: String): Pop3Response = user(username).await()

    fun pass(password: String): KNodePromise<Pop3Response> =
        enqueueCommand("PASS $password", "PASS", expectMultiline = false).then { resp ->
            ensureOk(resp, "PASS")
            resp
        }

    suspend fun passAwait(password: String): Pop3Response = pass(password).await()

    fun login(username: String, password: String): KNodePromise<Pop3Response> =
        withCommandGate {
            enqueueDirectUnchecked("USER $username", "USER", expectMultiline = false).thenCompose { userResp ->
                ensureOk(userResp, "USER")
                enqueueDirectUnchecked("PASS $password", "PASS", expectMultiline = false).then { passResp ->
                    ensureOk(passResp, "PASS")
                    passResp
                }
            }
        }

    suspend fun loginAwait(username: String, password: String): Pop3Response = login(username, password).await()

    fun apop(username: String, password: String): KNodePromise<Pop3Response> {
        val ts = lock.withLock { apopTimestampToken }
            ?: return KNodePromise.reject(MailException("POP3 server greeting did not include an APOP timestamp", command = "APOP"), eventLoop)
        val digest = MailAuthMechanism.computeApopDigest(ts, password)
        return enqueueCommand("APOP $username $digest", "APOP", expectMultiline = false).then { resp ->
            ensureOk(resp, "APOP")
            resp
        }
    }

    suspend fun apopAwait(username: String, password: String): Pop3Response = apop(username, password).await()

    fun authenticate(
        username: String,
        password: String? = null,
        accessToken: String? = null,
        preferred: List<MailAuthMechanism> = options.authMechanisms
    ): KNodePromise<Pop3Response> {
        val supported = lock.withLock { saslMechanisms }
        val chosen = preferred.firstOrNull { mech ->
            val hasCred = when (mech) {
                MailAuthMechanism.XOAUTH2 -> accessToken != null
                MailAuthMechanism.APOP -> password != null && apopTimestampToken != null
                else -> password != null
            }
            hasCred && (mech == MailAuthMechanism.APOP || supported.isEmpty() || mech in supported)
        } ?: return KNodePromise.reject(
            MailException("No compatible POP3 AUTH mechanism available (server=$supported)", command = "AUTH"),
            eventLoop
        )

        if (chosen == MailAuthMechanism.APOP) {
            return apop(username, password.orEmpty())
        }

        return withCommandGate {
            when (chosen) {
                MailAuthMechanism.PLAIN -> {
                    val token = MailAuthMechanism.encodePlain(username, password.orEmpty())
                    enqueueDirectUnchecked("AUTH PLAIN $token", "AUTH PLAIN", expectMultiline = false, allowContinuation = true)
                        .thenCompose { resp ->
                            if (resp.statusText.startsWith("+")) {
                                enqueueDirectUnchecked(token, "AUTH PLAIN", expectMultiline = false).then { r2 ->
                                    ensureOk(r2, "AUTH PLAIN")
                                    r2
                                }
                            } else {
                                ensureOk(resp, "AUTH PLAIN")
                                KNodePromise.resolve(resp, eventLoop)
                            }
                        }
                }
                MailAuthMechanism.LOGIN -> {
                    enqueueDirectUnchecked("AUTH LOGIN", "AUTH LOGIN", expectMultiline = false, allowContinuation = true)
                        .thenCompose { r1 ->
                            val uB64 = KNodeBuffer.from(username, KNodeBufferEncoding.UTF8).toString(KNodeBufferEncoding.BASE64)
                            if (!r1.isOk && !r1.statusText.startsWith("+")) {
                                throw MailException("POP3 AUTH LOGIN rejected: ${r1.statusText}", command = "AUTH LOGIN")
                            }
                            enqueueDirectUnchecked(uB64, "AUTH LOGIN user", expectMultiline = false, allowContinuation = true)
                                .thenCompose { r2 ->
                                    if (!r2.isOk && !r2.statusText.startsWith("+")) {
                                        throw MailException("POP3 AUTH LOGIN user rejected: ${r2.statusText}", command = "AUTH LOGIN")
                                    }
                                    val pB64 = KNodeBuffer.from(password.orEmpty(), KNodeBufferEncoding.UTF8).toString(KNodeBufferEncoding.BASE64)
                                    enqueueDirectUnchecked(pB64, "AUTH LOGIN pass", expectMultiline = false).then { r3 ->
                                        ensureOk(r3, "AUTH LOGIN")
                                        r3
                                    }
                                }
                        }
                }
                MailAuthMechanism.CRAM_MD5 -> {
                    enqueueDirectUnchecked("AUTH CRAM-MD5", "AUTH CRAM-MD5", expectMultiline = false, allowContinuation = true)
                        .thenCompose { challengeResp ->
                            if (!challengeResp.statusText.startsWith("+")) {
                                throw MailException("POP3 AUTH CRAM-MD5 rejected: ${challengeResp.statusText}", command = "AUTH CRAM-MD5")
                            }
                            val b64Challenge = challengeResp.statusText.removePrefix("+").trim()
                            val decodedChallenge = KNodeBuffer.from(b64Challenge, KNodeBufferEncoding.BASE64)
                                .toString(KNodeBufferEncoding.UTF8)
                            val responseB64 = MailAuthMechanism.encodeCramMd5Response(username, password.orEmpty(), decodedChallenge)
                            enqueueDirectUnchecked(responseB64, "AUTH CRAM-MD5 resp", expectMultiline = false).then { r2 ->
                                ensureOk(r2, "AUTH CRAM-MD5")
                                r2
                            }
                        }
                }
                MailAuthMechanism.XOAUTH2 -> {
                    val token = MailAuthMechanism.encodeXOAuth2(username, accessToken.orEmpty())
                    enqueueDirectUnchecked("AUTH XOAUTH2 $token", "AUTH XOAUTH2", expectMultiline = false, allowContinuation = true)
                        .thenCompose { resp ->
                            if (resp.statusText.startsWith("+")) {
                                enqueueDirectUnchecked("", "AUTH XOAUTH2 err", expectMultiline = false).then { r2 ->
                                    ensureOk(r2, "AUTH XOAUTH2")
                                    r2
                                }
                            } else {
                                ensureOk(resp, "AUTH XOAUTH2")
                                KNodePromise.resolve(resp, eventLoop)
                            }
                        }
                }
                else -> throw MailException("Unsupported POP3 AUTH mechanism $chosen", command = "AUTH")
            }
        }
    }

    suspend fun authenticateAwait(
        username: String,
        password: String? = null,
        accessToken: String? = null,
        preferred: List<MailAuthMechanism> = options.authMechanisms
    ): Pop3Response = authenticate(username, password, accessToken, preferred).await()

    fun stat(): KNodePromise<StatResult> =
        enqueueCommand("STAT", "STAT", expectMultiline = false).then { resp ->
            ensureOk(resp, "STAT")
            val parts = resp.statusText.trim().split(Regex("\\s+"))
            val count = parts.getOrNull(0)?.toIntOrNull()
                ?: throw MailException("Malformed POP3 STAT response: ${resp.statusText}", command = "STAT")
            val size = parts.getOrNull(1)?.toIntOrNull()
                ?: throw MailException("Malformed POP3 STAT size: ${resp.statusText}", command = "STAT")
            StatResult(count, size)
        }

    suspend fun statAwait(): StatResult = stat().await()

    fun list(): KNodePromise<List<ListEntry>> =
        enqueueCommand("LIST", "LIST", expectMultiline = true).then { resp ->
            ensureOk(resp, "LIST")
            resp.lines.mapNotNull { line ->
                val parts = line.trim().split(Regex("\\s+"))
                val num = parts.getOrNull(0)?.toIntOrNull()
                val size = parts.getOrNull(1)?.toIntOrNull()
                if (num != null && size != null) ListEntry(num, size) else null
            }
        }

    suspend fun listAwait(): List<ListEntry> = list().await()

    fun list(messageNumber: Int): KNodePromise<ListEntry> =
        enqueueCommand("LIST $messageNumber", "LIST", expectMultiline = false).then { resp ->
            ensureOk(resp, "LIST")
            val parts = resp.statusText.trim().split(Regex("\\s+"))
            val num = parts.getOrNull(0)?.toIntOrNull() ?: messageNumber
            val size = parts.getOrNull(1)?.toIntOrNull()
                ?: throw MailException("Malformed POP3 LIST response: ${resp.statusText}", command = "LIST")
            ListEntry(num, size)
        }

    suspend fun listAwait(messageNumber: Int): ListEntry = list(messageNumber).await()

    fun uidl(): KNodePromise<List<UidlEntry>> =
        enqueueCommand("UIDL", "UIDL", expectMultiline = true).then { resp ->
            ensureOk(resp, "UIDL")
            resp.lines.mapNotNull { line ->
                val trimmed = line.trim()
                val sp = trimmed.indexOf(' ')
                if (sp <= 0) null
                else {
                    val num = trimmed.substring(0, sp).toIntOrNull()
                    val uid = trimmed.substring(sp + 1).trim()
                    if (num != null && uid.isNotEmpty()) UidlEntry(num, uid) else null
                }
            }
        }

    suspend fun uidlAwait(): List<UidlEntry> = uidl().await()

    fun uidl(messageNumber: Int): KNodePromise<UidlEntry> =
        enqueueCommand("UIDL $messageNumber", "UIDL", expectMultiline = false).then { resp ->
            ensureOk(resp, "UIDL")
            val parts = resp.statusText.trim().split(Regex("\\s+"), limit = 2)
            val num = parts.getOrNull(0)?.toIntOrNull() ?: messageNumber
            val uid = parts.getOrNull(1)?.trim().orEmpty()
            if (uid.isEmpty()) {
                throw MailException("Malformed POP3 UIDL response: ${resp.statusText}", command = "UIDL")
            }
            UidlEntry(num, uid)
        }

    suspend fun uidlAwait(messageNumber: Int): UidlEntry = uidl(messageNumber).await()

    fun retr(messageNumber: Int): KNodePromise<ByteArray> =
        enqueueCommand("RETR $messageNumber", "RETR", expectMultiline = true).then { resp ->
            ensureOk(resp, "RETR")
            resp.rawBody
        }

    suspend fun retrAwait(messageNumber: Int): ByteArray = retr(messageNumber).await()

    fun retrMessage(messageNumber: Int): KNodePromise<MailMessage> =
        retr(messageNumber).then { bytes -> MimeParser.parse(bytes) }

    suspend fun retrMessageAwait(messageNumber: Int): MailMessage = retrMessage(messageNumber).await()

    fun retrStream(messageNumber: Int): KNodeReadable {
        val stream = BodyReadable()
        enqueueCommand(
            wireLine = "RETR $messageNumber",
            commandLabel = "RETR",
            expectMultiline = true,
            onBodyChunk = { chunk -> stream.emitChunk(chunk) }
        ).then { resp ->
            if (!resp.isOk) {
                stream.failStream(MailException("POP3 RETR failed: ${resp.statusText}", command = "RETR"))
            } else {
                stream.completeEnd()
            }
        }.catchError { err ->
            stream.failStream(err)
        }
        return stream
    }

    fun top(messageNumber: Int, lineCount: Int): KNodePromise<ByteArray> =
        enqueueCommand("TOP $messageNumber $lineCount", "TOP", expectMultiline = true).then { resp ->
            ensureOk(resp, "TOP")
            resp.rawBody
        }

    suspend fun topAwait(messageNumber: Int, lineCount: Int): ByteArray = top(messageNumber, lineCount).await()

    fun dele(messageNumber: Int): KNodePromise<Pop3Response> =
        enqueueCommand("DELE $messageNumber", "DELE", expectMultiline = false).then { resp ->
            ensureOk(resp, "DELE")
            resp
        }

    suspend fun deleAwait(messageNumber: Int): Pop3Response = dele(messageNumber).await()

    fun rset(): KNodePromise<Pop3Response> =
        enqueueCommand("RSET", "RSET", expectMultiline = false).then { resp ->
            ensureOk(resp, "RSET")
            resp
        }

    suspend fun rsetAwait(): Pop3Response = rset().await()

    fun noop(): KNodePromise<Pop3Response> =
        enqueueCommand("NOOP", "NOOP", expectMultiline = false).then { resp ->
            ensureOk(resp, "NOOP")
            resp
        }

    suspend fun noopAwait(): Pop3Response = noop().await()

    fun quit(): KNodePromise<Pop3Response> =
        enqueueCommand("QUIT", "QUIT", expectMultiline = false).thenCompose { resp ->
            close().then {
                ensureOk(resp, "QUIT")
                resp
            }
        }

    suspend fun quitAwait(): Pop3Response = quit().await()

    fun close(): KNodePromise<Unit> {
        detachTransport()
        val sock = lock.withLock {
            connectedFlag = false
            val s = transport
            transport = null
            s
        }
        rejectAllPending(MailException("POP3 client closed"))
        return sock?.close() ?: KNodePromise.resolve(Unit, eventLoop)
    }

    suspend fun closeAwait(): Unit = close().await()

    private fun refreshCapabilitiesBestEffort(): KNodePromise<Set<String>> =
        enqueueCommand("CAPA", "CAPA", expectMultiline = true).then { resp ->
            if (resp.isOk) {
                parseCapabilities(resp.lines)
            } else {
                emptySet()
            }
        }.catchError { emptySet() }

    private fun autoAuthenticate(
        username: String,
        password: String?,
        accessToken: String?
    ): KNodePromise<Pop3Response> {
        val ts = lock.withLock { apopTimestampToken }
        if (options.useApopIfAvailable && ts != null && password != null) {
            return apop(username, password).catchCompose { err ->
                if ("USER" in capabilities || options.authMechanisms.isNotEmpty()) {
                    fallbackAuthAfterApop(username, password, accessToken)
                } else {
                    KNodePromise.reject(err, eventLoop)
                }
            }
        }
        return fallbackAuthAfterApop(username, password, accessToken)
    }

    private fun fallbackAuthAfterApop(
        username: String,
        password: String?,
        accessToken: String?
    ): KNodePromise<Pop3Response> {
        val supported = lock.withLock { saslMechanisms }
        val nonApop = options.authMechanisms.filter { it != MailAuthMechanism.APOP }
        val canSasl = nonApop.any { mech ->
            val hasCred = if (mech == MailAuthMechanism.XOAUTH2) accessToken != null else password != null
            hasCred && mech in supported
        }
        return if (canSasl) {
            authenticate(username, password, accessToken, nonApop)
        } else if (password != null) {
            login(username, password)
        } else {
            authenticate(username, null, accessToken, listOf(MailAuthMechanism.XOAUTH2))
        }
    }

    private fun <T> withCommandGate(block: () -> KNodePromise<T>): KNodePromise<T> {
        val gate = KNodePromise.withResolvers<Unit>(eventLoop)
        val immediate = lock.withLock {
            if (!activeAuthLock) {
                activeAuthLock = true
                true
            } else {
                authWaiters.addLast { gate.resolve(Unit) }
                false
            }
        }
        if (immediate) gate.resolve(Unit)
        return gate.promise.thenCompose {
            block().finallyDo {
                val next = lock.withLock {
                    if (authWaiters.isNotEmpty()) authWaiters.removeFirst() else {
                        activeAuthLock = false
                        null
                    }
                }
                next?.invoke()
            }
        }
    }

    private fun enqueueCommand(
        wireLine: String,
        commandLabel: String,
        expectMultiline: Boolean,
        allowContinuation: Boolean = false,
        pauseOnOk: Boolean = false,
        onBodyChunk: ((ByteArray) -> Unit)? = null
    ): KNodePromise<Pop3Response> = withCommandGate {
        enqueueDirectUnchecked(wireLine, commandLabel, expectMultiline, allowContinuation, pauseOnOk, onBodyChunk)
    }

    private fun enqueueDirectUnchecked(
        wireLine: String,
        commandLabel: String,
        expectMultiline: Boolean,
        allowContinuation: Boolean = false,
        pauseOnOk: Boolean = false,
        onBodyChunk: ((ByteArray) -> Unit)? = null
    ): KNodePromise<Pop3Response> {
        val sock = lock.withLock { transport }
            ?: return KNodePromise.reject(MailException("POP3 client is not connected", command = commandLabel), eventLoop)
        val rawResolvers = KNodePromise.withResolvers<Pop3Response>(eventLoop)
        val wrapped = KNodePromise.withResolvers<Pop3Response>(eventLoop)
        var timer: KNodeTimerHandle? = null
        val op = PendingWireOp(
            wireLine = wireLine,
            commandLabel = commandLabel,
            expectMultiline = expectMultiline,
            allowContinuation = allowContinuation,
            pauseOnOk = pauseOnOk,
            onBodyChunk = onBodyChunk,
            resolvers = rawResolvers
        )
        if (options.commandTimeoutMs > 0L) {
            timer = eventLoop.setTimeout(options.commandTimeoutMs) {
                val removed = lock.withLock {
                    if (activeOp === op) {
                        activeOp = null
                        true
                    } else {
                        wireQueue.remove(op)
                    }
                }
                if (removed) {
                    rawResolvers.reject(MailException("POP3 command '$commandLabel' timed out", command = commandLabel))
                }
            }
            timer.unref()
        }
        rawResolvers.promise.then { r ->
            timer?.cancel()
            wrapped.resolve(r)
        }.catchError { err ->
            timer?.cancel()
            wrapped.reject(err)
        }

        val toSend = lock.withLock {
            if (activeOp == null && !pausedForTlsUpgrade) {
                activeOp = op
                op
            } else {
                wireQueue.addLast(op)
                null
            }
        }
        if (toSend != null) {
            sock.write(KNodeBuffer.from("${toSend.wireLine}\r\n", KNodeBufferEncoding.UTF8))
        }
        return wrapped.promise
    }

    private fun connectPlainTcp(): KNodePromise<KNodeDuplex> {
        val resolvers = KNodePromise.withResolvers<KNodeDuplex>(eventLoop)
        val sock = netModule().connect(
            KNodeNetConnectOptions(
                port = options.port,
                host = options.host,
                timeoutMs = options.connectTimeoutMs,
                noDelay = true
            )
        )
        var settled = false
        lateinit var dConnect: KNodeDisposable
        lateinit var dErr: KNodeDisposable
        dConnect = sock.onConnect {
            dConnect.dispose(); dErr.dispose()
            if (!settled) { settled = true; resolvers.resolve(sock) }
        }
        dErr = sock.onError { err ->
            dConnect.dispose(); dErr.dispose()
            if (!settled) { settled = true; resolvers.reject(err) }
        }
        return resolvers.promise
    }

    private fun connectImplicitTls(): KNodePromise<KNodeDuplex> {
        val resolvers = KNodePromise.withResolvers<KNodeDuplex>(eventLoop)
        val tlsOpts = options.tlsOptions.copy(
            port = options.port,
            host = options.host,
            servername = options.tlsOptions.servername ?: options.host,
            timeoutMs = options.connectTimeoutMs
        )
        val sock = tlsModule().connect(tlsOpts)
        var settled = false
        lateinit var dSec: KNodeDisposable
        lateinit var dErr: KNodeDisposable
        dSec = sock.onSecureConnect {
            dSec.dispose(); dErr.dispose()
            if (!settled) { settled = true; resolvers.resolve(sock) }
        }
        dErr = sock.onError { err ->
            dSec.dispose(); dErr.dispose()
            if (!settled) { settled = true; resolvers.reject(err) }
        }
        return resolvers.promise
    }

    private fun attachTransport(sock: KNodeDuplex) {
        detachTransport()
        lock.withLock {
            transport = sock
            connectedFlag = true
        }
        val d1 = sock.onData { buf ->
            try {
                feedWireBytes(buf.toByteArray())
            } catch (err: Throwable) {
                rejectAllPending(err)
                emit("error", err)
            }
        }
        val d2 = sock.onError { err ->
            rejectAllPending(err)
            emit("error", err)
        }
        val d3 = sock.onEnd {
            lock.withLock { connectedFlag = false }
            rejectAllPending(MailException("POP3 server closed connection"))
        }
        val d4 = sock.onClose {
            lock.withLock { connectedFlag = false }
            rejectAllPending(MailException("POP3 connection closed"))
            emit("close")
        }
        lock.withLock {
            transportDisposables.addAll(listOf(d1, d2, d3, d4))
        }
    }

    private fun detachTransport() {
        val list = lock.withLock {
            val c = transportDisposables.toList()
            transportDisposables.clear()
            c
        }
        for (d in list) d.dispose()
    }

    private fun drainLeftoverBytes(): ByteArray = lock.withLock {
        val out = ByteArray(lineBuffer.size + leftoverTlsBytes.size)
        var pos = 0
        for (b in lineBuffer) out[pos++] = b
        for (b in leftoverTlsBytes) out[pos++] = b
        lineBuffer.clear()
        leftoverTlsBytes.clear()
        out
    }

    private fun feedWireBytes(bytes: ByteArray) {
        var idx = 0
        while (idx < bytes.size) {
            if (lock.withLock { pausedForTlsUpgrade }) {
                lock.withLock {
                    while (idx < bytes.size) {
                        leftoverTlsBytes.add(bytes[idx++])
                    }
                }
                return
            }
            val b = bytes[idx++]
            if (b == '\n'.code.toByte()) {
                val completedLine = lock.withLock {
                    val hasCr = lineBuffer.isNotEmpty() && lineBuffer.last() == '\r'.code.toByte()
                    val cleanLen = if (hasCr) lineBuffer.size - 1 else lineBuffer.size
                    val arr = ByteArray(cleanLen) { i -> lineBuffer[i] }
                    lineBuffer.clear()
                    arr
                }
                handleLine(completedLine)
            } else {
                lock.withLock { lineBuffer.add(b) }
            }
        }
    }

    private fun handleLine(cleanLineBytes: ByteArray) {
        val current = lock.withLock { activeOp }
        if (readingMultilineBody) {
            if (cleanLineBytes.size == 1 && cleanLineBytes[0] == '.'.code.toByte()) {
                readingMultilineBody = false
                val statusText = multilineStatusText
                val lines = multilineLines.toList()
                val rawBody = if (current?.onBodyChunk != null) {
                    ByteArray(0)
                } else {
                    concatChunks(multilineRawChunks)
                }
                multilineLines.clear()
                multilineRawChunks.clear()
                multilineStatusText = ""
                completeActiveOp(Pop3Response.ok(statusText, lines, rawBody))
            } else {
                val startIdx = if (cleanLineBytes.isNotEmpty() && cleanLineBytes[0] == '.'.code.toByte()) 1 else 0
                val unstuffedLen = cleanLineBytes.size - startIdx
                val lineWithCrlf = ByteArray(unstuffedLen + 2)
                if (unstuffedLen > 0) {
                    cleanLineBytes.copyInto(lineWithCrlf, 0, startIdx, cleanLineBytes.size)
                }
                lineWithCrlf[unstuffedLen] = '\r'.code.toByte()
                lineWithCrlf[unstuffedLen + 1] = '\n'.code.toByte()
                val chunkCb = current?.onBodyChunk
                if (chunkCb != null) {
                    chunkCb.invoke(lineWithCrlf)
                } else {
                    multilineLines.add(lineWithCrlf.decodeToString(0, unstuffedLen))
                    multilineRawChunks.add(lineWithCrlf)
                }
            }
            return
        }

        val lineStr = cleanLineBytes.decodeToString()
        if (current != null && current.allowContinuation && (lineStr == "+" || lineStr.startsWith("+ "))) {
            completeActiveOp(Pop3Response(isOk = false, statusText = lineStr))
            return
        }

        val resp = Pop3Response.parseStatusLine(lineStr)
        if (current != null && resp.isOk && current.expectMultiline) {
            readingMultilineBody = true
            multilineStatusText = resp.statusText
            multilineLines.clear()
            multilineRawChunks.clear()
            return
        }

        if (current != null && resp.isOk && current.pauseOnOk) {
            lock.withLock { pausedForTlsUpgrade = true }
        }
        completeActiveOp(resp)
    }

    private fun completeActiveOp(resp: Pop3Response) {
        val pair = lock.withLock {
            val done = activeOp
            activeOp = null
            val next = if (!pausedForTlsUpgrade && wireQueue.isNotEmpty()) {
                val n = wireQueue.removeFirst()
                activeOp = n
                n
            } else {
                null
            }
            done to next
        }
        pair.first?.resolvers?.resolve(resp)
        val nextOp = pair.second
        if (nextOp?.wireLine != null) {
            val sock = lock.withLock { transport }
            if (sock != null) {
                sock.write(KNodeBuffer.from("${nextOp.wireLine}\r\n", KNodeBufferEncoding.UTF8))
            }
        }
    }

    private fun rejectAllPending(err: Throwable) {
        val list = lock.withLock {
            val out = mutableListOf<PendingWireOp>()
            activeOp?.let { out.add(it); activeOp = null }
            while (wireQueue.isNotEmpty()) out.add(wireQueue.removeFirst())
            out
        }
        for (op in list) op.resolvers.reject(err)
    }

    private fun parseCapabilities(lines: List<String>): Set<String> {
        val caps = linkedSetOf<String>()
        val mechs = linkedSetOf<MailAuthMechanism>()
        for (raw in lines) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            val upper = trimmed.uppercase()
            val keyword = upper.substringBefore(' ')
            caps.add(keyword)
            if (keyword == "SASL") {
                for (tok in upper.substringAfter(' ', "").split(Regex("\\s+"))) {
                    MailAuthMechanism.fromSaslName(tok)?.let { mechs.add(it) }
                }
            }
        }
        lock.withLock {
            capabilitySet = caps
            saslMechanisms = mechs
        }
        return caps
    }

    private fun ensureOk(resp: Pop3Response, command: String) {
        if (!resp.isOk) {
            throw MailException("POP3 $command failed: ${resp.statusText}", command = command)
        }
    }

    private fun concatChunks(chunks: List<ByteArray>): ByteArray {
        var total = 0
        for (c in chunks) total += c.size
        val out = ByteArray(total)
        var pos = 0
        for (c in chunks) {
            c.copyInto(out, pos)
            pos += c.size
        }
        return out
    }
}
