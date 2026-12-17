package com.nexustools.knode.modules.dns

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeDnsLookupAddress
import com.nexustools.knode.model.KNodeDnsLookupOptions
import com.nexustools.knode.model.KNodeDnsServiceInfo
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("KNodeDns")
val knodeDnsSuite = jestSuite("KNodeDns") {
    describe("KNodeDns") {
        afterEach {
            KNodeModuleRegistry.clear()
        }

        it("dnsServerParserCoversIpv4Ipv6ResolvConfAndErrors") {
            val ep1 = DnsServerParser.parseServer("8.8.8.8")
            expect(ep1.host to ep1.port).toEqual("8.8.8.8" to 53)
            val ep2 = DnsServerParser.parseServer("127.0.0.1:5353")
            expect(ep2.host to ep2.port).toEqual("127.0.0.1" to 5353)
            val ep3 = DnsServerParser.parseServer("[::1]:5354")
            expect(ep3.host to ep3.port).toEqual("::1" to 5354)
            val ep4 = DnsServerParser.parseServer("[2001:4860:4860::8888]")
            expect(ep4.host to ep4.port).toEqual("2001:4860:4860::8888" to 53)
            val ep5 = DnsServerParser.parseServer("2001:4860:4860::8888")
            expect(ep5.host to ep5.port).toEqual("2001:4860:4860::8888" to 53)

            expect { DnsServerParser.parseServer("   ") }.toThrow(KNodeException::class)
            expect { DnsServerParser.parseServer("[]") }.toThrow(KNodeException::class)
            expect { DnsServerParser.parseServer("[::1]:99999") }.toThrow(KNodeException::class)
            expect { DnsServerParser.parseServer("[::1]junk") }.toThrow(KNodeException::class)
            expect { DnsServerParser.parseServer("127.0.0.1:0") }.toThrow(KNodeException::class)

            expect(DnsServerParser.toReverseArpaName("1.2.3.4")).toBe("4.3.2.1.in-addr.arpa")
            val v6Arpa = DnsServerParser.toReverseArpaName("2001:db8::1%eth0")
            expect(v6Arpa.startsWith("1.0.0.0.")).toBe(true)
            expect(v6Arpa.endsWith(".8.b.d.0.1.0.0.2.ip6.arpa")).toBe(true)
            expect { DnsServerParser.toReverseArpaName("999.1.2.3") }.toThrow(KNodeException::class)
            expect { DnsServerParser.toReverseArpaName("2001::1::2") }.toThrow(KNodeException::class)

            val parsedConf = DnsServerParser.parseResolvConfText(
                """
                # comment line
                ; another comment
                search local
                nameserver 1.1.1.1 # inline comment
                nameserver 8.8.4.4
                """.trimIndent()
            )
            expect(parsedConf).toEqual(listOf("1.1.1.1", "8.8.4.4"))

            expect(DnsServerParser.isIpv4Literal("192.168.0.1")).toBe(true)
            expect(DnsServerParser.isIpv4Literal("256.0.0.1")).toBe(false)
            expect(DnsServerParser.formatIpv4(byteArrayOf(10, 0, 0, 1))).toBe("10.0.0.1")
            expect(
                DnsServerParser.formatIpv6(
                    byteArrayOf(0x20, 0x01, 0x0d, 0xb8.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)
                )
            ).toBe("2001:db8::1")
        }

        it("lookupAndServerManagementWorkCleanly") {
            val servers = try {
                KNodeDns.getServers()
            } catch (err: KNodeModuleNotEnabledException) {
                expect(err.moduleId).toBe(KNodeModuleId.DNS)
                return@it
            }
            expect(servers.isNotEmpty()).toBe(true)

            val loop = KNodeEventLoop()
            var addrs: List<KNodeDnsLookupAddress>? = null
            var svc: KNodeDnsServiceInfo? = null
            var badRrErr: Throwable? = null
            var err: Throwable? = null
            loop.withCurrent {
                KNodeDns.promises.lookup("localhost", KNodeDnsLookupOptions(family = 4, all = true))
                    .then { addrs = it }
                    .catchError { err = it }
                KNodeDns.promises.lookupService("127.0.0.1", 80)
                    .then { svc = it }
                    .catchError { err = it }
                KNodeDns.promises.resolve("example.com", "UNKNOWN")
                    .catchError { badRrErr = it; emptyList() }
            }
            loop.run()
            err?.let { throw it }
            expect(addrs?.any { it.address == "127.0.0.1" && it.family == 4 } == true).toBe(true)
            expect(!svc?.hostname.isNullOrEmpty()).toBe(true)
            expect((badRrErr as? KNodeException)?.code).toBe("EINVAL")

            val resolver = KNodeDns.createResolver()
            expect(resolver.getServers()).toEqual(servers)
            resolver.setServers(listOf("[::1]:5354"))
            expect(resolver.getServers()).toEqual(listOf("[::1]:5354"))
            expect { resolver.setServers(listOf("bad:99999")) }.toThrow(KNodeException::class)
            resolver.cancel()

            KNodeModuleRegistry.registerProvider(KNodeDnsModuleProvider)
            expect(KNode.dns).toBe(KNodeDns)
            expect(KNode.isModuleLoaded(KNodeModuleId.DNS)).toBe(true)
        }
    }
}
