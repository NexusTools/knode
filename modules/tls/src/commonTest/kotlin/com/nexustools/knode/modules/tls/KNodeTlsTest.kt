package com.nexustools.knode.modules.tls

import com.nexustools.knode.KNode
import com.nexustools.knode.api.KNodeTlsSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeTlsTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun loopbackTlsServerAndClientExchangeEncryptedDataWithAlpnAndCert() {
        KNodeModuleRegistry.registerProvider(KNodeTlsModuleProvider)
        assertSame(KNodeTls, KNode.tls)
        assertTrue(KNode.isModuleLoaded(KNodeModuleId.TLS))

        if (KNodeTls.resolveBackend() == null) {
            return
        }

        assertTrue(KNodeTls.getCiphers().isNotEmpty())
        val ctx = KNodeTls.createSecureContext(KNodeTlsOptions())
        ctx.dispose()

        val (certPem, keyPem) = generateSelfSignedRsaCert("localhost")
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

        val loop = KNodeEventLoop.current()
        var response = ""
        var peerCn: String? = null
        var negotiatedProto: String? = null
        val failures = mutableListOf<Throwable>()

        loop.withCurrent {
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
                    peerCn = client.getPeerCertificate(detailed = true)?.subject?.get("CN")
                    negotiatedProto = client.alpnProtocol
                    client.write(KNodeBuffer.from("hello-tls"))
                }
                client.onData { chunk -> response += chunk.toString() }
                client.onEnd {
                    client.destroy()
                    server.close()
                }
                client.onError { err ->
                    failures.add(err)
                    client.destroy()
                    server.close()
                }
            }
            server.onError { err ->
                failures.add(err)
                server.close()
            }
        }
        loop.run()

        if (failures.isNotEmpty()) {
            throw IllegalStateException(
                "TLS failures (${failures.size}): " + failures.joinToString(" | ") { "${it::class.simpleName}: ${it.message}" },
                failures.first()
            )
        }
        assertEquals("tls-echo:hello-tls", response)
        assertEquals("localhost", peerCn)
        assertNotNull(negotiatedProto)
    }

    private fun generateSelfSignedRsaCert(commonName: String): Pair<String, String> {
        val kpLoop = KNodeEventLoop.current()
        var kp: KNodeCryptoKeyPair? = null
        var kpErr: Throwable? = null
        kpLoop.withCurrent {
            KNodeCrypto.generateKeyPair("rsa", KNodeKeyPairOptions(modulusLength = 2048))
                .then { generated -> kp = generated }
                .catchError { err -> kpErr = err }
        }
        kpLoop.run()
        kpErr?.let { throw it }
        val keyPair = kp!!
        val spkiDer = extractPemDer(keyPair.publicKeyPem)
        val algSha256Rsa = tlv(
            0x30,
            tlv(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B)) +
                byteArrayOf(0x05, 0x00)
        )
        val version = tlv(0xA0, byteArrayOf(0x02, 0x01, 0x02))
        val serial = tlv(0x02, byteArrayOf(0x01, 0x23, 0x45, 0x67))
        val rdnCn = tlv(0x31, tlv(0x30, tlv(0x06, byteArrayOf(0x55, 0x04, 0x03)) + tlv(0x0C, commonName.encodeToByteArray())))
        val name = tlv(0x30, rdnCn)
        val validity = tlv(
            0x30,
            tlv(0x17, "250101000000Z".encodeToByteArray()) +
                tlv(0x17, "350101000000Z".encodeToByteArray())
        )
        val sanVal = tlv(
            0x30,
            tlv(0x82, commonName.encodeToByteArray()) +
                tlv(0x87, byteArrayOf(127, 0, 0, 1))
        )
        val sanExt = tlv(0x30, tlv(0x06, byteArrayOf(0x55, 0x1D, 0x11)) + tlv(0x04, sanVal))
        val basicConstraintsExt = tlv(0x30, tlv(0x06, byteArrayOf(0x55, 0x1D, 0x13)) + tlv(0x01, byteArrayOf(0xFF.toByte())) + tlv(0x04, tlv(0x30, byteArrayOf(0x01, 0x01, 0xFF.toByte()))))
        val extensions = tlv(0xA3, tlv(0x30, basicConstraintsExt + sanExt))

        val tbs = tlv(0x30, version + serial + algSha256Rsa + name + validity + name + spkiDer + extensions)
        val sig = KNodeCrypto.sign("sha256", KNodeBuffer.wrap(tbs), keyPair.privateKeyPem).toByteArray()
        val sigBits = tlv(0x03, byteArrayOf(0x00) + sig)
        val certDer = tlv(0x30, tbs + algSha256Rsa + sigBits)
        val certPem = wrapPem("CERTIFICATE", certDer)
        return certPem to keyPair.privateKeyPem
    }

    private fun extractPemDer(pem: String): ByteArray =
        PemCertParser.extractPemBlocks(pem.encodeToByteArray()).first()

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
}
