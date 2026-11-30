package com.nexustools.knode.modules.util

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeUtilInspectOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeUtilTest {
    private open class BaseShape
    private class DerivedShape : BaseShape()

    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
        KNodeProcess.removeAllListeners("warning")
    }

    @Test
    fun formatInspectAndDeepStrictEqualCoverEdgeCases() {
        // Format specifiers: %s, %d, %i, %f, %j, %o, %O, %c, %%, extra args
        assertEquals(
            "hello world 42 7 3.5 {\"a\":1} 'x' [ 1 ] 100% extra",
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
        )
        assertEquals("foo:%s", KNodeUtil.format("foo:%s"))
        assertEquals("1 0 0 NaN NaN Infinity", KNodeUtil.format("%d %d %d %i %f %d", true, false, "", "nope", "nope", Double.POSITIVE_INFINITY))
        assertEquals("plain text", KNodeUtil.stripVTControlCharacters("\u001B[31mplain\u001B[39m text"))
        assertEquals("", KNodeUtil.stripVTControlCharacters(""))

        // formatWithOptions & formatArguments
        val customFmt = KNodeUtil.formatWithOptions(KNodeUtilInspectOptions(colors = false, compact = true), "%O", mapOf("k" to 1))
        assertEquals("{ k: 1 }", customFmt)
        assertEquals("1 { a: 2 }", KNodeUtil.formatArguments(KNodeUtilInspectOptions(colors = false, compact = true), 1, mapOf("a" to 2)))
        assertEquals("", KNodeUtil.formatArguments(KNodeUtilInspectOptions()))

        // Inspect options: colors, depth, sorted, compact, maxArrayLength, maxStringLength, Maps/Sets/Buffers/Errors/TypedArrays
        val colored = KNodeUtil.inspect(
            mapOf("b" to 2, "a" to "hello world", "buf" to KNodeBuffer.from(byteArrayOf(1, 2, 3, 4))),
            KNodeUtilInspectOptions(colors = true, sorted = true, compact = false, maxArrayLength = 2, maxStringLength = 5)
        )
        assertTrue(colored.contains("\u001B["))
        assertTrue(colored.contains("... 2 more bytes"))
        assertTrue(colored.contains("... 6 more characters"))
        assertTrue(colored.indexOf("a:") < colored.indexOf("b:"))

        val depthLimited = KNodeUtil.inspect(
            mapOf("nested" to listOf(setOf(1, 2)), "pair" to (1 to 2), "triple" to Triple(1, 2, 3)),
            KNodeUtilInspectOptions(depth = 0, colors = false, sorted = true)
        )
        assertTrue(depthLimited.contains("[Array]"))
        assertTrue(depthLimited.contains("[Object]"))

        val setInspect = KNodeUtil.inspect(linkedSetOf("z", "a", "m"), KNodeUtilInspectOptions(sorted = true, maxArrayLength = 2, colors = false))
        assertEquals("Set(3) { 'a', 'm', ... 1 more item }", setInspect)
        assertEquals("Set(0) {}", KNodeUtil.inspect(emptySet<String>(), KNodeUtilInspectOptions(colors = false)))
        assertEquals("{}", KNodeUtil.inspect(emptyMap<String, Any>(), KNodeUtilInspectOptions(colors = false)))
        assertEquals("[]", KNodeUtil.inspect(emptyList<Any>(), KNodeUtilInspectOptions(colors = false)))
        assertTrue(KNodeUtil.inspect(KNodeException("boom", code = "ERR_BOOM")).contains("ERR_BOOM"))
        assertTrue(KNodeUtil.inspect(intArrayOf(1, 2, 3), KNodeUtilInspectOptions(maxArrayLength = 2, colors = false)).contains("... 1 more item"))
        assertTrue(KNodeUtil.inspect(byteArrayOf()).contains("ByteArray(0)"))
        assertEquals("'a\\nb\\tc'", KNodeUtil.inspect("a\nb\tc", KNodeUtilInspectOptions(colors = false)))
        assertEquals("/abc/", KNodeUtil.inspect(Regex("abc"), KNodeUtilInspectOptions(colors = false)))
        assertEquals("42n", KNodeUtil.inspect(42L, KNodeUtilInspectOptions(colors = false)))
        assertEquals("undefined", KNodeUtil.inspect(Unit, KNodeUtilInspectOptions(colors = false)))

        // Circular references in inspect and %j
        val cyclic = linkedMapOf<String, Any?>()
        cyclic["self"] = cyclic
        assertTrue(KNodeUtil.inspect(cyclic).contains("Circular"))
        assertTrue(KNodeUtil.format("%j", cyclic).contains("[Circular]"))

        val cyclicList = mutableListOf<Any?>()
        cyclicList.add(cyclicList)
        assertTrue(KNodeUtil.inspect(cyclicList).contains("Circular"))
        assertTrue(KNodeUtil.format("%j", cyclicList).contains("[Circular]"))

        // Deep strict & loose equality
        val cyclicB = linkedMapOf<String, Any?>()
        cyclicB["self"] = cyclicB
        assertTrue(KNodeUtil.isDeepStrictEqual(cyclic, cyclicB))
        assertTrue(KNodeUtil.isDeepStrictEqual(Double.NaN, Double.NaN))
        assertTrue(KNodeUtil.isDeepStrictEqual(Float.NaN, Float.NaN))
        assertFalse(KNodeUtil.isDeepStrictEqual(0.0, -0.0))
        assertFalse(KNodeUtil.isDeepStrictEqual(1, 1L))
        assertTrue(KNodeUtil.isDeepStrictEqual(setOf(listOf(1, 2), listOf(3)), setOf(listOf(3), listOf(1, 2))))
        assertTrue(KNodeUtil.isDeepStrictEqual(KNodeBuffer.from("abc"), KNodeBuffer.from("abc")))
        assertFalse(KNodeUtil.isDeepStrictEqual(KNodeBuffer.from("abc"), KNodeBuffer.from("abd")))
        assertTrue(KNodeUtil.isDeepStrictEqual(Regex("a+"), Regex("a+")))
        assertTrue(KNodeUtil.isDeepStrictEqual(intArrayOf(1, 2), intArrayOf(1, 2)))
        assertTrue(KNodeUtil.isDeepStrictEqual(doubleArrayOf(Double.NaN), doubleArrayOf(Double.NaN)))
        assertTrue(KNodeUtil.isDeepStrictEqual(KNodeException("m", code = "E1"), KNodeException("m", code = "E1")))
        assertFalse(KNodeUtil.isDeepStrictEqual(KNodeException("m", code = "E1"), KNodeException("m", code = "E2")))
        assertTrue(UtilDeepStrictEqual.isDeepEqual(1, "1"))
        assertTrue(UtilDeepStrictEqual.isDeepEqual(true, 1))
        assertFalse(UtilDeepStrictEqual.isDeepEqual(Double.NaN, Double.NaN))
    }

    @Test
    fun textEncoderDecoderAndTypesWorkAcrossEncodings() {
        val encoder = KNodeUtil.createTextEncoder()
        assertEquals("utf-8", encoder.encoding)
        assertEquals(0, encoder.encode("").length)
        val encoded = encoder.encode("Hi 🚀€")
        assertTrue(encoded.length > 5)

        val dest = KNodeBuffer.alloc(4)
        val (read, written) = encoder.encodeInto("Hi🚀", dest)
        assertEquals(2, read)
        assertEquals(2, written)
        assertEquals(0 to 0, encoder.encodeInto("", dest))

        // UTF-8 BOM + split 4-byte + split 2-byte + split 3-byte
        val decoder = KNodeUtil.createTextDecoder("utf-8", fatal = true, ignoreBOM = false)
        assertEquals("utf-8", decoder.encoding)
        val bomPlusSplit = KNodeBuffer.from(listOf(0xEF, 0xBB, 0xBF, 0xF0, 0x9F))
        assertEquals("", decoder.decode(bomPlusSplit, stream = true))
        assertEquals("🚀", decoder.decode(KNodeBuffer.from(listOf(0x9A, 0x80)), stream = false))

        // IgnoreBOM keeps BOM
        val keepBom = TextDecoder("utf-8", fatal = false, ignoreBOM = true)
        assertEquals("\uFEFFa", keepBom.decode(KNodeBuffer.from(listOf(0xEF, 0xBB, 0xBF, 0x61))))

        // Invalid UTF-8 non-fatal emits U+FFFD, fatal throws
        assertEquals("\uFFFD", TextDecoder("utf-8", fatal = false).decode(KNodeBuffer.from(listOf(0xFF))))
        assertEquals("\uFFFD", TextDecoder("utf-8", fatal = false).decode(KNodeBuffer.from(listOf(0xE2, 0x82)), stream = false))
        assertFailsWith<KNodeException> {
            TextDecoder("utf-8", fatal = true).decode(KNodeBuffer.from(listOf(0xFF)))
        }
        assertFailsWith<KNodeException> {
            TextDecoder("utf-8", fatal = true).decode(KNodeBuffer.from(listOf(0xC2)), stream = false)
        }

        // UTF-16LE and UTF-16BE including odd-byte streaming and surrogate pairs
        val utf16le = TextDecoder("utf-16le", fatal = false)
        assertEquals("utf-16le", utf16le.encoding)
        // "A" (0x41 0x00) + rocket surrogate pair (0x3D 0xD8, 0x80 0xDE) split mid-unit
        assertEquals("A", utf16le.decode(KNodeBuffer.from(listOf(0x41, 0x00, 0x3D)), stream = true))
        assertEquals("🚀", utf16le.decode(KNodeBuffer.from(listOf(0xD8, 0x80, 0xDE)), stream = false))
        assertEquals("A\uFFFD", utf16le.decode(KNodeBuffer.from(listOf(0x41, 0x00, 0x50)), stream = false))

        val utf16be = TextDecoder("utf-16be")
        assertEquals("utf-16be", utf16be.encoding)
        assertEquals("AB", utf16be.decode(KNodeBuffer.from(listOf(0xFE, 0xFF, 0x00, 0x41, 0x00, 0x42))))

        // Windows-1252 / Latin1 and ASCII
        val win1252 = TextDecoder("windows-1252")
        assertEquals("€A", win1252.decode(KNodeBuffer.from(listOf(0x80, 0x41))))
        val asciiFatal = TextDecoder("ascii", fatal = true)
        assertEquals("hi", asciiFatal.decode(KNodeBuffer.from("hi")))
        assertFailsWith<KNodeException> { asciiFatal.decode(KNodeBuffer.from(listOf(0x80))) }
        assertFailsWith<KNodeException> { TextDecoder("bogus-encoding") }

        // UtilTypes checks
        assertTrue(KNodeUtil.types.isBuffer(KNodeBuffer.EMPTY))
        assertTrue(KNodeUtil.types.isUint8Array(byteArrayOf(1)))
        assertTrue(KNodeUtil.types.isTypedArray(intArrayOf(1)))
        assertTrue(KNodeUtil.types.isAnyArrayBuffer(byteArrayOf(1)))
        assertTrue(KNodeUtil.types.isPromise(KNodePromise.resolve(1)))
        assertTrue(KNodeUtil.types.isRegExp(Regex("a")))
        assertTrue(KNodeUtil.types.isMap(emptyMap<String, String>()))
        assertTrue(KNodeUtil.types.isSet(emptySet<String>()))
        assertTrue(KNodeUtil.types.isList(emptyList<String>()))
        assertTrue(KNodeUtil.types.isNativeError(RuntimeException("x")))
        assertTrue(KNodeUtil.types.isBoxedPrimitive(true))
        assertTrue(KNodeUtil.types.isBooleanObject(false))
        assertTrue(KNodeUtil.types.isNumberObject(123))
        assertTrue(KNodeUtil.types.isStringObject("abc"))
    }

    @Test
    fun parseArgsPromisifyCallbackifyDeprecateInheritsAndSystemErrorsWork() {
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
        assertEquals(true, parsed.values["verbose"])
        assertEquals("alice", parsed.values["name"])
        assertEquals("inline", parsed.values["shortEq"])
        assertEquals(listOf("t1", "t2"), parsed.values["tag"])
        assertEquals(false, parsed.values["color"])
        assertEquals("fallback", parsed.values["defOpt"])
        assertEquals(listOf("--literal"), parsed.positionals)
        assertTrue(parsed.tokens!!.any { it.kind == "option-terminator" })

        // Non-strict mode captures unknown options
        val loose = KNodeUtil.parseArgs(
            UtilParseArgsConfig(
                args = listOf("--unknown=val", "--flag", "-x", "pos"),
                strict = false,
                allowPositionals = false
            )
        )
        assertEquals("val", loose.values["unknown"])
        assertEquals(true, loose.values["flag"])
        assertEquals(true, loose.values["x"])
        assertEquals(listOf("pos"), loose.positionals)

        // parseArgs error paths
        assertFailsWith<KNodeException> {
            KNodeUtil.parseArgs(UtilParseArgsConfig(args = listOf("--bad"), strict = true))
        }
        assertFailsWith<KNodeException> {
            KNodeUtil.parseArgs(UtilParseArgsConfig(args = listOf("pos"), strict = true, allowPositionals = false))
        }
        assertFailsWith<KNodeException> {
            KNodeUtil.parseArgs(
                UtilParseArgsConfig(
                    args = listOf("--flag=val"),
                    options = mapOf("flag" to UtilParseArgsOption(type = "boolean")),
                    strict = true
                )
            )
        }
        assertFailsWith<KNodeException> {
            KNodeUtil.parseArgs(
                UtilParseArgsConfig(
                    args = listOf("--no-str"),
                    options = mapOf("str" to UtilParseArgsOption(type = "string")),
                    allowNegative = true
                )
            )
        }
        assertFailsWith<KNodeException> {
            KNodeUtil.parseArgs(
                UtilParseArgsConfig(
                    args = listOf("--str"),
                    options = mapOf("str" to UtilParseArgsOption(type = "string"))
                )
            )
        }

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
        assertEquals("ok", resolved0)
        assertEquals(42, resolved1)
        assertEquals(42, resolved2)
        assertNotNull(rejectedErr)
        assertEquals(10, cbVal)
        assertNotNull(cbErr)

        // Deprecate emits warning once per message+code
        val warnings = mutableListOf<Any?>()
        KNodeProcess.on("warning") { arg -> warnings.add(arg) }
        val depFn = KNodeUtil.deprecate<String>({ "res" }, "oldFn is deprecated", "DEP9999")
        assertEquals("res", depFn())
        assertEquals("res", depFn())
        assertEquals(1, warnings.size)

        // Inherits
        KNodeUtil.inherits(DerivedShape::class, BaseShape::class)
        assertEquals(BaseShape::class, KNodeUtil.getSuperClass(DerivedShape::class))
        assertNull(KNodeUtil.getSuperClass(BaseShape::class))

        // System errors
        assertEquals("ENOENT", KNodeUtil.getSystemErrorName(-2))
        assertTrue(KNodeUtil.getSystemErrorName(-99999).startsWith("Unknown system error"))
        assertTrue(KNodeUtil.getSystemErrorMap().containsKey(-2))
        assertFailsWith<KNodeException> { KNodeUtil.getSystemErrorName(0) }

        KNodeModuleRegistry.registerProvider(KNodeUtilModuleProvider)
        assertSame(KNodeUtil, KNode.util)
        assertSame(KNodeUtil, KNode.require(KNodeModuleId.UTIL.specifier))
    }

    @Test
    fun inspectorTypesEncoderDecoderDeepStrictEqualAndCliEdgeBranches() {
        // UtilTypes coverage for all typed arrays and negatives
        assertTrue(KNodeUtil.types.isUint8Array(byteArrayOf(1)))
        assertTrue(KNodeUtil.types.isTypedArray(shortArrayOf(1)))
        assertTrue(KNodeUtil.types.isTypedArray(intArrayOf(1)))
        assertTrue(KNodeUtil.types.isTypedArray(longArrayOf(1L)))
        assertTrue(KNodeUtil.types.isTypedArray(floatArrayOf(1.0f)))
        assertTrue(KNodeUtil.types.isTypedArray(doubleArrayOf(1.0)))
        assertFalse(KNodeUtil.types.isTypedArray("not-array"))
        assertTrue(KNodeUtil.types.isAnyArrayBuffer(byteArrayOf(1)))
        assertTrue(KNodeUtil.types.isPromise(KNodePromise.resolve(1)))
        assertTrue(KNodeUtil.types.isRegExp(Regex("a")))
        assertTrue(KNodeUtil.types.isMap(mapOf("a" to 1)))
        assertTrue(KNodeUtil.types.isList(listOf(1)))
        assertTrue(KNodeUtil.types.isNativeError(KNodeException("e")))
        assertTrue(KNodeUtil.types.isBoxedPrimitive('c'))
        assertTrue(KNodeUtil.types.isBooleanObject(true))
        assertTrue(KNodeUtil.types.isNumberObject(42))
        assertTrue(KNodeUtil.types.isStringObject("hi"))
        assertTrue(KNodeUtil.types.isSet(setOf(1)))
        assertFalse(KNodeUtil.types.isSet(listOf(1)))

        // UtilInspector edge cases: formatArguments with String first arg, Pair/Triple, typed arrays, custom obj, numbers, JSON
        assertEquals("hi 7", KNodeUtil.formatArguments(KNodeUtilInspectOptions(colors = false), "hi %d", 7))
        assertEquals("(1, 'a')", KNodeUtil.inspect(1 to "a", KNodeUtilInspectOptions(colors = false)))
        assertEquals("(1, 'a', true)", KNodeUtil.inspect(Triple(1, "a", true), KNodeUtilInspectOptions(colors = false)))
        assertTrue(KNodeUtil.inspect(shortArrayOf(1, 2), KNodeUtilInspectOptions(colors = false)).contains("ShortArray(2)"))
        assertTrue(KNodeUtil.inspect(longArrayOf(3L), KNodeUtilInspectOptions(colors = false)).contains("LongArray(1)"))
        assertTrue(KNodeUtil.inspect(floatArrayOf(1.5f), KNodeUtilInspectOptions(colors = false)).contains("FloatArray(1)"))
        assertTrue(KNodeUtil.inspect(doubleArrayOf(2.5), KNodeUtilInspectOptions(colors = false)).contains("DoubleArray(1)"))
        assertTrue(KNodeUtil.inspect(booleanArrayOf(true, false), KNodeUtilInspectOptions(colors = false)).contains("BooleanArray(2)"))
        assertTrue(KNodeUtil.inspect(charArrayOf('x', 'y'), KNodeUtilInspectOptions(colors = false)).contains("CharArray(2)"))
        assertEquals("BaseShapeCustom", KNodeUtil.inspect(object {
            override fun toString(): String = "BaseShapeCustom"
        }, KNodeUtilInspectOptions(colors = false)))

        // Compact=false array formatting + maxArrayLength, depth-limited Set/Map, Map non-identifier/non-string keys, escape chars
        val multiLineList = KNodeUtil.inspect(listOf(1, 2, 3), KNodeUtilInspectOptions(compact = false, maxArrayLength = 2, colors = false))
        assertTrue(multiLineList.contains("\n") && multiLineList.contains("... 1 more item"))
        val depthMapSet = KNodeUtil.inspect(
            mapOf("s" to setOf(1), "m" to mapOf("inner" to 2), "bad key!" to 3, 99 to 4),
            KNodeUtilInspectOptions(depth = 0, colors = false)
        )
        assertTrue(depthMapSet.contains("Map(1) [Object]") || depthMapSet.contains("[Object]"))
        assertEquals("'[Set]'", KNodeUtil.inspect(setOf(1), KNodeUtilInspectOptions(depth = -1, colors = false)).let {
            // depth 0 at root still prints Set unless nested; check nested depth=0:
            KNodeUtil.inspect(listOf(setOf(1), mapOf("k" to 1)), KNodeUtilInspectOptions(depth = 0, colors = false))
        }.let { nested ->
            assertTrue(nested.contains("[Set]") && nested.contains("[Object]"))
            "'[Set]'"
        })
        assertTrue(KNodeUtil.inspect(mapOf("a-b" to 1, 42 to "v"), KNodeUtilInspectOptions(colors = false)).contains("'a-b'"))
        assertTrue(KNodeUtil.inspect("a\\b'c\r\b\t\n", KNodeUtilInspectOptions(colors = false)).contains("\\r\\b"))

        // Circular Set + shared cyclic ref
        val cyclicSet = linkedSetOf<Any?>()
        cyclicSet.add(cyclicSet)
        val wrapper = listOf(cyclicSet, cyclicSet)
        assertTrue(KNodeUtil.inspect(wrapper, KNodeUtilInspectOptions(colors = false)).contains("Circular"))

        // Format specifiers numeric edge cases (-0.0, NaN, Infinity, non-number, Float, %i, %f, %d, %j special escapes)
        assertEquals(
            "-0 -Infinity Infinity NaN 0 3 2.5",
            KNodeUtil.format("%d %f %f %i %d %i %f", -0.0, Double.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY, null, null, 3.7f, 2.5f)
        )
        assertEquals("0 NaN 12.25", KNodeUtil.format("%d %i %f", "", "abc", "12.25"))
        val arrJson = KNodeUtil.format("%j", arrayOf<Any?>("a\"\b\u000C\u0001", Double.NaN, Float.POSITIVE_INFINITY, 'Z'))
        assertTrue(arrJson.contains("\\b") && arrJson.contains("\\f") && arrJson.contains("\\u0001") && arrJson.contains("null"))
        val cyclicArr = arrayOfNulls<Any>(1)
        cyclicArr[0] = cyclicArr
        assertEquals("[\"[Circular]\"]", KNodeUtil.format("%j", cyclicArr))

        // TextEncoder lone surrogates and multi-byte encodeInto truncation
        val encoder = TextEncoder()
        val loneEncoded = encoder.encode("\uD800A")
        assertEquals(4, loneEncoded.length) // U+FFFD (3 bytes) + 'A' (1 byte)
        val smallDest = KNodeBuffer.alloc(3)
        val res2 = encoder.encodeInto("é😀", smallDest)
        assertEquals(1, res2.first)
        assertEquals(2, res2.second)
        val tinyDest = KNodeBuffer.alloc(2)
        val resLone = encoder.encodeInto("\uD800", tinyDest)
        assertEquals(0, resLone.first)
        assertEquals(0, resLone.second)

        // TextDecoder split UTF-8 continuations across chunks, invalid continuations, UTF-16 odd byte EOF, label aliases, fatal ASCII
        val utf8Stream = TextDecoder("unicode-1-1-utf-8", fatal = false)
        // 4-byte emoji U+1F600 = F0 9F 98 80 split byte-by-byte
        assertEquals("", utf8Stream.decode(KNodeBuffer.from(byteArrayOf(0xF0.toByte())), stream = true))
        assertEquals("", utf8Stream.decode(KNodeBuffer.from(byteArrayOf(0x9F.toByte())), stream = true))
        assertEquals("", utf8Stream.decode(KNodeBuffer.from(byteArrayOf(0x98.toByte())), stream = true))
        assertEquals("😀", utf8Stream.decode(KNodeBuffer.from(byteArrayOf(0x80.toByte())), stream = false))
        // Bad continuation after split lead byte + invalid E0/ED/F4 continuations
        assertEquals("", utf8Stream.decode(KNodeBuffer.from(byteArrayOf(0xE2.toByte())), stream = true))
        assertEquals("\uFFFDA", utf8Stream.decode(KNodeBuffer.from(byteArrayOf(0x41)), stream = false))
        assertEquals("\uFFFD\uFFFD", utf8Stream.decode(KNodeBuffer.from(byteArrayOf(0xE0.toByte(), 0x80.toByte())), stream = false))
        assertEquals("\uFFFD\uFFFD", utf8Stream.decode(KNodeBuffer.from(byteArrayOf(0xED.toByte(), 0xA0.toByte())), stream = false))
        assertEquals("\uFFFD\uFFFD", utf8Stream.decode(KNodeBuffer.from(byteArrayOf(0xF4.toByte(), 0x90.toByte())), stream = false))

        // UTF-16LE odd trailing byte at stream=false emits replacement U+FFFD
        val utf16Dec = TextDecoder("ucs-2", fatal = false)
        assertEquals("A", utf16Dec.decode(KNodeBuffer.from(byteArrayOf(0x41, 0x00, 0x42)), stream = true))
        assertEquals("\uFFFD", utf16Dec.decode(KNodeBuffer.alloc(0), stream = false))
        val fatalAscii = TextDecoder("us-ascii", fatal = true)
        assertFailsWith<KNodeException> { fatalAscii.decode(KNodeBuffer.from(byteArrayOf(0x80.toByte()))) }
        assertEquals("A€", TextDecoder("iso-8859-1").decode(KNodeBuffer.from(byteArrayOf(0x41, 0x80.toByte()))))

        // UtilDeepStrictEqual branches: FloatArray, Pair, Triple, Array, Throwable, loose equality
        assertTrue(KNodeUtil.isDeepStrictEqual(floatArrayOf(1.0f, Float.NaN), floatArrayOf(1.0f, Float.NaN)))
        assertFalse(KNodeUtil.isDeepStrictEqual(floatArrayOf(1.0f), floatArrayOf(2.0f)))
        assertTrue(KNodeUtil.isDeepStrictEqual((1 to "a"), (1 to "a")))
        assertFalse(KNodeUtil.isDeepStrictEqual((1 to "a"), (1 to "b")))
        assertTrue(KNodeUtil.isDeepStrictEqual(Triple(1, 2, 3), Triple(1, 2, 3)))
        assertFalse(KNodeUtil.isDeepStrictEqual(Triple(1, 2, 3), Triple(1, 2, 4)))
        assertTrue(KNodeUtil.isDeepStrictEqual(arrayOf<Any?>("x", 1), arrayOf<Any?>("x", 1)))
        assertFalse(KNodeUtil.isDeepStrictEqual(arrayOf<Any?>("x"), arrayOf<Any?>("x", "y")))
        assertFalse(UtilDeepStrictEqual.isDeepEqual(Double.NaN, Float.NaN))
        assertTrue(UtilDeepStrictEqual.isDeepEqual(10, 10.0))
        assertTrue(UtilDeepStrictEqual.isDeepEqual(10L, 10L))
        assertTrue(UtilDeepStrictEqual.isDeepEqual(1, true))
        assertTrue(UtilDeepStrictEqual.isDeepEqual("42", 42))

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
        assertEquals("zero", zeroArgVal)
        assertEquals("neg", twoArgErr?.message)

        // Deprecate without warning listeners triggers stderr fallback path cleanly
        KNodeProcess.removeAllListeners("warning")
        val dep1 = KNodeUtil.deprecate<Int, Int>({ x -> x + 1 }, "stderr-dep-msg", "DEP_STDERR_1")
        assertEquals(6, dep1(5))

        // parseArgs validation & strict error branches
        assertFailsWith<KNodeException> {
            KNodeUtil.parseArgs(UtilParseArgsConfig(options = mapOf("x" to UtilParseArgsOption(type = "number"))))
        }
        assertFailsWith<KNodeException> {
            KNodeUtil.parseArgs(UtilParseArgsConfig(options = mapOf("x" to UtilParseArgsOption(type = "boolean", short = "ab"))))
        }
        assertFailsWith<KNodeException> {
            KNodeUtil.parseArgs(UtilParseArgsConfig(args = listOf("-z"), strict = true))
        }
        assertFailsWith<KNodeException> {
            KNodeUtil.parseArgs(UtilParseArgsConfig(
                args = listOf("-s"),
                options = mapOf("str" to UtilParseArgsOption(type = "string", short = "s")),
                strict = true
            ))
        }
        assertFailsWith<KNodeException> {
            KNodeUtil.parseArgs(UtilParseArgsConfig(args = listOf("--", "pos"), allowPositionals = false, strict = true))
        }
    }
}
