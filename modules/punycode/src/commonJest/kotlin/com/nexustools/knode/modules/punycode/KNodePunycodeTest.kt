package com.nexustools.knode.modules.punycode

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("KNodePunycode")
val knodePunycodeSuite = jestSuite("KNodePunycode") {
    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("KNodePunycode") {
        it("rfc3492EncodeDecodeAndDomainsMatchSpec") {
            expect(KNodePunycode.version).toBe("2.3.1")
            expect(KNodePunycode.encode("mañana")).toBe("maana-pta")
            expect(KNodePunycode.decode("maana-pta")).toBe("mañana")

            expect(KNodePunycode.encode("☃-⌘")).toBe("--dqo34k")
            expect(KNodePunycode.decode("--dqo34k")).toBe("☃-⌘")

            expect(KNodePunycode.encode("bücher")).toBe("bcher-kva")
            expect(KNodePunycode.decode("bcher-kva")).toBe("bücher")

            // RFC 3492 pure non-ASCII and mixed cases + uppercase decode
            expect(KNodePunycode.encode("他们为什么不说中文")).toBe("ihqwcrb4cv8a8dqg056pqjye")
            expect(KNodePunycode.decode("IHQWCRB4CV8A8DQG056PQJYE")).toBe("他们为什么不说中文")
            expect(KNodePunycode.encode("plain")).toBe("plain-")
            expect(KNodePunycode.decode("plain-")).toBe("plain")

            expect(KNodePunycode.toASCII("mañana.com")).toBe("xn--maana-pta.com")
            expect(KNodePunycode.toUnicode("xn--maana-pta.com")).toBe("mañana.com")
            expect(KNodePunycode.toASCII("☃-⌘.example.org")).toBe("xn----dqo34k.example.org")
            expect(KNodePunycode.toUnicode("XN----DQO34K.example.org")).toBe("☃-⌘.example.org")
            expect(KNodePunycode.toASCII("user@mañana.com")).toBe("user@xn--maana-pta.com")
            // Ideographic separators mapped to '.'
            expect(KNodePunycode.toASCII("mañana\u3002com")).toBe("xn--maana-pta.com")
            expect(KNodePunycode.toASCII("example.com")).toBe("example.com")
            expect(KNodePunycode.toUnicode("example.com")).toBe("example.com")
        }

        it("ucs2AndErrorBranchesWorkCleanly") {
            val decoded = KNodePunycode.ucs2.decode("a\uD83D\uDE00b")
            expect(decoded).toEqual(intArrayOf(0x61, 0x1F600, 0x62))
            expect(KNodePunycode.ucs2.encode(decoded)).toBe("a\uD83D\uDE00b")
            expect(KNodePunycode.ucs2.encode(decoded.toList())).toBe("a\uD83D\uDE00b")

            // Unpaired high surrogate preserved in ucs2.decode
            val unpaired = KNodePunycode.ucs2.decode(charArrayOf(0xD83D.toChar(), 'x').concatToString())
            expect(unpaired).toEqual(intArrayOf(0xD83D, 0x78))

            expect {
                KNodePunycode.ucs2.encode(intArrayOf(-1))
            }.toThrow(KNodeException::class)
            expect {
                KNodePunycode.ucs2.encode(intArrayOf(0x110000))
            }.toThrow(KNodeException::class)
            expect {
                KNodePunycode.decode("é-abc") // non-ASCII before delimiter
            }.toThrow(KNodeException::class)
            expect {
                KNodePunycode.decode("abc-!") // invalid digit
            }.toThrow(KNodeException::class)
            expect {
                KNodePunycode.decode("abc-z") // unexpected end of string (z >= threshold, needs continuation)
            }.toThrow(KNodeException::class)
            expect {
                KNodePunycode.decode("999999999") // weight overflow (digit 35 >= TMAX)
            }.toThrow(KNodeException::class)

            KNodeModuleRegistry.registerProvider(KNodePunycodeModuleProvider)
            expect(KNode.punycode).toBe(KNodePunycode)
            expect(KNode.require(KNodeModuleId.PUNYCODE.specifier)).toBe(KNodePunycode)
        }
    }
}
