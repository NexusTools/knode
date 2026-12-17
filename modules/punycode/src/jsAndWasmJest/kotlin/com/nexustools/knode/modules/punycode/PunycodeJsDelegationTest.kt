package com.nexustools.knode.modules.punycode

import com.nexustools.knode.api.KNodePunycodeModule
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class FakePunycodeModule : KNodePunycodeModule {
    override val version: String = "9.9.9"
    override fun decode(input: String): String = "dec:$input"
    override fun encode(input: String): String = "enc:$input"
    override fun toASCII(domain: String): String = "ascii:$domain"
    override fun toUnicode(domain: String): String = "unicode:$domain"
}

@JestSuite("PunycodeJsDelegation")
val punycodeJsDelegationSuite = jestSuite("PunycodeJsDelegation") {
    afterEach { KNodeModuleRegistry.clear() }

    describe("PunycodeJsDelegation") {
        it("fallsBackWhenUnregisteredOrSelfAndDelegatesWhenRegistered") {
            expect(KNodePunycode.version).toBe("2.3.1")
            expect(KNodePunycode.ucs2.decode("a").size).toBe(1)

            KNodeModuleRegistry.registerProvider(KNodePunycodeModuleProvider)
            expect(KNodePunycode.encode("mañana")).toBe("maana-pta")

            KNodeModuleRegistry.registerInstance(KNodeModuleId.PUNYCODE, FakePunycodeModule())
            expect(KNodePunycode.version).toBe("9.9.9")
            expect(KNodePunycode.decode("x")).toBe("dec:x")
            expect(KNodePunycode.encode("x")).toBe("enc:x")
            expect(KNodePunycode.toASCII("d")).toBe("ascii:d")
            expect(KNodePunycode.toUnicode("d")).toBe("unicode:d")
        }
    }
}
