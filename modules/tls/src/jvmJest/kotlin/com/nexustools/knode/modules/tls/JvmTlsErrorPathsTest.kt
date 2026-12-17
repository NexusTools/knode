package com.nexustools.knode.modules.tls

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.modules.stream.Duplex
import com.nexustools.knode.promise.KNodePromise
import java.net.ServerSocket

private class JvmTestPipeDuplex(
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

private fun createJvmPipePair(): Pair<JvmTestPipeDuplex, JvmTestPipeDuplex> {
    lateinit var left: JvmTestPipeDuplex
    lateinit var right: JvmTestPipeDuplex
    left = JvmTestPipeDuplex { chunk -> if (chunk == null) right.push(null) else right.push(chunk) }
    right = JvmTestPipeDuplex { chunk -> if (chunk == null) left.push(null) else left.push(chunk) }
    return left to right
}

@JestSuite("JvmTlsErrorPaths")
val jvmTlsErrorPathsSuite = jestSuite("JvmTlsErrorPaths") {
    describe("JvmTlsErrorPaths") {
        it("preservesKeyParseCauseAndCleansUpOnClosedPortAndIdempotentShutdown") {
            val (validCertPem, validKeyPem) = runOnDefaultLoopNoManualRun {
                generateSelfSignedRsaCertSuspend("invalid-key-test.local")
            }
            val bogusDer = byteArrayOf(0x30, 0x05, 0x02, 0x01, 0x00, 0x04, 0x00)
            val b64 = java.util.Base64.getEncoder().encodeToString(bogusDer)
            val bogusPkcs8Pem = "-----BEGIN PRIVATE KEY-----\n$b64\n-----END PRIVATE KEY-----\n"

            var keyErr: KNodeException? = null
            try {
                PlatformTls.listenTls(
                    tlsOptions = KNodeTlsOptions(
                        cert = KNodeBuffer.from(validCertPem),
                        key = KNodeBuffer.from(bogusPkcs8Pem)
                    ),
                    host = "127.0.0.1",
                    port = 0,
                    backlog = 8,
                    exclusive = false,
                    ipv6Only = false
                )
            } catch (err: KNodeException) {
                keyErr = err
            }
            expect(keyErr).toBeNotNull()
            expect(keyErr!!.code).toBe("ERR_TLS_INVALID_KEY")
            expect(keyErr.cause).toBeNotNull()

            // Reserve then immediately close an ephemeral port so connectTls observes ECONNREFUSED
            val deadPort = ServerSocket(0).use { it.localPort }
            var connectErr: KNodeSystemException? = null
            try {
                PlatformTls.connectTls(
                    KNodeTlsConnectOptions(host = "127.0.0.1", port = deadPort, timeoutMs = 2000L)
                )
            } catch (err: KNodeSystemException) {
                connectErr = err
            }
            expect(connectErr).toBeNotNull()
            expect(connectErr!!.code).toBe("ECONNREFUSED")

            // Listener close is idempotent
            val listener = PlatformTls.listenTls(
                tlsOptions = KNodeTlsOptions(
                    cert = KNodeBuffer.from(validCertPem),
                    key = KNodeBuffer.from(validKeyPem)
                ),
                host = "127.0.0.1",
                port = 0,
                backlog = 8,
                exclusive = false,
                ipv6Only = false
            )
            listener.close()
            listener.close()
        }

        it("coversPlatformTlsUpgradeInitialBytesAlpnErrorsAndPemCertParserEdges") {
            val (certPem, keyPem) = runOnDefaultLoopNoManualRun {
                generateSelfSignedRsaCertSuspend("upgrade-edge.local")
            }
            val certBuf = KNodeBuffer.from(certPem)
            val keyBuf = KNodeBuffer.from(keyPem)

            // 1. PemCertParser branches: raw DER fallback, malformed/unterminated PEM, unknown & EC labels
            val rawCertBlocks = PemCertParser.extractPemBlocks(byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x01))
            expect(rawCertBlocks.size).toBe(1)
            expect(PemCertParser.extractPrivateKeyDer(byteArrayOf(0x30, 0x02, 0x01, 0x00))?.first).toBe("PKCS8")
            expect(PemCertParser.extractPrivateKeyDer("plain-text".encodeToByteArray())).toBeNull()
            expect(PemCertParser.extractPrivateKeyDer("-----BEGIN PRIVATE KEY-----\nAAAA".encodeToByteArray())).toBeNull()
            expect(
                PemCertParser.extractPrivateKeyDer("-----BEGIN EC PRIVATE KEY-----\nAwEB\n-----END EC PRIVATE KEY-----".encodeToByteArray())?.first
            ).toBe("EC_SEC1")

            // 2. PlatformTlsUpgrade error paths: bad cert/key in upgradeServer rejects immediately, untrusted cert in upgradeClient fails handshake with fallback version bounds
            val (badLeft, badRight) = createJvmPipePair()
            val (unusedLeft, badServerSock) = createJvmPipePair()
            val localLoop = KNodeEventLoop()
            val prevLoop = KNodeEventLoop.setCurrent(localLoop)
            var badClientErr: Throwable? = null
            var badServerErr: Throwable? = null
            var eofErr: Throwable? = null
            var serverSaw = ""
            var clientSaw = ""
            var handshakeErr: Throwable? = null
            try {
                var badRefReleased = false
                fun releaseBadRef() {
                    if (!badRefReleased) {
                        badRefReleased = true
                        localLoop.removeRef()
                    }
                }
                localLoop.addRef()
                localLoop.withCurrent {
                    PlatformTlsUpgrade.upgradeClient(
                        socket = badLeft,
                        initialBufferedBytes = ByteArray(0),
                        tlsOptions = KNodeTlsConnectOptions(
                            host = "localhost",
                            port = 443,
                            minVersion = "SSLv3",
                            maxVersion = "TLSv9",
                            rejectUnauthorized = true
                        ),
                        eventLoop = localLoop
                    ).then { ok ->
                        releaseBadRef()
                        ok
                    }.catchError { err ->
                        badClientErr = err
                        releaseBadRef()
                        badLeft
                    }
                    PlatformTlsUpgrade.upgradeServer(
                        socket = badRight,
                        initialBufferedBytes = ByteArray(0),
                        tlsOptions = KNodeTlsOptions(cert = certBuf, key = keyBuf, minVersion = "TLSv1.2", maxVersion = "TLSv1.3"),
                        eventLoop = localLoop
                    ).catchError { _ ->
                        badRight
                    }
                    PlatformTlsUpgrade.upgradeServer(
                        socket = badServerSock,
                        initialBufferedBytes = ByteArray(0),
                        tlsOptions = KNodeTlsOptions(cert = certBuf, key = KNodeBuffer.from("not-a-key")),
                        eventLoop = localLoop
                    ).catchError { err ->
                        badServerErr = err
                        badServerSock
                    }
                }
                localLoop.run()
                badLeft.dispose()
                badRight.dispose()
                unusedLeft.dispose()
                badServerSock.dispose()

                // 3. Handshake EOF before completion rejects cleanly
                val (eofLeft, _) = createJvmPipePair()
                localLoop.withCurrent {
                    PlatformTlsUpgrade.upgradeClient(
                        socket = eofLeft,
                        initialBufferedBytes = ByteArray(0),
                        tlsOptions = KNodeTlsConnectOptions(host = "localhost", port = 443),
                        eventLoop = localLoop
                    ).catchError { err ->
                        eofErr = err
                        eofLeft
                    }
                    eofLeft.push(null)
                }
                localLoop.run()

                // 4. Full PlatformTlsUpgrade handshake with initialBufferedBytes + ALPN + TLSv1.2 + end() + dispose()
                var refReleased = false
                var clientTls: KNodeDuplex? = null
                var serverTls: KNodeDuplex? = null
                fun releaseTestRef() {
                    if (!refReleased) {
                        refReleased = true
                        localLoop.removeRef()
                    }
                }
                localLoop.addRef()
                localLoop.withCurrent {
                    var serverStarted = false
                    lateinit var sSide: JvmTestPipeDuplex
                    lateinit var cSide: JvmTestPipeDuplex

                    fun startServer(initialHello: ByteArray) {
                        if (serverStarted) return
                        serverStarted = true
                        PlatformTlsUpgrade.upgradeServer(
                            socket = sSide,
                            initialBufferedBytes = initialHello,
                            tlsOptions = KNodeTlsOptions(
                                cert = certBuf,
                                key = keyBuf,
                                ca = listOf(certBuf),
                                alpnProtocols = listOf("http/1.1"),
                                minVersion = "TLSv1.2",
                                maxVersion = "TLSv1.2",
                                requestCert = true,
                                rejectUnauthorized = false
                            ),
                            eventLoop = localLoop
                        ).then { sTls ->
                            serverTls = sTls
                            sTls.onData { chunk ->
                                serverSaw += chunk.toString()
                                sTls.write(KNodeBuffer.from("ack"))
                                sTls.end()
                            }
                            sTls.onError { err ->
                                if (handshakeErr == null) handshakeErr = err
                                releaseTestRef()
                            }
                            sTls
                        }.catchError { err ->
                            if (handshakeErr == null) handshakeErr = err
                            releaseTestRef()
                            sSide
                        }
                    }

                    sSide = JvmTestPipeDuplex { buf ->
                        if (buf == null) cSide.push(null) else cSide.push(buf)
                    }
                    cSide = JvmTestPipeDuplex { buf ->
                        if (!serverStarted && buf != null) {
                            startServer(buf.toByteArray())
                        } else if (buf == null) {
                            sSide.push(null)
                        } else {
                            sSide.push(buf)
                        }
                    }

                    PlatformTlsUpgrade.upgradeClient(
                        socket = cSide,
                        initialBufferedBytes = ByteArray(0),
                        tlsOptions = KNodeTlsConnectOptions(
                            host = "127.0.0.1",
                            port = 443,
                            servername = "upgrade-edge.local",
                            ca = listOf(certBuf),
                            alpnProtocols = listOf("h2", "http/1.1"),
                            minVersion = "TLSv1.2",
                            maxVersion = "TLSv1.2",
                            rejectUnauthorized = true
                        ),
                        eventLoop = localLoop
                    ).then { cTls ->
                        clientTls = cTls
                        cTls.onData { chunk -> clientSaw += chunk.toString() }
                        cTls.onEnd { releaseTestRef() }
                        cTls.onError { err ->
                            if (handshakeErr == null) handshakeErr = err
                            releaseTestRef()
                        }
                        cTls.write(KNodeBuffer.from("upgrade-msg"))
                        cTls.end()
                        cTls
                    }.catchError { err ->
                        if (handshakeErr == null) handshakeErr = err
                        releaseTestRef()
                        cSide
                    }
                }
                localLoop.run()
                clientTls?.dispose()
                serverTls?.dispose()
            } finally {
                KNodeEventLoop.setCurrent(prevLoop)
            }

            expect((badClientErr as? KNodeException)?.code).toBe("ERR_TLS_HANDSHAKE")
            expect((badServerErr as? KNodeException)?.code).toBe("ERR_TLS_INVALID_KEY")
            expect((eofErr as? KNodeException)?.code).toBe("ECONNRESET")
            handshakeErr?.let { throw it }
            expect("$serverSaw|$clientSaw").toBe("upgrade-msg|ack")
        }

        it("coversPfxMtlsKeyValidationErrorsAndLargeEngineUpgrade") {
            val (certPem, keyPem) = runOnDefaultLoopNoManualRun {
                generateSelfSignedRsaCertSuspend("pfx-mtls.local")
            }
            val certBuf = KNodeBuffer.from(certPem)
            val keyBuf = KNodeBuffer.from(keyPem)

            // 1. Server key manager error branches
            val missingCertErr = try {
                PlatformTls.listenTls(KNodeTlsOptions(), "127.0.0.1", 0, 8, exclusive = false, ipv6Only = false)
                null
            } catch (err: KNodeException) {
                err.code
            }
            expect(missingCertErr).toBe("ERR_TLS_CERT_ALTNAME_FORMAT")

            val emptyCertErr = try {
                PlatformTls.listenTls(
                    KNodeTlsOptions(cert = KNodeBuffer.from("not-a-cert"), key = keyBuf),
                    "127.0.0.1",
                    0,
                    8,
                    exclusive = false,
                    ipv6Only = false
                )
                null
            } catch (err: KNodeException) {
                err.code
            }
            expect(emptyCertErr).toBe("ERR_TLS_INVALID_CERT")

            val ecSec1Err = try {
                PlatformTls.listenTls(
                    KNodeTlsOptions(
                        cert = certBuf,
                        key = KNodeBuffer.from("-----BEGIN EC PRIVATE KEY-----\nAwEB\n-----END EC PRIVATE KEY-----\n")
                    ),
                    "127.0.0.1",
                    0,
                    8,
                    exclusive = false,
                    ipv6Only = false
                )
                null
            } catch (err: KNodeException) {
                err.code
            }
            expect(ecSec1Err).toBe("ERR_TLS_INVALID_KEY")

            // 2. Build PKCS#12 PFX buffer in-memory and verify mTLS with PFX + metadata + untrusted fallback
            val cf = java.security.cert.CertificateFactory.getInstance("X.509")
            val certDer = PemCertParser.extractPemBlocks(certPem.encodeToByteArray(), "CERTIFICATE").first()
            val x509Cert = cf.generateCertificate(java.io.ByteArrayInputStream(certDer)) as java.security.cert.X509Certificate
            val (_, keyDer) = PemCertParser.extractPrivateKeyDer(keyPem.encodeToByteArray())!!
            val privKey = java.security.KeyFactory.getInstance("RSA")
                .generatePrivate(java.security.spec.PKCS8EncodedKeySpec(keyDer))
            val ks = java.security.KeyStore.getInstance("PKCS12")
            ks.load(null, null)
            ks.setKeyEntry("knode", privKey, "pfx-pass".toCharArray(), arrayOf(x509Cert))
            val pfxBaos = java.io.ByteArrayOutputStream()
            ks.store(pfxBaos, "pfx-pass".toCharArray())
            val pfxBuf = KNodeBuffer.wrap(pfxBaos.toByteArray())

            val pfxListener = PlatformTls.listenTls(
                tlsOptions = KNodeTlsOptions(
                    pfx = pfxBuf,
                    passphrase = "pfx-pass",
                    ca = listOf(certBuf),
                    requestCert = true,
                    rejectUnauthorized = false
                ),
                host = "127.0.0.1",
                port = 0,
                backlog = 8,
                exclusive = true,
                ipv6Only = false
            )
            try {
                val port = pfxListener.boundAddress.port
                expect(KNodeTls.getCiphers().isNotEmpty()).toBe(true)

                // Client A: connects with PFX + numeric IP servername & rejectUnauthorized=false -> hits metadata + peer cert
                val acceptThread = Thread {
                    val sConn = pfxListener.acceptNext()!!
                    val peerDetail = sConn.getPeerCertificate(true)
                    val peerShort = sConn.getPeerCertificate(false)
                    expect(sConn.authorized).toBe(true)
                    expect(sConn.authorizationError).toBeNull()
                    expect(peerDetail?.subject?.get("CN")).toBe("pfx-mtls.local")
                    expect(peerShort).toBeNotNull()
                    val req = sConn.readChunk(64)!!
                    sConn.writeBytes(req)
                    sConn.shutdownWrite()
                    sConn.close()
                }
                acceptThread.start()

                val cConn = PlatformTls.connectTls(
                    KNodeTlsConnectOptions(
                        host = "127.0.0.1",
                        port = port,
                        servername = "127.0.0.1",
                        cert = certBuf,
                        key = keyBuf,
                        rejectUnauthorized = false,
                        timeoutMs = 3000L
                    )
                )
                cConn.setNoDelay(true)
                cConn.setKeepAlive(true, 1000L)
                expect(cConn.authorized).toBe(false)
                expect(cConn.authorizationError).toBeNotNull()
                expect(cConn.localAddress).toBeNotNull()
                expect((cConn.localPort ?: 0) > 0).toBe(true)
                expect(cConn.remoteAddress).toBe("127.0.0.1")
                expect(cConn.remotePort).toBe(port)
                expect(cConn.remoteFamily).toBe("IPv4")
                expect(cConn.protocol).toBeNotNull()
                expect(cConn.cipherName).toBeNotNull()
                expect(cConn.getPeerCertificate(true)).toBeNotNull()
                cConn.writeBytes("pfx-echo".encodeToByteArray())
                val echoed = cConn.readChunk(64)?.decodeToString()
                expect(echoed).toBe("pfx-echo")
                cConn.close()
                // Double close & shutdownWrite on closed connection
                expect(cConn.shutdownWrite()).toBe(true)
                cConn.close()
                acceptThread.join(5000L)

                // Client B: connects WITHOUT client cert while server has requestCert=true, rejectUnauthorized=false -> ERR_TLS_CERT_MISSING
                val acceptMissingThread = Thread {
                    val sConn = pfxListener.acceptNext()!!
                    expect(sConn.authorized).toBe(false)
                    expect(sConn.authorizationError).toBe("ERR_TLS_CERT_MISSING")
                    expect(sConn.getPeerCertificate(true)).toBeNull()
                    sConn.close()
                }
                acceptMissingThread.start()
                val cNoCert = PlatformTls.connectTls(
                    KNodeTlsConnectOptions(
                        host = "127.0.0.1",
                        port = port,
                        ca = listOf(certBuf),
                        rejectUnauthorized = false
                    )
                )
                cNoCert.close()
                acceptMissingThread.join(5000L)
            } finally {
                pfxListener.close()
            }

            // 3. TlsServer receiving non-TLS plaintext triggers tlsClientError cleanly
            runOnDefaultLoopNoManualRun {
                val tlsClientErrDeferred = kotlinx.coroutines.CompletableDeferred<Throwable>()
                val server = KNodeTls.createServer(KNodeTlsOptions(cert = certBuf, key = keyBuf)) { s ->
                    s.destroy()
                }
                (server as com.nexustools.knode.events.KNodeEventEmitter).on("tlsClientError") { args ->
                    val err = args.firstOrNull() as? Throwable ?: return@on
                    if (!tlsClientErrDeferred.isCompleted) tlsClientErrDeferred.complete(err)
                }
                val listened = kotlinx.coroutines.CompletableDeferred<Int>()
                server.listen(0, "127.0.0.1") {
                    listened.complete(server.address()!!.port)
                }
                val port = listened.await()
                try {
                    val plain = com.nexustools.knode.modules.net.KNodeNet.createConnection(port, "127.0.0.1")
                    plain.onError { }
                    plain.onConnect {
                        plain.write(KNodeBuffer.from("GET /plain HTTP/1.1\r\n\r\n"))
                        plain.end()
                    }
                    val clientErr = tlsClientErrDeferred.await()
                    expect(clientErr).toBeNotNull()
                    plain.destroy()
                } finally {
                    server.close().await()
                }
            }

            // 4. PlatformTlsUpgrade: large 64KB transfer (overflow/resize), no-arg createSSLEngine, empty write, post-handshake error, and missing mTLS client cert rejection
            val localLoop = KNodeEventLoop()
            val prevLoop = KNodeEventLoop.setCurrent(localLoop)
            try {
                val (cPipe, sPipe) = createJvmPipePair()
                val bigPayload = ByteArray(64 * 1024) { i -> ('A'.code + (i % 26)).toByte() }
                var receivedTotal = 0
                var postHsErrCode: String? = null
                var cTlsRef: KNodeDuplex? = null
                var sTlsRef: KNodeDuplex? = null
                var refReleased = false
                fun releaseBigRef() {
                    if (!refReleased) {
                        refReleased = true
                        localLoop.removeRef()
                    }
                }
                localLoop.addRef()
                localLoop.withCurrent {
                    PlatformTlsUpgrade.upgradeServer(
                        socket = sPipe,
                        initialBufferedBytes = ByteArray(0),
                        tlsOptions = KNodeTlsOptions(
                            pfx = pfxBuf,
                            passphrase = "pfx-pass",
                            ca = listOf(certBuf),
                            requestCert = true,
                            rejectUnauthorized = true
                        ),
                        eventLoop = localLoop
                    ).then { sTls ->
                        sTlsRef = sTls
                        sTls.onError { err ->
                            postHsErrCode = (err as? KNodeException)?.code
                            releaseBigRef()
                        }
                        sTls.onData { chunk ->
                            receivedTotal += chunk.length
                            if (receivedTotal >= bigPayload.size) {
                                // Trigger post-handshake failStream via transport "error" event
                                sPipe.emit("error", KNodeException("post-hs-err", code = "ERR_POST_HS"))
                            }
                        }
                        sTls
                    }.catchError { err ->
                        if (postHsErrCode == null) postHsErrCode = (err as? KNodeException)?.code
                        releaseBigRef()
                        sPipe
                    }
                    PlatformTlsUpgrade.upgradeClient(
                        socket = cPipe,
                        initialBufferedBytes = ByteArray(0),
                        tlsOptions = KNodeTlsConnectOptions(
                            host = "",
                            port = 443,
                            servername = null,
                            cert = certBuf,
                            key = keyBuf,
                            ca = listOf(certBuf),
                            rejectUnauthorized = false
                        ),
                        eventLoop = localLoop
                    ).then { cTls ->
                        cTlsRef = cTls
                        cTls.onError { }
                        cTls.write(KNodeBuffer.EMPTY)
                        cTls.write(KNodeBuffer.wrap(bigPayload))
                        cTls
                    }.catchError { err ->
                        if (postHsErrCode == null) postHsErrCode = (err as? KNodeException)?.code
                        releaseBigRef()
                        cPipe
                    }
                }
                localLoop.run()
                cTlsRef?.dispose()
                sTlsRef?.dispose()
                cPipe.dispose()
                sPipe.dispose()
                expect(receivedTotal).toBe(bigPayload.size)
                expect(postHsErrCode).toBe("ERR_POST_HS")

                // mTLS upgradeServer rejecting client without cert
                val (noCertC, noCertS) = createJvmPipePair()
                var mtlsRejectErr: Throwable? = null
                var mtlsRefReleased = false
                fun releaseMtlsRef() {
                    if (!mtlsRefReleased) {
                        mtlsRefReleased = true
                        localLoop.removeRef()
                    }
                }
                localLoop.addRef()
                localLoop.withCurrent {
                    PlatformTlsUpgrade.upgradeServer(
                        socket = noCertS,
                        initialBufferedBytes = ByteArray(0),
                        tlsOptions = KNodeTlsOptions(
                            cert = certBuf,
                            key = keyBuf,
                            ca = listOf(certBuf),
                            requestCert = true,
                            rejectUnauthorized = true
                        ),
                        eventLoop = localLoop
                    ).then { s ->
                        releaseMtlsRef()
                        s
                    }.catchError { err ->
                        mtlsRejectErr = err
                        releaseMtlsRef()
                        noCertS
                    }
                    PlatformTlsUpgrade.upgradeClient(
                        socket = noCertC,
                        initialBufferedBytes = ByteArray(0),
                        tlsOptions = KNodeTlsConnectOptions(
                            host = "pfx-mtls.local",
                            port = 443,
                            ca = listOf(certBuf),
                            rejectUnauthorized = false
                        ),
                        eventLoop = localLoop
                    ).then { tls ->
                        tls.onError { }
                        tls
                    }.catchError {
                        noCertC
                    }
                }
                localLoop.run()
                noCertC.dispose()
                noCertS.dispose()
                expect(mtlsRejectErr).toBeNotNull()
            } finally {
                KNodeEventLoop.setCurrent(prevLoop)
            }
        }
    }
}
