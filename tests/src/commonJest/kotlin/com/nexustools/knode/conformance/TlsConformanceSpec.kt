package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.api.KNodeTlsSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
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
    val (defaultFrom, defaultTo) = defaultTestCertValidityWindow()
    val validity = tlv(
        0x30,
        tlv(0x17, defaultFrom.encodeToByteArray()) +
            tlv(0x17, defaultTo.encodeToByteArray())
    )
    val sanVal = tlv(0x30, tlv(0x82, commonName.encodeToByteArray()) + tlv(0x87, byteArrayOf(127, 0, 0, 1)))
    val sanExt = tlv(0x30, tlv(0x06, byteArrayOf(0x55, 0x1D, 0x11)) + tlv(0x04, sanVal))
    val basicExt = tlv(0x30, tlv(0x06, byteArrayOf(0x55, 0x1D, 0x13)) + tlv(0x01, byteArrayOf(0xFF.toByte())) + tlv(0x04, tlv(0x30, byteArrayOf(0x01, 0x01, 0xFF.toByte()))))
    val ekuVal = tlv(0x30, tlv(0x06, byteArrayOf(0x2B, 0x06, 0x01, 0x05, 0x05, 0x07, 0x03, 0x01)))
    val ekuExt = tlv(0x30, tlv(0x06, byteArrayOf(0x55, 0x1D, 0x25)) + tlv(0x04, ekuVal))
    val extensions = tlv(0xA3, tlv(0x30, basicExt + ekuExt + sanExt))
    val tbs = tlv(0x30, version + serial + algSha256Rsa + name + validity + name + spkiDer + extensions)
    val sig = KNode.crypto.sign("sha256", KNodeBuffer.wrap(tbs), kp.privateKeyPem).toByteArray()
    val certDer = tlv(0x30, tbs + algSha256Rsa + tlv(0x03, byteArrayOf(0x00) + sig))
    val pem = "-----BEGIN CERTIFICATE-----\n" +
        KNodeBuffer.wrap(certDer).toString(KNodeBufferEncoding.BASE64).chunked(64).joinToString("\n") +
        "\n-----END CERTIFICATE-----\n"
    return pem to kp.privateKeyPem
}

private fun formatUtcTimeFromEpochMillis(epochMillis: Long): String {
    val totalSeconds = epochMillis / 1000L
    val daysSinceEpoch = totalSeconds.floorDiv(86_400L)
    val secOfDay = totalSeconds.mod(86_400L).toInt()
    val z = daysSinceEpoch + 719_468L
    val era = (if (z >= 0L) z else z - 146_096L) / 146_097L
    val doe = (z - era * 146_097L).toInt()
    val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
    val y = yoe + era.toInt() * 400
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val day = doy - (153 * mp + 2) / 5 + 1
    val month = mp + (if (mp < 10) 3 else -9)
    val year = y + (if (month <= 2) 1 else 0)
    val hour = secOfDay / 3600
    val minute = (secOfDay % 3600) / 60
    val second = secOfDay % 60
    fun two(v: Int): String = v.toString().padStart(2, '0')
    return "${two(year % 100)}${two(month)}${two(day)}${two(hour)}${two(minute)}${two(second)}Z"
}

private fun defaultTestCertValidityWindow(): Pair<String, String> {
    val nowMs = KNodeEventLoop.current().hook.currentTimeMillis()
    val dayMs = 86_400_000L
    return formatUtcTimeFromEpochMillis(nowMs - 7L * dayMs) to
        formatUtcTimeFromEpochMillis(nowMs + 365L * dayMs)
}
