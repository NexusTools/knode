package com.nexustools.knode.webrtc

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite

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
}
