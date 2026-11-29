package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.api.KNodeTlsSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("TlsConformance")
val tlsConformanceSpec = jestSuite("TlsConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:tls edge cases mirrored from test-tls-*.js") {
        it("completes TLS handshake with ALPN negotiation, peer certificate inspection, and encrypted round-trip") {
            val tls = KNode.tls
            expect(KNode.require(KNodeModuleId.TLS.specifier)).toBe(tls)

            if (ConformancePlatformSupport.isBrowserSandbox) {
                expect { tls.getCiphers() }.toThrow(KNodeUnsupportedCapabilityException::class)
                return@it
            }

            expect(tls.getCiphers().isNotEmpty()).toBe(true)
            val ctx = tls.createSecureContext(KNodeTlsOptions())
            ctx.dispose()

            val (certPem, keyPem) = generateTlsSpecCert("localhost")
            val server = tls.createServer(
                KNodeTlsOptions(
                    cert = KNodeBuffer.from(certPem),
                    key = KNodeBuffer.from(keyPem),
                    alpnProtocols = listOf("h2", "http/1.1")
                )
            ) { socket ->
                socket.onData { chunk ->
                    socket.write(KNodeBuffer.from("tls:${chunk.toString()}"))
                    socket.end()
                }
            }

            var echoed = ""
            var peerCn: String? = null
            var alpn: String? = null

            ConformanceLoopHelper.runCallbacks { _, finish ->
                server.onError { err ->
                    server.close()
                    finish(err)
                }
                server.listen(0, "127.0.0.1") {
                    val port = server.address()!!.port
                    lateinit var client: KNodeTlsSocket
                    client = tls.connect(
                        KNodeTlsConnectOptions(
                            port = port,
                            host = "127.0.0.1",
                            servername = "localhost",
                            ca = listOf(KNodeBuffer.from(certPem)),
                            rejectUnauthorized = true,
                            alpnProtocols = listOf("http/1.1")
                        )
                    ) {
                        peerCn = client.getPeerCertificate(detailed = true)?.subject?.get("CN")
                        alpn = client.alpnProtocol
                        client.write(KNodeBuffer.from("secure-msg"))
                    }
                    client.onData { chunk -> echoed += chunk.toString() }
                    client.onEnd {
                        client.destroy()
                        server.close()
                            .then { finish(null) }
                            .catchError { finish(it) }
                    }
                    client.onError { err ->
                        client.destroy()
                        server.close()
                        finish(err)
                    }
                }
            }

            expect(echoed).toBe("tls:secure-msg")
            expect(peerCn).toBe("localhost")
            expect(alpn).toBeNotNull()
        }
    }
}

private suspend fun generateTlsSpecCert(commonName: String): Pair<String, String> {
    val kp = ConformanceLoopHelper.awaitPromise {
        KNode.crypto.generateKeyPair("rsa", KNodeKeyPairOptions(modulusLength = 2048))
    }
    val start = kp.publicKeyPem.indexOf("-----BEGIN ")
    val hdrEnd = kp.publicKeyPem.indexOf("-----", start + 11) + 5
    val end = kp.publicKeyPem.indexOf("-----END ", hdrEnd)
    val spkiDer = KNodeBuffer.from(
        kp.publicKeyPem.substring(hdrEnd, end).filter { !it.isWhitespace() },
        KNodeBufferEncoding.BASE64
    ).toByteArray()

    fun tlv(tag: Int, content: ByteArray): ByteArray {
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

    val algSha256Rsa = tlv(
        0x30,
        tlv(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B)) +
            byteArrayOf(0x05, 0x00)
    )
    val version = tlv(0xA0, byteArrayOf(0x02, 0x01, 0x02))
    val serial = tlv(0x02, byteArrayOf(0x01, 0x44, 0x55, 0x66))
    val rdnCn = tlv(0x31, tlv(0x30, tlv(0x06, byteArrayOf(0x55, 0x04, 0x03)) + tlv(0x0C, commonName.encodeToByteArray())))
    val name = tlv(0x30, rdnCn)
    val validity = tlv(
        0x30,
        tlv(0x17, "250101000000Z".encodeToByteArray()) +
            tlv(0x17, "350101000000Z".encodeToByteArray())
    )
    val sanVal = tlv(0x30, tlv(0x82, commonName.encodeToByteArray()) + tlv(0x87, byteArrayOf(127, 0, 0, 1)))
    val sanExt = tlv(0x30, tlv(0x06, byteArrayOf(0x55, 0x1D, 0x11)) + tlv(0x04, sanVal))
    val basicExt = tlv(0x30, tlv(0x06, byteArrayOf(0x55, 0x1D, 0x13)) + tlv(0x01, byteArrayOf(0xFF.toByte())) + tlv(0x04, tlv(0x30, byteArrayOf(0x01, 0x01, 0xFF.toByte()))))
    val extensions = tlv(0xA3, tlv(0x30, basicExt + sanExt))
    val tbs = tlv(0x30, version + serial + algSha256Rsa + name + validity + name + spkiDer + extensions)
    val sig = KNode.crypto.sign("sha256", KNodeBuffer.wrap(tbs), kp.privateKeyPem).toByteArray()
    val certDer = tlv(0x30, tbs + algSha256Rsa + tlv(0x03, byteArrayOf(0x00) + sig))
    val pem = "-----BEGIN CERTIFICATE-----\n" +
        KNodeBuffer.wrap(certDer).toString(KNodeBufferEncoding.BASE64).chunked(64).joinToString("\n") +
        "\n-----END CERTIFICATE-----\n"
    return pem to kp.privateKeyPem
}
