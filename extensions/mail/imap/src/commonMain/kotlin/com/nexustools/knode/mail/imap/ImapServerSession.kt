package com.nexustools.knode.mail.imap

import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.mail.common.MailAuthMechanism
import com.nexustools.knode.mail.common.MailAuthProvider
import com.nexustools.knode.mail.common.MailSecurityMode
import com.nexustools.knode.mail.common.MimeParser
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
 * Per-connection RFC 3501 / 9051 / 2177 / 6851 IMAP4rev1 server state machine
 * (`NOT_AUTHENTICATED`, `AUTHENTICATED`, `SELECTED`, `LOGOUT`) with `STARTTLS`,
 * synchronizing/non-synchronizing literals, `UID *`, `APPEND`, `COPY`/`MOVE`, and live `IDLE`.
 */
class ImapServerSession internal constructor(
    initialSocket: KNodeDuplex,
    private val server: ImapServer,
    private val options: ImapServerOptions,
    private val authProvider: MailAuthProvider,
    private val store: ImapMailboxStore,
    private val eventLoop: KNodeEventLoop
) {
    enum class State { NOT_AUTHENTICATED, AUTHENTICATED, SELECTED, LOGOUT }

    private val lock = KNodePlatformLock()
    private val loopDispatcher = object : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            eventLoop.enqueuePendingCallback { eventLoop.withCurrent { block.run() } }
        }
    }
    private val sessionScope = CoroutineScope(SupervisorJob() + loopDispatcher)

    private var socket: KNodeDuplex = initialSocket
    private val disposables = mutableListOf<KNodeDisposable>()
    private val wireReader = ImapTokenizer.WireReader(
        onSynchronizingLiteral = { _ ->
            sendLine("+ Ready for literal data")
        }
    )

    private var state: State = State.NOT_AUTHENTICATED
    private var tlsActiveFlag = options.security == MailSecurityMode.IMPLICIT_TLS
    private var authenticatedUser: String? = null
    private var selectedMailbox: String? = null
    private var selectedReadOnly: Boolean = false
    private var closedFlag = false

    private var activeIdleTag: String? = null
    private var idleSubscription: KNodeDisposable? = null
    private var pendingAuthMech: MailAuthMechanism? = null
    private var pendingAuthTag: String? = null

    private val commandQueue = ArrayDeque<ImapTokenizer.WireFrame>()
    private var processing = false

    val remoteAddress: String?
        get() = (socket as? KNodeNetSocket)?.remoteAddress

    val currentState: State
        get() = lock.withLock { state }

    val username: String?
        get() = lock.withLock { authenticatedUser }

    internal fun start() {
        attachSocket(socket)
        sendLine("* OK [CAPABILITY ${capabilityString()}] ${options.greeting}")
    }

    fun close(): KNodePromise<Unit> {
        val already = lock.withLock {
            if (closedFlag) true else {
                closedFlag = true
                state = State.LOGOUT
                false
            }
        }
        if (already) return KNodePromise.resolve(Unit, eventLoop)
        stopIdleSubscription()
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
            val frames = wireReader.feed(buf.toByteArray())
            for (frame in frames) {
                enqueueFrame(frame)
            }
        }
        val d2 = sock.onError { err ->
            server.emit("error", err)
            close()
        }
        val d3 = sock.onEnd { close() }
        val d4 = sock.onClose { close() }
        lock.withLock { disposables.addAll(listOf(d1, d2, d3, d4)) }
    }

    private fun detachSocket() {
        val copy = lock.withLock {
            val l = disposables.toList()
            disposables.clear()
            l
        }
        for (d in copy) d.dispose()
    }

    private fun enqueueFrame(frame: ImapTokenizer.WireFrame) {
        val start = lock.withLock {
            if (closedFlag) {
                false
            } else {
                commandQueue.addLast(frame)
                if (processing) false else {
                    processing = true
                    true
                }
            }
        }
        if (start) pumpFrames()
    }

    private fun pumpFrames() {
        val next = lock.withLock {
            if (closedFlag || commandQueue.isEmpty()) {
                processing = false
                null
            } else {
                commandQueue.removeFirst()
            }
        } ?: return

        KNodePromise.async(sessionScope, eventLoop) {
            handleFrame(next)
        }.catchError { err ->
            sendLine("* BAD Internal error: ${err.message}")
        }.finallyDo {
            pumpFrames()
        }
    }

    private suspend fun handleFrame(frame: ImapTokenizer.WireFrame) {
        val authMech = pendingAuthMech
        val authTag = pendingAuthTag
        if (authMech != null && authTag != null) {
            pendingAuthMech = null
            pendingAuthTag = null
            handleAuthPayload(authTag, authMech, frame.combinedText.trim())
            return
        }

        val idleTag = activeIdleTag
        if (idleTag != null) {
            if (frame.combinedText.trim().equals("DONE", ignoreCase = true)) {
                stopIdleSubscription()
                activeIdleTag = null
                sendLine("$idleTag OK IDLE terminated")
            }
            return
        }

        val tokens = ImapTokenizer.parseTokens(frame)
        if (tokens.size < 2) {
            sendLine("* BAD Syntax error")
            return
        }
        val tag = ImapTokenizer.tokenAsString(tokens[0]) ?: run {
            sendLine("* BAD Invalid tag")
            return
        }
        var cmdToken = ImapTokenizer.tokenAsString(tokens[1])?.uppercase() ?: ""
        var argStart = 2
        var isUid = false
        if (cmdToken == "UID" && tokens.size >= 3) {
            isUid = true
            cmdToken = ImapTokenizer.tokenAsString(tokens[2])?.uppercase() ?: ""
            argStart = 3
        }
        val args = tokens.subList(argStart, tokens.size)

        when (cmdToken) {
            "CAPABILITY" -> {
                sendLine("* CAPABILITY ${capabilityString()}")
                sendLine("$tag OK CAPABILITY completed")
            }
            "NOOP" -> sendLine("$tag OK NOOP completed")
            "LOGOUT" -> {
                sendLine("* BYE knode IMAP4rev1 server logging out")
                sendLine("$tag OK LOGOUT completed")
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
            "STARTTLS" -> handleStartTls(tag)
            "LOGIN" -> handleLogin(tag, args)
            "AUTHENTICATE" -> handleAuthenticate(tag, args)
            else -> {
                if (state == State.NOT_AUTHENTICATED) {
                    sendLine("$tag NO Authentication required")
                    return
                }
                val user = authenticatedUser!!
                when (cmdToken) {
                    "LIST" -> handleList(tag, user, args, subscribedOnly = false)
                    "LSUB" -> handleList(tag, user, args, subscribedOnly = true)
                    "SUBSCRIBE" -> {
                        val mb = ImapTokenizer.tokenAsString(args.getOrNull(0)).orEmpty()
                        store.subscribe(user, mb)
                        sendLine("$tag OK SUBSCRIBE completed")
                    }
                    "UNSUBSCRIBE" -> {
                        val mb = ImapTokenizer.tokenAsString(args.getOrNull(0)).orEmpty()
                        store.unsubscribe(user, mb)
                        sendLine("$tag OK UNSUBSCRIBE completed")
                    }
                    "CREATE" -> {
                        val mb = ImapTokenizer.tokenAsString(args.getOrNull(0)).orEmpty()
                        store.createMailbox(user, mb)
                        sendLine("$tag OK CREATE completed")
                    }
                    "DELETE" -> {
                        val mb = ImapTokenizer.tokenAsString(args.getOrNull(0)).orEmpty()
                        store.deleteMailbox(user, mb)
                        sendLine("$tag OK DELETE completed")
                    }
                    "RENAME" -> {
                        val oldMb = ImapTokenizer.tokenAsString(args.getOrNull(0)).orEmpty()
                        val newMb = ImapTokenizer.tokenAsString(args.getOrNull(1)).orEmpty()
                        store.renameMailbox(user, oldMb, newMb)
                        sendLine("$tag OK RENAME completed")
                    }
                    "STATUS" -> handleStatus(tag, user, args)
                    "SELECT" -> handleSelect(tag, user, args, readOnly = false)
                    "EXAMINE" -> handleSelect(tag, user, args, readOnly = true)
                    "APPEND" -> handleAppend(tag, user, args)
                    "CHECK" -> sendLine("$tag OK CHECK completed")
                    "CLOSE" -> handleCloseMailbox(tag, user)
                    "EXPUNGE" -> handleExpunge(tag, user)
                    "SEARCH" -> handleSearch(tag, user, args, isUid)
                    "FETCH" -> handleFetch(tag, user, args, isUid)
                    "STORE" -> handleStore(tag, user, args, isUid)
                    "COPY" -> handleCopyOrMove(tag, user, args, isUid, move = false)
                    "MOVE" -> handleCopyOrMove(tag, user, args, isUid, move = true)
                    "IDLE" -> handleIdle(tag, user)
                    else -> sendLine("$tag BAD Command '$cmdToken' not implemented")
                }
            }
        }
    }

    private suspend fun handleStartTls(tag: String) {
        if (tlsActiveFlag) {
            sendLine("$tag BAD TLS already active")
            return
        }
        if (options.security == MailSecurityMode.PLAIN) {
            sendLine("$tag BAD STARTTLS not supported")
            return
        }
        socket.pause()
        detachSocket()
        val leftover = wireReader.drainLeftoverBytes()
        wireReader.reset()
        sendLine("$tag OK Begin TLS negotiation now")
        socket.flush().await()
        val upgraded = KNodeTlsUpgrade.upgradeServer(
            socket = socket,
            initialBufferedBytes = leftover,
            tlsOptions = options.tlsOptions,
            eventLoop = eventLoop
        ).await()
        tlsActiveFlag = true
        attachSocket(upgraded)
    }

    private suspend fun handleLogin(tag: String, args: List<ImapTokenizer.Token>) {
        if (options.security == MailSecurityMode.STARTTLS_REQUIRED && !tlsActiveFlag) {
            sendLine("$tag NO [PRIVACYREQUIRED] STARTTLS required before LOGIN")
            return
        }
        val user = ImapTokenizer.tokenAsString(args.getOrNull(0))
        val pass = ImapTokenizer.tokenAsString(args.getOrNull(1))
        if (user == null || pass == null) {
            sendLine("$tag BAD LOGIN requires username and password")
            return
        }
        if (authProvider.authenticatePlain(user, pass)) {
            authenticatedUser = user
            state = State.AUTHENTICATED
            server.emit("login", this, user)
            sendLine("$tag OK [CAPABILITY ${capabilityString()}] LOGIN completed")
        } else {
            sendLine("$tag NO [AUTHENTICATIONFAILED] Invalid credentials")
        }
    }

    private suspend fun handleAuthenticate(tag: String, args: List<ImapTokenizer.Token>) {
        if (options.security == MailSecurityMode.STARTTLS_REQUIRED && !tlsActiveFlag) {
            sendLine("$tag NO [PRIVACYREQUIRED] STARTTLS required")
            return
        }
        val mechName = ImapTokenizer.tokenAsString(args.getOrNull(0)).orEmpty()
        val mech = MailAuthMechanism.fromSaslName(mechName)
        if (mech == null || mech !in options.allowedAuthMechanisms) {
            sendLine("$tag NO Unsupported authentication mechanism")
            return
        }
        val ir = ImapTokenizer.tokenAsString(args.getOrNull(1))
        if (ir != null) {
            handleAuthPayload(tag, mech, ir)
        } else {
            pendingAuthMech = mech
            pendingAuthTag = tag
            sendLine("+ ")
        }
    }

    private suspend fun handleAuthPayload(tag: String, mech: MailAuthMechanism, payload: String) {
        val okUser: String? = when (mech) {
            MailAuthMechanism.PLAIN -> {
                val (_, u, p) = MailAuthMechanism.decodePlain(payload)
                if (authProvider.authenticatePlain(u, p)) u else null
            }
            MailAuthMechanism.XOAUTH2 -> {
                val (u, tok) = MailAuthMechanism.decodeXOAuth2(payload)
                if (authProvider.authenticateOAuth2(u, tok)) u else null
            }
            else -> null
        }
        if (okUser != null) {
            authenticatedUser = okUser
            state = State.AUTHENTICATED
            server.emit("login", this, okUser)
            sendLine("$tag OK [CAPABILITY ${capabilityString()}] AUTHENTICATE completed")
        } else {
            sendLine("$tag NO [AUTHENTICATIONFAILED] Authentication failed")
        }
    }

    private suspend fun handleList(tag: String, user: String, args: List<ImapTokenizer.Token>, subscribedOnly: Boolean) {
        val ref = ImapTokenizer.tokenAsString(args.getOrNull(0)).orEmpty()
        val pattern = ImapTokenizer.tokenAsString(args.getOrNull(1)).orEmpty()
        val boxes = if (subscribedOnly) store.listSubscribed(user, ref, pattern) else store.listMailboxes(user, ref, pattern)
        val verb = if (subscribedOnly) "LSUB" else "LIST"
        for (box in boxes) {
            val attrs = box.attributes.joinToString(" ")
            sendLine("* $verb ($attrs) ${ImapTokenizer.quoteString(box.delimiter)} ${ImapTokenizer.quoteString(box.name)}")
        }
        sendLine("$tag OK $verb completed")
    }

    private suspend fun handleStatus(tag: String, user: String, args: List<ImapTokenizer.Token>) {
        val mb = ImapTokenizer.tokenAsString(args.getOrNull(0)).orEmpty()
        val info = store.status(user, mb)
        val items = (args.getOrNull(1) as? ImapTokenizer.ListToken)?.items
            ?.mapNotNull { ImapTokenizer.tokenAsString(it)?.uppercase() }
            ?: listOf("MESSAGES", "RECENT", "UIDNEXT", "UIDVALIDITY", "UNSEEN")
        val kv = mutableListOf<String>()
        for (it in items) {
            when (it) {
                "MESSAGES" -> { kv.add("MESSAGES"); kv.add(info.exists.toString()) }
                "RECENT" -> { kv.add("RECENT"); kv.add(info.recent.toString()) }
                "UIDNEXT" -> { kv.add("UIDNEXT"); kv.add(info.uidNext.toString()) }
                "UIDVALIDITY" -> { kv.add("UIDVALIDITY"); kv.add(info.uidValidity.toString()) }
                "UNSEEN" -> { kv.add("UNSEEN"); kv.add((info.unseen ?: 0).toString()) }
            }
        }
        sendLine("* STATUS ${ImapTokenizer.quoteString(info.name)} (${kv.joinToString(" ")})")
        sendLine("$tag OK STATUS completed")
    }

    private suspend fun handleSelect(tag: String, user: String, args: List<ImapTokenizer.Token>, readOnly: Boolean) {
        val mb = ImapTokenizer.tokenAsString(args.getOrNull(0)).orEmpty()
        val info = store.selectMailbox(user, mb, readOnly)
        selectedMailbox = info.name
        selectedReadOnly = readOnly
        state = State.SELECTED
        sendLine("* ${info.exists} EXISTS")
        sendLine("* ${info.recent} RECENT")
        info.unseen?.let { sendLine("* OK [UNSEEN $it] First unseen") }
        sendLine("* OK [UIDVALIDITY ${info.uidValidity}] UIDs valid")
        sendLine("* OK [UIDNEXT ${info.uidNext}] Predicted next UID")
        sendLine("* FLAGS (${info.flags.joinToString(" ")})")
        sendLine("* OK [PERMANENTFLAGS (${info.permanentFlags.joinToString(" ")})] Limited")
        val accessTag = if (readOnly) "READ-ONLY" else "READ-WRITE"
        sendLine("$tag OK [$accessTag] ${if (readOnly) "EXAMINE" else "SELECT"} completed")
    }

    private suspend fun handleAppend(tag: String, user: String, args: List<ImapTokenizer.Token>) {
        val mb = ImapTokenizer.tokenAsString(args.getOrNull(0)).orEmpty()
        var idx = 1
        var flags: Set<String> = emptySet()
        var internalDate: String? = null
        while (idx < args.size - 1) {
            val tok = args[idx]
            if (tok is ImapTokenizer.ListToken) {
                flags = tok.items.mapNotNull { ImapTokenizer.tokenAsString(it) }.toSet()
            } else if (tok is ImapTokenizer.QuotedToken) {
                internalDate = tok.value
            }
            idx++
        }
        val bodyBytes = ImapTokenizer.tokenAsBytes(args.lastOrNull()) ?: run {
            sendLine("$tag BAD APPEND missing message literal")
            return
        }
        val uid = store.appendMessage(user, mb, bodyBytes, flags, internalDate)
        val info = store.status(user, mb)
        sendLine("$tag OK [APPENDUID ${info.uidValidity} $uid] APPEND completed")
    }

    private suspend fun handleCloseMailbox(tag: String, user: String) {
        val mb = selectedMailbox
        if (mb != null && !selectedReadOnly) {
            store.expunge(user, mb)
        }
        selectedMailbox = null
        selectedReadOnly = false
        state = State.AUTHENTICATED
        sendLine("$tag OK CLOSE completed")
    }

    private suspend fun handleExpunge(tag: String, user: String) {
        val mb = selectedMailbox ?: run {
            sendLine("$tag BAD No mailbox selected")
            return
        }
        if (selectedReadOnly) {
            sendLine("$tag NO Mailbox is read-only")
            return
        }
        val expunged = store.expunge(user, mb)
        for (seq in expunged) {
            sendLine("* $seq EXPUNGE")
        }
        sendLine("$tag OK EXPUNGE completed")
    }

    private suspend fun handleSearch(tag: String, user: String, args: List<ImapTokenizer.Token>, isUid: Boolean) {
        val mb = selectedMailbox ?: run {
            sendLine("$tag BAD No mailbox selected")
            return
        }
        val msgs = store.getMessages(user, mb)
        val matches = mutableListOf<Long>()
        msgs.forEachIndexed { idx, msg ->
            val seq = idx + 1
            if (matchesSearch(seq, msg, args, msgs.maxOfOrNull { it.uid } ?: 0L)) {
                matches.add(if (isUid) msg.uid else seq.toLong())
            }
        }
        val line = if (matches.isEmpty()) "* SEARCH" else "* SEARCH ${matches.joinToString(" ")}"
        sendLine(line)
        sendLine("$tag OK SEARCH completed")
    }

    private suspend fun handleFetch(tag: String, user: String, args: List<ImapTokenizer.Token>, isUid: Boolean) {
        val mb = selectedMailbox ?: run {
            sendLine("$tag BAD No mailbox selected")
            return
        }
        val seqSpec = ImapTokenizer.tokenAsString(args.getOrNull(0)).orEmpty()
        val itemsTok = args.getOrNull(1)
        val requested = when (itemsTok) {
            is ImapTokenizer.ListToken -> itemsTok.items.mapNotNull { ImapTokenizer.tokenAsString(it)?.uppercase() }
            is ImapTokenizer.AtomToken -> when (itemsTok.value.uppercase()) {
                "ALL" -> listOf("FLAGS", "INTERNALDATE", "RFC822.SIZE", "ENVELOPE")
                "FAST" -> listOf("FLAGS", "INTERNALDATE", "RFC822.SIZE")
                "FULL" -> listOf("FLAGS", "INTERNALDATE", "RFC822.SIZE", "ENVELOPE", "BODY")
                else -> listOf(itemsTok.value.uppercase())
            }
            else -> listOf("FLAGS")
        }

        val msgs = store.getMessages(user, mb)
        val targets = selectMessages(msgs, seqSpec, isUid)
        for ((seq, msg) in targets) {
            sendFetchResponse(seq, msg, requested, forceUid = isUid)
        }
        sendLine("$tag OK FETCH completed")
    }

    private suspend fun handleStore(tag: String, user: String, args: List<ImapTokenizer.Token>, isUid: Boolean) {
        val mb = selectedMailbox ?: run {
            sendLine("$tag BAD No mailbox selected")
            return
        }
        if (selectedReadOnly) {
            sendLine("$tag NO Mailbox is read-only")
            return
        }
        val seqSpec = ImapTokenizer.tokenAsString(args.getOrNull(0)).orEmpty()
        val mode = ImapTokenizer.tokenAsString(args.getOrNull(1)).orEmpty().uppercase()
        val flagTok = args.getOrNull(2)
        val flags = when (flagTok) {
            is ImapTokenizer.ListToken -> flagTok.items.mapNotNull { ImapTokenizer.tokenAsString(it) }.toSet()
            else -> args.drop(2).mapNotNull { ImapTokenizer.tokenAsString(it) }.toSet()
        }
        val msgs = store.getMessages(user, mb)
        val targets = selectMessages(msgs, seqSpec, isUid)
        val uids = targets.map { it.second.uid }
        val updated = store.storeFlags(user, mb, uids, mode, flags)
        if (!mode.endsWith(".SILENT")) {
            val byUid = updated.associateBy { it.uid }
            for ((seq, orig) in targets) {
                val u = byUid[orig.uid] ?: continue
                val uidPart = if (isUid) "UID ${u.uid} " else ""
                sendLine("* $seq FETCH (${uidPart}FLAGS (${u.flags.joinToString(" ")}))")
            }
        }
        sendLine("$tag OK STORE completed")
    }

    private suspend fun handleCopyOrMove(
        tag: String,
        user: String,
        args: List<ImapTokenizer.Token>,
        isUid: Boolean,
        move: Boolean
    ) {
        val mb = selectedMailbox ?: run {
            sendLine("$tag BAD No mailbox selected")
            return
        }
        val seqSpec = ImapTokenizer.tokenAsString(args.getOrNull(0)).orEmpty()
        val dest = ImapTokenizer.tokenAsString(args.getOrNull(1)).orEmpty()
        val msgs = store.getMessages(user, mb)
        val uids = selectMessages(msgs, seqSpec, isUid).map { it.second.uid }
        val pairs = if (move) store.moveMessages(user, mb, dest, uids) else store.copyMessages(user, mb, dest, uids)
        val destInfo = store.status(user, dest)
        val verb = if (move) "MOVE" else "COPY"
        if (pairs.isNotEmpty()) {
            val srcSet = pairs.joinToString(",") { it.first.toString() }
            val dstSet = pairs.joinToString(",") { it.second.toString() }
            sendLine("$tag OK [COPYUID ${destInfo.uidValidity} $srcSet $dstSet] $verb completed")
        } else {
            sendLine("$tag OK $verb completed")
        }
    }

    private fun handleIdle(tag: String, user: String) {
        val mb = selectedMailbox ?: run {
            sendLine("$tag BAD Select a mailbox before IDLE")
            return
        }
        activeIdleTag = tag
        stopIdleSubscription()
        idleSubscription = store.subscribeNotifications(user, mb) { ev ->
            if (activeIdleTag != null) {
                if (ev.expungedSequence != null) {
                    sendLine("* ${ev.expungedSequence} EXPUNGE")
                } else {
                    sendLine("* ${ev.exists} EXISTS")
                }
            }
        }
        sendLine("+ idling")
    }

    private fun stopIdleSubscription() {
        idleSubscription?.dispose()
        idleSubscription = null
    }

    private fun selectMessages(
        msgs: List<ImapMailboxStore.StoredMessage>,
        seqSpec: String,
        isUid: Boolean
    ): List<Pair<Int, ImapMailboxStore.StoredMessage>> {
        if (msgs.isEmpty()) return emptyList()
        return if (isUid) {
            val maxUid = msgs.maxOf { it.uid }
            msgs.mapIndexedNotNull { idx, m ->
                if (ImapTokenizer.matchesUidSet(m.uid, seqSpec, maxUid)) (idx + 1) to m else null
            }
        } else {
            val seqs = ImapTokenizer.parseSequenceSet(seqSpec, msgs.size)
            seqs.map { seq -> seq to msgs[seq - 1] }
        }
    }

    private fun sendFetchResponse(
        seq: Int,
        msg: ImapMailboxStore.StoredMessage,
        requested: List<String>,
        forceUid: Boolean
    ) {
        val parts = mutableListOf<ByteArray>()
        fun addText(s: String) { parts.add(s.encodeToByteArray()) }

        addText("* $seq FETCH (")
        var first = true
        fun sep() {
            if (!first) addText(" ")
            first = false
        }

        val items = requested.toMutableList()
        if (forceUid && "UID" !in items) items.add(0, "UID")

        for (item in items) {
            when {
                item == "UID" -> {
                    sep()
                    addText("UID ${msg.uid}")
                }
                item == "FLAGS" -> {
                    sep()
                    addText("FLAGS (${msg.flags.joinToString(" ")})")
                }
                item == "INTERNALDATE" -> {
                    sep()
                    addText("INTERNALDATE ${ImapTokenizer.quoteString(msg.internalDate)}")
                }
                item == "RFC822.SIZE" -> {
                    sep()
                    addText("RFC822.SIZE ${msg.rawBytes.size}")
                }
                item == "RFC822" || item == "BODY[]" || item == "BODY.PEEK[]" -> {
                    sep()
                    val label = if (item == "RFC822") "RFC822" else "BODY[]"
                    addText("$label {${msg.rawBytes.size}}\r\n")
                    parts.add(msg.rawBytes)
                }
                item == "RFC822.HEADER" || item == "BODY[HEADER]" || item == "BODY.PEEK[HEADER]" -> {
                    sep()
                    val hdr = extractHeaderBytes(msg.rawBytes)
                    val label = if (item == "RFC822.HEADER") "RFC822.HEADER" else "BODY[HEADER]"
                    addText("$label {${hdr.size}}\r\n")
                    parts.add(hdr)
                }
                item == "RFC822.TEXT" || item == "BODY[TEXT]" || item == "BODY.PEEK[TEXT]" -> {
                    sep()
                    val body = extractBodyBytes(msg.rawBytes)
                    val label = if (item == "RFC822.TEXT") "RFC822.TEXT" else "BODY[TEXT]"
                    addText("$label {${body.size}}\r\n")
                    parts.add(body)
                }
                item == "ENVELOPE" -> {
                    sep()
                    val parsed = MimeParser.parse(msg.rawBytes)
                    val subj = ImapTokenizer.quoteString(parsed.subject)
                    addText("ENVELOPE (${ImapTokenizer.quoteString(parsed.date.orEmpty())} $subj NIL NIL NIL NIL NIL NIL NIL ${ImapTokenizer.quoteString(parsed.messageId.orEmpty())})")
                }
                item == "BODYSTRUCTURE" || item == "BODY" -> {
                    sep()
                    addText("$item (\"TEXT\" \"PLAIN\" (\"CHARSET\" \"UTF-8\") NIL NIL \"7BIT\" ${msg.rawBytes.size} 1)")
                }
            }
        }
        addText(")\r\n")

        val total = parts.sumOf { it.size }
        val out = ByteArray(total)
        var pos = 0
        for (p in parts) {
            p.copyInto(out, pos)
            pos += p.size
        }
        if (!lock.withLock { closedFlag }) {
            socket.write(KNodeBuffer.wrap(out))
        }
    }

    private fun extractHeaderBytes(raw: ByteArray): ByteArray {
        val text = raw.decodeToString()
        val idx = text.indexOf("\r\n\r\n")
        return if (idx >= 0) text.substring(0, idx + 2).encodeToByteArray() else raw
    }

    private fun extractBodyBytes(raw: ByteArray): ByteArray {
        val text = raw.decodeToString()
        val idx = text.indexOf("\r\n\r\n")
        return if (idx >= 0) text.substring(idx + 4).encodeToByteArray() else ByteArray(0)
    }

    private fun matchesSearch(
        seq: Int,
        msg: ImapMailboxStore.StoredMessage,
        tokens: List<ImapTokenizer.Token>,
        maxUid: Long
    ): Boolean {
        val parsed by lazy { MimeParser.parse(msg.rawBytes) }
        val rawText by lazy { msg.rawBytes.decodeToString() }
        var i = 0

        fun evalNext(): Boolean {
            if (i >= tokens.size) return true
            val tok = tokens[i++]
            if (tok is ImapTokenizer.ListToken) {
                var subOk = true
                var j = 0
                val sub = tok.items
                while (j < sub.size) {
                    val key = ImapTokenizer.tokenAsString(sub[j++])?.uppercase() ?: continue
                    if (key == "SUBJECT" && j < sub.size) {
                        val needle = ImapTokenizer.tokenAsString(sub[j++]).orEmpty()
                        if (!parsed.subject.contains(needle, ignoreCase = true)) subOk = false
                    }
                }
                return subOk
            }
            val key = ImapTokenizer.tokenAsString(tok)?.uppercase() ?: return true
            return when (key) {
                "ALL" -> true
                "UNSEEN" -> "\\Seen" !in msg.flags
                "SEEN" -> "\\Seen" in msg.flags
                "FLAGGED" -> "\\Flagged" in msg.flags
                "UNFLAGGED" -> "\\Flagged" !in msg.flags
                "DELETED" -> "\\Deleted" in msg.flags
                "UNDELETED" -> "\\Deleted" !in msg.flags
                "DRAFT" -> "\\Draft" in msg.flags
                "RECENT" -> "\\Recent" in msg.flags
                "NEW" -> "\\Recent" in msg.flags && "\\Seen" !in msg.flags
                "OLD" -> "\\Recent" !in msg.flags
                "FROM" -> {
                    val needle = ImapTokenizer.tokenAsString(tokens.getOrNull(i++)).orEmpty()
                    (parsed.from?.toString().orEmpty()).contains(needle, ignoreCase = true)
                }
                "TO" -> {
                    val needle = ImapTokenizer.tokenAsString(tokens.getOrNull(i++)).orEmpty()
                    parsed.to.any { it.toString().contains(needle, ignoreCase = true) }
                }
                "CC" -> {
                    val needle = ImapTokenizer.tokenAsString(tokens.getOrNull(i++)).orEmpty()
                    parsed.cc.any { it.toString().contains(needle, ignoreCase = true) }
                }
                "SUBJECT" -> {
                    val needle = ImapTokenizer.tokenAsString(tokens.getOrNull(i++)).orEmpty()
                    parsed.subject.contains(needle, ignoreCase = true)
                }
                "BODY", "TEXT" -> {
                    val needle = ImapTokenizer.tokenAsString(tokens.getOrNull(i++)).orEmpty()
                    rawText.contains(needle, ignoreCase = true)
                }
                "HEADER" -> {
                    val field = ImapTokenizer.tokenAsString(tokens.getOrNull(i++)).orEmpty()
                    val value = ImapTokenizer.tokenAsString(tokens.getOrNull(i++)).orEmpty()
                    parsed.headers.getAll(field).any { it.contains(value, ignoreCase = true) }
                }
                "LARGER" -> {
                    val sz = ImapTokenizer.tokenAsString(tokens.getOrNull(i++))?.toLongOrNull() ?: 0L
                    msg.rawBytes.size.toLong() > sz
                }
                "SMALLER" -> {
                    val sz = ImapTokenizer.tokenAsString(tokens.getOrNull(i++))?.toLongOrNull() ?: Long.MAX_VALUE
                    msg.rawBytes.size.toLong() < sz
                }
                "UID" -> {
                    val spec = ImapTokenizer.tokenAsString(tokens.getOrNull(i++)).orEmpty()
                    ImapTokenizer.matchesUidSet(msg.uid, spec, maxUid)
                }
                "NOT" -> !evalNext()
                "OR" -> {
                    val left = evalNext()
                    val right = evalNext()
                    left || right
                }
                else -> {
                    if (key[0].isDigit() || key.contains(':') || key.contains(',')) {
                        seq in ImapTokenizer.parseSequenceSet(key, seq + 1000)
                    } else {
                        true
                    }
                }
            }
        }

        while (i < tokens.size) {
            if (!evalNext()) return false
        }
        return true
    }

    private fun capabilityString(): String {
        val caps = mutableListOf("IMAP4rev1", "UIDPLUS", "IDLE", "MOVE", "LITERAL+", "SASL-IR")
        if (!tlsActiveFlag && options.security != MailSecurityMode.PLAIN) {
            caps.add("STARTTLS")
        }
        for (m in options.allowedAuthMechanisms) {
            caps.add("AUTH=${m.saslName}")
        }
        return caps.joinToString(" ")
    }

    private fun sendLine(line: String) {
        if (lock.withLock { closedFlag }) return
        socket.write(KNodeBuffer.from("$line\r\n", KNodeBufferEncoding.UTF8))
    }
}
