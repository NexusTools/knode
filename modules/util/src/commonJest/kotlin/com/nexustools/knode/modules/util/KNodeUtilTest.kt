package com.nexustools.knode.modules.util

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeUtilInspectOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess

private open class BaseShape
private class DerivedShape : BaseShape()

@JestSuite("KNodeUtil")
val knodeUtilSuite = jestSuite("KNodeUtil") {
    afterEach {
        KNodeModuleRegistry.clear()
        KNodeProcess.removeAllListeners("warning")
    }

    describe("KNodeUtil") {
        it("formatInspectAndDeepStrictEqualCoverEdgeCases") {
            // Format specifiers: %s, %d, %i, %f, %j, %o, %O, %c, %%, extra args
            expect(
                KNodeUtil.format(
                    "hello %s %d %i %f %j %o %O %c100%%",
                    "world",
                    42,
                    7.9,
                    3.5,
                    mapOf("a" to 1),
                    "x",
                    listOf(1),
                    "color:red",
                    "extra"
                )
            ).toBe("hello world 42 7 3.5 {\"a\":1} 'x' [ 1 ] 100% extra")
            expect(KNodeUtil.format("foo:%s")).toBe("foo:%s")
            expect(
                KNodeUtil.format("%d %d %d %i %f %d", true, false, "", "nope", "nope", Double.POSITIVE_INFINITY)
            ).toBe("1 0 0 NaN NaN Infinity")
            expect(KNodeUtil.stripVTControlCharacters("\u001B[31mplain\u001B[39m text")).toBe("plain text")
            expect(KNodeUtil.stripVTControlCharacters("")).toBe("")

            // formatWithOptions & formatArguments
            val customFmt = KNodeUtil.formatWithOptions(KNodeUtilInspectOptions(colors = false, compact = true), "%O", mapOf("k" to 1))
            expect(customFmt).toBe("{ k: 1 }")
            expect(
                KNodeUtil.formatArguments(KNodeUtilInspectOptions(colors = false, compact = true), 1, mapOf("a" to 2))
            ).toBe("1 { a: 2 }")
            expect(KNodeUtil.formatArguments(KNodeUtilInspectOptions())).toBe("")

            // Inspect options: colors, depth, sorted, compact, maxArrayLength, maxStringLength, Maps/Sets/Buffers/Errors/TypedArrays
            val colored = KNodeUtil.inspect(
                mapOf("b" to 2, "a" to "hello world", "buf" to KNodeBuffer.from(byteArrayOf(1, 2, 3, 4))),
                KNodeUtilInspectOptions(colors = true, sorted = true, compact = false, maxArrayLength = 2, maxStringLength = 5)
            )
            expect(colored).toContain("\u001B[")
            expect(colored).toContain("... 2 more bytes")
            expect(colored).toContain("... 6 more characters")
            expect(colored.indexOf("a:") < colored.indexOf("b:")).toBe(true)

            val depthLimited = KNodeUtil.inspect(
                mapOf("nested" to listOf(setOf(1, 2)), "pair" to (1 to 2), "triple" to Triple(1, 2, 3)),
                KNodeUtilInspectOptions(depth = 0, colors = false, sorted = true)
            )
            expect(depthLimited).toContain("[Array]")
            expect(depthLimited).toContain("[Object]")

            val setInspect = KNodeUtil.inspect(linkedSetOf("z", "a", "m"), KNodeUtilInspectOptions(sorted = true, maxArrayLength = 2, colors = false))
            expect(setInspect).toBe("Set(3) { 'a', 'm', ... 1 more item }")
            expect(KNodeUtil.inspect(emptySet<String>(), KNodeUtilInspectOptions(colors = false))).toBe("Set(0) {}")
            expect(KNodeUtil.inspect(emptyMap<String, Any>(), KNodeUtilInspectOptions(colors = false))).toBe("{}")
            expect(KNodeUtil.inspect(emptyList<Any>(), KNodeUtilInspectOptions(colors = false))).toBe("[]")
            expect(KNodeUtil.inspect(KNodeException("boom", code = "ERR_BOOM"))).toContain("ERR_BOOM")
            expect(
                KNodeUtil.inspect(intArrayOf(1, 2, 3), KNodeUtilInspectOptions(maxArrayLength = 2, colors = false))
            ).toContain("... 1 more item")
            expect(KNodeUtil.inspect(byteArrayOf())).toContain("ByteArray(0)")
            expect(KNodeUtil.inspect("a\nb\tc", KNodeUtilInspectOptions(colors = false))).toBe("'a\\nb\\tc'")
            expect(KNodeUtil.inspect(Regex("abc"), KNodeUtilInspectOptions(colors = false))).toBe("/abc/")
            expect(KNodeUtil.inspect(42L, KNodeUtilInspectOptions(colors = false))).toBe("42n")
            expect(KNodeUtil.inspect(Unit, KNodeUtilInspectOptions(colors = false))).toBe("undefined")

            // Circular references in inspect and %j
            val cyclic = linkedMapOf<String, Any?>()
            cyclic["self"] = cyclic
            expect(KNodeUtil.inspect(cyclic)).toContain("Circular")
            expect(KNodeUtil.format("%j", cyclic)).toContain("[Circular]")

            val cyclicList = mutableListOf<Any?>()
            cyclicList.add(cyclicList)
            expect(KNodeUtil.inspect(cyclicList)).toContain("Circular")
            expect(KNodeUtil.format("%j", cyclicList)).toContain("[Circular]")

            // Deep strict & loose equality
            val cyclicB = linkedMapOf<String, Any?>()
            cyclicB["self"] = cyclicB
            expect(KNodeUtil.isDeepStrictEqual(cyclic, cyclicB)).toBe(true)
            expect(KNodeUtil.isDeepStrictEqual(Double.NaN, Double.NaN)).toBe(true)
            expect(KNodeUtil.isDeepStrictEqual(Float.NaN, Float.NaN)).toBe(true)
            expect(KNodeUtil.isDeepStrictEqual(0.0, -0.0)).toBe(false)
            expect(KNodeUtil.isDeepStrictEqual(1, 1L)).toBe(false)
            expect(KNodeUtil.isDeepStrictEqual(setOf(listOf(1, 2), listOf(3)), setOf(listOf(3), listOf(1, 2)))).toBe(true)
            expect(KNodeUtil.isDeepStrictEqual(KNodeBuffer.from("abc"), KNodeBuffer.from("abc"))).toBe(true)
            expect(KNodeUtil.isDeepStrictEqual(KNodeBuffer.from("abc"), KNodeBuffer.from("abd"))).toBe(false)
            expect(KNodeUtil.isDeepStrictEqual(Regex("a+"), Regex("a+"))).toBe(true)
            expect(KNodeUtil.isDeepStrictEqual(intArrayOf(1, 2), intArrayOf(1, 2))).toBe(true)
            expect(KNodeUtil.isDeepStrictEqual(doubleArrayOf(Double.NaN), doubleArrayOf(Double.NaN))).toBe(true)
            expect(KNodeUtil.isDeepStrictEqual(KNodeException("m", code = "E1"), KNodeException("m", code = "E1"))).toBe(true)
            expect(KNodeUtil.isDeepStrictEqual(KNodeException("m", code = "E1"), KNodeException("m", code = "E2"))).toBe(false)
            expect(UtilDeepStrictEqual.isDeepEqual(1, "1")).toBe(true)
            expect(UtilDeepStrictEqual.isDeepEqual(true, 1)).toBe(true)
            expect(UtilDeepStrictEqual.isDeepEqual(Double.NaN, Double.NaN)).toBe(false)
        }

        it("textEncoderDecoderAndTypesWorkAcrossEncodings") {
            val encoder = KNodeUtil.createTextEncoder()
            expect(encoder.encoding).toBe("utf-8")
            expect(encoder.encode("").length).toBe(0)
            val encoded = encoder.encode("Hi 🚀€")
            expect(encoded.length > 5).toBe(true)

            val dest = KNodeBuffer.alloc(4)
            val (read, written) = encoder.encodeInto("Hi🚀", dest)
            expect(read).toBe(2)
            expect(written).toBe(2)
            expect(encoder.encodeInto("", dest)).toEqual(0 to 0)

            // UTF-8 BOM + split 4-byte + split 2-byte + split 3-byte
            val decoder = KNodeUtil.createTextDecoder("utf-8", fatal = true, ignoreBOM = false)
            expect(decoder.encoding).toBe("utf-8")
            val bomPlusSplit = KNodeBuffer.from(listOf(0xEF, 0xBB, 0xBF, 0xF0, 0x9F))
            expect(decoder.decode(bomPlusSplit, stream = true)).toBe("")
            expect(decoder.decode(KNodeBuffer.from(listOf(0x9A, 0x80)), stream = false)).toBe("🚀")

            // IgnoreBOM keeps BOM
            val keepBom = TextDecoder("utf-8", fatal = false, ignoreBOM = true)
            expect(keepBom.decode(KNodeBuffer.from(listOf(0xEF, 0xBB, 0xBF, 0x61)))).toBe("\uFEFFa")

            // Invalid UTF-8 non-fatal emits U+FFFD, fatal throws
            expect(TextDecoder("utf-8", fatal = false).decode(KNodeBuffer.from(listOf(0xFF)))).toBe("\uFFFD")
            expect(TextDecoder("utf-8", fatal = false).decode(KNodeBuffer.from(listOf(0xE2, 0x82)), stream = false)).toBe("\uFFFD")
            expect {
                TextDecoder("utf-8", fatal = true).decode(KNodeBuffer.from(listOf(0xFF)))
            }.toThrow(KNodeException::class)
            expect {
                TextDecoder("utf-8", fatal = true).decode(KNodeBuffer.from(listOf(0xC2)), stream = false)
            }.toThrow(KNodeException::class)

            // UTF-16LE and UTF-16BE including odd-byte streaming and surrogate pairs
            val utf16le = TextDecoder("utf-16le", fatal = false)
            expect(utf16le.encoding).toBe("utf-16le")
            // "A" (0x41 0x00) + rocket surrogate pair (0x3D 0xD8, 0x80 0xDE) split mid-unit
            expect(utf16le.decode(KNodeBuffer.from(listOf(0x41, 0x00, 0x3D)), stream = true)).toBe("A")
            expect(utf16le.decode(KNodeBuffer.from(listOf(0xD8, 0x80, 0xDE)), stream = false)).toBe("🚀")
            expect(utf16le.decode(KNodeBuffer.from(listOf(0x41, 0x00, 0x50)), stream = false)).toBe("A\uFFFD")

            val utf16be = TextDecoder("utf-16be")
            expect(utf16be.encoding).toBe("utf-16be")
            expect(utf16be.decode(KNodeBuffer.from(listOf(0xFE, 0xFF, 0x00, 0x41, 0x00, 0x42)))).toBe("AB")

            // Windows-1252 / Latin1 and ASCII
            val win1252 = TextDecoder("windows-1252")
            expect(win1252.decode(KNodeBuffer.from(listOf(0x80, 0x41)))).toBe("€A")
            val asciiFatal = TextDecoder("ascii", fatal = true)
            expect(asciiFatal.decode(KNodeBuffer.from("hi"))).toBe("hi")
            expect { asciiFatal.decode(KNodeBuffer.from(listOf(0x80))) }.toThrow(KNodeException::class)
            expect { TextDecoder("bogus-encoding") }.toThrow(KNodeException::class)

            // UtilTypes checks
            expect(KNodeUtil.types.isBuffer(KNodeBuffer.EMPTY)).toBe(true)
            expect(KNodeUtil.types.isUint8Array(byteArrayOf(1))).toBe(true)
            expect(KNodeUtil.types.isTypedArray(intArrayOf(1))).toBe(true)
            expect(KNodeUtil.types.isAnyArrayBuffer(byteArrayOf(1))).toBe(true)
            expect(KNodeUtil.types.isPromise(KNodePromise.resolve(1))).toBe(true)
            expect(KNodeUtil.types.isRegExp(Regex("a"))).toBe(true)
            expect(KNodeUtil.types.isMap(emptyMap<String, String>())).toBe(true)
            expect(KNodeUtil.types.isSet(emptySet<String>())).toBe(true)
            expect(KNodeUtil.types.isList(emptyList<String>())).toBe(true)
            expect(KNodeUtil.types.isNativeError(RuntimeException("x"))).toBe(true)
            expect(KNodeUtil.types.isBoxedPrimitive(true)).toBe(true)
            expect(KNodeUtil.types.isBooleanObject(false)).toBe(true)
            expect(KNodeUtil.types.isNumberObject(123)).toBe(true)
            expect(KNodeUtil.types.isStringObject("abc")).toBe(true)
        }

        it("parseArgsPromisifyCallbackifyDeprecateInheritsAndSystemErrorsWork") {
            val parsed = KNodeUtil.parseArgs(
                UtilParseArgsConfig(
                    args = listOf("-vn", "alice", "-s=inline", "--tag", "t1", "--tag=t2", "--no-color", "--", "--literal"),
                    options = mapOf(
                        "verbose" to UtilParseArgsOption(type = "boolean", short = "v"),
                        "name" to UtilParseArgsOption(type = "string", short = "n"),
                        "shortEq" to UtilParseArgsOption(type = "string", short = "s"),
                        "tag" to UtilParseArgsOption(type = "string", multiple = true),
                        "color" to UtilParseArgsOption(type = "boolean"),
                        "defOpt" to UtilParseArgsOption(type = "string", default = "fallback")
                    ),
                    strict = true,
                    allowPositionals = true,
                    allowNegative = true,
                    tokens = true
                )
            )
            expect(parsed.values["verbose"]).toBe(true)
            expect(parsed.values["name"]).toBe("alice")
            expect(parsed.values["shortEq"]).toBe("inline")
            expect(parsed.values["tag"]).toEqual(listOf("t1", "t2"))
            expect(parsed.values["color"]).toBe(false)
            expect(parsed.values["defOpt"]).toBe("fallback")
            expect(parsed.positionals).toEqual(listOf("--literal"))
            expect(parsed.tokens!!.any { it.kind == "option-terminator" }).toBe(true)

            // Non-strict mode captures unknown options
            val loose = KNodeUtil.parseArgs(
                UtilParseArgsConfig(
                    args = listOf("--unknown=val", "--flag", "-x", "pos"),
                    strict = false,
                    allowPositionals = false
                )
            )
            expect(loose.values["unknown"]).toBe("val")
            expect(loose.values["flag"]).toBe(true)
            expect(loose.values["x"]).toBe(true)
            expect(loose.positionals).toEqual(listOf("pos"))

            // parseArgs error paths
            expect {
                KNodeUtil.parseArgs(UtilParseArgsConfig(args = listOf("--bad"), strict = true))
            }.toThrow(KNodeException::class)
            expect {
                KNodeUtil.parseArgs(UtilParseArgsConfig(args = listOf("pos"), strict = true, allowPositionals = false))
            }.toThrow(KNodeException::class)
            expect {
                KNodeUtil.parseArgs(
                    UtilParseArgsConfig(
                        args = listOf("--flag=val"),
                        options = mapOf("flag" to UtilParseArgsOption(type = "boolean")),
                        strict = true
                    )
                )
            }.toThrow(KNodeException::class)
            expect {
                KNodeUtil.parseArgs(
                    UtilParseArgsConfig(
                        args = listOf("--no-str"),
                        options = mapOf("str" to UtilParseArgsOption(type = "string")),
                        allowNegative = true
                    )
                )
            }.toThrow(KNodeException::class)
            expect {
                KNodeUtil.parseArgs(
                    UtilParseArgsConfig(
                        args = listOf("--str"),
                        options = mapOf("str" to UtilParseArgsOption(type = "string"))
                    )
                )
            }.toThrow(KNodeException::class)

            // Promisify & callbackify (0, 1, 2 args + error paths)
            val loop = KNodeEventLoop()
            var resolved0: String? = null
            var resolved1: Int? = null
            var resolved2: Int? = null
            var rejectedErr: Throwable? = null
            var cbVal: Int? = null
            var cbErr: Throwable? = null
            loop.withCurrent {
                KNodeUtil.promisify<String> { cb -> cb(null, "ok") }().then { resolved0 = it }
                KNodeUtil.promisify<Int, Int> { x, cb -> cb(null, x * 2) }(21).then { resolved1 = it }
                KNodeUtil.promisify<Int, Int, Int> { a, b, cb -> cb(null, a + b) }(10, 32).then { resolved2 = it }
                KNodeUtil.promisify<Int> { _ -> throw IllegalStateException("sync-fail") }()
                    .catchError { rejectedErr = it; 0 }

                val cbfn = KNodeUtil.callbackify<Int, Int> { x -> KNodePromise.resolve(x + 1, loop) }
                cbfn(9) { e, v -> if (e == null) cbVal = v }

                val cbFail = KNodeUtil.callbackify<Int> { KNodePromise.reject(IllegalArgumentException("cb-fail"), loop) }
                cbFail { e, _ -> cbErr = e }
            }
            loop.run()
            expect(resolved0).toBe("ok")
            expect(resolved1).toBe(42)
            expect(resolved2).toBe(42)
            expect(rejectedErr).toBeNotNull()
            expect(cbVal).toBe(10)
            expect(cbErr).toBeNotNull()

            // Deprecate emits warning once per message+code
            val warnings = mutableListOf<Any?>()
            KNodeProcess.on("warning") { arg -> warnings.add(arg) }
            val depFn = KNodeUtil.deprecate<String>({ "res" }, "oldFn is deprecated", "DEP9999")
            expect(depFn()).toBe("res")
            expect(depFn()).toBe("res")
            expect(warnings.size).toBe(1)

            // Inherits
            KNodeUtil.inherits(DerivedShape::class, BaseShape::class)
            expect(KNodeUtil.getSuperClass(DerivedShape::class)).toEqual(BaseShape::class)
            expect(KNodeUtil.getSuperClass(BaseShape::class)).toBeNull()

            // System errors
            expect(KNodeUtil.getSystemErrorName(-2)).toBe("ENOENT")
            expect(KNodeUtil.getSystemErrorName(-99999).startsWith("Unknown system error")).toBe(true)
            expect(KNodeUtil.getSystemErrorMap().containsKey(-2)).toBe(true)
            expect { KNodeUtil.getSystemErrorName(0) }.toThrow(KNodeException::class)

            KNodeModuleRegistry.registerProvider(KNodeUtilModuleProvider)
            expect(KNode.util).toBe(KNodeUtil)
            expect(KNode.require(KNodeModuleId.UTIL.specifier)).toBe(KNodeUtil)
        }

        it("inspectorTypesEncoderDecoderDeepStrictEqualAndCliEdgeBranches") {
            // UtilTypes coverage for all typed arrays and negatives
            expect(KNodeUtil.types.isUint8Array(byteArrayOf(1))).toBe(true)
            expect(KNodeUtil.types.isTypedArray(shortArrayOf(1))).toBe(true)
            expect(KNodeUtil.types.isTypedArray(intArrayOf(1))).toBe(true)
            expect(KNodeUtil.types.isTypedArray(longArrayOf(1L))).toBe(true)
            expect(KNodeUtil.types.isTypedArray(floatArrayOf(1.0f))).toBe(true)
            expect(KNodeUtil.types.isTypedArray(doubleArrayOf(1.0))).toBe(true)
            expect(KNodeUtil.types.isTypedArray("not-array")).toBe(false)
            expect(KNodeUtil.types.isAnyArrayBuffer(byteArrayOf(1))).toBe(true)
            expect(KNodeUtil.types.isPromise(KNodePromise.resolve(1))).toBe(true)
            expect(KNodeUtil.types.isRegExp(Regex("a"))).toBe(true)
            expect(KNodeUtil.types.isMap(mapOf("a" to 1))).toBe(true)
            expect(KNodeUtil.types.isList(listOf(1))).toBe(true)
            expect(KNodeUtil.types.isNativeError(KNodeException("e"))).toBe(true)
            expect(KNodeUtil.types.isBoxedPrimitive('c')).toBe(true)
            expect(KNodeUtil.types.isBooleanObject(true)).toBe(true)
            expect(KNodeUtil.types.isNumberObject(42)).toBe(true)
            expect(KNodeUtil.types.isStringObject("hi")).toBe(true)
            expect(KNodeUtil.types.isSet(setOf(1))).toBe(true)
            expect(KNodeUtil.types.isSet(listOf(1))).toBe(false)

            // UtilInspector edge cases: formatArguments with String first arg, Pair/Triple, typed arrays, custom obj, numbers, JSON
            expect(KNodeUtil.formatArguments(KNodeUtilInspectOptions(colors = false), "hi %d", 7)).toBe("hi 7")
            expect(KNodeUtil.inspect(1 to "a", KNodeUtilInspectOptions(colors = false))).toBe("(1, 'a')")
            expect(KNodeUtil.inspect(Triple(1, "a", true), KNodeUtilInspectOptions(colors = false))).toBe("(1, 'a', true)")
            expect(KNodeUtil.inspect(shortArrayOf(1, 2), KNodeUtilInspectOptions(colors = false))).toContain("ShortArray(2)")
            expect(KNodeUtil.inspect(longArrayOf(3L), KNodeUtilInspectOptions(colors = false))).toContain("LongArray(1)")
            expect(KNodeUtil.inspect(floatArrayOf(1.5f), KNodeUtilInspectOptions(colors = false))).toContain("FloatArray(1)")
            expect(KNodeUtil.inspect(doubleArrayOf(2.5), KNodeUtilInspectOptions(colors = false))).toContain("DoubleArray(1)")
            expect(KNodeUtil.inspect(booleanArrayOf(true, false), KNodeUtilInspectOptions(colors = false))).toContain("BooleanArray(2)")
            expect(KNodeUtil.inspect(charArrayOf('x', 'y'), KNodeUtilInspectOptions(colors = false))).toContain("CharArray(2)")
            expect(
                KNodeUtil.inspect(
                    object {
                        override fun toString(): String = "BaseShapeCustom"
                    },
                    KNodeUtilInspectOptions(colors = false)
                )
            ).toBe("BaseShapeCustom")

            // Compact=false array formatting + maxArrayLength, depth-limited Set/Map, Map non-identifier/non-string keys, escape chars
            val multiLineList = KNodeUtil.inspect(listOf(1, 2, 3), KNodeUtilInspectOptions(compact = false, maxArrayLength = 2, colors = false))
            expect(multiLineList.contains("\n") && multiLineList.contains("... 1 more item")).toBe(true)
            val depthMapSet = KNodeUtil.inspect(
                mapOf("s" to setOf(1), "m" to mapOf("inner" to 2), "bad key!" to 3, 99 to 4),
                KNodeUtilInspectOptions(depth = 0, colors = false)
            )
            expect(depthMapSet.contains("Map(1) [Object]") || depthMapSet.contains("[Object]")).toBe(true)
            expect(
                KNodeUtil.inspect(setOf(1), KNodeUtilInspectOptions(depth = -1, colors = false)).let {
                    // depth 0 at root still prints Set unless nested; check nested depth=0:
                    KNodeUtil.inspect(listOf(setOf(1), mapOf("k" to 1)), KNodeUtilInspectOptions(depth = 0, colors = false))
                }.let { nested ->
                    expect(nested.contains("[Set]") && nested.contains("[Object]")).toBe(true)
                    "'[Set]'"
                }
            ).toBe("'[Set]'")
            expect(KNodeUtil.inspect(mapOf("a-b" to 1, 42 to "v"), KNodeUtilInspectOptions(colors = false))).toContain("'a-b'")
            expect(KNodeUtil.inspect("a\\b'c\r\b\t\n", KNodeUtilInspectOptions(colors = false))).toContain("\\r\\b")

            // Circular Set + shared cyclic ref
            val cyclicSet = linkedSetOf<Any?>()
            cyclicSet.add(cyclicSet)
            val wrapper = listOf(cyclicSet, cyclicSet)
            expect(KNodeUtil.inspect(wrapper, KNodeUtilInspectOptions(colors = false))).toContain("Circular")

            // Format specifiers numeric edge cases (-0.0, NaN, Infinity, non-number, Float, %i, %f, %d, %j special escapes)
            expect(
                KNodeUtil.format("%d %f %f %i %d %i %f", -0.0, Double.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY, null, null, 3.7f, 2.5f)
            ).toBe("-0 -Infinity Infinity NaN 0 3 2.5")
            expect(KNodeUtil.format("%d %i %f", "", "abc", "12.25")).toBe("0 NaN 12.25")
            val arrJson = KNodeUtil.format("%j", arrayOf<Any?>("a\"\b\u000C\u0001", Double.NaN, Float.POSITIVE_INFINITY, 'Z'))
            expect(
                arrJson.contains("\\b") && arrJson.contains("\\f") && arrJson.contains("\\u0001") && arrJson.contains("null")
            ).toBe(true)
            val cyclicArr = arrayOfNulls<Any>(1)
            cyclicArr[0] = cyclicArr
            expect(KNodeUtil.format("%j", cyclicArr)).toBe("[\"[Circular]\"]")

            // TextEncoder lone surrogates and multi-byte encodeInto truncation
            val encoder = TextEncoder()
            val loneEncoded = encoder.encode(charArrayOf(0xD800.toChar(), 'A').concatToString())
            expect(loneEncoded.length).toBe(4) // U+FFFD (3 bytes) + 'A' (1 byte)
            val smallDest = KNodeBuffer.alloc(3)
            val res2 = encoder.encodeInto("é😀", smallDest)
            expect(res2.first).toBe(1)
            expect(res2.second).toBe(2)
            val tinyDest = KNodeBuffer.alloc(2)
            val resLone = encoder.encodeInto(charArrayOf(0xD800.toChar()).concatToString(), tinyDest)
            expect(resLone.first).toBe(0)
            expect(resLone.second).toBe(0)

            // TextDecoder split UTF-8 continuations across chunks, invalid continuations, UTF-16 odd byte EOF, label aliases, fatal ASCII
            val utf8Stream = TextDecoder("unicode-1-1-utf-8", fatal = false)
            // 4-byte emoji U+1F600 = F0 9F 98 80 split byte-by-byte
            expect(utf8Stream.decode(KNodeBuffer.from(byteArrayOf(0xF0.toByte())), stream = true)).toBe("")
            expect(utf8Stream.decode(KNodeBuffer.from(byteArrayOf(0x9F.toByte())), stream = true)).toBe("")
            expect(utf8Stream.decode(KNodeBuffer.from(byteArrayOf(0x98.toByte())), stream = true)).toBe("")
            expect(utf8Stream.decode(KNodeBuffer.from(byteArrayOf(0x80.toByte())), stream = false)).toBe("😀")
            // Bad continuation after split lead byte + invalid E0/ED/F4 continuations
            expect(utf8Stream.decode(KNodeBuffer.from(byteArrayOf(0xE2.toByte())), stream = true)).toBe("")
            expect(utf8Stream.decode(KNodeBuffer.from(byteArrayOf(0x41)), stream = false)).toBe("\uFFFDA")
            expect(utf8Stream.decode(KNodeBuffer.from(byteArrayOf(0xE0.toByte(), 0x80.toByte())), stream = false)).toBe("\uFFFD\uFFFD")
            expect(utf8Stream.decode(KNodeBuffer.from(byteArrayOf(0xED.toByte(), 0xA0.toByte())), stream = false)).toBe("\uFFFD\uFFFD")
            expect(utf8Stream.decode(KNodeBuffer.from(byteArrayOf(0xF4.toByte(), 0x90.toByte())), stream = false)).toBe("\uFFFD\uFFFD")

            // UTF-16LE odd trailing byte at stream=false emits replacement U+FFFD
            val utf16Dec = TextDecoder("ucs-2", fatal = false)
            expect(utf16Dec.decode(KNodeBuffer.from(byteArrayOf(0x41, 0x00, 0x42)), stream = true)).toBe("A")
            expect(utf16Dec.decode(KNodeBuffer.alloc(0), stream = false)).toBe("\uFFFD")
            val fatalAscii = TextDecoder("us-ascii", fatal = true)
            expect { fatalAscii.decode(KNodeBuffer.from(byteArrayOf(0x80.toByte()))) }.toThrow(KNodeException::class)
            expect(TextDecoder("iso-8859-1").decode(KNodeBuffer.from(byteArrayOf(0x41, 0x80.toByte())))).toBe("A€")

            // UtilDeepStrictEqual branches: FloatArray, Pair, Triple, Array, Throwable, loose equality
            expect(KNodeUtil.isDeepStrictEqual(floatArrayOf(1.0f, Float.NaN), floatArrayOf(1.0f, Float.NaN))).toBe(true)
            expect(KNodeUtil.isDeepStrictEqual(floatArrayOf(1.0f), floatArrayOf(2.0f))).toBe(false)
            expect(KNodeUtil.isDeepStrictEqual((1 to "a"), (1 to "a"))).toBe(true)
            expect(KNodeUtil.isDeepStrictEqual((1 to "a"), (1 to "b"))).toBe(false)
            expect(KNodeUtil.isDeepStrictEqual(Triple(1, 2, 3), Triple(1, 2, 3))).toBe(true)
            expect(KNodeUtil.isDeepStrictEqual(Triple(1, 2, 3), Triple(1, 2, 4))).toBe(false)
            expect(KNodeUtil.isDeepStrictEqual(arrayOf<Any?>("x", 1), arrayOf<Any?>("x", 1))).toBe(true)
            expect(KNodeUtil.isDeepStrictEqual(arrayOf<Any?>("x"), arrayOf<Any?>("x", "y"))).toBe(false)
            expect(UtilDeepStrictEqual.isDeepEqual(Double.NaN, Float.NaN)).toBe(false)
            expect(UtilDeepStrictEqual.isDeepEqual(10, 10.0)).toBe(true)
            expect(UtilDeepStrictEqual.isDeepEqual(10L, 10L)).toBe(true)
            expect(UtilDeepStrictEqual.isDeepEqual(1, true)).toBe(true)
            expect(UtilDeepStrictEqual.isDeepEqual("42", 42)).toBe(true)

            // KNodeUtil callbackify 0-arg & 2-arg, deprecate 1-arg & stderr fallback, parseArgs error branches
            val loop = KNodeEventLoop()
            var zeroArgVal: String? = null
            var twoArgErr: Throwable? = null
            loop.withCurrent {
                val cb0 = KNodeUtil.callbackify<String> { KNodePromise.resolve("zero", loop) }
                cb0 { _, v -> zeroArgVal = v }
                val cb2 = KNodeUtil.callbackify<Int, Int, Int> { a, b ->
                    if (a < 0) KNodePromise.reject(KNodeException("neg"), loop) else KNodePromise.resolve(a + b, loop)
                }
                cb2(-1, 2) { e, _ -> twoArgErr = e }
                loop.run()
            }
            expect(zeroArgVal).toBe("zero")
            expect(twoArgErr?.message).toBe("neg")

            // Deprecate without warning listeners triggers stderr fallback path cleanly
            KNodeProcess.removeAllListeners("warning")
            val dep1 = KNodeUtil.deprecate<Int, Int>({ x -> x + 1 }, "stderr-dep-msg", "DEP_STDERR_1")
            expect(dep1(5)).toBe(6)

            // parseArgs validation & strict error branches
            expect {
                KNodeUtil.parseArgs(UtilParseArgsConfig(options = mapOf("x" to UtilParseArgsOption(type = "number"))))
            }.toThrow(KNodeException::class)
            expect {
                KNodeUtil.parseArgs(UtilParseArgsConfig(options = mapOf("x" to UtilParseArgsOption(type = "boolean", short = "ab"))))
            }.toThrow(KNodeException::class)
            expect {
                KNodeUtil.parseArgs(UtilParseArgsConfig(args = listOf("-z"), strict = true))
            }.toThrow(KNodeException::class)
            expect {
                KNodeUtil.parseArgs(
                    UtilParseArgsConfig(
                        args = listOf("-s"),
                        options = mapOf("str" to UtilParseArgsOption(type = "string", short = "s")),
                        strict = true
                    )
                )
            }.toThrow(KNodeException::class)
            expect {
                KNodeUtil.parseArgs(UtilParseArgsConfig(args = listOf("--", "pos"), allowPositionals = false, strict = true))
            }.toThrow(KNodeException::class)
        }
    }
}
