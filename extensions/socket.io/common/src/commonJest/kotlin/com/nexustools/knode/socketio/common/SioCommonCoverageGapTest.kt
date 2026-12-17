package com.nexustools.knode.socketio.common

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("SioCommonCoverageGap")
val sioCommonCoverageGapSuite: JestSuiteNode = jestSuite("SioCommonCoverageGapTest") {

    it("covers EioPacket equality/factories, OpenPayload, SioPacketType, SioJson errors, and SioParser/BinaryReconstructor edge cases") {
        val p1 = EioPacket.binaryMessage(byteArrayOf(1, 2, 3))
        val p2 = EioPacket.binaryMessage(byteArrayOf(1, 2, 3))
        val p3 = EioPacket.simple(EioPacketType.NOOP)
        expect(p1.isBinary).toBe(true)
        expect(p3.isBinary).toBe(false)
        expect(p1 == p2).toBe(true)
        expect(p1.hashCode()).toBe(p2.hashCode())
        expect(p1 == p3).toBe(false)
        expect(EioPacket.ping("probe").textData).toBe("probe")
        expect(EioPacket.pong("probe").textData).toBe("probe")
        expect(EioPacket.text(EioPacketType.OPEN, "{}").type).toBe(EioPacketType.OPEN)

        for (t in SioPacketType.entries) {
            expect(SioPacketType.fromCode(t.code)).toBe(t)
        }
        var unknownType = false
        try {
            SioPacketType.fromCode(99)
        } catch (err: SioException) {
            unknownType = err.code == "ERR_SOCKETIO_UNKNOWN_PACKET_TYPE"
        }
        expect(unknownType).toBe(true)

        // Binary packet encode + reconstructor + invalid packet rejection
        val encoded = SioParser.encodeEvent("bin_ev", listOf("hello", byteArrayOf(9, 8, 7)), namespace = "/chat", ackId = 42)
        expect(encoded.binaryAttachments.size).toBe(1)

        val decodedHeader = SioParser.decodeHeader(encoded.textFrame)
        expect(decodedHeader.type).toBe(SioPacketType.BINARY_EVENT)
        expect(decodedHeader.namespace).toBe("/chat")
        expect(decodedHeader.id).toBe(42)

        val recon = SioBinaryReconstructor(decodedHeader)
        expect(recon.receivedCount).toBe(0)
        expect(recon.expectedCount).toBe(1)
        val completed = recon.takeBinary(encoded.binaryAttachments.single())
        expect(completed != null).toBe(true)

        var overflowBinary = false
        try {
            recon.takeBinary(byteArrayOf(1))
        } catch (err: SioException) {
            overflowBinary = err.code == "ERR_SOCKETIO_EXTRA_ATTACHMENT"
        }
        expect(overflowBinary).toBe(true)

        // Malformed SioJson & SioParser packets
        var badJson = false
        try {
            SioJson.parse("[1,")
        } catch (err: SioException) {
            badJson = err.code == "ERR_SOCKETIO_INVALID_JSON"
        }
        expect(badJson).toBe(true)

        var badPacket = false
        try {
            SioParser.decode("9invalid")
        } catch (err: SioException) {
            badPacket = err.code == "ERR_SOCKETIO_UNKNOWN_PACKET_TYPE"
        }
        expect(badPacket).toBe(true)
    }
}
