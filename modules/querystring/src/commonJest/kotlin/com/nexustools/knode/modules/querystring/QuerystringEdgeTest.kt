package com.nexustools.knode.modules.querystring

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeQuerystringOptions
import com.nexustools.knode.runtime.KNodeModuleId

@JestSuite("QuerystringEdge")
val querystringEdgeSuite = jestSuite("QuerystringEdge") {
    describe("DefaultQuerystringModule and KNodeQuerystringModuleProvider") {
        it("covers empty/default separators, trailing delimiter, custom codecs, and surrogate unescape") {
            expect(KNodeQuerystringModuleProvider.moduleId).toBe(KNodeModuleId.QUERYSTRING)
            expect(KNodeQuerystringModuleProvider.create()).toBe(KNodeQuerystring)

            expect(DefaultQuerystringModule.parse("")).toEqual(emptyMap<String, List<String>>())
            expect(DefaultQuerystringModule.stringify(emptyMap())).toBe("")
            expect(DefaultQuerystringModule.escape("")).toBe("")
            expect(DefaultQuerystringModule.unescape("")).toBe("")

            // Empty sep/eq fall back to '&'/'='; trailing delimiter appends empty entry unless maxKeys hit
            expect(DefaultQuerystringModule.parse("a=1&b=2&", sep = "", eq = "")).toEqual(
                mapOf("a" to listOf("1"), "b" to listOf("2"), "" to listOf(""))
            )
            expect(
                DefaultQuerystringModule.parse("a=1&b=2&", options = KNodeQuerystringOptions(maxKeys = 2))
            ).toEqual(mapOf("a" to listOf("1"), "b" to listOf("2")))
            expect(DefaultQuerystringModule.parse("flagonly")).toEqual(mapOf("flagonly" to listOf("")))

            // Custom decodeURIComponent & encodeURIComponent + surrogate handling
            val customParsed = DefaultQuerystringModule.parse(
                "k=val",
                options = KNodeQuerystringOptions(decodeURIComponent = { it.uppercase() })
            )
            expect(customParsed).toEqual(mapOf("K" to listOf("VAL")))
            expect(
                DefaultQuerystringModule.stringify(mapOf("k" to listOf("v")), sep = "", eq = "") { s ->
                    s.uppercase()
                }
            ).toBe("K=V")
            val loneSep = charArrayOf(0xD800.toChar()).concatToString()
            expect(DefaultQuerystringModule.unescape("🚀+${loneSep}%ZZ")).toContain("🚀 ")
            expect(DefaultQuerystringModule.escape("a-._~09AZaz 🚀$loneSep")).toContain("a-._~09AZaz%20%F0%9F%9A%80%EF%BF%BD")
        }
    }
}
