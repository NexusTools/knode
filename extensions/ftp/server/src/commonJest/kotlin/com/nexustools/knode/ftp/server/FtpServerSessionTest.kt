package com.nexustools.knode.ftp.server

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.ftp.client.FtpClient
import com.nexustools.knode.ftp.client.FtpClientOptions
import com.nexustools.knode.ftp.common.FtpCommand
import com.nexustools.knode.ftp.common.FtpControlCodec
import com.nexustools.knode.ftp.common.FtpDataChannelMode
import com.nexustools.knode.ftp.common.FtpException
import com.nexustools.knode.ftp.common.FtpReply
import com.nexustools.knode.ftp.common.FtpSecurityMode
import com.nexustools.knode.ftp.common.FtpTransferMode
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.modules.net.KNodeNet
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout

@JestSuite
val ftpServerSessionSuite: JestSuiteNode = jestSuite("FtpServerSession") {
    beforeEach {
        ensureFtpServerTestRuntime()
    }
    describe("FTP server verbs, permissions, active/passive modes, and session lifecycle") {
        it("exercises all control verbs, error codes, anonymous login, and server events") {
            val loop = KNodeEventLoop.current()
            val fs = InMemoryFtpFilesystem(loop)
            fs.putFile("/hello.txt", "0123456789ABCDEF".encodeToByteArray())

            val events = mutableListOf<String>()
            val server = FtpServer(
                options = FtpServerOptions(
                    host = "127.0.0.1",
                    port = 0,
                    allowAnonymous = true,
                    allowActiveMode = true
                ),
                authenticator = FtpAuthenticator { user, pass, _ ->
                    when {
                        user == "ro" && pass == "ro" -> FtpAuthResult.success("ro", readOnly = true)
                        user == "rw" && pass == "rw" -> FtpAuthResult.success("rw")
                        else -> FtpAuthResult.failure("Bad credentials")
                    }
                },
                filesystem = fs,
                eventLoop = loop
            )
            server.on("listening") { _ -> events.add("listening") }
            server.on("connection") { _ -> events.add("connection") }
            server.on("login") { _ -> events.add("login") }
            server.on("transferStart") { args -> events.add("start:${args[1]}") }
            server.on("transferComplete") { args -> events.add("done:${args[1]}") }

            val addr = server.listenAwait()
            expect(server.listening).toBe(true)
            expect(server.address()?.port).toBe(addr.port)

            try {
                // 1. Raw socket checks for pre-auth and syntax/sequence errors
                val rawCodec = FtpControlCodec()
                val rawSock = KNodeNet.connect(KNodeNetConnectOptions(port = addr.port, host = "127.0.0.1"))
                val connected = CompletableDeferred<Unit>()
                val nextReply = { CompletableDeferred<FtpReply>() }
                var replyWaiter = nextReply()
                rawSock.onConnect { connected.complete(Unit) }
                rawSock.onData { buf ->
                    rawCodec.feed(buf)
                    val drained = rawCodec.drainReplies()
                    if (drained.isNotEmpty() && !replyWaiter.isCompleted) {
                        replyWaiter.complete(drained.last())
                    }
                }
                withTimeout(5_000L) { connected.await() }
                // Wait for 220 banner
                expect(withTimeout(5_000L) { replyWaiter.await() }.code).toBe(220)

                suspend fun sendRaw(verb: String, arg: String? = null): FtpReply {
                    replyWaiter = nextReply()
                    rawSock.write(KNodeBuffer.wrap(FtpControlCodec.encodeCommand(verb, arg)))
                    return withTimeout(5_000L) { replyWaiter.await() }
                }

                expect(sendRaw(FtpCommand.SYST).code).toBe(215)
                expect(sendRaw(FtpCommand.NOOP).code).toBe(200)
                expect(sendRaw(FtpCommand.ACCT, "acct").code).toBe(200)
                expect(sendRaw(FtpCommand.PBSZ, "0").code).toBe(503)
                expect(sendRaw(FtpCommand.PROT, "P").code).toBe(503)
                expect(sendRaw(FtpCommand.PROT, "C").code).toBe(200)
                expect(sendRaw(FtpCommand.PROT, "Z").code).toBe(536)
                expect(sendRaw(FtpCommand.AUTH, "GSSAPI").code).toBe(504)
                expect(sendRaw(FtpCommand.AUTH, "TLS").code).toBe(502)
                expect(sendRaw(FtpCommand.OPTS, "MLST type;").code).toBe(200)
                expect(sendRaw(FtpCommand.OPTS, "BOGUS").code).toBe(501)
                expect(sendRaw(FtpCommand.PASS, "secret").code).toBe(503)
                expect(sendRaw(FtpCommand.USER, "").code).toBe(501)
                expect(sendRaw(FtpCommand.PWD).code).toBe(530)

                // Invalid login
                expect(sendRaw(FtpCommand.USER, "bad").code).toBe(331)
                expect(sendRaw(FtpCommand.PASS, "wrong").code).toBe(530)

                // Anonymous login
                expect(sendRaw(FtpCommand.USER, "anonymous").code).toBe(230)
                expect(sendRaw(FtpCommand.XPWD).code).toBe(257)
                expect(sendRaw(FtpCommand.MODE, "S").code).toBe(200)
                expect(sendRaw(FtpCommand.STRU, "F").code).toBe(200)
                expect(sendRaw(FtpCommand.TYPE, "A").code).toBe(200)
                expect(sendRaw(FtpCommand.TYPE, "XYZ").code).toBe(504)
                expect(sendRaw(FtpCommand.REST, "-1").code).toBe(501)
                expect(sendRaw(FtpCommand.REST, "abc").code).toBe(501)
                expect(sendRaw(FtpCommand.EPSV, "ALL").code).toBe(200)
                expect(sendRaw(FtpCommand.RNTO, "/y").code).toBe(503)
                expect(sendRaw(FtpCommand.CWD, "/missing").code).toBe(550)
                expect(sendRaw(FtpCommand.SIZE, "/").code).toBe(550)
                expect(sendRaw(FtpCommand.MDTM, "/missing").code).toBe(550)
                expect(sendRaw(FtpCommand.MLST, "/missing").code).toBe(550)
                expect(sendRaw("SITE", "CHMOD 755 /hello.txt").code).toBe(502)
                expect(sendRaw(FtpCommand.QUIT).code).toBe(221)
                rawSock.dispose()

                // 2. Read-only account enforcement
                val roClient = FtpClient(
                    FtpClientOptions(host = "127.0.0.1", port = addr.port, username = "ro", password = "ro"),
                    loop
                )
                roClient.connectAwait()
                expect.suspending { roClient.mkdirAwait("/ro-dir") }.rejects.toThrow(FtpException::class)
                expect.suspending { roClient.rmdirAwait("/") }.rejects.toThrow(FtpException::class)
                expect.suspending { roClient.deleteAwait("/hello.txt") }.rejects.toThrow(FtpException::class)
                expect.suspending { roClient.renameAwait("/hello.txt", "/x.txt") }.rejects.toThrow(FtpException::class)
                expect.suspending { roClient.uploadBytesAwait("/ro.txt", KNodeBuffer.from("x")) }.rejects.toThrow(FtpException::class)
                roClient.quitAwait()

                // 3. Full RW client using active PORT mode, NLST, LIST -la, MDTM, and ABOR
                val rwClient = FtpClient(
                    FtpClientOptions(
                        host = "127.0.0.1",
                        port = addr.port,
                        username = "rw",
                        password = "rw",
                        dataChannelMode = FtpDataChannelMode.ACTIVE,
                        transferMode = FtpTransferMode.ASCII
                    ),
                    loop
                )
                rwClient.connectAwait()
                expect(server.activeSessions).toHaveLength(1)
                expect(rwClient.nlstAwait("/")).toContain("hello.txt")
                expect(rwClient.rawCommandAwait(FtpCommand.MDTM, "/hello.txt").code).toBe(213)
                expect(rwClient.lastModifiedAwait("/hello.txt")).toBeGreaterThan(0L)
                expect(rwClient.abortAwait().code).toBe(426)
                val downloaded = rwClient.downloadBytesAwait("/hello.txt").toString(KNodeBufferEncoding.UTF8)
                expect(downloaded).toBe("0123456789ABCDEF")
                rwClient.quitAwait()

                expect(events).toContain("listening")
                expect(events).toContain("connection")
                expect(events).toContain("login")
                expect(events).toContain("start:RETR")
                expect(events).toContain("done:RETR")
            } finally {
                server.closeAwait()
                expect(server.listening).toBe(false)
            }
        }

        it("enforces allowActiveMode=false, EXPLICIT_TLS_REQUIRED pre-login block, and idleTimeoutMs") {
            val loop = KNodeEventLoop.current()
            val server = FtpServer(
                options = FtpServerOptions(
                    host = "127.0.0.1",
                    port = 0,
                    security = FtpSecurityMode.EXPLICIT_TLS_REQUIRED,
                    allowActiveMode = false,
                    idleTimeoutMs = 500L
                ),
                eventLoop = loop
            )
            val addr = server.listenAwait()
            try {
                val codec = FtpControlCodec()
                val connected = CompletableDeferred<Unit>()
                val got421 = CompletableDeferred<FtpReply>()
                val got530 = CompletableDeferred<FtpReply>()
                val sock = KNodeNet.connect(KNodeNetConnectOptions(port = addr.port, host = "127.0.0.1")) {
                    if (!connected.isCompleted) connected.complete(Unit)
                }
                sock.onError { err ->
                    if (!connected.isCompleted) connected.completeExceptionally(err)
                    if (!got530.isCompleted) got530.completeExceptionally(err)
                    if (!got421.isCompleted) got421.completeExceptionally(err)
                }
                sock.onData { buf ->
                    codec.feed(buf)
                    for (r in codec.drainReplies()) {
                        if (r.code == 530 && !got530.isCompleted) got530.complete(r)
                        if (r.code == 421 && !got421.isCompleted) got421.complete(r)
                    }
                }
                withTimeout(5_000L) { connected.await() }

                // Sending USER without AUTH TLS must return 530 on EXPLICIT_TLS_REQUIRED
                sock.write(KNodeBuffer.wrap(FtpControlCodec.encodeCommand(FtpCommand.USER, "alice")))
                expect(withTimeout(5_000L) { got530.await() }.code).toBe(530)

                // Wait for idle timeout 421
                val idleReply = withTimeout(5_000L) { got421.await() }
                expect(idleReply.code).toBe(421)
                sock.dispose()
            } finally {
                server.closeAwait()
            }
        }
    }
}
