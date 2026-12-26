package com.nexustools.knode.ftp.server

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.ftp.common.FtpCommand
import com.nexustools.knode.ftp.common.FtpControlCodec
import com.nexustools.knode.ftp.common.FtpReply
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.modules.net.KNodeNet
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout

@JestSuite
val ftpPerUserFilesystemSuite: JestSuiteNode = jestSuite("FtpPerUserFilesystem") {
    beforeEach {
        ensureFtpServerTestRuntime()
    }
    describe("per-user filesystem isolation and read-only enforcement") {
        it("isolates distinct InMemoryFtpFilesystem roots per user and rejects writes for readOnly accounts") {
            val loop = KNodeEventLoop.current()
            val defaultFs = InMemoryFtpFilesystem(loop)
            defaultFs.putFile("/shared.txt", "default".encodeToByteArray())

            val aliceFs = InMemoryFtpFilesystem(loop)
            aliceFs.putFile("/alice.txt", "alice-secret".encodeToByteArray())

            val bobFs = InMemoryFtpFilesystem(loop)
            bobFs.putFile("/bob.txt", "bob-data".encodeToByteArray())

            val server = FtpServer(
                options = FtpServerOptions(host = "127.0.0.1", port = 0),
                authenticator = FtpAuthenticator { user, pass, _ ->
                    when {
                        user == "alice" && pass == "pass" -> FtpAuthResult.success(
                            principal = "alice",
                            filesystem = aliceFs
                        )
                        user == "bob" && pass == "pass" -> FtpAuthResult.success(
                            principal = "bob",
                            readOnly = true,
                            filesystem = bobFs
                        )
                        else -> FtpAuthResult.failure("Invalid credentials")
                    }
                },
                filesystem = defaultFs,
                eventLoop = loop
            )

            val addr = server.listenAwait()

            suspend fun withRawClient(block: suspend (suspend (String, String?) -> FtpReply) -> Unit) {
                val codec = FtpControlCodec()
                val sock = KNodeNet.connect(KNodeNetConnectOptions(port = addr.port, host = "127.0.0.1"))
                val connected = CompletableDeferred<Unit>()
                var replyWaiter = CompletableDeferred<FtpReply>()
                sock.onConnect { connected.complete(Unit) }
                sock.onData { buf ->
                    codec.feed(buf)
                    val drained = codec.drainReplies()
                    if (drained.isNotEmpty() && !replyWaiter.isCompleted) {
                        replyWaiter.complete(drained.last())
                    }
                }
                try {
                    withTimeout(5_000L) { connected.await() }
                    expect(withTimeout(5_000L) { replyWaiter.await() }.code).toBe(220)
                    val send: suspend (String, String?) -> FtpReply = { verb, arg ->
                        replyWaiter = CompletableDeferred()
                        sock.write(KNodeBuffer.wrap(FtpControlCodec.encodeCommand(verb, arg)))
                        withTimeout(5_000L) { replyWaiter.await() }
                    }
                    block(send)
                } finally {
                    sock.dispose()
                }
            }

            try {
                // Alice sees only aliceFs and can mutate her root
                withRawClient { send ->
                    expect(send(FtpCommand.USER, "alice").code).toBe(331)
                    expect(send(FtpCommand.PASS, "pass").code).toBe(230)
                    expect(send(FtpCommand.SIZE, "/alice.txt").code).toBe(213)
                    expect(send(FtpCommand.SIZE, "/bob.txt").code).toBe(550)
                    expect(send(FtpCommand.SIZE, "/shared.txt").code).toBe(550)
                    expect(send(FtpCommand.MKD, "/notes").code).toBe(257)
                    expect(send(FtpCommand.CWD, "/notes").code).toBe(250)
                    expect(send(FtpCommand.QUIT, null).code).toBe(221)
                }

                // Bob sees only bobFs and cannot mutate because readOnly = true
                withRawClient { send ->
                    expect(send(FtpCommand.USER, "bob").code).toBe(331)
                    expect(send(FtpCommand.PASS, "pass").code).toBe(230)
                    expect(send(FtpCommand.SIZE, "/bob.txt").code).toBe(213)
                    expect(send(FtpCommand.SIZE, "/alice.txt").code).toBe(550)
                    expect(send(FtpCommand.SIZE, "/shared.txt").code).toBe(550)
                    expect(send(FtpCommand.MKD, "/blocked").code).toBe(550)
                    expect(send(FtpCommand.DELE, "/bob.txt").code).toBe(550)
                    expect(send(FtpCommand.QUIT, null).code).toBe(221)
                }

                expect(aliceFs.stat("/notes")?.isDirectory).toBe(true)
                expect(bobFs.stat("/notes")).toBeNull()
                expect(bobFs.stat("/bob.txt")).not.toBeNull()
                expect(defaultFs.stat("/notes")).toBeNull()
            } finally {
                server.closeAwait()
            }
        }
    }
}
