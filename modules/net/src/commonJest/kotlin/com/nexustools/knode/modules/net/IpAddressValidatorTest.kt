package com.nexustools.knode.modules.net

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("IpAddressValidator")
val ipAddressValidatorSuite = jestSuite("IpAddressValidator") {
    describe("IpAddressValidator") {
        it("validatesAllIpv4AndIpv6FormsAndRejectsMalformedAddresses") {
            expect(IpAddressValidator.isIP("127.0.0.1")).toBe(4)
            expect(IpAddressValidator.isIP("0.0.0.0")).toBe(4)
            expect(IpAddressValidator.isIP("255.255.255.255")).toBe(4)
            expect(IpAddressValidator.isIP("::1")).toBe(6)
            expect(IpAddressValidator.isIP("not-an-ip")).toBe(0)

            // IPv4 negative edges
            expect(IpAddressValidator.isIPv4("")).toBe(false)
            expect(IpAddressValidator.isIPv4("255.255.255.2551")).toBe(false)
            expect(IpAddressValidator.isIPv4("1.2.3")).toBe(false)
            expect(IpAddressValidator.isIPv4("1..3.4")).toBe(false)
            expect(IpAddressValidator.isIPv4("1234.1.1.1")).toBe(false)
            expect(IpAddressValidator.isIPv4("01.2.3.4")).toBe(false)
            expect(IpAddressValidator.isIPv4("1.2.3.4a")).toBe(false)
            expect(IpAddressValidator.isIPv4("256.0.0.1")).toBe(false)

            // IPv6 positive edges
            expect(IpAddressValidator.isIPv6("2001:0db8:85a3:0000:0000:8a2e:0370:7334")).toBe(true)
            expect(IpAddressValidator.isIPv6("fe80::1%eth0")).toBe(true)
            expect(IpAddressValidator.isIPv6("::")).toBe(true)
            expect(IpAddressValidator.isIPv6("::ffff:192.0.2.1")).toBe(true)
            expect(IpAddressValidator.isIPv6("0:0:0:0:0:ffff:192.0.2.1")).toBe(true)

            // IPv6 negative edges
            expect(IpAddressValidator.isIPv6("")).toBe(false)
            expect(IpAddressValidator.isIPv6("fe80::1%")).toBe(false)
            expect(IpAddressValidator.isIPv6("2001::db8::1")).toBe(false)
            expect(IpAddressValidator.isIPv6("1:2:3:4:5:6:7")).toBe(false)
            expect(IpAddressValidator.isIPv6("1:2:3:4:5:6:7:8:9")).toBe(false)
            expect(IpAddressValidator.isIPv6("1:2::3:4:5:6:7:8")).toBe(false)
            expect(IpAddressValidator.isIPv6("1:2:3:::4")).toBe(false)
            expect(IpAddressValidator.isIPv6("12345::1")).toBe(false)
            expect(IpAddressValidator.isIPv6("zzzz::1")).toBe(false)
            expect(IpAddressValidator.isIPv6("::ffff:999.0.0.1")).toBe(false)
            expect(IpAddressValidator.isIPv6("1:2:3:4:5:6::7:8")).toBe(false)
            expect(IpAddressValidator.isIPv6("::1:2:3:4:5:6:7:8")).toBe(false)
            expect(IpAddressValidator.isIPv6("1::2:3:4:5:6:7:8")).toBe(false)
            expect(IpAddressValidator.isIPv6("1:2:3:4::192.0.2.999")).toBe(false)
        }
    }
}
