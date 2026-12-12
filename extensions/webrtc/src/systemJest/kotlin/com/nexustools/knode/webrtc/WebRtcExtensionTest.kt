package com.nexustools.knode.webrtc

import com.nexustools.knode.webrtc.internal.ensureWebRtcKNodeModulesRegistered
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout

@JestSuite
val webRtcExtensionSuite: JestSuiteNode = jestSuite("WebRtcExtensionTest") {

    beforeEach {
        ensureWebRtcKNodeModulesRegistered()
        WebRtcExtension.manager.closeAll()
    }

    afterEach {
        WebRtcExtension.manager.closeAll()
    }

    it("encodes and decodes RFC 5389 STUN Binding packets with HMAC-SHA1 integrity and CRC-32 fingerprint", timeoutMs = 15_000L) {
        val key = "remote-ice-pwd-secret-123".encodeToByteArray()
        val txId = StunCodec.generateTransactionId()
        expect(txId.size).toEqual(12)

        val reqBytes = StunCodec.buildBindingRequest(
            transactionId = txId,
            username = "remoteUfrag:localUfrag",
            priority = 1_853_824_767L,
            useCandidate = true,
            iceControlling = 987654321UL,
            integrityKey = key,
            includeFingerprint = true
        )
        expect(StunCodec.isStunPacket(reqBytes)).toBe(true)

        val parsedReq = StunCodec.parse(reqBytes, integrityKey = key)
        expect(parsedReq).toBeNotNull()
        expect(parsedReq!!.isRequest).toBe(true)
        expect(parsedReq.username).toEqual("remoteUfrag:localUfrag")
        expect(parsedReq.priority).toEqual(1_853_824_767L)
        expect(parsedReq.useCandidate).toBe(true)
        expect(parsedReq.iceControlling).toEqual(987654321UL)
        expect(parsedReq.hasMessageIntegrity).toBe(true)
        expect(parsedReq.messageIntegrityValid).toBe(true)
        expect(parsedReq.hasFingerprint).toBe(true)
        expect(parsedReq.fingerprintValid).toBe(true)

        val wrongKeyParsed = StunCodec.parse(reqBytes, integrityKey = "wrong-password".encodeToByteArray())
        expect(wrongKeyParsed?.messageIntegrityValid).toBe(false)

        val respBytes = StunCodec.buildBindingResponse(
            transactionId = txId,
            xorMappedAddress = StunXorAddress("127.0.0.1", 49152, family = 1),
            integrityKey = key,
            includeFingerprint = true
        )
        val parsedResp = StunCodec.parse(respBytes, integrityKey = key)
        expect(parsedResp?.isSuccessResponse).toBe(true)
        expect(parsedResp?.xorMappedAddress?.address).toEqual("127.0.0.1")
        expect(parsedResp?.xorMappedAddress?.port).toEqual(49152)
        expect(parsedResp?.messageIntegrityValid).toBe(true)
        expect(parsedResp?.fingerprintValid).toBe(true)
    }

    it("generates genuine X.509 DTLS certificate with sha-256 fingerprint", timeoutMs = 15_000L) {
        val cert = WebRtcExtension.generateCertificateSync("ECDSA", "P-256")
        expect(cert.fingerprintAlgorithm).toEqual("sha-256")
        expect(cert.fingerprint.split(':').size).toEqual(32)
        expect(cert.certificatePem.contains("BEGIN CERTIFICATE")).toBe(true)
        expect(cert.privateKeyPem.contains("BEGIN PRIVATE KEY")).toBe(true)
    }

    it("completes full loopback UDP ICE gathering, SDP offer/answer, DTLS/SCTP handshake, and DataChannel text+binary roundtrip", timeoutMs = 25_000L) {
        val pcA = WebRtcExtension.createPeerConnection()
        val pcB = WebRtcExtension.createPeerConnection()
        try {
            val dcA = pcA.createDataChannel("telemetry", RtcDataChannelInit(ordered = true, protocol = "v1"))
            val dcAOpen = CompletableDeferred<Unit>()
            val dcAReceivedText = CompletableDeferred<String>()
            val dcBReceivedChannel = CompletableDeferred<RtcDataChannel>()
            val dcBReceivedText = CompletableDeferred<String>()
            val dcBReceivedBinary = CompletableDeferred<ByteArray>()
            val aCandidateReady = CompletableDeferred<RtcIceCandidate>()
            val bCandidateReady = CompletableDeferred<RtcIceCandidate>()
            val aConnected = CompletableDeferred<Unit>()
            val bConnected = CompletableDeferred<Unit>()

            pcA.onIceCandidate = { cand ->
                if (cand != null && !aCandidateReady.isCompleted) {
                    aCandidateReady.complete(cand)
                }
            }
            pcB.onIceCandidate = { cand ->
                if (cand != null && !bCandidateReady.isCompleted) {
                    bCandidateReady.complete(cand)
                }
            }
            pcA.onConnectionStateChange = { st ->
                if (st == RtcPeerConnectionState.CONNECTED && !aConnected.isCompleted) {
                    aConnected.complete(Unit)
                }
            }
            pcB.onConnectionStateChange = { st ->
                if (st == RtcPeerConnectionState.CONNECTED && !bConnected.isCompleted) {
                    bConnected.complete(Unit)
                }
            }
            dcA.onOpen = {
                if (!dcAOpen.isCompleted) dcAOpen.complete(Unit)
            }
            dcA.onTextMessage = { msg ->
                if (!dcAReceivedText.isCompleted) dcAReceivedText.complete(msg)
            }
            pcB.onDataChannel = { ch ->
                ch.onTextMessage = { msg ->
                    if (!dcBReceivedText.isCompleted) dcBReceivedText.complete(msg)
                }
                ch.onBinaryMessage = { bytes ->
                    if (!dcBReceivedBinary.isCompleted) dcBReceivedBinary.complete(bytes)
                }
                if (!dcBReceivedChannel.isCompleted) dcBReceivedChannel.complete(ch)
            }

            // SDP Offer / Answer negotiation
            val offer = pcA.createOffer()
            expect(offer.type).toEqual(RtcSdpType.OFFER)
            pcA.setLocalDescription(offer)
            expect(pcA.signalingState).toEqual(RtcSignalingState.HAVE_LOCAL_OFFER)

            pcB.setRemoteDescription(offer)
            expect(pcB.signalingState).toEqual(RtcSignalingState.HAVE_REMOTE_OFFER)

            val answer = pcB.createAnswer()
            expect(answer.type).toEqual(RtcSdpType.ANSWER)
            pcB.setLocalDescription(answer)
            expect(pcB.signalingState).toEqual(RtcSignalingState.STABLE)

            pcA.setRemoteDescription(answer)
            expect(pcA.signalingState).toEqual(RtcSignalingState.STABLE)

            val candA = withTimeout(10_000L) { aCandidateReady.await() }
            val candB = withTimeout(10_000L) { bCandidateReady.await() }
            expect(candA.type).toEqual("host")
            expect((candA.port ?: 0) > 0).toBe(true)
            expect(candB.type).toEqual("host")
            expect((candB.port ?: 0) > 0).toBe(true)

            pcA.addIceCandidate(candB)
            pcB.addIceCandidate(candA)

            withTimeout(10_000L) {
                aConnected.await()
                bConnected.await()
                dcAOpen.await()
            }
            val dcB = withTimeout(10_000L) { dcBReceivedChannel.await() }
            expect(dcB.label).toEqual("telemetry")
            expect(dcB.protocol).toEqual("v1")
            expect(dcA.readyState).toEqual(RtcDataChannelState.OPEN)
            expect(dcB.readyState).toEqual(RtcDataChannelState.OPEN)

            // Bidirectional UTF-8 & binary data transfer over DTLS/SCTP
            val binaryPayload = byteArrayOf(0x01, 0x7F, 0x80.toByte(), 0xFF.toByte(), 0x42)
            dcA.send("hello-from-peer-a")
            dcA.send(binaryPayload)
            expect(withTimeout(10_000L) { dcBReceivedText.await() }).toEqual("hello-from-peer-a")
            expect(withTimeout(10_000L) { dcBReceivedBinary.await() }.toList()).toEqual(binaryPayload.toList())

            dcB.send("ack-from-peer-b")
            expect(withTimeout(10_000L) { dcAReceivedText.await() }).toEqual("ack-from-peer-b")

            val stats = pcA.getStats()
            expect(stats.size >= 3).toBe(true)
            expect(stats["transport-0"]?.values?.get("dtlsState")).toEqual("connected")
        } finally {
            pcA.close()
            pcB.close()
        }
    }
}
