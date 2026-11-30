package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("PunycodeConformance")
val punycodeConformanceSpec = jestSuite("PunycodeConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:punycode RFC 3492 and IDNA conformance") {
        it("encodes and decodes ASCII, Latin, CJK, and emoji strings accurately") {
            val punycode = KNode.punycode
            expect(KNode.require(KNodeModuleId.PUNYCODE.specifier)).toBe(punycode)
            expect(punycode.version.isNotEmpty()).toBe(true)

            expect(punycode.encode("mañana")).toBe("maana-pta")
            expect(punycode.decode("maana-pta")).toBe("mañana")

            expect(punycode.encode("☃-⌘")).toBe("--dqo34k")
            expect(punycode.decode("--dqo34k")).toBe("☃-⌘")

            expect(punycode.encode("bücher")).toBe("bcher-kva")
            expect(punycode.decode("bcher-kva")).toBe("bücher")

            expect(punycode.encode("plain")).toBe("plain-")
            expect(punycode.decode("plain-")).toBe("plain")
        }

        it("converts internationalized domain names and email local-parts via toASCII and toUnicode") {
            val punycode = KNode.punycode

            expect(punycode.toASCII("mañana.com")).toBe("xn--maana-pta.com")
            expect(punycode.toUnicode("xn--maana-pta.com")).toBe("mañana.com")

            expect(punycode.toASCII("bücher.example")).toBe("xn--bcher-kva.example")
            expect(punycode.toUnicode("XN--BCHER-KVA.example")).toBe("bücher.example")

            expect(punycode.toASCII("user@bücher.example")).toBe("user@xn--bcher-kva.example")
            expect(punycode.toUnicode("user@xn--bcher-kva.example")).toBe("user@bücher.example")

            expect(punycode.toASCII("example.org")).toBe("example.org")
            expect(punycode.toUnicode("example.org")).toBe("example.org")
        }

        it("rejects malformed Punycode inputs cleanly") {
            val punycode = KNode.punycode
            expect { punycode.decode("abc-!") }.toThrow(KNodeException::class)
        }
    }
}
