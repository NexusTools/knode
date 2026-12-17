package com.nexustools.knode.ftp.client

import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.ftp.common.FtpAddressCodec
import com.nexustools.knode.ftp.common.FtpCommand
import com.nexustools.knode.ftp.common.FtpControlCodec
import com.nexustools.knode.ftp.common.FtpDataChannelMode
import com.nexustools.knode.ftp.common.FtpException
import com.nexustools.knode.ftp.common.FtpFileEntry
import com.nexustools.knode.ftp.common.FtpFileType
import com.nexustools.knode.ftp.common.FtpListParser
import com.nexustools.knode.ftp.common.FtpProtectionLevel
import com.nexustools.knode.ftp.common.FtpReply
import com.nexustools.knode.ftp.common.FtpTransferMode
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.modules.net.KNodeNet
import com.nexustools.knode.modules.stream.Readable
import com.nexustools.knode.modules.stream.Writable
import com.nexustools.knode.promise.KNodePromise
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.CoroutineContext

private class LoopbackFtpMiniServer(
    private val loop: KNodeEventLoop,
    var rejectGreeting: Boolean = false,
    var directUser230: Boolean = false,
    var requireAcct: Boolean = false,
    var failEpsv: Boolean = false,
    var advertiseZeroPasvHost: Boolean = false,
    var failNextRetr: Boolean = false,
    var failNextStor: Boolean = false,
    var invalidSizeReply: Boolean = false,
    var invalidMdtmReply: Boolean = false,
    var dropOnNoop: Boolean = false,
    var stallOnCommand: String? = null
) {
    val files = linkedMapOf<String, ByteArray>()
    val dirs = linkedSetOf("/")
    val observedCommands = mutableListOf<FtpCommand>()
    private var server: KNodeNetServer? = null
    private val activeSockets = mutableListOf<KNodeDuplex>()

    suspend fun start(): Int {
        val listening = CompletableDeferred<Int>()
        val srv = KNodeNet.createServer { sock ->
            activeSockets.add(sock)
            attachSession(sock)
        }
        server = srv
        srv.onListening {
            listening.complete(srv.address()?.port ?: 0)
        }
        srv.onError { err ->
            if (!listening.isCompleted) listening.completeExceptionally(err)
        }
        srv.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1"))
        return withTimeout(5_000L) { listening.await() }
    }

    suspend fun stop() {
        for (s in activeSockets) {
            (s as? KNodeNetSocket)?.destroy() ?: s.dispose()
        }
        activeSockets.clear()
        server?.close()?.await()
        server = null
    }

    private fun attachSession(sock: KNodeDuplex) {
        val codec = FtpControlCodec()
        val loopDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                loop.enqueuePendingCallback {
                    loop.withCurrent { block.run() }
                }
            }
        }
        val sessionScope = CoroutineScope(SupervisorJob() + loopDispatcher)
        var cwd = "/"
        var pendingUser: String? = null
        var renameFrom: String? = null
        var restOffset = 0L
        var pasvServer: KNodeNetServer? = null
        var pasvConnDeferred: CompletableDeferred<KNodeDuplex>? = null
        var activeEndpoint: FtpAddressCodec.Endpoint? = null

        fun send(reply: FtpReply) {
            sock.write(KNodeBuffer.wrap(FtpControlCodec.encodeReply(reply)))
        }

        fun resolvePath(arg: String?): String {
            val raw = arg?.trim().orEmpty()
            if (raw.isEmpty() || raw == ".") return cwd
            val combined = if (raw.startsWith("/")) raw else if (cwd == "/") "/$raw" else "$cwd/$raw"
            val stack = ArrayDeque<String>()
            for (seg in combined.split('/')) {
                when (seg) {
                    "", "." -> Unit
                    ".." -> if (stack.isNotEmpty()) stack.removeLast()
                    else -> stack.addLast(seg)
                }
            }
            return if (stack.isEmpty()) "/" else "/" + stack.joinToString("/")
        }

        suspend fun openDataSocket(): KNodeDuplex {
            val pasvDef = pasvConnDeferred
            if (pasvDef != null) {
                pasvConnDeferred = null
                return withTimeout(5_000L) { pasvDef.await() }
            }
            val ep = activeEndpoint ?: throw IllegalStateException("No PASV/PORT configured")
            activeEndpoint = null
            val connected = CompletableDeferred<KNodeDuplex>()
            val c = KNodeNet.connect(KNodeNetConnectOptions(port = ep.port, host = ep.host, noDelay = true))
            c.onConnect { connected.complete(c) }
            c.onError { err -> if (!connected.isCompleted) connected.completeExceptionally(err) }
            return withTimeout(5_000L) { connected.await() }
        }

        val queue = ArrayDeque<FtpCommand>()
        var pumping = false

        fun pump() {
            if (pumping || queue.isEmpty()) return
            pumping = true
            val cmd = queue.removeFirst()
            KNodePromise.async(sessionScope, loop) {
                observedCommands.add(cmd)
                if (stallOnCommand != null && cmd.canonicalVerb == stallOnCommand) {
                    return@async
                }
                when (cmd.canonicalVerb) {
                    FtpCommand.USER -> {
                        pendingUser = cmd.argument
                        when {
                            cmd.argument == "baduser" -> send(FtpReply.single(530, "Unknown user"))
                            directUser230 -> send(FtpReply.single(230, "User logged in directly"))
                            else -> send(FtpReply.single(331, "Password required"))
                        }
                    }
                    FtpCommand.PASS -> {
                        if (pendingUser == "alice" && cmd.argument == "secret") {
                            if (requireAcct) {
                                send(FtpReply.single(332, "Need account"))
                            } else {
                                send(FtpReply.single(230, "Logged in"))
                            }
                        } else {
                            send(FtpReply.single(530, "Login incorrect"))
                        }
                    }
                    FtpCommand.ACCT -> {
                        if (cmd.argument == "acct-1") {
                            send(FtpReply.single(230, "Account accepted"))
                        } else {
                            send(FtpReply.single(530, "Bad account"))
                        }
                    }
                    FtpCommand.FEAT -> send(FtpReply(211, listOf("Features:", " UTF8", " SIZE", " MDTM", " MLSD", " REST STREAM", "End")))
                    FtpCommand.OPTS -> send(FtpReply.single(200, "Options accepted"))
                    FtpCommand.TYPE -> send(FtpReply.single(200, "Type set to ${cmd.argument}"))
                    FtpCommand.PWD -> send(FtpReply.single(257, "\"$cwd\" is current directory"))
                    FtpCommand.CWD -> {
                        val next = resolvePath(cmd.argument)
                        if (dirs.contains(next)) {
                            cwd = next
                            send(FtpReply.single(250, "CWD OK"))
                        } else {
                            send(FtpReply.single(550, "No such directory"))
                        }
                    }
                    FtpCommand.CDUP -> {
                        cwd = resolvePath("..")
                        send(FtpReply.single(250, "CDUP OK"))
                    }
                    FtpCommand.MKD -> {
                        val target = resolvePath(cmd.argument)
                        dirs.add(target)
                        send(FtpReply.single(257, "\"$target\" created"))
                    }
                    FtpCommand.RMD -> {
                        val target = resolvePath(cmd.argument)
                        if (dirs.remove(target)) {
                            send(FtpReply.single(250, "Removed"))
                        } else {
                            send(FtpReply.single(550, "Not found"))
                        }
                    }
                    FtpCommand.DELE -> {
                        val target = resolvePath(cmd.argument)
                        if (files.remove(target) != null) {
                            send(FtpReply.single(250, "Deleted"))
                        } else {
                            send(FtpReply.single(550, "Not found"))
                        }
                    }
                    FtpCommand.RNFR -> {
                        val target = resolvePath(cmd.argument)
                        if (files.containsKey(target)) {
                            renameFrom = target
                            send(FtpReply.single(350, "Ready for RNTO"))
                        } else {
                            send(FtpReply.single(550, "Source missing"))
                        }
                    }
                    FtpCommand.RNTO -> {
                        val from = renameFrom
                        renameFrom = null
                        val to = resolvePath(cmd.argument)
                        if (from != null && files.containsKey(from)) {
                            files[to] = files.remove(from)!!
                            send(FtpReply.single(250, "Renamed"))
                        } else {
                            send(FtpReply.single(503, "Bad sequence"))
                        }
                    }
                    FtpCommand.SIZE -> {
                        if (invalidSizeReply) {
                            send(FtpReply.single(213, "not-a-number"))
                        } else {
                            val data = files[resolvePath(cmd.argument)]
                            if (data != null) send(FtpReply.single(213, data.size.toString()))
                            else send(FtpReply.single(550, "Missing"))
                        }
                    }
                    FtpCommand.MDTM -> {
                        if (invalidMdtmReply) {
                            send(FtpReply.single(213, "bad-stamp"))
                        } else {
                            val target = resolvePath(cmd.argument)
                            if (files.containsKey(target)) send(FtpReply.single(213, "20250501123000"))
                            else send(FtpReply.single(550, "Missing"))
                        }
                    }
                    FtpCommand.REST -> {
                        restOffset = cmd.argument?.toLongOrNull() ?: 0L
                        send(FtpReply.single(350, "Restarting at $restOffset"))
                    }
                    FtpCommand.EPSV -> {
                        if (failEpsv) {
                            send(FtpReply.single(502, "EPSV disabled"))
                        } else {
                            pasvServer?.close()
                            val connDef = CompletableDeferred<KNodeDuplex>()
                            pasvConnDeferred = connDef
                            val ps = KNodeNet.createServer { incoming ->
                                incoming.onError {}
                                if (!connDef.isCompleted) connDef.complete(incoming) else incoming.dispose()
                            }
                            pasvServer = ps
                            val bound = CompletableDeferred<Int>()
                            ps.onListening { bound.complete(ps.address()?.port ?: 0) }
                            ps.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1"))
                            val p = withTimeout(5_000L) { bound.await() }
                            send(FtpAddressCodec.formatEpsvReply(p))
                        }
                    }
                    FtpCommand.PASV -> {
                        pasvServer?.close()
                        val connDef = CompletableDeferred<KNodeDuplex>()
                        pasvConnDeferred = connDef
                        val ps = KNodeNet.createServer { incoming ->
                            if (!connDef.isCompleted) connDef.complete(incoming) else incoming.dispose()
                        }
                        pasvServer = ps
                        val bound = CompletableDeferred<Int>()
                        ps.onListening { bound.complete(ps.address()?.port ?: 0) }
                        ps.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1"))
                        val p = withTimeout(5_000L) { bound.await() }
                        val advHost = if (advertiseZeroPasvHost) "0.0.0.0" else "127.0.0.1"
                        send(FtpAddressCodec.formatPasvReply(advHost, p))
                    }
                    FtpCommand.PORT -> {
                        activeEndpoint = FtpAddressCodec.decodePort(cmd.argument ?: "")
                        send(FtpReply.single(200, "PORT ok"))
                    }
                    FtpCommand.EPRT -> {
                        activeEndpoint = FtpAddressCodec.decodeEprt(cmd.argument ?: "")
                        send(FtpReply.single(200, "EPRT ok"))
                    }
                    FtpCommand.MLST -> {
                        val target = resolvePath(cmd.argument)
                        val bytes = files[target]
                        if (bytes != null) {
                            val line = " " + FtpListParser.formatMlsxLine(
                                FtpFileEntry(target, FtpFileType.FILE, bytes.size.toLong(), modifiedAtRaw = "20250501123000")
                            )
                            send(FtpReply(250, listOf("Listing $target", line, "End")))
                        } else {
                            send(FtpReply.single(550, "Not found"))
                        }
                    }
                    FtpCommand.LIST, FtpCommand.NLST, FtpCommand.MLSD -> {
                        val dirPath = resolvePath(cmd.argument)
                        val entries = files.entries
                            .filter { (k, _) ->
                                val parent = k.substringBeforeLast('/', "").ifEmpty { "/" }
                                parent == dirPath
                            }
                            .map { (k, v) ->
                                FtpFileEntry(
                                    name = k.substringAfterLast('/'),
                                    type = FtpFileType.FILE,
                                    size = v.size.toLong(),
                                    modifiedAtRaw = "20250501123000"
                                )
                            }
                        val ds = openDataSocket()
                        send(FtpReply.single(150, "Opening listing"))
                        val text = entries.joinToString("\r\n") { entry ->
                            when (cmd.canonicalVerb) {
                                FtpCommand.NLST -> entry.name
                                FtpCommand.MLSD -> FtpListParser.formatMlsxLine(entry)
                                else -> FtpListParser.formatUnixLine(entry)
                            }
                        } + if (entries.isNotEmpty()) "\r\n" else ""
                        if (text.isNotEmpty()) ds.write(KNodeBuffer.from(text))
                        ds.end().await()
                        ds.dispose()
                        pasvServer?.close()
                        send(FtpReply.single(226, "Listing complete"))
                    }
                    FtpCommand.RETR -> {
                        if (failNextRetr) {
                            failNextRetr = false
                            pasvServer?.close()
                            send(FtpReply.single(550, "Simulated RETR error"))
                        } else {
                            val target = resolvePath(cmd.argument)
                            val data = files[target]
                            if (data == null) {
                                send(FtpReply.single(550, "File missing"))
                            } else {
                                val off = restOffset.toInt().coerceIn(0, data.size)
                                restOffset = 0L
                                val ds = openDataSocket()
                                send(FtpReply.single(150, "Sending $target"))
                                if (off < data.size) {
                                    ds.write(KNodeBuffer.wrap(data.copyOfRange(off, data.size)))
                                }
                                ds.end().await()
                                ds.dispose()
                                pasvServer?.close()
                                send(FtpReply.single(226, "Transfer complete"))
                            }
                        }
                    }
                    FtpCommand.STOR, FtpCommand.APPE -> {
                        if (failNextStor) {
                            failNextStor = false
                            pasvServer?.close()
                            send(FtpReply.single(452, "Simulated STOR error"))
                        } else {
                            val target = resolvePath(cmd.argument)
                            val isAppe = cmd.canonicalVerb == FtpCommand.APPE
                            val off = if (isAppe) 0 else restOffset.toInt().coerceAtLeast(0)
                            restOffset = 0L
                            val ds = openDataSocket()
                            send(FtpReply.single(150, "Ready to receive $target"))
                            val received = ds.readAll().await().toByteArray()
                            ds.dispose()
                            pasvServer?.close()
                            val prev = files[target]
                            files[target] = when {
                                isAppe && prev != null -> prev + received
                                off > 0 && prev != null -> {
                                    val out = ByteArray(maxOf(prev.size, off + received.size))
                                    prev.copyInto(out, 0, 0, minOf(off, prev.size))
                                    received.copyInto(out, off)
                                    out
                                }
                                else -> received
                            }
                            send(FtpReply.single(226, "Stored"))
                        }
                    }
                    FtpCommand.NOOP -> {
                        if (dropOnNoop) {
                            (sock as? KNodeNetSocket)?.destroy() ?: sock.dispose()
                            return@async
                        }
                        send(FtpReply.single(200, "NOOP OK"))
                    }
                    FtpCommand.QUIT -> {
                        send(FtpReply.single(221, "Bye"))
                        sock.end().await()
                        sock.dispose()
                    }
                    else -> send(FtpReply.single(502, "Unknown ${cmd.canonicalVerb}"))
                }
            }.finallyDo {
                pumping = false
                pump()
            }.catchError { Unit }
        }

        sock.onData { buf ->
            codec.feed(buf)
            for (cmd in codec.drainCommands()) {
                if (cmd.canonicalVerb == FtpCommand.ABOR) {
                    pasvServer?.close()
                    send(FtpReply.single(426, "Aborted"))
                    send(FtpReply.single(226, "ABOR ok"))
                } else {
                    queue.addLast(cmd)
                    pump()
                }
            }
        }
        sock.onError { }
        sock.onClose {
            pasvServer?.close()
            sessionScope.cancel()
        }

        if (rejectGreeting) {
            send(FtpReply.single(421, "Service busy"))
            sock.end().catchError { Unit }
        } else {
            send(FtpReply.single(220, "MiniLoopback FTP ready"))
        }
    }
}

@JestSuite
val ftpClientTestSuite: JestSuiteNode = jestSuite("FtpClient") {
    beforeEach {
        ensureFtpClientTestRuntime()
    }
    describe("FtpClientOptions, FtpTransferProgress, and FtpDataChannelClient") {
        it("constructs default options and progress snapshots accurately") {
            val opts = FtpClientOptions()
            expect(opts.host).toBe("127.0.0.1")
            expect(opts.port).toBe(21)
            expect(opts.dataChannelMode).toBe(FtpDataChannelMode.EXTENDED_PASSIVE)
            expect(opts.transferMode).toBe(FtpTransferMode.BINARY)

            val snap = FtpTransferProgress(
                bytesTransferred = 2048L,
                totalBytes = 4096L,
                bytesPerSecond = 1024.0,
                resumedOffset = 512L
            )
            expect(snap.bytesTransferred).toBe(2048L)
            expect(snap.totalBytes).toBe(4096L)
            expect(snap.bytesPerSecond).toBe(1024.0)
            expect(snap.resumedOffset).toBe(512L)
        }

        it("falls back from EPSV to PASV, honors strictPassiveHost, and rejects failed negotiation") {
            val loop = KNodeEventLoop.current()
            val server = LoopbackFtpMiniServer(loop, failEpsv = true, advertiseZeroPasvHost = true)
            val port = server.start()
            try {
                val client = FtpClient(
                    FtpClientOptions(
                        host = "127.0.0.1",
                        port = port,
                        username = "alice",
                        password = "secret",
                        dataChannelMode = FtpDataChannelMode.EXTENDED_PASSIVE,
                        strictPassiveHost = true
                    ),
                    eventLoop = loop
                )
                client.connectAwait()
                client.uploadBytesAwait("/fallback.txt", KNodeBuffer.from("pasv-fallback"))
                expect(server.observedCommands.any { it.canonicalVerb == FtpCommand.EPSV }).toBe(true)
                expect(server.observedCommands.any { it.canonicalVerb == FtpCommand.PASV }).toBe(true)
                expect(client.downloadBytesAwait("/fallback.txt").toString(KNodeBufferEncoding.UTF8)).toBe("pasv-fallback")
                client.quitAwait()
            } finally {
                server.stop()
            }

            // Direct FtpDataChannelClient failure and cancel verification
            val dc = FtpDataChannelClient(FtpClientOptions(dataChannelMode = FtpDataChannelMode.PASSIVE), loop)
            expect.suspending {
                dc.openPassive("127.0.0.1", "127.0.0.1", FtpProtectionLevel.CLEAR) { _, _ ->
                    KNodePromise.resolve(FtpReply.single(500, "No PASV"), loop)
                }.await()
            }.rejects.toThrow(FtpException::class)

            val activeDc = FtpDataChannelClient(FtpClientOptions(dataChannelMode = FtpDataChannelMode.ACTIVE), loop)
            expect.suspending {
                activeDc.openActive("127.0.0.1", FtpProtectionLevel.CLEAR) { _, _ ->
                    KNodePromise.resolve(FtpReply.single(500, "PORT denied"), loop)
                }.await()
            }.rejects.toThrow(FtpException::class)

            val preparedActive = activeDc.openActive("127.0.0.1", FtpProtectionLevel.CLEAR) { _, _ ->
                KNodePromise.resolve(FtpReply.single(200, "PORT ok"), loop)
            }.await()
            preparedActive.cancel()
            expect.suspending { preparedActive.awaitSocket().await() }.rejects.toThrow(FtpException::class)
        }
    }

    describe("FtpClient full protocol commands, streaming, active/passive modes, and error recovery") {
        it("supports USER/PASS/ACCT, FEAT/OPTS, LIST/NLST/MLSD/MLST, streaming upload/download, REST, RNFR/RNTO, mkdir/rmdir/delete, and cwd/pwd") {
            val loop = KNodeEventLoop.current()
            val server = LoopbackFtpMiniServer(loop, requireAcct = true)
            val port = server.start()
            try {
                val client = FtpClient(
                    FtpClientOptions(
                        host = "127.0.0.1",
                        port = port,
                        username = "alice",
                        password = "secret",
                        dataChannelMode = FtpDataChannelMode.EXTENDED_PASSIVE
                    ),
                    eventLoop = loop
                )

                val commandsSeen = mutableListOf<String>()
                val repliesSeen = mutableListOf<Int>()
                val progressDone = CompletableDeferred<FtpTransferProgress>()
                client.on("command") { args ->
                    commandsSeen.add((args[0] as FtpCommand).canonicalVerb)
                }
                client.on("reply") { args ->
                    repliesSeen.add((args[0] as FtpReply).code)
                }
                client.on("progress") { args ->
                    if (!progressDone.isCompleted) {
                        progressDone.complete(args[0] as FtpTransferProgress)
                    }
                }

                // Connect without auto-login? connectAwait runs USER/PASS without account; let's verify direct loginAwait with account
                // First test connect with requireAcct = false, or connect plain TCP by turning requireAcct on after?
                // Actually FtpClient.connect calls login(username, password) without account, so let's set requireAcct=false for connect, then test loginAwait(account="acct-1")!
                server.requireAcct = false
                val greeting = client.connectAwait()
                expect(greeting.code).toBe(220)
                expect(client.isConnected).toBe(true)
                expect(client.isTlsActive).toBe(false)
                expect(client.isDataProtected).toBe(false)
                expect(client.protectionLevel).toBe(FtpProtectionLevel.CLEAR)
                expect(client.features).toContain("UTF8")
                expect(client.features).toContain("MLSD")

                server.requireAcct = true
                val acctReply = client.loginAwait("alice", "secret", account = "acct-1")
                expect(acctReply.code).toBe(230)

                client.setTransferModeAwait(FtpTransferMode.ASCII)
                client.setTransferModeAwait(FtpTransferMode.BINARY)

                expect(client.pwdAwait()).toBe("/")
                expect(client.mkdirAwait("/work")).toBe("/work")
                expect(client.cdAwait("/work")).toBe("/work")
                expect(client.pwdAwait()).toBe("/work")

                // Streaming upload via uploadStreamAwait
                val upStream = client.uploadStreamAwait("/work/stream.txt")
                upStream.write(KNodeBuffer.from("0123456789"))
                upStream.end(KNodeBuffer.from("ABCDEF")).await()
                expect(client.sizeAwait("/work/stream.txt")).toBe(16L)
                expect(client.lastModifiedAwait("/work/stream.txt")).toBeGreaterThan(0L)

                // Upload with progress + downloadStreamAwait + REST resume
                val srcReadable = Readable(KNodeStreamOptions(autoDestroy = false))
                srcReadable.push(KNodeBuffer.from("Hello "))
                srcReadable.push(KNodeBuffer.from("Streaming FTP!"))
                srcReadable.push(null)
                var uploadSnap: FtpTransferProgress? = null
                val uploadedCount = client.uploadFromAwait(srcReadable, "/work/pipe.txt") { uploadSnap = it }
                expect(uploadedCount).toBe(20L)
                expect(uploadSnap?.bytesTransferred).toBe(20L)
                try {
                    withTimeout(2_000L) { progressDone.await() }
                } catch (t: kotlinx.coroutines.TimeoutCancellationException) {
                    throw AssertionError("Timed out after 2000ms waiting for upload progress event", t)
                }

                val downStream = client.downloadStreamAwait("/work/pipe.txt", startOffset = 6L)
                val resumedText = downStream.readAll().await().toString(KNodeBufferEncoding.UTF8)
                expect(resumedText).toBe("Streaming FTP!")

                val sinkChunks = mutableListOf<ByteArray>()
                val sink = object : Writable(KNodeStreamOptions(autoDestroy = false)) {
                    override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
                        sinkChunks.add(chunk.toByteArray())
                        return KNodePromise.resolve(Unit, loop)
                    }
                }
                var dlSnap: FtpTransferProgress? = null
                val dlTotal = client.downloadToAwait("/work/pipe.txt", sink) { dlSnap = it }
                expect(dlTotal).toBe(20L)
                expect(dlSnap?.bytesTransferred).toBe(20L)
                expect(sinkChunks.flatMap { it.toList() }.toByteArray().decodeToString()).toBe("Hello Streaming FTP!")

                // LIST, NLST, MLSD, MLST
                expect(client.nlstAwait("/work")).toEqual(listOf("stream.txt", "pipe.txt"))
                expect(client.listAwait("/work").map { it.name }).toEqual(listOf("stream.txt", "pipe.txt"))
                expect(client.mlsdAwait("/work").map { it.name }).toEqual(listOf("stream.txt", "pipe.txt"))
                val mlst = client.mlstAwait("/work/pipe.txt")
                expect(mlst?.size).toBe(20L)

                // Rename, Delete, CDUP, Rmdir, NOOP, Raw command
                client.renameAwait("/work/stream.txt", "/work/renamed.txt")
                expect(client.nlstAwait("/work")).toContain("renamed.txt")
                client.deleteAwait("/work/renamed.txt")
                client.deleteAwait("/work/pipe.txt")
                expect(client.cdupAwait()).toBe("/")
                client.rmdirAwait("/work")
                expect(client.noopAwait().code).toBe(200)
                expect(client.rawCommandAwait("OPTS", "UTF8 ON").code).toBe(200)

                val closeEvent = CompletableDeferred<Unit>()
                client.on("close") { closeEvent.complete(Unit) }
                expect(client.quitAwait().code).toBe(221)
                try {
                    withTimeout(2_000L) { closeEvent.await() }
                } catch (t: kotlinx.coroutines.TimeoutCancellationException) {
                    throw AssertionError("Timed out after 2000ms waiting for FTP client close event after QUIT", t)
                }
                expect(client.isConnected).toBe(false)
                expect(commandsSeen).toContain("FEAT")
                expect(repliesSeen).toContain(220)
            } finally {
                server.stop()
            }
        }

        it("supports active PORT and active EPRT data channel transfers") {
            val loop = KNodeEventLoop.current()
            val server = LoopbackFtpMiniServer(loop, directUser230 = true)
            val port = server.start()
            try {
                for (mode in listOf(FtpDataChannelMode.ACTIVE, FtpDataChannelMode.EXTENDED_ACTIVE)) {
                    val client = FtpClient(
                        FtpClientOptions(
                            host = "127.0.0.1",
                            port = port,
                            username = "alice",
                            dataChannelMode = mode
                        ),
                        eventLoop = loop
                    )
                    client.connectAwait()
                    val payload = "active-$mode-payload".encodeToByteArray()
                    client.uploadBytesAwait("/active.bin", KNodeBuffer.wrap(payload))
                    val downloaded = client.downloadBytesAwait("/active.bin").toByteArray()
                    expect(downloaded.decodeToString()).toBe("active-$mode-payload")
                    expect(client.nlstAwait("/")).toEqual(listOf("active.bin"))
                    client.quitAwait()
                }
                expect(server.observedCommands.any { it.canonicalVerb == FtpCommand.PORT }).toBe(true)
                expect(server.observedCommands.any { it.canonicalVerb == FtpCommand.EPRT }).toBe(true)
            } finally {
                server.stop()
            }
        }

        it("handles greeting rejection, auth failure, invalid SIZE/MDTM, transfer error recovery, disconnect, and command timeout") {
            val loop = KNodeEventLoop.current()

            // 1. Greeting rejection
            val rejectSrv = LoopbackFtpMiniServer(loop, rejectGreeting = true)
            val rejectPort = rejectSrv.start()
            try {
                val c = FtpClient(FtpClientOptions(host = "127.0.0.1", port = rejectPort), loop)
                expect.suspending { c.connectAwait() }.rejects.toThrow(FtpException::class)
                c.closeAwait()
            } finally {
                rejectSrv.stop()
            }

            // 2. Auth failure + transfer recovery + invalid SIZE/MDTM + abort + disconnect + timeout
            val server = LoopbackFtpMiniServer(loop)
            val port = server.start()
            try {
                val badUserClient = FtpClient(FtpClientOptions(host = "127.0.0.1", port = port, username = "baduser"), loop)
                expect.suspending { badUserClient.connectAwait() }.rejects.toThrow(FtpException::class)
                badUserClient.closeAwait()

                val badPassClient = FtpClient(FtpClientOptions(host = "127.0.0.1", port = port, username = "alice", password = "wrong"), loop)
                expect.suspending { badPassClient.connectAwait() }.rejects.toThrow(FtpException::class)
                badPassClient.closeAwait()

                val client = FtpClient(
                    FtpClientOptions(host = "127.0.0.1", port = port, username = "alice", password = "secret", commandTimeoutMs = 150L),
                    loop
                )
                client.connectAwait()
                client.uploadBytesAwait("/ok.txt", KNodeBuffer.from("good"))

                // Invalid SIZE & MDTM parsing errors
                server.invalidSizeReply = true
                expect.suspending { client.sizeAwait("/ok.txt") }.rejects.toThrow(FtpException::class)
                server.invalidSizeReply = false

                server.invalidMdtmReply = true
                expect.suspending { client.lastModifiedAwait("/ok.txt") }.rejects.toThrow(FtpException::class)
                server.invalidMdtmReply = false

                // Transfer errors followed by clean recovery on next command
                server.failNextRetr = true
                expect.suspending { client.downloadBytesAwait("/ok.txt") }.rejects.toThrow(FtpException::class)
                expect(client.downloadBytesAwait("/ok.txt").toString(KNodeBufferEncoding.UTF8)).toBe("good")

                server.failNextStor = true
                expect.suspending { client.uploadBytesAwait("/fail.txt", KNodeBuffer.from("x")) }.rejects.toThrow(FtpException::class)
                expect(client.noopAwait().code).toBe(200)

                // APPE (append = true) and REST + STOR (startOffset > 0)
                client.uploadBytesAwait("/ok.txt", KNodeBuffer.from("-tail"), append = true)
                expect(client.downloadBytesAwait("/ok.txt").toString(KNodeBufferEncoding.UTF8)).toBe("good-tail")
                client.uploadBytesAwait("/ok.txt", KNodeBuffer.from("OVER"), startOffset = 5L)
                expect(client.downloadBytesAwait("/ok.txt").toString(KNodeBufferEncoding.UTF8)).toBe("good-OVER")

                // 550 error paths for cd, rmdir, delete, rename
                expect.suspending { client.cdAwait("/missing-dir") }.rejects.toThrow(FtpException::class)
                expect.suspending { client.rmdirAwait("/missing-dir") }.rejects.toThrow(FtpException::class)
                expect.suspending { client.deleteAwait("/missing-file.txt") }.rejects.toThrow(FtpException::class)
                expect.suspending { client.renameAwait("/missing-file.txt", "/dest.txt") }.rejects.toThrow(FtpException::class)

                // ABOR command
                val aborReply = client.abortAwait()
                expect(aborReply.code).toBe(426)
                expect(client.noopAwait().code).toBe(200)

                // Command timeout
                server.stallOnCommand = FtpCommand.NOOP
                expect.suspending { client.noopAwait() }.rejects.toThrow("timed out")
                server.stallOnCommand = null

                // Unexpected server disconnect rejects pending command
                val closeDeferred = CompletableDeferred<Unit>()
                client.on("close") { if (!closeDeferred.isCompleted) closeDeferred.complete(Unit) }
                server.dropOnNoop = true
                expect.suspending { client.noopAwait() }.rejects.toThrow(FtpException::class)
                withTimeout(2_000L) { closeDeferred.await() }
                expect(client.isConnected).toBe(false)
                expect.suspending { client.abortAwait() }.rejects.toThrow(FtpException::class)
            } finally {
                server.stop()
            }

            // Connect to closed port fails cleanly
            val deadClient = FtpClient(FtpClientOptions(host = "127.0.0.1", port = port), loop)
            expect.suspending { deadClient.connectAwait() }.rejects.toThrow(com.nexustools.knode.exception.KNodeException::class)
            deadClient.closeAwait()
        }
    }
}
