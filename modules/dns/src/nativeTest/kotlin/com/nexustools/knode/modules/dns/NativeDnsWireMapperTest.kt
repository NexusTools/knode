package com.nexustools.knode.modules.dns

import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.system.dns.KNodeDnsAddressRecordData
import com.nexustools.knode.system.dns.KNodeDnsMxRecordData
import com.nexustools.knode.system.dns.KNodeDnsNameRecordData
import com.nexustools.knode.system.dns.KNodeDnsPacket
import com.nexustools.knode.system.dns.KNodeDnsQuestion
import com.nexustools.knode.system.dns.KNodeDnsRecord
import com.nexustools.knode.system.dns.KNodeDnsRecordType
import com.nexustools.knode.system.dns.KNodeDnsResponseCode
import com.nexustools.knode.system.dns.KNodeDnsSoaRecordData
import com.nexustools.knode.system.dns.KNodeDnsSrvRecordData
import com.nexustools.knode.system.dns.KNodeDnsTxtRecordData
import com.nexustools.knode.system.dns.KNodeDnsWireCodec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class NativeDnsWireMapperTest {
    @Test
    fun encodesQueriesAndDecodesAllRecordTypesAndErrorCodes() {
        val qid = NativeDnsWireMapper.nextQueryId()
        assertTrue(qid in 1..0xFFFF)
        val qBytes = NativeDnsWireMapper.encodeQueryPacket(qid, "example.com", "a")
        val decodedQuery = KNodeDnsWireCodec.decodePacket(qBytes, 0, qBytes.size)
        assertEquals(qid, decodedQuery.id)
        assertEquals("example.com", decodedQuery.questions.first().name)
        assertEquals(KNodeDnsRecordType.A, decodedQuery.questions.first().type)

        val q = listOf(KNodeDnsQuestion("example.com", KNodeDnsRecordType.A))
        val respPkt = KNodeDnsPacket(
            id = qid,
            isResponse = true,
            recursionDesired = true,
            recursionAvailable = true,
            questions = q,
            answers = listOf(
                KNodeDnsRecord("example.com", KNodeDnsRecordType.A.code, ttl = 60, data = KNodeDnsAddressRecordData("1.2.3.4", false)),
                KNodeDnsRecord("example.com", KNodeDnsRecordType.AAAA.code, ttl = 60, data = KNodeDnsAddressRecordData("2001:db8::1", true)),
                KNodeDnsRecord("example.com", KNodeDnsRecordType.MX.code, ttl = 120, data = KNodeDnsMxRecordData(10, "mx.example.com")),
                KNodeDnsRecord("example.com", KNodeDnsRecordType.CNAME.code, ttl = 30, data = KNodeDnsNameRecordData("c.example.com")),
                KNodeDnsRecord("example.com", KNodeDnsRecordType.TXT.code, ttl = 45, data = KNodeDnsTxtRecordData(listOf("hello"))),
                KNodeDnsRecord("example.com", KNodeDnsRecordType.SRV.code, ttl = 50, data = KNodeDnsSrvRecordData(1, 2, 443, "srv.example.com")),
                KNodeDnsRecord("example.com", KNodeDnsRecordType.SOA.code, ttl = 90, data = KNodeDnsSoaRecordData("ns1.example.com", "host.example.com", 10L, 100L, 200L, 300L, 60L))
            )
        )
        val encoded = KNodeDnsWireCodec.encodePacket(respPkt)
        val (truncated, answers) = NativeDnsWireMapper.decodeResponse(encoded, encoded.size, "example.com", "ANY")
        assertEquals(false, truncated)
        assertEquals(7, answers.size)
        assertEquals("1.2.3.4", answers[0].address)
        assertEquals("2001:db8::1", answers[1].address)
        assertEquals("mx.example.com", answers[2].mx?.exchange)
        assertEquals("c.example.com", answers[3].name)
        assertEquals(listOf("hello"), answers[4].txt)
        assertEquals(443, answers[5].srv?.port)
        assertEquals("ns1.example.com", answers[6].soa?.nsname)

        // NXDOMAIN -> ENOTFOUND (-3008)
        val nxBytes = KNodeDnsWireCodec.encodePacket(
            KNodeDnsPacket(id = qid, isResponse = true, responseCode = KNodeDnsResponseCode.NXDOMAIN.code, questions = q)
        )
        val nxErr = assertFailsWith<KNodeSystemException> {
            NativeDnsWireMapper.decodeResponse(nxBytes, nxBytes.size, "missing.example.com", "A")
        }
        assertEquals("ENOTFOUND", nxErr.code)

        // SERVFAIL -> ESERVFAIL (-3001)
        val sfBytes = KNodeDnsWireCodec.encodePacket(
            KNodeDnsPacket(id = qid, isResponse = true, responseCode = KNodeDnsResponseCode.SERVFAIL.code, questions = q)
        )
        val sfErr = assertFailsWith<KNodeSystemException> {
            NativeDnsWireMapper.decodeResponse(sfBytes, sfBytes.size, "broken.example.com", "A")
        }
        assertEquals("ESERVFAIL", sfErr.code)
    }
}
