package com.nexustools.knode.modules.dns

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeDnsLookupAddress
import com.nexustools.knode.model.KNodeDnsLookupOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeDnsTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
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

        val loop = KNodeEventLoop.current()
        var addrs: List<KNodeDnsLookupAddress>? = null
        var err: Throwable? = null
        loop.withCurrent {
            KNodeDns.promises.lookup("localhost", KNodeDnsLookupOptions(family = 4, all = true))
                .then { addrs = it }
                .catchError { err = it }
        }
        loop.run()
        err?.let { throw it }
        assertTrue(addrs?.any { it.address == "127.0.0.1" && it.family == 4 } == true)

        assertEquals(
            "4.3.2.1.in-addr.arpa",
            DnsServerParser.toReverseArpaName("1.2.3.4")
        )

        val resolver = Resolver(listOf("127.0.0.1:5353"))
        assertEquals(listOf("127.0.0.1:5353"), resolver.getServers())

        KNodeModuleRegistry.registerProvider(KNodeDnsModuleProvider)
        assertSame(KNodeDns, KNode.dns)
        assertTrue(KNode.isModuleLoaded(KNodeModuleId.DNS))
    }
}
