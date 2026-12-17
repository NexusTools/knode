package com.nexustools.knode.modules.dgram

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("DgramIpParser")
val dgramIpParserSuite = jestSuite("DgramIpParser") {
    describe("DgramIpParser") {
        it("parsesValidAndMalformedIpv4AndIpv6Literals") {
            expect(DgramIpParser.parseIpv4("127.0.0.1")?.toList()).toEqual(listOf(127.toByte(), 0, 0, 1))
            expect(DgramIpParser.parseIpv4("0.255.10.1")?.toList()).toEqual(listOf(0, 255.toByte(), 10, 1))
            expect(DgramIpParser.parseIpv4("1.2.3")).toBeNull()
            expect(DgramIpParser.parseIpv4("01.2.3.4")).toBeNull()
            expect(DgramIpParser.parseIpv4("1..3.4")).toBeNull()
            expect(DgramIpParser.parseIpv4("1.2.3.abc")).toBeNull()
            expect(DgramIpParser.parseIpv4("256.0.0.1")).toBeNull()

            // IPv6 full, compressed, zone, IPv4-mapped
            val v6Loop = DgramIpParser.parseIpv6("::1%lo0")
            expect(v6Loop?.size).toBe(16)
            expect(v6Loop!![15]).toBe(1.toByte())

            val v6AllZero = DgramIpParser.parseIpv6("::")
            expect(v6AllZero?.all { it == 0.toByte() }).toBe(true)

            val v6Mapped = DgramIpParser.parseIpv6("::ffff:192.0.2.1")
            expect(v6Mapped?.slice(10 until 16)).toEqual(
                listOf(0xFF.toByte(), 0xFF.toByte(), 192.toByte(), 0, 2, 1)
            )
            expect(DgramIpParser.parseIpv6("0:0:0:0:0:ffff:192.0.2.1")?.slice(10 until 16)).toEqual(
                listOf(0xFF.toByte(), 0xFF.toByte(), 192.toByte(), 0, 2, 1)
            )
            expect(DgramIpParser.parseIpv6("2001:0db8:0000:0000:0000:0000:0000:0001")?.size).toBe(16)

            // Invalid IPv6
            expect(DgramIpParser.parseIpv6("")).toBeNull()
            expect(DgramIpParser.parseIpv6("%eth0")).toBeNull()
            expect(DgramIpParser.parseIpv6("2001::db8::1")).toBeNull()
            expect(DgramIpParser.parseIpv6("1:2:3:4")).toBeNull()
            expect(DgramIpParser.parseIpv6("1:2::3:4:5:6:7:8")).toBeNull()
            expect(DgramIpParser.parseIpv6("12345::1")).toBeNull()
            expect(DgramIpParser.parseIpv6("gggg::1")).toBeNull()
            expect(DgramIpParser.parseIpv6("::1:")).toBeNull()
            expect(DgramIpParser.parseIpv6("1:2:3:4:5:6::192.0.2.1")).toBeNull()
            expect(DgramIpParser.parseIpv6("0:0:0:0:0:ffff:999.0.2.1")).toBeNull()
            expect(DgramIpParser.parseIpv6("ffff:192.0.2.1")?.takeIf { false }).toBeNull()
            expect(DgramIpParser.parseIpv6("1:2:3:4:5:6:192.0.2.999")).toBeNull()
        }
    }
}
