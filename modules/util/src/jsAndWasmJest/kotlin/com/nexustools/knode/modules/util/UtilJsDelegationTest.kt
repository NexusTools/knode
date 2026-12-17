package com.nexustools.knode.modules.util

import com.nexustools.knode.api.KNodeTextDecoder
import com.nexustools.knode.api.KNodeTextEncoder
import com.nexustools.knode.api.KNodeUtilModule
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeUtilInspectOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class FakeUtilModule : KNodeUtilModule {
    override fun format(format: String, vararg args: Any?): String = "fake-fmt:$format:${args.size}"
    override fun inspect(value: Any?, options: KNodeUtilInspectOptions): String = "fake-inspect:$value"
    override fun isDeepStrictEqual(val1: Any?, val2: Any?): Boolean = false
    override fun getSystemErrorName(err: Int): String = "FAKE_ERR_$err"
    override fun getSystemErrorMap(): Map<Int, Pair<String, String>> = mapOf(-1 to ("EFAKE" to "fake"))
    override fun createTextDecoder(label: String, fatal: Boolean, ignoreBOM: Boolean): KNodeTextDecoder = TextDecoder(label, fatal, ignoreBOM)
    override fun createTextEncoder(): KNodeTextEncoder = TextEncoder()
    override fun stripVTControlCharacters(str: String): String = "fake-strip:$str"
}

@JestSuite("UtilJsDelegation")
val utilJsDelegationSuite = jestSuite("UtilJsDelegation") {
    afterEach { KNodeModuleRegistry.clear() }

    describe("UtilJsDelegation") {
        it("fallsBackWhenUnregisteredOrSelfAndDelegatesWhenRegistered") {
            expect(KNodeUtil.types).toBe(UtilTypes)
            expect(KNodeUtil.format("hi %s", "js")).toBe("hi js")
            expect(KNodeUtil.formatWithOptions(KNodeUtilInspectOptions(), "x=%d", 2)).toBe("x=2")
            expect(KNodeUtil.formatArguments(KNodeUtilInspectOptions(), "a", 1)).toBe("a 1")
            KNodeUtil.promisify<Int> { cb -> cb(null, 1) }()
            KNodeUtil.promisify<Int, Int> { a, cb -> cb(null, a) }(1)
            KNodeUtil.promisify<Int, Int, Int> { a, b, cb -> cb(null, a + b) }(1, 2)
            KNodeUtil.callbackify { KNodePromise.resolve(1) } { _, _ -> }
            KNodeUtil.callbackify<Int, Int> { a -> KNodePromise.resolve(a) }(1) { _, _ -> }
            KNodeUtil.callbackify<Int, Int, Int> { a, b -> KNodePromise.resolve(a + b) }(1, 2) { _, _ -> }
            KNodeUtil.deprecate({ 1 }, "dep1")()
            KNodeUtil.deprecate({ a: Int -> a }, "dep2")(2)
            KNodeUtil.inherits(String::class, CharSequence::class)
            expect(KNodeUtil.getSuperClass(String::class)).toBe(CharSequence::class)
            expect(KNodeUtil.parseArgs(UtilParseArgsConfig(args = listOf("x"))).positionals).toEqual(listOf("x"))

            KNodeModuleRegistry.registerProvider(KNodeUtilModuleProvider)
            expect(KNodeUtil.isDeepStrictEqual(1, 1)).toBe(true)

            KNodeModuleRegistry.registerInstance(KNodeModuleId.UTIL, FakeUtilModule())
            expect(KNodeUtil.format("a", 1)).toBe("fake-fmt:a:1")
            expect(KNodeUtil.inspect(42)).toBe("fake-inspect:42")
            expect(KNodeUtil.isDeepStrictEqual(1, 1)).toBe(false)
            expect(KNodeUtil.getSystemErrorName(-5)).toBe("FAKE_ERR_-5")
            expect(KNodeUtil.getSystemErrorMap().keys).toEqual(setOf(-1))
            expect(KNodeUtil.createTextDecoder().encoding).toBe("utf-8")
            expect(KNodeUtil.createTextEncoder().encoding).toBe("utf-8")
            expect(KNodeUtil.stripVTControlCharacters("s")).toBe("fake-strip:s")
        }
    }
}
