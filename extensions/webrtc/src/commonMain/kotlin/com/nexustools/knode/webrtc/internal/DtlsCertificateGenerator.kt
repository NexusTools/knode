package com.nexustools.knode.webrtc.internal

import com.nexustools.knode.webrtc.RtcCertificate
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.modules.crypto.KNodeCrypto

/**
 * Generates genuine X.509 v3 self-signed DTLS certificates via `knode:crypto` and formats/verifies
 * RFC 8122 `sha-256` fingerprints.
 */
internal object DtlsCertificateGenerator {
    private const val DEFAULT_VALIDITY_MS: Long = 30L * 24L * 3600L * 1000L

    fun generateSync(
        algorithm: String = "ECDSA",
        namedCurve: String = "P-256"
    ): RtcCertificate {
        ensureWebRtcKNodeModulesRegistered()
        val normAlg = algorithm.trim().uppercase()
        val isRsa = normAlg.startsWith("RSA")
        val keyType = if (isRsa) "rsa" else "ec"
        val knodeCurve = when (namedCurve.trim().lowercase()) {
            "p-384", "p384", "secp384r1" -> "secp384r1"
            "p-521", "p521", "secp521r1" -> "secp521r1"
            else -> "prime256v1"
        }
        val keyPair = generateKeyPairBlocking(
            type = keyType,
            options = if (isRsa) KNodeKeyPairOptions(modulusLength = 2048) else KNodeKeyPairOptions(namedCurve = knodeCurve)
        )
        val spkiDer = extractPemDer(keyPair.publicKeyPem)
        val sigAlgId = if (isRsa) {
            // sha256WithRSAEncryption (1.2.840.113549.1.1.11) + NULL
            derTlv(
                0x30,
                derTlv(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B)) +
                    byteArrayOf(0x05, 0x00)
            )
        } else {
            // ecdsa-with-SHA256 (1.2.840.10045.4.3.2)
            derTlv(
                0x30,
                derTlv(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x04, 0x03, 0x02))
            )
        }

        val version = derTlv(0xA0, byteArrayOf(0x02, 0x01, 0x02))
        val serialBytes = KNodeCrypto.randomBytes(8).toByteArray().also {
            it[0] = ((it[0].toInt() and 0x7F) or 0x01).toByte()
        }
        val serial = derTlv(0x02, serialBytes)
        val cnBytes = "KNode WebRTC".encodeToByteArray()
        val rdn = derTlv(0x31, derTlv(0x30, derTlv(0x06, byteArrayOf(0x55, 0x04, 0x03)) + derTlv(0x0C, cnBytes)))
        val name = derTlv(0x30, rdn)
        val validity = derTlv(
            0x30,
            derTlv(0x17, "250101000000Z".encodeToByteArray()) +
                derTlv(0x17, "350101000000Z".encodeToByteArray())
        )
        val basicConstraints = derTlv(
            0x30,
            derTlv(0x06, byteArrayOf(0x55, 0x1D, 0x13)) +
                derTlv(0x01, byteArrayOf(0xFF.toByte())) +
                derTlv(0x04, derTlv(0x30, byteArrayOf(0x01, 0x01, 0x00)))
        )
        val extensions = derTlv(0xA3, derTlv(0x30, basicConstraints))
        val tbs = derTlv(0x30, version + serial + sigAlgId + name + validity + name + spkiDer + extensions)

        val sig = KNodeCrypto.sign("sha256", KNodeBuffer.wrap(tbs), keyPair.privateKeyPem).toByteArray()
        val sigBits = derTlv(0x03, byteArrayOf(0x00) + sig)
        val certDer = derTlv(0x30, tbs + sigAlgId + sigBits)
        val certPem = formatPem("CERTIFICATE", certDer)
        val fingerprint = sha256Fingerprint(certDer)
        val expires = webRtcCurrentEpochMs() + DEFAULT_VALIDITY_MS

        return RtcCertificate(
            algorithm = if (isRsa) "RSASSA-PKCS1-v1_5" else "ECDSA",
            fingerprintAlgorithm = "sha-256",
            fingerprint = fingerprint,
            certificatePem = certPem,
            certificateDer = certDer,
            privateKeyPem = keyPair.privateKeyPem,
            publicKeyPem = keyPair.publicKeyPem,
            expiresEpochMs = expires
        )
    }

    fun sha256Fingerprint(certDer: ByteArray): String {
        val digest = KNodeCrypto.createHash("sha256").update(KNodeBuffer.wrap(certDer)).digest().toByteArray()
        return buildString(digest.size * 3) {
            for (i in digest.indices) {
                if (i > 0) append(':')
                val v = digest[i].toInt() and 0xFF
                append("0123456789ABCDEF"[v ushr 4])
                append("0123456789ABCDEF"[v and 0x0F])
            }
        }
    }

    fun extractPublicKeyPemFromCertDer(certDer: ByteArray): String? {
        val root = readDerEl(certDer, 0) ?: return null
        if (root.tag != 0x30) return null
        val rootChildren = parseChildren(certDer, root.valueStart, root.nextOffset)
        val tbs = rootChildren.firstOrNull() ?: return null
        if (tbs.tag != 0x30) return null
        val fields = parseChildren(certDer, tbs.valueStart, tbs.nextOffset)
        var idx = 0
        if (idx < fields.size && fields[idx].tag == 0xA0) idx++ // optional version
        idx += 5 // serial, sigAlg, issuer, validity, subject
        if (idx >= fields.size) return null
        val spki = fields[idx]
        if (spki.tag != 0x30) return null
        val spkiDer = certDer.copyOfRange(spki.tagStart, spki.nextOffset)
        return formatPem("PUBLIC KEY", spkiDer)
    }

    private fun generateKeyPairBlocking(type: String, options: KNodeKeyPairOptions): KNodeCryptoKeyPair {
        val loop = KNodeEventLoop()
        var pair: KNodeCryptoKeyPair? = null
        var err: Throwable? = null
        loop.withCurrent {
            KNodeCrypto.generateKeyPair(type, options)
                .then {
                    pair = it
                    loop.stop(0)
                }
                .catchError {
                    err = it
                    loop.stop(0)
                }
        }
        loop.run()
        err?.let { throw it }
        return pair ?: throw IllegalStateException("Key pair generation did not complete")
    }

    private fun extractPemDer(pem: String): ByteArray {
        val b64 = pem.replace("\r\n", "\n").lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("-----") }
            .joinToString("")
        return KNodeBuffer.from(b64, KNodeBufferEncoding.BASE64).toByteArray()
    }

    private fun formatPem(label: String, der: ByteArray): String {
        val b64 = KNodeBuffer.from(der).toString(KNodeBufferEncoding.BASE64)
        return buildString {
            append("-----BEGIN ").append(label).append("-----\n")
            var i = 0
            while (i < b64.length) {
                val end = minOf(i + 64, b64.length)
                append(b64, i, end).append('\n')
                i = end
            }
            append("-----END ").append(label).append("-----")
        }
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

    private data class DerEl(val tag: Int, val tagStart: Int, val valueStart: Int, val nextOffset: Int)

    private fun readDerEl(data: ByteArray, offset: Int): DerEl? {
        if (offset + 2 > data.size) return null
        val tag = data[offset].toInt() and 0xFF
        val lenByte = data[offset + 1].toInt() and 0xFF
        var pos = offset + 2
        val len = if ((lenByte and 0x80) == 0) {
            lenByte
        } else {
            val count = lenByte and 0x7F
            if (count == 0 || pos + count > data.size) return null
            var acc = 0
            repeat(count) {
                acc = (acc shl 8) or (data[pos++].toInt() and 0xFF)
            }
            acc
        }
        val end = (pos + len).coerceAtMost(data.size)
        return DerEl(tag, offset, pos, end)
    }

    private fun parseChildren(data: ByteArray, start: Int, end: Int): List<DerEl> {
        val out = ArrayList<DerEl>()
        var pos = start
        while (pos < end) {
            val el = readDerEl(data, pos) ?: break
            out.add(el)
            if (el.nextOffset <= pos) break
            pos = el.nextOffset
        }
        return out
    }
}
