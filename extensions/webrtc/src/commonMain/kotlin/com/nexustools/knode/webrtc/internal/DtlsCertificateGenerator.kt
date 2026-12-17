package com.nexustools.knode.webrtc.internal

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.webrtc.RtcCertificate
import com.nexustools.knode.webrtc.WebRtcException

/**
 * Generates genuine X.509 v3 self-signed DTLS certificates via `knode:crypto` and formats/verifies
 * RFC 8122 `sha-256` fingerprints with dynamic UTC validity intervals.
 */
internal object DtlsCertificateGenerator {
    private const val DEFAULT_VALIDITY_MS: Long = 30L * 24L * 3600L * 1000L
    private const val CLOCK_SKEW_BUFFER_MS: Long = 60_000L

    suspend fun generate(
        algorithm: String = "ECDSA",
        namedCurve: String = "P-256"
    ): RtcCertificate {
        ensureWebRtcKNodeModulesRegistered()
        val spec = resolveKeySpec(algorithm, namedCurve)
        val keyPair = KNodeCrypto.generateKeyPair(spec.keyType, spec.keyPairOptions).await()
        return buildCertificate(spec, keyPair)
    }

    fun generateAsync(
        algorithm: String = "ECDSA",
        namedCurve: String = "P-256",
        eventLoop: KNodeEventLoop = KNodeEventLoop.current()
    ): KNodePromise<RtcCertificate> {
        ensureWebRtcKNodeModulesRegistered()
        val spec = resolveKeySpec(algorithm, namedCurve)
        return eventLoop.withCurrent {
            KNodeCrypto.generateKeyPair(spec.keyType, spec.keyPairOptions).then { keyPair ->
                buildCertificate(spec, keyPair)
            }
        }
    }

    fun generateSync(
        algorithm: String = "ECDSA",
        namedCurve: String = "P-256"
    ): RtcCertificate {
        ensureWebRtcKNodeModulesRegistered()
        val spec = resolveKeySpec(algorithm, namedCurve)
        val keyPair = webRtcGenerateKeyPairSync(
            type = spec.keyType,
            namedCurve = spec.knodeCurve,
            modulusLength = if (spec.isRsa) 2048 else null
        )
        return buildCertificate(spec, keyPair)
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
        if (idx < fields.size && fields[idx].tag == 0xA0) idx++
        idx += 5
        if (idx >= fields.size) return null
        val spki = fields[idx]
        if (spki.tag != 0x30) return null
        val spkiDer = certDer.copyOfRange(spki.tagStart, spki.nextOffset)
        return formatPem("PUBLIC KEY", spkiDer)
    }

    internal fun encodeX509UtcValidity(notBeforeMs: Long, notAfterMs: Long): ByteArray =
        derTlv(
            0x30,
            encodeAsn1Time(notBeforeMs) + encodeAsn1Time(notAfterMs)
        )

    private fun resolveKeySpec(algorithm: String, namedCurve: String): KeyGenSpec {
        val normAlg = algorithm.trim().uppercase()
        if (normAlg.isEmpty() || (normAlg != "ECDSA" && normAlg != "EC" && !normAlg.startsWith("RSA"))) {
            throw WebRtcException(
                message = "Unsupported WebRTC certificate algorithm '$algorithm'",
                code = "ERR_WEBRTC_UNSUPPORTED_ALGORITHM"
            )
        }
        val isRsa = normAlg.startsWith("RSA")
        val keyType = if (isRsa) "rsa" else "ec"
        val knodeCurve = when (namedCurve.trim().lowercase()) {
            "", "p-256", "p256", "prime256v1", "secp256r1" -> "prime256v1"
            "p-384", "p384", "secp384r1" -> "secp384r1"
            "p-521", "p521", "secp521r1" -> "secp521r1"
            else -> if (isRsa) "prime256v1" else {
                throw WebRtcException(
                    message = "Unsupported WebRTC ECDSA curve '$namedCurve'",
                    code = "ERR_WEBRTC_UNSUPPORTED_ALGORITHM"
                )
            }
        }
        val options = if (isRsa) {
            KNodeKeyPairOptions(modulusLength = 2048)
        } else {
            KNodeKeyPairOptions(namedCurve = knodeCurve)
        }
        return KeyGenSpec(isRsa = isRsa, keyType = keyType, knodeCurve = knodeCurve, keyPairOptions = options)
    }

    private fun buildCertificate(spec: KeyGenSpec, keyPair: KNodeCryptoKeyPair): RtcCertificate {
        val spkiDer = extractPemDer(keyPair.publicKeyPem)
        val sigAlgId = if (spec.isRsa) {
            derTlv(
                0x30,
                derTlv(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B)) +
                    byteArrayOf(0x05, 0x00)
            )
        } else {
            derTlv(
                0x30,
                derTlv(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x04, 0x03, 0x02))
            )
        }

        val nowMs = webRtcCurrentEpochMs()
        val notBeforeMs = nowMs - CLOCK_SKEW_BUFFER_MS
        val notAfterMs = nowMs + DEFAULT_VALIDITY_MS

        val version = derTlv(0xA0, byteArrayOf(0x02, 0x01, 0x02))
        val serialBytes = KNodeCrypto.randomBytes(8).toByteArray().also {
            it[0] = ((it[0].toInt() and 0x7F) or 0x01).toByte()
        }
        val serial = derTlv(0x02, serialBytes)
        val cnBytes = "KNode WebRTC".encodeToByteArray()
        val rdn = derTlv(0x31, derTlv(0x30, derTlv(0x06, byteArrayOf(0x55, 0x04, 0x03)) + derTlv(0x0C, cnBytes)))
        val name = derTlv(0x30, rdn)
        val validity = encodeX509UtcValidity(notBeforeMs, notAfterMs)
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

        return RtcCertificate(
            algorithm = if (spec.isRsa) "RSASSA-PKCS1-v1_5" else "ECDSA",
            fingerprintAlgorithm = "sha-256",
            fingerprint = fingerprint,
            certificatePem = certPem,
            certificateDer = certDer,
            privateKeyPem = keyPair.privateKeyPem,
            publicKeyPem = keyPair.publicKeyPem,
            expiresEpochMs = notAfterMs
        )
    }

    private fun encodeAsn1Time(epochMs: Long): ByteArray {
        val totalSeconds = floorDiv(epochMs, 1000L)
        val second = floorMod(totalSeconds, 60L).toInt()
        val totalMinutes = floorDiv(totalSeconds, 60L)
        val minute = floorMod(totalMinutes, 60L).toInt()
        val totalHours = floorDiv(totalMinutes, 60L)
        val hour = floorMod(totalHours, 24L).toInt()
        val daysSinceEpoch = floorDiv(totalHours, 24L)
        val (year, month, day) = civilFromDays(daysSinceEpoch)
        val useUtcTime = year in 1950..2049
        val text = buildString(15) {
            if (useUtcTime) {
                append((year % 100).toString().padStart(2, '0'))
            } else {
                append(year.toString().padStart(4, '0'))
            }
            append(month.toString().padStart(2, '0'))
            append(day.toString().padStart(2, '0'))
            append(hour.toString().padStart(2, '0'))
            append(minute.toString().padStart(2, '0'))
            append(second.toString().padStart(2, '0'))
            append('Z')
        }
        return derTlv(if (useUtcTime) 0x17 else 0x18, text.encodeToByteArray())
    }

    private fun civilFromDays(zInput: Long): Triple<Int, Int, Int> {
        val z = zInput + 719_468L
        val era = floorDiv(z, 146_097L)
        val doe = (z - era * 146_097L).toInt()
        val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
        val y = yoe + era.toInt() * 400
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = mp + if (mp < 10) 3 else -9
        val finalY = y + if (m <= 2) 1 else 0
        return Triple(finalY, m, d)
    }

    private fun floorDiv(a: Long, b: Long): Long {
        val q = a / b
        return if ((a xor b) < 0 && q * b != a) q - 1 else q
    }

    private fun floorMod(a: Long, b: Long): Long = a - floorDiv(a, b) * b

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

    private data class KeyGenSpec(
        val isRsa: Boolean,
        val keyType: String,
        val knodeCurve: String,
        val keyPairOptions: KNodeKeyPairOptions
    )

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
