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
        assertEquals("2.3.1", KNodePunycode.version)
        assertEquals("maana-pta", KNodePunycode.encode("mañana"))
        assertEquals("mañana", KNodePunycode.decode("maana-pta"))

        assertEquals("--dqo34k", KNodePunycode.encode("☃-⌘"))
        assertEquals("☃-⌘", KNodePunycode.decode("--dqo34k"))

        assertEquals("bcher-kva", KNodePunycode.encode("bücher"))
        assertEquals("bücher", KNodePunycode.decode("bcher-kva"))

        // RFC 3492 pure non-ASCII and mixed cases + uppercase decode
        assertEquals("ihqwcrb4cv8a8dqg056pqjye", KNodePunycode.encode("他们为什么不说中文"))
        assertEquals("他们为什么不说中文", KNodePunycode.decode("IHQWCRB4CV8A8DQG056PQJYE"))
        assertEquals("plain-", KNodePunycode.encode("plain"))
        assertEquals("plain", KNodePunycode.decode("plain-"))

        assertEquals("xn--maana-pta.com", KNodePunycode.toASCII("mañana.com"))
        assertEquals("mañana.com", KNodePunycode.toUnicode("xn--maana-pta.com"))
        assertEquals("xn----dqo34k.example.org", KNodePunycode.toASCII("☃-⌘.example.org"))
        assertEquals("☃-⌘.example.org", KNodePunycode.toUnicode("XN----DQO34K.example.org"))
        assertEquals("user@xn--maana-pta.com", KNodePunycode.toASCII("user@mañana.com"))
        // Ideographic separators mapped to '.'
        assertEquals("xn--maana-pta.com", KNodePunycode.toASCII("mañana\u3002com"))
        assertEquals("example.com", KNodePunycode.toASCII("example.com"))
        assertEquals("example.com", KNodePunycode.toUnicode("example.com"))
    }

    @Test
    fun ucs2AndErrorBranchesWorkCleanly() {
        val decoded = KNodePunycode.ucs2.decode("a\uD83D\uDE00b")
        assertContentEquals(intArrayOf(0x61, 0x1F600, 0x62), decoded)
        assertEquals("a\uD83D\uDE00b", KNodePunycode.ucs2.encode(decoded))
        assertEquals("a\uD83D\uDE00b", KNodePunycode.ucs2.encode(decoded.toList()))

        // Unpaired high surrogate preserved in ucs2.decode
        val unpaired = KNodePunycode.ucs2.decode("\uD83Dx")
        assertContentEquals(intArrayOf(0xD83D, 0x78), unpaired)

        assertFailsWith<KNodeException> {
            KNodePunycode.ucs2.encode(intArrayOf(-1))
        }
        assertFailsWith<KNodeException> {
            KNodePunycode.ucs2.encode(intArrayOf(0x110000))
        }
        assertFailsWith<KNodeException> {
            KNodePunycode.decode("é-abc") // non-ASCII before delimiter
        }
        assertFailsWith<KNodeException> {
            KNodePunycode.decode("abc-!") // invalid digit
        }
        assertFailsWith<KNodeException> {
            KNodePunycode.decode("abc-z") // unexpected end of string (z >= threshold, needs continuation)
        }
        assertFailsWith<KNodeException> {
            KNodePunycode.decode("999999999") // weight overflow (digit 35 >= TMAX)
        }

        KNodeModuleRegistry.registerProvider(KNodePunycodeModuleProvider)
        assertSame(KNodePunycode, KNode.punycode)
        assertSame(KNodePunycode, KNode.require(KNodeModuleId.PUNYCODE.specifier))
    }
}
