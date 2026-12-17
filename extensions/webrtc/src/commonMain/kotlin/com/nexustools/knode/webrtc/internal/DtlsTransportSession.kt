package com.nexustools.knode.webrtc.internal

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.webrtc.RtcCertificate
import kotlin.time.TimeSource

/**
 * Genuine RFC 6347 DTLS 1.2 session implementing stateless `HelloVerifyRequest` cookie exchange,
 * cipher suite negotiation (`TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256` /
 * `TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256`), RFC 7748 X25519 ECDHE key agreement, X.509 certificate
 * fingerprint verification, `ServerKeyExchange`/`CertificateVerify` signatures, RFC 5246 TLS 1.2
 * PRF-SHA256 `master_secret` + key expansion, and AEAD-encrypted `Finished` & `ApplicationData`
 * records.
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

        const val CIPHER_TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256: Int = 0xC02B
        const val CIPHER_TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256: Int = 0xC02F
        private const val NAMED_CURVE_X25519: Int = 0x001D
        private const val ECC_CURVE_TYPE_NAMED: Int = 3

        private const val HS_CLIENT_HELLO: Int = 1
        private const val HS_SERVER_HELLO: Int = 2
        private const val HS_HELLO_VERIFY_REQUEST: Int = 3
        private const val HS_CERTIFICATE: Int = 11
        private const val HS_SERVER_KEY_EXCHANGE: Int = 12
        private const val HS_CERTIFICATE_REQUEST: Int = 13
        private const val HS_SERVER_HELLO_DONE: Int = 14
        private const val HS_CERTIFICATE_VERIFY: Int = 15
        private const val HS_CLIENT_KEY_EXCHANGE: Int = 16
        private const val HS_FINISHED: Int = 20

        private const val EXT_SUPPORTED_GROUPS: Int = 0x000A
        private const val EXT_SIGNATURE_ALGORITHMS: Int = 0x000D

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
        CLIENT_HELLO_COOKIE_SENT,
        SERVER_HELLO_VERIFY_SENT,
        SERVER_FLIGHT_SENT,
        CLIENT_FLIGHT2_SENT,
        ESTABLISHED,
        FAILED
    }

    private val lock = KNodePlatformLock()
    private val cookieSecret: ByteArray = KNodeCrypto.randomBytes(32).toByteArray()
    private var isClientRole: Boolean = false
    private var roleConfigured: Boolean = false
    private var expectedRemoteFingerprint: String? = null
    private var state: HandshakeState = HandshakeState.IDLE

    private var negotiatedCipherSuite: Int = 0
    private var clientRandom: ByteArray = ByteArray(0)
    private var serverRandom: ByteArray = ByteArray(0)
    private var clientEcdhePriv: ByteArray = ByteArray(0)
    private var clientEcdhePub: ByteArray = ByteArray(0)
    private var serverEcdhePriv: ByteArray = ByteArray(0)
    private var serverEcdhePub: ByteArray = ByteArray(0)
    private var masterSecret: ByteArray = ByteArray(0)
    private var peerPublicKeyPem: String? = null
    private var peerIsRsa: Boolean = false
    private var remoteCipherActive: Boolean = false

    private val transcriptMessages = ArrayList<ByteArray>()

    private var writeKey: ByteArray? = null
    private var writeSalt: ByteArray? = null
    private var readKey: ByteArray? = null
    private var readSalt: ByteArray? = null
    private var outboundSeqEpoch0: Long = 0L
    private var outboundSeqEpoch1: Long = 0L

    private var cachedClientHelloRecord: ByteArray? = null
    private var cachedServerHelloVerifyRecord: ByteArray? = null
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
                val body = buildClientHelloBody(clientRandom, ByteArray(0))
                val rec = encodeHandshakeRecord(
                    epoch = 0,
                    recordSeq = outboundSeqEpoch0++,
                    msgSeq = 0,
                    msgType = HS_CLIENT_HELLO,
                    body = body
                )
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
                HandshakeState.CLIENT_HELLO_SENT,
                HandshakeState.CLIENT_HELLO_COOKIE_SENT -> listOfNotNull(cachedClientHelloRecord)
                HandshakeState.SERVER_HELLO_VERIFY_SENT -> listOfNotNull(cachedServerHelloVerifyRecord)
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

    internal fun encryptApplicationData(plaintext: ByteArray): ByteArray? = lock.withLock {
        if (state != HandshakeState.ESTABLISHED) return@withLock null
        val wk = writeKey ?: return@withLock null
        val ws = writeSalt ?: return@withLock null
        val seq = outboundSeqEpoch1++
        encryptRecord(wk, ws, CONTENT_APPLICATION_DATA, epoch = 1, seq = seq, plaintext = plaintext)
    }

    fun sendApplicationData(plaintext: ByteArray) {
        val record = encryptApplicationData(plaintext) ?: return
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
                CONTENT_APPLICATION_DATA -> {
                    if (epoch >= 1) {
                        handleApplicationRecord(header, payload)
                    }
                }
                CONTENT_HANDSHAKE -> {
                    val plaintext = if (epoch >= 1) {
                        val decrypted = lock.withLock {
                            if (!remoteCipherActive) return@withLock null
                            val rk = readKey ?: return@withLock null
                            val rs = readSalt ?: return@withLock null
                            decryptRecord(rk, rs, header, payload)
                        } ?: continue
                        decrypted
                    } else {
                        payload
                    }
                    handleHandshakeRecord(epoch, seq, plaintext)
                }
                CONTENT_CHANGE_CIPHER_SPEC -> {
                    if (payload.size == 1 && payload[0] == 0x01.toByte()) {
                        lock.withLock {
                            if (writeKey != null && readKey != null) {
                                remoteCipherActive = true
                            }
                        }
                    }
                }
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
            decryptRecord(rk, rs, header, payload)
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
        val rawMessage = payload.copyOfRange(0, 12 + bodyLen)
        val body = payload.copyOfRange(12, 12 + bodyLen)

        when (msgType) {
            HS_CLIENT_HELLO -> handleClientHello(rawMessage, body)
            HS_HELLO_VERIFY_REQUEST -> handleHelloVerifyRequest(body)
            HS_SERVER_HELLO -> handleServerHello(rawMessage, body)
            HS_CERTIFICATE -> handleCertificate(rawMessage, body)
            HS_SERVER_KEY_EXCHANGE -> handleServerKeyExchange(rawMessage, body)
            HS_CERTIFICATE_REQUEST -> handleCertificateRequest(rawMessage)
            HS_SERVER_HELLO_DONE -> handleServerHelloDone(rawMessage)
            HS_CLIENT_KEY_EXCHANGE -> handleClientKeyExchange(rawMessage, body)
            HS_CERTIFICATE_VERIFY -> handleCertificateVerify(rawMessage, body)
            HS_FINISHED -> handleFinished(epoch, seq, rawMessage, body)
        }
    }

    private fun handleClientHello(rawMessage: ByteArray, body: ByteArray) {
        val parsed = parseClientHello(body) ?: run {
            failWithError("Malformed DTLS ClientHello")
            return
        }
        val outcome = lock.withLock {
            if (!roleConfigured || isClientRole) return@withLock null
            if (state == HandshakeState.ESTABLISHED || state == HandshakeState.FAILED) return@withLock null

            val localSuite = if (localCert.algorithm.startsWith("RSA", ignoreCase = true)) {
                CIPHER_TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256
            } else {
                CIPHER_TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256
            }
            if (localSuite !in parsed.cipherSuites) {
                state = HandshakeState.FAILED
                return@withLock null to "No compatible DTLS ECDHE AES-128-GCM cipher suite offered"
            }

            if (parsed.cookie.isEmpty()) {
                if (state == HandshakeState.SERVER_HELLO_VERIFY_SENT && cachedServerHelloVerifyRecord != null) {
                    return@withLock listOf(cachedServerHelloVerifyRecord!!) to null
                }
                val cookie = computeServerCookie(parsed.random)
                val hvrBody = ByteArray(3 + cookie.size).apply {
                    this[0] = 0xFE.toByte()
                    this[1] = 0xFD.toByte()
                    this[2] = cookie.size.toByte()
                    cookie.copyInto(this, 3)
                }
                val hvrRec = encodeHandshakeRecord(
                    epoch = 0,
                    recordSeq = outboundSeqEpoch0++,
                    msgSeq = 0,
                    msgType = HS_HELLO_VERIFY_REQUEST,
                    body = hvrBody
                )
                cachedServerHelloVerifyRecord = hvrRec
                state = HandshakeState.SERVER_HELLO_VERIFY_SENT
                lastFlightSentMark = TimeSource.Monotonic.markNow()
                return@withLock listOf(hvrRec) to null
            }

            val expectedCookie = computeServerCookie(parsed.random)
            if (!constantTimeEquals(parsed.cookie, expectedCookie)) {
                state = HandshakeState.FAILED
                return@withLock null to "DTLS HelloVerifyRequest cookie verification failed"
            }

            if (state == HandshakeState.SERVER_FLIGHT_SENT && cachedServerFlightRecords.isNotEmpty()) {
                return@withLock cachedServerFlightRecords to null
            }

            negotiatedCipherSuite = localSuite
            clientRandom = parsed.random
            serverRandom = KNodeCrypto.randomBytes(32).toByteArray()
            val (priv, pub) = X25519KeyExchange.generateKeyPair()
            serverEcdhePriv = priv
            serverEcdhePub = pub

            transcriptMessages.clear()
            transcriptMessages.add(rawMessage)

            val shBody = buildServerHelloBody(serverRandom, localSuite)
            val certBody = encodeCertificateList(localCert.certificateDer)
            val serverParams = buildServerEcdhParams(pub)
            val signedBytes = clientRandom + serverRandom + serverParams
            val sig = KNodeCrypto.sign("sha256", KNodeBuffer.wrap(signedBytes), localCert.privateKeyPem).toByteArray()
            val sigAlgPair = if (localSuite == CIPHER_TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256) {
                byteArrayOf(0x04, 0x01)
            } else {
                byteArrayOf(0x04, 0x03)
            }
            val skeBody = ByteArray(serverParams.size + 4 + sig.size).apply {
                serverParams.copyInto(this, 0)
                this[serverParams.size] = sigAlgPair[0]
                this[serverParams.size + 1] = sigAlgPair[1]
                writeUInt16Be(this, serverParams.size + 2, sig.size)
                sig.copyInto(this, serverParams.size + 4)
            }
            val crBody = buildCertificateRequestBody()
            val shdBody = ByteArray(0)

            val hs1 = buildHandshakeMessage(HS_SERVER_HELLO, 1, shBody)
            val hs2 = buildHandshakeMessage(HS_CERTIFICATE, 2, certBody)
            val hs3 = buildHandshakeMessage(HS_SERVER_KEY_EXCHANGE, 3, skeBody)
            val hs4 = buildHandshakeMessage(HS_CERTIFICATE_REQUEST, 4, crBody)
            val hs5 = buildHandshakeMessage(HS_SERVER_HELLO_DONE, 5, shdBody)
            transcriptMessages.addAll(listOf(hs1, hs2, hs3, hs4, hs5))

            val recs = listOf(
                encodeSimpleRecord(CONTENT_HANDSHAKE, 0, outboundSeqEpoch0++, hs1),
                encodeSimpleRecord(CONTENT_HANDSHAKE, 0, outboundSeqEpoch0++, hs2),
                encodeSimpleRecord(CONTENT_HANDSHAKE, 0, outboundSeqEpoch0++, hs3),
                encodeSimpleRecord(CONTENT_HANDSHAKE, 0, outboundSeqEpoch0++, hs4),
                encodeSimpleRecord(CONTENT_HANDSHAKE, 0, outboundSeqEpoch0++, hs5)
            )
            cachedServerFlightRecords = recs
            state = HandshakeState.SERVER_FLIGHT_SENT
            lastFlightSentMark = TimeSource.Monotonic.markNow()
            recs to null
        } ?: return

        val (recs, err) = outcome
        if (err != null) {
            onError(err)
            return
        }
        if (recs != null && recs.isNotEmpty()) {
            onSendDatagram(concatRecords(recs))
        }
    }

    private fun handleHelloVerifyRequest(body: ByteArray) {
        if (body.size < 3) return
        val cookieLen = body[2].toInt() and 0xFF
        if (3 + cookieLen > body.size || cookieLen == 0) return
        val cookie = body.copyOfRange(3, 3 + cookieLen)
        val recToSend = lock.withLock {
            if (!isClientRole || state != HandshakeState.CLIENT_HELLO_SENT) return@withLock null
            val chBody = buildClientHelloBody(clientRandom, cookie)
            val hs = buildHandshakeMessage(HS_CLIENT_HELLO, 1, chBody)
            transcriptMessages.clear()
            transcriptMessages.add(hs)
            val rec = encodeSimpleRecord(CONTENT_HANDSHAKE, 0, outboundSeqEpoch0++, hs)
            cachedClientHelloRecord = rec
            state = HandshakeState.CLIENT_HELLO_COOKIE_SENT
            lastFlightSentMark = TimeSource.Monotonic.markNow()
            rec
        } ?: return
        onSendDatagram(recToSend)
    }

    private fun handleServerHello(rawMessage: ByteArray, body: ByteArray) {
        if (body.size < 38) return
        val sRand = body.copyOfRange(2, 34)
        val sidLen = body[34].toInt() and 0xFF
        if (35 + sidLen + 3 > body.size) return
        val suite = readUInt16Be(body, 35 + sidLen)
        val err = lock.withLock {
            if (!isClientRole || (state != HandshakeState.CLIENT_HELLO_COOKIE_SENT && state != HandshakeState.CLIENT_HELLO_SENT)) {
                return@withLock null
            }
            if (suite != CIPHER_TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256 &&
                suite != CIPHER_TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256
            ) {
                state = HandshakeState.FAILED
                return@withLock "Unsupported DTLS ServerHello cipher suite 0x${suite.toString(16)}"
            }
            serverRandom = sRand
            negotiatedCipherSuite = suite
            transcriptMessages.add(rawMessage)
            null
        }
        if (err != null) {
            onError(err)
        }
    }

    private fun handleCertificate(rawMessage: ByteArray, body: ByteArray) {
        val certDer = decodeCertificateList(body) ?: return
        val actualFp = DtlsCertificateGenerator.sha256Fingerprint(certDer)
        val extractedPubPem = DtlsCertificateGenerator.extractPublicKeyPemFromCertDer(certDer)
        val mismatchError = lock.withLock {
            if (state == HandshakeState.ESTABLISHED || state == HandshakeState.FAILED) {
                return@withLock null
            }
            if ((isClientRole && state != HandshakeState.CLIENT_HELLO_COOKIE_SENT) ||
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
                peerIsRsa = extractedPubPem.contains("PUBLIC KEY") && certIsRsaKey(certDer)
                transcriptMessages.add(rawMessage)
                null
            }
        }
        if (mismatchError != null) {
            onError(mismatchError)
        }
    }

    private fun handleServerKeyExchange(rawMessage: ByteArray, body: ByteArray) {
        if (body.size < 40) return
        val curveType = body[0].toInt() and 0xFF
        val namedCurve = readUInt16Be(body, 1)
        val pubLen = body[3].toInt() and 0xFF
        if (curveType != ECC_CURVE_TYPE_NAMED || namedCurve != NAMED_CURVE_X25519 || pubLen != 32) {
            failWithError("Unsupported DTLS ServerKeyExchange curve parameters")
            return
        }
        if (4 + pubLen + 4 > body.size) return
        val serverParams = body.copyOfRange(0, 4 + pubLen)
        val sPub = body.copyOfRange(4, 4 + pubLen)
        val sigLen = readUInt16Be(body, 4 + pubLen + 2)
        if (4 + pubLen + 4 + sigLen > body.size) return
        val sig = body.copyOfRange(4 + pubLen + 4, 4 + pubLen + 4 + sigLen)

        val err = lock.withLock {
            if (!isClientRole || state != HandshakeState.CLIENT_HELLO_COOKIE_SENT) return@withLock null
            val pubPem = peerPublicKeyPem ?: return@withLock "Missing server certificate before ServerKeyExchange"
            val signedBytes = clientRandom + serverRandom + serverParams
            val valid = KNodeCrypto.verify("sha256", KNodeBuffer.wrap(signedBytes), pubPem, KNodeBuffer.wrap(sig))
            if (!valid) {
                state = HandshakeState.FAILED
                "DTLS ServerKeyExchange signature verification failed"
            } else {
                serverEcdhePub = sPub
                transcriptMessages.add(rawMessage)
                null
            }
        }
        if (err != null) {
            onError(err)
        }
    }

    private fun handleCertificateRequest(rawMessage: ByteArray) {
        lock.withLock {
            if (isClientRole && state == HandshakeState.CLIENT_HELLO_COOKIE_SENT) {
                transcriptMessages.add(rawMessage)
            }
        }
    }

    private fun handleServerHelloDone(rawMessage: ByteArray) {
        val outcome = lock.withLock {
            if (!isClientRole || state != HandshakeState.CLIENT_HELLO_COOKIE_SENT) return@withLock null
            if (peerPublicKeyPem == null || serverEcdhePub.size != 32) return@withLock null
            transcriptMessages.add(rawMessage)

            val (priv, pub) = X25519KeyExchange.generateKeyPair()
            clientEcdhePriv = priv
            clientEcdhePub = pub
            val sharedSecret = X25519KeyExchange.scalarMult(priv, serverEcdhePub)
            if (X25519KeyExchange.isAllZero(sharedSecret)) {
                state = HandshakeState.FAILED
                return@withLock null to "DTLS X25519 shared secret validation failed"
            }
            deriveSessionKeysLocked(sharedSecret)
            sharedSecret.fill(0)
            clientEcdhePriv.fill(0)

            val certHs = buildHandshakeMessage(HS_CERTIFICATE, 2, encodeCertificateList(localCert.certificateDer))
            val ckeBody = ByteArray(1 + pub.size).apply {
                this[0] = pub.size.toByte()
                pub.copyInto(this, 1)
            }
            val ckeHs = buildHandshakeMessage(HS_CLIENT_KEY_EXCHANGE, 3, ckeBody)
            transcriptMessages.add(certHs)
            transcriptMessages.add(ckeHs)

            val cvPayload = concatRecords(transcriptMessages)
            val cvSig = KNodeCrypto.sign("sha256", KNodeBuffer.wrap(cvPayload), localCert.privateKeyPem).toByteArray()
            val sigAlgPair = if (localCert.algorithm.startsWith("RSA", ignoreCase = true)) {
                byteArrayOf(0x04, 0x01)
            } else {
                byteArrayOf(0x04, 0x03)
            }
            val cvBody = ByteArray(4 + cvSig.size).apply {
                this[0] = sigAlgPair[0]
                this[1] = sigAlgPair[1]
                writeUInt16Be(this, 2, cvSig.size)
                cvSig.copyInto(this, 4)
            }
            val cvHs = buildHandshakeMessage(HS_CERTIFICATE_VERIFY, 4, cvBody)
            transcriptMessages.add(cvHs)

            val finishedVerifyData = computeFinishedVerifyDataLocked("client finished")
            val finHs = buildHandshakeMessage(HS_FINISHED, 5, finishedVerifyData)
            transcriptMessages.add(finHs)

            val wk = writeKey!!
            val ws = writeSalt!!
            val recs = listOf(
                encodeSimpleRecord(CONTENT_HANDSHAKE, 0, outboundSeqEpoch0++, certHs),
                encodeSimpleRecord(CONTENT_HANDSHAKE, 0, outboundSeqEpoch0++, ckeHs),
                encodeSimpleRecord(CONTENT_HANDSHAKE, 0, outboundSeqEpoch0++, cvHs),
                encodeSimpleRecord(CONTENT_CHANGE_CIPHER_SPEC, 0, outboundSeqEpoch0++, byteArrayOf(0x01)),
                encryptRecord(wk, ws, CONTENT_HANDSHAKE, epoch = 1, seq = outboundSeqEpoch1++, plaintext = finHs)
            )
            cachedClientFlight2Records = recs
            state = HandshakeState.CLIENT_FLIGHT2_SENT
            lastFlightSentMark = TimeSource.Monotonic.markNow()
            recs to null
        } ?: return

        val (recs, err) = outcome
        if (err != null) {
            onError(err)
            return
        }
        if (recs != null && recs.isNotEmpty()) {
            onSendDatagram(concatRecords(recs))
        }
    }

    private fun handleClientKeyExchange(rawMessage: ByteArray, body: ByteArray) {
        if (body.size < 33) return
        val pubLen = body[0].toInt() and 0xFF
        if (pubLen != 32 || 1 + pubLen > body.size) return
        val cPub = body.copyOfRange(1, 33)
        val err = lock.withLock {
            if (isClientRole || state != HandshakeState.SERVER_FLIGHT_SENT) return@withLock null
            if (serverEcdhePriv.size != 32) return@withLock "Missing server ECDHE private key"
            val sharedSecret = X25519KeyExchange.scalarMult(serverEcdhePriv, cPub)
            if (X25519KeyExchange.isAllZero(sharedSecret)) {
                state = HandshakeState.FAILED
                return@withLock "DTLS X25519 shared secret validation failed"
            }
            clientEcdhePub = cPub
            deriveSessionKeysLocked(sharedSecret)
            sharedSecret.fill(0)
            serverEcdhePriv.fill(0)
            transcriptMessages.add(rawMessage)
            null
        }
        if (err != null) {
            onError(err)
        }
    }

    private fun handleCertificateVerify(rawMessage: ByteArray, body: ByteArray) {
        if (body.size < 4) return
        val sigLen = readUInt16Be(body, 2)
        if (4 + sigLen > body.size) return
        val sig = body.copyOfRange(4, 4 + sigLen)

        val err = lock.withLock {
            if (isClientRole || state != HandshakeState.SERVER_FLIGHT_SENT) return@withLock null
            val pubPem = peerPublicKeyPem ?: return@withLock "Missing client certificate before CertificateVerify"
            if (clientEcdhePub.size != 32 || masterSecret.isEmpty()) {
                return@withLock "Missing ECDHE key agreement state before CertificateVerify"
            }
            val signedBytes = concatRecords(transcriptMessages)
            val valid = KNodeCrypto.verify("sha256", KNodeBuffer.wrap(signedBytes), pubPem, KNodeBuffer.wrap(sig))
            if (!valid) {
                state = HandshakeState.FAILED
                "DTLS CertificateVerify signature verification failed"
            } else {
                transcriptMessages.add(rawMessage)
                null
            }
        }
        if (err != null) {
            onError(err)
        }
    }

    private fun handleFinished(epoch: Int, seq: Long, rawMessage: ByteArray, body: ByteArray) {
        if (epoch < 1 || seq < 0L || body.size != 12) return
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
                if (masterSecret.isEmpty()) {
                    state = HandshakeState.FAILED
                    return@withLock Pair<List<ByteArray>?, String>(null, "DTLS master secret missing before Finished")
                }
                val expected = computeFinishedVerifyDataLocked("client finished")
                if (!constantTimeEquals(expected, body)) {
                    state = HandshakeState.FAILED
                    return@withLock Pair<List<ByteArray>?, String>(null, "DTLS client Finished verify_data mismatch")
                }
                transcriptMessages.add(rawMessage)
                val serverFinished = computeFinishedVerifyDataLocked("server finished")
                val finHs = buildHandshakeMessage(HS_FINISHED, 6, serverFinished)
                val wk = writeKey!!
                val ws = writeSalt!!
                val recs = listOf(
                    encodeSimpleRecord(CONTENT_CHANGE_CIPHER_SPEC, 0, outboundSeqEpoch0++, byteArrayOf(0x01)),
                    encryptRecord(wk, ws, CONTENT_HANDSHAKE, epoch = 1, seq = outboundSeqEpoch1++, plaintext = finHs)
                )
                cachedServerFinishedRecords = recs
                masterSecret.fill(0)
                state = HandshakeState.ESTABLISHED
                return@withLock Pair<List<ByteArray>?, String>(recs, "")
            } else if (isClientRole && state == HandshakeState.CLIENT_FLIGHT2_SENT) {
                if (masterSecret.isEmpty()) {
                    state = HandshakeState.FAILED
                    return@withLock Pair<List<ByteArray>?, String>(null, "DTLS master secret missing before Finished")
                }
                val expected = computeFinishedVerifyDataLocked("server finished")
                if (!constantTimeEquals(expected, body)) {
                    state = HandshakeState.FAILED
                    return@withLock Pair<List<ByteArray>?, String>(null, "DTLS server Finished verify_data mismatch")
                }
                masterSecret.fill(0)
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

    private fun failWithError(message: String) {
        lock.withLock { state = HandshakeState.FAILED }
        onError(message)
    }

    private fun computeServerCookie(cRand: ByteArray): ByteArray =
        KNodeCrypto.createHmac("sha256", KNodeBuffer.wrap(cookieSecret))
            .update(KNodeBuffer.wrap(cRand))
            .digest()
            .toByteArray()

    private fun deriveSessionKeysLocked(preMasterSecret: ByteArray) {
        masterSecret = tls12PrfSha256(
            secret = preMasterSecret,
            label = "master secret",
            seed = clientRandom + serverRandom,
            outputLen = 48
        )
        val keyBlock = tls12PrfSha256(
            secret = masterSecret,
            label = "key expansion",
            seed = serverRandom + clientRandom,
            outputLen = 40
        )
        val clientKey = keyBlock.copyOfRange(0, 16)
        val serverKey = keyBlock.copyOfRange(16, 32)
        val clientSalt = keyBlock.copyOfRange(32, 36)
        val serverSalt = keyBlock.copyOfRange(36, 40)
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

    private fun computeFinishedVerifyDataLocked(label: String): ByteArray {
        val transcriptHash = KNodeCrypto.createHash("sha256")
            .update(KNodeBuffer.wrap(concatRecords(transcriptMessages)))
            .digest()
            .toByteArray()
        return tls12PrfSha256(
            secret = masterSecret,
            label = label,
            seed = transcriptHash,
            outputLen = 12
        )
    }

    /**
     * RFC 5246 §5 TLS 1.2 PRF using HMAC-SHA256.
     */
    private fun tls12PrfSha256(secret: ByteArray, label: String, seed: ByteArray, outputLen: Int): ByteArray {
        val labelAndSeed = label.encodeToByteArray() + seed
        val out = ByteArray(outputLen)
        var a = hmacSha256(secret, labelAndSeed)
        var pos = 0
        while (pos < outputLen) {
            val block = hmacSha256(secret, a + labelAndSeed)
            val take = minOf(block.size, outputLen - pos)
            block.copyInto(out, pos, 0, take)
            pos += take
            if (pos < outputLen) {
                a = hmacSha256(secret, a)
            }
        }
        return out
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray =
        KNodeCrypto.createHmac("sha256", KNodeBuffer.wrap(key))
            .update(KNodeBuffer.wrap(data))
            .digest()
            .toByteArray()

    private fun buildClientHelloBody(cRand: ByteArray, cookie: ByteArray): ByteArray {
        val extGroups = byteArrayOf(
            0x00, EXT_SUPPORTED_GROUPS.toByte(),
            0x00, 0x04,
            0x00, 0x02,
            0x00, NAMED_CURVE_X25519.toByte()
        )
        val extSigAlgs = byteArrayOf(
            0x00, EXT_SIGNATURE_ALGORITHMS.toByte(),
            0x00, 0x06,
            0x00, 0x04,
            0x04, 0x03, // ecdsa_secp256r1_sha256
            0x04, 0x01  // rsa_pkcs1_sha256
        )
        val extTotalLen = extGroups.size + extSigAlgs.size
        val len = 2 + 32 + 1 + 1 + cookie.size + 2 + 4 + 2 + 2 + extTotalLen
        val out = ByteArray(len)
        var pos = 0
        out[pos++] = 0xFE.toByte()
        out[pos++] = 0xFD.toByte()
        cRand.copyInto(out, pos)
        pos += 32
        out[pos++] = 0 // session_id_len
        out[pos++] = cookie.size.toByte()
        if (cookie.isNotEmpty()) {
            cookie.copyInto(out, pos)
            pos += cookie.size
        }
        writeUInt16Be(out, pos, 4)
        pos += 2
        writeUInt16Be(out, pos, CIPHER_TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256)
        pos += 2
        writeUInt16Be(out, pos, CIPHER_TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256)
        pos += 2
        out[pos++] = 1 // compression_methods_len
        out[pos++] = 0 // null compression
        writeUInt16Be(out, pos, extTotalLen)
        pos += 2
        extGroups.copyInto(out, pos)
        pos += extGroups.size
        extSigAlgs.copyInto(out, pos)
        return out
    }

    private data class ParsedClientHello(val random: ByteArray, val cookie: ByteArray, val cipherSuites: List<Int>)

    private fun parseClientHello(body: ByteArray): ParsedClientHello? {
        if (body.size < 38) return null
        val random = body.copyOfRange(2, 34)
        var pos = 34
        val sidLen = body[pos++].toInt() and 0xFF
        if (pos + sidLen + 1 > body.size) return null
        pos += sidLen
        val cookieLen = body[pos++].toInt() and 0xFF
        if (pos + cookieLen + 2 > body.size) return null
        val cookie = body.copyOfRange(pos, pos + cookieLen)
        pos += cookieLen
        val csLen = readUInt16Be(body, pos)
        pos += 2
        if (csLen < 2 || (csLen and 1) != 0 || pos + csLen > body.size) return null
        val suites = ArrayList<Int>(csLen / 2)
        var off = 0
        while (off < csLen) {
            suites.add(readUInt16Be(body, pos + off))
            off += 2
        }
        return ParsedClientHello(random, cookie, suites)
    }

    private fun buildServerHelloBody(sRand: ByteArray, cipherSuite: Int): ByteArray =
        ByteArray(38).apply {
            this[0] = 0xFE.toByte()
            this[1] = 0xFD.toByte()
            sRand.copyInto(this, 2)
            this[34] = 0 // session_id_len
            writeUInt16Be(this, 35, cipherSuite)
            this[37] = 0 // null compression
        }

    private fun buildServerEcdhParams(pubKey: ByteArray): ByteArray =
        ByteArray(4 + pubKey.size).apply {
            this[0] = ECC_CURVE_TYPE_NAMED.toByte()
            writeUInt16Be(this, 1, NAMED_CURVE_X25519)
            this[3] = pubKey.size.toByte()
            pubKey.copyInto(this, 4)
        }

    private fun buildCertificateRequestBody(): ByteArray = byteArrayOf(
        0x02, 0x01, 0x40, // certificate_types: rsa_sign(1), ecdsa_sign(64)
        0x00, 0x04, 0x04, 0x03, 0x04, 0x01, // signature_algorithms: sha256+ecdsa, sha256+rsa
        0x00, 0x00 // certificate_authorities length = 0
    )

    private fun certIsRsaKey(certDer: ByteArray): Boolean {
        val rsaOid = byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x01)
        for (i in 0..certDer.size - rsaOid.size) {
            var match = true
            for (j in rsaOid.indices) {
                if (certDer[i + j] != rsaOid[j]) {
                    match = false
                    break
                }
            }
            if (match) return true
        }
        return false
    }

    private fun encryptRecord(
        key: ByteArray,
        implicitSalt: ByteArray,
        contentType: Int,
        epoch: Int,
        seq: Long,
        plaintext: ByteArray
    ): ByteArray {
        val explicitNonce = ByteArray(8)
        writeUInt16Be(explicitNonce, 0, epoch)
        writeUInt48Be(explicitNonce, 2, seq)
        val nonce12 = implicitSalt + explicitNonce

        val totalCipherLen = 8 + plaintext.size + 16
        val header = encodeRecordHeader(contentType, epoch, seq, totalCipherLen)
        val aad = header.copyOf().apply {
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

    private fun decryptRecord(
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
        } catch (err: KNodeException) {
            onError("DTLS AEAD decryption/authentication failed: ${err.message}")
            null
        }
    }

    private fun buildHandshakeMessage(msgType: Int, msgSeq: Int, body: ByteArray): ByteArray {
        val hsHeaderAndBody = ByteArray(12 + body.size)
        hsHeaderAndBody[0] = msgType.toByte()
        writeUInt24Be(hsHeaderAndBody, 1, body.size)
        writeUInt16Be(hsHeaderAndBody, 4, msgSeq)
        writeUInt24Be(hsHeaderAndBody, 6, 0)
        writeUInt24Be(hsHeaderAndBody, 9, body.size)
        body.copyInto(hsHeaderAndBody, 12)
        return hsHeaderAndBody
    }

    private fun encodeHandshakeRecord(
        epoch: Int,
        recordSeq: Long,
        msgSeq: Int,
        msgType: Int,
        body: ByteArray
    ): ByteArray = encodeSimpleRecord(
        contentType = CONTENT_HANDSHAKE,
        epoch = epoch,
        seq = recordSeq,
        payload = buildHandshakeMessage(msgType, msgSeq, body)
    )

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
            this[1] = 0xFE.toByte()
            this[2] = 0xFD.toByte()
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
