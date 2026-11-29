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
        val parsed = KNodeQuerystring.parse("foo=bar&abc=xyz&abc=123&empty=")
        assertEquals(
            mapOf(
                "foo" to listOf("bar"),
                "abc" to listOf("xyz", "123"),
                "empty" to listOf("")
            ),
            parsed
        )
        assertEquals("foo=bar&abc=xyz&abc=123&empty=", KNodeQuerystring.stringify(parsed))

        val custom = KNodeQuerystring.parse("a:1;b:2;c:3", sep = ";", eq = ":", options = KNodeQuerystringOptions(maxKeys = 2))
        assertEquals(mapOf("a" to listOf("1"), "b" to listOf("2")), custom)
        assertEquals("a:1;b:2", KNodeQuerystring.stringify(custom, sep = ";", eq = ":"))
    }

    @Test
    fun escapeAndUnescapePreserveInvalidPercentAndDecodePlus() {
        assertEquals("hello%20world%21%26%3D%C3%A9", KNodeQuerystring.escape("hello world!&=é"))
        assertEquals("hello world!&=é", KNodeQuerystring.unescape("hello+world%21%26%3D%C3%A9"))
        assertEquals("100% legit %ZZ", KNodeQuerystring.unescape("100%25+legit+%ZZ"))

        KNodeModuleRegistry.registerProvider(KNodeQuerystringModuleProvider)
        assertSame(KNodeQuerystring, KNode.querystring)
        assertSame(KNodeQuerystring, KNode.require(KNodeModuleId.QUERYSTRING.specifier))
    }
}
