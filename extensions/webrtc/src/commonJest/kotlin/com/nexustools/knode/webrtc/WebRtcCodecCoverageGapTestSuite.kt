package com.nexustools.knode.webrtc

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val webRtcCodecCoverageGapSuite: JestSuiteNode = jestSuite("WebRtcCodecCoverageGapTest") {

    it("covers RtcDataChannel state machine, bufferedAmountLowThreshold, binaryType, and errors") {
        val sentTexts = mutableListOf<String>()
        val sentBins = mutableListOf<ByteArray>()
        var closedCount = 0

        val ch = RtcDataChannel(
            label = "metrics",
            ordered = true,
            maxPacketLifeTime = null,
            maxRetransmits = null,
            protocol = "v1",
            negotiated = false,
            id = null,
            initialState = RtcDataChannelState.CONNECTING,
            sendTextImpl = { _, text -> sentTexts += text },
            sendBinaryImpl = { _, bin -> sentBins += bin },
            closeImpl = { closedCount++ }
        )

        expect(ch.id).toBeNull()
        expect(ch.readyState).toBe(RtcDataChannelState.CONNECTING)
        expect(ch.bufferedAmount).toEqual(0L)
        expect(ch.binaryType).toBe("blob")

        var notOpenTextErr: WebRtcException? = null
        try {
            ch.send("premature")
        } catch (e: WebRtcException) {
            notOpenTextErr = e
        }
        expect(notOpenTextErr?.code).toBe("ERR_WEBRTC_INVALID_STATE")

        var notOpenBinErr: WebRtcException? = null
        try {
            ch.send(byteArrayOf(1, 2))
        } catch (e: WebRtcException) {
            notOpenBinErr = e
        }
        expect(notOpenBinErr?.code).toBe("ERR_WEBRTC_INVALID_STATE")

        ch.binaryType = "ARRAYBUFFER"
        expect(ch.binaryType).toBe("arraybuffer")
        var badBinType = false
        try {
            ch.binaryType = "text"
        } catch (_: IllegalArgumentException) {
            badBinType = true
        }
        expect(badBinType).toBe(true)

        var badThreshold = false
        try {
            ch.bufferedAmountLowThreshold = -1L
        } catch (_: IllegalArgumentException) {
            badThreshold = true
        }
        expect(badThreshold).toBe(true)
        ch.bufferedAmountLowThreshold = 10L
        expect(ch.bufferedAmountLowThreshold).toEqual(10L)

        expect(ch.assignIdIfAbsent(4)).toEqual(4)
        expect(ch.assignIdIfAbsent(8)).toEqual(4)

        var openEvents = 0
        var lowEvents = 0
        var closingEvents = 0
        var closeEvents = 0
        val errors = mutableListOf<String>()
        val gotTexts = mutableListOf<String>()
        val gotBins = mutableListOf<ByteArray>()
        ch.onOpen = { openEvents++ }
        ch.onBufferedAmountLow = { lowEvents++ }
        ch.onClosing = { closingEvents++ }
        ch.onClose = { closeEvents++ }
        ch.onError = { errors += it }
        ch.onTextMessage = { gotTexts += it }
        ch.onBinaryMessage = { gotBins += it }

        ch.notifyOpen()
        ch.notifyOpen() // duplicate ignored
        expect(openEvents).toEqual(1)
        expect(ch.readyState).toBe(RtcDataChannelState.OPEN)

        ch.send("hello")
        ch.send(byteArrayOf(9, 8))
        expect(sentTexts).toEqual(listOf("hello"))
        expect(sentBins.single().toList()).toEqual(listOf(9.toByte(), 8.toByte()))

        ch.addBufferedBytes(0L)
        ch.addBufferedBytes(20L)
        expect(ch.bufferedAmount).toEqual(20L)
        ch.consumeBufferedBytes(0L)
        ch.consumeBufferedBytes(12L)
        expect(ch.bufferedAmount).toEqual(8L)
        expect(lowEvents).toEqual(1)

        ch.deliverTextMessage("rx-text")
        ch.deliverBinaryMessage(byteArrayOf(4, 5))
        ch.deliverError("warn")
        expect(gotTexts).toEqual(listOf("rx-text"))
        expect(gotBins.single().toList()).toEqual(listOf(4.toByte(), 5.toByte()))
        expect(errors).toEqual(listOf("warn"))

        ch.notifyRemoteClosingAndClosed()
        ch.notifyRemoteClosingAndClosed()
        expect(ch.readyState).toBe(RtcDataChannelState.CLOSED)
        expect(closingEvents).toEqual(1)
        expect(closeEvents).toEqual(1)

        // Second channel testing local close -> markClosed
        val ch2 = RtcDataChannel(
            label = "ch2",
            ordered = false,
            maxPacketLifeTime = 100,
            maxRetransmits = null,
            protocol = "",
            negotiated = true,
            id = 2,
            initialState = RtcDataChannelState.CONNECTING,
            sendTextImpl = { _, _ -> },
            sendBinaryImpl = { _, _ -> },
            closeImpl = { closedCount++ }
        )
        ch2.close()
        ch2.close()
        ch2.notifyOpen() // ignored once closing
        ch2.markClosed()
        ch2.markClosed()
        expect(ch2.readyState).toBe(RtcDataChannelState.CLOSED)
        expect(closedCount).toEqual(1)
    }

    it("covers RtcIceTransport, RtcSctpTransport, media/transceiver models, enums, and StunMessage equality") {
        val ice = RtcIceTransport("rtcp")
        expect(ice.component).toBe("rtcp")
        expect(ice.role).toBe("unknown")
        expect(ice.getLocalParameters()).toBeNull()
        expect(ice.getRemoteParameters()).toBeNull()
        val stateList = mutableListOf<RtcIceConnectionState>()
        val gathList = mutableListOf<RtcIceGatheringState>()
        val pairList = mutableListOf<RtcIceCandidatePair?>()
        ice.onStateChange = { stateList += it }
        ice.onGatheringStateChange = { gathList += it }
        ice.onSelectedCandidatePairChange = { pairList += it }

        ice.setRole("controlling")
        ice.setLocalParameters("lu", "lp")
        ice.setRemoteParameters("ru", "rp")
        expect(ice.role).toBe("controlling")
        expect(ice.getLocalParameters()).toEqual("lu" to "lp")
        expect(ice.getRemoteParameters()).toEqual("ru" to "rp")
        val c1 = RtcIceCandidate("candidate:1 1 udp 100 127.0.0.1 5000 typ host", address = "127.0.0.1", port = 5000)
        ice.addLocalCandidate(c1)
        ice.addLocalCandidate(c1)
        ice.addRemoteCandidate(c1)
        expect(ice.getLocalCandidates().size).toEqual(1)
        expect(ice.getRemoteCandidates().size).toEqual(1)
        ice.clearLocalCandidates()
        expect(ice.getLocalCandidates().isEmpty()).toBe(true)

        val pair = RtcIceCandidatePair(local = c1, remote = c1)
        ice.updateSelectedPair(pair)
        expect(ice.getSelectedCandidatePair()).toEqual(pair)
        expect(pairList.size).toEqual(1)

        val sctp = RtcSctpTransport(ice)
        val sctpStates = mutableListOf<String>()
        sctp.onStateChange = { sctpStates += it }
        expect(sctp.state).toBe("connecting")
        expect(sctp.maxMessageSize).toEqual(262_144.0)
        expect(sctp.maxChannels).toEqual(65_535)
        sctp.updateState("connected")
        sctp.updateState("connected")
        sctp.updateLimits(65536.0, 1024)
        expect(sctp.state).toBe("connected")
        expect(sctp.maxMessageSize).toEqual(65536.0)
        expect(sctp.maxChannels).toEqual(1024)
        expect(sctpStates).toEqual(listOf("connected"))

        val track = RtcMediaTrack(id = "t1", kind = "audio", label = "Mic", enabled = true, muted = false)
        val sender = RtcRtpSender(id = "s1", track = track, streams = listOf("st1"), transport = ice)
        val receiver = RtcRtpReceiver(id = "r1", track = track, transport = ice)
        val tr = RtcRtpTransceiver(
            mid = "0",
            kind = "audio",
            sender = sender,
            receiver = receiver,
            direction = RtcRtpTransceiverDirection.SENDRECV
        )
        tr.stop()
        expect(tr.stopped).toBe(true)
        expect(tr.direction).toBe(RtcRtpTransceiverDirection.STOPPED)
        expect(tr.currentDirection).toBe(RtcRtpTransceiverDirection.STOPPED)

        expect(RtcSdpType.fromWireValue("offer")).toBe(RtcSdpType.OFFER)
        expect(RtcSdpType.fromWireValue("pranswer")).toBe(RtcSdpType.PRANSWER)
        expect(RtcSdpType.fromWireValue("answer")).toBe(RtcSdpType.ANSWER)
        expect(RtcSdpType.fromWireValue("rollback")).toBe(RtcSdpType.ROLLBACK)
        var unknownSdpType = false
        try {
            RtcSdpType.fromWireValue("unknown")
        } catch (_: IllegalArgumentException) {
            unknownSdpType = true
        }
        expect(unknownSdpType).toBe(true)
        expect(RtcBundlePolicy.fromWireValue("balanced")).toBe(RtcBundlePolicy.BALANCED)
        expect(RtcBundlePolicy.fromWireValue("max-compat")).toBe(RtcBundlePolicy.MAX_COMPAT)
        expect(RtcBundlePolicy.fromWireValue("max-bundle")).toBe(RtcBundlePolicy.MAX_BUNDLE)
        expect(RtcBundlePolicy.fromWireValue("other")).toBe(RtcBundlePolicy.BALANCED)
        expect(RtcRtcpMuxPolicy.fromWireValue("require")).toBe(RtcRtcpMuxPolicy.REQUIRE)
        expect(RtcRtcpMuxPolicy.fromWireValue("negotiate")).toBe(RtcRtcpMuxPolicy.NEGOTIATE)
        expect(RtcRtcpMuxPolicy.fromWireValue("other")).toBe(RtcRtcpMuxPolicy.REQUIRE)
        expect(RtcIceTransportPolicy.fromWireValue("relay")).toBe(RtcIceTransportPolicy.RELAY)
        expect(RtcIceTransportPolicy.fromWireValue("all")).toBe(RtcIceTransportPolicy.ALL)
        expect(RtcIceTransportPolicy.fromWireValue("other")).toBe(RtcIceTransportPolicy.ALL)
        expect(RtcRtpTransceiverDirection.fromWireValue("sendrecv")).toBe(RtcRtpTransceiverDirection.SENDRECV)
        expect(RtcRtpTransceiverDirection.fromWireValue("sendonly")).toBe(RtcRtpTransceiverDirection.SENDONLY)
        expect(RtcRtpTransceiverDirection.fromWireValue("recvonly")).toBe(RtcRtpTransceiverDirection.RECVONLY)
        expect(RtcRtpTransceiverDirection.fromWireValue("inactive")).toBe(RtcRtpTransceiverDirection.INACTIVE)
        expect(RtcRtpTransceiverDirection.fromWireValue("stopped")).toBe(RtcRtpTransceiverDirection.STOPPED)
        expect(RtcRtpTransceiverDirection.fromWireValue("other")).toBe(RtcRtpTransceiverDirection.SENDRECV)
        expect(WebRtcException("err", code = "ERR_TEST").code).toBe("ERR_TEST")

        val report = RtcStatsReport(mapOf("id1" to RtcStatsEntry(id = "id1", timestampMs = 1.0, type = "transport", values = emptyMap())))
        expect(report.size).toEqual(1)
        expect(report["id1"]?.type).toBe("transport")
        expect(report.containsKey("id1")).toBe(true)
        expect(report.containsKey("missing")).toBe(false)

        val certA = RtcCertificate("ECDSA", "sha-256", "AA:BB", "PEM", byteArrayOf(1, 2), "PRIV", "PUB", 100L)
        val certB = certA.copy(certificateDer = byteArrayOf(1, 2))
        expect(certA == certB).toBe(true)
        expect(certA.hashCode()).toEqual(certB.hashCode())
        expect(certA == certA.copy(fingerprint = "CC:DD")).toBe(false)

        val txId = ByteArray(12) { it.toByte() }
        val m1 = StunMessage(
            messageType = StunCodec.TYPE_BINDING_RESPONSE,
            transactionId = txId,
            username = "u",
            xorMappedAddress = StunXorAddress("127.0.0.1", 1234),
            data = byteArrayOf(1, 2)
        )
        val m2 = m1.copy(data = byteArrayOf(1, 2))
        val m3 = m1.copy(errorCode = 401, messageType = StunCodec.TYPE_BINDING_ERROR_RESPONSE)
        expect(m1 == m2).toBe(true)
        expect(m1.hashCode()).toEqual(m2.hashCode())
        expect(m1 == m3).toBe(false)
        expect(m1.isSuccessResponse).toBe(true)
        expect(m3.isErrorResponse).toBe(true)
        expect(StunMessage(StunCodec.TYPE_BINDING_REQUEST, txId).isRequest).toBe(true)
        expect(StunMessage(StunCodec.TYPE_SEND_INDICATION, txId).isIndication).toBe(true)

        val chunk1 = SctpChunk(1, 0, byteArrayOf(1, 2))
        val chunk2 = SctpChunk(1, 0, byteArrayOf(1, 2))
        expect(chunk1 == chunk2).toBe(true)
        expect(chunk1.hashCode()).toEqual(chunk2.hashCode())

        val payload1 = SctpDataPayload(
            tsn = 1L,
            streamId = 0,
            streamSequence = 0,
            ppid = 51L,
            unordered = false,
            beginning = true,
            ending = true,
            userData = byteArrayOf(3, 4)
        )
        val payload2 = payload1.copy(userData = byteArrayOf(3, 4))
        expect(payload1 == payload2).toBe(true)
        expect(payload1.hashCode()).toEqual(payload2.hashCode())
    }

    it("covers SdpParser session-level attributes, fmtp/ssrc/msid/directions, and malformed candidates") {
        val rawSdp = listOf(
            "v=0",
            "o=- 999 3 IN IP4 127.0.0.1",
            "s=Call",
            "t=0 0",
            "c=IN IP4 192.0.2.1",
            "a=ice-ufrag:sessUfrag",
            "a=ice-pwd:sessPassword0123456789",
            "a=fingerprint:sha-256 11:22:33:44",
            "a=extmap-allow-mixed",
            "m=video 9 UDP/TLS/RTP/SAVPF 96",
            "a=mid:v0",
            "a=sendonly",
            "a=msid:streamA trackV",
            "a=rtpmap:96 VP8/90000",
            "a=fmtp:96 max-fr=30",
            "a=ssrc:12345 cname:alice",
            "a=custom-media-attr:1",
            "m=audio 9 UDP/TLS/RTP/SAVPF 111",
            "a=mid:a0",
            "a=recvonly",
            "m=application 9 UDP/DTLS/SCTP webrtc-datachannel",
            "a=mid:d0",
            "a=inactive",
            "a=candidate:1 1 udp 2122260223 10.0.0.1 40000 typ host ufrag sessUfrag"
        ).joinToString("\r\n")
        val doc = SdpParser.parse(rawSdp)
        expect(doc.sessionName).toBe("Call")
        expect(doc.connectionAddress).toBe("192.0.2.1")
        expect(doc.sessionIceUfrag).toBe("sessUfrag")
        expect(doc.sessionIcePwd).toBe("sessPassword0123456789")
        expect(doc.sessionFingerprintValue).toBe("11:22:33:44")
        expect(doc.extraSessionAttributes).toEqual(listOf("extmap-allow-mixed"))
        expect(doc.mediaSections[0].direction).toBe(RtcRtpTransceiverDirection.SENDONLY)
        expect(doc.mediaSections[0].msid).toBe("streamA trackV")
        expect(doc.mediaSections[0].fmtps).toEqual(listOf("96 max-fr=30"))
        expect(doc.mediaSections[0].ssrcs).toEqual(listOf("12345 cname:alice"))
        expect(doc.mediaSections[0].extraAttributes).toEqual(listOf("custom-media-attr:1"))
        expect(doc.mediaSections[1].direction).toBe(RtcRtpTransceiverDirection.RECVONLY)
        expect(doc.mediaSections[2].direction).toBe(RtcRtpTransceiverDirection.INACTIVE)
        expect(doc.mediaSections[2].candidates.single().usernameFragment).toBe("sessUfrag")

        val text = doc.toSdpString()
        expect(text).toContain("a=ice-ufrag:sessUfrag")
        expect(text).toContain("a=msid:streamA trackV")
        expect(text).toContain("a=fmtp:96 max-fr=30")
        expect(text).toContain("a=ssrc:12345 cname:alice")
        expect(text).toContain("a=custom-media-attr:1")

        expect(SdpParser.parseCandidateLine("")).toBeNull()
        expect(SdpParser.parseCandidateLine("not-a-candidate")).toBeNull()
        expect(SdpParser.parseCandidateLine("candidate:1 1 udp")).toBeNull()
        expect(SdpParser.parseCandidateLine("candidate:1 1 udp 100 127.0.0.1 notaport typ host")).toBeNull()

        // SctpAssociationCodec additional chunks
        val sack = SctpAssociationCodec.buildSackChunk(cumulativeTsnAck = 12L, advertisedRwnd = 4096L)
        expect(SctpAssociationCodec.parseSackCumulativeTsnAck(sack.value)).toEqual(12L)
        expect(SctpAssociationCodec.parseSackCumulativeTsnAck(byteArrayOf(1, 2))).toBeNull()
        val ftsn = SctpAssociationCodec.buildForwardTsnChunk(99L)
        expect(ftsn.type).toEqual(SctpAssociationCodec.CHUNK_FORWARD_TSN)
        val sdAck = SctpAssociationCodec.buildShutdownAckChunk()
        val sdComp = SctpAssociationCodec.buildShutdownCompleteChunk()
        expect(sdAck.type).toEqual(SctpAssociationCodec.CHUNK_SHUTDOWN_ACK)
        expect(sdComp.type).toEqual(SctpAssociationCodec.CHUNK_SHUTDOWN_COMPLETE)
        expect(SctpAssociationCodec.extractStateCookieFromInitAck(ByteArray(4))).toBeNull()

        // Additional StunMessage equals branches across every field
        val addrA = StunXorAddress("127.0.0.1", 1234)
        val addrB = StunXorAddress("127.0.0.1", 1235)
        val m1 = StunMessage(
            messageType = StunCodec.TYPE_BINDING_RESPONSE,
            transactionId = ByteArray(12) { it.toByte() },
            username = "u",
            xorMappedAddress = addrA,
            data = byteArrayOf(1, 2)
        )
        expect(m1 == m1).toBe(true)
        expect(m1 == (null as Any?)).toBe(false)
        expect(m1 == m1.copy(transactionId = ByteArray(12) { 9 })).toBe(false)
        expect(m1 == m1.copy(username = "other")).toBe(false)
        expect(m1 == m1.copy(xorMappedAddress = addrB)).toBe(false)
        expect(m1 == m1.copy(mappedAddress = addrA)).toBe(false)
        expect(m1 == m1.copy(xorRelayedAddress = addrA)).toBe(false)
        expect(m1 == m1.copy(xorPeerAddress = addrA)).toBe(false)
        expect(m1 == m1.copy(xorPeerAddresses = listOf(addrA))).toBe(false)
        expect(m1 == m1.copy(realm = "r")).toBe(false)
        expect(m1 == m1.copy(nonce = "n")).toBe(false)
        expect(m1 == m1.copy(lifetimeSeconds = 600L)).toBe(false)
        expect(m1 == m1.copy(requestedTransport = 17)).toBe(false)
        expect(m1.copy(data = null) == m1.copy(data = null)).toBe(true)
        expect(m1.copy(data = null) == m1).toBe(false)
        expect(m1 == m1.copy(data = null)).toBe(false)
        expect(m1 == m1.copy(data = byteArrayOf(9, 9))).toBe(false)
        expect(m1 == m1.copy(priority = 999L)).toBe(false)
        expect(m1 == m1.copy(useCandidate = true)).toBe(false)
        expect(m1 == m1.copy(iceControlling = 1UL)).toBe(false)
        expect(m1 == m1.copy(iceControlled = 2UL)).toBe(false)
        expect(m1 == m1.copy(errorReason = "err")).toBe(false)
        expect(m1 == m1.copy(hasMessageIntegrity = true)).toBe(false)
        expect(m1 == m1.copy(messageIntegrityValid = true)).toBe(false)
        expect(m1 == m1.copy(hasFingerprint = true)).toBe(false)
        expect(m1 == m1.copy(fingerprintValid = false)).toBe(false)

        // SdpParser edge branches: ice-options, setup, raddr/rport, end-of-candidates, short m=
        val edgeSdp = listOf(
            "v=0",
            "o=- 1 1 IN IP4 127.0.0.1",
            "s=-",
            "t=0 0",
            "a=sendrecv",
            "m=audio 9",
            "m=video badport UDP/TLS/RTP/SAVPF 96",
            "m=audio 9 UDP/TLS/RTP/SAVPF 111",
            "a=mid:a0",
            "a=ice-options:trickle renomination",
            "a=setup:actpass",
            "a=sendrecv",
            "a=rtpmap:111 opus/48000/2",
            "a=candidate:1 1 tcp 100 10.0.0.2 9 typ srflx raddr 192.168.1.5 rport 50000 generation 0",
            "a=end-of-candidates"
        ).joinToString("\r\n")
        val parsedEdge = SdpParser.parse(edgeSdp)
        expect(parsedEdge.mediaSections.size).toEqual(2)
        expect(parsedEdge.mediaSections[0].port).toEqual(9)
        val audioSec = parsedEdge.mediaSections[1]
        expect(audioSec.iceOptions).toEqual(listOf("trickle", "renomination"))
        expect(audioSec.setup).toBe("actpass")
        expect(audioSec.direction).toBe(RtcRtpTransceiverDirection.SENDRECV)
        expect(audioSec.rtpmaps).toEqual(listOf("111 opus/48000/2"))
        expect(audioSec.endOfCandidates).toBe(true)
        expect(audioSec.candidates.single().relatedAddress).toBe("192.168.1.5")
        expect(audioSec.candidates.single().relatedPort).toEqual(50000)
        expect(parsedEdge.toSdpString()).toContain("a=end-of-candidates")

        // SctpAssociationCodec flags & chunk edge cases
        val uChunk = SctpAssociationCodec.buildDataChunk(
            tsn = 5L,
            streamId = 3,
            streamSequence = 7,
            ppid = 53L,
            userData = byteArrayOf(10, 20),
            unordered = true,
            beginning = false,
            ending = false
        )
        val parsedU = SctpAssociationCodec.parseDataChunk(uChunk)
        expect(parsedU?.unordered).toBe(true)
        expect(parsedU?.beginning).toBe(false)
        expect(parsedU?.ending).toBe(false)
        expect(SctpAssociationCodec.parseDataChunk(SctpChunk(99, 0, ByteArray(16)))).toBeNull()
        expect(SctpAssociationCodec.parseDataChunk(SctpChunk(SctpAssociationCodec.CHUNK_DATA, 0, ByteArray(4)))).toBeNull()
        expect(SctpAssociationCodec.buildShutdownChunk(5L).type).toEqual(SctpAssociationCodec.CHUNK_SHUTDOWN)
        val eqChunk1 = SctpChunk(1, 0, byteArrayOf(1, 2))
        val eqChunk2 = SctpChunk(1, 0, byteArrayOf(1, 2))
        expect(eqChunk1 == (eqChunk2 as Any?)).toBe(true)
        expect(eqChunk1 == SctpChunk(2, 0, byteArrayOf(1, 2))).toBe(false)
    }
}
