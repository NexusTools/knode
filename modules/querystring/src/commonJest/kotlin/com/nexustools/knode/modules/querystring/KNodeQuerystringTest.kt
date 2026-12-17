package com.nexustools.knode.modules.querystring

import com.nexustools.knode.KNode
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeQuerystringOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("KNodeQuerystring")
val knodeQuerystringSuite = jestSuite("KNodeQuerystring") {
    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("KNodeQuerystring") {
        it("parseAndStringifyHandleMultipleKeysCustomSeparatorsAndMaxKeys") {
            expect(KNodeQuerystring.parse("")).toEqual(emptyMap<String, List<String>>())
            expect(KNodeQuerystring.stringify(emptyMap())).toBe("")

            val parsed = KNodeQuerystring.parse("foo=bar&abc=xyz&abc=123&empty=&flag&")
            expect(parsed).toEqual(
                mapOf(
                    "foo" to listOf("bar"),
                    "abc" to listOf("xyz", "123"),
                    "empty" to listOf(""),
                    "flag" to listOf(""),
                    "" to listOf("")
                )
            )
            expect(KNodeQuerystring.stringify(parsed)).toBe("foo=bar&abc=xyz&abc=123&empty=&flag=&=")

            // Empty sep/eq fall back to '&' and '='
            expect(KNodeQuerystring.parse("a=1", sep = "", eq = "")).toEqual(mapOf("a" to listOf("1")))
            expect(KNodeQuerystring.stringify(mapOf("a" to listOf("1")), sep = "", eq = "")).toBe("a=1")

            // maxKeys = 0 means unlimited; maxKeys = 2 caps keys
            val unlimited = KNodeQuerystring.parse("a=1&b=2&c=3", options = KNodeQuerystringOptions(maxKeys = 0))
            expect(unlimited.size).toBe(3)
            val custom = KNodeQuerystring.parse(
                "a:1;b:2;c:3",
                sep = ";",
                eq = ":",
                options = KNodeQuerystringOptions(maxKeys = 2, decodeURIComponent = { it.uppercase() })
            )
            expect(custom).toEqual(mapOf("A" to listOf("1"), "B" to listOf("2")))
            expect(
                KNodeQuerystring.stringify(mapOf("A" to listOf("1"), "B" to listOf("2")), sep = "|", eq = "~") { s ->
                    s.lowercase()
                }
            ).toBe("a~1|b~2")
        }

        it("escapeAndUnescapePreserveInvalidPercentAndHandleUnicodeSurrogates") {
            expect(KNodeQuerystring.escape("")).toBe("")
            expect(KNodeQuerystring.unescape("")).toBe("")
            expect(KNodeQuerystring.escape("ABC-._~09")).toBe("ABC-._~09")
            expect(KNodeQuerystring.escape("hello world!&=é🚀")).toBe("hello%20world%21%26%3D%C3%A9%F0%9F%9A%80")
            expect(KNodeQuerystring.unescape("hello+world%21%26%3D%C3%A9%F0%9F%9A%80")).toBe("hello world!&=é🚀")
            expect(KNodeQuerystring.unescape("100%25+legit+%ZZ+%2")).toBe("100% legit %ZZ %2")
            // Lone surrogate replaced safely with U+FFFD in escape & unescape
            val loneHigh = charArrayOf(0xD83D.toChar()).concatToString()
            expect(KNodeQuerystring.escape(loneHigh)).toBe("%EF%BF%BD")
            expect(KNodeQuerystring.unescape(loneHigh)).toBe("\uFFFD")

            KNodeModuleRegistry.registerProvider(KNodeQuerystringModuleProvider)
            expect(KNode.querystring).toBe(KNodeQuerystring)
            expect(KNode.require(KNodeModuleId.QUERYSTRING.specifier)).toBe(KNodeQuerystring)
        }
    }
}
