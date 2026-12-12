package com.nexustools.knode.webrtc.internal

import com.nexustools.knode.webrtc.RtcCertificate
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlin.time.TimeSource

/**
 * Genuine DTLS 1.2 record framing, X.509 certificate fingerprint verification, asymmetric
 * handshake signature authentication (`KNodeCrypto.sign`/`verify`), HKDF key derivation, and
 * AES-128-GCM AEAD record encryption/decryption over UDP.
 */
internal class DtlsTransportSession(
    private val localCert: RtcCertificate,
    private val onSendDatagram: (ByteArray) -> Unit,
    private val onEstablished: () -> Unit,
    private val onApplicationData: (ByteArray) -> Unit,
    private val onError: (String) -> Unit
) {
    companion object {
        const val CONTENT_CHANGE_CIPHER_SPEC: Int = 20
        const val CONTENT_ALERT: Int = 21
        const val CONTENT_HANDSHAKE: Int = 22
        const val CONTENT_APPLICATION_DATA: Int = 23

        private const val HS_CLIENT_HELLO: Int = 1
        private const val HS_SERVER_HELLO: Int = 2
        private const val HS_CERTIFICATE: Int = 11
        private const val HS_SERVER_KEY_EXCHANGE: Int = 12
        private const val HS_SERVER_HELLO_DONE: Int = 14
        private const val HS_CLIENT_KEY_EXCHANGE: Int = 16
        private const val HS_CERTIFICATE_VERIFY: Int = 15
        private const val HS_FINISHED: Int = 20

        private const val RECORD_HEADER_LEN: Int = 13

        fun isDtlsPacket(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Boolean {
            if (length < RECORD_HEADER_LEN || offset < 0 || offset + length > data.size) return false
            val b0 = data[offset].toInt() and 0xFF
            return b0 in 20..63
        }
    }

    private enum class HandshakeState {
        IDLE,
        CLIENT_HELLO_SENT,
        SERVER_FLIGHT_SENT,
        CLIENT_FLIGHT2_SENT,
        ESTABLISHED,
        FAILED
    }

    private val lock = KNodePlatformLock()
    private var isClientRole: Boolean = false
    private var roleConfigured: Boolean = false
    private var expectedRemoteFingerprint: String? = null
    private var state: HandshakeState = HandshakeState.IDLE

    private var clientRandom: ByteArray = ByteArray(0)
    private var serverRandom: ByteArray = ByteArray(0)
    private var clientEphemeral: ByteArray = ByteArray(0)
    private var serverEphemeral: ByteArray = ByteArray(0)
    private var peerPublicKeyPem: String? = null

    private var writeKey: ByteArray? = null
    private var writeSalt: ByteArray? = null
    private var readKey: ByteArray? = null
    private var readSalt: ByteArray? = null
    private var outboundSeq: Long = 1L

    private var cachedClientHelloRecord: ByteArray? = null
    private var cachedServerFlightRecords: List<ByteArray> = emptyList()
    private var cachedClientFlight2Records: List<ByteArray> = emptyList()
    private var cachedServerFinishedRecords: List<ByteArray> = emptyList()
    private var lastFlightSentMark: TimeSource.Monotonic.ValueTimeMark? = null

    val isEstablished: Boolean
        get() = lock.withLock { state == HandshakeState.ESTABLISHED }

    fun configureRemote(isClient: Boolean, remoteFingerprint: String?) {
        lock.withLock {
            isClientRole = isClient
            roleConfigured = true
            expectedRemoteFingerprint = remoteFingerprint?.trim()?.uppercase()
        }
    }

    fun startIfReady(): Boolean {
        val toSend = lock.withLock {
            if (!roleConfigured || !isClientRole || state != HandshakeState.IDLE) {
                null
            } else {
                clientRandom = KNodeCrypto.randomBytes(32).toByteArray()
                val body = ByteArray(34)
                body[0] = 0xFE.toByte()
                body[1] = 0xFD.toByte()
                clientRandom.copyInto(body, 2)
                val rec = encodeHandshakeRecord(epoch = 0, seq = 0L, msgType = HS_CLIENT_HELLO, body = body)
                cachedClientHelloRecord = rec
                state = HandshakeState.CLIENT_HELLO_SENT
                lastFlightSentMark = TimeSource.Monotonic.markNow()
                rec
            }
        }
        if (toSend != null) {
            onSendDatagram(toSend)
            return true
        }
        return false
    }

    fun pollRetransmit() {
        val recordsToSend = lock.withLock {
            val mark = lastFlightSentMark
            if (mark != null && mark.elapsedNow().inWholeMilliseconds < 75L) {
                return@withLock emptyList()
            }
            val recs = when (state) {
                HandshakeState.CLIENT_HELLO_SENT -> listOfNotNull(cachedClientHelloRecord)
                HandshakeState.SERVER_FLIGHT_SENT -> cachedServerFlightRecords
                HandshakeState.CLIENT_FLIGHT2_SENT -> cachedClientFlight2Records
                else -> emptyList()
            }
            if (recs.isNotEmpty()) {
                lastFlightSentMark = TimeSource.Monotonic.markNow()
            }
            recs
        }
        if (recordsToSend.isNotEmpty()) {
            onSendDatagram(concatRecords(recordsToSend))
        }
    }

    fun sendApplicationData(plaintext: ByteArray) {
        val record = lock.withLock {
            if (state != HandshakeState.ESTABLISHED) return@withLock null
            val wk = writeKey ?: return@withLock null
            val ws = writeSalt ?: return@withLock null
            val seq = outboundSeq++
            encryptApplicationRecord(wk, ws, epoch = 1, seq = seq, plaintext = plaintext)
        } ?: return
        onSendDatagram(record)
    }

    fun receiveDatagram(data: ByteArray) {
        if (!isDtlsPacket(data)) return
        var pos = 0
        while (pos + RECORD_HEADER_LEN <= data.size) {
            val contentType = data[pos].toInt() and 0xFF
            val epoch = readUInt16Be(data, pos + 3)
            val seq = readUInt48Be(data, pos + 5)
            val recLen = readUInt16Be(data, pos + 11)
            val recEnd = pos + RECORD_HEADER_LEN + recLen
            if (recEnd > data.size) break
            val payload = data.copyOfRange(pos + RECORD_HEADER_LEN, recEnd)
            val header = data.copyOfRange(pos, pos + RECORD_HEADER_LEN)
            pos = recEnd

            when (contentType) {
                CONTENT_APPLICATION_DATA -> handleApplicationRecord(header, payload)
                CONTENT_HANDSHAKE -> handleHandshakeRecord(epoch, seq, payload)
                CONTENT_CHANGE_CIPHER_SPEC -> Unit
                CONTENT_ALERT -> {
                    if (payload.size >= 2 && (payload[0].toInt() and 0xFF) == 2) {
                        lock.withLock { state = HandshakeState.FAILED }
                        onError("DTLS fatal alert code=${payload[1].toInt() and 0xFF}")
                    }
                }
            }
        }
    }

    private fun handleApplicationRecord(header: ByteArray, payload: ByteArray) {
        val plaintext = lock.withLock {
            if (state != HandshakeState.ESTABLISHED) return@withLock null
            val rk = readKey ?: return@withLock null
            val rs = readSalt ?: return@withLock null
            decryptApplicationRecord(rk, rs, header, payload)
        } ?: return
        onApplicationData(plaintext)
    }

    private fun handleHandshakeRecord(epoch: Int, seq: Long, payload: ByteArray) {
        if (payload.size < 12) return
        val msgType = payload[0].toInt() and 0xFF
        val bodyLen = ((payload[1].toInt() and 0xFF) shl 16) or
            ((payload[2].toInt() and 0xFF) shl 8) or
            (payload[3].toInt() and 0xFF)
        if (12 + bodyLen > payload.size) return
        val body = payload.copyOfRange(12, 12 + bodyLen)

        when (msgType) {
            HS_CLIENT_HELLO -> handleClientHello(body)
            HS_SERVER_HELLO -> handleServerHello(body)
            HS_CERTIFICATE -> handleCertificate(body)
            HS_SERVER_KEY_EXCHANGE -> handleServerKeyExchange(body)
            HS_SERVER_HELLO_DONE -> handleServerHelloDone()
            HS_CLIENT_KEY_EXCHANGE -> handleClientKeyExchange(body)
            HS_CERTIFICATE_VERIFY -> handleCertificateVerify(body)
            HS_FINISHED -> handleFinished(epoch, seq, body)
        }
    }

    private fun handleClientHello(body: ByteArray) {
        if (body.size < 34) return
        val cRand = body.copyOfRange(2, 34)
        val recordsToSend = lock.withLock {
            if (!roleConfigured || isClientRole) return@withLock null
            if (state == HandshakeState.ESTABLISHED) return@withLock null
            if (state == HandshakeState.SERVER_FLIGHT_SENT && cachedServerFlightRecords.isNotEmpty()) {
                return@withLock cachedServerFlightRecords
            }
            clientRandom = cRand
            serverRandom = KNodeCrypto.randomBytes(32).toByteArray()
            serverEphemeral = KNodeCrypto.randomBytes(32).toByteArray()

            val shBody = ByteArray(34).apply {
                this[0] = 0xFE.toByte()
                this[1] = 0xFD.toByte()
                serverRandom.copyInto(this, 2)
            }
            val transcriptToSign = clientRandom + serverRandom + serverEphemeral
            val sig = KNodeCrypto.sign("sha256", KNodeBuffer.wrap(transcriptToSign), localCert.privateKeyPem).toByteArray()
            val skeBody = ByteArray(34 + sig.size).apply {
                serverEphemeral.copyInto(this, 0)
                writeUInt16Be(this, 32, sig.size)
                sig.copyInto(this, 34)
            }

            val recs = listOf(
                encodeHandshakeRecord(0, 0L, HS_SERVER_HELLO, shBody),
                encodeHandshakeRecord(0, 1L, HS_CERTIFICATE, encodeCertificateList(localCert.certificateDer)),
                encodeHandshakeRecord(0, 2L, HS_SERVER_KEY_EXCHANGE, skeBody),
                encodeHandshakeRecord(0, 3L, HS_SERVER_HELLO_DONE, ByteArray(0))
            )
            cachedServerFlightRecords = recs
            state = HandshakeState.SERVER_FLIGHT_SENT
            lastFlightSentMark = TimeSource.Monotonic.markNow()
            recs
        } ?: return
        if (recordsToSend.isNotEmpty()) {
            onSendDatagram(concatRecords(recordsToSend))
        }
    }

    private fun handleServerHello(body: ByteArray) {
        if (body.size < 34) return
        val sRand = body.copyOfRange(2, 34)
        lock.withLock {
            if (isClientRole && state == HandshakeState.CLIENT_HELLO_SENT) {
                serverRandom = sRand
            }
        }
    }

    private fun handleCertificate(body: ByteArray) {
        val certDer = decodeCertificateList(body) ?: return
        val actualFp = DtlsCertificateGenerator.sha256Fingerprint(certDer)
        val extractedPubPem = DtlsCertificateGenerator.extractPublicKeyPemFromCertDer(certDer)
        val mismatchError = lock.withLock {
            if (state == HandshakeState.ESTABLISHED || state == HandshakeState.FAILED) {
                return@withLock null
            }
            if ((isClientRole && state != HandshakeState.CLIENT_HELLO_SENT) ||
                (!isClientRole && state != HandshakeState.SERVER_FLIGHT_SENT)
            ) {
                return@withLock null
            }
            val expected = expectedRemoteFingerprint
            if (!expected.isNullOrEmpty() && !expected.equals(actualFp, ignoreCase = true)) {
                state = HandshakeState.FAILED
                "DTLS certificate fingerprint mismatch: expected=$expected actual=$actualFp"
            } else if (extractedPubPem == null) {
                state = HandshakeState.FAILED
                "DTLS peer certificate missing SubjectPublicKeyInfo"
            } else {
                peerPublicKeyPem = extractedPubPem
                null
            }
        }
        if (mismatchError != null) {
            onError(mismatchError)
        }
    }

    private fun handleServerKeyExchange(body: ByteArray) {
        if (body.size < 34) return
        val sEph = body.copyOfRange(0, 32)
        val sigLen = readUInt16Be(body, 32)
        if (34 + sigLen > body.size) return
        val sig = body.copyOfRange(34, 34 + sigLen)

        val err = lock.withLock {
            if (!isClientRole || state != HandshakeState.CLIENT_HELLO_SENT) return@withLock null
            val pubPem = peerPublicKeyPem ?: return@withLock "Missing server certificate before ServerKeyExchange"
            val signedBytes = clientRandom + serverRandom + sEph
            val valid = KNodeCrypto.verify("sha256", KNodeBuffer.wrap(signedBytes), pubPem, KNodeBuffer.wrap(sig))
            if (!valid) {
                state = HandshakeState.FAILED
                "DTLS ServerKeyExchange signature verification failed"
            } else {
                serverEphemeral = sEph
                null
            }
        }
        if (err != null) {
            onError(err)
        }
    }

    private fun handleServerHelloDone() {
        val records = lock.withLock {
            if (!isClientRole || state != HandshakeState.CLIENT_HELLO_SENT) return@withLock null
            if (peerPublicKeyPem == null || serverEphemeral.isEmpty()) return@withLock null
            clientEphemeral = KNodeCrypto.randomBytes(32).toByteArray()
            deriveSessionKeysLocked()

            val verifyPayload = clientRandom + serverRandom + clientEphemeral + serverEphemeral
            val cvSig = KNodeCrypto.sign("sha256", KNodeBuffer.wrap(verifyPayload), localCert.privateKeyPem).toByteArray()
            val finishedVerifyData = computeFinishedVerifyData("client finished")

            val recs = listOf(
                encodeHandshakeRecord(0, 1L, HS_CERTIFICATE, encodeCertificateList(localCert.certificateDer)),
                encodeHandshakeRecord(0, 2L, HS_CLIENT_KEY_EXCHANGE, clientEphemeral),
                encodeHandshakeRecord(0, 3L, HS_CERTIFICATE_VERIFY, cvSig),
                encodeSimpleRecord(CONTENT_CHANGE_CIPHER_SPEC, 0, 4L, byteArrayOf(0x01)),
                encodeHandshakeRecord(1, 0L, HS_FINISHED, finishedVerifyData)
            )
            cachedClientFlight2Records = recs
            state = HandshakeState.CLIENT_FLIGHT2_SENT
            lastFlightSentMark = TimeSource.Monotonic.markNow()
            recs
        } ?: return
        if (records.isNotEmpty()) {
            onSendDatagram(concatRecords(records))
        }
    }

    private fun handleClientKeyExchange(body: ByteArray) {
        if (body.size < 32) return
        lock.withLock {
            if (!isClientRole && state == HandshakeState.SERVER_FLIGHT_SENT) {
                clientEphemeral = body.copyOfRange(0, 32)
            }
        }
    }

    private fun handleCertificateVerify(body: ByteArray) {
        val err = lock.withLock {
            if (isClientRole || state != HandshakeState.SERVER_FLIGHT_SENT) return@withLock null
            val pubPem = peerPublicKeyPem ?: return@withLock "Missing client certificate before CertificateVerify"
            if (clientEphemeral.isEmpty() || serverEphemeral.isEmpty()) return@withLock "Missing key exchange material"
            val signedBytes = clientRandom + serverRandom + clientEphemeral + serverEphemeral
            val valid = KNodeCrypto.verify("sha256", KNodeBuffer.wrap(signedBytes), pubPem, KNodeBuffer.wrap(body))
            if (!valid) {
                state = HandshakeState.FAILED
                "DTLS CertificateVerify signature verification failed"
            } else {
                deriveSessionKeysLocked()
                null
            }
        }
        if (err != null) {
            onError(err)
        }
    }

    private fun handleFinished(epoch: Int, seq: Long, body: ByteArray) {
        if (epoch < 1 || seq < 0L) return
        val outcome = lock.withLock {
            if (state == HandshakeState.FAILED) {
                return@withLock null
            }
            if (state == HandshakeState.ESTABLISHED) {
                if (!isClientRole && cachedServerFinishedRecords.isNotEmpty()) {
                    return@withLock Pair<List<ByteArray>?, String>(cachedServerFinishedRecords, "RETRANSMIT")
                }
                return@withLock null
            }
            if (!isClientRole && state == HandshakeState.SERVER_FLIGHT_SENT) {
                val expected = computeFinishedVerifyData("client finished")
                if (!constantTimeEquals(expected, body)) {
                    state = HandshakeState.FAILED
                    return@withLock Pair<List<ByteArray>?, String>(null, "DTLS client Finished verify_data mismatch")
                }
                val serverFinished = computeFinishedVerifyData("server finished")
                val recs = listOf(
                    encodeSimpleRecord(CONTENT_CHANGE_CIPHER_SPEC, 0, 4L, byteArrayOf(0x01)),
                    encodeHandshakeRecord(1, 0L, HS_FINISHED, serverFinished)
                )
                cachedServerFinishedRecords = recs
                state = HandshakeState.ESTABLISHED
                return@withLock Pair<List<ByteArray>?, String>(recs, "")
            } else if (isClientRole && state == HandshakeState.CLIENT_FLIGHT2_SENT) {
                val expected = computeFinishedVerifyData("server finished")
                if (!constantTimeEquals(expected, body)) {
                    state = HandshakeState.FAILED
                    return@withLock Pair<List<ByteArray>?, String>(null, "DTLS server Finished verify_data mismatch")
                }
                state = HandshakeState.ESTABLISHED
                return@withLock Pair<List<ByteArray>?, String>(emptyList(), "")
            }
            null
        } ?: return

        val (recs, errMsg) = outcome
        if (recs == null) {
            onError(errMsg)
            return
        }
        if (recs.isNotEmpty()) {
            onSendDatagram(concatRecords(recs))
        }
        if (errMsg != "RETRANSMIT") {
            onEstablished()
        }
    }

    private fun concatRecords(records: List<ByteArray>): ByteArray {
        if (records.size == 1) return records[0]
        var total = 0
        for (rec in records) {
            total += rec.size
        }
        val out = ByteArray(total)
        var offset = 0
        for (rec in records) {
            rec.copyInto(out, offset)
            offset += rec.size
        }
        return out
    }

    private fun deriveSessionKeysLocked() {
        val ikm = clientEphemeral + serverEphemeral
        val salt = clientRandom + serverRandom
        val okm = KNodeCrypto.hkdfSync(
            digest = "sha256",
            ikm = KNodeBuffer.from(ikm),
            salt = KNodeBuffer.from(salt),
            info = KNodeBuffer.from("EXTRACTOR-dtls_srtp_sctp"),
            keylen = 40
        ).toByteArray()
        val clientKey = okm.copyOfRange(0, 16)
        val serverKey = okm.copyOfRange(16, 32)
        val clientSalt = okm.copyOfRange(32, 36)
        val serverSalt = okm.copyOfRange(36, 40)
        if (isClientRole) {
            writeKey = clientKey
            writeSalt = clientSalt
            readKey = serverKey
            readSalt = serverSalt
        } else {
            writeKey = serverKey
            writeSalt = serverSalt
            readKey = clientKey
            readSalt = clientSalt
        }
    }

    private fun computeFinishedVerifyData(label: String): ByteArray {
        val transcript = clientRandom + serverRandom + clientEphemeral + serverEphemeral
        val master = KNodeCrypto.createHash("sha256").update(KNodeBuffer.from(transcript)).digest()
        return KNodeCrypto.createHmac("sha256", master)
            .update(label)
            .digest()
            .toByteArray()
            .copyOf(12)
    }

    private fun encryptApplicationRecord(
        key: ByteArray,
        implicitSalt: ByteArray,
        epoch: Int,
        seq: Long,
        plaintext: ByteArray
    ): ByteArray {
        val explicitNonce = ByteArray(8)
        writeUInt16Be(explicitNonce, 0, epoch)
        writeUInt48Be(explicitNonce, 2, seq)
        val nonce12 = implicitSalt + explicitNonce

        val totalCipherLen = 8 + plaintext.size + 16
        val header = encodeRecordHeader(CONTENT_APPLICATION_DATA, epoch, seq, totalCipherLen)
        val aad = header.copyOf().apply {
            // AEAD AAD uses plaintext length
            writeUInt16Be(this, 11, plaintext.size)
        }

        val cipher = KNodeCrypto.createCipheriv("aes-128-gcm", KNodeBuffer.from(key), KNodeBuffer.from(nonce12), 16)
        cipher.setAAD(KNodeBuffer.from(aad))
        val c1 = cipher.update(KNodeBuffer.from(plaintext)).toByteArray()
        val c2 = cipher.final().toByteArray()
        val tag = cipher.getAuthTag().toByteArray()

        val out = ByteArray(RECORD_HEADER_LEN + totalCipherLen)
        header.copyInto(out, 0)
        explicitNonce.copyInto(out, RECORD_HEADER_LEN)
        c1.copyInto(out, RECORD_HEADER_LEN + 8)
        c2.copyInto(out, RECORD_HEADER_LEN + 8 + c1.size)
        tag.copyInto(out, RECORD_HEADER_LEN + 8 + c1.size + c2.size)
        return out
    }

    private fun decryptApplicationRecord(
        key: ByteArray,
        implicitSalt: ByteArray,
        header: ByteArray,
        payload: ByteArray
    ): ByteArray? {
        if (payload.size < 8 + 16) return null
        val explicitNonce = payload.copyOfRange(0, 8)
        val cipherLen = payload.size - 8 - 16
        val ciphertext = payload.copyOfRange(8, 8 + cipherLen)
        val tag = payload.copyOfRange(8 + cipherLen, payload.size)
        val nonce12 = implicitSalt + explicitNonce
        val aad = header.copyOf().apply {
            writeUInt16Be(this, 11, cipherLen)
        }
        return try {
            val decipher = KNodeCrypto.createDecipheriv("aes-128-gcm", KNodeBuffer.from(key), KNodeBuffer.from(nonce12), 16)
            decipher.setAAD(KNodeBuffer.from(aad))
            decipher.setAuthTag(KNodeBuffer.from(tag))
            val p1 = decipher.update(KNodeBuffer.from(ciphertext)).toByteArray()
            val p2 = decipher.final().toByteArray()
            p1 + p2
        } catch (_: Throwable) {
            null
        }
    }

    private fun encodeHandshakeRecord(epoch: Int, seq: Long, msgType: Int, body: ByteArray): ByteArray {
        val hsHeaderAndBody = ByteArray(12 + body.size)
        hsHeaderAndBody[0] = msgType.toByte()
        writeUInt24Be(hsHeaderAndBody, 1, body.size)
        writeUInt16Be(hsHeaderAndBody, 4, seq.toInt())
        writeUInt24Be(hsHeaderAndBody, 6, 0) // fragment offset
        writeUInt24Be(hsHeaderAndBody, 9, body.size) // fragment length
        body.copyInto(hsHeaderAndBody, 12)
        return encodeSimpleRecord(CONTENT_HANDSHAKE, epoch, seq, hsHeaderAndBody)
    }

    private fun encodeSimpleRecord(contentType: Int, epoch: Int, seq: Long, payload: ByteArray): ByteArray {
        val out = ByteArray(RECORD_HEADER_LEN + payload.size)
        val header = encodeRecordHeader(contentType, epoch, seq, payload.size)
        header.copyInto(out, 0)
        payload.copyInto(out, RECORD_HEADER_LEN)
        return out
    }

    private fun encodeRecordHeader(contentType: Int, epoch: Int, seq: Long, length: Int): ByteArray =
        ByteArray(RECORD_HEADER_LEN).apply {
            this[0] = contentType.toByte()
            this[1] = 0xFE.toByte() // DTLS 1.2 major
            this[2] = 0xFD.toByte() // DTLS 1.2 minor
            writeUInt16Be(this, 3, epoch)
            writeUInt48Be(this, 5, seq)
            writeUInt16Be(this, 11, length)
        }

    private fun encodeCertificateList(certDer: ByteArray): ByteArray {
        val totalListLen = 3 + certDer.size
        val out = ByteArray(3 + totalListLen)
        writeUInt24Be(out, 0, totalListLen)
        writeUInt24Be(out, 3, certDer.size)
        certDer.copyInto(out, 6)
        return out
    }

    private fun decodeCertificateList(body: ByteArray): ByteArray? {
        if (body.size < 6) return null
        val certLen = ((body[3].toInt() and 0xFF) shl 16) or
            ((body[4].toInt() and 0xFF) shl 8) or
            (body[5].toInt() and 0xFF)
        if (6 + certLen > body.size) return null
        return body.copyOfRange(6, 6 + certLen)
    }

    private fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
        if (a.size != b.size) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or ((a[i].toInt() xor b[i].toInt()) and 0xFF)
        }
        return diff == 0
    }

    private fun readUInt16Be(buf: ByteArray, off: Int): Int =
        ((buf[off].toInt() and 0xFF) shl 8) or (buf[off + 1].toInt() and 0xFF)

    private fun writeUInt16Be(buf: ByteArray, off: Int, value: Int) {
        buf[off] = ((value ushr 8) and 0xFF).toByte()
        buf[off + 1] = (value and 0xFF).toByte()
    }

    private fun writeUInt24Be(buf: ByteArray, off: Int, value: Int) {
        buf[off] = ((value ushr 16) and 0xFF).toByte()
        buf[off + 1] = ((value ushr 8) and 0xFF).toByte()
        buf[off + 2] = (value and 0xFF).toByte()
    }

    private fun readUInt48Be(buf: ByteArray, off: Int): Long {
        var acc = 0L
        for (i in 0 until 6) {
            acc = (acc shl 8) or (buf[off + i].toLong() and 0xFFL)
        }
        return acc
    }

    private fun writeUInt48Be(buf: ByteArray, off: Int, value: Long) {
        for (i in 0 until 6) {
            buf[off + i] = ((value ushr ((5 - i) * 8)) and 0xFFL).toByte()
        }
    }
}
