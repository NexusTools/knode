package com.nexustools.knode.modules.tls

import com.nexustools.knode.KNode
import com.nexustools.knode.api.KNodeTlsSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.modules.net.KNodeNet
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeout

@JestSuite("KNodeTls")
val knodeTlsSuite = jestSuite("KNodeTls") {
    afterEach {
        KNodeModuleRegistry.clear()
    }

    it("PemCertParser extracts PEM blocks, private keys, and decodes X509 metadata") {
        val (certPem, keyPem) = generateSelfSignedRsaCertSuspend("pem-test.local")
        val blocks = PemCertParser.extractPemBlocks(certPem.encodeToByteArray(), "CERTIFICATE")
        expect(blocks.size).toBe(1)
        expect(PemCertParser.extractPemBlocks(certPem.encodeToByteArray(), "OTHER").size).toBe(0)

        // Raw DER fallback
        val der = blocks.first()
        expect(PemCertParser.extractPemBlocks(der).size).toBe(1)

        val keyInfo = PemCertParser.extractPrivateKeyDer(keyPem.encodeToByteArray())
        expect(keyInfo).toBeNotNull()
        expect(PemCertParser.extractPrivateKeyDer("invalid".encodeToByteArray())).toBeNull()
        val rsaWrapped = PemCertParser.wrapRsaPkcs1InPkcs8(byteArrayOf(0x30, 0x00))
        expect(rsaWrapped[0]).toBe(0x30.toByte())

        val detailed = PemCertParser.decodePeerCertificateDer(der, detailed = true)
        expect(detailed.subject["CN"]).toBe("pem-test.local")
        expect(detailed.issuer["CN"]).toBe("pem-test.local")
        expect(detailed.validFrom).toBe("250101000000Z")
        expect(detailed.validTo).toBe("350101000000Z")
        expect(detailed.subjectAltName?.contains("DNS:pem-test.local")).toBe(true)
        expect(detailed.raw).toBeNotNull()

        val summary = PemCertParser.decodePeerCertificateDer(der, detailed = false)
        expect(summary.raw).toBeNull()
    }

    it("loopback TLS server and client exchange encrypted data with ALPN, cipher, and cert") {
        KNodeModuleRegistry.registerProvider(KNodeTlsModuleProvider)
        expect(KNode.tls).toBe(KNodeTls)
        expect(KNode.isModuleLoaded(KNodeModuleId.TLS)).toBe(true)

        if (KNodeTls.resolveBackend() == null) {
            expect { KNodeTls.getCiphers() }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { KNodeTls.createSecureContext(KNodeTlsOptions()) }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { KNodeTls.createServer(KNodeTlsOptions()) }.toThrow(KNodeUnsupportedCapabilityException::class)
            return@it
        }

        expect(KNodeTls.getCiphers().isNotEmpty()).toBe(true)
        val ctx = KNodeTls.createSecureContext(KNodeTlsOptions())
        ctx.dispose()

        val (certPem, keyPem) = generateSelfSignedRsaCertSuspend("localhost")
        val server = KNodeTls.createServer(
            KNodeTlsOptions(
                cert = KNodeBuffer.from(certPem),
                key = KNodeBuffer.from(keyPem),
                alpnProtocols = listOf("h2", "http/1.1")
            )
        ) { socket ->
            socket.onData { buf ->
                socket.write(KNodeBuffer.from("tls-echo:${buf.toString()}"))
                socket.end()
            }
        }

        var response = ""
        var peerCn: String? = null
        var negotiatedProto: String? = null
        var tlsVersion: String? = null
        var cipherName: String? = null
        var authorized = false
        var encrypted = false
        val done = CompletableDeferred<Unit>()

        server.onError { err ->
            if (!done.isCompleted) done.completeExceptionally(err)
        }
        server.listen(0, "127.0.0.1") {
            val port = server.address()!!.port
            lateinit var client: KNodeTlsSocket
            client = KNodeTls.connect(
                KNodeTlsConnectOptions(
                    port = port,
                    host = "127.0.0.1",
                    servername = "localhost",
                    ca = listOf(KNodeBuffer.from(certPem)),
                    rejectUnauthorized = true,
                    alpnProtocols = listOf("http/1.1")
                )
            ) {
                encrypted = client.encrypted
                authorized = client.authorized
                tlsVersion = client.getProtocol()
                cipherName = client.getCipher()
                peerCn = client.getPeerCertificate(detailed = true)?.subject?.get("CN")
                negotiatedProto = client.alpnProtocol
                client.setNoDelay(true)
                client.setKeepAlive(true, 1000L)
                client.unref().ref()
                client.write(KNodeBuffer.from("hello-tls"))
            }
            client.onData { chunk -> response += chunk.toString() }
            client.onEnd {
                client.destroy()
                server.close()
                    .then { if (!done.isCompleted) done.complete(Unit) }
                    .catchError { err -> if (!done.isCompleted) done.completeExceptionally(err) }
            }
            client.onError { err ->
                client.destroy()
                server.close()
                if (!done.isCompleted) done.completeExceptionally(err)
            }
        }

        try {
            withTimeout(15_000L) { done.await() }
        } finally {
            server.close()
        }

        expect(response).toBe("tls-echo:hello-tls")
        expect(peerCn).toBe("localhost")
        expect(negotiatedProto).toBeNotNull()
        expect(encrypted).toBe(true)
        expect(authorized).toBe(true)
        expect(tlsVersion).toBeNotNull()
        expect(cipherName).toBeNotNull()
    }

    it("TlsServer emits tlsClientError on invalid non-TLS handshake and supports rejectUnauthorized=false") {
        if (KNodeTls.resolveBackend() == null) {
            expect { KNodeTls.createServer(KNodeTlsOptions()) }.toThrow(KNodeUnsupportedCapabilityException::class)
            return@it
        }
        val (certPem, keyPem) = generateSelfSignedRsaCertSuspend("localhost")
        val (clientErrSeen, insecureResp) = runOnDefaultLoopNoManualRun {
            val server = KNodeTls.createServer(
                KNodeTlsOptions(
                    cert = KNodeBuffer.from(certPem),
                    key = KNodeBuffer.from(keyPem)
                )
            ) { socket ->
                socket.onData { buf ->
                    socket.write(KNodeBuffer.from("ok:${buf.toString()}"))
                    socket.end()
                }
            }
            val tlsClientErrDeferred = CompletableDeferred<Throwable>()
            (server as TlsServer).on("tlsClientError") { args ->
                val err = args.firstOrNull() as? Throwable ?: IllegalStateException("tlsClientError")
                if (!tlsClientErrDeferred.isCompleted) tlsClientErrDeferred.complete(err)
            }
            try {
                val listening = CompletableDeferred<Int>()
                server.listen(0, "127.0.0.1") { listening.complete(server.address()!!.port) }
                val port = listening.await()

                // Send plain garbage over raw TCP to trigger tlsClientError
                lateinit var rawClient: com.nexustools.knode.api.KNodeNetSocket
                rawClient = KNodeNet.connect(port, "127.0.0.1") {
                    rawClient.write(KNodeBuffer.from("NOT-A-TLS-CLIENT-HELLO\r\n\r\n"))
                    rawClient.end()
                }
                rawClient.onError { }
                val handshakeErr = tlsClientErrDeferred.await()
                rawClient.destroy()

                // Connect with rejectUnauthorized = false on self-signed cert
                val done = CompletableDeferred<String>()
                val sb = StringBuilder()
                lateinit var tlsClient: KNodeTlsSocket
                tlsClient = KNodeTls.connect(
                    KNodeTlsConnectOptions(
                        port = port,
                        host = "127.0.0.1",
                        servername = "localhost",
                        ca = emptyList(),
                        rejectUnauthorized = false
                    )
                ) {
                    tlsClient.write(KNodeBuffer.from("insecure-ok"))
                }
                tlsClient.onData { sb.append(it.toString()) }
                tlsClient.onEnd {
                    tlsClient.destroy()
                    if (!done.isCompleted) done.complete(sb.toString())
                }
                tlsClient.onError { err ->
                    tlsClient.destroy()
                    if (!done.isCompleted) done.completeExceptionally(err)
                }
                (handshakeErr.message != null || handshakeErr::class.simpleName != null) to done.await()
            } finally {
                server.close().await()
            }
        }

        expect(clientErrSeen).toBe(true)
        expect(insecureResp).toBe("ok:insecure-ok")
    }

    it("coroutine TLS loopback exchanges data on KNodeEventLoop.default without manual loop.run()") {
        if (KNodeTls.resolveBackend() == null) {
            expect { KNodeTls.getCiphers() }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { KNodeTls.createSecureContext(KNodeTlsOptions()) }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { KNodeTls.createServer(KNodeTlsOptions()) }.toThrow(KNodeUnsupportedCapabilityException::class)
            return@it
        }
        val (certPem, keyPem) = generateSelfSignedRsaCertSuspend("localhost")
        val (echoed, peerCn) = runOnDefaultLoopNoManualRun {
            val server = KNodeTls.createServer(
                KNodeTlsOptions(
                    cert = KNodeBuffer.from(certPem),
                    key = KNodeBuffer.from(keyPem),
                    alpnProtocols = listOf("http/1.1")
                )
            ) { socket ->
                socket.onData { buf ->
                    socket.write(KNodeBuffer.from("tls-coro:${buf.toString()}"))
                    socket.end()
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

                val finished = CompletableDeferred<Pair<String, String?>>()
                val received = StringBuilder()
                var cn: String? = null
                lateinit var client: KNodeTlsSocket
                client = KNodeTls.connect(
                    KNodeTlsConnectOptions(
                        port = port,
                        host = "127.0.0.1",
                        servername = "localhost",
                        ca = listOf(KNodeBuffer.from(certPem)),
                        rejectUnauthorized = true,
                        alpnProtocols = listOf("http/1.1")
                    )
                ) {
                    cn = client.getPeerCertificate(detailed = true)?.subject?.get("CN")
                    client.write(KNodeBuffer.from("hello-coro"))
                }
                client.onData { chunk -> received.append(chunk.toString()) }
                client.onEnd {
                    client.destroy()
                    if (!finished.isCompleted) finished.complete(received.toString() to cn)
                }
                client.onError { err ->
                    client.destroy()
                    if (!finished.isCompleted) finished.completeExceptionally(err)
                }
                finished.await()
            } finally {
                server.close().await()
            }
        }

        expect(echoed).toBe("tls-coro:hello-coro")
        expect(peerCn).toBe("localhost")
    }

    it("rejects untrusted self-signed certificate when rejectUnauthorized is true without custom CA") {
        if (KNodeTls.resolveBackend() == null) {
            expect { KNodeTls.getCiphers() }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { KNodeTls.createSecureContext(KNodeTlsOptions()) }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { KNodeTls.createServer(KNodeTlsOptions()) }.toThrow(KNodeUnsupportedCapabilityException::class)
            return@it
        }
        val (certPem, keyPem) = generateSelfSignedRsaCertSuspend("localhost")
        val rejectionError = runOnDefaultLoopNoManualRun {
            val server = KNodeTls.createServer(
                KNodeTlsOptions(
                    cert = KNodeBuffer.from(certPem),
                    key = KNodeBuffer.from(keyPem)
                )
            ) { socket ->
                socket.onError { socket.destroy() }
            }
            try {
                val listening = CompletableDeferred<Int>()
                server.listen(0, "127.0.0.1") {
                    listening.complete(server.address()!!.port)
                }
                val port = listening.await()

                val errDeferred = CompletableDeferred<Throwable>()
                lateinit var client: KNodeTlsSocket
                client = KNodeTls.connect(
                    KNodeTlsConnectOptions(
                        port = port,
                        host = "127.0.0.1",
                        servername = "localhost",
                        ca = emptyList(),
                        rejectUnauthorized = true
                    )
                ) {
                    client.destroy()
                    if (!errDeferred.isCompleted) {
                        errDeferred.completeExceptionally(IllegalStateException("Expected untrusted cert rejection"))
                    }
                }
                client.onError { err ->
                    client.destroy()
                    if (!errDeferred.isCompleted) errDeferred.complete(err)
                }
                errDeferred.await()
            } finally {
                server.close().await()
            }
        }

        expect(rejectionError).toBeNotNull()
    }

    it("allowHalfOpen preserves incoming read stream after client end() / shutdownWrite()") {
        val backend = KNodeTls.resolveBackend()
        if (backend == null) {
            expect { KNodeTls.createServer(KNodeTlsOptions()) }.toThrow(KNodeUnsupportedCapabilityException::class)
            return@it
        }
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
                        socket.end()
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
                val buf = StringBuilder()
                val client = TLSSocket(allowHalfOpen = true).attachBackend(backend)
                client.onData { chunk -> buf.append(chunk.toString()) }
                client.onEnd {
                    client.destroy()
                    if (!done.isCompleted) done.complete(buf.toString())
                }
                client.onError { err ->
                    client.destroy()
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
                }
                done.await()
            } finally {
                server.close().await()
            }
        }

        expect(received).toBe("part1:half:part2")
    }

    it("covers PemCertParser formats, extra CA registration, ALPN/version bounds, server tlsClientError, and TLSSocket metadata") {
        // PemCertParser DER fallback, malformed keys, RSA PKCS#1 wrapping, EC label, and rich X.509 attributes
        val sampleDer = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x01)
        expect(PemCertParser.extractPemBlocks(sampleDer).size).toBe(1)
        expect(PemCertParser.extractPrivateKeyDer(sampleDer)?.first).toBe("PKCS8")
        expect(PemCertParser.extractPrivateKeyDer("plain text".encodeToByteArray())).toBeNull()
        expect(PemCertParser.extractPrivateKeyDer("-----BEGIN PRIVATE KEY".encodeToByteArray())).toBeNull()
        expect(PemCertParser.extractPrivateKeyDer("-----BEGIN PRIVATE KEY-----\nAAAA".encodeToByteArray())).toBeNull()

        val ecFakePem = wrapPemBlock("EC PRIVATE KEY", sampleDer)
        expect(PemCertParser.extractPrivateKeyDer(ecFakePem.encodeToByteArray())?.first).toBe("EC_SEC1")
        val rsaPkcs1Pem = wrapPemBlock("RSA PRIVATE KEY", ByteArray(140) { 0x02 })
        val wrappedRsa = PemCertParser.extractPrivateKeyDer(rsaPkcs1Pem.encodeToByteArray())
        expect(wrappedRsa?.first).toBe("PKCS8")
        expect((wrappedRsa?.second?.size ?: 0) > 140).toBe(true)

        // Register & dispose extra CA idempotently
        val caBuf = KNodeBuffer.from("-----BEGIN CERTIFICATE-----\nAAAA\n-----END CERTIFICATE-----\n")
        val caHandle = KNodeTls.registerExtraCa(caBuf)
        expect(caHandle.isDisposed).toBe(false)
        expect(KNodeTls.snapshotExtraCas().size >= 1).toBe(true)
        caHandle.dispose()
        caHandle.dispose()
        expect(caHandle.isDisposed).toBe(true)

        val backend = KNodeTls.resolveBackend()
        if (backend == null) {
            expect { KNodeTls.createServer(KNodeTlsOptions()) }.toThrow(KNodeUnsupportedCapabilityException::class)
            return@it
        }

        // Invalid server TLS option error paths
        val missingCredSrv = KNodeTls.createServer(KNodeTlsOptions())
        val badCertSrv = KNodeTls.createServer(KNodeTlsOptions(cert = KNodeBuffer.from("none"), key = KNodeBuffer.from("none")))
        val (certPem, keyPem) = generateRichSelfSignedCertSuspend("rich.local")
        val badKeySrv = KNodeTls.createServer(KNodeTlsOptions(cert = KNodeBuffer.from(certPem), key = KNodeBuffer.from("bad")))
        val unsupportedKeySrv = KNodeTls.createServer(KNodeTlsOptions(cert = KNodeBuffer.from(certPem), key = KNodeBuffer.from(ecFakePem)))

        val (msgAndMeta, tlsClientAndRefused) = runOnDefaultLoopNoManualRun {
            suspend fun listenError(srv: com.nexustools.knode.api.KNodeNetServer): Throwable {
                val d = CompletableDeferred<Throwable>()
                srv.onError { if (!d.isCompleted) d.complete(it) }
                srv.listen(0, "127.0.0.1")
                val e = d.await()
                srv.dispose()
                return e
            }
            expect(listenError(missingCredSrv)).toBeNotNull()
            expect(listenError(badCertSrv)).toBeNotNull()
            expect(listenError(badKeySrv)).toBeNotNull()
            expect(listenError(unsupportedKeySrv)).toBeNotNull()

            // Server with ALPN + TLSv1.2..TLSv1.3 bounds + rich cert fields
            val server = KNodeTls.createServer(
                KNodeTlsOptions(
                    cert = KNodeBuffer.from(certPem),
                    key = KNodeBuffer.from(keyPem),
                    alpnProtocols = listOf("h2", "http/1.1"),
                    minVersion = "TLSv1.2",
                    maxVersion = "TLSv1.3"
                )
            )
            val tlsClientErrDeferred = CompletableDeferred<Throwable>()
            (server as TlsServer).onSecureConnection { s ->
                s.onData { chunk ->
                    s.write(chunk)
                    s.end()
                }
            }
            server.subscribe("tlsClientError", com.nexustools.knode.events.KNodeEventListener { args ->
                val e = args.firstOrNull() as? Throwable
                if (e != null && !tlsClientErrDeferred.isCompleted) tlsClientErrDeferred.complete(e)
            })

            try {
                val listening = CompletableDeferred<Int>()
                server.onError { if (!listening.isCompleted) listening.completeExceptionally(it) }
                server.listen(0, "127.0.0.1") { listening.complete(server.address()!!.port) }
                val port = listening.await()
                expect(server.listening).toBe(true)
                expect(server.getConnections().await()).toBe(0)
                server.listen(port, "127.0.0.1")
                server.unref().ref()

                // Send plain garbage via raw TCP to trigger tlsClientError on server
                lateinit var plainTcp: com.nexustools.knode.api.KNodeNetSocket
                plainTcp = KNodeNet.connect(port, "127.0.0.1") {
                    plainTcp.write("NOT_TLS_CLIENT_HELLO\r\n")
                    plainTcp.end()
                }
                plainTcp.onError { }
                val clientHandErr = tlsClientErrDeferred.await()

                // AbortSignal pre-aborted TLS server closes cleanly
                val abortCtrl = KNodeAbortController()
                abortCtrl.abort()
                val abortedSrv = KNodeTls.createServer(KNodeTlsOptions(cert = KNodeBuffer.from(certPem), key = KNodeBuffer.from(keyPem)))
                abortedSrv.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1", signal = abortCtrl.signal))
                abortedSrv.dispose()

                // Valid ALPN client connection inspecting TLSSocket metadata + detailed peer certificate
                val done = CompletableDeferred<Pair<String, Triple<String?, String?, String?>>>()
                lateinit var client: KNodeTlsSocket
                val out = StringBuilder()
                var meta: Triple<String?, String?, String?> = Triple(null, null, null)
                client = KNodeTls.connect(
                    KNodeTlsConnectOptions(
                        port = port,
                        host = "127.0.0.1",
                        servername = "rich.local",
                        ca = listOf(KNodeBuffer.from(certPem)),
                        alpnProtocols = listOf("h2", "http/1.1"),
                        minVersion = "TLSv1.2",
                        maxVersion = "TLSv1.3",
                        rejectUnauthorized = true,
                        timeoutMs = 3000L
                    )
                ) {
                    client.setNoDelay(true)
                    client.setKeepAlive(true, 1000L)
                    client.unref().ref()
                    val addr = client.address()
                    expect(addr?.port != null).toBe(true)
                    expect(client.localAddress).toBe("127.0.0.1")
                    expect(client.remoteAddress).toBe("127.0.0.1")
                    expect(client.remoteFamily).toBe("IPv4")
                    expect(client.connecting).toBe(false)
                    expect(client.destroyed).toBe(false)
                    val peerCert = client.getPeerCertificate(detailed = true)
                    meta = Triple(client.alpnProtocol, client.getProtocol(), peerCert?.subject?.get("O"))
                    client.write("alpn-ok")
                }
                client.onError { if (!done.isCompleted) done.completeExceptionally(it) }
                client.onData { out.append(it.toString()) }
                client.onEnd {
                    client.close()
                    if (!done.isCompleted) done.complete(out.toString() to meta)
                }
                val (msg, info) = done.await()

                // Closed port triggers ECONNREFUSED on TLSSocket.connect(KNodeNetConnectOptions)
                val closedProbe = KNodeNet.createServer()
                val closedListen = CompletableDeferred<Int>()
                closedProbe.listen(0, "127.0.0.1") { closedListen.complete(closedProbe.address()!!.port) }
                val unusedPort = closedListen.await()
                closedProbe.close().await()
                val refusedDeferred = CompletableDeferred<Throwable>()
                val rawSock = TLSSocket().attachBackend(backend)
                rawSock.onError { if (!refusedDeferred.isCompleted) refusedDeferred.complete(it) }
                rawSock.connect(KNodeNetConnectOptions(port = unusedPort, host = "127.0.0.1", timeoutMs = 1000L))
                val connRefused = refusedDeferred.await()

                // Also test KNodeTls.getCiphers() and connect with servername + CA
                expect(KNodeTls.getCiphers().isNotEmpty()).toBe(true)
                val quickDone = CompletableDeferred<String>()
                val quickOut = StringBuilder()
                lateinit var quickClient: KNodeTlsSocket
                quickClient = KNodeTls.connect(
                    KNodeTlsConnectOptions(
                        port = port,
                        host = "127.0.0.1",
                        servername = "rich.local",
                        ca = listOf(KNodeBuffer.from(certPem)),
                        rejectUnauthorized = true
                    )
                ) {
                    quickClient.write("quick")
                }
                quickClient.onData { quickOut.append(it.toString()) }
                quickClient.onEnd {
                    quickClient.close()
                    if (!quickDone.isCompleted) quickDone.complete(quickOut.toString())
                }
                quickClient.onError { if (!quickDone.isCompleted) quickDone.completeExceptionally(it) }
                expect(quickDone.await()).toBe("quick")

                (msg to info) to (clientHandErr to connRefused)
            } finally {
                server.close().await()
            }
        }

        val (alpnEcho, certInfo) = msgAndMeta
        val (tlsClientErr, refusedErr) = tlsClientAndRefused
        expect(alpnEcho).toBe("alpn-ok")
        expect(certInfo.first).toBe("h2")
        expect(certInfo.second).toBeNotNull()
        expect(certInfo.third).toBe("KNodeOrg")
        expect(tlsClientErr).toBeNotNull()
        expect(refusedErr).toBeNotNull()
    }
}

private suspend fun <T> runOnDefaultLoopNoManualRun(
    timeoutMs: Long = 15_000L,
    block: suspend CoroutineScope.() -> T
): T = withTimeout(timeoutMs) {
    CoroutineScope(Dispatchers.Default).async {
        val prev = KNodeEventLoop.setCurrent(KNodeEventLoop.default)
        try {
            block()
        } finally {
            KNodeEventLoop.setCurrent(prev)
        }
    }.await()
}

private suspend fun generateSelfSignedRsaCertSuspend(commonName: String): Pair<String, String> {
    val keyPair = KNodeCrypto.generateKeyPair("rsa", KNodeKeyPairOptions(modulusLength = 2048)).await()
    val spkiDer = PemCertParser.extractPemBlocks(keyPair.publicKeyPem.encodeToByteArray()).first()
    val algSha256Rsa = derTlv(
        0x30,
        derTlv(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B)) +
            byteArrayOf(0x05, 0x00)
    )
    val version = derTlv(0xA0, byteArrayOf(0x02, 0x01, 0x02))
    val serial = derTlv(0x02, byteArrayOf(0x01, 0x23, 0x45, 0x67))
    val rdnCn = derTlv(0x31, derTlv(0x30, derTlv(0x06, byteArrayOf(0x55, 0x04, 0x03)) + derTlv(0x0C, commonName.encodeToByteArray())))
    val name = derTlv(0x30, rdnCn)
    val validity = derTlv(
        0x30,
        derTlv(0x17, "250101000000Z".encodeToByteArray()) +
            derTlv(0x17, "350101000000Z".encodeToByteArray())
    )
    val sanVal = derTlv(
        0x30,
        derTlv(0x82, commonName.encodeToByteArray()) +
            derTlv(0x87, byteArrayOf(127, 0, 0, 1))
    )
    val sanExt = derTlv(0x30, derTlv(0x06, byteArrayOf(0x55, 0x1D, 0x11)) + derTlv(0x04, sanVal))
    val basicConstraintsExt = derTlv(0x30, derTlv(0x06, byteArrayOf(0x55, 0x1D, 0x13)) + derTlv(0x01, byteArrayOf(0xFF.toByte())) + derTlv(0x04, derTlv(0x30, byteArrayOf(0x01, 0x01, 0xFF.toByte()))))
    val extensions = derTlv(0xA3, derTlv(0x30, basicConstraintsExt + sanExt))

    val tbs = derTlv(0x30, version + serial + algSha256Rsa + name + validity + name + spkiDer + extensions)
    val sig = KNodeCrypto.sign("sha256", KNodeBuffer.wrap(tbs), keyPair.privateKeyPem).toByteArray()
    val sigBits = derTlv(0x03, byteArrayOf(0x00) + sig)
    val certDer = derTlv(0x30, tbs + algSha256Rsa + sigBits)
    return wrapPemBlock("CERTIFICATE", certDer) to keyPair.privateKeyPem
}

private suspend fun generateRichSelfSignedCertSuspend(commonName: String): Pair<String, String> {
    val keyPair = KNodeCrypto.generateKeyPair("rsa", KNodeKeyPairOptions(modulusLength = 2048)).await()
    val spkiDer = PemCertParser.extractPemBlocks(keyPair.publicKeyPem.encodeToByteArray()).first()
    val algSha256Rsa = derTlv(
        0x30,
        derTlv(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B)) +
            byteArrayOf(0x05, 0x00)
    )
    val version = derTlv(0xA0, byteArrayOf(0x02, 0x01, 0x02))
    val serial = derTlv(0x02, byteArrayOf(0x01, 0x23, 0x45, 0x68))
    fun rdn(oid: ByteArray, value: String): ByteArray =
        derTlv(0x31, derTlv(0x30, derTlv(0x06, oid) + derTlv(0x0C, value.encodeToByteArray())))
    val name = derTlv(
        0x30,
        rdn(byteArrayOf(0x55, 0x04, 0x06), "US") +
            rdn(byteArrayOf(0x55, 0x04, 0x08), "CA") +
            rdn(byteArrayOf(0x55, 0x04, 0x07), "SF") +
            rdn(byteArrayOf(0x55, 0x04, 0x0A), "KNodeOrg") +
            rdn(byteArrayOf(0x55, 0x04, 0x0B), "Core") +
            rdn(byteArrayOf(0x55, 0x04, 0x0C), "TestTitle") +
            rdn(byteArrayOf(0x55, 0x04, 0x03), commonName)
    )
    val validity = derTlv(
        0x30,
        derTlv(0x17, "250101000000Z".encodeToByteArray()) +
            derTlv(0x17, "350101000000Z".encodeToByteArray())
    )
    val sanVal = derTlv(
        0x30,
        derTlv(0x82, commonName.encodeToByteArray()) +
            derTlv(0x87, byteArrayOf(127, 0, 0, 1))
    )
    val sanExt = derTlv(0x30, derTlv(0x06, byteArrayOf(0x55, 0x1D, 0x11)) + derTlv(0x04, sanVal))
    val basicConstraintsExt = derTlv(0x30, derTlv(0x06, byteArrayOf(0x55, 0x1D, 0x13)) + derTlv(0x01, byteArrayOf(0xFF.toByte())) + derTlv(0x04, derTlv(0x30, byteArrayOf(0x01, 0x01, 0xFF.toByte()))))
    val extensions = derTlv(0xA3, derTlv(0x30, basicConstraintsExt + sanExt))

    val tbs = derTlv(0x30, version + serial + algSha256Rsa + name + validity + name + spkiDer + extensions)
    val sig = KNodeCrypto.sign("sha256", KNodeBuffer.wrap(tbs), keyPair.privateKeyPem).toByteArray()
    val sigBits = derTlv(0x03, byteArrayOf(0x00) + sig)
    val certDer = derTlv(0x30, tbs + algSha256Rsa + sigBits)
    return wrapPemBlock("CERTIFICATE", certDer) to keyPair.privateKeyPem
}

private fun derTlv(tag: Int, content: ByteArray): ByteArray {
    val len = content.size
    val lb = when {
        len < 128 -> byteArrayOf(len.toByte())
        len < 256 -> byteArrayOf(0x81.toByte(), len.toByte())
        else -> byteArrayOf(0x82.toByte(), (len ushr 8).toByte(), len.toByte())
    }
    val out = ByteArray(1 + lb.size + len)
    out[0] = tag.toByte()
    lb.copyInto(out, 1)
    content.copyInto(out, 1 + lb.size)
    return out
}

private fun wrapPemBlock(label: String, der: ByteArray): String {
    val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    val sb = StringBuilder()
    sb.append("-----BEGIN ").append(label).append("-----\n")
    var i = 0
    var col = 0
    while (i < der.size) {
        val b0 = der[i].toInt() and 0xFF
        val has1 = i + 1 < der.size
        val has2 = i + 2 < der.size
        val b1 = if (has1) der[i + 1].toInt() and 0xFF else 0
        val b2 = if (has2) der[i + 2].toInt() and 0xFF else 0
        sb.append(alphabet[(b0 ushr 2) and 0x3F])
        sb.append(alphabet[((b0 and 0x03) shl 4) or ((b1 ushr 4) and 0x0F)])
        sb.append(if (has1) alphabet[((b1 and 0x0F) shl 2) or ((b2 ushr 6) and 0x03)] else '=')
        sb.append(if (has2) alphabet[b2 and 0x3F] else '=')
        col += 4
        if (col >= 64) {
            sb.append('\n')
            col = 0
        }
        i += 3
    }
    if (col > 0) sb.append('\n')
    sb.append("-----END ").append(label).append("-----\n")
    return sb.toString()
}
