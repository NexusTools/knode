package com.nexustools.knode.modules.dns

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

private inline fun captureDnsCode(block: () -> Unit): String? =
    try {
        block()
        null
    } catch (err: KNodeException) {
        err.code
    }

@JestSuite("DnsServerParser")
val dnsServerParserSuite = jestSuite("DnsServerParser") {
    describe("DnsServerParser") {
        it("parsesServersFormatsReverseArpaResolvConfAndAddresses") {
            expect(DnsServerParser.parseServer("8.8.8.8")).toEqual(DnsServerParser.ServerEndpoint("8.8.8.8", 53))
            expect(DnsServerParser.parseServer("1.1.1.1:5353")).toEqual(DnsServerParser.ServerEndpoint("1.1.1.1", 5353))
            expect(DnsServerParser.parseServer("[::1]")).toEqual(DnsServerParser.ServerEndpoint("::1", 53))
            expect(DnsServerParser.parseServer("[2001:4860:4860::8888]:8053"))
                .toEqual(DnsServerParser.ServerEndpoint("2001:4860:4860::8888", 8053))
            expect(DnsServerParser.parseServer("2001:4860:4860::8888"))
                .toEqual(DnsServerParser.ServerEndpoint("2001:4860:4860::8888", 53))

            expect(captureDnsCode { DnsServerParser.parseServer("   ") }).toBe("ERR_INVALID_ARG_VALUE")
            expect(captureDnsCode { DnsServerParser.parseServer("[::1") }).toBe("ERR_INVALID_ARG_VALUE")
            expect(captureDnsCode { DnsServerParser.parseServer("[]") }).toBe("ERR_INVALID_ARG_VALUE")
            expect(captureDnsCode { DnsServerParser.parseServer("[::1]:0") }).toBe("ERR_INVALID_ARG_VALUE")
            expect(captureDnsCode { DnsServerParser.parseServer("[::1]:65536") }).toBe("ERR_INVALID_ARG_VALUE")
            expect(captureDnsCode { DnsServerParser.parseServer("[::1]extra") }).toBe("ERR_INVALID_ARG_VALUE")
            expect(captureDnsCode { DnsServerParser.parseServer("8.8.8.8:notaport") }).toBe("ERR_INVALID_ARG_VALUE")

            // Reverse ARPA formatting + errors
            expect(DnsServerParser.toReverseArpaName("192.0.2.1")).toBe("1.2.0.192.in-addr.arpa")
            expect(DnsServerParser.toReverseArpaName("2001:db8::1%eth0")).toBe(
                "1.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.8.b.d.0.1.0.0.2.ip6.arpa"
            )
            expect(captureDnsCode { DnsServerParser.toReverseArpaName("999.0.0.1") }).toBe("EINVAL")
            expect(captureDnsCode { DnsServerParser.toReverseArpaName("2001::db8::1") }).toBe("EINVAL")

            // resolv.conf parsing
            val resolv = """
                # comment line
                ; semicolon comment
                search example.org
                nameserver 1.1.1.1
                nameserver 8.8.8.8 # inline comment
                nameserver
            """.trimIndent()
            expect(DnsServerParser.parseResolvConfText(resolv)).toEqual(listOf("1.1.1.1", "8.8.8.8"))

            // IPv4 literal check & formatting helpers
            expect(DnsServerParser.isIpv4Literal("127.0.0.1")).toBe(true)
            expect(DnsServerParser.isIpv4Literal("256.0.0.1")).toBe(false)
            expect(DnsServerParser.isIpv4Literal("1.2.3")).toBe(false)
            expect(DnsServerParser.formatIpv4(byteArrayOf(0, 127, 0, 0, 1), offset = 1)).toBe("127.0.0.1")
            expect(DnsServerParser.formatIpv6(ByteArray(16).apply { this[15] = 1 })).toBe("::1")
            expect(DnsServerParser.formatIpv6(ByteArray(16).apply {
                for (i in 0 until 16 step 2) {
                    this[i] = 0x20
                    this[i + 1] = 0x01
                }
            })).toBe("2001:2001:2001:2001:2001:2001:2001:2001")
        }
    }
}
