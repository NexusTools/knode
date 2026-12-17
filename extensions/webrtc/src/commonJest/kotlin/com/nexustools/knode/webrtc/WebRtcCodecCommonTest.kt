package com.nexustools.knode.webrtc

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.webrtc.internal.DtlsCertificateGenerator
import com.nexustools.knode.webrtc.internal.EcP256KeyGen
import com.nexustools.knode.webrtc.internal.X25519KeyExchange

@JestSuite
val webRtcCodecCommonSuite: JestSuiteNode = jestSuite("WebRtcCodecCommonTest") {

    it("parses and serializes full JSEP SDP documents with BUNDLE, DTLS, SCTP, and ICE candidates", timeoutMs = 15_000L) {
        val rawSdp = listOf(
            "v=0",
            "o=- 123456789 2 IN IP4 127.0.0.1",
            "s=-",
            "t=0 0",
            "a=group:BUNDLE 0 1",
            "a=msid-semantic: WMS stream1",
            "m=application 9 UDP/DTLS/SCTP webrtc-datachannel",
            "c=IN IP4 0.0.0.0",
            "a=ice-ufrag:ufragA12",
            "a=ice-pwd:passwordSecret0123456789",
            "a=ice-options:trickle",
            "a=fingerprint:sha-256 AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99",
            "a=setup:actpass",
            "a=mid:0",
            "a=sctp-port:5000",
            "a=max-message-size:262144",
            "a=candidate:1 1 udp 2122260223 127.0.0.1 54321 typ host",
            "a=end-of-candidates",
            "m=audio 9 UDP/TLS/RTP/SAVPF 111",
            "c=IN IP4 0.0.0.0",
            "a=ice-ufrag:ufragA12",
            "a=ice-pwd:passwordSecret0123456789",
            "a=fingerprint:sha-256 AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99",
            "a=setup:actpass",
            "a=mid:1",
            "a=sendrecv",
            "a=rtcp-mux",
            "a=rtpmap:111 opus/48000/2"
        ).joinToString("\r\n") + "\r\n"

        val doc = SdpParser.parse(rawSdp)
        expect(doc.version).toEqual(0)
        expect(doc.sessionId).toEqual("123456789")
        expect(doc.bundleMids).toEqual(listOf("0", "1"))
        expect(doc.msidSemantic).toEqual("WMS stream1")
        expect(doc.mediaSections.size).toEqual(2)

        val app = doc.mediaSections[0]
        expect(app.kind).toEqual("application")
        expect(app.protocol).toEqual("UDP/DTLS/SCTP")
        expect(app.iceUfrag).toEqual("ufragA12")
        expect(app.icePwd).toEqual("passwordSecret0123456789")
        expect(app.setup).toEqual("actpass")
        expect(app.sctpPort).toEqual(5000)
        expect(app.maxMessageSize).toEqual(262144L)
        expect(app.endOfCandidates).toBe(true)
        expect(app.candidates.size).toEqual(1)
        expect(app.candidates[0].address).toEqual("127.0.0.1")
        expect(app.candidates[0].port).toEqual(54321)
        expect(app.candidates[0].type).toEqual("host")

        val audio = doc.mediaSections[1]
        expect(audio.kind).toEqual("audio")
        expect(audio.direction).toEqual(RtcRtpTransceiverDirection.SENDRECV)
        expect(audio.rtcpMux).toBe(true)

        val reserialized = SdpParser.parse(doc.toSdpString())
        expect(reserialized.mediaSections.size).toEqual(2)
        expect(reserialized.mediaSections[0].candidates[0].port).toEqual(54321)
    }

    it("encodes and decodes SCTP packets with CRC-32C verification and DCEP open/ack payloads", timeoutMs = 15_000L) {
        val init = SctpAssociationCodec.buildInitChunk(
            initiateTag = 0x11223344L,
            advertisedRwnd = 262144L,
            outboundStreams = 65535,
            inboundStreams = 65535,
            initialTsn = 1000L
        )
        val cookie = byteArrayOf(1, 2, 3, 4, 5)
        val initAck = SctpAssociationCodec.buildInitAckChunk(
            initiateTag = 0x55667788L,
            advertisedRwnd = 262144L,
            outboundStreams = 65535,
            inboundStreams = 65535,
            initialTsn = 2000L,
            stateCookie = cookie
        )
        val dcepOpen = SctpAssociationCodec.encodeDcepOpen(
            label = "chat",
            protocol = "json",
            ordered = false,
            maxPacketLifeTime = null,
            maxRetransmits = 3
        )
        val dataChunk = SctpAssociationCodec.buildDataChunk(
            tsn = 1001L,
            streamId = 2,
            streamSequence = 0,
            ppid = SctpAssociationCodec.PPID_DCEP,
            userData = dcepOpen,
            unordered = false
        )

        val packetBytes = SctpAssociationCodec.encodePacket(
            sourcePort = 5000,
            destinationPort = 5000,
            verificationTag = 0x55667788L,
            chunks = listOf(init, initAck, dataChunk)
        )
        val decoded = SctpAssociationCodec.decodePacket(packetBytes)
        expect(decoded).toBeNotNull()
        expect(decoded!!.checksumValid).toBe(true)
        expect(decoded.verificationTag).toEqual(0x55667788L)
        expect(decoded.chunks.size).toEqual(3)

        val parsedInit = SctpAssociationCodec.parseInitFields(decoded.chunks[0].value)
        expect(parsedInit?.initiateTag).toEqual(0x11223344L)
        expect(SctpAssociationCodec.extractStateCookieFromInitAck(decoded.chunks[1].value)?.toList())
            .toEqual(cookie.toList())

        val parsedData = SctpAssociationCodec.parseDataChunk(decoded.chunks[2])
        expect(parsedData?.ppid).toEqual(SctpAssociationCodec.PPID_DCEP)
        val decodedOpen = SctpAssociationCodec.decodeDcepOpen(parsedData!!.userData)
        expect(decodedOpen?.label).toEqual("chat")
        expect(decodedOpen?.protocol).toEqual("json")
        expect(decodedOpen?.ordered).toBe(false)
        expect(decodedOpen?.maxRetransmits).toEqual(3)

        // Flipping a payload byte invalidates the CRC-32C checksum
        val tampered = packetBytes.copyOf()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0xFF).toByte()
        val tamperedDecoded = SctpAssociationCodec.decodePacket(tampered)
        expect(tamperedDecoded?.checksumValid).toBe(false)
    }

    it("computes exact RFC 7748 X25519 shared secret and rejects all-zero output", timeoutMs = 15_000L) {
        fun hexToBytes(hex: String): ByteArray = ByteArray(hex.length / 2) { i ->
            hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        val alicePriv = hexToBytes("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a")
        val alicePubExpected = hexToBytes("8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a")
        val bobPriv = hexToBytes("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb")
        val bobPubExpected = hexToBytes("de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f")
        val sharedExpected = hexToBytes("4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742")

        val alicePub = X25519KeyExchange.scalarMultBase(alicePriv)
        val bobPub = X25519KeyExchange.scalarMultBase(bobPriv)
        expect(alicePub.toList()).toEqual(alicePubExpected.toList())
        expect(bobPub.toList()).toEqual(bobPubExpected.toList())

        val sharedAB = X25519KeyExchange.scalarMult(alicePriv, bobPub)
        val sharedBA = X25519KeyExchange.scalarMult(bobPriv, alicePub)
        expect(sharedAB.toList()).toEqual(sharedExpected.toList())
        expect(sharedBA.toList()).toEqual(sharedExpected.toList())
        expect(X25519KeyExchange.isAllZero(sharedAB)).toBe(false)

        val lowOrderZero = X25519KeyExchange.scalarMult(alicePriv, ByteArray(32))
        expect(X25519KeyExchange.isAllZero(lowOrderZero)).toBe(true)
    }

    it("computes RFC 6979 NIST P-256 base-point multiplication accurately", timeoutMs = 15_000L) {
        fun hexToBytes(hex: String): ByteArray = ByteArray(hex.length / 2) { i ->
            hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        val scalar = hexToBytes("c9afa9d845ba75166b5c215767b1d6934e50c3db36e89b127b8a622b120f6721")
        val expectedX = hexToBytes("60fed4ba255a9d31c961eb74c6356d68c049b8923b61fa6ce669622e60f29fb6")
        val expectedY = hexToBytes("7903fe1008b8bc99a41ae9e95628bc64f2f1b20c2d7e9f5177a3c294d4462299")

        val (qx, qy) = EcP256KeyGen.multiplyBasePoint(scalar)
        expect(qx.toList()).toEqual(expectedX.toList())
        expect(qy.toList()).toEqual(expectedY.toList())
    }

    it("encodes dynamic UTCTime and GeneralizedTime X.509 validity intervals without static epoch constants", timeoutMs = 15_000L) {
        val mar2026Ms = 1_773_532_800_000L // 2026-03-15T00:00:00Z
        val apr2026Ms = mar2026Ms + 30L * 24L * 3600L * 1000L // 2026-04-14T00:00:00Z
        val utcEncoded = DtlsCertificateGenerator.encodeX509UtcValidity(mar2026Ms, apr2026Ms)
        val ascii = utcEncoded.decodeToString()
        expect(ascii.contains("260315000000Z")).toBe(true)
        expect(ascii.contains("260414000000Z")).toBe(true)
        expect(ascii.contains("250101000000Z")).toBe(false)

        val yr2051Ms = 2_560_000_000_000L // 2051-02-15T...Z -> GeneralizedTime (tag 0x18)
        val genEncoded = DtlsCertificateGenerator.encodeX509UtcValidity(mar2026Ms, yr2051Ms)
        expect(genEncoded.any { it == 0x17.toByte() }).toBe(true)
        expect(genEncoded.any { it == 0x18.toByte() }).toBe(true)
    }

    it("formats and parses srflx and relay SDP candidates with raddr and rport", timeoutMs = 15_000L) {
        val srflxStr = SdpParser.formatSrflxCandidateString(
            foundation = "2",
            component = 1,
            protocol = "udp",
            priority = 1_686_052_607L,
            address = "198.51.100.10",
            port = 54321,
            relatedAddress = "10.0.0.5",
            relatedPort = 40000
        )
        val parsedSrflx = SdpParser.parseCandidateLine(srflxStr)
        expect(parsedSrflx?.type).toEqual("srflx")
        expect(parsedSrflx?.address).toEqual("198.51.100.10")
        expect(parsedSrflx?.port).toEqual(54321)
        expect(parsedSrflx?.relatedAddress).toEqual("10.0.0.5")
        expect(parsedSrflx?.relatedPort).toEqual(40000)

        val relayStr = SdpParser.formatRelayCandidateString(
            foundation = "3",
            component = 1,
            protocol = "udp",
            priority = 16_777_215L,
            address = "203.0.113.5",
            port = 61000,
            relatedAddress = "198.51.100.10",
            relatedPort = 54321
        )
        val parsedRelay = SdpParser.parseCandidateLine(relayStr)
        expect(parsedRelay?.type).toEqual("relay")
        expect(parsedRelay?.address).toEqual("203.0.113.5")
        expect(parsedRelay?.port).toEqual(61000)
        expect(parsedRelay?.relatedAddress).toEqual("198.51.100.10")
        expect(parsedRelay?.relatedPort).toEqual(54321)
    }
}
