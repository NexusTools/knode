package com.nexustools.knode.modules.punycode

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodeModuleId

@JestSuite("PunycodeEdge")
val punycodeEdgeSuite = jestSuite("PunycodeEdge") {
    describe("DefaultPunycodeModule, PunycodeUcs2, and KNodePunycodeProvider") {
        it("validates version, error handling on malformed inputs, and domain conversion edge paths") {
            expect(KNodePunycodeModuleProvider.moduleId).toBe(KNodeModuleId.PUNYCODE)
            expect(KNodePunycodeModuleProvider.create()).toBe(KNodePunycode)
            expect(DefaultPunycodeModule.version).toBe("2.3.1")

            // Invalid punycode inputs
            expect { DefaultPunycodeModule.decode("ä-foo") }.toThrow(KNodeException::class) // non-ASCII before '-'
            expect { DefaultPunycodeModule.decode("a-!") }.toThrow(KNodeException::class) // invalid digit '!'
            expect(DefaultPunycodeModule.decode("mnchen-3ya")).toBe("münchen")
            expect { DefaultPunycodeModule.decode("b") }.toThrow(KNodeException::class) // truncated input
            expect { DefaultPunycodeModule.decode("99999999999999") }.toThrow(KNodeException::class) // overflow

            // Trailing & non-ASCII domain separators + mixed email domain conversion
            expect(DefaultPunycodeModule.toASCII("münchen。example．org｡com")).toBe("xn--mnchen-3ya.example.org.com")
            expect(DefaultPunycodeModule.toUnicode("xn--mnchen-3ya.example.org")).toBe("münchen.example.org")
            expect(DefaultPunycodeModule.toASCII("user@münchen.example")).toBe("user@xn--mnchen-3ya.example")
            expect(DefaultPunycodeModule.toUnicode("user@xn--mnchen-3ya.example")).toBe("user@münchen.example")
            expect(DefaultPunycodeModule.toUnicode("plain.example")).toBe("plain.example")

            // UCS2 surrogate pair & lone surrogate encode/decode
            val points = PunycodeUcs2.decode("a🚀\uD800b")
            expect(points.size).toBe(4)
            expect(PunycodeUcs2.encode(points)).toContain("🚀")
        }
    }
}
