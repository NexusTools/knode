package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeQuerystringOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("QuerystringConformance")
val querystringConformanceSpec = jestSuite("QuerystringConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:querystring edge cases mirrored from test-querystring-*.js") {
        it("parses and stringifies duplicate keys, empty values, custom delimiters, and maxKeys") {
            val qs = KNode.querystring
            expect(KNode.require(KNodeModuleId.QUERYSTRING.specifier)).toBe(qs)

            val parsed = qs.parse("foo=bar&abc=xyz&abc=123&empty=")
            expect(parsed).toEqual(
                mapOf(
                    "foo" to listOf("bar"),
                    "abc" to listOf("xyz", "123"),
                    "empty" to listOf("")
                )
            )
            expect(qs.stringify(parsed)).toBe("foo=bar&abc=xyz&abc=123&empty=")

            val limited = qs.parse(
                str = "a:1;b:2;c:3",
                sep = ";",
                eq = ":",
                options = KNodeQuerystringOptions(maxKeys = 2)
            )
            expect(limited).toEqual(mapOf("a" to listOf("1"), "b" to listOf("2")))
            expect(qs.stringify(limited, sep = ";", eq = ":")).toBe("a:1;b:2")
        }

        it("handles percent encoding, plus decoding, and malformed % sequences gracefully") {
            val qs = KNode.querystring
            val expectedEscaped = if (ConformancePlatformSupport.isNodeJs) {
                "hello%20world!%26%3D%C3%A9"
            } else {
                "hello%20world%21%26%3D%C3%A9"
            }
            expect(qs.escape("hello world!&=é")).toBe(expectedEscaped)
            expect(qs.parse("q=hello+world%21")).toEqual(mapOf("q" to listOf("hello world!")))
            expect(qs.unescape("hello+world%21%26%3D%C3%A9")).toBe(
                if (ConformancePlatformSupport.isNodeJs) "hello+world!&=é" else "hello world!&=é"
            )
            expect(qs.unescape("100%25+safe+%ZZ")).toBe(
                if (ConformancePlatformSupport.isNodeJs) "100%+safe+%ZZ" else "100% safe %ZZ"
            )
        }
    }
}
