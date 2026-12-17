package com.nexustools.knode.mail.imap

import com.nexustools.knode.api.KNodeNetModule
import com.nexustools.knode.api.KNodeTlsModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.mail.common.MailAuthMechanism
import com.nexustools.knode.mail.common.MailException
import com.nexustools.knode.mail.common.MailSecurityMode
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
 * Promise- and coroutine-first async IMAP4rev1/rev2 client supporting tagged command pipelining,
 * capability discovery, `STARTTLS` & Implicit IMAPS, `LOGIN`/`AUTHENTICATE`, `SELECT`/`EXAMINE`,
 * `LIST`/`LSUB`/`STATUS`, `FETCH`, `SEARCH`, `STORE`, `COPY`/`MOVE` (`UIDPLUS`), `APPEND`,
 * `EXPUNGE`, and `IDLE` (RFC 2177) real-time push notifications.
 */
open class ImapClient(
    val options: ImapClientOptions = ImapClientOptions(),
    val eventLoop: KNodeEventLoop = KNodeEventLoop.current()
) : KNodeEventEmitter() {
    private class PendingTagged(
        val tag: String,
        val commandName: String,
        val resolvers: KNodePromiseResolvers<ImapTaggedResponse>,
        val untaggedLines: MutableList<String> = mutableListOf(),
        val untaggedFrames: MutableList<ImapTokenizer.WireFrame> = mutableListOf(),
        var timer: KNodeTimerHandle? = null,
        var onContinuation: ((String) -> Unit)? = null
    )

    private val lock = KNodePlatformLock()
    private val wireReader = ImapTokenizer.WireReader()
    private val pendingTagged = linkedMapOf<String, PendingTagged>()
    private var greetingWaiter: KNodePromiseResolvers<String>? = null
    private var greetingReceived: String? = null
    private var tagCounter = 0

    private var transport: KNodeDuplex? = null
    private val transportDisposables = mutableListOf<KNodeDisposable>()
    private var connectedFlag = false
    private var tlsActiveFlag = false
    private var serverCapabilities = setOf<String>()
    private var idleTag: String? = null
    private var idleListener: ((String) -> Unit)? = null

    val isConnected: Boolean
        get() = lock.withLock { connectedFlag }

    val isTlsActive: Boolean
        get() = lock.withLock { tlsActiveFlag }

    val capabilities: Set<String>
        get() = lock.withLock { serverCapabilities }

    val isIdling: Boolean
        get() = lock.withLock { idleTag != null }

    private fun netModule(): KNodeNetModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.NET) as? KNodeNetModule) ?: KNodeNet

    private fun tlsModule(): KNodeTlsModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.TLS) as? KNodeTlsModule) ?: KNodeTls

    fun connect(): KNodePromise<Set<String>> {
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
            awaitGreeting().thenCompose { greetingLine ->
                extractCapabilityFromLine(greetingLine)
                if (lock.withLock { serverCapabilities.isEmpty() }) {
                    capability()
                } else {
                    KNodePromise.resolve(capabilities, eventLoop)
                }
            }.thenCompose { caps ->
                val needStartTls = !tlsActiveFlag && (
                    options.security == MailSecurityMode.STARTTLS_REQUIRED ||
                        (options.security == MailSecurityMode.STARTTLS_OPTIONAL && "STARTTLS" in caps)
                    )
                if (needStartTls) {
                    if ("STARTTLS" !in caps && options.security == MailSecurityMode.STARTTLS_REQUIRED) {
                        throw MailException("IMAP server does not advertise STARTTLS", command = "STARTTLS")
                    }
                    startTls().thenCompose { capability() }
                } else {
                    KNodePromise.resolve(caps, eventLoop)
                }
            }.thenCompose { finalCaps ->
                val user = options.username
                when {
                    user != null && options.accessToken != null ->
                        authenticate(MailAuthMechanism.XOAUTH2, user, options.accessToken).thenCompose {
                            if (lock.withLock { serverCapabilities.isEmpty() }) capability() else KNodePromise.resolve(capabilities, eventLoop)
                        }
                    user != null && options.password != null ->
                        login(user, options.password).then { capabilities }
                    else -> KNodePromise.resolve(finalCaps, eventLoop)
                }
            }
        }
    }

    suspend fun connectAwait(): Set<String> = connect().await()

    fun capability(): KNodePromise<Set<String>> = sendTagged("CAPABILITY").then { resp ->
        ensureOk(resp, "CAPABILITY")
        for (line in resp.untaggedLines) {
            if (line.uppercase().startsWith("CAPABILITY ")) {
                parseCapabilitiesList(line.substring(11))
            }
        }
        capabilities
    }

    suspend fun capabilityAwait(): Set<String> = capability().await()

    fun startTls(): KNodePromise<Unit> = sendTagged("STARTTLS").thenCompose { resp ->
        ensureOk(resp, "STARTTLS")
        val rawSock = lock.withLock { transport }
            ?: throw MailException("IMAP socket missing before STARTTLS")
        detachTransport()
        val leftover = wireReader.drainLeftoverBytes()
        wireReader.reset()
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
            lock.withLock {
                tlsActiveFlag = true
                serverCapabilities = emptySet()
            }
        }
    }

    suspend fun startTlsAwait(): Unit = startTls().await()

    fun login(username: String, password: String): KNodePromise<ImapTaggedResponse> =
        sendTagged("LOGIN", listOf(ImapTokenizer.quoteString(username), ImapTokenizer.quoteString(password))).then { resp ->
            ensureOk(resp, "LOGIN")
            extractBracketedCapability(resp.text)
            resp
        }

    suspend fun loginAwait(username: String, password: String): ImapTaggedResponse = login(username, password).await()

    fun authenticate(
        mechanism: MailAuthMechanism,
        username: String,
        secret: String
    ): KNodePromise<ImapTaggedResponse> {
        val saslPayload = when (mechanism) {
            MailAuthMechanism.PLAIN -> MailAuthMechanism.encodePlain(username, secret)
            MailAuthMechanism.XOAUTH2 -> MailAuthMechanism.encodeXOAuth2(username, secret)
            else -> return KNodePromise.reject(MailException("Unsupported IMAP AUTHENTICATE mechanism: $mechanism"), eventLoop)
        }
        val useIr = "SASL-IR" in capabilities
        return if (useIr) {
            sendTagged("AUTHENTICATE", listOf(mechanism.saslName, saslPayload)).then { resp ->
                ensureOk(resp, "AUTHENTICATE")
                resp
            }
        } else {
            sendTaggedWithContinuation(
                commandName = "AUTHENTICATE",
                arguments = listOf(mechanism.saslName),
                onContinuation = { _ ->
                    lock.withLock { transport }?.write(KNodeBuffer.from("$saslPayload\r\n", KNodeBufferEncoding.UTF8))
                }
            ).then { resp ->
                ensureOk(resp, "AUTHENTICATE")
                resp
            }
        }
    }

    suspend fun authenticateAwait(
        mechanism: MailAuthMechanism,
        username: String,
        secret: String
    ): ImapTaggedResponse = authenticate(mechanism, username, secret).await()

    fun list(reference: String = "", pattern: String = "*"): KNodePromise<List<ImapMailboxInfo>> =
        sendTagged("LIST", listOf(ImapTokenizer.quoteString(reference), ImapTokenizer.quoteString(pattern))).then { resp ->
            ensureOk(resp, "LIST")
            parseListResponses(resp, "LIST")
        }

    suspend fun listAwait(reference: String = "", pattern: String = "*"): List<ImapMailboxInfo> =
        list(reference, pattern).await()

    fun lsub(reference: String = "", pattern: String = "*"): KNodePromise<List<ImapMailboxInfo>> =
        sendTagged("LSUB", listOf(ImapTokenizer.quoteString(reference), ImapTokenizer.quoteString(pattern))).then { resp ->
            ensureOk(resp, "LSUB")
            parseListResponses(resp, "LSUB")
        }

    suspend fun lsubAwait(reference: String = "", pattern: String = "*"): List<ImapMailboxInfo> =
        lsub(reference, pattern).await()

    fun subscribe(mailbox: String): KNodePromise<ImapTaggedResponse> =
        sendTagged("SUBSCRIBE", listOf(ImapTokenizer.quoteString(mailbox))).then { resp ->
            ensureOk(resp, "SUBSCRIBE")
            resp
        }

    fun unsubscribe(mailbox: String): KNodePromise<ImapTaggedResponse> =
        sendTagged("UNSUBSCRIBE", listOf(ImapTokenizer.quoteString(mailbox))).then { resp ->
            ensureOk(resp, "UNSUBSCRIBE")
            resp
        }

    fun create(mailbox: String): KNodePromise<ImapTaggedResponse> =
        sendTagged("CREATE", listOf(ImapTokenizer.quoteString(mailbox))).then { resp ->
            ensureOk(resp, "CREATE")
            resp
        }

    suspend fun createAwait(mailbox: String): ImapTaggedResponse = create(mailbox).await()

    fun delete(mailbox: String): KNodePromise<ImapTaggedResponse> =
        sendTagged("DELETE", listOf(ImapTokenizer.quoteString(mailbox))).then { resp ->
            ensureOk(resp, "DELETE")
            resp
        }

    suspend fun deleteAwait(mailbox: String): ImapTaggedResponse = delete(mailbox).await()

    fun rename(oldName: String, newName: String): KNodePromise<ImapTaggedResponse> =
        sendTagged("RENAME", listOf(ImapTokenizer.quoteString(oldName), ImapTokenizer.quoteString(newName))).then { resp ->
            ensureOk(resp, "RENAME")
            resp
        }

    suspend fun renameAwait(oldName: String, newName: String): ImapTaggedResponse = rename(oldName, newName).await()

    fun status(
        mailbox: String,
        items: List<String> = listOf("MESSAGES", "RECENT", "UIDNEXT", "UIDVALIDITY", "UNSEEN")
    ): KNodePromise<ImapMailboxInfo> =
        sendTagged("STATUS", listOf(ImapTokenizer.quoteString(mailbox), "(${items.joinToString(" ")})")).then { resp ->
            ensureOk(resp, "STATUS")
            parseStatusResponse(mailbox, resp)
        }

    suspend fun statusAwait(mailbox: String): ImapMailboxInfo = status(mailbox).await()

    fun select(mailbox: String): KNodePromise<ImapMailboxInfo> = selectOrExamine(mailbox, readOnly = false)

    suspend fun selectAwait(mailbox: String): ImapMailboxInfo = select(mailbox).await()

    fun examine(mailbox: String): KNodePromise<ImapMailboxInfo> = selectOrExamine(mailbox, readOnly = true)

    suspend fun examineAwait(mailbox: String): ImapMailboxInfo = examine(mailbox).await()

    private fun selectOrExamine(mailbox: String, readOnly: Boolean): KNodePromise<ImapMailboxInfo> {
        val cmd = if (readOnly) "EXAMINE" else "SELECT"
        return sendTagged(cmd, listOf(ImapTokenizer.quoteString(mailbox))).then { resp ->
            ensureOk(resp, cmd)
            parseSelectResponse(mailbox, resp, readOnly)
        }
    }

    fun fetch(
        sequenceSet: String,
        items: String = "(UID FLAGS RFC822.SIZE BODY[])",
        uid: Boolean = false
    ): KNodePromise<List<ImapFetchItem>> =
        sendTaggedRaw(if (uid) "UID FETCH" else "FETCH", "$sequenceSet $items").then { (resp, frames) ->
            ensureOk(resp, "FETCH")
            parseFetchFrames(frames)
        }

    suspend fun fetchAwait(
        sequenceSet: String,
        items: String = "(UID FLAGS RFC822.SIZE BODY[])",
        uid: Boolean = false
    ): List<ImapFetchItem> = fetch(sequenceSet, items, uid).await()

    fun search(criteria: ImapSearchCriteria = ImapSearchCriteria.All, uid: Boolean = false): KNodePromise<List<Long>> =
        sendTaggedRaw(if (uid) "UID SEARCH" else "SEARCH", criteria.toImapString()).then { (resp, _) ->
            ensureOk(resp, "SEARCH")
            val ids = mutableListOf<Long>()
            for (line in resp.untaggedLines) {
                if (line.uppercase().startsWith("SEARCH")) {
                    val tail = line.substring(6).trim()
                    if (tail.isNotEmpty()) {
                        for (tok in tail.split(Regex("\\s+"))) {
                            tok.toLongOrNull()?.let { ids.add(it) }
                        }
                    }
                }
            }
            ids
        }

    suspend fun searchAwait(criteria: ImapSearchCriteria = ImapSearchCriteria.All, uid: Boolean = false): List<Long> =
        search(criteria, uid).await()

    fun store(
        sequenceSet: String,
        action: String,
        flags: List<String>,
        uid: Boolean = false
    ): KNodePromise<List<ImapFetchItem>> =
        sendTaggedRaw(if (uid) "UID STORE" else "STORE", "$sequenceSet $action (${flags.joinToString(" ")})").then { (resp, frames) ->
            ensureOk(resp, "STORE")
            parseFetchFrames(frames)
        }

    suspend fun storeAwait(
        sequenceSet: String,
        action: String,
        flags: List<String>,
        uid: Boolean = false
    ): List<ImapFetchItem> = store(sequenceSet, action, flags, uid).await()

    fun copy(sequenceSet: String, destinationMailbox: String, uid: Boolean = false): KNodePromise<ImapTaggedResponse> =
        sendTagged(if (uid) "UID COPY" else "COPY", listOf(sequenceSet, ImapTokenizer.quoteString(destinationMailbox))).then { resp ->
            ensureOk(resp, "COPY")
            resp
        }

    suspend fun copyAwait(sequenceSet: String, destinationMailbox: String, uid: Boolean = false): ImapTaggedResponse =
        copy(sequenceSet, destinationMailbox, uid).await()

    fun move(sequenceSet: String, destinationMailbox: String, uid: Boolean = false): KNodePromise<ImapTaggedResponse> =
        sendTagged(if (uid) "UID MOVE" else "MOVE", listOf(sequenceSet, ImapTokenizer.quoteString(destinationMailbox))).then { resp ->
            ensureOk(resp, "MOVE")
            resp
        }

    suspend fun moveAwait(sequenceSet: String, destinationMailbox: String, uid: Boolean = false): ImapTaggedResponse =
        move(sequenceSet, destinationMailbox, uid).await()

    fun append(
        mailbox: String,
        rawMessage: ByteArray,
        flags: List<String> = emptyList(),
        internalDate: String? = null
    ): KNodePromise<ImapTaggedResponse> {
        val args = mutableListOf(ImapTokenizer.quoteString(mailbox))
        if (flags.isNotEmpty()) {
            args.add("(${flags.joinToString(" ")})")
        }
        if (internalDate != null) {
            args.add(ImapTokenizer.quoteString(internalDate))
        }
        val literalPlus = "LITERAL+" in capabilities || "LITERAL-" in capabilities
        return if (literalPlus) {
            args.add("{${rawMessage.size}+}")
            val tag = nextTag()
            val header = "$tag APPEND ${args.joinToString(" ")}\r\n".encodeToByteArray()
            val sock = lock.withLock { transport }
                ?: return KNodePromise.reject(MailException("IMAP client not connected"), eventLoop)
            val entry = registerPending(tag, "APPEND", null)
            sock.write(KNodeBuffer.wrap(header + rawMessage + "\r\n".encodeToByteArray()))
            entry.resolvers.promise.then { resp ->
                ensureOk(resp, "APPEND")
                resp
            }
        } else {
            args.add("{${rawMessage.size}}")
            sendTaggedWithContinuation(
                commandName = "APPEND",
                arguments = args,
                onContinuation = { _ ->
                    val sock = lock.withLock { transport } ?: return@sendTaggedWithContinuation
                    sock.write(KNodeBuffer.wrap(rawMessage + "\r\n".encodeToByteArray()))
                }
            ).then { resp ->
                ensureOk(resp, "APPEND")
                resp
            }
        }
    }

    suspend fun appendAwait(
        mailbox: String,
        rawMessage: ByteArray,
        flags: List<String> = emptyList(),
        internalDate: String? = null
    ): ImapTaggedResponse = append(mailbox, rawMessage, flags, internalDate).await()

    fun check(): KNodePromise<ImapTaggedResponse> = sendTagged("CHECK").then { ensureOk(it, "CHECK"); it }

    fun closeMailbox(): KNodePromise<ImapTaggedResponse> = sendTagged("CLOSE").then { ensureOk(it, "CLOSE"); it }

    suspend fun closeMailboxAwait(): ImapTaggedResponse = closeMailbox().await()

    fun expunge(): KNodePromise<List<Int>> = sendTagged("EXPUNGE").then { resp ->
        ensureOk(resp, "EXPUNGE")
        resp.untaggedLines.mapNotNull { line ->
            val parts = line.trim().split(' ')
            if (parts.size >= 2 && parts[1].equals("EXPUNGE", ignoreCase = true)) {
                parts[0].toIntOrNull()
            } else {
                null
            }
        }
    }

    suspend fun expungeAwait(): List<Int> = expunge().await()

    fun idle(onUntagged: (String) -> Unit): KNodePromise<Unit> {
        val sock = lock.withLock { transport }
            ?: return KNodePromise.reject(MailException("IMAP client not connected"), eventLoop)
        if (lock.withLock { idleTag != null }) {
            return KNodePromise.reject(MailException("IMAP IDLE already active"), eventLoop)
        }
        val tag = nextTag()
        val readyResolvers = KNodePromise.withResolvers<Unit>(eventLoop)
        val completionEntry = registerPending(tag, "IDLE") { _ ->
            lock.withLock {
                idleTag = tag
                idleListener = onUntagged
            }
            readyResolvers.resolve(Unit)
        }
        completionEntry.resolvers.promise.then { Unit }.catchError { err ->
            lock.withLock {
                if (idleTag == tag) {
                    idleTag = null
                    idleListener = null
                }
            }
            if (!readyResolvers.promise.state.name.equals("FULFILLED")) {
                readyResolvers.reject(err)
            }
        }
        sock.write(KNodeBuffer.from("$tag IDLE\r\n", KNodeBufferEncoding.UTF8))
        return readyResolvers.promise
    }

    suspend fun idleAwait(onUntagged: (String) -> Unit): Unit = idle(onUntagged).await()

    fun stopIdle(): KNodePromise<ImapTaggedResponse> {
        val activePair = lock.withLock {
            val t = idleTag
            if (t == null) {
                null
            } else {
                val e = pendingTagged[t]
                idleTag = null
                idleListener = null
                t to e
            }
        } ?: return KNodePromise.reject(MailException("IMAP IDLE is not active"), eventLoop)
        val (tag, entry) = activePair
        val sock = lock.withLock { transport }
            ?: return KNodePromise.reject(MailException("IMAP client not connected"), eventLoop)
        sock.write(KNodeBuffer.from("DONE\r\n", KNodeBufferEncoding.UTF8))
        return (entry?.resolvers?.promise ?: KNodePromise.resolve(ImapTaggedResponse(tag, "OK"), eventLoop)).then { resp ->
            ensureOk(resp, "IDLE")
            resp
        }
    }

    suspend fun stopIdleAwait(): ImapTaggedResponse = stopIdle().await()

    fun noop(): KNodePromise<ImapTaggedResponse> = sendTagged("NOOP").then { ensureOk(it, "NOOP"); it }

    suspend fun noopAwait(): ImapTaggedResponse = noop().await()

    fun logout(): KNodePromise<ImapTaggedResponse> = sendTagged("LOGOUT").thenCompose { resp ->
        close().then { resp }
    }

    suspend fun logoutAwait(): ImapTaggedResponse = logout().await()

    fun close(): KNodePromise<Unit> {
        val sock = lock.withLock {
            connectedFlag = false
            idleTag = null
            idleListener = null
            val s = transport
            transport = null
            s
        }
        detachTransport()
        rejectAllPending(MailException("IMAP connection closed"))
        return sock?.close() ?: KNodePromise.resolve(Unit, eventLoop)
    }

    suspend fun closeAwait(): Unit = close().await()

    private fun nextTag(): String = lock.withLock {
        tagCounter++
        "A" + tagCounter.toString().padStart(4, '0')
    }

    private fun sendTagged(commandName: String, arguments: List<String> = emptyList()): KNodePromise<ImapTaggedResponse> =
        sendTaggedRaw(commandName, arguments.joinToString(" ")).then { it.first }

    private fun sendTaggedRaw(
        commandName: String,
        argLine: String
    ): KNodePromise<Pair<ImapTaggedResponse, List<ImapTokenizer.WireFrame>>> {
        val sock = lock.withLock { transport }
            ?: return KNodePromise.reject(MailException("IMAP client not connected"), eventLoop)
        val tag = nextTag()
        val fullLine = if (argLine.isEmpty()) "$tag $commandName\r\n" else "$tag $commandName $argLine\r\n"
        val entry = registerPending(tag, commandName, null)
        val outResolvers = KNodePromise.withResolvers<Pair<ImapTaggedResponse, List<ImapTokenizer.WireFrame>>>(eventLoop)
        entry.resolvers.promise.then { resp ->
            outResolvers.resolve(resp to entry.untaggedFrames.toList())
        }.catchError { err ->
            outResolvers.reject(err)
        }
        sock.write(KNodeBuffer.from(fullLine, KNodeBufferEncoding.UTF8))
        return outResolvers.promise
    }

    private fun sendTaggedWithContinuation(
        commandName: String,
        arguments: List<String>,
        onContinuation: (String) -> Unit
    ): KNodePromise<ImapTaggedResponse> {
        val sock = lock.withLock { transport }
            ?: return KNodePromise.reject(MailException("IMAP client not connected"), eventLoop)
        val tag = nextTag()
        val argStr = if (arguments.isEmpty()) "" else " " + arguments.joinToString(" ")
        val entry = registerPending(tag, commandName, onContinuation)
        sock.write(KNodeBuffer.from("$tag $commandName$argStr\r\n", KNodeBufferEncoding.UTF8))
        return entry.resolvers.promise
    }

    private fun registerPending(
        tag: String,
        commandName: String,
        onContinuation: ((String) -> Unit)?
    ): PendingTagged {
        val resolvers = KNodePromise.withResolvers<ImapTaggedResponse>(eventLoop)
        val entry = PendingTagged(tag, commandName, resolvers, onContinuation = onContinuation)
        if (options.commandTimeoutMs > 0L && commandName != "IDLE") {
            val timer = eventLoop.setTimeout(options.commandTimeoutMs) {
                val removed = lock.withLock { pendingTagged.remove(tag) }
                if (removed != null) {
                    removed.resolvers.reject(MailException("IMAP command '$commandName' timed out", command = commandName))
                }
            }
            timer.unref()
            entry.timer = timer
        }
        lock.withLock { pendingTagged[tag] = entry }
        return entry
    }

    private fun awaitGreeting(): KNodePromise<String> {
        val ready = lock.withLock { greetingReceived }
        if (ready != null) return KNodePromise.resolve(ready, eventLoop)
        val res = KNodePromise.withResolvers<String>(eventLoop)
        lock.withLock { greetingWaiter = res }
        return res.promise
    }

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
                val frames = wireReader.feed(buf.toByteArray())
                for (frame in frames) {
                    handleIncomingFrame(frame)
                }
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
            rejectAllPending(MailException("IMAP server closed connection"))
        }
        val d4 = sock.onClose {
            lock.withLock { connectedFlag = false }
            rejectAllPending(MailException("IMAP connection closed"))
            emit("close")
        }
        lock.withLock {
            transportDisposables.addAll(listOf(d1, d2, d3, d4))
        }
    }

    private fun detachTransport() {
        val copy = lock.withLock {
            val l = transportDisposables.toList()
            transportDisposables.clear()
            l
        }
        for (d in copy) d.dispose()
    }

    private fun handleIncomingFrame(frame: ImapTokenizer.WireFrame) {
        val line = frame.combinedText
        if (line.startsWith("+")) {
            val contHandler = lock.withLock {
                pendingTagged.values.firstOrNull { it.onContinuation != null }?.let { entry ->
                    val h = entry.onContinuation
                    entry.onContinuation = null
                    h
                }
            }
            contHandler?.invoke(line.substring(1).trim())
            return
        }
        if (line.startsWith("* ")) {
            val payload = line.substring(2)
            val waiter = lock.withLock {
                if (greetingReceived == null) {
                    greetingReceived = payload
                    val w = greetingWaiter
                    greetingWaiter = null
                    w
                } else {
                    null
                }
            }
            if (waiter != null) {
                waiter.resolve(payload)
                return
            }
            emit("untagged", payload)
            val idleCb = lock.withLock { if (idleTag != null) idleListener else null }
            if (idleCb != null) {
                idleCb(payload)
                return
            }
            lock.withLock {
                val first = pendingTagged.values.firstOrNull()
                if (first != null) {
                    first.untaggedLines.add(payload)
                    first.untaggedFrames.add(frame)
                }
            }
            return
        }
        val space1 = line.indexOf(' ')
        if (space1 > 0) {
            val tag = line.substring(0, space1)
            val rest = line.substring(space1 + 1)
            val space2 = rest.indexOf(' ')
            val status = (if (space2 < 0) rest else rest.substring(0, space2)).uppercase()
            val text = if (space2 < 0) "" else rest.substring(space2 + 1)
            val respCode = if (text.startsWith("[") && text.contains(']')) {
                text.substring(1, text.indexOf(']'))
            } else {
                null
            }
            val entry = lock.withLock { pendingTagged.remove(tag) }
            if (entry != null) {
                entry.timer?.cancel()
                val literals = entry.untaggedFrames.flatMap { it.literals }
                entry.resolvers.resolve(
                    ImapTaggedResponse(
                        tag = tag,
                        status = status,
                        responseCode = respCode,
                        text = text,
                        untaggedLines = entry.untaggedLines.toList(),
                        literals = literals
                    )
                )
            }
        }
    }

    private fun rejectAllPending(err: Throwable) {
        val g = lock.withLock {
            val w = greetingWaiter
            greetingWaiter = null
            w
        }
        g?.reject(err)
        val entries = lock.withLock {
            val l = pendingTagged.values.toList()
            pendingTagged.clear()
            l
        }
        for (e in entries) {
            e.timer?.cancel()
            e.resolvers.reject(err)
        }
    }

    private fun extractCapabilityFromLine(line: String) {
        extractBracketedCapability(line)
        if (line.uppercase().contains("CAPABILITY ")) {
            val after = line.substringAfter("CAPABILITY ", "")
            if (after.isNotEmpty()) parseCapabilitiesList(after.substringBefore(']'))
        }
    }

    private fun extractBracketedCapability(text: String) {
        val start = text.indexOf("[CAPABILITY ", ignoreCase = true)
        if (start >= 0) {
            val end = text.indexOf(']', start)
            val inner = if (end > start) text.substring(start + 12, end) else text.substring(start + 12)
            parseCapabilitiesList(inner)
        }
    }

    private fun parseCapabilitiesList(raw: String) {
        val tokens = raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.map { it.uppercase() }.toSet()
        if (tokens.isNotEmpty()) {
            lock.withLock { serverCapabilities = tokens }
        }
    }

    private fun parseListResponses(resp: ImapTaggedResponse, verb: String): List<ImapMailboxInfo> {
        val list = mutableListOf<ImapMailboxInfo>()
        for (line in resp.untaggedLines) {
            if (!line.uppercase().startsWith("$verb ")) continue
            val frame = ImapTokenizer.WireFrame(listOf(line.substring(verb.length + 1)), emptyList())
            val tokens = ImapTokenizer.parseTokens(frame)
            if (tokens.size >= 3) {
                val attrs = (tokens[0] as? ImapTokenizer.ListToken)?.items
                    ?.mapNotNull { ImapTokenizer.tokenAsString(it) }?.toSet() ?: emptySet()
                val delim = ImapTokenizer.tokenAsString(tokens[1]) ?: "/"
                val name = ImapTokenizer.tokenAsString(tokens[2]) ?: continue
                list.add(ImapMailboxInfo(name = name, delimiter = delim, attributes = attrs))
            }
        }
        return list
    }

    private fun parseStatusResponse(mailbox: String, resp: ImapTaggedResponse): ImapMailboxInfo {
        var exists = 0
        var recent = 0
        var unseen: Int? = null
        var uidValidity = 1L
        var uidNext = 1L
        for (line in resp.untaggedLines) {
            if (!line.uppercase().startsWith("STATUS ")) continue
            val frame = ImapTokenizer.WireFrame(listOf(line.substring(7)), emptyList())
            val tokens = ImapTokenizer.parseTokens(frame)
            val kvList = (tokens.lastOrNull() as? ImapTokenizer.ListToken)?.items ?: continue
            var i = 0
            while (i + 1 < kvList.size) {
                val k = ImapTokenizer.tokenAsString(kvList[i])?.uppercase()
                val v = ImapTokenizer.tokenAsString(kvList[i + 1])?.toLongOrNull()
                if (v != null) {
                    when (k) {
                        "MESSAGES" -> exists = v.toInt()
                        "RECENT" -> recent = v.toInt()
                        "UNSEEN" -> unseen = v.toInt()
                        "UIDVALIDITY" -> uidValidity = v
                        "UIDNEXT" -> uidNext = v
                    }
                }
                i += 2
            }
        }
        return ImapMailboxInfo(
            name = mailbox,
            exists = exists,
            recent = recent,
            unseen = unseen,
            uidValidity = uidValidity,
            uidNext = uidNext
        )
    }

    private fun parseSelectResponse(mailbox: String, resp: ImapTaggedResponse, readOnly: Boolean): ImapMailboxInfo {
        var exists = 0
        var recent = 0
        var unseen: Int? = null
        var uidValidity = 1L
        var uidNext = 1L
        var flags = listOf("\\Answered", "\\Flagged", "\\Deleted", "\\Seen", "\\Draft")
        var permFlags = flags
        for (line in resp.untaggedLines) {
            val upper = line.uppercase()
            when {
                upper.endsWith(" EXISTS") -> exists = line.substringBefore(' ').toIntOrNull() ?: exists
                upper.endsWith(" RECENT") -> recent = line.substringBefore(' ').toIntOrNull() ?: recent
                upper.startsWith("FLAGS ") -> {
                    val inner = line.substringAfter('(').substringBeforeLast(')')
                    flags = inner.split(Regex("\\s+")).filter { it.isNotEmpty() }
                }
                upper.contains("[UIDVALIDITY ") -> {
                    uidValidity = line.substringAfter("[UIDVALIDITY ").substringBefore(']').toLongOrNull() ?: uidValidity
                }
                upper.contains("[UIDNEXT ") -> {
                    uidNext = line.substringAfter("[UIDNEXT ").substringBefore(']').toLongOrNull() ?: uidNext
                }
                upper.contains("[UNSEEN ") -> {
                    unseen = line.substringAfter("[UNSEEN ").substringBefore(']').toIntOrNull()
                }
                upper.contains("[PERMANENTFLAGS ") -> {
                    val inner = line.substringAfter("[PERMANENTFLAGS (").substringBefore(')')
                    permFlags = inner.split(Regex("\\s+")).filter { it.isNotEmpty() }
                }
            }
        }
        val actualReadOnly = readOnly || resp.text.contains("[READ-ONLY]", ignoreCase = true)
        return ImapMailboxInfo(
            name = mailbox,
            exists = exists,
            recent = recent,
            unseen = unseen,
            uidValidity = uidValidity,
            uidNext = uidNext,
            flags = flags,
            permanentFlags = permFlags,
            readOnly = actualReadOnly
        )
    }

    private fun parseFetchFrames(frames: List<ImapTokenizer.WireFrame>): List<ImapFetchItem> {
        val out = mutableListOf<ImapFetchItem>()
        for (frame in frames) {
            val tokens = ImapTokenizer.parseTokens(frame)
            val baseIdx = if (ImapTokenizer.tokenAsString(tokens.firstOrNull()) == "*") 1 else 0
            if (tokens.size < baseIdx + 3) continue
            val seq = ImapTokenizer.tokenAsString(tokens[baseIdx])?.toIntOrNull() ?: continue
            val kind = ImapTokenizer.tokenAsString(tokens[baseIdx + 1]) ?: continue
            if (!kind.equals("FETCH", ignoreCase = true)) continue
            val pairs = (tokens[baseIdx + 2] as? ImapTokenizer.ListToken)?.items ?: continue

            var uid: Long? = null
            var flags: Set<String> = emptySet()
            var internalDate: String? = null
            var rfc822Size: Long? = null
            var rawBody: ByteArray? = null
            var headerBytes: ByteArray? = null
            var textBytes: ByteArray? = null
            val attrs = linkedMapOf<String, Any?>()

            var i = 0
            while (i + 1 < pairs.size) {
                val key = ImapTokenizer.tokenAsString(pairs[i])?.uppercase() ?: ""
                val valTok = pairs[i + 1]
                when {
                    key == "UID" -> uid = ImapTokenizer.tokenAsString(valTok)?.toLongOrNull()
                    key == "FLAGS" && valTok is ImapTokenizer.ListToken -> {
                        flags = valTok.items.mapNotNull { ImapTokenizer.tokenAsString(it) }.toSet()
                    }
                    key == "INTERNALDATE" -> internalDate = ImapTokenizer.tokenAsString(valTok)
                    key == "RFC822.SIZE" -> rfc822Size = ImapTokenizer.tokenAsString(valTok)?.toLongOrNull()
                    key == "RFC822" || key == "BODY[]" -> rawBody = ImapTokenizer.tokenAsBytes(valTok)
                    key == "RFC822.HEADER" || key == "BODY[HEADER]" -> headerBytes = ImapTokenizer.tokenAsBytes(valTok)
                    key == "RFC822.TEXT" || key == "BODY[TEXT]" -> textBytes = ImapTokenizer.tokenAsBytes(valTok)
                    else -> attrs[key] = ImapTokenizer.tokenAsString(valTok)
                }
                i += 2
            }
            out.add(
                ImapFetchItem(
                    sequenceNumber = seq,
                    uid = uid,
                    flags = flags,
                    internalDate = internalDate,
                    rfc822Size = rfc822Size,
                    rawBody = rawBody,
                    headerBytes = headerBytes,
                    textBytes = textBytes,
                    attributes = attrs
                )
            )
        }
        return out
    }

    private fun ensureOk(resp: ImapTaggedResponse, command: String) {
        if (!resp.isOk) {
            throw MailException(
                message = "IMAP $command failed (${resp.status}): ${resp.text}",
                command = command
            )
        }
    }
}
