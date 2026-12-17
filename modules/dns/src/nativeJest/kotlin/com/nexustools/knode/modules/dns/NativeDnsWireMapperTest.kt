package com.nexustools.knode.modules.dns

import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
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

@JestSuite("NativeDnsWireMapper")
val nativeDnsWireMapperSuite = jestSuite("NativeDnsWireMapper") {
    describe("NativeDnsWireMapper") {
        it("encodesQueriesAndDecodesAllRecordTypesAndErrorCodes") {
            val qid = NativeDnsWireMapper.nextQueryId()
            expect(qid in 1..0xFFFF).toBe(true)
            val qBytes = NativeDnsWireMapper.encodeQueryPacket(qid, "example.com", "a")
            val decodedQuery = KNodeDnsWireCodec.decodePacket(qBytes, 0, qBytes.size)
            expect(decodedQuery.id).toBe(qid)
            expect(decodedQuery.questions.first().name).toBe("example.com")
            expect(decodedQuery.questions.first().type).toBe(KNodeDnsRecordType.A)

            val q = listOf(KNodeDnsQuestion("example.com", KNodeDnsRecordType.A.code))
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
                    KNodeDnsRecord("example.com", KNodeDnsRecordType.SOA.code, ttl = 90, data = KNodeDnsSoaRecordData("ns1.example.com", "host.example.com", 10L, 100, 200, 300, 60L))
                )
            )
            val encoded = KNodeDnsWireCodec.encodePacket(respPkt)
            val (truncated, answers) = NativeDnsWireMapper.decodeResponse(encoded, encoded.size, qid, "example.com", "ANY")
            expect(truncated).toBe(false)
            expect(answers.size).toBe(7)
            expect(answers[0].address).toBe("1.2.3.4")
            expect(answers[1].address).toBe("2001:db8::1")
            expect(answers[2].mx?.exchange).toBe("mx.example.com")
            expect(answers[3].name).toBe("c.example.com")
            expect(answers[4].txt).toEqual(listOf("hello"))
            expect(answers[5].srv?.port).toBe(443)
            expect(answers[6].soa?.nsname).toBe("ns1.example.com")

            // Randomized query IDs are non-zero 16-bit and non-sequential
            val ids = (0 until 16).map { NativeDnsWireMapper.nextQueryId() }
            expect(ids.all { it in 1..0xFFFF }).toBe(true)
            val allConsecutive = ids.zipWithNext().all { (a, b) -> b == ((a and 0xFFFF) + 1) }
            expect(allConsecutive).toBe(false)

            // Transaction ID mismatch must fail closed with EBADRESP
            var idMismatchErr: KNodeSystemException? = null
            try {
                NativeDnsWireMapper.decodeResponse(encoded, encoded.size, qid xor 1, "example.com", "A")
            } catch (err: KNodeSystemException) {
                idMismatchErr = err
            }
            expect(idMismatchErr).toBeNotNull()
            expect(idMismatchErr!!.code).toBe("EBADRESP")

            // NXDOMAIN -> ENOTFOUND (-3008)
            val nxBytes = KNodeDnsWireCodec.encodePacket(
                KNodeDnsPacket(id = qid, isResponse = true, responseCode = KNodeDnsResponseCode.NXDOMAIN.code, questions = q)
            )
            var nxErr: KNodeSystemException? = null
            try {
                NativeDnsWireMapper.decodeResponse(nxBytes, nxBytes.size, qid, "missing.example.com", "A")
            } catch (err: KNodeSystemException) {
                nxErr = err
            }
            expect(nxErr).toBeNotNull()
            expect(nxErr!!.code).toBe("ENOTFOUND")

            // SERVFAIL -> ESERVFAIL (-3001)
            val sfBytes = KNodeDnsWireCodec.encodePacket(
                KNodeDnsPacket(id = qid, isResponse = true, responseCode = KNodeDnsResponseCode.SERVFAIL.code, questions = q)
            )
            var sfErr: KNodeSystemException? = null
            try {
                NativeDnsWireMapper.decodeResponse(sfBytes, sfBytes.size, qid, "broken.example.com", "A")
            } catch (err: KNodeSystemException) {
                sfErr = err
            }
            expect(sfErr).toBeNotNull()
            expect(sfErr!!.code).toBe("ESERVFAIL")
        }
    }
}
