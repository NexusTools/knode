package com.nexustools.knode.mail.smtp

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
import com.nexustools.knode.mail.common.DotStuffingCodec
import com.nexustools.knode.mail.common.MailAuthMechanism
import com.nexustools.knode.mail.common.MailException
import com.nexustools.knode.mail.common.MailMessage
import com.nexustools.knode.mail.common.MailSecurityMode
import com.nexustools.knode.mail.common.MimeEncoder
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.modules.net.KNodeNet
import com.nexustools.knode.modules.tls.KNodeTls
import com.nexustools.knode.modules.tls.KNodeTlsUpgrade
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.promise.KNodePromiseResolvers
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Promise- and coroutine-first async ESMTP client supporting `EHLO`/`HELO`, `STARTTLS` in-place
 * upgrade and Implicit SMTPS, `AUTH PLAIN`/`LOGIN`/`CRAM-MD5`/`XOAUTH2`, `8BITMIME`/`SMTPUTF8`,
 * and streaming `DATA` with RFC 5321 dot-stuffing.
 */
open class SmtpClient(
    val options: SmtpClientOptions = SmtpClientOptions(),
    val eventLoop: KNodeEventLoop = KNodeEventLoop.current()
) : KNodeEventEmitter() {
    private val lock = KNodePlatformLock()
    private val lineBuffer = mutableListOf<Byte>()
    private val pendingLines = ArrayDeque<String>()
    private val multilineLines = mutableListOf<String>()
    private var activeMultilineCode: Int? = null
    private val readyResponses = ArrayDeque<SmtpResponse>()
    private val responseWaiters = ArrayDeque<KNodePromiseResolvers<SmtpResponse>>()

    private var transport: KNodeDuplex? = null
    private val transportDisposables = mutableListOf<KNodeDisposable>()
    private var connectedFlag = false
    private var tlsActiveFlag = false
    private var serverCapabilities = SmtpCapabilities()

    val isConnected: Boolean
        get() = lock.withLock { connectedFlag }

    val isTlsActive: Boolean
        get() = lock.withLock { tlsActiveFlag }

    val capabilities: SmtpCapabilities
        get() = lock.withLock { serverCapabilities }

    private fun netModule(): KNodeNetModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.NET) as? KNodeNetModule) ?: KNodeNet

    private fun tlsModule(): KNodeTlsModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.TLS) as? KNodeTlsModule) ?: KNodeTls

    fun connect(): KNodePromise<SmtpCapabilities> {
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
            awaitNextResponse("GREETING").thenCompose { greeting ->
                if (!greeting.isPositive) {
                    throw MailException("SMTP server rejected connection: ${greeting.code} ${greeting.message}", greeting.code)
                }
                ehlo(options.ehloDomain, banner = greeting.message)
            }.thenCompose { caps ->
                val shouldStartTls = !tlsActiveFlag && (
                    options.security == MailSecurityMode.STARTTLS_REQUIRED ||
                        (options.security == MailSecurityMode.STARTTLS_OPTIONAL && caps.supportsStartTls)
                    )
                if (shouldStartTls) {
                    if (!caps.supportsStartTls && options.security == MailSecurityMode.STARTTLS_REQUIRED) {
                        throw MailException("Server does not advertise STARTTLS", command = "STARTTLS")
                    }
                    startTls().thenCompose {
                        ehlo(options.ehloDomain, banner = caps.serverBanner)
                    }
                } else {
                    KNodePromise.resolve(caps, eventLoop)
                }
            }.thenCompose { finalCaps ->
                val user = options.username
                if (user != null && (options.password != null || options.accessToken != null)) {
                    authenticate(user, options.password, options.accessToken).then { finalCaps }
                } else {
                    KNodePromise.resolve(finalCaps, eventLoop)
                }
            }
        }
    }

    suspend fun connectAwait(): SmtpCapabilities = connect().await()

    fun ehlo(domain: String = options.ehloDomain, banner: String = ""): KNodePromise<SmtpCapabilities> =
        sendCommand("EHLO $domain", "EHLO").thenCompose { resp ->
            if (resp.isPositive) {
                val caps = parseEhloCapabilities(resp, banner)
                lock.withLock { serverCapabilities = caps }
                KNodePromise.resolve(caps, eventLoop)
            } else {
                sendCommand("HELO $domain", "HELO").then { heloResp ->
                    ensurePositive(heloResp, "HELO")
                    val caps = SmtpCapabilities(serverBanner = banner.ifEmpty { heloResp.message })
                    lock.withLock { serverCapabilities = caps }
                    caps
                }
            }
        }

    suspend fun ehloAwait(domain: String = options.ehloDomain): SmtpCapabilities = ehlo(domain).await()

    fun startTls(): KNodePromise<Unit> =
        sendCommand("STARTTLS", "STARTTLS").thenCompose { resp ->
            ensurePositive(resp, "STARTTLS")
            val rawSock = lock.withLock { transport }
                ?: throw MailException("SMTP socket closed before STARTTLS")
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
                attachTransport(upgraded)
                lock.withLock { tlsActiveFlag = true }
            }
        }

    suspend fun startTlsAwait(): Unit = startTls().await()

    fun authenticate(
        username: String,
        password: String? = null,
        accessToken: String? = null,
        preferred: List<MailAuthMechanism> = options.authMechanisms
    ): KNodePromise<SmtpResponse> {
        val supported = lock.withLock { serverCapabilities.authMechanisms }
        val chosen = preferred.firstOrNull { mech ->
            val hasCreds = when (mech) {
                MailAuthMechanism.XOAUTH2 -> accessToken != null
                else -> password != null
            }
            hasCreds && (supported.isEmpty() || mech in supported)
        } ?: throw MailException("No compatible SMTP AUTH mechanism supported (server=$supported)", command = "AUTH")

        return when (chosen) {
            MailAuthMechanism.PLAIN -> {
                val token = MailAuthMechanism.encodePlain(username, password.orEmpty())
                sendCommand("AUTH PLAIN $token", "AUTH PLAIN").then { r ->
                    ensurePositive(r, "AUTH PLAIN")
                    r
                }
            }
            MailAuthMechanism.XOAUTH2 -> {
                val token = MailAuthMechanism.encodeXOAuth2(username, accessToken.orEmpty())
                sendCommand("AUTH XOAUTH2 $token", "AUTH XOAUTH2").thenCompose { r ->
                    if (r.code == 334) {
                        sendCommand("", "AUTH XOAUTH2").then { errResp ->
                            ensurePositive(errResp, "AUTH XOAUTH2")
                            errResp
                        }
                    } else {
                        ensurePositive(r, "AUTH XOAUTH2")
                        KNodePromise.resolve(r, eventLoop)
                    }
                }
            }
            MailAuthMechanism.LOGIN -> {
                sendCommand("AUTH LOGIN", "AUTH LOGIN").thenCompose { r1 ->
                    if (r1.code != 334) {
                        throw MailException("AUTH LOGIN rejected: ${r1.code} ${r1.message}", r1.code, r1.enhancedCode, "AUTH LOGIN")
                    }
                    val uB64 = KNodeBuffer.from(username, KNodeBufferEncoding.UTF8).toString(KNodeBufferEncoding.BASE64)
                    sendCommand(uB64, "AUTH LOGIN user").thenCompose { r2 ->
                        if (r2.code != 334) {
                            throw MailException("AUTH LOGIN username rejected: ${r2.code} ${r2.message}", r2.code, r2.enhancedCode, "AUTH LOGIN")
                        }
                        val pB64 = KNodeBuffer.from(password.orEmpty(), KNodeBufferEncoding.UTF8).toString(KNodeBufferEncoding.BASE64)
                        sendCommand(pB64, "AUTH LOGIN pass").then { r3 ->
                            ensurePositive(r3, "AUTH LOGIN")
                            r3
                        }
                    }
                }
            }
            MailAuthMechanism.CRAM_MD5 -> {
                sendCommand("AUTH CRAM-MD5", "AUTH CRAM-MD5").thenCompose { r1 ->
                    if (r1.code != 334) {
                        throw MailException("AUTH CRAM-MD5 rejected: ${r1.code} ${r1.message}", r1.code, r1.enhancedCode, "AUTH CRAM-MD5")
                    }
                    val challenge = KNodeBuffer.from(r1.message.trim(), KNodeBufferEncoding.BASE64)
                        .toString(KNodeBufferEncoding.UTF8)
                    val respB64 = MailAuthMechanism.encodeCramMd5Response(username, password.orEmpty(), challenge)
                    sendCommand(respB64, "AUTH CRAM-MD5 response").then { r2 ->
                        ensurePositive(r2, "AUTH CRAM-MD5")
                        r2
                    }
                }
            }
            else -> KNodePromise.reject(MailException("Unsupported SMTP auth mechanism: $chosen"), eventLoop)
        }
    }

    suspend fun authenticateAwait(
        username: String,
        password: String? = null,
        accessToken: String? = null
    ): SmtpResponse = authenticate(username, password, accessToken).await()

    fun sendMail(message: MailMessage, envelope: SmtpEnvelope? = null): KNodePromise<SmtpSendResult> {
        val env = envelope ?: SmtpEnvelope.fromMessage(message)
        val rawBytes = message.rawBytes ?: MimeEncoder.encode(message)
        return sendRawBytes(env, rawBytes, message.messageId)
    }

    suspend fun sendMailAwait(message: MailMessage, envelope: SmtpEnvelope? = null): SmtpSendResult =
        sendMail(message, envelope).await()

    fun sendStream(envelope: SmtpEnvelope, rawMessageStream: KNodeReadable): KNodePromise<SmtpSendResult> {
        return sendEnvelopeStage(envelope, sizeHint = null).thenCompose { (accepted, rejected) ->
            sendCommand("DATA", "DATA").thenCompose { dataReply ->
                if (dataReply.code != 354) {
                    throw MailException("DATA rejected: ${dataReply.code} ${dataReply.message}", dataReply.code, dataReply.enhancedCode, "DATA")
                }
                val sock = lock.withLock { transport }
                    ?: throw MailException("SMTP transport closed before DATA")
                val done = KNodePromise.withResolvers<Unit>(eventLoop)
                var atLineStart = true
                var lastWasCr = false
                var dDisp: KNodeDisposable? = null
                var eDisp: KNodeDisposable? = null
                var errDisp: KNodeDisposable? = null
                fun cleanup() {
                    dDisp?.dispose()
                    eDisp?.dispose()
                    errDisp?.dispose()
                }
                dDisp = rawMessageStream.onData { buf ->
                    val raw = buf.toByteArray()
                    val stuffed = mutableListOf<Byte>()
                    for (b in raw) {
                        if (atLineStart && b == '.'.code.toByte()) {
                            stuffed.add('.'.code.toByte())
                        }
                        if (b == '\n'.code.toByte()) {
                            if (!lastWasCr) stuffed.add('\r'.code.toByte())
                            stuffed.add('\n'.code.toByte())
                            atLineStart = true
                            lastWasCr = false
                        } else if (b == '\r'.code.toByte()) {
                            stuffed.add('\r'.code.toByte())
                            lastWasCr = true
                            atLineStart = false
                        } else {
                            stuffed.add(b)
                            lastWasCr = false
                            atLineStart = false
                        }
                    }
                    if (stuffed.isNotEmpty()) {
                        sock.write(KNodeBuffer.wrap(stuffed.toByteArray()))
                    }
                }
                eDisp = rawMessageStream.onEnd {
                    cleanup()
                    val trailer = if (atLineStart) ".\r\n" else "\r\n.\r\n"
                    sock.write(KNodeBuffer.from(trailer, KNodeBufferEncoding.UTF8))
                    done.resolve(Unit)
                }
                errDisp = rawMessageStream.onError { err ->
                    cleanup()
                    done.reject(err)
                }
                if (rawMessageStream.isEnded) {
                    cleanup()
                    val trailer = if (atLineStart) ".\r\n" else "\r\n.\r\n"
                    sock.write(KNodeBuffer.from(trailer, KNodeBufferEncoding.UTF8))
                    done.resolve(Unit)
                } else {
                    rawMessageStream.resume()
                }
                done.promise.thenCompose {
                    awaitNextResponse("DATA_END")
                }.then { finalResp ->
                    ensurePositive(finalResp, "DATA")
                    SmtpSendResult(
                        messageId = null,
                        acceptedRecipients = accepted,
                        rejectedRecipients = rejected,
                        finalResponse = finalResp
                    )
                }
            }
        }
    }

    suspend fun sendStreamAwait(envelope: SmtpEnvelope, rawMessageStream: KNodeReadable): SmtpSendResult =
        sendStream(envelope, rawMessageStream).await()

    private fun sendRawBytes(
        envelope: SmtpEnvelope,
        rawBytes: ByteArray,
        messageId: String?
    ): KNodePromise<SmtpSendResult> =
        sendEnvelopeStage(envelope, sizeHint = rawBytes.size.toLong()).thenCompose { (accepted, rejected) ->
            sendCommand("DATA", "DATA").thenCompose { dataReply ->
                if (dataReply.code != 354) {
                    throw MailException("DATA rejected: ${dataReply.code} ${dataReply.message}", dataReply.code, dataReply.enhancedCode, "DATA")
                }
                val sock = lock.withLock { transport }
                    ?: throw MailException("SMTP transport closed before DATA")
                val stuffed = DotStuffingCodec.stuff(rawBytes)
                sock.write(KNodeBuffer.wrap(stuffed))
                awaitNextResponse("DATA_END").then { finalResp ->
                    ensurePositive(finalResp, "DATA")
                    SmtpSendResult(
                        messageId = messageId,
                        acceptedRecipients = accepted,
                        rejectedRecipients = rejected,
                        finalResponse = finalResp
                    )
                }
            }
        }

    private fun sendEnvelopeStage(
        envelope: SmtpEnvelope,
        sizeHint: Long?
    ): KNodePromise<Pair<List<String>, Map<String, SmtpResponse>>> {
        if (envelope.rcptTo.isEmpty()) {
            return KNodePromise.reject(MailException("SMTP envelope requires at least one recipient"), eventLoop)
        }
        val caps = lock.withLock { serverCapabilities }
        val mailParams = mutableListOf<String>()
        if (sizeHint != null && caps.extensions.any { it == "SIZE" || it.startsWith("SIZE ") }) {
            mailParams.add("SIZE=$sizeHint")
        }
        if (envelope.use8BitMime && caps.supports8BitMime) {
            mailParams.add("BODY=8BITMIME")
        }
        if (envelope.useSmtpUtf8 && caps.supportsSmtpUtf8) {
            mailParams.add("SMTPUTF8")
        }
        val mailCmd = buildString {
            append("MAIL FROM:<").append(envelope.mailFrom).append('>')
            for (p in mailParams) append(' ').append(p)
        }
        return sendCommand(mailCmd, "MAIL FROM").thenCompose { mailResp ->
            ensurePositive(mailResp, "MAIL FROM")
            val accepted = mutableListOf<String>()
            val rejected = linkedMapOf<String, SmtpResponse>()

            fun sendRcptAt(index: Int): KNodePromise<Pair<List<String>, Map<String, SmtpResponse>>> {
                if (index >= envelope.rcptTo.size) {
                    if (accepted.isEmpty()) {
                        val firstErr = rejected.values.firstOrNull()
                        return KNodePromise.reject(
                            MailException("All recipients rejected", firstErr?.code, firstErr?.enhancedCode, "RCPT TO")
                        )
                    }
                    return KNodePromise.resolve(accepted to rejected, eventLoop)
                }
                val rcpt = envelope.rcptTo[index]
                return sendCommand("RCPT TO:<$rcpt>", "RCPT TO").thenCompose { rcptResp ->
                    if (rcptResp.isPositive) {
                        accepted.add(rcpt)
                    } else {
                        rejected[rcpt] = rcptResp
                    }
                    sendRcptAt(index + 1)
                }
            }
            sendRcptAt(0)
        }
    }

    fun noop(): KNodePromise<SmtpResponse> = sendCommand("NOOP", "NOOP").then { r ->
        ensurePositive(r, "NOOP")
        r
    }

    fun rset(): KNodePromise<SmtpResponse> = sendCommand("RSET", "RSET").then { r ->
        ensurePositive(r, "RSET")
        r
    }

    fun vrfy(address: String): KNodePromise<SmtpResponse> = sendCommand("VRFY $address", "VRFY")

    fun quit(): KNodePromise<SmtpResponse> = sendCommand("QUIT", "QUIT").thenCompose { r ->
        close().then { r }
    }

    suspend fun quitAwait(): SmtpResponse = quit().await()

    fun close(): KNodePromise<Unit> {
        val sock = lock.withLock {
            connectedFlag = false
            val s = transport
            transport = null
            s
        }
        detachTransport()
        rejectAllPending(MailException("SMTP connection closed"))
        return sock?.close() ?: KNodePromise.resolve(Unit, eventLoop)
    }

    suspend fun closeAwait(): Unit = close().await()

    private fun connectPlainTcp(): KNodePromise<KNodeDuplex> {
        val resolvers = KNodePromise.withResolvers<KNodeDuplex>(eventLoop)
        val sock = netModule().connect(
            KNodeNetConnectOptions(port = options.port, host = options.host, timeoutMs = options.connectTimeoutMs, noDelay = true)
        )
        var settled = false
        var cDisp: KNodeDisposable? = null
        var eDisp: KNodeDisposable? = null
        cDisp = sock.onConnect {
            if (!settled) {
                settled = true
                cDisp?.dispose()
                eDisp?.dispose()
                resolvers.resolve(sock)
            }
        }
        eDisp = sock.onError { err ->
            if (!settled) {
                settled = true
                cDisp?.dispose()
                eDisp?.dispose()
                sock.destroy()
                resolvers.reject(err)
            }
        }
        return resolvers.promise
    }

    private fun connectImplicitTls(): KNodePromise<KNodeDuplex> {
        val resolvers = KNodePromise.withResolvers<KNodeDuplex>(eventLoop)
        val sock = tlsModule().connect(
            options.tlsOptions.copy(
                port = options.port,
                host = options.host,
                servername = options.tlsOptions.servername ?: options.host,
                timeoutMs = options.connectTimeoutMs
            )
        )
        var settled = false
        var sDisp: KNodeDisposable? = null
        var eDisp: KNodeDisposable? = null
        sDisp = sock.onSecureConnect {
            if (!settled) {
                settled = true
                sDisp?.dispose()
                eDisp?.dispose()
                resolvers.resolve(sock)
            }
        }
        eDisp = sock.onError { err ->
            if (!settled) {
                settled = true
                sDisp?.dispose()
                eDisp?.dispose()
                sock.destroy()
                resolvers.reject(err)
            }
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
            rejectAllPending(MailException("SMTP server closed connection"))
        }
        val d4 = sock.onClose {
            lock.withLock { connectedFlag = false }
            rejectAllPending(MailException("SMTP connection closed"))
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

    private fun feedWireBytes(bytes: ByteArray) {
        for (b in bytes) {
            if (b == '\n'.code.toByte()) {
                val len = if (lineBuffer.isNotEmpty() && lineBuffer.last() == '\r'.code.toByte()) lineBuffer.size - 1 else lineBuffer.size
                val arr = ByteArray(len) { idx -> lineBuffer[idx] }
                lineBuffer.clear()
                pendingLines.addLast(arr.decodeToString())
            } else {
                lineBuffer.add(b)
            }
        }
        while (pendingLines.isNotEmpty()) {
            val line = pendingLines.removeFirst()
            if (line.length < 3 || !line[0].isDigit() || !line[1].isDigit() || !line[2].isDigit()) {
                throw MailException("Malformed SMTP response line: '$line'")
            }
            val code = line.substring(0, 3).toInt()
            val sep = if (line.length > 3) line[3] else ' '
            val text = if (line.length > 4) line.substring(4) else ""
            if (activeMultilineCode == null && sep == '-') {
                activeMultilineCode = code
                multilineLines.clear()
                multilineLines.add(text)
            } else if (activeMultilineCode != null) {
                multilineLines.add(text)
                if (sep != '-' && code == activeMultilineCode) {
                    val completed = SmtpResponse(code, multilineLines.toList())
                    multilineLines.clear()
                    activeMultilineCode = null
                    deliverResponse(completed)
                }
            } else {
                deliverResponse(SmtpResponse.single(code, text))
            }
        }
    }

    private fun drainLeftoverBytes(): ByteArray {
        val out = mutableListOf<Byte>()
        while (pendingLines.isNotEmpty()) {
            val line = pendingLines.removeFirst()
            for (b in line.encodeToByteArray()) out.add(b)
            out.add('\r'.code.toByte())
            out.add('\n'.code.toByte())
        }
        if (lineBuffer.isNotEmpty()) {
            out.addAll(lineBuffer)
            lineBuffer.clear()
        }
        return out.toByteArray()
    }

    private fun sendCommand(line: String, commandLabel: String): KNodePromise<SmtpResponse> {
        val sock = lock.withLock { transport }
            ?: return KNodePromise.reject(MailException("SMTP client is not connected"), eventLoop)
        sock.write(KNodeBuffer.from("$line\r\n", KNodeBufferEncoding.UTF8))
        return awaitNextResponse(commandLabel)
    }

    private fun awaitNextResponse(commandLabel: String): KNodePromise<SmtpResponse> {
        val immediate = lock.withLock {
            if (readyResponses.isNotEmpty()) readyResponses.removeFirst() else null
        }
        if (immediate != null) return KNodePromise.resolve(immediate, eventLoop)
        val resolvers = KNodePromise.withResolvers<SmtpResponse>(eventLoop)
        var timer: KNodeTimerHandle? = null
        if (options.commandTimeoutMs > 0L) {
            timer = eventLoop.setTimeout(options.commandTimeoutMs) {
                val removed = lock.withLock { responseWaiters.remove(resolvers) }
                if (removed) {
                    resolvers.reject(MailException("SMTP command '$commandLabel' timed out", command = commandLabel))
                }
            }
            timer.unref()
        }
        val wrapped = KNodePromise.withResolvers<SmtpResponse>(eventLoop)
        resolvers.promise.then { r ->
            timer?.cancel()
            wrapped.resolve(r)
        }.catchError { err ->
            timer?.cancel()
            wrapped.reject(err)
        }
        lock.withLock { responseWaiters.addLast(resolvers) }
        return wrapped.promise
    }

    private fun deliverResponse(resp: SmtpResponse) {
        val waiter = lock.withLock {
            if (responseWaiters.isNotEmpty()) responseWaiters.removeFirst() else {
                readyResponses.addLast(resp)
                null
            }
        }
        waiter?.resolve(resp)
    }

    private fun rejectAllPending(err: Throwable) {
        val copy = lock.withLock {
            val l = responseWaiters.toList()
            responseWaiters.clear()
            l
        }
        for (w in copy) w.reject(err)
    }

    private fun parseEhloCapabilities(resp: SmtpResponse, banner: String): SmtpCapabilities {
        val exts = linkedSetOf<String>()
        val authMechs = linkedSetOf<MailAuthMechanism>()
        var maxSize: Long? = null
        var startTls = false
        var eightBit = false
        var smtpUtf8 = false
        var pipelining = false
        var chunking = false
        for (i in 1 until resp.lines.size) {
            val line = resp.lines[i].trim()
            if (line.isEmpty()) continue
            val upper = line.uppercase()
            exts.add(upper)
            val keyword = upper.substringBefore(' ')
            when (keyword) {
                "STARTTLS" -> startTls = true
                "8BITMIME" -> eightBit = true
                "SMTPUTF8" -> smtpUtf8 = true
                "PIPELINING" -> pipelining = true
                "CHUNKING" -> chunking = true
                "SIZE" -> maxSize = upper.substringAfter(' ', "").trim().toLongOrNull()
                "AUTH" -> {
                    for (token in upper.substringAfter(' ', "").split(Regex("\\s+"))) {
                        MailAuthMechanism.fromSaslName(token)?.let { authMechs.add(it) }
                    }
                }
            }
        }
        return SmtpCapabilities(
            serverBanner = banner.ifEmpty { resp.lines.firstOrNull().orEmpty() },
            extensions = exts,
            authMechanisms = authMechs,
            maxSize = maxSize,
            supportsStartTls = startTls,
            supports8BitMime = eightBit,
            supportsSmtpUtf8 = smtpUtf8,
            supportsPipelining = pipelining,
            supportsChunking = chunking
        )
    }

    private fun ensurePositive(resp: SmtpResponse, command: String) {
        if (!resp.isPositive) {
            throw MailException(
                message = "SMTP $command failed with ${resp.code}: ${resp.message}",
                responseCode = resp.code,
                enhancedCode = resp.enhancedCode,
                command = command
            )
        }
    }
}
