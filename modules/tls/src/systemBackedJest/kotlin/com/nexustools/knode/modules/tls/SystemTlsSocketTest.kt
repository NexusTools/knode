package com.nexustools.knode.modules.tls

import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.api.KNodeTlsSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.modules.net.KNodeNet
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async

@JestSuite("SystemTlsSocket")
val systemTlsSocketSuite = jestSuite("SystemTlsSocket") {
    it("allowHalfOpen preserves incoming read stream after client end() / shutdownWrite()") {
        val (certPem, keyPem) = generateSelfSignedRsaCertSuspend("localhost")
        val received = runOnDefaultLoopNoManualRun {
            val server = KNodeTls.createServer(
                KNodeTlsOptions(
                    cert = KNodeBuffer.from(certPem),
                    key = KNodeBuffer.from(keyPem),
                    allowHalfOpen = true
                )
            ) { socket ->
                socket.onData { chunk ->
                    socket.write(KNodeBuffer.from("part1:${chunk.toString()}:"))
                    KNodeEventLoop.current().setTimeout(25L) {
                        socket.write(KNodeBuffer.from("part2"))
                        socket.end().then { socket.destroy() }
                    }
                }
            }
            try {
                val listening = CompletableDeferred<Int>()
                server.onError { err ->
                    if (!listening.isCompleted) listening.completeExceptionally(err)
                }
                server.listen(0, "127.0.0.1") {
                    listening.complete(server.address()!!.port)
                }
                val port = listening.await()

                val done = CompletableDeferred<String>()
                val clientEndDone = CompletableDeferred<Unit>()
                val buf = StringBuilder()
                val client = TLSSocket(allowHalfOpen = true)
                client.onData { chunk -> buf.append(chunk.toString()) }
                client.onEnd {
                    if (!done.isCompleted) done.complete(buf.toString())
                }
                client.onError { err ->
                    client.destroy()
                    if (!clientEndDone.isCompleted) clientEndDone.complete(Unit)
                    if (!done.isCompleted) done.completeExceptionally(err)
                }
                client.connectTls(
                    KNodeTlsConnectOptions(
                        port = port,
                        host = "127.0.0.1",
                        servername = "localhost",
                        ca = listOf(KNodeBuffer.from(certPem)),
                        rejectUnauthorized = true
                    )
                ) {
                    client.write(KNodeBuffer.from("half"))
                    client.end()
                        .then { if (!clientEndDone.isCompleted) clientEndDone.complete(Unit) }
                        .catchError { if (!clientEndDone.isCompleted) clientEndDone.complete(Unit) }
                }
                try {
                    done.await()
                } finally {
                    clientEndDone.await()
                    client.destroy()
                }
            } finally {
                server.close().await()
            }
        }

        expect(received).toBe("part1:half:part2")
    }

    it("TLSSocket.destroy() during in-flight handshake cancels cleanly without hanging") {
        runOnDefaultLoopNoManualRun(timeoutMs = 15_000L) {
            val accepted = CompletableDeferred<com.nexustools.knode.api.KNodeNetSocket>()
            val tcpServer = KNodeNet.createServer { rawSocket ->
                rawSocket.onError { }
                if (!accepted.isCompleted) {
                    accepted.complete(rawSocket)
                }
            }
            val listenPort = CompletableDeferred<Int>()
            tcpServer.onError { err ->
                if (!listenPort.isCompleted) listenPort.completeExceptionally(err)
            }
            tcpServer.listen(0, "127.0.0.1") {
                listenPort.complete(tcpServer.address()!!.port)
            }
            val port = listenPort.await()
            val heldSocket = try {
                val client = TLSSocket()
                client.onError { }
                client.connectTls(
                    KNodeTlsConnectOptions(
                        port = port,
                        host = "127.0.0.1",
                        servername = "localhost",
                        timeoutMs = 10_000L
                    ),
                    null
                )
                val peer = accepted.await()
                expect(client.connecting).toBe(true)
                expect(client.destroyed).toBe(false)

                val startMs = KNodeEventLoop.current().hook.currentTimeMillis()
                client.destroy()
                val elapsedMs = KNodeEventLoop.current().hook.currentTimeMillis() - startMs

                expect(client.destroyed).toBe(true)
                expect(client.connecting).toBe(false)
                expect(elapsedMs < 2_000L).toBe(true)
                peer
            } finally {
                if (accepted.isCompleted) {
                    accepted.await().destroy()
                }
                tcpServer.close().await()
            }
            expect(heldSocket).toBeNotNull()
        }
    }

    it("TLSSocket.end() and shutdownWrite() return promptly without blocking KNodeEventLoop.default") {
        val (certPem, keyPem) = generateSelfSignedRsaCertSuspend("localhost")
        runOnDefaultLoopNoManualRun(timeoutMs = 15_000L) {
            val heldLock = KNodePlatformLock()
            val heldSockets = mutableListOf<com.nexustools.knode.api.KNodeNetSocket>()
            val server = KNodeTls.createServer(
                KNodeTlsOptions(
                    cert = KNodeBuffer.from(certPem),
                    key = KNodeBuffer.from(keyPem),
                    allowHalfOpen = true
                )
            ) { socket ->
                heldLock.withLock { heldSockets.add(socket) }
                socket.onError { }
            }
            val listenPort = CompletableDeferred<Int>()
            server.onError { err ->
                if (!listenPort.isCompleted) listenPort.completeExceptionally(err)
            }
            server.listen(0, "127.0.0.1") {
                listenPort.complete(server.address()!!.port)
            }
            val port = listenPort.await()

            try {
                val endPromiseDeferred = CompletableDeferred<Pair<Long, KNodePromise<Unit>>>()
                val client = TLSSocket(allowHalfOpen = true)
                client.onError { err ->
                    if (!endPromiseDeferred.isCompleted) endPromiseDeferred.completeExceptionally(err)
                }
                client.connectTls(
                    KNodeTlsConnectOptions(
                        port = port,
                        host = "127.0.0.1",
                        servername = "localhost",
                        ca = listOf(KNodeBuffer.from(certPem)),
                        rejectUnauthorized = true
                    )
                ) {
                    val t0 = KNodeEventLoop.current().hook.currentTimeMillis()
                    val promise = client.end()
                    val elapsedMs = KNodeEventLoop.current().hook.currentTimeMillis() - t0
                    if (!endPromiseDeferred.isCompleted) {
                        endPromiseDeferred.complete(elapsedMs to promise)
                    }
                }

                val (endCallElapsedMs, endPromise) = endPromiseDeferred.await()
                expect(endCallElapsedMs < 500L).toBe(true)
                endPromise.await()
                expect(client.isFinished).toBe(true)
                client.destroy()

                // Direct shutdownWrite() invocation on KNodeEventLoop.default must not block.
                val rawConn = async {
                    PlatformTls.connectTls(
                        KNodeTlsConnectOptions(
                            port = port,
                            host = "127.0.0.1",
                            servername = "localhost",
                            ca = listOf(KNodeBuffer.from(certPem)),
                            rejectUnauthorized = true
                        )
                    )
                }.await()
                try {
                    val directShutdownElapsed = CompletableDeferred<Long>()
                    KNodeEventLoop.default.enqueuePendingCallback {
                        val t0 = KNodeEventLoop.default.hook.currentTimeMillis()
                        rawConn.shutdownWrite()
                        val elapsed = KNodeEventLoop.default.hook.currentTimeMillis() - t0
                        if (!directShutdownElapsed.isCompleted) {
                            directShutdownElapsed.complete(elapsed)
                        }
                    }
                    expect(directShutdownElapsed.await() < 500L).toBe(true)
                } finally {
                    rawConn.close()
                }
            } finally {
                val snapshot = heldLock.withLock { heldSockets.toList() }
                for (s in snapshot) {
                    s.destroy()
                }
                server.close().await()
            }
        }
    }

    it("TLSSocket covers queued writes, socket options, inactivity timeout, address, destroy error, and close") {
        val (certPem, keyPem) = generateSelfSignedRsaCertSuspend("localhost")
        runOnDefaultLoopNoManualRun(timeoutMs = 15_000L) {
            val serverSockets = mutableListOf<KNodeNetSocket>()
            val serverReceived = CompletableDeferred<String>()
            val server = KNodeTls.createServer(
                KNodeTlsOptions(
                    cert = KNodeBuffer.from(certPem),
                    key = KNodeBuffer.from(keyPem),
                    allowHalfOpen = true
                )
            ) { s ->
                serverSockets.add(s)
                val acc = StringBuilder()
                s.onData { chunk ->
                    acc.append(chunk.toString())
                    if (acc.toString() == "queued-1|queued-2" && !serverReceived.isCompleted) {
                        serverReceived.complete(acc.toString())
                    }
                }
                s.onError { }
            }
            val listenPort = CompletableDeferred<Int>()
            server.onError { err ->
                if (!listenPort.isCompleted) listenPort.completeExceptionally(err)
            }
            server.listen(0, "127.0.0.1") {
                listenPort.complete(server.address()!!.port)
            }
            val port = listenPort.await()

            try {
                // 1. Pre-connect queued writes flushed on secureConnect, plus metadata/options/timeout/closeSocket
                val client = TLSSocket(allowHalfOpen = true)
                expect(client.address()).toBeNull()
                expect(client.authorized).toBe(false)
                expect(client.authorizationError).toBeNull()
                expect(client.getPeerCertificate(false)).toBeNull()
                expect(client.getProtocol()).toBeNull()
                expect(client.getCipher()).toBeNull()

                val connected = CompletableDeferred<Unit>()
                val timedOut = CompletableDeferred<Unit>()
                client.onConnect { }
                client.onLookup { _, _, _, _ -> }
                client.onError { err ->
                    if (!connected.isCompleted) connected.completeExceptionally(err)
                }
                client.onTimeout {
                    if (!timedOut.isCompleted) timedOut.complete(Unit)
                }
                client.connectTls(
                    KNodeTlsConnectOptions(
                        port = port,
                        host = "127.0.0.1",
                        servername = "localhost",
                        ca = listOf(KNodeBuffer.from(certPem)),
                        rejectUnauthorized = true,
                        timeoutMs = 5_000L
                    )
                ) {
                    if (!connected.isCompleted) connected.complete(Unit)
                }
                // Write while handshake is still in progress to exercise pendingWrites queue + onTlsConnected flush
                client.write(KNodeBuffer.from("queued-1|"))
                client.write(KNodeBuffer.from("queued-2"))
                connected.await()

                expect(client.address()?.port).toBe(client.localPort)
                expect(client.getProtocol()).toBeNotNull()
                expect(client.getCipher()).toBeNotNull()
                expect(client.getPeerCertificate(false)?.subject?.get("CN")).toBe("localhost")
                client.setNoDelay(true)
                client.setKeepAlive(true, 1000L)
                client.unref()
                client.ref()
                // Arm short inactivity timeout without sending more traffic -> fires "timeout"
                var inlineTimeoutCb = false
                client.setTimeout(35L) { inlineTimeoutCb = true }
                timedOut.await()
                expect(inlineTimeoutCb).toBe(true)
                expect(serverReceived.await()).toBe("queued-1|queued-2")

                client.closeSocket()
                client.close().await()
                expect(client.destroyed).toBe(true)
                // Write after destroy throws ERR_STREAM_DESTROYED
                val postDestroyCode = try {
                    client.write(KNodeBuffer.from("after-destroy"))
                    null
                } catch (err: com.nexustools.knode.exception.KNodeException) {
                    err.code
                }
                expect(postDestroyCode).toBe("ERR_STREAM_DESTROYED")
                // Second connectTls after destroy is a no-op
                client.connectTls(KNodeTlsConnectOptions(port = port, host = "127.0.0.1"), null)

                // 2. destroy(customError) emits "error", triggers onClose, and rejects queued write
                val errClient = TLSSocket()
                val emittedErr = CompletableDeferred<String?>()
                errClient.onError { err ->
                    if (!emittedErr.isCompleted) {
                        emittedErr.complete((err as? com.nexustools.knode.exception.KNodeException)?.code)
                    }
                }
                // Connect using KNodeNetConnectOptions overload + connect(port, host) path sanity check
                errClient.connect(
                    com.nexustools.knode.model.KNodeNetConnectOptions(port = port, host = "127.0.0.1")
                )
                errClient.write(KNodeBuffer.from("pending-abort"))
                errClient.destroy(com.nexustools.knode.exception.KNodeException("manual", code = "ERR_TLS_MANUAL"))
                expect(emittedErr.await()).toBe("ERR_TLS_MANUAL")
            } finally {
                for (s in serverSockets) s.destroy()
                server.close().await()
            }
        }
    }

    it("TlsServer covers maxConnections, AbortSignal, secureConnection, bind failure, and listen idempotency") {
        val (certPem, keyPem) = generateSelfSignedRsaCertSuspend("localhost")
        runOnDefaultLoopNoManualRun(timeoutMs = 15_000L) {
            val opts = KNodeTlsOptions(cert = KNodeBuffer.from(certPem), key = KNodeBuffer.from(keyPem))

            // 1. Pre-aborted AbortSignal closes server without listening
            val preAbort = com.nexustools.knode.events.KNodeAbortController()
            preAbort.abort("already")
            val abortedClosed = CompletableDeferred<Unit>()
            val abortedServer = KNodeTls.createServer(opts, secureConnectionListener = null)
            abortedServer.onClose {
                if (!abortedClosed.isCompleted) abortedClosed.complete(Unit)
            }
            abortedServer.listen(
                com.nexustools.knode.model.KNodeNetListenOptions(
                    port = 0,
                    host = "127.0.0.1",
                    signal = preAbort.signal
                )
            )
            abortedClosed.await()
            expect(abortedServer.listening).toBe(false)
            expect(abortedServer.isDisposed).toBe(true)
            // listen() on closed server is a no-op
            abortedServer.listen(0, "127.0.0.1")

            // 2. maxConnections = 1, onSecureConnection, getConnections(), ref/unref, listen idempotency, live AbortSignal
            val liveAbort = com.nexustools.knode.events.KNodeAbortController()
            var secureCount = 0
            val firstAccepted = CompletableDeferred<KNodeTlsSocket>()
            val srv = TlsServer(opts)
            srv.maxConnections = 1
            srv.onSecureConnection { s ->
                secureCount++
                if (!firstAccepted.isCompleted) firstAccepted.complete(s)
            }
            val srvClosed = CompletableDeferred<Unit>()
            srv.onClose {
                if (!srvClosed.isCompleted) srvClosed.complete(Unit)
            }
            val srvListening = CompletableDeferred<Int>()
            srv.onError { err ->
                if (!srvListening.isCompleted) srvListening.completeExceptionally(err)
            }
            srv.listen(
                com.nexustools.knode.model.KNodeNetListenOptions(
                    port = 0,
                    host = "127.0.0.1",
                    exclusive = false,
                    signal = liveAbort.signal
                )
            ) {
                srvListening.complete(srv.address()!!.port)
            }
            val port = srvListening.await()
            // Duplicate listen while listening is a no-op; ref/unref exercise ref counter
            srv.listen(0, "127.0.0.1")
            srv.unref()
            srv.ref()

            val firstClient = KNodeTls.connect(
                KNodeTlsConnectOptions(
                    port = port,
                    host = "127.0.0.1",
                    servername = "localhost",
                    ca = listOf(KNodeBuffer.from(certPem)),
                    rejectUnauthorized = true
                )
            )
            firstClient.onError { }
            val srvConn1 = firstAccepted.await()
            srvConn1.onError { }
            expect(srv.getConnections().await()).toBe(1)

            // 2nd connection hits maxConnections = 1 and is closed immediately
            val secondClientClosed = CompletableDeferred<Unit>()
            val secondClient = KNodeTls.connect(
                KNodeTlsConnectOptions(
                    port = port,
                    host = "127.0.0.1",
                    servername = "localhost",
                    ca = listOf(KNodeBuffer.from(certPem)),
                    rejectUnauthorized = true
                )
            )
            secondClient.onError {
                if (!secondClientClosed.isCompleted) secondClientClosed.complete(Unit)
            }
            secondClient.onClose {
                if (!secondClientClosed.isCompleted) secondClientClosed.complete(Unit)
            }
            secondClient.onEnd {
                secondClient.destroy()
            }
            secondClientClosed.await()

            // Duplicate port bind failure emits "error" on second server
            val dupBindErr = CompletableDeferred<Throwable>()
            val dupSrv = KNodeTls.createServer(opts)
            dupSrv.onError { err ->
                if (!dupBindErr.isCompleted) dupBindErr.complete(err)
            }
            dupSrv.listen(port, "127.0.0.1")
            expect(dupBindErr.await()).toBeNotNull()
            dupSrv.close().await()

            firstClient.destroy()
            srvConn1.destroy()
            liveAbort.abort("stop")
            srvClosed.await()
            // Double close() is idempotent
            srv.close().await()
            expect(secureCount).toBe(1)
        }
    }
}
