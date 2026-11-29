package com.nexustools.knode.modules.punycode

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class KNodePunycodeTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun rfc3492EncodeDecodeAndDomainsMatchSpec() {
        assertEquals("maana-pta", KNodePunycode.encode("mañana"))
        assertEquals("mañana", KNodePunycode.decode("maana-pta"))

        assertEquals("--dqo34k", KNodePunycode.encode("☃-⌘"))
        assertEquals("☃-⌘", KNodePunycode.decode("--dqo34k"))

        assertEquals("bcher-kva", KNodePunycode.encode("bücher"))
        assertEquals("bücher", KNodePunycode.decode("bcher-kva"))

        assertEquals("xn--maana-pta.com", KNodePunycode.toASCII("mañana.com"))
        assertEquals("mañana.com", KNodePunycode.toUnicode("xn--maana-pta.com"))
        assertEquals("xn----dqo34k.example.org", KNodePunycode.toASCII("☃-⌘.example.org"))
        assertEquals("☃-⌘.example.org", KNodePunycode.toUnicode("xn----dqo34k.example.org"))
        assertEquals("user@xn--maana-pta.com", KNodePunycode.toASCII("user@mañana.com"))
    }

    @Test
    fun ucs2HandlesSurrogatePairsAndRegistryProviderWorks() {
        val decoded = KNodePunycode.ucs2.decode("a\uD83D\uDE00b")
        assertContentEquals(intArrayOf(0x61, 0x1F600, 0x62), decoded)
        assertEquals("a\uD83D\uDE00b", KNodePunycode.ucs2.encode(decoded))

        assertFailsWith<KNodeException> {
            KNodePunycode.ucs2.encode(intArrayOf(0x110000))
        }
        assertFailsWith<KNodeException> {
            KNodePunycode.decode("abc-!")
        }
        assertFailsWith<KNodeException> {
            KNodePunycode.decode("abc-z")
        }

        KNodeModuleRegistry.registerProvider(KNodePunycodeModuleProvider)
        assertSame(KNodePunycode, KNode.punycode)
        assertSame(KNodePunycode, KNode.require(KNodeModuleId.PUNYCODE.specifier))
    }
}
