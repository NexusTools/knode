package com.nexustools.knode.system.dns

import com.nexustools.knode.exception.KNodeException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertNotNull

class KNodeDnsWireCodecTest {
    @Test
    fun packetRoundTripSupportsAllStandardRecordTypesAndTcpFraming() {
        val original = KNodeDnsPacket(
            id = 0x1234,
            isResponse = true,
            recursionDesired = true,
            recursionAvailable = true,
            questions = listOf(KNodeDnsQuestion("example.com", KNodeDnsRecordType.A.code)),
            answers = listOf(
                KNodeDnsRecord("example.com", KNodeDnsRecordType.A.code, ttl = 300, data = KNodeDnsAddressRecordData("93.184.216.34", false)),
                KNodeDnsRecord("example.com", KNodeDnsRecordType.AAAA.code, ttl = 300, data = KNodeDnsAddressRecordData("2606:2800:220:1:248:1893:25c8:1946", true)),
                KNodeDnsRecord("www.example.com", KNodeDnsRecordType.CNAME.code, ttl = 300, data = KNodeDnsNameRecordData("example.com")),
                KNodeDnsRecord("example.com", KNodeDnsRecordType.MX.code, ttl = 300, data = KNodeDnsMxRecordData(10, "mail.example.com")),
                KNodeDnsRecord("example.com", KNodeDnsRecordType.TXT.code, ttl = 300, data = KNodeDnsTxtRecordData(listOf("v=spf1 -all"))),
                KNodeDnsRecord("_https._tcp.example.com", KNodeDnsRecordType.SRV.code, ttl = 60, data = KNodeDnsSrvRecordData(1, 10, 443, "svc.example.com")),
                KNodeDnsRecord("example.com", KNodeDnsRecordType.NS.code, ttl = 3600, data = KNodeDnsNameRecordData("ns1.example.com")),
                KNodeDnsRecord("34.216.184.93.in-addr.arpa", KNodeDnsRecordType.PTR.code, ttl = 300, data = KNodeDnsNameRecordData("example.com")),
                KNodeDnsRecord("example.com", KNodeDnsRecordType.SOA.code, ttl = 3600, data = KNodeDnsSoaRecordData("ns1.example.com", "hostmaster.example.com", 2026112701L, 7200, 900, 1209600, 300)),
                KNodeDnsRecord("example.com", KNodeDnsRecordType.CAA.code, ttl = 300, data = KNodeDnsCaaRecordData(0, "issue", "letsencrypt.org")),
                KNodeDnsRecord("example.com", KNodeDnsRecordType.NAPTR.code, ttl = 300, data = KNodeDnsNaptrRecordData(100, 10, "U", "E2U+sip", "!^.*$!sip:info@example.com!", "."))
            )
        )

        val tcpWire = KNodeDnsWireCodec.encodeTcpPacket(original)
        val decodedPair = KNodeDnsWireCodec.tryDecodeTcpPacket(tcpWire)
        assertNotNull(decodedPair)
        assertEquals(tcpWire.size, decodedPair.second)
        val decoded = decodedPair.first
        assertEquals(original.id, decoded.id)
        assertEquals(1, decoded.questions.size)
        assertEquals(original.answers.size, decoded.answers.size)
        assertEquals(original.answers, decoded.answers)
    }

    @Test
    fun querySectionsUncompressedRawRecordsAndIpParsingWork() {
        val queryBytes = KNodeDnsWireCodec.encodeQuery(0xABCD, "sub.example.org", KNodeDnsRecordType.AAAA, recursionDesired = false)
        val qPacket = KNodeDnsWireCodec.decodePacket(queryBytes)
        assertEquals(0xABCD, qPacket.id)
        assertEquals(false, qPacket.isResponse)
        assertEquals(false, qPacket.recursionDesired)
        assertEquals("sub.example.org", qPacket.questions.single().name)
        assertEquals(KNodeDnsRecordType.AAAA.code, qPacket.questions.single().typeCode)

        val fullPacket = KNodeDnsPacket(
            id = 42,
            isResponse = true,
            opcode = 2,
            authoritativeAnswer = true,
            truncated = true,
            recursionDesired = true,
            recursionAvailable = true,
            responseCode = KNodeDnsResponseCode.NXDOMAIN.code,
            questions = listOf(KNodeDnsQuestion(".", KNodeDnsRecordType.ANY.code)),
            answers = listOf(KNodeDnsRecord("a.test", KNodeDnsRecordType.TXT.code, data = KNodeDnsTxtRecordData(emptyList()))),
            authorities = listOf(KNodeDnsRecord("test", KNodeDnsRecordType.NS.code, data = KNodeDnsNameRecordData("ns.test"))),
            additionals = listOf(KNodeDnsRecord("", KNodeDnsRecordType.OPT.code, rclass = 4096, data = KNodeDnsRawRecordData(byteArrayOf(1, 2))))
        )
        val uncompressed = KNodeDnsWireCodec.encodePacket(fullPacket, useCompression = false)
        val decFull = KNodeDnsWireCodec.decodePacket(uncompressed)
        assertEquals(2, decFull.opcode)
        assertEquals(true, decFull.authoritativeAnswer)
        assertEquals(true, decFull.truncated)
        assertEquals(KNodeDnsResponseCode.NXDOMAIN.code, decFull.responseCode)
        assertEquals(".", decFull.questions.single().name)
        assertEquals(1, decFull.authorities.size)
        assertEquals(1, decFull.additionals.size)

        assertEquals(KNodeDnsRecordType.UNKNOWN, KNodeDnsRecordType.fromCode(65000))
        assertEquals(KNodeDnsResponseCode.NOERROR, KNodeDnsResponseCode.fromCode(0))

        // IPv4 & IPv6 helpers
        val v4 = KNodeDnsWireCodec.parseIpv4("10.0.1.254")
        assertEquals("10.0.1.254", KNodeDnsWireCodec.formatIpv4(v4))
        assertFailsWith<KNodeException> { KNodeDnsWireCodec.parseIpv4("1.2.3") }
        assertFailsWith<KNodeException> { KNodeDnsWireCodec.parseIpv4("1.2.3.abc") }
        assertFailsWith<KNodeException> { KNodeDnsWireCodec.parseIpv4("1.2.3.256") }

        val v6Loop = KNodeDnsWireCodec.parseIpv6("::1%lo0")
        assertEquals("::1", KNodeDnsWireCodec.formatIpv6(v6Loop))
        val v6Mid = KNodeDnsWireCodec.parseIpv6("fe80::1:2")
        assertEquals("fe80::1:2", KNodeDnsWireCodec.formatIpv6(v6Mid))
        val v6Full = KNodeDnsWireCodec.parseIpv6("2001:0db8:0001:0002:0003:0004:0005:0006")
        assertEquals("2001:db8:1:2:3:4:5:6", KNodeDnsWireCodec.formatIpv6(v6Full))
        assertFailsWith<KNodeException> { KNodeDnsWireCodec.parseIpv6("1::2::3") }
        assertFailsWith<KNodeException> { KNodeDnsWireCodec.parseIpv6("1:2:3:4:5:6:7:8::9") }
        assertFailsWith<KNodeException> { KNodeDnsWireCodec.parseIpv6("1:2:3") }
        assertFailsWith<KNodeException> { KNodeDnsWireCodec.parseIpv6("::zzzz") }
    }

    @Test
    fun malformedTruncatedAndPointerLoopPacketsFailWithDnsError() {
        assertNull(KNodeDnsWireCodec.tryDecodeTcpPacket(byteArrayOf(0x00)))
        assertNull(KNodeDnsWireCodec.tryDecodeTcpPacket(byteArrayOf(0x00, 0x20, 0x01, 0x02)))
        assertFailsWith<KNodeException> { KNodeDnsWireCodec.tryDecodeTcpPacket(byteArrayOf(0), offset = -1) }
        assertFailsWith<KNodeException> { KNodeDnsWireCodec.decodePacket(ByteArray(5)) }
        assertFailsWith<KNodeException> { KNodeDnsWireCodec.decodePacket(ByteArray(12), offset = 5, length = 10) }

        // Pointer loop at offset 12 pointing to itself (0xC0 0x0C)
        val loopPacket = ByteArray(14)
        loopPacket[5] = 1 // qdCount = 1
        loopPacket[12] = 0xC0.toByte()
        loopPacket[13] = 12
        val loopErr = assertFailsWith<KNodeException> { KNodeDnsWireCodec.decodePacket(loopPacket) }
        assertEquals("ERR_DNS_WIRE_FORMAT", loopErr.code)

        // Out-of-bounds pointer
        val oobPtr = ByteArray(14)
        oobPtr[5] = 1
        oobPtr[12] = 0xC0.toByte()
        oobPtr[13] = 99
        assertFailsWith<KNodeException> { KNodeDnsWireCodec.decodePacket(oobPtr) }

        // Unsupported label bits (0x40)
        val badBits = ByteArray(13)
        badBits[5] = 1
        badBits[12] = 0x40
        assertFailsWith<KNodeException> { KNodeDnsWireCodec.decodePacket(badBits) }

        // Truncated question after root label
        val truncQ = ByteArray(15)
        truncQ[5] = 1
        truncQ[12] = 0 // root label
        assertFailsWith<KNodeException> { KNodeDnsWireCodec.decodePacket(truncQ) }

        // Invalid A record RDATA length (3 instead of 4)
        val badA = byteArrayOf(
            0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, // header anCount=1
            0, // root name
            0, 1, 0, 1, 0, 0, 0, 10, 0, 3, 1, 2, 3 // type=A, rdlen=3
        )
        assertFailsWith<KNodeException> { KNodeDnsWireCodec.decodePacket(badA) }

        // Invalid label > 63 bytes when encoding
        assertFailsWith<KNodeException> {
            KNodeDnsWireCodec.encodeQuery(1, "${"a".repeat(64)}.com", KNodeDnsRecordType.A)
        }
        // Invalid CAA empty tag
        assertFailsWith<KNodeException> {
            KNodeDnsWireCodec.encodePacket(
                KNodeDnsPacket(
                    id = 1,
                    answers = listOf(KNodeDnsRecord("x.com", KNodeDnsRecordType.CAA.code, data = KNodeDnsCaaRecordData(0, "", "v")))
                )
            )
        }
        // Invalid TXT > 255 bytes
        assertFailsWith<KNodeException> {
            KNodeDnsWireCodec.encodePacket(
                KNodeDnsPacket(
                    id = 1,
                    answers = listOf(KNodeDnsRecord("x.com", KNodeDnsRecordType.TXT.code, data = KNodeDnsTxtRecordData(listOf("a".repeat(256)))))
                )
            )
        }
        assertContentEquals(
            byteArrayOf(0, 12, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0),
            KNodeDnsWireCodec.encodeTcpPacket(KNodeDnsPacket(id = 0))
        )
        assertContentEquals(
            byteArrayOf(0, 12, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
            KNodeDnsWireCodec.encodeTcpPacket(KNodeDnsPacket(id = 0, recursionDesired = false))
        )
    }
}
