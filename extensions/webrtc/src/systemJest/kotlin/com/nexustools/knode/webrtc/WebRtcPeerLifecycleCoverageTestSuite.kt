package com.nexustools.knode.webrtc

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.webrtc.internal.DtlsCertificateGenerator
import com.nexustools.knode.webrtc.internal.DtlsTransportSession
import com.nexustools.knode.webrtc.internal.EcP256KeyGen
import com.nexustools.knode.webrtc.internal.ensureWebRtcKNodeModulesRegistered
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

@JestSuite
val webRtcPeerLifecycleCoverageSuite: JestSuiteNode = jestSuite("WebRtcPeerLifecycleCoverageTest") {

    beforeEach {
        ensureWebRtcKNodeModulesRegistered()
        WebRtcExtension.manager.closeAll()
    }

    afterEach {
        WebRtcExtension.manager.closeAll()
    }

    it("covers StunCodec IPv6, TURN error/permission attributes, and malformed STUN rejection", timeoutMs = 15_000L) {
        val txId = StunCodec.generateTransactionId()
        val req = StunCodec.buildBindingRequest(
            transactionId = txId,
            username = "u1:u2",
            priority = 12345L,
            useCandidate = true,
            iceControlling = 77UL,
            iceControlled = null,
            integrityKey = "secret-key".encodeToByteArray(),
            includeFingerprint = true
        )
        val parsedReq = StunCodec.parse(req, integrityKey = "secret-key".encodeToByteArray())
        expect(parsedReq?.priority).toEqual(12345L)
        expect(parsedReq?.useCandidate).toBe(true)
        expect(parsedReq?.iceControlling).toEqual(77UL)

        val errResp = StunCodec.buildBindingErrorResponse(
            transactionId = txId,
            errorCode = 487,
            reasonPhrase = "Role Conflict",
            integrityKey = "secret-key".encodeToByteArray()
        )
        val parsedErr = StunCodec.parse(errResp, integrityKey = "secret-key".encodeToByteArray())
        expect(parsedErr?.errorCode).toEqual(487)
        expect(parsedErr?.errorReason).toBe("Role Conflict")
        expect(parsedErr?.messageIntegrityValid).toBe(true)

        val ipv6Bind = StunCodec.buildBindingResponse(
            transactionId = txId,
            xorMappedAddress = StunXorAddress("::1", 50001, family = 2),
            includeFingerprint = true
        )
        val parsedV6 = StunCodec.parse(ipv6Bind)
        expect(parsedV6?.xorMappedAddress?.port).toEqual(50001)
        expect(parsedV6?.xorMappedAddress?.family).toEqual(2)

        val ltKey = StunCodec.computeLongTermKey("u", "r", "p")
        val allocReq = StunCodec.buildAllocateRequest(
            transactionId = txId,
            username = "u",
            realm = "r",
            nonce = "n",
            integrityKey = ltKey
        )
        val parsedAlloc = StunCodec.parse(allocReq, integrityKey = ltKey)
        expect(parsedAlloc?.realm).toBe("r")
        expect(parsedAlloc?.nonce).toBe("n")
        expect(parsedAlloc?.messageIntegrityValid).toBe(true)

        val permReq = StunCodec.buildCreatePermissionRequest(
            transactionId = txId,
            peerAddresses = listOf(StunXorAddress("127.0.0.1", 40001)),
            username = "u",
            realm = "r",
            nonce = "n",
            integrityKey = ltKey
        )
        val parsedPerm = StunCodec.parse(permReq, integrityKey = ltKey)
        expect(parsedPerm?.xorPeerAddresses?.single()?.port).toEqual(40001)

        val sendInd = StunCodec.buildSendIndication(StunXorAddress("127.0.0.1", 40002), "abc".encodeToByteArray(), txId)
        val parsedInd = StunCodec.parse(sendInd)
        expect(parsedInd?.data?.decodeToString()).toBe("abc")

        expect(StunCodec.isStunPacket(byteArrayOf(1, 2, 3))).toBe(false)
        expect(StunCodec.isStunPacket(byteArrayOf(0xC0.toByte(), 0, 0, 0, 0x21, 0x12, 0xA4.toByte(), 0x42, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0))).toBe(false)
        expect(StunCodec.parse(ByteArray(4))).toBeNull()

        // Default AllocateRequest, AllocateResponse without xorMappedAddress, CreatePermissionResponse, wrong key & bad CRC32
        val defAlloc = StunCodec.buildAllocateRequest()
        val parsedDefAlloc = StunCodec.parse(defAlloc)
        expect(parsedDefAlloc?.requestedTransport).toEqual(17)

        val allocNoXor = StunCodec.buildAllocateResponse(
            transactionId = txId,
            xorRelayedAddress = StunXorAddress("::1", 49000, family = 2),
            xorMappedAddress = null,
            lifetimeSeconds = 300L,
            integrityKey = ltKey,
            includeFingerprint = true
        )
        val parsedWrongKey = StunCodec.parse(allocNoXor, integrityKey = "wrong-key".encodeToByteArray())
        expect(parsedWrongKey?.messageIntegrityValid).toBe(false)
        expect(parsedWrongKey?.fingerprintValid).toBe(true)

        val tamperedFp = allocNoXor.copyOf()
        tamperedFp[tamperedFp.lastIndex] = (tamperedFp.last().toInt() xor 0xFF).toByte()
        expect(StunCodec.parse(tamperedFp)?.fingerprintValid).toBe(false)

        val permResp = StunCodec.buildCreatePermissionResponse(txId, integrityKey = ltKey, includeFingerprint = true)
        expect(StunCodec.parse(permResp, integrityKey = ltKey)?.isSuccessResponse).toBe(true)

        val noRealmErr = StunCodec.buildTurnErrorResponse(StunCodec.TYPE_ALLOCATE_ERROR_RESPONSE, txId, 437, "Allocation Mismatch")
        val parsedNoRealmErr = StunCodec.parse(noRealmErr)
        expect(parsedNoRealmErr?.errorCode).toEqual(437)
        expect(parsedNoRealmErr?.realm).toBeNull()
    }

    it("covers DtlsCertificateGenerator curves/RSA/errors, EcP256KeyGen, and DtlsTransportSession alerts", timeoutMs = 20_000L) {
        val manager = WebRtcExtension.manager
        val p256Sync = WebRtcExtension.generateCertificateSync("ECDSA", "P-256")
        val p256Async = WebRtcExtension.generateCertificate("ECDSA", "P-256")
        val p384 = WebRtcExtension.generateCertificate("ECDSA", "P-384")
        val p521 = WebRtcExtension.generateCertificate("ECDSA", "P-521")
        val rsa = WebRtcExtension.generateCertificate("RSA", "")
        expect(p256Sync.fingerprint.isNotEmpty()).toBe(true)
        expect(p256Async.fingerprint.isNotEmpty()).toBe(true)
        expect(p384.fingerprint.isNotEmpty()).toBe(true)
        expect(p521.fingerprint.isNotEmpty()).toBe(true)
        expect(rsa.fingerprint.isNotEmpty()).toBe(true)

        val asyncPromiseCert = withTimeout(5_000L) {
            DtlsCertificateGenerator.generateAsync("ECDSA", "P-256").await()
        }
        expect(asyncPromiseCert.fingerprintAlgorithm).toBe("sha-256")

        var badAlgErr = false
        try {
            manager.generateCertificateSync("ED9999", "none")
        } catch (_: WebRtcException) {
            badAlgErr = true
        }
        expect(badAlgErr).toBe(true)

        var badCurveErr = false
        try {
            manager.generateCertificateSync("ECDSA", "bad-curve")
        } catch (_: WebRtcException) {
            badCurveErr = true
        }
        expect(badCurveErr).toBe(true)

        val kp = EcP256KeyGen.generateKeyPairSync()
        expect(kp.publicKeyPem).toContain("BEGIN PUBLIC KEY")
        expect(kp.privateKeyPem).toContain("BEGIN PRIVATE KEY")

        // DtlsTransportSession fatal alert triggers onError and FAILED state
        val errors = mutableListOf<String>()
        val dtls = DtlsTransportSession(
            localCert = p256Sync,
            onSendDatagram = { },
            onEstablished = { },
            onApplicationData = { },
            onError = { errors += it }
        )
        dtls.configureRemote(isClient = true, remoteFingerprint = null)
        // Record header (13 bytes): ContentType=21 (Alert), DTLS 1.2 (0xFE, 0xFD), epoch=0, seq=0..5, len=2, payload=[2 (fatal), 40 (handshake_failure)]
        val fatalAlert = byteArrayOf(
            21, 0xFE.toByte(), 0xFD.toByte(), 0, 0, 0, 0, 0, 0, 0, 1, 0, 2,
            2, 40
        )
        dtls.receiveDatagram(fatalAlert)
        expect(errors.single()).toContain("40")
    }

    it("covers RtcPeerConnection signaling state machine, tracks, transceivers, stats, iceRestart, and close errors", timeoutMs = 20_000L) {
        val pc = WebRtcExtension.createPeerConnection()
        val pc2 = WebRtcExtension.createPeerConnection()
        try {
            expect(WebRtcExtension.manager.getPeerConnection(pc.id) === pc).toBe(true)
            expect(WebRtcExtension.manager.activePeerCount() >= 2).toBe(true)

            // setConfiguration while open & read back
            val updatedCfg = RtcConfiguration(bundlePolicy = RtcBundlePolicy.MAX_COMPAT)
            pc.setConfiguration(updatedCfg)
            expect(pc.getConfiguration()).toEqual(updatedCfg)

            // addTrack / removeTrack / addTransceiver / getSenders / getReceivers / getTransceivers
            var negCount = 0
            pc.onNegotiationNeeded = { negCount++ }
            val audioTrack = RtcMediaTrack(id = "aud-1", kind = "audio", label = "Mic")
            val sender = pc.addTrack(audioTrack, streamIds = listOf("stream-1"))
            expect(pc.getSenders().size).toEqual(1)
            expect(pc.getReceivers().size).toEqual(1)
            expect(pc.getTransceivers().size).toEqual(1)
            pc.removeTrack(sender)
            expect(pc.getTransceivers()[0].direction).toBe(RtcRtpTransceiverDirection.RECVONLY)
            // Reuse empty transceiver slot
            pc.addTrack(audioTrack)
            expect(pc.getTransceivers().size).toEqual(1)

            val videoTr = pc.addTransceiver("video", direction = RtcRtpTransceiverDirection.SENDONLY)
            expect(videoTr.kind).toBe("video")
            pc.removeTrack(videoTr.sender) // track is null -> no-op
            expect(negCount >= 3).toBe(true)

            // Invalid transceiver kind
            var badKind = false
            try {
                pc.addTransceiver("hologram")
            } catch (_: IllegalArgumentException) {
                badKind = true
            }
            expect(badKind).toBe(true)

            // Async offer/answer/rollback & PRANSWER transitions
            val offer = pc.createOfferAsync()
            pc.setLocalDescriptionAsync(offer)
            expect(pc.signalingState).toBe(RtcSignalingState.HAVE_LOCAL_OFFER)
            expect(pc.pendingLocalDescription).toBeNotNull()

            // Cannot createAnswer in HAVE_LOCAL_OFFER
            var badAnswerErr = false
            try {
                pc.createAnswer()
            } catch (_: WebRtcException) {
                badAnswerErr = true
            }
            expect(badAnswerErr).toBe(true)

            // Remote offer on pc2 -> createAnswerAsync -> local PRANSWER -> remote PRANSWER -> rollback
            pc2.setRemoteDescriptionAsync(offer)
            expect(pc2.canTrickleIceCandidates).toBe(true)
            expect(pc2.signalingState).toBe(RtcSignalingState.HAVE_REMOTE_OFFER)
            val ans = pc2.createAnswerAsync()
            pc2.setLocalDescriptionAsync(RtcSessionDescription(RtcSdpType.PRANSWER, ans.sdp))
            expect(pc2.signalingState).toBe(RtcSignalingState.HAVE_LOCAL_PRANSWER)
            pc.setRemoteDescriptionAsync(RtcSessionDescription(RtcSdpType.PRANSWER, ans.sdp))
            expect(pc.signalingState).toBe(RtcSignalingState.HAVE_REMOTE_PRANSWER)

            pc.setLocalDescription(RtcSessionDescription(RtcSdpType.ROLLBACK, ""))
            expect(pc.signalingState).toBe(RtcSignalingState.STABLE)
            pc2.setRemoteDescription(RtcSessionDescription(RtcSdpType.ROLLBACK, ""))
            expect(pc2.signalingState).toBe(RtcSignalingState.STABLE)

            // Null candidate marks complete, invalid candidate throws ERR_WEBRTC_INVALID_CANDIDATE
            pc.addIceCandidateAsync(null)
            var badCand = false
            try {
                pc.addIceCandidate(RtcIceCandidate("garbage-candidate"))
            } catch (e: WebRtcException) {
                badCand = (e.code == "ERR_WEBRTC_INVALID_CANDIDATE")
            }
            expect(badCand).toBe(true)

            // Duplicate explicit DataChannel id check
            val dc = pc.createDataChannel("explicit", RtcDataChannelInit(id = 10, negotiated = true))
            expect(dc.id).toEqual(10)
            var dupIdErr = false
            try {
                pc.createDataChannel("dup", RtcDataChannelInit(id = 10, negotiated = true))
            } catch (_: WebRtcException) {
                dupIdErr = true
            }
            expect(dupIdErr).toBe(true)

            // restartIce & getStatsAsync (after creating data channel so transport-0 + data-channel-10 both populate)
            pc.restartIce()
            val stats = pc.getStatsAsync()
            expect(stats.size >= 2).toBe(true)
            expect(stats["transport-0"]).toBeNotNull()
            expect(stats["data-channel-10"]).toBeNotNull()

            // Manager closePeerConnection + closed peer operations reject cleanly
            expect(WebRtcExtension.manager.closePeerConnection(pc.id)).toBe(true)
            expect(WebRtcExtension.manager.closePeerConnection(pc.id)).toBe(false)
            expect(pc.signalingState).toBe(RtcSignalingState.CLOSED)

            var closedCfgErr = false
            try {
                pc.setConfiguration(RtcConfiguration())
            } catch (_: WebRtcException) {
                closedCfgErr = true
            }
            expect(closedCfgErr).toBe(true)

            var closedDcErr = false
            try {
                pc.createDataChannel("after-close")
            } catch (_: WebRtcException) {
                closedDcErr = true
            }
            expect(closedDcErr).toBe(true)
        } finally {
            pc.close()
            pc2.close()
        }
    }

    it("covers DtlsTransportSession handshakes (ECDSA & RSA), retransmits, encryption, and verification errors", timeoutMs = 20_000L) {
        val defCertSync = WebRtcExtension.generateCertificateSync()
        val defCertAsync = WebRtcExtension.generateCertificate()
        expect(defCertSync.fingerprint.isNotEmpty()).toBe(true)
        expect(defCertAsync.fingerprint.isNotEmpty()).toBe(true)
        expect(DtlsCertificateGenerator.extractPublicKeyPemFromCertDer(byteArrayOf(0x31, 0x00))).toBeNull()
        expect(DtlsCertificateGenerator.extractPublicKeyPemFromCertDer(byteArrayOf(0x30, 0x00))).toBeNull()

        suspend fun runHandshakeAndData(serverCert: RtcCertificate, clientCert: RtcCertificate) {
            val toServer = ArrayDeque<ByteArray>()
            val toClient = ArrayDeque<ByteArray>()
            var cEst = 0
            var sEst = 0
            val cRecv = mutableListOf<String>()
            val sRecv = mutableListOf<String>()
            val errs = mutableListOf<String>()

            val client = DtlsTransportSession(
                localCert = clientCert,
                onSendDatagram = { toServer.addLast(it) },
                onEstablished = { cEst++ },
                onApplicationData = { cRecv += it.decodeToString() },
                onError = { errs += "c:$it" }
            )
            val server = DtlsTransportSession(
                localCert = serverCert,
                onSendDatagram = { toClient.addLast(it) },
                onEstablished = { sEst++ },
                onApplicationData = { sRecv += it.decodeToString() },
                onError = { errs += "s:$it" }
            )
            client.configureRemote(isClient = true, remoteFingerprint = serverCert.fingerprint)
            server.configureRemote(isClient = false, remoteFingerprint = clientCert.fingerprint)
            expect(client.startIfReady()).toBe(true)
            expect(client.startIfReady()).toBe(false)

            // Wait > 75ms to trigger pollRetransmit on CLIENT_HELLO_SENT
            delay(85)
            client.pollRetransmit()

            var lastClientFlight2: ByteArray? = null
            var steps = 0
            while ((toServer.isNotEmpty() || toClient.isNotEmpty()) && steps < 30) {
                steps++
                while (toServer.isNotEmpty()) {
                    val pkt = toServer.removeFirst()
                    if (pkt.size > 40 && pkt[0] == 22.toByte()) lastClientFlight2 = pkt
                    server.receiveDatagram(pkt)
                }
                while (toClient.isNotEmpty()) {
                    val pkt = toClient.removeFirst()
                    client.receiveDatagram(pkt)
                }
            }
            expect(errs).toEqual(emptyList<String>())
            expect(client.isEstablished).toBe(true)
            expect(server.isEstablished).toBe(true)
            expect(cEst).toEqual(1)
            expect(sEst).toEqual(1)

            // Duplicate Finished retransmit while ESTABLISHED
            lastClientFlight2?.let { server.receiveDatagram(it) }
            while (toClient.isNotEmpty()) {
                client.receiveDatagram(toClient.removeFirst())
            }

            // Encrypted ApplicationData both directions + tampered cipher payload safely dropped
            client.sendApplicationData("hello-dtls-srv".encodeToByteArray())
            val encToSrv = toServer.removeFirst()
            val badEnc = encToSrv.copyOf().apply { this[lastIndex] = (last().toInt() xor 0xFF).toByte() }
            server.receiveDatagram(badEnc)
            server.receiveDatagram(encToSrv)

            server.sendApplicationData("hello-dtls-cli".encodeToByteArray())
            client.receiveDatagram(toClient.removeFirst())
            expect(sRecv).toEqual(listOf("hello-dtls-srv"))
            expect(cRecv).toEqual(listOf("hello-dtls-cli"))
        }

        val cCert = DtlsCertificateGenerator.generate()
        val sEcdsa = DtlsCertificateGenerator.generateSync()
        val sRsa = DtlsCertificateGenerator.generate("RSA")
        runHandshakeAndData(sEcdsa, cCert)
        runHandshakeAndData(sRsa, cCert)

        // Malformed ClientHello -> error callback
        val malErrs = mutableListOf<String>()
        val malSrv = DtlsTransportSession(sEcdsa, {}, {}, {}, { malErrs += it })
        malSrv.configureRemote(isClient = false, remoteFingerprint = null)
        malSrv.receiveDatagram(
            byteArrayOf(
                22, 0xFE.toByte(), 0xFD.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 16,
                1, 0, 0, 4, 0, 0, 0, 0, 0, 0, 0, 4, 1, 2, 3, 4
            )
        )
        expect(malErrs.single()).toContain("Malformed")

        // Tampered HelloVerifyRequest cookie -> cookie verification failed
        val cErrs = mutableListOf<String>()
        val sErrs = mutableListOf<String>()
        val badCookieSrvQ = ArrayDeque<ByteArray>()
        val badCookieCliQ = ArrayDeque<ByteArray>()
        val cBad = DtlsTransportSession(cCert, { badCookieSrvQ.addLast(it) }, {}, {}, { cErrs += it })
        val sBad = DtlsTransportSession(sEcdsa, { badCookieCliQ.addLast(it) }, {}, {}, { sErrs += it })
        cBad.configureRemote(isClient = true, remoteFingerprint = sEcdsa.fingerprint)
        sBad.configureRemote(isClient = false, remoteFingerprint = cCert.fingerprint)
        cBad.startIfReady()
        sBad.receiveDatagram(badCookieSrvQ.removeFirst()) // emits HVR
        delay(85)
        sBad.pollRetransmit() // exercises SERVER_HELLO_VERIFY_SENT retransmit
        val hvr = badCookieCliQ.removeFirst().copyOf()
        badCookieCliQ.clear()
        hvr[hvr.lastIndex] = (hvr.last().toInt() xor 0xFF).toByte()
        cBad.receiveDatagram(hvr)
        sBad.receiveDatagram(badCookieSrvQ.removeFirst())
        expect(sErrs.single()).toContain("cookie verification failed")

        // Fingerprint mismatch -> error callback
        val fpErrs = mutableListOf<String>()
        val fpSrvQ = ArrayDeque<ByteArray>()
        val fpCliQ = ArrayDeque<ByteArray>()
        val cFp = DtlsTransportSession(cCert, { fpSrvQ.addLast(it) }, {}, {}, { fpErrs += it })
        val sFp = DtlsTransportSession(sEcdsa, { fpCliQ.addLast(it) }, {}, {}, {})
        cFp.configureRemote(isClient = true, remoteFingerprint = "FF:FF:FF:FF")
        sFp.configureRemote(isClient = false, remoteFingerprint = cCert.fingerprint)
        cFp.startIfReady()
        repeat(4) {
            while (fpSrvQ.isNotEmpty()) sFp.receiveDatagram(fpSrvQ.removeFirst())
            while (fpCliQ.isNotEmpty()) cFp.receiveDatagram(fpCliQ.removeFirst())
        }
        expect(fpErrs.single()).toContain("fingerprint mismatch")

        // Tampered ServerKeyExchange signature -> error callback
        val skeErrs = mutableListOf<String>()
        val skeSrvQ = ArrayDeque<ByteArray>()
        val skeCliQ = ArrayDeque<ByteArray>()
        val cSke = DtlsTransportSession(cCert, { skeSrvQ.addLast(it) }, {}, {}, { skeErrs += it })
        val sSke = DtlsTransportSession(sEcdsa, { skeCliQ.addLast(it) }, {}, {}, {})
        cSke.configureRemote(isClient = true, remoteFingerprint = sEcdsa.fingerprint)
        sSke.configureRemote(isClient = false, remoteFingerprint = cCert.fingerprint)
        cSke.startIfReady()
        sSke.receiveDatagram(skeSrvQ.removeFirst()) // ClientHello1
        cSke.receiveDatagram(skeCliQ.removeFirst()) // HVR
        sSke.receiveDatagram(skeSrvQ.removeFirst()) // ClientHello2 -> ServerFlight
        val srvFlight = skeCliQ.removeFirst().copyOf()
        // Flip byte in ServerKeyExchange (3rd record in server flight)
        var recPos = 0
        var recIdx = 0
        while (recPos + 13 <= srvFlight.size) {
            val recLen = ((srvFlight[recPos + 11].toInt() and 0xFF) shl 8) or (srvFlight[recPos + 12].toInt() and 0xFF)
            if (recIdx == 2) {
                srvFlight[recPos + 13 + recLen - 1] = (srvFlight[recPos + 13 + recLen - 1].toInt() xor 0xFF).toByte()
                break
            }
            recPos += 13 + recLen
            recIdx++
        }
        cSke.receiveDatagram(srvFlight)
        expect(skeErrs.single()).toContain("ServerKeyExchange signature verification failed")
    }

    it("covers loopback media onTrack, unordered/empty data channels, bufferedAmountLow, dc.close(), renegotiation, and shutdown", timeoutMs = 20_000L) {
        val pcImplicit = WebRtcExtension.createPeerConnection(RtcConfiguration(localBindAddress = "127.0.0.1"))
        try {
            // Check null descriptions / canTrickleIceCandidates before SDP + implicit setLocalDescription()
            expect(pcImplicit.localDescription).toBeNull()
            expect(pcImplicit.currentLocalDescription).toBeNull()
            expect(pcImplicit.remoteDescription).toBeNull()
            expect(pcImplicit.currentRemoteDescription).toBeNull()
            expect(pcImplicit.pendingRemoteDescription).toBeNull()
            expect(pcImplicit.canTrickleIceCandidates).toBeNull()

            pcImplicit.setLocalDescription()
            expect(pcImplicit.localDescription).toBeNotNull()
            pcImplicit.setLocalDescription(RtcSessionDescription(RtcSdpType.ROLLBACK, ""))
        } finally {
            pcImplicit.close()
        }

        val pcA = WebRtcExtension.createPeerConnection(RtcConfiguration(localBindAddress = "127.0.0.1"))
        val pcB = WebRtcExtension.createPeerConnection(RtcConfiguration(localBindAddress = "127.0.0.1"))
        try {

            val candAReady = CompletableDeferred<RtcIceCandidate>()
            val candBReady = CompletableDeferred<RtcIceCandidate>()
            val aConnected = CompletableDeferred<Unit>()
            val bConnected = CompletableDeferred<Unit>()
            val trackReceived = CompletableDeferred<String>()
            val dcA2Open = CompletableDeferred<Unit>()
            val dcB1Chan = CompletableDeferred<RtcDataChannel>()
            val dcB2Chan = CompletableDeferred<RtcDataChannel>()
            val dcB1Closing = CompletableDeferred<Unit>()
            val dcB2EmptyText = CompletableDeferred<String>()
            val dcB2EmptyBin = CompletableDeferred<Int>()
            val sctpClosedOnB = CompletableDeferred<Unit>()

            pcA.onIceCandidate = { if (it != null && !candAReady.isCompleted) candAReady.complete(it) }
            pcB.onIceCandidate = { if (it != null && !candBReady.isCompleted) candBReady.complete(it) }
            pcA.onConnectionStateChange = { if (it == RtcPeerConnectionState.CONNECTED && !aConnected.isCompleted) aConnected.complete(Unit) }
            pcB.onConnectionStateChange = { if (it == RtcPeerConnectionState.CONNECTED && !bConnected.isCompleted) bConnected.complete(Unit) }
            pcB.onTrack = { tr -> if (!trackReceived.isCompleted) trackReceived.complete(tr.kind) }
            pcB.sctp.onStateChange = { st -> if (st == "closed" && !sctpClosedOnB.isCompleted) sctpClosedOnB.complete(Unit) }

            pcA.addTrack(RtcMediaTrack(id = "vid-1", kind = "video", label = "Cam"))
            val dcA1 = pcA.createDataChannel("unrel", RtcDataChannelInit(ordered = false, maxRetransmits = 1))
            val dcA2 = pcA.createDataChannel("empty-ch")
            dcA2.bufferedAmountLowThreshold = 4L
            var bufLowFired = false
            dcA2.onBufferedAmountLow = { bufLowFired = true }
            dcA2.onOpen = { if (!dcA2Open.isCompleted) dcA2Open.complete(Unit) }

            pcB.onDataChannel = { ch ->
                if (ch.label == "unrel" && !dcB1Chan.isCompleted) {
                    ch.onClosing = { if (!dcB1Closing.isCompleted) dcB1Closing.complete(Unit) }
                    dcB1Chan.complete(ch)
                } else if (ch.label == "empty-ch" && !dcB2Chan.isCompleted) {
                    ch.onTextMessage = { msg -> if (!dcB2EmptyText.isCompleted) dcB2EmptyText.complete(msg) }
                    ch.onBinaryMessage = { bytes -> if (!dcB2EmptyBin.isCompleted) dcB2EmptyBin.complete(bytes.size) }
                    dcB2Chan.complete(ch)
                }
            }

            val offer1 = pcA.createOffer(iceRestart = true)
            pcA.setLocalDescription(offer1)
            pcB.setRemoteDescription(offer1)
            pcB.setLocalDescription() // implicit answer generation in HAVE_REMOTE_OFFER!
            val answer1 = pcB.localDescription!!
            pcA.setRemoteDescription(answer1)
            suspend fun <T> awaitStep(label: String, timeoutMs: Long = 5_000L, block: suspend () -> T): T =
                withTimeoutOrNull(timeoutMs) { block() }
                    ?: throw IllegalStateException("Timed out waiting for $label")

            expect(awaitStep("trackReceived") { trackReceived.await() }).toBe("video")

            pcA.addIceCandidate(awaitStep("candBReady") { candBReady.await() })
            pcB.addIceCandidate(awaitStep("candAReady") { candAReady.await() })

            awaitStep("peer+channel open") {
                aConnected.await()
                bConnected.await()
                dcA2Open.await()
                dcB1Chan.await()
                dcB2Chan.await()
            }

            // Send empty text, empty binary, and unordered payload -> SACK updates bufferedAmountLow
            dcA2.send("")
            dcA2.send(ByteArray(0))
            dcA2.send("drain-payload")
            dcA1.send("unrel-msg")
            expect(awaitStep("dcB2EmptyText") { dcB2EmptyText.await() }).toBe("")
            expect(awaitStep("dcB2EmptyBin") { dcB2EmptyBin.await() }).toEqual(0)

            // Wait briefly for peer SACK draining bufferedAmountLow
            var waitSack = 0
            while (!bufLowFired && waitSack < 40) {
                delay(25)
                waitSack++
            }
            expect(bufLowFired).toBe(true)

            // dcA1.close() sends SCTP RE_CONFIG closing dcB1
            dcA1.close()
            awaitStep("dcB1Closing") { dcB1Closing.await() }

            // getStats on connected peer reports candidate-pair-0, local-0, remote-0, data channels
            val stats = pcA.getStats()
            expect(stats["candidate-pair-0"]).toBeNotNull()
            expect(stats["local-0"]).toBeNotNull()
            expect(stats["remote-0"]).toBeNotNull()

            // Renegotiation while connected
            pcA.addTrack(RtcMediaTrack(id = "aud-2", kind = "audio"))
            val offer2 = pcA.createOffer()
            pcA.setLocalDescription(offer2)
            pcB.setRemoteDescription(offer2)
            val answer2 = pcB.createAnswer()
            pcB.setLocalDescription(answer2)
            pcA.setRemoteDescription(answer2)
            expect(pcA.signalingState).toBe(RtcSignalingState.STABLE)

            // Closing pcA sends SCTP SHUTDOWN to pcB
            pcA.close()
            awaitStep("sctpClosedOnB") { sctpClosedOnB.await() }
        } finally {
            pcA.close()
            pcB.close()
        }

        // Wildcard 0.0.0.0 + ignored non-UDP URIs gather cleanly, and non-local 240.0.0.1 bind failure invokes onIceCandidateError(701)
        val pcZero = WebRtcExtension.createPeerConnection(
            RtcConfiguration(
                iceServers = listOf(RtcIceServer(listOf("baduri", "turn:127.0.0.1?transport=tcp"))),
                localBindAddress = "0.0.0.0"
            )
        )
        val zeroDone = CompletableDeferred<Unit>()
        try {
            pcZero.onIceGatheringStateChange = { if (it == RtcIceGatheringState.COMPLETE && !zeroDone.isCompleted) zeroDone.complete(Unit) }
            pcZero.setLocalDescription(pcZero.createOffer())
            withTimeoutOrNull(5_000L) { zeroDone.await() }
                ?: throw IllegalStateException("Timed out waiting for wildcard 0.0.0.0 gathering")
        } finally {
            pcZero.close()
        }

        val badBindErr = CompletableDeferred<Int>()
        val pcBad = WebRtcExtension.createPeerConnection(RtcConfiguration(localBindAddress = "240.0.0.1"))
        try {
            pcBad.onIceCandidateError = { code, _, _, _ -> if (!badBindErr.isCompleted) badBindErr.complete(code) }
            pcBad.setLocalDescription(pcBad.createOffer())
            val code = withTimeoutOrNull(5_000L) { badBindErr.await() }
                ?: throw IllegalStateException("Timed out waiting for bind failure onIceCandidateError")
            expect(code).toEqual(701)
        } finally {
            pcBad.close()
        }
    }
}
