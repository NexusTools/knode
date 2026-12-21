package com.nexustools.knode.modules.net

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeNetServerOptions

@JestSuite("SystemNetSocket")
val systemNetSocketSuite = jestSuite("SystemNetSocket") {
    it("writeChunk after destroy rejects with ERR_SOCKET_CLOSED") {
        val socket = object : Socket() {
            fun probeWrite(buf: KNodeBuffer) = writeChunk(buf)
        }
        socket.destroy()
        var closedWriteErr: KNodeException? = null
        val errLoop = KNodeEventLoop()
        val prevErrLoop = KNodeEventLoop.setCurrent(errLoop)
        try {
            errLoop.withCurrent {
                socket.probeWrite(KNodeBuffer.from("x")).catchError { err ->
                    closedWriteErr = err as? KNodeException
                    Unit
                }
            }
            errLoop.run()
        } finally {
            KNodeEventLoop.setCurrent(prevErrLoop)
        }
        expect(closedWriteErr?.code).toBe("ERR_SOCKET_CLOSED")
    }

    it("shutdownWrite after transport close completes cleanly without throwing") {
        val listener = PlatformNet.listenTcp(KNodeNetListenOptions(host = "127.0.0.1", port = 0))
        try {
            val port = listener.boundAddress.port
            val client = PlatformNet.connectTcp("127.0.0.1", port, KNodeNetConnectOptions(host = "127.0.0.1", port = port))
            val peer = listener.acceptNext()
            try {
                client.close()
                client.shutdownWrite()
                client.close()
            } finally {
                peer?.close()
            }
        } finally {
            listener.close()
        }
    }

    it("covers Server maxConnections AbortSignal errors and Socket options timeouts and queued failure") {
        val loop = KNodeEventLoop()
        val prev = KNodeEventLoop.setCurrent(loop)
        try {
            // 1. Pre-aborted server closes immediately
            val preAbort = KNodeAbortController().apply { abort() }
            val preAbortedServer = Server()
            preAbortedServer.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1", signal = preAbort.signal))
            expect(preAbortedServer.isDisposed).toBe(true)

            // 2. Live server with pauseOnConnect, noDelay, keepAlive, maxConnections, getConnections, EADDRINUSE
            val server = Server(
                KNodeNetServerOptions(
                    allowHalfOpen = false,
                    noDelay = true,
                    keepAlive = true,
                    keepAliveInitialDelayMs = 50L,
                    pauseOnConnect = true
                )
            )
            server.maxConnections = 1
            var port = 0
            var acceptedCount = 0
            var connCountSeen = -1
            var dupBindErr: Throwable? = null
            var clientTimeoutFired = false
            var clientEcho = ""
            var destroyedQueueErr: Throwable? = null
            val liveAbort = KNodeAbortController()

            loop.withCurrent {
                server.onConnection { srvSock ->
                    acceptedCount++
                    srvSock.setNoDelay(false)
                    srvSock.setKeepAlive(true, 100L)
                    srvSock.onData { chunk -> srvSock.write(chunk) }
                    srvSock.resume()
                    server.getConnections().then { cnt -> connCountSeen = cnt }
                }
                server.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1", signal = liveAbort.signal)) {
                    port = server.address()!!.port
                    server.unref().ref()

                    // Conflicting server on same port emits error
                    val conflict = Server()
                    conflict.onError { dupBindErr = it }
                    conflict.listen(KNodeNetListenOptions(port = port, host = "127.0.0.1", exclusive = true))

                    // First client exercises timeout callback, pause/resume, write(String), address()
                    val c1 = Socket()
                    c1.setTimeout(20L) { clientTimeoutFired = true }
                    c1.pause()
                    c1.connect(KNodeNetConnectOptions(port = port, host = "127.0.0.1")) {
                        c1.write(KNodeBuffer.from("ping-srv"))
                        c1.resume()
                    }
                    c1.onData { chunk ->
                        clientEcho += chunk.toString()
                        if (clientEcho.contains("ping-srv")) {
                            // Excess client hits maxConnections = 1 and is dropped
                            val c2 = Socket()
                            c2.onError { }
                            c2.onClose {
                                c1.destroy()
                                server.close()
                            }
                            c2.connect(KNodeNetConnectOptions(port = port, host = "127.0.0.1"))
                        }
                    }

                    // Socket destroyed with custom error rejects queued write
                    val failing = object : Socket() {
                        fun probeQueuedWrite(buf: KNodeBuffer) = writeChunk(buf)
                    }
                    failing.onError { }
                    failing.probeQueuedWrite(KNodeBuffer.from("queued")).catchError { err ->
                        destroyedQueueErr = err
                        Unit
                    }
                    failing.destroy(KNodeException("boom-destroy", code = "ERR_CUSTOM_DESTROY"))
                }
            }
            loop.run()

            expect(port > 0).toBe(true)
            expect(acceptedCount).toBe(1)
            expect(connCountSeen >= 1).toBe(true)
            expect(clientEcho).toBe("ping-srv")
            expect(clientTimeoutFired).toBe(true)
            expect(dupBindErr).toBeNotNull()
            expect((destroyedQueueErr as? KNodeException)?.code).toBe("ERR_CUSTOM_DESTROY")
            liveAbort.abort()
        } finally {
            KNodeEventLoop.setCurrent(prev)
        }
    }

    it("covers half-open client end, queued finalWrite, Socket connect overloads, and metadata") {
        val loop = KNodeEventLoop()
        val prev = KNodeEventLoop.setCurrent(loop)
        try {
            val server = Server(KNodeNetServerOptions(allowHalfOpen = true))
            var srvSaw = ""
            var clientSaw = ""
            var clientEnded = false
            var clientAddrPort: Int? = null
            var remoteHost: String? = null
            var remotePort: Int? = null
            var remoteFam: String? = null
            var connectRefusedErr: Throwable? = null

            loop.withCurrent {
                server.onConnection { srvSock ->
                    srvSock.onData { chunk -> srvSaw += chunk.toString() }
                    srvSock.onEnd {
                        srvSock.write(KNodeBuffer.from("reply:$srvSaw"))
                        srvSock.end()
                    }
                }
                server.listen(0, "127.0.0.1") {
                    val port = server.address()!!.port
                    val c = Socket(allowHalfOpen = true)
                    c.onLookup { _, _, _, _ -> }
                    c.onConnect {
                        clientAddrPort = c.address()?.port
                        remoteHost = c.remoteAddress
                        remotePort = c.remotePort
                        remoteFam = c.remoteFamily
                    }
                    c.connect(port, "127.0.0.1") {
                        c.write(KNodeBuffer.from("half-payload"))
                        // Flush end() right after write() while write is in flight / pending
                        c.end()
                    }
                    c.onData { chunk -> clientSaw += chunk.toString() }
                    c.onEnd {
                        clientEnded = true
                        c.close().then {
                            server.close()
                        }
                    }

                    // Connecting to a closed port emits error on Socket
                    val probePort = PlatformNet.listenTcp(KNodeNetListenOptions(host = "127.0.0.1", port = 0)).let {
                        val p = it.boundAddress.port
                        it.close()
                        p
                    }
                    val badClient = Socket()
                    badClient.onError { err -> connectRefusedErr = err }
                    badClient.connect(probePort, "127.0.0.1")
                }
            }
            loop.run()

            expect(srvSaw).toBe("half-payload")
            expect(clientSaw).toBe("reply:half-payload")
            expect(clientEnded).toBe(true)
            expect((clientAddrPort ?: 0) > 0).toBe(true)
            expect(remoteHost).toBe("127.0.0.1")
            expect((remotePort ?: 0) > 0).toBe(true)
            expect(remoteFam).toBe("IPv4")
            expect(connectRefusedErr).toBeNotNull()
        } finally {
            KNodeEventLoop.setCurrent(prev)
        }
    }

    it("handles rapid numeric IPv4 connect exchange mid-read destroy and explicit localAddress bind") {
        val loop = KNodeEventLoop()
        val prev = KNodeEventLoop.setCurrent(loop)
        try {
            val server = Server()
            var port = 0
            var completed = 0
            var unexpectedErrors = 0
            val totalIterations = 64

            loop.withCurrent {
                server.onConnection { srvSock ->
                    srvSock.onError { unexpectedErrors++ }
                    srvSock.onData { chunk ->
                        srvSock.write(chunk)
                    }
                }
                server.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1")) {
                    port = server.address()!!.port
                    fun runIteration(idx: Int) {
                        val c = Socket()
                        var sawReply = false
                        c.onError { unexpectedErrors++ }
                        c.onClose {
                            completed++
                            if (completed == totalIterations) {
                                server.close()
                            } else {
                                runIteration(idx + 1)
                            }
                        }
                        c.onData { chunk ->
                            if (!sawReply && chunk.toString().contains("iter:$idx")) {
                                sawReply = true
                                c.destroy()
                            }
                        }
                        c.connect(
                            KNodeNetConnectOptions(
                                port = port,
                                host = "127.0.0.1",
                                localAddress = "127.0.0.1",
                                localPort = 0
                            )
                        ) {
                            c.write(KNodeBuffer.from("iter:$idx"))
                        }
                    }
                    runIteration(0)
                }
            }
            loop.run()

            expect(port > 0).toBe(true)
            expect(completed).toBe(totalIterations)
            expect(unexpectedErrors).toBe(0)
        } finally {
            KNodeEventLoop.setCurrent(prev)
        }
    }
}
