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
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeUtilTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
        KNodeProcess.removeAllListeners("warning")
    }

    @Test
    fun formatInspectAndDeepStrictEqualCoverEdgeCases() {
        assertEquals("hello world 42 {\"a\":1}", KNodeUtil.format("hello %s %d %j", "world", 42, mapOf("a" to 1)))
        assertEquals("100% foo:%s", KNodeUtil.format("100%% %s:%s", "foo"))
        assertEquals("plain text", KNodeUtil.stripVTControlCharacters("\u001B[31mplain\u001B[39m text"))

        val cyclic = linkedMapOf<String, Any?>()
        cyclic["self"] = cyclic
        val inspected = KNodeUtil.inspect(cyclic)
        assertTrue(inspected.contains("Circular"))

        val cyclicB = linkedMapOf<String, Any?>()
        cyclicB["self"] = cyclicB
        assertTrue(KNodeUtil.isDeepStrictEqual(cyclic, cyclicB))

        assertTrue(KNodeUtil.isDeepStrictEqual(Double.NaN, Double.NaN))
        assertFalse(KNodeUtil.isDeepStrictEqual(0.0, -0.0))
        assertFalse(KNodeUtil.isDeepStrictEqual(1, 1L))
        assertTrue(KNodeUtil.isDeepStrictEqual(setOf(listOf(1, 2), listOf(3)), setOf(listOf(3), listOf(1, 2))))
    }

    @Test
    fun textEncoderDecoderPromisifyParseArgsAndSystemErrorsWork() {
        val encoder = TextEncoder()
        val encoded = encoder.encode("Hi 🚀")
        val dest = KNodeBuffer.alloc(4)
        val (read, written) = encoder.encodeInto("Hi🚀", dest)
        assertEquals(2, read)
        assertEquals(2, written)

        val decoder = TextDecoder("utf-8", fatal = true, ignoreBOM = false)
        val bomPlusSplit = KNodeBuffer.from(listOf(0xEF, 0xBB, 0xBF, 0xF0, 0x9F))
        assertEquals("", decoder.decode(bomPlusSplit, stream = true))
        assertEquals("🚀", decoder.decode(KNodeBuffer.from(listOf(0x9A, 0x80)), stream = false))

        assertFailsWith<KNodeException> {
            TextDecoder("utf-8", fatal = true).decode(KNodeBuffer.from(listOf(0xFF)))
        }

        val parsed = KNodeUtil.parseArgs(
            UtilParseArgsConfig(
                args = listOf("-v", "--name=knode", "--no-color", "input.js"),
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
        assertEquals(true, parsed.values["verbose"])
        assertEquals("knode", parsed.values["name"])
        assertEquals(false, parsed.values["color"])
        assertEquals(listOf("input.js"), parsed.positionals)
        assertEquals(4, parsed.tokens?.size)

        val loop = KNodeEventLoop()
        var resolvedVal: Int? = null
        loop.withCurrent {
            val asyncDouble = KNodeUtil.promisify<Int, Int> { x, cb -> cb(null, x * 2) }
            asyncDouble(21).then { resolvedVal = it }
        }
        loop.run()
        assertEquals(42, resolvedVal)

        assertEquals("ENOENT", KNodeUtil.getSystemErrorName(-2))
        assertTrue(KNodeUtil.getSystemErrorMap().containsKey(-2))

        KNodeModuleRegistry.registerProvider(KNodeUtilModuleProvider)
        assertSame(KNodeUtil, KNode.util)
        assertSame(KNodeUtil, KNode.require(KNodeModuleId.UTIL.specifier))
    }
}
