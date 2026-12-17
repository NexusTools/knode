package com.nexustools.knode.modules.querystring

import com.nexustools.knode.api.KNodeQuerystringModule
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeQuerystringOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class FakeQuerystringModule : KNodeQuerystringModule {
    override fun parse(str: String, sep: String, eq: String, options: KNodeQuerystringOptions): Map<String, List<String>> =
        mapOf("parsed" to listOf(str, sep, eq))
    override fun stringify(obj: Map<String, List<String>>, sep: String, eq: String): String =
        "fake-str:$sep:$eq:${obj.keys.joinToString(",")}"
    override fun escape(str: String): String = "esc:$str"
    override fun unescape(str: String): String = "unesc:$str"
}

@JestSuite("QuerystringJsDelegation")
val querystringJsDelegationSuite = jestSuite("QuerystringJsDelegation") {
    afterEach { KNodeModuleRegistry.clear() }

    describe("QuerystringJsDelegation") {
        it("fallsBackWhenUnregisteredOrSelfAndDelegatesWhenRegistered") {
            expect(KNodeQuerystring.escape("a b")).toBe("a%20b")
            expect(KNodeQuerystring.stringify(mapOf("k" to listOf("v")), encodeURIComponent = { it.uppercase() })).toBe("K=V")

            KNodeModuleRegistry.registerProvider(KNodeQuerystringModuleProvider)
            expect(KNodeQuerystring.unescape("a%20b")).toBe("a b")

            KNodeModuleRegistry.registerInstance(KNodeModuleId.QUERYSTRING, FakeQuerystringModule())
            expect(KNodeQuerystring.parse("a=1", "&", "=")).toEqual(mapOf("parsed" to listOf("a=1", "&", "=")))
            expect(KNodeQuerystring.stringify(mapOf("x" to listOf("1")))).toBe("fake-str:&:=:x")
            expect(KNodeQuerystring.escape("z")).toBe("esc:z")
            expect(KNodeQuerystring.unescape("z")).toBe("unesc:z")
        }
    }
}
