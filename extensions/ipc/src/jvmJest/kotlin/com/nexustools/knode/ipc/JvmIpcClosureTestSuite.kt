package com.nexustools.knode.ipc

import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import java.nio.ByteBuffer
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@JestSuite
val jvmIpcClosureSuite = jestSuite("JvmIpcClosure") {
    describe("JvmUnixDomainSocketBridge, JvmUnixSocketServer, JvmUnixSocketConnection, and BaseFramedIpcConnection edge paths") {
        it("cleans stale socket files, enforces restart, handles half-closed corrupt/oversized frames, and fires close/error callbacks", timeoutMs = 20_000L) {
            val baseDir = Files.createTempDirectory("kipc").toFile()
            try {
                val sockPath = baseDir.toPath().resolve("c1.sock")
                Files.createFile(sockPath)
                expect(JvmUnixDomainSocketBridge.isSocketAcceptingConnections(sockPath)).toBe(false)
                expect(JvmUnixDomainSocketBridge.isSocketAcceptingConnections(baseDir.toPath().resolve("missing.sock")))
                    .toBe(false)
                expect(JvmUnixDomainSocketBridge.connect(baseDir.toPath().resolve("missing.sock").toString(), timeoutMs = 50, config = IpcConfig()))
                    .toBeNull()

                val server = JvmUnixSocketServer()
                val serverErrors = mutableListOf<Throwable>()
                val serverConnReady = CompletableDeferred<IpcConnection>()
                val serverClosed = CountDownLatch(1)

                expect(
                    server.start(sockPath.toString(), IpcConfig(maxPacketBytes = 1024)) { conn ->
                        conn.onError { serverErrors.add(it) }
                        conn.onClose { serverClosed.countDown() }
                        if (!serverConnReady.isCompleted) {
                            serverConnReady.complete(conn)
                        }
                        // Drain until EOF/close
                        conn.receivePacket(timeoutMs = 2_000)
                        conn.close()
                    }
                ).toBe(true)
                expect(server.isRunning).toBe(true)
                expect(JvmUnixDomainSocketBridge.isSocketAcceptingConnections(sockPath)).toBe(true)

                // Restarting already-running server on a fresh path cleanly closes old one first
                val restartedPath = baseDir.toPath().resolve("c2.sock")
                val connSeen = CompletableDeferred<JvmUnixSocketConnection>()
                expect(
                    server.start(restartedPath.toString(), IpcConfig(maxPacketBytes = 1024)) { conn ->
                        val unixConn = conn as JvmUnixSocketConnection
                        if (!connSeen.isCompleted) {
                            connSeen.complete(unixConn)
                        }
                    }
                ).toBe(true)

                // Connect raw SocketChannel, send valid packet then corrupt length <= 0 to trigger length<=0 auto-close
                val rawChannel = JvmUnixDomainSocketBridge.openSocketChannel()
                rawChannel.connect(JvmUnixDomainSocketBridge.unixSocketAddressOf(restartedPath))
                val serverSideConn = withTimeout(3_000L) { connSeen.await() }

                val p1Bytes = IpcPacketFramer.framePacket(IpcPacket(id = 10L, type = "p1", payload = BinaryValue.ofString("a")))
                rawChannel.write(ByteBuffer.wrap(p1Bytes))
                expect(serverSideConn.receivePacket(timeoutMs = 2_000)?.id).toBe(10L)

                // Exercise requestPacketPromise skipped-frame re-queue loop via a fresh connection
                val replySrvPath = baseDir.toPath().resolve("c3.sock")
                val skipSrv = JvmUnixSocketServer()
                expect(
                    skipSrv.start(replySrvPath.toString(), IpcConfig(maxPacketBytes = 1024)) { conn ->
                        try {
                            val req = conn.receivePacket(timeoutMs = 2_000)
                            if (req != null) {
                                conn.sendPacket(IpcPacket(id = 11L, replyToId = 777L, type = "unmatched-reply"))
                                conn.sendPacket(IpcPacket(id = 12L, replyToId = req.id, type = "matched-reply"))
                            }
                        } finally {
                            conn.close()
                        }
                    }
                ).toBe(true)
                val skipClient = JvmUnixDomainSocketBridge.connect(replySrvPath.toString(), timeoutMs = 2_000, config = IpcConfig(maxPacketBytes = 1024))!!
                val matchedReply = skipClient.requestPacketAsync(IpcPacket(id = 99L, type = "req"), timeoutMs = 2_000)
                expect(matchedReply?.id).toBe(12L)
                expect(skipClient.receivePacket(timeoutMs = 2_000)?.id).toBe(11L)
                skipClient.close()
                skipSrv.close()

                // Listener registered after vs before close
                var preCloseCalled = false
                var postCloseCalled = false
                val errListenerDisp = serverSideConn.onError { serverErrors.add(it) }
                val pktListenerDisp = serverSideConn.onPacket {}
                val closeDisp = serverSideConn.onClose { preCloseCalled = true }

                // Write invalid negative length header (4 bytes = -1) to trigger length<=0 auto-close
                val badLenHeader = ByteBuffer.allocate(4).putInt(-1).apply { flip() }
                rawChannel.write(badLenHeader)
                expect(serverSideConn.receivePacket(timeoutMs = 2_000)).toBeNull()
                expect(serverSideConn.isClosed).toBe(true)
                expect(preCloseCalled).toBe(true)

                serverSideConn.onClose { postCloseCalled = true }.dispose()
                expect(postCloseCalled).toBe(true)
                pktListenerDisp.dispose()
                errListenerDisp.dispose()
                closeDisp.dispose()
                rawChannel.close()

                // Send oversized frame length (> maxPacketBytes) over a second raw connection
                val rawChannel2: SocketChannel = JvmUnixDomainSocketBridge.openSocketChannel()
                rawChannel2.connect(JvmUnixDomainSocketBridge.unixSocketAddressOf(restartedPath))
                val tooBigHeader = ByteBuffer.allocate(4).putInt(2048).apply { flip() }
                rawChannel2.write(tooBigHeader)
                rawChannel2.close()

                // Force IOException on closed channel wrapped directly in JvmUnixSocketConnection
                val closedCh = JvmUnixDomainSocketBridge.openSocketChannel()
                closedCh.connect(JvmUnixDomainSocketBridge.unixSocketAddressOf(restartedPath))
                val failingConn = JvmUnixSocketConnection(closedCh, maxPacketBytes = 1024)
                val capturedErrs = mutableListOf<Throwable>()
                failingConn.onError { capturedErrs.add(it) }
                closedCh.close()
                expect(failingConn.sendPacket(IpcPacket(id = 1L, type = "fail"))).toBe(false)
                expect(failingConn.isClosed).toBe(true)
                expect(failingConn.lastTeardownError != null).toBe(true)
                expect(capturedErrs.isNotEmpty()).toBe(true)

                // Write truncated header+body (length=100, only 2 bytes body) then close channel cleanly
                val rawChannel3 = JvmUnixDomainSocketBridge.openSocketChannel()
                rawChannel3.connect(JvmUnixDomainSocketBridge.unixSocketAddressOf(restartedPath))
                val partialConn = JvmUnixSocketConnection(rawChannel3, maxPacketBytes = 1024)
                expect(partialConn.receivePacket(timeoutMs = 0)).toBeNull()
                val truncBuf = ByteBuffer.allocate(6).putInt(100).put(1).put(2).apply { flip() }
                rawChannel3.write(truncBuf)
                rawChannel3.close()
                expect(partialConn.receivePacket(timeoutMs = 500)).toBeNull()
                expect(partialConn.isClosed).toBe(true)

                server.close()
                server.close() // idempotent close
                expect(server.isRunning).toBe(false)
                expect(server.address).toBeNull()
            } finally {
                baseDir.deleteRecursively()
            }
        }

        it("covers non-Windows Win32 named pipe bridge/server guards and fallback client rejection") {
            val osName = System.getProperty("os.name").orEmpty().lowercase()
            if (!osName.contains("win")) {
                expect(JvmWindowsNamedPipeBridge.isSupported()).toBe(false)
                expect(JvmWin32NamedPipeServer().start("\\\\.\\pipe\\knode-nonwin", IpcConfig()) {}).toBe(false)
                expect {
                    JvmFallbackNamedPipeClientConnection.connect("\\\\.\\pipe\\knode-nonwin", 100, IpcConfig())
                }.toThrow(KNodeUnsupportedCapabilityException::class)
                expect(
                    PlatformIpcClientDriver.connect(
                        IpcChannelAddress(IpcChannelAddress.TRANSPORT_WINDOWS_NAMED_PIPE, "\\\\.\\pipe\\x"),
                        50,
                        IpcConfig()
                    )
                ).toBeNull()
                expect(
                    PlatformIpcClientDriver.connect(
                        IpcChannelAddress("unknown-kind", "/tmp/none"),
                        50,
                        IpcConfig()
                    )
                ).toBeNull()
                expect(PlatformIpcServerDriver().startWithTransport("unknown", "c", "/tmp") {}).toBe(false)
                expect(
                    PlatformIpcServerDriver().startWithTransport(
                        IpcChannelAddress.TRANSPORT_WINDOWS_NAMED_PIPE,
                        "c",
                        "/tmp"
                    ) {}
                ).toBe(false)
            } else {
                expect(JvmWindowsNamedPipeBridge.isSupported()).toBe(true)
            }
            expect(JvmUnixDomainSocketBridge.connect("", 50, IpcConfig())).toBeNull()
        }

        it("covers JvmUnixSocketConnection blocking read (timeoutMs < 0) and JvmUnixDomainSocketBridge stale/connect errors", timeoutMs = 15_000L) {
            val dir = Files.createTempDirectory("kip2").toFile()
            val scheduler = Executors.newSingleThreadScheduledExecutor()
            try {
                val sockPath = dir.toPath().resolve("blk.sock")
                val serverConnDfd = CompletableDeferred<IpcConnection>()
                val srv = JvmUnixSocketServer()
                expect(
                    srv.start(sockPath.toString(), IpcConfig()) { conn ->
                        if (!serverConnDfd.isCompleted) serverConnDfd.complete(conn)
                    }
                ).toBe(true)

                val client = JvmUnixDomainSocketBridge.connect(sockPath.toString(), timeoutMs = 2_000, config = IpcConfig())!!
                val srvConn = withTimeout(3_000L) { serverConnDfd.await() }

                val scheduled = scheduler.schedule(
                    {
                        srvConn.sendPacket(IpcPacket(id = 303L, type = "delayed-blocking"))
                    },
                    40L,
                    TimeUnit.MILLISECONDS
                )
                val blockingPkt = client.receivePacket(timeoutMs = -1)
                scheduled.get(2, TimeUnit.SECONDS)
                expect(blockingPkt?.id).toBe(303L)

                client.close()
                srvConn.close()
                srv.close()

                // Connecting to regular file fails gracefully returning null
                val regularFile = dir.toPath().resolve("not-a-sock.txt")
                Files.createFile(regularFile)
                expect(JvmUnixDomainSocketBridge.connect(regularFile.toString(), timeoutMs = 50, config = IpcConfig()))
                    .toBeNull()
            } finally {
                scheduler.shutdownNow()
                dir.deleteRecursively()
            }
        }
    }
}
