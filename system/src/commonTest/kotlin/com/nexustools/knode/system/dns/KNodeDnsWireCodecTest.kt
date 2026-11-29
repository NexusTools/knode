package com.nexustools.knode.system.dns

import kotlin.test.Test
import kotlin.test.assertEquals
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
}
