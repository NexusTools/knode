package com.nexustools.knode.modules.querystring

import com.nexustools.knode.KNode
import com.nexustools.knode.model.KNodeQuerystringOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class KNodeQuerystringTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun parseAndStringifyHandleMultipleKeysCustomSeparatorsAndMaxKeys() {
        assertEquals(emptyMap(), KNodeQuerystring.parse(""))
        assertEquals("", KNodeQuerystring.stringify(emptyMap()))

        val parsed = KNodeQuerystring.parse("foo=bar&abc=xyz&abc=123&empty=&flag&")
        assertEquals(
            mapOf(
                "foo" to listOf("bar"),
                "abc" to listOf("xyz", "123"),
                "empty" to listOf(""),
                "flag" to listOf(""),
                "" to listOf("")
            ),
            parsed
        )
        assertEquals("foo=bar&abc=xyz&abc=123&empty=&flag=&=", KNodeQuerystring.stringify(parsed))

        // Empty sep/eq fall back to '&' and '='
        assertEquals(mapOf("a" to listOf("1")), KNodeQuerystring.parse("a=1", sep = "", eq = ""))
        assertEquals("a=1", KNodeQuerystring.stringify(mapOf("a" to listOf("1")), sep = "", eq = ""))

        // maxKeys = 0 means unlimited; maxKeys = 2 caps keys
        val unlimited = KNodeQuerystring.parse("a=1&b=2&c=3", options = KNodeQuerystringOptions(maxKeys = 0))
        assertEquals(3, unlimited.size)
        val custom = KNodeQuerystring.parse(
            "a:1;b:2;c:3",
            sep = ";",
            eq = ":",
            options = KNodeQuerystringOptions(maxKeys = 2, decodeURIComponent = { it.uppercase() })
        )
        assertEquals(mapOf("A" to listOf("1"), "B" to listOf("2")), custom)
        assertEquals(
            "a~1|b~2",
            KNodeQuerystring.stringify(mapOf("A" to listOf("1"), "B" to listOf("2")), sep = "|", eq = "~") { s ->
                s.lowercase()
            }
        )
    }

    @Test
    fun escapeAndUnescapePreserveInvalidPercentAndHandleUnicodeSurrogates() {
        assertEquals("", KNodeQuerystring.escape(""))
        assertEquals("", KNodeQuerystring.unescape(""))
        assertEquals("ABC-._~09", KNodeQuerystring.escape("ABC-._~09"))
        assertEquals("hello%20world%21%26%3D%C3%A9%F0%9F%9A%80", KNodeQuerystring.escape("hello world!&=é🚀"))
        assertEquals("hello world!&=é🚀", KNodeQuerystring.unescape("hello+world%21%26%3D%C3%A9%F0%9F%9A%80"))
        assertEquals("100% legit %ZZ %2", KNodeQuerystring.unescape("100%25+legit+%ZZ+%2"))
        // Lone surrogate replaced safely with U+FFFD in escape & unescape
        assertEquals("%EF%BF%BD", KNodeQuerystring.escape("\uD83D"))
        assertEquals("\uFFFD", KNodeQuerystring.unescape("\uD83D"))

        KNodeModuleRegistry.registerProvider(KNodeQuerystringModuleProvider)
        assertSame(KNodeQuerystring, KNode.querystring)
        assertSame(KNodeQuerystring, KNode.require(KNodeModuleId.QUERYSTRING.specifier))
    }
}
