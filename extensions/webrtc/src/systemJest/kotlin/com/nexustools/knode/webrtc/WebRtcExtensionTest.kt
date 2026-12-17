package com.nexustools.knode.webrtc

import com.nexustools.knode.api.KNodeDgramSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeDgramSocketType
import com.nexustools.knode.modules.dgram.KNodeDgram
import com.nexustools.knode.webrtc.internal.DtlsTransportSession
import com.nexustools.knode.webrtc.internal.ensureWebRtcKNodeModulesRegistered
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

    it("generates dynamic DTLS X.509 certificate asynchronously without nested event loop runs", timeoutMs = 15_000L) {
        val cert = WebRtcExtension.generateCertificate("ECDSA", "P-256")
        expect(cert.fingerprintAlgorithm).toEqual("sha-256")
        expect(cert.fingerprint.split(':').size).toEqual(32)
        expect(cert.certificatePem.contains("BEGIN CERTIFICATE")).toBe(true)
        expect(cert.privateKeyPem.contains("BEGIN PRIVATE KEY")).toBe(true)
        expect(cert.expiresEpochMs > 1_750_000_000_000L).toBe(true)
    }

    it("throws typed WebRtcException for invalid peer connection and data channel states", timeoutMs = 15_000L) {
        val pc = WebRtcExtension.createPeerConnection()
        val dc = pc.createDataChannel("ctrl")

        var dcSendError: Throwable? = null
        try {
            dc.send("not-open")
        } catch (t: Throwable) {
            dcSendError = t
        }
        expect(dcSendError is WebRtcException).toBe(true)

        var badAnswerError: Throwable? = null
        try {
            pc.createAnswer()
        } catch (t: Throwable) {
            badAnswerError = t
        }
        expect(badAnswerError is WebRtcException).toBe(true)

        pc.close()
        var closedOfferError: Throwable? = null
        try {
            pc.createOffer()
        } catch (t: Throwable) {
            closedOfferError = t
        }
        expect(closedOfferError is WebRtcException).toBe(true)
    }

    it("completes RFC 6347 DTLS 1.2 X25519 handshake and rejects tampered key exchange or mismatched fingerprint", timeoutMs = 15_000L) {
        val certClient = WebRtcExtension.generateCertificate("ECDSA", "P-256")
        val certServer = WebRtcExtension.generateCertificate("ECDSA", "P-256")

        lateinit var clientDtls: DtlsTransportSession
        lateinit var serverDtls: DtlsTransportSession
        val clientEstablished = CompletableDeferred<Unit>()
        val serverEstablished = CompletableDeferred<Unit>()
        val serverReceived = CompletableDeferred<ByteArray>()

        clientDtls = DtlsTransportSession(
            localCert = certClient,
            onSendDatagram = { pkt -> serverDtls.receiveDatagram(pkt) },
            onEstablished = { if (!clientEstablished.isCompleted) clientEstablished.complete(Unit) },
            onApplicationData = {},
            onError = {}
        )
        serverDtls = DtlsTransportSession(
            localCert = certServer,
            onSendDatagram = { pkt -> clientDtls.receiveDatagram(pkt) },
            onEstablished = { if (!serverEstablished.isCompleted) serverEstablished.complete(Unit) },
            onApplicationData = { bytes -> if (!serverReceived.isCompleted) serverReceived.complete(bytes) },
            onError = {}
        )

        clientDtls.configureRemote(isClient = true, remoteFingerprint = certServer.fingerprint)
        serverDtls.configureRemote(isClient = false, remoteFingerprint = certClient.fingerprint)
        serverDtls.startIfReady()
        clientDtls.startIfReady()

        withTimeout(5_000L) {
            clientEstablished.await()
            serverEstablished.await()
        }
        val payload = byteArrayOf(0x10, 0x20, 0x30, 0x40)
        clientDtls.sendApplicationData(payload)
        expect(withTimeout(5_000L) { serverReceived.await() }.toList()).toEqual(payload.toList())

        // Verify fingerprint mismatch rejection
        val mismatchError = CompletableDeferred<String>()
        lateinit var badClient: DtlsTransportSession
        lateinit var goodServer: DtlsTransportSession
        badClient = DtlsTransportSession(
            localCert = certClient,
            onSendDatagram = { pkt -> goodServer.receiveDatagram(pkt) },
            onEstablished = {},
            onApplicationData = {},
            onError = { err -> if (!mismatchError.isCompleted) mismatchError.complete(err) }
        )
        goodServer = DtlsTransportSession(
            localCert = certServer,
            onSendDatagram = { pkt -> badClient.receiveDatagram(pkt) },
            onEstablished = {},
            onApplicationData = {},
            onError = {}
        )
        badClient.configureRemote(
            isClient = true,
            remoteFingerprint = "00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00"
        )
        goodServer.configureRemote(isClient = false, remoteFingerprint = certClient.fingerprint)
        goodServer.startIfReady()
        badClient.startIfReady()
        val fpMsg = withTimeout(5_000L) { mismatchError.await() }
        expect(fpMsg.contains("fingerprint", ignoreCase = true)).toBe(true)

        // Verify tampered ServerKeyExchange signature rejection
        val sigError = CompletableDeferred<String>()
        lateinit var tamperClient: DtlsTransportSession
        lateinit var tamperServer: DtlsTransportSession
        tamperClient = DtlsTransportSession(
            localCert = certClient,
            onSendDatagram = { pkt -> tamperServer.receiveDatagram(pkt) },
            onEstablished = {},
            onApplicationData = {},
            onError = { err -> if (!sigError.isCompleted) sigError.complete(err) }
        )
        tamperServer = DtlsTransportSession(
            localCert = certServer,
            onSendDatagram = { pkt ->
                // Corrupt a byte inside ServerKeyExchange record (handshake type 12 = 0x0C at payload[0])
                val corrupted = pkt.copyOf()
                var pos = 0
                while (pos + 13 <= corrupted.size) {
                    val recLen = ((corrupted[pos + 11].toInt() and 0xFF) shl 8) or (corrupted[pos + 12].toInt() and 0xFF)
                    if (recLen > 20 && (corrupted[pos].toInt() and 0xFF) == 22 && (corrupted[pos + 13].toInt() and 0xFF) == 12) {
                        val lastByte = pos + 13 + recLen - 1
                        corrupted[lastByte] = (corrupted[lastByte].toInt() xor 0xFF).toByte()
                        break
                    }
                    pos += 13 + recLen
                }
                tamperClient.receiveDatagram(corrupted)
            },
            onEstablished = {},
            onApplicationData = {},
            onError = {}
        )
        tamperClient.configureRemote(isClient = true, remoteFingerprint = certServer.fingerprint)
        tamperServer.configureRemote(isClient = false, remoteFingerprint = certClient.fingerprint)
        tamperServer.startIfReady()
        tamperClient.startIfReady()
        val sigMsg = withTimeout(5_000L) { sigError.await() }
        expect(sigMsg.isNotEmpty()).toBe(true)
    }

    it("encodes and decodes RFC 5766 TURN Allocate, CreatePermission, and Send/DataIndication packets", timeoutMs = 15_000L) {
        val txId = StunCodec.generateTransactionId()
        val ltKey = StunCodec.computeLongTermKey("turnuser", "turn.example", "turnsecret")
        expect(ltKey.size).toEqual(16)

        val allocReq = StunCodec.buildAllocateRequest(
            transactionId = txId,
            username = "turnuser",
            realm = "turn.example",
            nonce = "nonce-123",
            integrityKey = ltKey
        )
        val parsedAlloc = StunCodec.parse(allocReq, integrityKey = ltKey)
        expect(parsedAlloc?.messageType).toEqual(StunCodec.TYPE_ALLOCATE_REQUEST)
        expect(parsedAlloc?.requestedTransport).toEqual(StunCodec.TRANSPORT_UDP)
        expect(parsedAlloc?.realm).toEqual("turn.example")
        expect(parsedAlloc?.nonce).toEqual("nonce-123")
        expect(parsedAlloc?.messageIntegrityValid).toBe(true)

        val allocResp = StunCodec.buildAllocateResponse(
            transactionId = txId,
            xorRelayedAddress = StunXorAddress("203.0.113.5", 60000, family = 1),
            xorMappedAddress = StunXorAddress("127.0.0.1", 50000, family = 1),
            lifetimeSeconds = 300L,
            integrityKey = ltKey
        )
        val parsedResp = StunCodec.parse(allocResp, integrityKey = ltKey)
        expect(parsedResp?.xorRelayedAddress?.address).toEqual("203.0.113.5")
        expect(parsedResp?.xorRelayedAddress?.port).toEqual(60000)
        expect(parsedResp?.lifetimeSeconds).toEqual(300L)

        val payload = "turn-relayed-frame".encodeToByteArray()
        val sendInd = StunCodec.buildSendIndication(StunXorAddress("127.0.0.1", 40001, family = 1), payload)
        val parsedSend = StunCodec.parse(sendInd)
        expect(parsedSend?.messageType).toEqual(StunCodec.TYPE_SEND_INDICATION)
        expect(parsedSend?.xorPeerAddress?.port).toEqual(40001)
        expect(parsedSend?.data?.toList()).toEqual(payload.toList())
    }

    it("enforces iceTransportPolicy=RELAY by omitting host candidates when no TURN server is configured", timeoutMs = 15_000L) {
        val pc = WebRtcExtension.createPeerConnection(
            RtcConfiguration(iceTransportPolicy = RtcIceTransportPolicy.RELAY)
        )
        val emitted = ArrayList<RtcIceCandidate>()
        val gatherDone = CompletableDeferred<Unit>()
        pc.onIceCandidate = { cand ->
            if (cand != null) emitted.add(cand)
            else if (!gatherDone.isCompleted) gatherDone.complete(Unit)
        }
        try {
            pc.setLocalDescription(pc.createOffer())
            withTimeout(5_000L) { gatherDone.await() }
            expect(emitted.size).toEqual(0)
            expect(pc.iceGatheringState).toEqual(RtcIceGatheringState.COMPLETE)
        } finally {
            pc.close()
        }
    }

    it("gathers real srflx candidate from a loopback UDP STUN server", timeoutMs = 15_000L) {
        val loop = KNodeEventLoop.current()
        val stunServer = loop.withCurrent { KNodeDgram.createSocket(KNodeDgramSocketType.UDP4) }
        val boundReady = CompletableDeferred<Int>()
        stunServer.onMessage { buf, rinfo ->
            val msg = StunCodec.parse(buf.toByteArray()) ?: return@onMessage
            if (msg.messageType == StunCodec.TYPE_BINDING_REQUEST) {
                val resp = StunCodec.buildBindingResponse(
                    transactionId = msg.transactionId,
                    xorMappedAddress = StunXorAddress("127.0.0.99", rinfo.port, family = 1),
                    includeFingerprint = true
                )
                loop.withCurrent {
                    if (!stunServer.isDisposed) {
                        stunServer.send(KNodeBuffer.from(resp), port = rinfo.port, address = rinfo.address).catchError { 0 }
                    }
                }
            }
        }
        loop.withCurrent {
            stunServer.bind(0, "127.0.0.1").then { addr ->
                boundReady.complete(addr.port)
            }
        }
        val stunPort = withTimeout(5_000L) { boundReady.await() }

        val pc = WebRtcExtension.createPeerConnection(
            RtcConfiguration(iceServers = listOf(RtcIceServer(listOf("stun:127.0.0.1:$stunPort"))))
        )
        val candidates = ArrayList<RtcIceCandidate>()
        val gatherDone = CompletableDeferred<Unit>()
        pc.onIceCandidate = { cand ->
            if (cand != null) candidates.add(cand)
            else if (!gatherDone.isCompleted) gatherDone.complete(Unit)
        }
        try {
            pc.setLocalDescription(pc.createOffer())
            withTimeout(5_000L) { gatherDone.await() }
            val srflx = candidates.firstOrNull { it.type == "srflx" }
            expect(srflx).toBeNotNull()
            expect(srflx!!.address).toEqual("127.0.0.99")
            expect((srflx.port ?: 0) > 0).toBe(true)
        } finally {
            pc.close()
            stunServer.close()
        }
    }

    it("allocates TURN relay candidate under iceTransportPolicy=RELAY and relays DataChannel messages", timeoutMs = 25_000L) {
        val loop = KNodeEventLoop.current()
        val turnControl = loop.withCurrent { KNodeDgram.createSocket(KNodeDgramSocketType.UDP4) }
        val turnRelaySock = loop.withCurrent { KNodeDgram.createSocket(KNodeDgramSocketType.UDP4) }

        val realm = "knode-turn.test"
        val nonce = "turn-nonce-42"
        val user = "alice"
        val pass = "s3cr3t"
        val ltKey = StunCodec.computeLongTermKey(user, realm, pass)

        val controlPortDeferred = CompletableDeferred<Int>()
        val relayPortDeferred = CompletableDeferred<Int>()
        var clientAddr = "127.0.0.1"
        var clientPort = 0
        var relayPort = 0
        val permittedIps = HashSet<String>()
        var mockClosed = false

        fun sendMockPacket(sock: KNodeDgramSocket, bytes: ByteArray, port: Int, address: String) {
            if (mockClosed || sock.isDisposed) return
            loop.withCurrent {
                if (!mockClosed && !sock.isDisposed) {
                    sock.send(KNodeBuffer.from(bytes), port = port, address = address).catchError { 0 }
                }
            }
        }

        turnRelaySock.onMessage { buf, rinfo ->
            if (clientPort > 0 && rinfo.address in permittedIps) {
                val ind = StunCodec.buildDataIndication(
                    peerAddress = StunXorAddress(rinfo.address, rinfo.port, family = 1),
                    data = buf.toByteArray()
                )
                sendMockPacket(turnControl, ind, port = clientPort, address = clientAddr)
            }
        }
        turnControl.onMessage { buf, rinfo ->
            val raw = buf.toByteArray()
            val peek = StunCodec.parse(raw) ?: return@onMessage
            when (peek.messageType) {
                StunCodec.TYPE_ALLOCATE_REQUEST -> {
                    if (!peek.hasMessageIntegrity || peek.username == null) {
                        val chal = StunCodec.buildTurnErrorResponse(
                            messageType = StunCodec.TYPE_ALLOCATE_ERROR_RESPONSE,
                            transactionId = peek.transactionId,
                            errorCode = 401,
                            reasonPhrase = "Unauthorized",
                            realm = realm,
                            nonce = nonce
                        )
                        sendMockPacket(turnControl, chal, port = rinfo.port, address = rinfo.address)
                    } else {
                        val verified = StunCodec.parse(raw, integrityKey = ltKey)
                        if (verified?.messageIntegrityValid == true) {
                            clientAddr = rinfo.address
                            clientPort = rinfo.port
                            val resp = StunCodec.buildAllocateResponse(
                                transactionId = peek.transactionId,
                                xorRelayedAddress = StunXorAddress("127.0.0.1", relayPort, family = 1),
                                xorMappedAddress = StunXorAddress(rinfo.address, rinfo.port, family = 1),
                                lifetimeSeconds = 600L,
                                integrityKey = ltKey
                            )
                            sendMockPacket(turnControl, resp, port = rinfo.port, address = rinfo.address)
                        }
                    }
                }
                StunCodec.TYPE_CREATE_PERMISSION_REQUEST -> {
                    val verified = StunCodec.parse(raw, integrityKey = ltKey)
                    if (verified?.messageIntegrityValid == true) {
                        for (peer in verified.xorPeerAddresses) {
                            permittedIps.add(peer.address)
                        }
                        val ok = StunCodec.buildCreatePermissionResponse(
                            transactionId = verified.transactionId,
                            integrityKey = ltKey
                        )
                        sendMockPacket(turnControl, ok, port = rinfo.port, address = rinfo.address)
                    }
                }
                StunCodec.TYPE_SEND_INDICATION -> {
                    val peer = peek.xorPeerAddress ?: return@onMessage
                    val payload = peek.data ?: return@onMessage
                    if (peer.address in permittedIps) {
                        sendMockPacket(turnRelaySock, payload, port = peer.port, address = peer.address)
                    }
                }
            }
        }
        loop.withCurrent {
            turnControl.bind(0, "127.0.0.1").then { controlPortDeferred.complete(it.port) }
            turnRelaySock.bind(0, "127.0.0.1").then { relayPortDeferred.complete(it.port) }
        }
        val controlPort = withTimeout(5_000L) { controlPortDeferred.await() }
        relayPort = withTimeout(5_000L) { relayPortDeferred.await() }

        val pcRelay = WebRtcExtension.createPeerConnection(
            RtcConfiguration(
                iceServers = listOf(
                    RtcIceServer(
                        urls = listOf("turn:127.0.0.1:$controlPort"),
                        username = user,
                        credential = pass
                    )
                ),
                iceTransportPolicy = RtcIceTransportPolicy.RELAY
            )
        )
        val pcPeer = WebRtcExtension.createPeerConnection()
        val relayCandidates = ArrayList<RtcIceCandidate>()
        val relayGatherDone = CompletableDeferred<Unit>()
        val peerCandidate = CompletableDeferred<RtcIceCandidate>()
        val relayConnected = CompletableDeferred<Unit>()
        val peerConnected = CompletableDeferred<Unit>()
        val dcOpen = CompletableDeferred<Unit>()
        val peerGotText = CompletableDeferred<String>()

        pcRelay.onIceCandidate = { cand ->
            if (cand != null) relayCandidates.add(cand)
            else if (!relayGatherDone.isCompleted) relayGatherDone.complete(Unit)
        }
        pcPeer.onIceCandidate = { cand ->
            if (cand != null && !peerCandidate.isCompleted) peerCandidate.complete(cand)
        }
        pcRelay.onConnectionStateChange = { if (it == RtcPeerConnectionState.CONNECTED && !relayConnected.isCompleted) relayConnected.complete(Unit) }
        pcPeer.onConnectionStateChange = { if (it == RtcPeerConnectionState.CONNECTED && !peerConnected.isCompleted) peerConnected.complete(Unit) }
        pcPeer.onDataChannel = { ch ->
            ch.onTextMessage = { if (!peerGotText.isCompleted) peerGotText.complete(it) }
        }

        val dcRelay = pcRelay.createDataChannel("relayed")
        dcRelay.onOpen = { if (!dcOpen.isCompleted) dcOpen.complete(Unit) }

        try {
            val offer = pcRelay.createOffer()
            pcRelay.setLocalDescription(offer)
            pcPeer.setRemoteDescription(offer)
            val answer = pcPeer.createAnswer()
            pcPeer.setLocalDescription(answer)
            pcRelay.setRemoteDescription(answer)

            withTimeout(8_000L) { relayGatherDone.await() }
            expect(relayCandidates.all { it.type == "relay" }).toBe(true)
            val relayCand = relayCandidates.first()
            expect(relayCand.port).toEqual(relayPort)

            val hostCand = withTimeout(5_000L) { peerCandidate.await() }
            pcRelay.addIceCandidate(hostCand)
            pcPeer.addIceCandidate(relayCand)

            withTimeout(10_000L) {
                relayConnected.await()
                peerConnected.await()
                dcOpen.await()
            }
            dcRelay.send("hello-via-turn")
            expect(withTimeout(5_000L) { peerGotText.await() }).toEqual("hello-via-turn")
        } finally {
            mockClosed = true
            pcRelay.close()
            pcPeer.close()
            turnRelaySock.close()
            turnControl.close()
        }
    }
}
