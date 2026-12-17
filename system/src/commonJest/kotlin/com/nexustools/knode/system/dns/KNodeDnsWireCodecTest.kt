package com.nexustools.knode.system.dns

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("KNodeDnsWireCodec")
val knodeDnsWireCodecSuite = jestSuite("KNodeDnsWireCodec") {
    describe("KNodeDnsWireCodec") {
        it("packetRoundTripSupportsAllStandardRecordTypesAndTcpFraming") {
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
            expect(decodedPair).toBeNotNull()
            expect(decodedPair!!.second).toBe(tcpWire.size)
            val decoded = decodedPair.first
            expect(decoded.id).toBe(original.id)
            expect(decoded.questions.size).toBe(1)
            expect(decoded.answers.size).toBe(original.answers.size)
            expect(decoded.answers).toEqual(original.answers)
        }

        it("querySectionsUncompressedRawRecordsAndIpParsingWork") {
            val queryBytes = KNodeDnsWireCodec.encodeQuery(0xABCD, "sub.example.org", KNodeDnsRecordType.AAAA, recursionDesired = false)
            val qPacket = KNodeDnsWireCodec.decodePacket(queryBytes)
            expect(qPacket.id).toBe(0xABCD)
            expect(qPacket.isResponse).toBe(false)
            expect(qPacket.recursionDesired).toBe(false)
            expect(qPacket.questions.single().name).toBe("sub.example.org")
            expect(qPacket.questions.single().typeCode).toBe(KNodeDnsRecordType.AAAA.code)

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
            expect(decFull.opcode).toBe(2)
            expect(decFull.authoritativeAnswer).toBe(true)
            expect(decFull.truncated).toBe(true)
            expect(decFull.responseCode).toBe(KNodeDnsResponseCode.NXDOMAIN.code)
            expect(decFull.questions.single().name).toBe(".")
            expect(decFull.authorities.size).toBe(1)
            expect(decFull.additionals.size).toBe(1)

            expect(KNodeDnsRecordType.fromCode(65000)).toBe(KNodeDnsRecordType.UNKNOWN)
            expect(KNodeDnsResponseCode.fromCode(0)).toBe(KNodeDnsResponseCode.NOERROR)

            // IPv4 & IPv6 helpers
            val v4 = KNodeDnsWireCodec.parseIpv4("10.0.1.254")
            expect(KNodeDnsWireCodec.formatIpv4(v4)).toBe("10.0.1.254")
            expect { KNodeDnsWireCodec.parseIpv4("1.2.3") }.toThrow(KNodeException::class)
            expect { KNodeDnsWireCodec.parseIpv4("1.2.3.abc") }.toThrow(KNodeException::class)
            expect { KNodeDnsWireCodec.parseIpv4("1.2.3.256") }.toThrow(KNodeException::class)

            val v6Loop = KNodeDnsWireCodec.parseIpv6("::1%lo0")
            expect(KNodeDnsWireCodec.formatIpv6(v6Loop)).toBe("::1")
            val v6Mid = KNodeDnsWireCodec.parseIpv6("fe80::1:2")
            expect(KNodeDnsWireCodec.formatIpv6(v6Mid)).toBe("fe80::1:2")
            val v6Full = KNodeDnsWireCodec.parseIpv6("2001:0db8:0001:0002:0003:0004:0005:0006")
            expect(KNodeDnsWireCodec.formatIpv6(v6Full)).toBe("2001:db8:1:2:3:4:5:6")
            expect { KNodeDnsWireCodec.parseIpv6("1::2::3") }.toThrow(KNodeException::class)
            expect { KNodeDnsWireCodec.parseIpv6("1:2:3:4:5:6:7:8::9") }.toThrow(KNodeException::class)
            expect { KNodeDnsWireCodec.parseIpv6("1:2:3") }.toThrow(KNodeException::class)
            expect { KNodeDnsWireCodec.parseIpv6("::zzzz") }.toThrow(KNodeException::class)
        }

        it("malformedTruncatedAndPointerLoopPacketsFailWithDnsError") {
            expect(KNodeDnsWireCodec.tryDecodeTcpPacket(byteArrayOf(0x00))).toBeNull()
            expect(KNodeDnsWireCodec.tryDecodeTcpPacket(byteArrayOf(0x00, 0x20, 0x01, 0x02))).toBeNull()
            expect { KNodeDnsWireCodec.tryDecodeTcpPacket(byteArrayOf(0), offset = -1) }.toThrow(KNodeException::class)
            expect { KNodeDnsWireCodec.decodePacket(ByteArray(5)) }.toThrow(KNodeException::class)
            expect { KNodeDnsWireCodec.decodePacket(ByteArray(12), offset = 5, length = 10) }.toThrow(KNodeException::class)

            // Pointer loop at offset 12 pointing to itself (0xC0 0x0C)
            val loopPacket = ByteArray(14)
            loopPacket[5] = 1 // qdCount = 1
            loopPacket[12] = 0xC0.toByte()
            loopPacket[13] = 12
            var loopErr: KNodeException? = null
            try {
                KNodeDnsWireCodec.decodePacket(loopPacket)
            } catch (err: KNodeException) {
                loopErr = err
            }
            expect(loopErr).toBeNotNull()
            expect(loopErr!!.code).toBe("ERR_DNS_WIRE_FORMAT")

            // Out-of-bounds pointer
            val oobPtr = ByteArray(14)
            oobPtr[5] = 1
            oobPtr[12] = 0xC0.toByte()
            oobPtr[13] = 99
            expect { KNodeDnsWireCodec.decodePacket(oobPtr) }.toThrow(KNodeException::class)

            // Unsupported label bits (0x40)
            val badBits = ByteArray(13)
            badBits[5] = 1
            badBits[12] = 0x40
            expect { KNodeDnsWireCodec.decodePacket(badBits) }.toThrow(KNodeException::class)

            // Truncated question after root label
            val truncQ = ByteArray(15)
            truncQ[5] = 1
            truncQ[12] = 0 // root label
            expect { KNodeDnsWireCodec.decodePacket(truncQ) }.toThrow(KNodeException::class)

            // Invalid A record RDATA length (3 instead of 4)
            val badA = byteArrayOf(
                0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, // header anCount=1
                0, // root name
                0, 1, 0, 1, 0, 0, 0, 10, 0, 3, 1, 2, 3 // type=A, rdlen=3
            )
            expect { KNodeDnsWireCodec.decodePacket(badA) }.toThrow(KNodeException::class)

            // Invalid label > 63 bytes when encoding
            expect {
                KNodeDnsWireCodec.encodeQuery(1, "${"a".repeat(64)}.com", KNodeDnsRecordType.A)
            }.toThrow(KNodeException::class)
            // Invalid CAA empty tag
            expect {
                KNodeDnsWireCodec.encodePacket(
                    KNodeDnsPacket(
                        id = 1,
                        answers = listOf(KNodeDnsRecord("x.com", KNodeDnsRecordType.CAA.code, data = KNodeDnsCaaRecordData(0, "", "v")))
                    )
                )
            }.toThrow(KNodeException::class)
            // Invalid TXT > 255 bytes
            expect {
                KNodeDnsWireCodec.encodePacket(
                    KNodeDnsPacket(
                        id = 1,
                        answers = listOf(KNodeDnsRecord("x.com", KNodeDnsRecordType.TXT.code, data = KNodeDnsTxtRecordData(listOf("a".repeat(256)))))
                    )
                )
            }.toThrow(KNodeException::class)
            expect(KNodeDnsWireCodec.encodeTcpPacket(KNodeDnsPacket(id = 0)))
                .toEqual(byteArrayOf(0, 12, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0))
            expect(KNodeDnsWireCodec.encodeTcpPacket(KNodeDnsPacket(id = 0, recursionDesired = false)))
                .toEqual(byteArrayOf(0, 12, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0))

            // Truncated RR header / RDATA / MX / TXT / SOA / CAA / name boundaries
            val qDefault = KNodeDnsQuestion("a.com", KNodeDnsRecordType.A.code)
            expect(qDefault.typeCode).toBe(KNodeDnsRecordType.A.code)
            val recDefault = KNodeDnsRecord("a.com", KNodeDnsRecordType.A.code, data = KNodeDnsRawRecordData(ByteArray(0)))
            expect(recDefault.ttl).toBe(0L)
            expect(KNodeDnsResponseCode.fromCode(99)).toBe(KNodeDnsResponseCode.SERVFAIL)

            // Truncated RR after name
            expect { KNodeDnsWireCodec.decodePacket(byteArrayOf(0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 1)) }.toThrow(KNodeException::class)
            // Truncated RR RDATA
            expect { KNodeDnsWireCodec.decodePacket(byteArrayOf(0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 1, 0, 1, 0, 0, 0, 1, 0, 10, 1)) }.toThrow(KNodeException::class)
            // Truncated MX RDATA (len=2 < 3)
            expect { KNodeDnsWireCodec.decodePacket(byteArrayOf(0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 15, 0, 1, 0, 0, 0, 1, 0, 2, 0, 10)) }.toThrow(KNodeException::class)
            // Truncated TXT RDATA
            expect { KNodeDnsWireCodec.decodePacket(byteArrayOf(0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 16, 0, 1, 0, 0, 0, 1, 0, 2, 5, 65)) }.toThrow(KNodeException::class)
            // Truncated SOA RDATA
            expect { KNodeDnsWireCodec.decodePacket(byteArrayOf(0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 6, 0, 1, 0, 0, 0, 1, 0, 4, 0, 0, 1, 2)) }.toThrow(KNodeException::class)
            // Truncated CAA RDATA
            expect { KNodeDnsWireCodec.decodePacket(byteArrayOf(0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1, 1, 0, 1, 0, 0, 0, 1, 0, 3, 0, 9, 65)) }.toThrow(KNodeException::class)
            // Truncated compression pointer (0xC0 without second byte) and truncated label
            expect { KNodeDnsWireCodec.decodePacket(byteArrayOf(0, 1, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0xC0.toByte())) }.toThrow(KNodeException::class)
            expect { KNodeDnsWireCodec.decodePacket(byteArrayOf(0, 1, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 5, 65)) }.toThrow(KNodeException::class)
            expect { KNodeDnsWireCodec.decodePacket(byteArrayOf(0, 1, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0)) }.toThrow(KNodeException::class)
        }
    }
}
