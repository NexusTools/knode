package com.nexustools.knode.modules.tls

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.modules.net.KNodeNet
import com.nexustools.knode.modules.stream.Duplex
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeout

@JestSuite("KNodeTlsUpgrade")
val knodeTlsUpgradeSuite = jestSuite("KNodeTlsUpgrade") {
    afterEach {
        KNodeModuleRegistry.clear()
    }

    it("upgrades live TCP Duplex mid-stream (STARTTLS) or throws KNodeUnsupportedCapabilityException where unsupported") {
        KNodeModuleRegistry.registerProvider(KNodeTlsModuleProvider)
        val supported = try {
            KNodeTls.getCiphers()
            KNodeNet.isIP("127.0.0.1")
            true
        } catch (_: KNodeUnsupportedCapabilityException) {
            false
        } catch (_: KNodeModuleNotEnabledException) {
            false
        }
        if (!supported) {
            val dummyPair = createPipePair()
            var clientErr: Throwable? = null
            var serverErr: Throwable? = null
            try {
                KNodeTlsUpgrade.upgradeClient(
                    socket = dummyPair.first,
                    tlsOptions = KNodeTlsConnectOptions(host = "localhost", port = 443)
                ).catchError { err -> clientErr = err; dummyPair.first }.await()
            } catch (err: Throwable) {
                clientErr = err
            }
            try {
                KNodeTlsUpgrade.upgradeServer(
                    socket = dummyPair.second,
                    tlsOptions = KNodeTlsOptions()
                ).catchError { err -> serverErr = err; dummyPair.second }.await()
            } catch (err: Throwable) {
                serverErr = err
            }
            expect(clientErr is KNodeUnsupportedCapabilityException).toBe(true)
            expect(serverErr is KNodeUnsupportedCapabilityException).toBe(true)
            dummyPair.first.close()
            dummyPair.second.close()
            return@it
        }

        val (certPem, keyPem) = generateStarttlsCertSuspend("localhost")
        val reply = withTimeout(20_000L) {
            CoroutineScope(Dispatchers.Default).async {
                val prev = KNodeEventLoop.setCurrent(KNodeEventLoop.default)
                val serverDone = CompletableDeferred<Unit>()
                val server = KNodeNet.createServer { rawConn ->
                        rawConn.write("220 READY\n")
                        var rawBuf = ByteArray(0)
                        var upgraded = false
                        lateinit var dataDisp: com.nexustools.knode.io.KNodeDisposable
                        dataDisp = rawConn.onData { chunk ->
                            if (upgraded) return@onData
                            val chunkBytes = chunk.toByteArray()
                            rawBuf += chunkBytes
                            val nlIdx = rawBuf.indexOf('\n'.code.toByte())
                            if (nlIdx >= 0) {
                                upgraded = true
                                dataDisp.dispose()
                                val extra = rawBuf.copyOfRange(nlIdx + 1, rawBuf.size)
                                KNodeTlsUpgrade.upgradeServer(
                                    socket = rawConn,
                                    initialBufferedBytes = extra,
                                    tlsOptions = KNodeTlsOptions(
                                        cert = KNodeBuffer.from(certPem),
                                        key = KNodeBuffer.from(keyPem),
                                        alpnProtocols = listOf("http/1.1")
                                    )
                                ).then { tlsStream ->
                                    tlsStream.onData { appBuf ->
                                        tlsStream.write("tls-ok:${appBuf.toString()}")
                                        tlsStream.end()
                                    }
                                    tlsStream.onEnd {
                                        if (!serverDone.isCompleted) serverDone.complete(Unit)
                                    }
                                    tlsStream.onError { err ->
                                        if (!serverDone.isCompleted) serverDone.completeExceptionally(err)
                                    }
                                    Unit
                                }.catchError { err ->
                                    if (!serverDone.isCompleted) serverDone.completeExceptionally(err)
                                }
                            }
                        }
                    }
                try {
                    val portDeferred = CompletableDeferred<Int>()
                    server.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1")) {
                        portDeferred.complete(server.address()!!.port)
                    }
                    val port = portDeferred.await()

                    val readyDeferred = CompletableDeferred<Unit>()
                    val greeting = StringBuilder()
                    var clientUpgraded = false
                    val clientReady = CompletableDeferred<com.nexustools.knode.api.KNodeNetSocket>()
                    KNodeEventLoop.default.enqueuePendingCallback {
                        val c = KNodeNet.connect(KNodeNetConnectOptions(port = port, host = "127.0.0.1"))
                        lateinit var cDisp: com.nexustools.knode.io.KNodeDisposable
                        cDisp = c.onData { buf ->
                            if (clientUpgraded) return@onData
                            greeting.append(buf.toString())
                            if (greeting.toString().contains('\n')) {
                                clientUpgraded = true
                                cDisp.dispose()
                                if (!readyDeferred.isCompleted) readyDeferred.complete(Unit)
                            }
                        }
                        c.onError { err ->
                            if (!readyDeferred.isCompleted) readyDeferred.completeExceptionally(err)
                        }
                        clientReady.complete(c)
                    }
                    val client = clientReady.await()
                    readyDeferred.await()
                    client.write("STARTTLS\n")

                    val tlsClient = try {
                        KNodeTlsUpgrade.upgradeClient(
                            socket = client,
                            tlsOptions = KNodeTlsConnectOptions(
                                port = port,
                                host = "127.0.0.1",
                                servername = "localhost",
                                ca = listOf(KNodeBuffer.from(certPem)),
                                rejectUnauthorized = true,
                                alpnProtocols = listOf("http/1.1")
                            )
                        ).await()
                    } catch (err: KNodeUnsupportedCapabilityException) {
                        // Platform transport (e.g. Apple Network.framework) explicitly does not support mid-stream wrap
                        client.close()
                        return@async "UNSUPPORTED"
                    }

                    val responseBuf = StringBuilder()
                    val done = CompletableDeferred<String>()
                    tlsClient.onData { buf -> responseBuf.append(buf.toString()) }
                    tlsClient.onEnd {
                        if (!done.isCompleted) done.complete(responseBuf.toString())
                    }
                    tlsClient.onError { err ->
                        if (!done.isCompleted) done.completeExceptionally(err)
                    }
                    tlsClient.write("hello-starttls")
                    val clientEndDone = CompletableDeferred<Unit>()
                    tlsClient.end()
                        .then { if (!clientEndDone.isCompleted) clientEndDone.complete(Unit) }
                        .catchError { if (!clientEndDone.isCompleted) clientEndDone.complete(Unit) }
                    val out = done.await()
                    clientEndDone.await()
                    tlsClient.close().await()
                    serverDone.await()
                    out
                } finally {
                    server.close().await()
                    KNodeEventLoop.setCurrent(prev)
                }
            }.await()
        }

        if (reply != "UNSUPPORTED") {
            expect(reply).toBe("tls-ok:hello-starttls")
        }
    }
}

private fun createPipePair(): Pair<KNodeDuplex, KNodeDuplex> {
    lateinit var left: PipeDuplex
    lateinit var right: PipeDuplex
    left = PipeDuplex { chunk ->
        if (chunk == null) right.push(null) else right.push(chunk)
    }
    right = PipeDuplex { chunk ->
        if (chunk == null) left.push(null) else left.push(chunk)
    }
    return left to right
}

private class PipeDuplex(
    private val forward: (KNodeBuffer?) -> Unit
) : Duplex(KNodeStreamOptions(autoDestroy = false), allowHalfOpen = true) {
    override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
        forward(chunk)
        return KNodePromise.resolve(Unit)
    }

    override fun finalWrite(): KNodePromise<Unit> {
        forward(null)
        return KNodePromise.resolve(Unit)
    }
}

private suspend fun generateStarttlsCertSuspend(cn: String): Pair<String, String> =
    generateSelfSignedRsaCertSuspend(cn)
