package com.nexustools.knode.modules.dns

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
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
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeDnsTest {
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

    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun dnsServerParserCoversIpv4Ipv6ResolvConfAndErrors() {
        val ep1 = DnsServerParser.parseServer("8.8.8.8")
        assertEquals("8.8.8.8" to 53, ep1.host to ep1.port)
        val ep2 = DnsServerParser.parseServer("127.0.0.1:5353")
        assertEquals("127.0.0.1" to 5353, ep2.host to ep2.port)
        val ep3 = DnsServerParser.parseServer("[::1]:5354")
        assertEquals("::1" to 5354, ep3.host to ep3.port)
        val ep4 = DnsServerParser.parseServer("[2001:4860:4860::8888]")
        assertEquals("2001:4860:4860::8888" to 53, ep4.host to ep4.port)
        val ep5 = DnsServerParser.parseServer("2001:4860:4860::8888")
        assertEquals("2001:4860:4860::8888" to 53, ep5.host to ep5.port)

        assertFailsWith<KNodeException> { DnsServerParser.parseServer("   ") }
        assertFailsWith<KNodeException> { DnsServerParser.parseServer("[]") }
        assertFailsWith<KNodeException> { DnsServerParser.parseServer("[::1]:99999") }
        assertFailsWith<KNodeException> { DnsServerParser.parseServer("[::1]junk") }
        assertFailsWith<KNodeException> { DnsServerParser.parseServer("127.0.0.1:0") }

        assertEquals("4.3.2.1.in-addr.arpa", DnsServerParser.toReverseArpaName("1.2.3.4"))
        val v6Arpa = DnsServerParser.toReverseArpaName("2001:db8::1%eth0")
        assertTrue(v6Arpa.startsWith("1.0.0.0."))
        assertTrue(v6Arpa.endsWith(".8.b.d.0.1.0.0.2.ip6.arpa"))
        assertFailsWith<KNodeException> { DnsServerParser.toReverseArpaName("999.1.2.3") }
        assertFailsWith<KNodeException> { DnsServerParser.toReverseArpaName("2001::1::2") }

        val parsedConf = DnsServerParser.parseResolvConfText(
            """
            # comment line
            ; another comment
            search local
            nameserver 1.1.1.1 # inline comment
            nameserver 8.8.4.4
            """.trimIndent()
        )
        assertEquals(listOf("1.1.1.1", "8.8.4.4"), parsedConf)

        assertTrue(DnsServerParser.isIpv4Literal("192.168.0.1"))
        assertFalse(DnsServerParser.isIpv4Literal("256.0.0.1"))
        assertEquals("10.0.0.1", DnsServerParser.formatIpv4(byteArrayOf(10, 0, 0, 1)))
        assertEquals(
            "2001:db8::1",
            DnsServerParser.formatIpv6(
                byteArrayOf(0x20, 0x01, 0x0d, 0xb8.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)
            )
        )
    }

    @Test
    fun basePlatformDnsModuleAndPromisesCoverAllRecordTypesAndCnameFollowing() {
        val backend = StubDnsBackend()
        val dnsMod = BasePlatformDnsModule(backend)
        assertEquals(listOf("9.9.9.9:53"), dnsMod.getServers())
        dnsMod.setServers(listOf("1.1.1.1:5353"))
        assertEquals(listOf("1.1.1.1:5353"), dnsMod.getServers())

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

        assertEquals("1.1.1.1:5353", backend.lastServerUsed)
        assertEquals(listOf(KNodeDnsRecordWithTtl("93.184.216.34", 120)), aWithTtl)
        assertEquals(listOf(KNodeDnsRecordWithTtl("93.184.216.34", null)), aViaCname)
        assertEquals(listOf(KNodeDnsRecordWithTtl("2606:2800:220:1:248:1893:25c8:1946", null)), aaaaNoTtl)
        assertEquals(listOf(KNodeDnsMxRecord("mail.example.com", 10)), mx)
        assertEquals(listOf(listOf("v=spf1")), txt)
        assertEquals(listOf(KNodeDnsSrvRecord("srv.example.com", 443, 1, 5)), srv)
        assertEquals(listOf("canon.example.com"), cname)
        assertEquals(listOf("ns1.example.com"), ns)
        assertEquals(listOf("ptr.example.com"), ptr)
        assertEquals("ns1.example.com", soa?.nsname)
        assertEquals(listOf("ptr.example.com"), rev)
        assertEquals("localhost", svc?.hostname)
        assertEquals("EINVAL", (badRrErr as? KNodeException)?.code)
    }

    @Test
    fun lookupAndServerManagementWorkCleanly() {
        val servers = try {
            KNodeDns.getServers()
        } catch (err: KNodeModuleNotEnabledException) {
            assertEquals(KNodeModuleId.DNS, err.moduleId)
            return
        }
        assertTrue(servers.isNotEmpty())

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
        assertTrue(addrs?.any { it.address == "127.0.0.1" && it.family == 4 } == true)
        assertTrue(!svc?.hostname.isNullOrEmpty())

        val resolver = Resolver(listOf("127.0.0.1:5353"))
        assertEquals(listOf("127.0.0.1:5353"), resolver.getServers())
        resolver.setServers(listOf("[::1]:5354"))
        assertEquals(listOf("[::1]:5354"), resolver.getServers())
        assertFailsWith<KNodeException> { resolver.setServers(listOf("bad:99999")) }
        resolver.cancel()

        KNodeModuleRegistry.registerProvider(KNodeDnsModuleProvider)
        assertSame(KNodeDns, KNode.dns)
        assertTrue(KNode.isModuleLoaded(KNodeModuleId.DNS))
    }
}
