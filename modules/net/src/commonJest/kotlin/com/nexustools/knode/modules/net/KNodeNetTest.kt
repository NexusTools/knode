package com.nexustools.knode.modules.net

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeNetServerOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeout

@JestSuite("KNodeNet")
val knodeNetSuite = jestSuite("KNodeNet") {
    afterEach {
        KNodeModuleRegistry.clear()
    }

    it("IP validation and registry provider match contract") {
        KNodeModuleRegistry.registerProvider(KNodeNetModuleProvider)
        expect(KNode.net).toBe(KNodeNet)
        expect(KNodeModuleRegistry.getOrLoad(KNodeModuleId.NET)).toBe(KNodeNet)
        expect(IpAddressValidator.isIP("127.0.0.1")).toBe(4)
        expect(IpAddressValidator.isIP("::1")).toBe(6)
        expect(IpAddressValidator.isIP("2001:db8::1")).toBe(6)
        expect(IpAddressValidator.isIP("::ffff:127.0.0.1")).toBe(6)
        expect(IpAddressValidator.isIP("fe80::1%eth0")).toBe(6)
        expect(IpAddressValidator.isIP("999.999.999.999")).toBe(0)
        expect(IpAddressValidator.isIP("01.02.03.04")).toBe(0)
        expect(IpAddressValidator.isIP("1::2::3")).toBe(0)
        expect(IpAddressValidator.isIP("fe80::1%")).toBe(0)
        expect(IpAddressValidator.isIP("")).toBe(0)
        expect(IpAddressValidator.isIPv4("192.168.1.1")).toBe(true)
        expect(IpAddressValidator.isIPv4("::1")).toBe(false)
        expect(IpAddressValidator.isIPv6("fe80::1")).toBe(true)
        expect(IpAddressValidator.isIPv6("127.0.0.1")).toBe(false)

        val ip4 = try {
            KNodeNet.isIP("127.0.0.1")
        } catch (_: KNodeUnsupportedCapabilityException) {
            return@it
        }
        expect(ip4).toBe(4)
        expect(KNodeNet.isIPv4("192.168.1.1")).toBe(true)
        expect(KNodeNet.isIPv6("fe80::1")).toBe(true)
    }

    it("TCP server and socket round-trip with options and metadata") {
        var echoed = ""
        var remoteAddr: String? = null
        var localPort: Int? = null
        var serverConnCount = -1
        val done = CompletableDeferred<Unit>()
        lateinit var server: com.nexustools.knode.api.KNodeNetServer
        server = try {
            KNodeNet.createServer { conn ->
                server.getConnections().then { cnt -> serverConnCount = cnt }
                conn.onData { buf ->
                    conn.write("echo:" + buf.toString())
                    conn.end()
                }
            }
        } catch (err: KNodeModuleNotEnabledException) {
            expect(err.moduleId).toBe(KNodeModuleId.NET)
            expect { KNodeNet.connect(12345, "127.0.0.1") }.toThrow(KNodeModuleNotEnabledException::class)
            return@it
        }
        server.onError { err ->
            if (!done.isCompleted) done.completeExceptionally(err)
        }
        server.onListening {
            val bound = server.address()
            expect(bound).toBeNotNull()
            expect(bound!!.port > 0).toBe(true)
            expect(server.listening).toBe(true)
            val client = KNodeNet.createConnection(bound.port, "127.0.0.1")
            client.onError { err ->
                if (!done.isCompleted) done.completeExceptionally(err)
            }
            client.onConnect {
                client.setNoDelay(true)
                client.setKeepAlive(true, 1000L)
                remoteAddr = client.remoteAddress
                localPort = client.localPort
                expect(client.address()).toBeNotNull()
                client.write("ping", KNodeBufferEncoding.UTF8)
            }
            client.onData { buf ->
                echoed += buf.toString()
            }
            client.onEnd {
                server.close()
                    .then { if (!done.isCompleted) done.complete(Unit) }
                    .catchError { err -> if (!done.isCompleted) done.completeExceptionally(err) }
            }
        }
        try {
            server.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1"))
            withTimeout(15_000L) { done.await() }
            expect(echoed).toBe("echo:ping")
            expect(remoteAddr).toBe("127.0.0.1")
            expect((localPort ?: 0) > 0).toBe(true)
            expect(serverConnCount).toBe(1)
        } finally {
            server.close()
        }
    }

    it("Socket supports pause/resume, timeout, allowHalfOpen, and lookup on localhost") {
        val probe = try {
            KNodeNet.createServer()
        } catch (err: KNodeModuleNotEnabledException) {
            expect(err.moduleId).toBe(KNodeModuleId.NET)
            return@it
        }
        probe.dispose()
        val (received, lookupHost, timedOut) = withTimeout(15_000L) {
            CoroutineScope(Dispatchers.Default).async {
                val prev = KNodeEventLoop.setCurrent(KNodeEventLoop.default)
                val server = KNodeNet.createServer(KNodeNetServerOptions(allowHalfOpen = true)) { conn ->
                    conn.onData { buf ->
                        conn.write("half:" + buf.toString())
                        conn.end()
                    }
                }
                try {
                    val listening = CompletableDeferred<Int>()
                    server.onError { err -> if (!listening.isCompleted) listening.completeExceptionally(err) }
                    server.listen(0, "127.0.0.1") { listening.complete(server.address()!!.port) }
                    val port = listening.await()

                    val done = CompletableDeferred<Triple<String, String?, Boolean>>()
                    val bufOut = StringBuilder()
                    var seenLookupHost: String? = null
                    var sawTimeout = false
                    val client = KNodeNet.connect(
                        KNodeNetConnectOptions(port = port, host = "localhost", family = 4, allowHalfOpen = true)
                    )
                    client.onLookup { _, _, _, host -> seenLookupHost = host }
                    client.setTimeout(25L) { sawTimeout = true }
                    client.onError { err -> if (!done.isCompleted) done.completeExceptionally(err) }
                    client.onData { bufOut.append(it.toString()) }
                    client.onEnd {
                        client.destroy()
                        if (!done.isCompleted) done.complete(Triple(bufOut.toString(), seenLookupHost, sawTimeout))
                    }
                    client.onConnect {
                        client.pause()
                        client.write("one")
                        client.end()
                        KNodeEventLoop.default.setTimeout(40L) {
                            client.resume()
                        }
                    }
                    done.await()
                } finally {
                    server.close().await()
                    KNodeEventLoop.setCurrent(prev)
                }
            }.await()
        }

        expect(received).toBe("half:one")
        expect(lookupHost).toBe("localhost")
        expect(timedOut).toBe(true)
    }

    it("Server maxConnections and AbortSignal close server cleanly") {
        val probe = try {
            KNodeNet.createServer()
        } catch (err: KNodeModuleNotEnabledException) {
            expect(err.moduleId).toBe(KNodeModuleId.NET)
            return@it
        }
        probe.dispose()
        val (acceptedCount, abortedClosed) = withTimeout(15_000L) {
            CoroutineScope(Dispatchers.Default).async {
                val prev = KNodeEventLoop.setCurrent(KNodeEventLoop.default)
                val abortCtrl = KNodeAbortController()
                var accepted = 0
                val firstHold = CompletableDeferred<Unit>()
                val server = KNodeNet.createServer { conn ->
                    accepted++
                    conn.onData { }
                    firstHold.complete(Unit)
                }
                server.maxConnections = 1
                try {
                    val listening = CompletableDeferred<Int>()
                    server.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1", signal = abortCtrl.signal)) {
                        listening.complete(server.address()!!.port)
                    }
                    val port = listening.await()

                    val c1 = KNodeNet.connect(port, "127.0.0.1")
                    c1.onError { }
                    firstHold.await()

                    val c2Closed = CompletableDeferred<Unit>()
                    val c2 = KNodeNet.connect(port, "127.0.0.1")
                    c2.onClose { if (!c2Closed.isCompleted) c2Closed.complete(Unit) }
                    c2.onError { if (!c2Closed.isCompleted) c2Closed.complete(Unit) }
                    c2Closed.await()

                    c1.destroy()
                    val serverClosed = CompletableDeferred<Unit>()
                    server.onClose { if (!serverClosed.isCompleted) serverClosed.complete(Unit) }
                    abortCtrl.abort()
                    serverClosed.await()
                    accepted to server.isDisposed
                } finally {
                    server.close().await()
                    KNodeEventLoop.setCurrent(prev)
                }
            }.await()
        }

        expect(acceptedCount).toBe(1)
        expect(abortedClosed).toBe(true)
    }

    it("TCP loopback echo completes in Dispatchers.Default coroutine on KNodeEventLoop.default without manual loop.run()") {
        val probe = try {
            KNodeNet.createServer()
        } catch (err: KNodeModuleNotEnabledException) {
            expect(err.moduleId).toBe(KNodeModuleId.NET)
            expect { KNodeNet.connect(12345, "127.0.0.1") }.toThrow(KNodeModuleNotEnabledException::class)
            return@it
        }
        probe.dispose()
        val echoed = withTimeout(15_000L) {
            CoroutineScope(Dispatchers.Default).async {
                val prev = KNodeEventLoop.setCurrent(KNodeEventLoop.default)
                val server = KNodeNet.createServer { conn ->
                    conn.onData { buf ->
                        conn.write("auto:" + buf.toString())
                        conn.end()
                    }
                }
                try {
                    val listening = CompletableDeferred<Int>()
                    server.onError { err ->
                        if (!listening.isCompleted) listening.completeExceptionally(err)
                    }
                    server.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1")) {
                        val port = server.address()!!.port
                        listening.complete(port)
                    }
                    val port = listening.await()

                    val received = StringBuilder()
                    val finished = CompletableDeferred<String>()
                    KNodeEventLoop.default.enqueuePendingCallback {
                        val client = KNodeNet.connect(KNodeNetConnectOptions(port = port, host = "127.0.0.1"))
                        client.onError { err ->
                            if (!finished.isCompleted) finished.completeExceptionally(err)
                        }
                        client.onConnect {
                            client.write("coroutine-ping", KNodeBufferEncoding.UTF8)
                        }
                        client.onData { buf ->
                            received.append(buf.toString())
                        }
                        client.onEnd {
                            if (!finished.isCompleted) finished.complete(received.toString())
                        }
                    }
                    finished.await()
                } finally {
                    server.close().await()
                    KNodeEventLoop.setCurrent(prev)
                }
            }.await()
        }

        expect(echoed).toBe("auto:coroutine-ping")
    }

    it("connection refused emits error promptly without manual loop.run()") {
        val probe0 = try {
            KNodeNet.createServer()
        } catch (err: KNodeModuleNotEnabledException) {
            expect(err.moduleId).toBe(KNodeModuleId.NET)
            expect { KNodeNet.connect(12345, "127.0.0.1") }.toThrow(KNodeModuleNotEnabledException::class)
            return@it
        }
        probe0.dispose()
        val error = withTimeout(15_000L) {
            CoroutineScope(Dispatchers.Default).async {
                val prev = KNodeEventLoop.setCurrent(KNodeEventLoop.default)
                try {
                    val probe = KNodeNet.createServer()
                    val boundPort = CompletableDeferred<Int>()
                    probe.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1")) {
                        boundPort.complete(probe.address()!!.port)
                    }
                    val unusedPort = boundPort.await()
                    probe.close().await()

                    val errDeferred = CompletableDeferred<Throwable>()
                    KNodeEventLoop.default.enqueuePendingCallback {
                        val client = KNodeNet.connect(KNodeNetConnectOptions(port = unusedPort, host = "127.0.0.1"))
                        client.onError { err ->
                            if (!errDeferred.isCompleted) errDeferred.complete(err)
                        }
                        client.onConnect {
                            if (!errDeferred.isCompleted) {
                                errDeferred.completeExceptionally(IllegalStateException("Unexpectedly connected to closed port $unusedPort"))
                            }
                        }
                    }
                    errDeferred.await()
                } finally {
                    KNodeEventLoop.setCurrent(prev)
                }
            }.await()
        }

        expect(error).toBeNotNull()
    }

    it("Socket and Server metadata, options, localAddress, ref/unref, createConnection, and error paths work") {
        val probe0 = try {
            KNodeNet.createServer()
        } catch (err: KNodeModuleNotEnabledException) {
            expect(err.moduleId).toBe(KNodeModuleId.NET)
            return@it
        }
        probe0.dispose()
        val (connInfo, writeAfterDestroyOk, conflictErr, lookupErrSeen) = withTimeout(15_000L) {
            CoroutineScope(Dispatchers.Default).async {
                val prev = KNodeEventLoop.setCurrent(KNodeEventLoop.default)
                val server = KNodeNet.createServer()
                try {
                    val listening = CompletableDeferred<Int>()
                    server.onError { err -> if (!listening.isCompleted) listening.completeExceptionally(err) }
                    server.onConnection { srvSock ->
                        srvSock.onData { chunk ->
                            srvSock.write(chunk)
                            srvSock.end()
                        }
                    }
                    server.listen(0, "127.0.0.1") {
                        listening.complete(server.address()!!.port)
                    }
                    val port = listening.await()
                    expect(server.listening).toBe(true)
                    expect(server.getConnections().await()).toBe(0)
                    // Repeated listen is a no-op; ref/unref toggle cleanly while listening
                    server.listen(port, "127.0.0.1")
                    server.unref().ref()

                    // Listen conflict emits error event
                    val conflictServer = KNodeNet.createServer()
                    val conflictDeferred = CompletableDeferred<Throwable>()
                    conflictServer.onError { err ->
                        if (!conflictDeferred.isCompleted) conflictDeferred.complete(err)
                    }
                    conflictServer.listen(KNodeNetListenOptions(port = port, host = "127.0.0.1", exclusive = true))
                    val conflict = conflictDeferred.await()
                    conflictServer.dispose()

                    // Pre-aborted AbortSignal closes server immediately
                    val preAborted = KNodeAbortController()
                    preAborted.abort()
                    val sigServer = KNodeNet.createServer()
                    sigServer.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1", signal = preAborted.signal))
                    sigServer.dispose()

                    // Connect using localAddress/localPort/timeoutMs and createConnection(options)
                    val client = KNodeNet.createConnection(
                        KNodeNetConnectOptions(
                            port = port,
                            host = "127.0.0.1",
                            localAddress = "127.0.0.1",
                            localPort = 0,
                            timeoutMs = 2000L
                        )
                    )
                    val connectedMeta = CompletableDeferred<List<Any?>>()
                    val echoOut = StringBuilder()
                    val ended = CompletableDeferred<Unit>()
                    client.onError { err ->
                        if (!connectedMeta.isCompleted) connectedMeta.completeExceptionally(err)
                        if (!ended.isCompleted) ended.completeExceptionally(err)
                    }
                    client.onConnect {
                        client.onData { echoOut.append(it.toString()) }
                        client.onEnd { ended.complete(Unit) }
                        client.setNoDelay(true)
                        client.setKeepAlive(true, 1000L)
                        client.unref().ref()
                        connectedMeta.complete(
                            listOf(
                                client.localAddress,
                                client.localPort,
                                client.remoteAddress,
                                client.remotePort,
                                client.remoteFamily,
                                client.connecting,
                                client.destroyed
                            )
                        )
                        client.write("meta")
                    }

                    val meta = connectedMeta.await()
                    ended.await()
                    client.close().await()
                    expect(client.destroyed).toBe(true)
                    // Second connect/write after destroy
                    client.onError { }
                    client.connect(KNodeNetConnectOptions(port = port, host = "127.0.0.1"))
                    val writeRejectedAfterDestroy = try {
                        !client.write(KNodeBuffer.from("late"))
                    } catch (err: Throwable) {
                        err is KNodeException && err.code == "ERR_STREAM_DESTROYED"
                    }

                    // Lookup error on invalid hostname (attach listeners on a paused loop to avoid races)
                    var badHostErr: Throwable? = null
                    val lookupErrLoop = KNodeEventLoop()
                    val prevLookupLoop = KNodeEventLoop.setCurrent(lookupErrLoop)
                    try {
                        lookupErrLoop.withCurrent {
                            val badHostClient = KNodeNet.connect(KNodeNetConnectOptions(port = 80, host = "nonexistent.invalid"))
                            badHostClient.onLookup { err, _, _, _ ->
                                if (err != null && badHostErr == null) badHostErr = err
                            }
                            badHostClient.onError { err ->
                                if (badHostErr == null) badHostErr = err
                            }
                        }
                        lookupErrLoop.run()
                    } finally {
                        KNodeEventLoop.setCurrent(prevLookupLoop)
                    }
                    val resolvedBadHostErr = badHostErr ?: error("Expected lookup error for invalid hostname")

                    // Verify createConnection(port, host, listener) helper overload on KNodeNet;
                    // register onData/onEnd inside the connect listener before writing so no echo is missed.
                    val helperDone = CompletableDeferred<String>()
                    val helperEcho = StringBuilder()
                    lateinit var helperClient: com.nexustools.knode.api.KNodeNetSocket
                    helperClient = KNodeNet.createConnection(port, "127.0.0.1") {
                        helperClient.onData { helperEcho.append(it.toString()) }
                        helperClient.onEnd {
                            helperClient.destroy()
                            if (!helperDone.isCompleted) helperDone.complete(helperEcho.toString())
                        }
                        helperClient.write("helper")
                    }
                    helperClient.onError { err ->
                        if (!helperDone.isCompleted) helperDone.completeExceptionally(err)
                    }
                    expect(helperDone.await()).toBe("helper")

                    listOf(
                        meta + listOf(echoOut.toString()),
                        writeRejectedAfterDestroy,
                        conflict,
                        resolvedBadHostErr
                    )
                } finally {
                    server.close().await()
                    KNodeEventLoop.setCurrent(prev)
                }
            }.await()
        }

        @Suppress("UNCHECKED_CAST")
        val metaList = connInfo as List<Any?>
        expect(metaList[0]).toBe("127.0.0.1")
        expect((metaList[1] as Int) > 0).toBe(true)
        expect(metaList[2]).toBe("127.0.0.1")
        expect((metaList[3] as Int) > 0).toBe(true)
        expect(metaList[4]).toBe("IPv4")
        expect(metaList[5]).toBe(false)
        expect(metaList[6]).toBe(false)
        expect(metaList[7]).toBe("meta")
        expect(writeAfterDestroyOk).toBe(true)
        expect(conflictErr).toBeNotNull()
        expect(lookupErrSeen).toBeNotNull()
    }
}
