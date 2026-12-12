package com.nexustools.knode.modules.https

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.model.KNodeHttpRequestOptions
import com.nexustools.knode.model.KNodeHttpsRequestOptions
import com.nexustools.knode.model.KNodeHttpsServerOptions
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private fun generateCert(commonName: String): Pair<String, String> {
    val loop = KNodeEventLoop()
    var kp: KNodeCryptoKeyPair? = null
    var err: Throwable? = null
    loop.withCurrent {
        KNodeCrypto.generateKeyPair("rsa", KNodeKeyPairOptions(modulusLength = 2048))
            .then { kp = it }
            .catchError { err = it }
    }
    loop.run()
    err?.let { throw it }
    val keyPair = kp!!
    val spkiDer = extractPemDer(keyPair.publicKeyPem)
    val algSha256Rsa = tlv(
        0x30,
        tlv(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B)) +
            byteArrayOf(0x05, 0x00)
    )
    val version = tlv(0xA0, byteArrayOf(0x02, 0x01, 0x02))
    val serial = tlv(0x02, byteArrayOf(0x02, 0x34, 0x56, 0x78))
    val rdnCn = tlv(0x31, tlv(0x30, tlv(0x06, byteArrayOf(0x55, 0x04, 0x03)) + tlv(0x0C, commonName.encodeToByteArray())))
    val name = tlv(0x30, rdnCn)
    val validity = tlv(0x30, tlv(0x17, "250101000000Z".encodeToByteArray()) + tlv(0x17, "350101000000Z".encodeToByteArray()))
    val sanVal = tlv(0x30, tlv(0x82, commonName.encodeToByteArray()) + tlv(0x87, byteArrayOf(127, 0, 0, 1)))
    val sanExt = tlv(0x30, tlv(0x06, byteArrayOf(0x55, 0x1D, 0x11)) + tlv(0x04, sanVal))
    val basicExt = tlv(0x30, tlv(0x06, byteArrayOf(0x55, 0x1D, 0x13)) + tlv(0x01, byteArrayOf(0xFF.toByte())) + tlv(0x04, tlv(0x30, byteArrayOf(0x01, 0x01, 0xFF.toByte()))))
    val extensions = tlv(0xA3, tlv(0x30, basicExt + sanExt))
    val tbs = tlv(0x30, version + serial + algSha256Rsa + name + validity + name + spkiDer + extensions)
    val sig = KNodeCrypto.sign("sha256", KNodeBuffer.wrap(tbs), keyPair.privateKeyPem).toByteArray()
    val certDer = tlv(0x30, tbs + algSha256Rsa + tlv(0x03, byteArrayOf(0x00) + sig))
    return wrapPem("CERTIFICATE", certDer) to keyPair.privateKeyPem
}

private fun extractPemDer(pem: String): ByteArray {
    val start = pem.indexOf("-----BEGIN ")
    val hdrEnd = pem.indexOf("-----", start + 11) + 5
    val end = pem.indexOf("-----END ", hdrEnd)
    val clean = pem.substring(hdrEnd, end).filter { !it.isWhitespace() }
    val rev = IntArray(256) { -1 }
    val abc = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    for (i in abc.indices) rev[abc[i].code] = i
    val out = ArrayList<Byte>()
    var i = 0
    while (i + 3 < clean.length) {
        val c0 = rev[clean[i].code and 0xFF]
        val c1 = rev[clean[i + 1].code and 0xFF]
        val c2 = if (clean[i + 2] == '=') -1 else rev[clean[i + 2].code and 0xFF]
        val c3 = if (clean[i + 3] == '=') -1 else rev[clean[i + 3].code and 0xFF]
        out.add(((c0 shl 2) or (c1 ushr 4)).toByte())
        if (c2 >= 0) out.add((((c1 and 0xF) shl 4) or (c2 ushr 2)).toByte())
        if (c3 >= 0) out.add((((c2 and 0x3) shl 6) or c3).toByte())
        i += 4
    }
    return out.toByteArray()
}

private fun tlv(tag: Int, content: ByteArray): ByteArray {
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

private fun wrapPem(label: String, der: ByteArray): String {
    val abc = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    val sb = StringBuilder("-----BEGIN $label-----\n")
    var i = 0
    var col = 0
    while (i < der.size) {
        val b0 = der[i].toInt() and 0xFF
        val has1 = i + 1 < der.size
        val has2 = i + 2 < der.size
        val b1 = if (has1) der[i + 1].toInt() and 0xFF else 0
        val b2 = if (has2) der[i + 2].toInt() and 0xFF else 0
        sb.append(abc[(b0 ushr 2) and 0x3F])
        sb.append(abc[((b0 and 0x03) shl 4) or ((b1 ushr 4) and 0x0F)])
        sb.append(if (has1) abc[((b1 and 0x0F) shl 2) or ((b2 ushr 6) and 0x03)] else '=')
        sb.append(if (has2) abc[b2 and 0x3F] else '=')
        col += 4
        if (col >= 64) {
            sb.append('\n')
            col = 0
        }
        i += 3
    }
    if (col > 0) sb.append('\n')
    sb.append("-----END $label-----\n")
    return sb.toString()
}

@JestSuite("KNodeHttps")
val knodeHttpsSuite = jestSuite("KNodeHttps") {
    describe("KNodeHttps") {
        afterEach {
            KNodeModuleRegistry.clear()
        }

        it("loopbackHttpsServerServesGetPostAndRejectsUntrustedCerts") {
            KNodeModuleRegistry.registerProvider(KNodeHttpsModuleProvider)
            expect(KNode.https).toBe(KNodeHttps)
            expect(KNode.isModuleLoaded(KNodeModuleId.HTTPS)).toBe(true)

            if (!KNodeHttps.isNativeBackend()) {
                expect { KNodeHttps.createServer(KNodeHttpsServerOptions()) }.toThrow(KNodeModuleNotEnabledException::class)
                expect { KNodeHttps.get("https://127.0.0.1:443/") }.toThrow(KNodeModuleNotEnabledException::class)
                return@it
            }

            val (certPem, keyPem) = generateCert("localhost")
            val server = KNodeHttps.createServer(
                KNodeHttpsServerOptions(
                    tls = KNodeTlsOptions(
                        cert = KNodeBuffer.from(certPem),
                        key = KNodeBuffer.from(keyPem)
                    )
                )
            ) { req, res ->
                val chunks = mutableListOf<String>()
                req.onData { chunks.add(it.toString()) }
                req.onEnd {
                    res.writeHead(200, headers = mapOf("X-Secure" to "yes"))
                    res.end(KNodeBuffer.from("https:${req.method}:${req.url}:${chunks.joinToString("")}"))
                }
            }

            val loop = KNodeEventLoop()
            var status = 0
            var secureHeader: String? = null
            var body = ""
            var postBody = ""
            var untrustedErr: Throwable? = null
            var remaining = 3
            var failure: Throwable? = null

            loop.withCurrent {
                server.listen(0, "127.0.0.1") {
                    val port = server.address()!!.port
                    fun doneOne() {
                        remaining--
                        if (remaining == 0) {
                            server.close()
                        }
                    }

                    // 1. Trusted GET
                    val req = KNodeHttps.get(
                        url = "https://127.0.0.1:$port/secret",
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
                        secureHeader = resp.headers["x-secure"]
                        resp.onData { chunk -> body += chunk.toString() }
                        resp.onEnd { doneOne() }
                        resp.onError { err -> failure = err; server.close() }
                    }
                    req.onError { err -> failure = err; server.close() }

                    // 2. Trusted POST
                    val postReq = KNodeHttps.request(
                        url = "https://127.0.0.1:$port/post",
                        options = KNodeHttpsRequestOptions(
                            http = KNodeHttpRequestOptions(method = "POST"),
                            tls = KNodeTlsConnectOptions(
                                servername = "localhost",
                                ca = listOf(KNodeBuffer.from(certPem)),
                                rejectUnauthorized = true
                            )
                        )
                    ) { resp ->
                        resp.onData { postBody += it.toString() }
                        resp.onEnd { doneOne() }
                        resp.onError { err -> failure = err; server.close() }
                    }
                    postReq.onError { err -> failure = err; server.close() }
                    postReq.end(KNodeBuffer.from("tls-body"))

                    // 3. Untrusted self-signed rejected when ca is empty and rejectUnauthorized=true
                    val badReq = KNodeHttps.get(
                        url = "https://127.0.0.1:$port/untrusted",
                        options = KNodeHttpsRequestOptions(
                            tls = KNodeTlsConnectOptions(
                                servername = "localhost",
                                ca = emptyList(),
                                rejectUnauthorized = true
                            )
                        )
                    ) { _ ->
                        failure = IllegalStateException("Expected untrusted TLS rejection")
                        doneOne()
                    }
                    badReq.onError { err ->
                        untrustedErr = err
                        doneOne()
                    }
                }
                server.onError { err ->
                    failure = err
                    server.close()
                }
            }
            loop.run()

            failure?.let { throw it }
            expect(status).toBe(200)
            expect(secureHeader).toBe("yes")
            expect(body).toBe("https:GET:/secret:")
            expect(postBody).toBe("https:POST:/post:tls-body")
            expect(untrustedErr).toBeNotNull()
        }
    }
}
