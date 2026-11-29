package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeDnsLookupOptions
import com.nexustools.knode.modules.dns.DnsServerParser
import com.nexustools.knode.modules.dns.Resolver
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("DnsConformance")
val dnsConformanceSpec = jestSuite("DnsConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:dns edge cases mirrored from test-dns-*.js") {
        it("resolves localhost, validates reverse ARPA names, and manages Resolver servers") {
            val dns = KNode.dns
            expect(KNode.require(KNodeModuleId.DNS.specifier)).toBe(dns)

            expect(DnsServerParser.toReverseArpaName("127.0.0.1")).toBe("1.0.0.127.in-addr.arpa")
            val resolver = Resolver(listOf("127.0.0.1:5353"))
            expect(resolver.getServers()).toEqual(listOf("127.0.0.1:5353"))

            if (ConformancePlatformSupport.isBrowserSandbox) {
                expect { dns.getServers() }.toThrow(KNodeUnsupportedCapabilityException::class)
                return@it
            }

            val servers = dns.getServers()
            expect(servers.isNotEmpty()).toBe(true)

            val addresses = ConformanceLoopHelper.awaitPromise {
                dns.lookup("localhost", KNodeDnsLookupOptions(family = 4, all = true))
            }
            expect(addresses.any { it.address == "127.0.0.1" && it.family == 4 }).toBe(true)
        }
    }
}
