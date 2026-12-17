package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeHttpRequestOptions
import com.nexustools.knode.model.KNodeHttpsRequestOptions
import com.nexustools.knode.model.KNodeHttpsServerOptions
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("HttpsConformance")
val httpsConformanceSpec = jestSuite("HttpsConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:https edge cases mirrored from test-https-*.js") {
        it("serves TLS-encrypted loopback HTTPS responses with custom CA verification") {
            val https = KNode.https
            expect(KNode.require(KNodeModuleId.HTTPS.specifier)).toBe(https)

            if (ConformancePlatformSupport.isBrowserSandbox) {
                expect {
                    https.createServer(KNodeHttpsServerOptions(tls = KNodeTlsOptions()))
                }.toThrow(KNodeUnsupportedCapabilityException::class)
                return@it
            }

            val (certPem, keyPem) = generateConformanceCert("localhost")
            val server = https.createServer(
                KNodeHttpsServerOptions(
                    tls = KNodeTlsOptions(
                        cert = KNodeBuffer.from(certPem),
                        key = KNodeBuffer.from(keyPem)
                    )
                )
            ) { req, res ->
                res.writeHead(200, headers = mapOf("X-Tls" to "verified"))
                res.end(KNodeBuffer.from("https:${req.method}:${req.url}"))
            }

            var status = 0
            var hdr: String? = null
            var body = ""

            ConformanceLoopHelper.runCallbacks { _, finish ->
                server.onError { err ->
                    server.close()
                    finish(err)
                }
                server.listen(0, "127.0.0.1") {
                    val port = server.address()!!.port
                    val req = https.get(
                        url = "https://127.0.0.1:$port/secure",
                        options = KNodeHttpsRequestOptions(
                            http = KNodeHttpRequestOptions(method = "GET"),
                            tls = KNodeTlsConnectOptions(
                                servername = "localhost",
                                ca = listOf(KNodeBuffer.from(certPem)),
                                rejectUnauthorized = true
                            )
                        )
                    ) { resp ->
                        status = resp.statusCode ?: 0
                        hdr = resp.headers["x-tls"]
                        resp.onData { chunk -> body += chunk.toString() }
                        resp.onEnd {
                            server.close()
                                .then { finish(null) }
                                .catchError { finish(it) }
                        }
                        resp.onError { err ->
                            server.close()
                            finish(err)
                        }
                    }
                    req.onError { err ->
                        server.close()
                        finish(err)
                    }
                }
            }

            expect(status).toBe(200)
            expect(hdr).toBe("verified")
            expect(body).toBe("https:GET:/secure")
        }
    }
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

private suspend fun generateConformanceCert(commonName: String): Pair<String, String> {
    val kp = ConformanceLoopHelper.awaitPromise {
        KNode.crypto.generateKeyPair("rsa", KNodeKeyPairOptions(modulusLength = 2048))
    }
    val spkiDer = extractDerFromPem(kp.publicKeyPem)
    val algSha256Rsa = derTlv(
        0x30,
        derTlv(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B)) +
            byteArrayOf(0x05, 0x00)
    )
    val version = derTlv(0xA0, byteArrayOf(0x02, 0x01, 0x02))
    val serial = derTlv(0x02, byteArrayOf(0x01, 0x11, 0x22, 0x33))
    val rdnCn = derTlv(0x31, derTlv(0x30, derTlv(0x06, byteArrayOf(0x55, 0x04, 0x03)) + derTlv(0x0C, commonName.encodeToByteArray())))
    val name = derTlv(0x30, rdnCn)
    val (defaultFrom, defaultTo) = defaultTestCertValidityWindow()
    val validity = derTlv(
        0x30,
        derTlv(0x17, defaultFrom.encodeToByteArray()) +
            derTlv(0x17, defaultTo.encodeToByteArray())
    )
    val sanVal = derTlv(0x30, derTlv(0x82, commonName.encodeToByteArray()) + derTlv(0x87, byteArrayOf(127, 0, 0, 1)))
    val sanExt = derTlv(0x30, derTlv(0x06, byteArrayOf(0x55, 0x1D, 0x11)) + derTlv(0x04, sanVal))
    val basicExt = derTlv(0x30, derTlv(0x06, byteArrayOf(0x55, 0x1D, 0x13)) + derTlv(0x01, byteArrayOf(0xFF.toByte())) + derTlv(0x04, derTlv(0x30, byteArrayOf(0x01, 0x01, 0xFF.toByte()))))
    val ekuVal = derTlv(0x30, derTlv(0x06, byteArrayOf(0x2B, 0x06, 0x01, 0x05, 0x05, 0x07, 0x03, 0x01)))
    val ekuExt = derTlv(0x30, derTlv(0x06, byteArrayOf(0x55, 0x1D, 0x25)) + derTlv(0x04, ekuVal))
    val extensions = derTlv(0xA3, derTlv(0x30, basicExt + ekuExt + sanExt))
    val tbs = derTlv(0x30, version + serial + algSha256Rsa + name + validity + name + spkiDer + extensions)
    val sig = KNode.crypto.sign("sha256", KNodeBuffer.wrap(tbs), kp.privateKeyPem).toByteArray()
    val certDer = derTlv(0x30, tbs + algSha256Rsa + derTlv(0x03, byteArrayOf(0x00) + sig))
    return encodePem("CERTIFICATE", certDer) to kp.privateKeyPem
}

private fun extractDerFromPem(pem: String): ByteArray {
    val start = pem.indexOf("-----BEGIN ")
    val hdrEnd = pem.indexOf("-----", start + 11) + 5
    val end = pem.indexOf("-----END ", hdrEnd)
    val b64 = pem.substring(hdrEnd, end).filter { !it.isWhitespace() }
    return KNodeBuffer.from(b64, KNodeBufferEncoding.BASE64).toByteArray()
}

private fun derTlv(tag: Int, content: ByteArray): ByteArray {
    val len = content.size
    val lenBytes = when {
        len < 128 -> byteArrayOf(len.toByte())
        len < 256 -> byteArrayOf(0x81.toByte(), len.toByte())
        else -> byteArrayOf(0x82.toByte(), (len ushr 8).toByte(), len.toByte())
    }
    val out = ByteArray(1 + lenBytes.size + len)
    out[0] = tag.toByte()
    lenBytes.copyInto(out, 1)
    content.copyInto(out, 1 + lenBytes.size)
    return out
}

private fun encodePem(label: String, der: ByteArray): String {
    val b64 = KNodeBuffer.wrap(der).toString(KNodeBufferEncoding.BASE64)
    val wrapped = b64.chunked(64).joinToString("\n")
    return "-----BEGIN $label-----\n$wrapped\n-----END $label-----\n"
}
