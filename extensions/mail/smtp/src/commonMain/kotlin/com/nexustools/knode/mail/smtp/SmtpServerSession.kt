package com.nexustools.knode.mail.smtp

import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.mail.common.DotStuffingCodec
import com.nexustools.knode.mail.common.MailAuthMechanism
import com.nexustools.knode.mail.common.MailSecurityMode
import com.nexustools.knode.modules.tls.KNodeTlsUpgrade
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.coroutines.CoroutineContext

/**
 * Per-connection RFC 5321 / 3207 / 4954 ESMTP server session handling `EHLO`/`HELO`,
 * `STARTTLS` upgrade, `AUTH` (`PLAIN`/`LOGIN`/`CRAM-MD5`/`XOAUTH2`), `MAIL FROM`/`RCPT TO`,
 * and streaming dot-unstuffed `DATA` with `maxMessageSize` enforcement.
 */
class SmtpServerSession internal constructor(
    initialSocket: KNodeDuplex,
    private val server: SmtpServer,
    private val options: SmtpServerOptions,
    private val authenticator: SmtpAuthenticator,
    private val deliveryHandler: SmtpDeliveryHandler,
    private val eventLoop: KNodeEventLoop,
    private val recipientValidator: SmtpRecipientValidator? = null
) {
    private enum class AuthStep { NONE, LOGIN_USER, LOGIN_PASS, CRAM_MD5_RESP }

    private val lock = KNodePlatformLock()
    private val loopDispatcher = object : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            eventLoop.enqueuePendingCallback { eventLoop.withCurrent { block.run() } }
        }
    }
    private val sessionScope = CoroutineScope(SupervisorJob() + loopDispatcher)

    private var socket: KNodeDuplex = initialSocket
    private val disposables = mutableListOf<KNodeDisposable>()
    private val lineBytes = mutableListOf<Byte>()
    private var closedFlag = false

    private var tlsActiveFlag = options.security == MailSecurityMode.IMPLICIT_TLS
    private var greeted = false
    private var clientDomain: String? = null
    private var authenticatedUser: String? = null
    private var mailFrom: String? = null
    private val rcptTo = mutableListOf<String>()

    private var authStep = AuthStep.NONE
    private var pendingAuthUser = ""
    private var pendingCramChallenge = ""

    private var receivingData = false
    private var dataUnstuffer = DotStuffingCodec.Unstuffer()
    private val dataAccumulator = mutableListOf<ByteArray>()
    private var dataTotalBytes = 0L
    private var dataOverflow = false

    val remoteAddress: String?
        get() = (socket as? KNodeNetSocket)?.remoteAddress

    val isTlsActive: Boolean
        get() = lock.withLock { tlsActiveFlag }

    val username: String?
        get() = lock.withLock { authenticatedUser }

    internal fun start() {
        attachSocket(socket)
        sendResponse(SmtpResponse.single(220, "${options.domain} ESMTP ${options.banner}"))
    }

    fun close(): KNodePromise<Unit> {
        val already = lock.withLock {
            if (closedFlag) true else {
                closedFlag = true
                false
            }
        }
        if (already) return KNodePromise.resolve(Unit, eventLoop)
        detachSocket()
        sessionScope.cancel()
        val p = socket.close()
        server.onSessionClosed(this)
        return p
    }

    private fun attachSocket(sock: KNodeDuplex) {
        detachSocket()
        socket = sock
        val d1 = sock.onData { buf ->
            onRawBytes(buf.toByteArray())
        }
        val d2 = sock.onError { err ->
            if (server.listenerCount("error") > 0) {
                server.emit("error", err)
            }
            close()
        }
        val d3 = sock.onEnd { close() }
        val d4 = sock.onClose { close() }
        lock.withLock {
            disposables.addAll(listOf(d1, d2, d3, d4))
        }
    }

    private fun detachSocket() {
        val copy = lock.withLock {
            val l = disposables.toList()
            disposables.clear()
            l
        }
        for (d in copy) d.dispose()
    }

    private fun onRawBytes(bytes: ByteArray) {
        if (receivingData) {
            processDataChunk(bytes)
            return
        }
        var idx = 0
        while (idx < bytes.size) {
            if (receivingData) {
                val tail = bytes.copyOfRange(idx, bytes.size)
                processDataChunk(tail)
                return
            }
            val b = bytes[idx++]
            if (b == '\n'.code.toByte()) {
                val len = if (lineBytes.isNotEmpty() && lineBytes.last() == '\r'.code.toByte()) lineBytes.size - 1 else lineBytes.size
                val arr = ByteArray(len) { i -> lineBytes[i] }
                lineBytes.clear()
                val line = arr.decodeToString()
                dispatchLine(line)
            } else {
                lineBytes.add(b)
            }
        }
    }

    private fun dispatchLine(line: String) {
        KNodePromise.async(sessionScope, eventLoop) {
            handleLine(line)
        }.catchError { err ->
            sendResponse(SmtpResponse.single(451, "4.3.0 Local processing error: ${err.message}"))
        }
    }

    private suspend fun handleLine(line: String) {
        when (authStep) {
            AuthStep.LOGIN_USER -> {
                pendingAuthUser = KNodeBuffer.from(line.trim(), KNodeBufferEncoding.BASE64).toString(KNodeBufferEncoding.UTF8)
                authStep = AuthStep.LOGIN_PASS
                sendResponse(SmtpResponse.single(334, "UGFzc3dvcmQ6")) // "Password:"
                return
            }
            AuthStep.LOGIN_PASS -> {
                val pass = KNodeBuffer.from(line.trim(), KNodeBufferEncoding.BASE64).toString(KNodeBufferEncoding.UTF8)
                authStep = AuthStep.NONE
                finishAuthCheck(MailAuthMechanism.LOGIN, pendingAuthUser, pass)
                return
            }
            AuthStep.CRAM_MD5_RESP -> {
                authStep = AuthStep.NONE
                val decoded = KNodeBuffer.from(line.trim(), KNodeBufferEncoding.BASE64).toString(KNodeBufferEncoding.UTF8)
                val space = decoded.lastIndexOf(' ')
                if (space <= 0) {
                    sendResponse(SmtpResponse.single(535, "5.7.8 Authentication credentials invalid"))
                    return
                }
                val user = decoded.substring(0, space)
                val digestHex = decoded.substring(space + 1)
                finishAuthCheck(MailAuthMechanism.CRAM_MD5, user, "$pendingCramChallenge\u0000$digestHex")
                return
            }
            AuthStep.NONE -> Unit
        }

        val spaceIdx = line.indexOf(' ')
        val verb = (if (spaceIdx < 0) line else line.substring(0, spaceIdx)).trim().uppercase()
        val arg = if (spaceIdx < 0) "" else line.substring(spaceIdx + 1).trim()

        when (verb) {
            "EHLO" -> {
                greeted = true
                clientDomain = arg.ifEmpty { "unknown" }
                resetTransaction()
                val lines = mutableListOf("${options.domain} Hello $clientDomain")
                lines.add("SIZE ${options.maxMessageSize}")
                lines.add("8BITMIME")
                lines.add("SMTPUTF8")
                lines.add("PIPELINING")
                if (!tlsActiveFlag && options.security != MailSecurityMode.PLAIN) {
                    lines.add("STARTTLS")
                }
                if (options.allowedAuthMechanisms.isNotEmpty()) {
                    lines.add("AUTH " + options.allowedAuthMechanisms.joinToString(" ") { it.saslName })
                }
                sendResponse(SmtpResponse(250, lines))
            }
            "HELO" -> {
                greeted = true
                clientDomain = arg.ifEmpty { "unknown" }
                resetTransaction()
                sendResponse(SmtpResponse.single(250, "${options.domain} Hello $clientDomain"))
            }
            "STARTTLS" -> {
                if (tlsActiveFlag) {
                    sendResponse(SmtpResponse.single(503, "5.5.1 TLS already active"))
                } else if (options.security == MailSecurityMode.PLAIN) {
                    sendResponse(SmtpResponse.single(502, "5.5.1 STARTTLS not supported"))
                } else {
                    val leftover = ByteArray(lineBytes.size) { i -> lineBytes[i] }
                    lineBytes.clear()
                    socket.pause()
                    detachSocket()
                    sendResponse(SmtpResponse.single(220, "2.0.0 Ready to start TLS"))
                    socket.flush().await()
                    val upgraded = try {
                        KNodeTlsUpgrade.upgradeServer(
                            socket = socket,
                            initialBufferedBytes = leftover,
                            tlsOptions = options.tlsOptions,
                            eventLoop = eventLoop
                        ).await()
                    } catch (err: Throwable) {
                        if (server.listenerCount("error") > 0) {
                            server.emit("error", err)
                        }
                        close()
                        return
                    }
                    tlsActiveFlag = true
                    greeted = false
                    authenticatedUser = null
                    resetTransaction()
                    attachSocket(upgraded)
                }
            }
            "AUTH" -> handleAuth(arg)
            "MAIL" -> handleMailFrom(arg)
            "RCPT" -> handleRcptTo(arg)
            "DATA" -> {
                if (mailFrom == null || rcptTo.isEmpty()) {
                    sendResponse(SmtpResponse.single(503, "5.5.1 Need MAIL FROM and RCPT TO before DATA"))
                } else {
                    receivingData = true
                    dataUnstuffer = DotStuffingCodec.Unstuffer()
                    dataAccumulator.clear()
                    dataTotalBytes = 0L
                    dataOverflow = false
                    sendResponse(SmtpResponse.single(354, "End data with <CR><LF>.<CR><LF>"))
                }
            }
            "RSET" -> {
                resetTransaction()
                sendResponse(SmtpResponse.single(250, "2.0.0 OK"))
            }
            "NOOP" -> sendResponse(SmtpResponse.single(250, "2.0.0 OK"))
            "VRFY" -> sendResponse(SmtpResponse.single(252, "2.5.0 Cannot VRFY user, but will accept message"))
            "QUIT" -> {
                sendResponse(SmtpResponse.single(221, "2.0.0 ${options.domain} closing connection"))
                try {
                    socket.flush().await()
                    socket.end().await()
                } catch (err: Exception) {
                    if (err is CancellationException) throw err
                    val msg = err.message.orEmpty()
                    val benignClose = msg.contains("closed", ignoreCase = true) ||
                        msg.contains("ECONNRESET", ignoreCase = true) ||
                        msg.contains("EPIPE", ignoreCase = true) ||
                        msg.contains("EOF", ignoreCase = true)
                    if (!benignClose && server.listenerCount("error") > 0) {
                        server.emit("error", err)
                    }
                } finally {
                    close()
                }
            }
            else -> sendResponse(SmtpResponse.single(502, "5.5.1 Unrecognized command '$verb'"))
        }
    }

    private suspend fun handleAuth(arg: String) {
        if (options.security == MailSecurityMode.STARTTLS_REQUIRED && !tlsActiveFlag) {
            sendResponse(SmtpResponse.single(530, "5.7.0 Must issue a STARTTLS command first"))
            return
        }
        val parts = arg.split(' ', limit = 2)
        val mech = MailAuthMechanism.fromSaslName(parts[0])
        if (mech == null || mech !in options.allowedAuthMechanisms) {
            sendResponse(SmtpResponse.single(504, "5.5.4 Unrecognized authentication type"))
            return
        }
        val initial = parts.getOrNull(1)?.trim().orEmpty()
        when (mech) {
            MailAuthMechanism.PLAIN -> {
                val (_, user, pass) = MailAuthMechanism.decodePlain(initial)
                finishAuthCheck(mech, user, pass)
            }
            MailAuthMechanism.XOAUTH2 -> {
                val (user, token) = MailAuthMechanism.decodeXOAuth2(initial)
                finishAuthCheck(mech, user, token)
            }
            MailAuthMechanism.LOGIN -> {
                if (initial.isNotEmpty()) {
                    pendingAuthUser = KNodeBuffer.from(initial, KNodeBufferEncoding.BASE64).toString(KNodeBufferEncoding.UTF8)
                    authStep = AuthStep.LOGIN_PASS
                    sendResponse(SmtpResponse.single(334, "UGFzc3dvcmQ6"))
                } else {
                    authStep = AuthStep.LOGIN_USER
                    sendResponse(SmtpResponse.single(334, "VXNlcm5hbWU6")) // "Username:"
                }
            }
            MailAuthMechanism.CRAM_MD5 -> {
                pendingCramChallenge = "<${eventLoop.hook.monotonicNanos()}@${options.domain}>"
                authStep = AuthStep.CRAM_MD5_RESP
                val b64 = KNodeBuffer.from(pendingCramChallenge, KNodeBufferEncoding.UTF8).toString(KNodeBufferEncoding.BASE64)
                sendResponse(SmtpResponse.single(334, b64))
            }
            else -> sendResponse(SmtpResponse.single(504, "5.5.4 Unsupported mechanism"))
        }
    }

    private suspend fun finishAuthCheck(mech: MailAuthMechanism, user: String, secret: String) {
        val ok = authenticator.authenticate(mech, user, secret)
        if (ok) {
            authenticatedUser = user
            server.emit("auth", this, mech, user)
            sendResponse(SmtpResponse.single(235, "2.7.0 Authentication successful"))
        } else {
            sendResponse(SmtpResponse.single(535, "5.7.8 Authentication credentials invalid"))
        }
    }

    private fun handleMailFrom(arg: String) {
        if (options.security == MailSecurityMode.STARTTLS_REQUIRED && !tlsActiveFlag) {
            sendResponse(SmtpResponse.single(530, "5.7.0 Must issue a STARTTLS command first"))
            return
        }
        if (options.requireAuth && authenticatedUser == null) {
            sendResponse(SmtpResponse.single(530, "5.7.0 Authentication required"))
            return
        }
        val colonIdx = arg.indexOf(':')
        if (colonIdx < 0 || !arg.substring(0, colonIdx).trim().equals("FROM", ignoreCase = true)) {
            sendResponse(SmtpResponse.single(501, "5.5.4 Syntax: MAIL FROM:<address>"))
            return
        }
        val rest = arg.substring(colonIdx + 1).trim()
        val addrPart = if (rest.startsWith("<")) {
            rest.substringAfter('<').substringBefore('>')
        } else {
            rest.substringBefore(' ')
        }
        val sizeMatch = Regex("""\bSIZE=(\d+)\b""", RegexOption.IGNORE_CASE).find(rest)
        val declaredSize = sizeMatch?.groupValues?.get(1)?.toLongOrNull()
        if (declaredSize != null && options.maxMessageSize > 0L && declaredSize > options.maxMessageSize) {
            sendResponse(SmtpResponse.single(552, "5.3.4 Message size exceeds fixed maximum message size"))
            return
        }
        mailFrom = addrPart
        rcptTo.clear()
        sendResponse(SmtpResponse.single(250, "2.1.0 Ok"))
    }

    private suspend fun handleRcptTo(arg: String) {
        val currentFrom = mailFrom
        if (currentFrom == null) {
            sendResponse(SmtpResponse.single(503, "5.5.1 Need MAIL FROM first"))
            return
        }
        val colonIdx = arg.indexOf(':')
        if (colonIdx < 0 || !arg.substring(0, colonIdx).trim().equals("TO", ignoreCase = true)) {
            sendResponse(SmtpResponse.single(501, "5.5.4 Syntax: RCPT TO:<address>"))
            return
        }
        val rest = arg.substring(colonIdx + 1).trim()
        val addrPart = if (rest.startsWith("<")) {
            rest.substringAfter('<').substringBefore('>')
        } else {
            rest.substringBefore(' ')
        }
        if (addrPart.isEmpty()) {
            sendResponse(SmtpResponse.single(501, "5.1.3 Invalid recipient address"))
            return
        }
        val rejection = recipientValidator?.validate(currentFrom, addrPart, this)
        if (rejection != null) {
            sendResponse(rejection)
            return
        }
        rcptTo.add(addrPart)
        sendResponse(SmtpResponse.single(250, "2.1.5 Ok"))
    }

    private fun processDataChunk(bytes: ByteArray) {
        val decoded = dataUnstuffer.feed(bytes)
        if (decoded.isNotEmpty() && !dataOverflow) {
            dataTotalBytes += decoded.size
            if (options.maxMessageSize > 0L && dataTotalBytes > options.maxMessageSize) {
                dataOverflow = true
                dataAccumulator.clear()
            } else {
                dataAccumulator.add(decoded)
            }
        }
        if (dataUnstuffer.isFinished) {
            receivingData = false
            val from = mailFrom.orEmpty()
            val recipients = rcptTo.toList()
            val wasOverflow = dataOverflow
            val rawMessage = if (wasOverflow) ByteArray(0) else concatBytes(dataAccumulator)
            dataAccumulator.clear()
            resetTransaction()

            if (wasOverflow) {
                sendResponse(SmtpResponse.single(552, "5.3.4 Message exceeds maximum permitted size (${options.maxMessageSize})"))
                return
            }
            KNodePromise.async(sessionScope, eventLoop) {
                val resp = deliveryHandler.onDeliver(from, recipients, rawMessage, this@SmtpServerSession)
                server.emit("message", this@SmtpServerSession, from, recipients, rawMessage)
                sendResponse(resp)
            }.catchError { err ->
                sendResponse(SmtpResponse.single(451, "4.3.0 Delivery error: ${err.message}"))
            }
        }
    }

    private fun concatBytes(chunks: List<ByteArray>): ByteArray {
        val total = chunks.sumOf { it.size }
        val out = ByteArray(total)
        var pos = 0
        for (c in chunks) {
            c.copyInto(out, pos)
            pos += c.size
        }
        return out
    }

    private fun resetTransaction() {
        mailFrom = null
        rcptTo.clear()
    }

    private fun sendResponse(resp: SmtpResponse) {
        if (lock.withLock { closedFlag }) return
        socket.write(KNodeBuffer.from(resp.format(), KNodeBufferEncoding.UTF8))
    }
}
