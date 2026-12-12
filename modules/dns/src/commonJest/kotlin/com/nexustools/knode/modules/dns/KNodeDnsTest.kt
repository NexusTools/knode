package com.nexustools.knode.modules.dns

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeDnsLookupAddress
import com.nexustools.knode.model.KNodeDnsLookupOptions
import com.nexustools.knode.model.KNodeDnsMxRecord
import com.nexustools.knode.model.KNodeDnsRecordWithTtl
import com.nexustools.knode.model.KNodeDnsServiceInfo
import com.nexustools.knode.model.KNodeDnsSoaRecord
import com.nexustools.knode.model.KNodeDnsSrvRecord
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class StubDnsBackend : DnsPlatformBackend {
    var lastServerUsed: String = ""
    override fun lookup(hostname: String, options: KNodeDnsLookupOptions): List<KNodeDnsLookupAddress> =
        listOf(KNodeDnsLookupAddress("127.0.0.1", 4))

    override fun lookupService(address: String, port: Int): KNodeDnsServiceInfo =
        KNodeDnsServiceInfo("localhost", "http")

    override fun defaultServers(): List<String> = listOf("9.9.9.9:53")

    override fun queryWire(
        serverHost: String,
        serverPort: Int,
        hostname: String,
        rrtype: String,
        timeoutMs: Int
    ): List<DnsWireAnswer> {
        lastServerUsed = "$serverHost:$serverPort"
        if (hostname == "cname.example.com" && rrtype == "A") {
            return listOf(DnsWireAnswer("CNAME", 60, name = "target.example.com"))
        }
        return when (rrtype) {
            "A" -> listOf(DnsWireAnswer("A", 120, address = "93.184.216.34"))
            "AAAA" -> listOf(DnsWireAnswer("AAAA", 120, address = "2606:2800:220:1:248:1893:25c8:1946"))
            "MX" -> listOf(DnsWireAnswer("MX", 300, mx = KNodeDnsMxRecord("mail.example.com", 10)))
            "TXT" -> listOf(DnsWireAnswer("TXT", 60, txt = listOf("v=spf1")))
            "SRV" -> listOf(DnsWireAnswer("SRV", 60, srv = KNodeDnsSrvRecord("srv.example.com", 443, 1, 5)))
            "CNAME" -> listOf(DnsWireAnswer("CNAME", 60, name = "canon.example.com"))
            "NS" -> listOf(DnsWireAnswer("NS", 60, name = "ns1.example.com"))
            "PTR" -> listOf(DnsWireAnswer("PTR", 60, name = "ptr.example.com"))
            "SOA" -> listOf(
                DnsWireAnswer(
                    "SOA",
                    60,
                    soa = KNodeDnsSoaRecord("ns1.example.com", "hostmaster.example.com", 1L, 7200, 900, 1209600, 300)
                )
            )
            else -> emptyList()
        }
    }

    override fun <T> submitAsync(work: () -> T): KNodePromise<T> = try {
        KNodePromise.resolve(work(), KNodeEventLoop.current())
    } catch (err: Throwable) {
        KNodePromise.reject(err, KNodeEventLoop.current())
    }
}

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

        it("basePlatformDnsModuleAndPromisesCoverAllRecordTypesAndCnameFollowing") {
            val backend = StubDnsBackend()
            val dnsMod = BasePlatformDnsModule(backend)
            expect(dnsMod.getServers()).toEqual(listOf("9.9.9.9:53"))
            dnsMod.setServers(listOf("1.1.1.1:5353"))
            expect(dnsMod.getServers()).toEqual(listOf("1.1.1.1:5353"))

            val loop = KNodeEventLoop()
            var aWithTtl: List<KNodeDnsRecordWithTtl>? = null
            var aViaCname: List<KNodeDnsRecordWithTtl>? = null
            var aaaaNoTtl: List<KNodeDnsRecordWithTtl>? = null
            var mx: List<KNodeDnsMxRecord>? = null
            var txt: List<List<String>>? = null
            var srv: List<KNodeDnsSrvRecord>? = null
            var cname: List<String>? = null
            var ns: List<String>? = null
            var ptr: List<String>? = null
            var soa: KNodeDnsSoaRecord? = null
            var rev: List<String>? = null
            var badRrErr: Throwable? = null
            var svc: KNodeDnsServiceInfo? = null

            loop.withCurrent {
                dnsMod.resolve4("example.com", ttl = true).then { aWithTtl = it }
                dnsMod.resolve4("cname.example.com", ttl = false).then { aViaCname = it }
                dnsMod.resolve6("example.com", ttl = false).then { aaaaNoTtl = it }
                dnsMod.resolveMx("example.com").then { mx = it }
                dnsMod.resolveTxt("example.com").then { txt = it }
                dnsMod.resolveSrv("_tcp.example.com").then { srv = it }
                dnsMod.resolveCname("example.com").then { cname = it }
                dnsMod.resolveNs("example.com").then { ns = it }
                dnsMod.resolvePtr("example.com").then { ptr = it }
                dnsMod.resolveSoa("example.com").then { soa = it }
                dnsMod.reverse("1.2.3.4").then { rev = it }
                dnsMod.lookupService("127.0.0.1", 80).then { svc = it }
                dnsMod.resolve("example.com", "UNKNOWN").catchError { badRrErr = it; emptyList() }
            }
            loop.run()

            expect(backend.lastServerUsed).toBe("1.1.1.1:5353")
            expect(aWithTtl).toEqual(listOf(KNodeDnsRecordWithTtl("93.184.216.34", 120)))
            expect(aViaCname).toEqual(listOf(KNodeDnsRecordWithTtl("93.184.216.34", null)))
            expect(aaaaNoTtl).toEqual(listOf(KNodeDnsRecordWithTtl("2606:2800:220:1:248:1893:25c8:1946", null)))
            expect(mx).toEqual(listOf(KNodeDnsMxRecord("mail.example.com", 10)))
            expect(txt).toEqual(listOf(listOf("v=spf1")))
            expect(srv).toEqual(listOf(KNodeDnsSrvRecord("srv.example.com", 443, 1, 5)))
            expect(cname).toEqual(listOf("canon.example.com"))
            expect(ns).toEqual(listOf("ns1.example.com"))
            expect(ptr).toEqual(listOf("ptr.example.com"))
            expect(soa?.nsname).toBe("ns1.example.com")
            expect(rev).toEqual(listOf("ptr.example.com"))
            expect(svc?.hostname).toBe("localhost")
            expect((badRrErr as? KNodeException)?.code).toBe("EINVAL")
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
            var err: Throwable? = null
            loop.withCurrent {
                KNodeDns.promises.lookup("localhost", KNodeDnsLookupOptions(family = 4, all = true))
                    .then { addrs = it }
                    .catchError { err = it }
                KNodeDns.promises.lookupService("127.0.0.1", 80)
                    .then { svc = it }
                    .catchError { err = it }
            }
            loop.run()
            err?.let { throw it }
            expect(addrs?.any { it.address == "127.0.0.1" && it.family == 4 } == true).toBe(true)
            expect(!svc?.hostname.isNullOrEmpty()).toBe(true)

            val resolver = Resolver(listOf("127.0.0.1:5353"))
            expect(resolver.getServers()).toEqual(listOf("127.0.0.1:5353"))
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
