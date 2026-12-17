package com.nexustools.knode.mail.pop3

import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.mail.common.DotStuffingCodec
import com.nexustools.knode.mail.common.MailAuthMechanism
import com.nexustools.knode.mail.common.MailAuthProvider
import com.nexustools.knode.mail.common.MailException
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
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext

/**
 * Per-connection RFC 1939 / 2449 / 2595 POP3 / POP3S session implementing
 * `AUTHORIZATION` -> `TRANSACTION` -> `UPDATE` state machine with `STLS`, `CAPA`,
 * `USER`/`PASS`, `APOP`, `AUTH`, `STAT`, `LIST`, `UIDL`, `RETR`, `TOP`, `DELE`, `RSET`,
 * `NOOP`, and transactional commit on clean `QUIT`.
 */
class Pop3ServerSession internal constructor(
    initialSocket: KNodeDuplex,
    private val server: Pop3Server,
    private val options: Pop3ServerOptions,
    private val authProvider: MailAuthProvider,
    private val mailboxStore: Pop3MailboxStore,
    private val eventLoop: KNodeEventLoop
) {
    private enum class SessionState { AUTHORIZATION, TRANSACTION, UPDATE }
    private enum class AuthStep { NONE, PLAIN_RESP, LOGIN_USER, LOGIN_PASS, CRAM_MD5_RESP, XOAUTH2_RESP }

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
    private val leftoverTlsBytes = mutableListOf<Byte>()
    private var pausedForTls = false
    private var closedFlag = false

    private var state = SessionState.AUTHORIZATION
    private var tlsActiveFlag = options.security == MailSecurityMode.IMPLICIT_TLS
    private var authenticatedUser: String? = null
    private var pendingUser: String? = null
    private var authStep = AuthStep.NONE
    private var pendingAuthUser = ""
    private var pendingCramChallenge = ""

    private val apopTimestamp: String = "<${nextSessionId()}.${eventLoop.hook.currentTimeMillis()}@${options.bannerHost}>"
    private var mailboxSnapshot: List<Pop3MailboxStore.StoredMessage> = emptyList()
    private val deletedIndices = linkedSetOf<Int>()

    val remoteAddress: String?
        get() = (socket as? KNodeNetSocket)?.remoteAddress

    val isTlsActive: Boolean
        get() = lock.withLock { tlsActiveFlag }

    val username: String?
        get() = lock.withLock { authenticatedUser }

    internal fun start() {
        attachSocket(socket)
        val greeting = if (options.enableApop) {
            "${options.greeting} $apopTimestamp"
        } else {
            options.greeting
        }
        sendLine("+OK $greeting")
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
        val d1 = sock.onData { buf -> onRawBytes(buf.toByteArray()) }
        val d2 = sock.onError { _ -> close() }
        val d3 = sock.onEnd { close() }
        val d4 = sock.onClose { close() }
        lock.withLock { disposables.addAll(listOf(d1, d2, d3, d4)) }
    }

    private fun detachSocket() {
        val list = lock.withLock {
            val c = disposables.toList()
            disposables.clear()
            c
        }
        for (d in list) d.dispose()
    }

    private fun onRawBytes(bytes: ByteArray) {
        var i = 0
        while (i < bytes.size) {
            if (lock.withLock { pausedForTls }) {
                lock.withLock {
                    while (i < bytes.size) leftoverTlsBytes.add(bytes[i++])
                }
                return
            }
            val b = bytes[i++]
            if (b == '\n'.code.toByte()) {
                val len = if (lineBytes.isNotEmpty() && lineBytes.last() == '\r'.code.toByte()) lineBytes.size - 1 else lineBytes.size
                val arr = ByteArray(len) { idx -> lineBytes[idx] }
                lineBytes.clear()
                handleLine(arr.decodeToString())
            } else {
                lineBytes.add(b)
            }
        }
    }

    private fun handleLine(line: String) {
        if (authStep != AuthStep.NONE) {
            handleAuthContinuation(line)
            return
        }
        val trimmed = line.trim()
        if (trimmed.isEmpty()) {
            sendLine("-ERR empty command")
            return
        }
        val sp = trimmed.indexOf(' ')
        val cmd = (if (sp >= 0) trimmed.substring(0, sp) else trimmed).uppercase()
        val arg = if (sp >= 0) trimmed.substring(sp + 1).trim() else ""

        when (cmd) {
            "CAPA" -> handleCapa()
            "NOOP" -> sendLine("+OK")
            "QUIT" -> handleQuit()
            "STLS" -> handleStls()
            else -> when (state) {
                SessionState.AUTHORIZATION -> handleAuthorizationCommand(cmd, arg)
                SessionState.TRANSACTION -> handleTransactionCommand(cmd, arg)
                SessionState.UPDATE -> sendLine("-ERR session closing")
            }
        }
    }

    private fun handleAuthorizationCommand(cmd: String, arg: String) {
        if (cmd in setOf("USER", "PASS", "APOP", "AUTH") &&
            options.security == MailSecurityMode.STARTTLS_REQUIRED &&
            !isTlsActive
        ) {
            sendLine("-ERR STLS required before authentication")
            return
        }
        when (cmd) {
            "USER" -> {
                if (arg.isEmpty()) {
                    sendLine("-ERR USER requires username")
                } else {
                    pendingUser = arg
                    sendLine("+OK user accepted")
                }
            }
            "PASS" -> {
                val user = pendingUser
                if (user == null) {
                    sendLine("-ERR issue USER first")
                    return
                }
                sessionScope.launch {
                    val ok = authProvider.authenticatePlain(user, arg)
                    if (ok) {
                        enterTransactionState(user)
                    } else {
                        pendingUser = null
                        sendLine("-ERR authentication failed")
                    }
                }
            }
            "APOP" -> {
                if (!options.enableApop) {
                    sendLine("-ERR APOP disabled")
                    return
                }
                val parts = arg.split(Regex("\\s+"), limit = 2)
                if (parts.size != 2 || parts[0].isEmpty() || parts[1].isEmpty()) {
                    sendLine("-ERR APOP requires username and digest")
                    return
                }
                val user = parts[0]
                val digest = parts[1]
                sessionScope.launch {
                    val secret = authProvider.getPasswordForChallenge(user)
                    val expected = secret?.let { MailAuthMechanism.computeApopDigest(apopTimestamp, it) }
                    if (expected != null && expected.equals(digest, ignoreCase = true)) {
                        enterTransactionState(user)
                    } else {
                        sendLine("-ERR APOP authentication failed")
                    }
                }
            }
            "AUTH" -> handleAuthCommand(arg)
            else -> sendLine("-ERR command '$cmd' invalid in AUTHORIZATION state")
        }
    }

    private fun handleTransactionCommand(cmd: String, arg: String) {
        when (cmd) {
            "STAT" -> {
                var count = 0
                var total = 0
                for (i in mailboxSnapshot.indices) {
                    if (i !in deletedIndices) {
                        count++
                        total += mailboxSnapshot[i].sizeOctets
                    }
                }
                sendLine("+OK $count $total")
            }
            "LIST" -> {
                if (arg.isEmpty()) {
                    var count = 0
                    var total = 0
                    val entries = StringBuilder()
                    for (i in mailboxSnapshot.indices) {
                        if (i !in deletedIndices) {
                            count++
                            val size = mailboxSnapshot[i].sizeOctets
                            total += size
                            entries.append("${i + 1} $size\r\n")
                        }
                    }
                    sendRaw("+OK $count messages ($total octets)\r\n${entries}.\r\n")
                } else {
                    val idx = parseMessageIndex(arg) ?: return
                    sendLine("+OK ${idx + 1} ${mailboxSnapshot[idx].sizeOctets}")
                }
            }
            "UIDL" -> {
                if (arg.isEmpty()) {
                    val entries = StringBuilder()
                    for (i in mailboxSnapshot.indices) {
                        if (i !in deletedIndices) {
                            entries.append("${i + 1} ${mailboxSnapshot[i].uid}\r\n")
                        }
                    }
                    sendRaw("+OK\r\n${entries}.\r\n")
                } else {
                    val idx = parseMessageIndex(arg) ?: return
                    sendLine("+OK ${idx + 1} ${mailboxSnapshot[idx].uid}")
                }
            }
            "RETR" -> {
                val idx = parseMessageIndex(arg) ?: return
                val msg = mailboxSnapshot[idx]
                sendLine("+OK ${msg.sizeOctets} octets")
                socket.write(KNodeBuffer.wrap(DotStuffingCodec.stuff(msg.rawBytes)))
            }
            "TOP" -> {
                val parts = arg.split(Regex("\\s+"))
                val msgNum = parts.getOrNull(0)
                val lineLimit = parts.getOrNull(1)?.toIntOrNull()
                if (msgNum == null || lineLimit == null || lineLimit < 0) {
                    sendLine("-ERR usage: TOP msg n")
                    return
                }
                val idx = parseMessageIndex(msgNum) ?: return
                val msg = mailboxSnapshot[idx]
                val truncated = extractTopBytes(msg.rawBytes, lineLimit)
                sendLine("+OK top of message follows")
                socket.write(KNodeBuffer.wrap(DotStuffingCodec.stuff(truncated)))
            }
            "DELE" -> {
                val idx = parseMessageIndex(arg, allowAlreadyDeleted = true) ?: return
                if (idx in deletedIndices) {
                    sendLine("-ERR message ${idx + 1} already deleted")
                } else {
                    deletedIndices.add(idx)
                    sendLine("+OK message ${idx + 1} deleted")
                }
            }
            "RSET" -> {
                deletedIndices.clear()
                var total = 0
                for (m in mailboxSnapshot) total += m.sizeOctets
                sendLine("+OK maildrop has ${mailboxSnapshot.size} messages ($total octets)")
            }
            else -> sendLine("-ERR unknown command '$cmd'")
        }
    }

    private fun handleCapa() {
        val sb = StringBuilder("+OK Capability list follows\r\n")
        sb.append("USER\r\n")
        sb.append("UIDL\r\n")
        sb.append("TOP\r\n")
        sb.append("RESP-CODES\r\n")
        sb.append("EXPIRE NEVER\r\n")
        sb.append("IMPLEMENTATION knode-pop3\r\n")
        if (!isTlsActive &&
            (options.security == MailSecurityMode.STARTTLS_OPTIONAL || options.security == MailSecurityMode.STARTTLS_REQUIRED)
        ) {
            sb.append("STLS\r\n")
        }
        val canAuth = !(options.security == MailSecurityMode.STARTTLS_REQUIRED && !isTlsActive)
        val saslMechs = options.allowedAuthMechanisms.filter { it != MailAuthMechanism.APOP }
        if (canAuth && saslMechs.isNotEmpty()) {
            sb.append("SASL ").append(saslMechs.joinToString(" ") { it.saslName }).append("\r\n")
        }
        sb.append(".\r\n")
        sendRaw(sb.toString())
    }

    private fun handleStls() {
        if (isTlsActive) {
            sendLine("-ERR TLS already active")
            return
        }
        if (options.security == MailSecurityMode.PLAIN) {
            sendLine("-ERR STLS not available")
            return
        }
        if (state != SessionState.AUTHORIZATION) {
            sendLine("-ERR STLS only permitted in AUTHORIZATION state")
            return
        }
        pausedForTls = true
        val rawSock = socket
        rawSock.pause()
        detachSocket()
        val leftover = drainLeftoverBytes()
        sendLine("+OK Begin TLS negotiation")
        rawSock.flush().finallyDo {
            KNodeTlsUpgrade.upgradeServer(rawSock, leftover, options.tlsOptions, eventLoop)
                .then { upgraded ->
                    lock.withLock {
                        tlsActiveFlag = true
                        pausedForTls = false
                        pendingUser = null
                        authStep = AuthStep.NONE
                    }
                    attachSocket(upgraded)
                }
                .catchError { err ->
                    if (server.listenerCount("error") > 0) {
                        server.emit("error", err)
                    }
                    close()
                }
        }
    }

    private fun handleQuit() {
        if (state == SessionState.TRANSACTION) {
            state = SessionState.UPDATE
            val user = authenticatedUser.orEmpty()
            val deletedUids = deletedIndices.map { mailboxSnapshot[it].uid }.toSet()
            sessionScope.launch {
                try {
                    mailboxStore.commitDeletions(user, deletedUids)
                    sendLine("+OK ${options.bannerHost} POP3 server signing off")
                } catch (err: Exception) {
                    if (err is CancellationException) throw err
                    sendLine("-ERR failed to update maildrop: ${err.message}")
                }
                flushEndAndClose()
            }
        } else {
            state = SessionState.UPDATE
            sendLine("+OK ${options.bannerHost} POP3 server signing off")
            sessionScope.launch {
                flushEndAndClose()
            }
        }
    }

    private suspend fun flushEndAndClose() {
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

    private fun handleAuthCommand(arg: String) {
        if (arg.isEmpty()) {
            sendLine("-ERR AUTH requires mechanism")
            return
        }
        val sp = arg.indexOf(' ')
        val mechName = (if (sp >= 0) arg.substring(0, sp) else arg).uppercase()
        val initial = if (sp >= 0) arg.substring(sp + 1).trim() else null
        val mech = MailAuthMechanism.fromSaslName(mechName)
        if (mech == null || mech !in options.allowedAuthMechanisms) {
            sendLine("-ERR unsupported authentication mechanism '$mechName'")
            return
        }
        when (mech) {
            MailAuthMechanism.PLAIN -> {
                if (initial != null) {
                    verifyPlainToken(initial)
                } else {
                    authStep = AuthStep.PLAIN_RESP
                    sendLine("+")
                }
            }
            MailAuthMechanism.LOGIN -> {
                if (initial != null) {
                    pendingAuthUser = decodeBase64Utf8(initial)
                    authStep = AuthStep.LOGIN_PASS
                    sendLine("+ ${encodeBase64Utf8("Password:")}")
                } else {
                    authStep = AuthStep.LOGIN_USER
                    sendLine("+ ${encodeBase64Utf8("Username:")}")
                }
            }
            MailAuthMechanism.CRAM_MD5 -> {
                pendingCramChallenge = "<${nextSessionId()}.${eventLoop.hook.currentTimeMillis()}@${options.bannerHost}>"
                authStep = AuthStep.CRAM_MD5_RESP
                sendLine("+ ${encodeBase64Utf8(pendingCramChallenge)}")
            }
            MailAuthMechanism.XOAUTH2 -> {
                if (initial != null) {
                    verifyXOAuth2Token(initial)
                } else {
                    authStep = AuthStep.XOAUTH2_RESP
                    sendLine("+")
                }
            }
            else -> sendLine("-ERR unsupported mechanism '$mechName'")
        }
    }

    private fun handleAuthContinuation(line: String) {
        if (line.trim() == "*") {
            authStep = AuthStep.NONE
            pendingAuthUser = ""
            pendingCramChallenge = ""
            sendLine("-ERR authentication aborted")
            return
        }
        when (authStep) {
            AuthStep.PLAIN_RESP -> {
                authStep = AuthStep.NONE
                verifyPlainToken(line.trim())
            }
            AuthStep.LOGIN_USER -> {
                pendingAuthUser = decodeBase64Utf8(line.trim())
                authStep = AuthStep.LOGIN_PASS
                sendLine("+ ${encodeBase64Utf8("Password:")}")
            }
            AuthStep.LOGIN_PASS -> {
                val user = pendingAuthUser
                pendingAuthUser = ""
                authStep = AuthStep.NONE
                val pass = decodeBase64Utf8(line.trim())
                sessionScope.launch {
                    if (authProvider.authenticatePlain(user, pass)) enterTransactionState(user)
                    else sendLine("-ERR authentication failed")
                }
            }
            AuthStep.CRAM_MD5_RESP -> {
                val challenge = pendingCramChallenge
                pendingCramChallenge = ""
                authStep = AuthStep.NONE
                val decoded = decodeBase64Utf8(line.trim())
                val sp = decoded.lastIndexOf(' ')
                if (sp <= 0) {
                    sendLine("-ERR invalid CRAM-MD5 response")
                    return
                }
                val user = decoded.substring(0, sp)
                val digest = decoded.substring(sp + 1)
                sessionScope.launch {
                    val expectedPass = authProvider.getPasswordForChallenge(user)
                    if (expectedPass != null && MailAuthMechanism.verifyCramMd5Digest(challenge, digest, expectedPass)) {
                        enterTransactionState(user)
                    } else {
                        sendLine("-ERR authentication failed")
                    }
                }
            }
            AuthStep.XOAUTH2_RESP -> {
                authStep = AuthStep.NONE
                verifyXOAuth2Token(line.trim())
            }
            AuthStep.NONE -> Unit
        }
    }

    private fun verifyPlainToken(b64: String) {
        val creds = try {
            MailAuthMechanism.decodePlain(b64)
        } catch (err: MailException) {
            if (server.listenerCount("error") > 0) {
                server.emit("error", err)
            }
            sendLine("-ERR malformed PLAIN credentials")
            return
        }
        val authUser = creds.second
        val authPass = creds.third
        sessionScope.launch {
            if (authProvider.authenticatePlain(authUser, authPass)) enterTransactionState(authUser)
            else sendLine("-ERR authentication failed")
        }
    }

    private fun verifyXOAuth2Token(b64: String) {
        val creds = try {
            MailAuthMechanism.decodeXOAuth2(b64)
        } catch (err: MailException) {
            if (server.listenerCount("error") > 0) {
                server.emit("error", err)
            }
            sendLine("-ERR malformed XOAUTH2 credentials")
            return
        }
        sessionScope.launch {
            if (authProvider.authenticateOAuth2(creds.first, creds.second)) enterTransactionState(creds.first)
            else sendLine("-ERR authentication failed")
        }
    }

    private suspend fun enterTransactionState(user: String) {
        val messages = mailboxStore.listMessages(user)
        mailboxSnapshot = messages
        deletedIndices.clear()
        authenticatedUser = user
        pendingUser = null
        state = SessionState.TRANSACTION
        var total = 0
        for (m in messages) total += m.sizeOctets
        sendLine("+OK $user maildrop ready (${messages.size} messages, $total octets)")
    }

    private fun parseMessageIndex(arg: String, allowAlreadyDeleted: Boolean = false): Int? {
        val num = arg.trim().toIntOrNull()
        if (num == null || num < 1 || num > mailboxSnapshot.size) {
            sendLine("-ERR no such message")
            return null
        }
        val idx = num - 1
        if (!allowAlreadyDeleted && idx in deletedIndices) {
            sendLine("-ERR message $num deleted")
            return null
        }
        return idx
    }

    private fun extractTopBytes(raw: ByteArray, maxBodyLines: Int): ByteArray {
        val text = raw.decodeToString().replace("\r\n", "\n")
        val sepIdx = text.indexOf("\n\n")
        val normalized = if (sepIdx < 0) {
            text
        } else {
            val headerPart = text.substring(0, sepIdx)
            val bodyPart = text.substring(sepIdx + 2)
            if (maxBodyLines <= 0) {
                "$headerPart\n\n"
            } else {
                val bodyLines = bodyPart.split('\n').take(maxBodyLines).joinToString("\n")
                "$headerPart\n\n$bodyLines"
            }
        }
        return normalized.replace("\n", "\r\n").encodeToByteArray()
    }

    private fun drainLeftoverBytes(): ByteArray = lock.withLock {
        val out = ByteArray(lineBytes.size + leftoverTlsBytes.size)
        var pos = 0
        for (b in lineBytes) out[pos++] = b
        for (b in leftoverTlsBytes) out[pos++] = b
        lineBytes.clear()
        leftoverTlsBytes.clear()
        out
    }

    private fun decodeBase64Utf8(b64: String): String =
        KNodeBuffer.from(b64, KNodeBufferEncoding.BASE64).toString(KNodeBufferEncoding.UTF8)

    private fun encodeBase64Utf8(text: String): String =
        KNodeBuffer.from(text, KNodeBufferEncoding.UTF8).toString(KNodeBufferEncoding.BASE64)

    private fun sendLine(line: String) {
        socket.write(KNodeBuffer.from("$line\r\n", KNodeBufferEncoding.UTF8))
    }

    private fun sendRaw(raw: String) {
        socket.write(KNodeBuffer.from(raw, KNodeBufferEncoding.UTF8))
    }

    private companion object {
        private val counterLock = KNodePlatformLock()
        private var sessionCounter = 1L

        fun nextSessionId(): Long = counterLock.withLock { sessionCounter++ }
    }
}
