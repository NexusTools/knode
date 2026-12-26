package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.modules.util.KNodeUtil
import com.nexustools.knode.modules.util.UtilParseArgsConfig
import com.nexustools.knode.modules.util.UtilParseArgsOption
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess

@JestSuite("UtilConformance")
val utilConformanceSpec = jestSuite("UtilConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:util edge cases mirrored from test-util-*.js") {
        it("validates format specifiers, circular inspect, stripVTControlCharacters, and isDeepStrictEqual") {
            val util = KNode.util
            expect(KNode.require(KNodeModuleId.UTIL.specifier)).toBe(util)

            expect(util.format("hello %s %d %j", "knode", 20, mapOf("ok" to true)))
                .toBe("hello knode 20 {\"ok\":true}")
            expect(util.format("100%% %s:%s", "a")).toBe("100% a:%s")
            expect(util.stripVTControlCharacters("\u001B[31mred\u001B[39m text")).toBe("red text")

            val cycA = linkedMapOf<String, Any?>()
            cycA["self"] = cycA
            val cycB = linkedMapOf<String, Any?>()
            cycB["self"] = cycB
            expect(util.inspect(cycA)).toContain("Circular")
            expect(util.isDeepStrictEqual(cycA, cycB)).toBe(true)

            expect(util.isDeepStrictEqual(Double.NaN, Double.NaN)).toBe(true)
            expect(util.isDeepStrictEqual(0.0, -0.0)).toBe(false)
            expect(util.isDeepStrictEqual(1, 1L)).toBe(false)
        }

        it("validates TextEncoder, streaming fatal TextDecoder, parseArgs, promisify, and system errors") {
            val util = KNode.util
            val enc = util.createTextEncoder()
            val encoded = enc.encode("Hi 🚀")
            expect(encoded.length).toBe(7)
            val dest = KNodeBuffer.alloc(4)
            val (read, written) = enc.encodeInto("Hi🚀", dest)
            expect(read).toBe(2)
            expect(written).toBe(2)

            val dec = util.createTextDecoder("utf-8", fatal = true, ignoreBOM = false)
            expect(dec.decode(KNodeBuffer.from(listOf(0xEF, 0xBB, 0xBF, 0xF0, 0x9F)), stream = true)).toBe("")
            expect(dec.decode(KNodeBuffer.from(listOf(0x9A, 0x80)), stream = false)).toBe("🚀")
            expect {
                util.createTextDecoder("utf-8", fatal = true).decode(KNodeBuffer.from(listOf(0xFF)))
            }.toThrow(KNodeException::class)

            val parsed = KNodeUtil.parseArgs(
                UtilParseArgsConfig(
                    args = listOf("-v", "--name=knode", "--no-color", "pos.js"),
                    options = mapOf(
                        "verbose" to UtilParseArgsOption(type = "boolean", short = "v"),
                        "name" to UtilParseArgsOption(type = "string"),
                        "color" to UtilParseArgsOption(type = "boolean")
                    ),
                    strict = true,
                    allowPositionals = true,
                    allowNegative = true,
                    tokens = true
                )
            )
            expect(parsed.values["verbose"]).toBe(true)
            expect(parsed.values["name"]).toBe("knode")
            expect(parsed.values["color"]).toBe(false)
            expect(parsed.positionals).toEqual(listOf("pos.js"))

            val doubled = ConformanceLoopHelper.awaitPromise {
                val promisified = KNodeUtil.promisify<Int, Int> { x, cb -> cb(null, x * 2) }
                promisified(21)
            }
            expect(doubled).toBe(42)

            val enoentErrno = if (ConformancePlatformSupport.isNodeJs && KNodeProcess.platform == "win32") -4058 else -2
            expect(util.getSystemErrorName(enoentErrno)).toBe("ENOENT")
            expect(util.getSystemErrorMap().containsKey(enoentErrno)).toBe(true)
        }
    }
}
