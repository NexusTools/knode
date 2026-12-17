package com.nexustools.knode.modules.util

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeUtilInspectOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeProcess

private open class UtilBaseSample
private class UtilSubSample : UtilBaseSample()

@JestSuite("UtilDeepCoverage")
val utilDeepCoverageSuite = jestSuite("UtilDeepCoverage") {
    describe("TextDecoder, TextEncoder, UtilInspector, UtilDeepStrictEqual, UtilTypes, DefaultUtilModule") {
        it("exercises TextDecoder streaming, BOM handling, and fatal error branches") {
            expect { TextDecoder("invalid-charset") }.toThrow(KNodeException::class)

            // UTF-8 streaming 2-byte, 3-byte (with BOM), 4-byte emoji, and truncated non-fatal/fatal
            val utf8Stream = TextDecoder("utf-8", fatal = false, ignoreBOM = false)
            expect(utf8Stream.decode(KNodeBuffer.from(listOf(0xEF, 0xBB)), stream = true)).toBe("")
            expect(utf8Stream.decode(KNodeBuffer.from(listOf(0xBF, 0xC3)), stream = true)).toBe("")
            expect(utf8Stream.decode(KNodeBuffer.from(listOf(0xA9, 0xF0, 0x9F)), stream = true)).toBe("é")
            expect(utf8Stream.decode(KNodeBuffer.from(listOf(0x9A, 0x80)), stream = false)).toBe("🚀")

            val keepBom = TextDecoder("utf8", fatal = false, ignoreBOM = true)
            expect(keepBom.decode(KNodeBuffer.from(listOf(0xEF, 0xBB, 0xBF, 0x41)))).toBe("\uFEFFA")

            // Invalid UTF-8 sequences in non-fatal vs fatal modes
            val nonFatal = TextDecoder("utf-8", fatal = false)
            expect(nonFatal.decode(KNodeBuffer.from(listOf(0xE0, 0x80, 0x41)))).toBe("\uFFFD\uFFFDA")
            expect(nonFatal.decode(KNodeBuffer.from(listOf(0xED, 0xA0, 0x41)))).toBe("\uFFFD\uFFFDA")
            expect(nonFatal.decode(KNodeBuffer.from(listOf(0xF0, 0x80, 0x41)))).toBe("\uFFFD\uFFFDA")
            expect(nonFatal.decode(KNodeBuffer.from(listOf(0xF4, 0x90, 0x41)))).toBe("\uFFFD\uFFFDA")
            expect(nonFatal.decode(KNodeBuffer.from(listOf(0xC2)))).toBe("\uFFFD")

            val fatalUtf8 = TextDecoder("utf-8", fatal = true)
            expect { fatalUtf8.decode(KNodeBuffer.from(listOf(0xFF))) }.toThrow(KNodeException::class)
            expect { fatalUtf8.decode(KNodeBuffer.from(listOf(0xC2, 0x20))) }.toThrow(KNodeException::class)
            expect { fatalUtf8.decode(KNodeBuffer.from(listOf(0xE2, 0x82, 0x20))) }.toThrow(KNodeException::class)
            expect { fatalUtf8.decode(KNodeBuffer.from(listOf(0xF0, 0x9F, 0x20))) }.toThrow(KNodeException::class)
            expect { fatalUtf8.decode(KNodeBuffer.from(listOf(0xF0, 0x9F, 0x9A, 0x20))) }.toThrow(KNodeException::class)
            fatalUtf8.decode(KNodeBuffer.from(listOf(0xE2)), stream = true)
            expect { fatalUtf8.decode(KNodeBuffer.from(listOf(0x20)), stream = true) }.toThrow(KNodeException::class)
            val fatalEof = TextDecoder("utf-8", fatal = true)
            fatalEof.decode(KNodeBuffer.from(listOf(0xE2)), stream = true)
            expect { fatalEof.decode(KNodeBuffer.EMPTY, stream = false) }.toThrow(KNodeException::class)

            // UTF-16LE / UTF-16BE / Windows-1252 / ASCII
            val u16le = TextDecoder("utf-16le", fatal = false)
            expect(u16le.decode(KNodeBuffer.from(listOf(0xFF, 0xFE, 0x41)), stream = true)).toBe("")
            expect(u16le.decode(KNodeBuffer.from(listOf(0x00, 0x42)), stream = true)).toBe("A")
            expect(u16le.decode(KNodeBuffer.from(listOf(0x00)), stream = false)).toBe("B")
            expect(u16le.decode(KNodeBuffer.from(listOf(0x41)), stream = false)).toBe("\uFFFD")
            val u16be = TextDecoder("utf-16be", fatal = true)
            expect(u16be.decode(KNodeBuffer.from(listOf(0x00, 0x41)))).toBe("A")
            expect { u16be.decode(KNodeBuffer.from(listOf(0x00))) }.toThrow(KNodeException::class)
            u16be.decode(KNodeBuffer.from(listOf(0x00)), stream = true)
            expect { u16be.decode(KNodeBuffer.EMPTY, stream = false) }.toThrow(KNodeException::class)

            val cp1252 = TextDecoder("cp1252")
            expect(cp1252.decode(KNodeBuffer.from(listOf(0x80, 0x99, 0xA9)))).toBe("€™©")
            val ascii = TextDecoder("us-ascii", fatal = true)
            expect(ascii.decode(KNodeBuffer.from("hi"))).toBe("hi")
            expect { ascii.decode(KNodeBuffer.from(listOf(0x80))) }.toThrow(KNodeException::class)

            // Extra TextDecoder branches: codec aliases, 3-byte & 4-byte pending splits, UTF-16BE BOM, ignoreBOM=true
            expect(TextDecoder("unicode-1-1-utf-8").encoding).toBe("utf-8")
            expect(TextDecoder("ucs2").encoding).toBe("utf-16le")
            expect(TextDecoder("iso8859-1").encoding).toBe("windows-1252")
            expect(TextDecoder("ascii").encoding).toBe("ascii")
            val bom16be = TextDecoder("utf-16be", ignoreBOM = false)
            expect(bom16be.decode(KNodeBuffer.from(listOf(0xFE, 0xFF, 0x00, 0x41)))).toBe("A")
            val keepBom16be = TextDecoder("utf-16be", ignoreBOM = true)
            expect(keepBom16be.decode(KNodeBuffer.from(listOf(0xFE, 0xFF, 0x00, 0x41)))).toBe("\uFEFFA")
            val u8Three = TextDecoder("utf-8", fatal = true)
            expect(u8Three.decode(KNodeBuffer.from(listOf(0xE2)), stream = true)).toBe("")
            expect { u8Three.decode(KNodeBuffer.from(listOf(0x20)), stream = true) }.toThrow(KNodeException::class)
            val u8Four = TextDecoder("utf-8", fatal = false)
            expect(u8Four.decode(KNodeBuffer.from(listOf(0xF0, 0x9F)), stream = true)).toBe("")
            expect(u8Four.decode(KNodeBuffer.from(listOf(0x9A)), stream = true)).toBe("")
            expect(u8Four.decode(KNodeBuffer.from(listOf(0x80)), stream = false)).toBe("🚀")

            // TextEncoder encode + encodeInto
            val enc = TextEncoder()
            expect(enc.encoding).toBe("utf-8")
            expect(enc.encode("").length).toBe(0)
            expect(enc.encode("a\u00E9\u20AC🚀${0xD800.toChar()}").length).toBe(1 + 2 + 3 + 4 + 3)
            val dst = KNodeBuffer.alloc(5)
            val (readChars, writtenBytes) = enc.encodeInto("aé🚀", dst)
            expect(readChars).toBe(2)
            expect(writtenBytes).toBe(3)
            expect(enc.encodeInto("", dst)).toEqual(0 to 0)
            expect(enc.encodeInto("abc", KNodeBuffer.EMPTY)).toEqual(0 to 0)
        }

        it("exercises UtilInspector colors, containers, circular refs, and printf edge specifiers") {
            val colored = UtilInspector.inspect(
                mapOf(
                    "n" to null,
                    "u" to Unit,
                    "b" to true,
                    "l" to 7L,
                    "c" to 'x',
                    "r" to Regex("a+b"),
                    "buf" to KNodeBuffer.from(byteArrayOf(1, 2, 3, 4)),
                    "err" to KNodeException("bad", code = "E_BAD"),
                    "rawErr" to RuntimeException("raw"),
                    "bytes" to byteArrayOf(1, 2),
                    "shorts" to shortArrayOf(3),
                    "ints" to intArrayOf(4),
                    "longs" to longArrayOf(5L),
                    "floats" to floatArrayOf(1.5f),
                    "doubles" to doubleArrayOf(-0.0),
                    "bools" to booleanArrayOf(false),
                    "chars" to charArrayOf('z'),
                    "pair" to (1 to "two"),
                    "triple" to Triple(1, 2, 3),
                    "arr" to arrayOf("x", "y"),
                    "set" to setOf(10, 20)
                ),
                KNodeUtilInspectOptions(colors = true, maxArrayLength = 2, maxStringLength = 4, depth = 3)
            )
            expect(UtilInspector.stripVTControlCharacters(colored)).toContain("[E_BAD]")
            expect(UtilInspector.stripVTControlCharacters(colored)).toContain("... 2 more bytes")

            val cycList = mutableListOf<Any>()
            cycList.add(cycList)
            val cycMap = linkedMapOf<String, Any>()
            cycMap["self"] = cycMap
            expect(UtilInspector.inspect(cycList)).toContain("[Circular")
            expect(UtilInspector.inspect(cycMap)).toContain("[Circular")
            expect(UtilInspector.inspect("abcdef", KNodeUtilInspectOptions(maxStringLength = 3))).toContain("3 more characters")
            expect(UtilInspector.inspect(listOf(listOf(listOf("deep"))), KNodeUtilInspectOptions(depth = 1))).toContain("[Array]")

            val formatted = UtilInspector.format(
                "%% %s %d %i %f %j %o %O %c",
                "hi",
                " 42 ",
                7.9,
                2.5f,
                mapOf("buf" to KNodeBuffer.from(byteArrayOf(9)), "cyc" to cycList),
                listOf(1),
                mapOf("a" to 2),
                "css",
                "extra"
            )
            expect(formatted).toContain("% hi 42 7 2.5")
            expect(formatted).toContain("extra")
            expect(UtilInspector.format("%d %i %f %j", Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NaN))
                .toBe("NaN NaN -Infinity null")
            expect(UtilInspector.format("%d %i %f %s %z %", 10L, null, -0.0, Unit)).toBe("10 NaN -0.0 undefined %z %")
            expect(
                UtilInspector.inspect(
                    mapOf("z-key" to 1, 2 to setOf<Any>(), "p" to (1 to 2), "l" to listOf<Any>()),
                    KNodeUtilInspectOptions(compact = false, sorted = true, depth = 0)
                )
            ).toContain("z-key")
            expect(UtilInspector.formatArguments(KNodeUtilInspectOptions(), emptyArray())).toBe("")
            expect(UtilInspector.formatArguments(KNodeUtilInspectOptions(), arrayOf<Any?>(123, "abc"))).toBe("123 abc")
        }

        it("exercises UtilDeepStrictEqual, UtilTypes, and DefaultUtilModule helpers") {
            expect(UtilDeepStrictEqual.isDeepStrictEqual(Double.NaN, Double.NaN)).toBe(true)
            expect(UtilDeepStrictEqual.isDeepStrictEqual(0.0, -0.0)).toBe(false)
            expect(UtilDeepStrictEqual.isDeepEqual(0.0, -0.0)).toBe(true)
            expect(UtilDeepStrictEqual.isDeepEqual(Double.NaN, Double.NaN)).toBe(false)
            expect(UtilDeepStrictEqual.isDeepEqual(1, "1")).toBe(true)
            expect(UtilDeepStrictEqual.isDeepEqual(true, 1)).toBe(true)
            expect(UtilDeepStrictEqual.isDeepStrictEqual(Regex("a"), Regex("a"))).toBe(true)
            expect(UtilDeepStrictEqual.isDeepStrictEqual(KNodeBuffer.from("x"), KNodeBuffer.from("x"))).toBe(true)
            expect(UtilDeepStrictEqual.isDeepStrictEqual(byteArrayOf(1), byteArrayOf(1))).toBe(true)
            expect(UtilDeepStrictEqual.isDeepStrictEqual(shortArrayOf(1), shortArrayOf(1))).toBe(true)
            expect(UtilDeepStrictEqual.isDeepStrictEqual(intArrayOf(1), intArrayOf(1))).toBe(true)
            expect(UtilDeepStrictEqual.isDeepStrictEqual(longArrayOf(1), longArrayOf(1))).toBe(true)
            expect(UtilDeepStrictEqual.isDeepStrictEqual(booleanArrayOf(true), booleanArrayOf(true))).toBe(true)
            expect(UtilDeepStrictEqual.isDeepStrictEqual(charArrayOf('a'), charArrayOf('a'))).toBe(true)
            expect(UtilDeepStrictEqual.isDeepStrictEqual(floatArrayOf(Float.NaN), floatArrayOf(Float.NaN))).toBe(true)
            expect(UtilDeepStrictEqual.isDeepStrictEqual(doubleArrayOf(Double.NaN), doubleArrayOf(Double.NaN))).toBe(true)
            expect(UtilDeepStrictEqual.isDeepStrictEqual(KNodeException("m", code = "C1"), KNodeException("m", code = "C2"))).toBe(false)
            expect(UtilDeepStrictEqual.isDeepStrictEqual(Triple(1, 2, 3), Triple(1, 2, 3))).toBe(true)
            expect(UtilDeepStrictEqual.isDeepStrictEqual(arrayOf(1, 2), arrayOf(1, 2))).toBe(true)
            expect(UtilDeepStrictEqual.isDeepStrictEqual(setOf(1, 2), setOf(2, 1))).toBe(true)
            expect(UtilDeepStrictEqual.isDeepStrictEqual(setOf(1, 2), setOf(1, 3))).toBe(false)

            val c1 = mutableListOf<Any>()
            val c2 = mutableListOf<Any>()
            c1.add(c1)
            c2.add(c2)
            expect(UtilDeepStrictEqual.isDeepStrictEqual(c1, c2)).toBe(true)

            // Extra UtilDeepStrictEqual loose/strict mismatch & cross-type coercions
            expect(UtilDeepStrictEqual.isDeepEqual(1.toByte(), 1L)).toBe(true)
            expect(UtilDeepStrictEqual.isDeepEqual(false, "")).toBe(true)
            expect(UtilDeepStrictEqual.isDeepEqual(true, "1")).toBe(true)
            expect(UtilDeepStrictEqual.isDeepEqual(null, 1)).toBe(false)
            expect(UtilDeepStrictEqual.isDeepStrictEqual(Pair(1, 2), Pair(1, 3))).toBe(false)
            expect(UtilDeepStrictEqual.isDeepStrictEqual(arrayOf(1, 2), arrayOf(1))).toBe(false)
            expect(UtilDeepStrictEqual.isDeepStrictEqual(floatArrayOf(1f), floatArrayOf(2f))).toBe(false)
            expect(UtilDeepStrictEqual.isDeepStrictEqual(doubleArrayOf(1.0), doubleArrayOf(2.0))).toBe(false)
            expect(UtilDeepStrictEqual.isDeepStrictEqual(mapOf("a" to 1), mapOf("a" to 2))).toBe(false)
            expect(UtilDeepStrictEqual.isDeepStrictEqual(mapOf("a" to 1), mapOf("a" to 1, "b" to 2))).toBe(false)
            val m1 = linkedMapOf<String, Any>()
            val m2 = linkedMapOf<String, Any>()
            m1["self"] = m1
            m2["self"] = m2
            expect(UtilDeepStrictEqual.isDeepStrictEqual(m1, m2)).toBe(true)

            expect(UtilTypes.isBuffer(KNodeBuffer.EMPTY)).toBe(true)
            expect(UtilTypes.isUint8Array(byteArrayOf(1))).toBe(true)
            expect(UtilTypes.isTypedArray(intArrayOf(1))).toBe(true)
            expect(UtilTypes.isAnyArrayBuffer(byteArrayOf(1))).toBe(true)
            expect(UtilTypes.isPromise(KNodePromise.resolve(1))).toBe(true)
            expect(UtilTypes.isRegExp(Regex("a"))).toBe(true)
            expect(UtilTypes.isMap(emptyMap<String, String>())).toBe(true)
            expect(UtilTypes.isSet(emptySet<String>())).toBe(true)
            expect(UtilTypes.isList(emptyList<String>())).toBe(true)
            expect(UtilTypes.isNativeError(IllegalStateException("x"))).toBe(true)
            expect(UtilTypes.isBoxedPrimitive(42)).toBe(true)
            expect(UtilTypes.isBooleanObject(true)).toBe(true)
            expect(UtilTypes.isNumberObject(42)).toBe(true)
            expect(UtilTypes.isStringObject("hi")).toBe(true)

            DefaultUtilModule.inherits(UtilSubSample::class, UtilBaseSample::class)
            expect(DefaultUtilModule.getSuperClass(UtilSubSample::class) == UtilBaseSample::class).toBe(true)
            expect(DefaultUtilModule.getSuperClass(UtilBaseSample::class)).toBeNull()
            expect(DefaultUtilModule.getSystemErrorMap().isNotEmpty()).toBe(true)
            expect(DefaultUtilModule.getSystemErrorName(-2)).toBe("ENOENT")

            val p0 = DefaultUtilModule.promisify<String> { cb -> cb(null, "zero") }
            val p1 = DefaultUtilModule.promisify<Int, Int> { a, cb -> cb(null, a + 1) }
            val p2 = DefaultUtilModule.promisify<Int, Int, Int> { a, b, cb -> cb(null, a + b) }
            expect(p0().await()).toBe("zero")
            expect(p1(4).await()).toBe(5)
            expect(p2(3, 4).await()).toBe(7)
            val pThrow = DefaultUtilModule.promisify<String> { throw IllegalStateException("boom") }
            expect.suspending { pThrow().await() }.rejects.toThrow()

            var cbVal = -1
            var cbErr: Throwable? = null
            val cbLoop = com.nexustools.knode.loop.KNodeEventLoop()
            cbLoop.withCurrent {
                DefaultUtilModule.callbackify<Int> { KNodePromise.resolve(9, cbLoop) }.invoke { e, v ->
                    cbErr = e
                    cbVal = v ?: -1
                }
            }
            cbLoop.run()
            expect(cbErr).toBeNull()
            expect(cbVal).toBe(9)

            var warnings = 0
            val wDisp = KNodeProcess.subscribe("warning", com.nexustools.knode.events.KNodeEventListener { warnings++ })
            try {
                val deprecatedSource: () -> Int = { 123 }
                val depFn = DefaultUtilModule.deprecate<Int>(deprecatedSource, "deprecated fn", "DEP0001")
                expect(depFn()).toBe(123)
                expect(depFn()).toBe(123)
                expect(warnings).toBe(1)
            } finally {
                wDisp.dispose()
            }

            val parsedArgs = DefaultUtilModule.parseArgs(
                UtilParseArgsConfig(
                    args = listOf("-ab", "val1", "--flag", "--no-flag", "--name=alice", "--", "pos1"),
                    options = mapOf(
                        "alpha" to UtilParseArgsOption(type = "boolean", short = "a"),
                        "beta" to UtilParseArgsOption(type = "string", short = "b"),
                        "flag" to UtilParseArgsOption(type = "boolean"),
                        "name" to UtilParseArgsOption(type = "string", multiple = true),
                        "defOpt" to UtilParseArgsOption(type = "string", default = "fallback")
                    ),
                    strict = true,
                    allowPositionals = true,
                    allowNegative = true,
                    tokens = true
                )
            )
            expect(parsedArgs.values["alpha"]).toBe(true)
            expect(parsedArgs.values["beta"]).toBe("val1")
            expect(parsedArgs.values["flag"]).toBe(false)
            expect(parsedArgs.values["name"]).toEqual(listOf("alice"))
            expect(parsedArgs.values["defOpt"]).toBe("fallback")
            expect(parsedArgs.positionals).toEqual(listOf("pos1"))
            expect(parsedArgs.tokens?.isNotEmpty()).toBe(true)

            expect {
                DefaultUtilModule.parseArgs(
                    UtilParseArgsConfig(args = listOf("--unknown"), strict = true)
                )
            }.toThrow(KNodeException::class)
            expect {
                DefaultUtilModule.parseArgs(
                    UtilParseArgsConfig(
                        args = listOf("--b=val"),
                        options = mapOf("b" to UtilParseArgsOption(type = "boolean")),
                        strict = true
                    )
                )
            }.toThrow(KNodeException::class)
        }
    }
}
