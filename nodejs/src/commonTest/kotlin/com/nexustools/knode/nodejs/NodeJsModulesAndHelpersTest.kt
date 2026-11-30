@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.exception.KNodeAssertionError
import com.nexustools.knode.model.KNodeParsedPath
import com.nexustools.knode.model.KNodeQuerystringOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.promise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.Promise
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NodeJsModulesAndHelpersTest {
    @BeforeTest
    fun setUp() {
        KNodeModuleRegistry.clear()
        KNodeNodeJsRuntime.install()
    }

    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun nodeJsHelpersConvertValuesMapsListsBuffersAndAddresses() {
        assertNull(NodeJsHelpers.toJsValue(null))
        assertNull(NodeJsHelpers.fromJsValue(null))

        val rawObj = NodeJsModuleBridge.newObject()
        val opaque = NodeJsOpaqueHandle(rawObj)
        assertEquals(rawObj, NodeJsHelpers.toJsValue(opaque))
        assertTrue(NodeJsHelpers.fromJsValue(rawObj) is NodeJsOpaqueHandle)

        assertEquals("hi", NodeJsHelpers.fromJsValue(NodeJsHelpers.toJsValue("hi")))
        assertEquals(true, NodeJsHelpers.fromJsValue(NodeJsHelpers.toJsValue(true)))
        assertEquals(42.0, NodeJsHelpers.fromJsValue(NodeJsHelpers.toJsValue(42)))
        assertEquals(3.5, NodeJsHelpers.fromJsValue(NodeJsHelpers.toJsValue(3.5)))
        assertEquals(1.5, NodeJsHelpers.fromJsValue(NodeJsHelpers.toJsValue(1.5f)))
        assertEquals(99.0, NodeJsHelpers.fromJsValue(NodeJsHelpers.toJsValue(99L)))
        assertEquals(5.0, NodeJsHelpers.fromJsValue(NodeJsHelpers.toJsValue(5.toShort())))
        assertEquals(6.0, NodeJsHelpers.fromJsValue(NodeJsHelpers.toJsValue(6.toByte())))

        assertEquals("buf", NodeJsHelpers.toKNodeBufferAny(NodeJsHelpers.toJsValue(KNodeBuffer.from("buf"))).toString())
        assertEquals("arr", NodeJsHelpers.toKNodeBufferAny(NodeJsHelpers.toJsValue("arr".encodeToByteArray())).toString())
        assertEquals(KNodeBuffer.EMPTY, NodeJsHelpers.toKNodeBufferAny(null))
        assertEquals("text", NodeJsHelpers.toKNodeBufferAny(NodeJsModuleBridge.fromString("text")).toString())

        assertEquals(listOf("a", "b"), NodeJsHelpers.toKotlinStringList(NodeJsHelpers.toJsStringArray("a", "b")))
        assertEquals(emptyList(), NodeJsHelpers.toKotlinStringList(null))
        assertEquals(
            mapOf("k1" to "v1", "k2" to "v2"),
            NodeJsHelpers.toKotlinStringMap(NodeJsHelpers.toJsStringMap(mapOf("k1" to "v1", "k2" to "v2")))
        )
        assertEquals(emptyMap(), NodeJsHelpers.toKotlinStringMap(null))

        assertNull(NodeJsHelpers.mapSocketAddress(null))
        val unixAddr = NodeJsHelpers.mapSocketAddress(NodeJsModuleBridge.fromString("/tmp/s.sock"))!!
        assertEquals("/tmp/s.sock", unixAddr.address)
        assertEquals("unix", unixAddr.family)
        val ipObj = NodeJsModuleBridge.newObject().also {
            NodeJsModuleBridge.setProp(it, "address", NodeJsModuleBridge.fromString("127.0.0.1"))
            NodeJsModuleBridge.setProp(it, "family", NodeJsModuleBridge.fromString("IPv4"))
            NodeJsModuleBridge.setProp(it, "port", NodeJsModuleBridge.fromInt(8080))
        }
        val ipAddr = NodeJsHelpers.mapSocketAddress(ipObj)!!
        assertEquals("127.0.0.1", ipAddr.address)
        assertEquals("IPv4", ipAddr.family)
        assertEquals(8080, ipAddr.port)

        // attachAbortSignal pre-aborted and dynamic abort
        var preCount = 0
        val (sig1, disp1) = NodeJsHelpers.attachAbortSignal(KNodeAbortSignal.abort(KNodeAbortError("pre"))) { preCount++ }
        assertTrue(sig1 != null)
        assertNull(disp1)
        assertEquals(1, preCount)

        val ctrl = KNodeAbortController()
        var dynCount = 0
        val (sig2, disp2) = NodeJsHelpers.attachAbortSignal(ctrl.signal) { dynCount++ }
        assertTrue(sig2 != null)
        ctrl.abort(KNodeAbortError("stop"))
        assertEquals(1, dynCount)
        disp2?.dispose()
    }

    @OptIn(DelicateCoroutinesApi::class)
    @Test
    fun nodeJsPathUrlQuerystringPunycodeAndAssertModulesWork(): Promise<JsAny?> = GlobalScope.promise {
        val posix = KNode.path.posix
        assertEquals("/a/c", posix.resolve("/a/b", "../c"))
        assertEquals("a/b", posix.normalize("a/./b"))
        assertTrue(posix.isAbsolute("/tmp"))
        assertEquals("c", posix.relative("/a/b", "/a/b/c"))
        assertEquals("/a", posix.dirname("/a/b.txt"))
        assertEquals("b", posix.basename("/a/b.txt", ".txt"))
        assertEquals(".txt", posix.extname("/a/b.txt"))
        val parsed = posix.parse("/dir/file.kt")
        assertEquals("file", parsed.name)
        assertEquals("/dir/file.kt", posix.format(KNodeParsedPath(dir = "/dir", base = "file.kt")))

        val url = KNode.url
        val fileUrl = url.pathToFileURL("/tmp/demo.txt")
        assertEquals("file:", fileUrl.protocol)
        assertTrue(url.fileURLToPath(fileUrl.href).endsWith("demo.txt"))
        assertEquals("xn--mnchen-3ya.de", url.domainToASCII("m\u00FCnchen.de"))
        assertEquals("m\u00FCnchen.de", url.domainToUnicode("xn--mnchen-3ya.de"))
        val sp = url.createSearchParams("b=2&a=1")
        sp.append("a", "3")
        sp.set("b", "20")
        sp.sort()
        assertEquals(listOf("1", "3"), sp.getAll("a"))
        assertEquals("20", sp.get("b"))
        assertTrue(sp.has("a"))
        sp.delete("b")
        assertFalse(sp.has("b"))

        val qs = KNode.querystring
        assertEquals("k=1&k=2", qs.stringify(mapOf("k" to listOf("1", "2"))))
        assertEquals("a%20b", qs.escape("a b"))
        assertEquals("a b", qs.unescape("a%20b"))
        val customParsed = qs.parse("x:1;y:2;z:3", sep = ";", eq = ":", options = KNodeQuerystringOptions(maxKeys = 2))
        assertEquals(mapOf("x" to listOf("1"), "y" to listOf("2")), customParsed)

        assertEquals("xn--mnchen-3ya.de", KNode.punycode.toASCII("m\u00FCnchen.de"))
        assertEquals("m\u00FCnchen.de", KNode.punycode.toUnicode("xn--mnchen-3ya.de"))

        val sd = KNode.stringDecoder.createDecoder(KNodeBufferEncoding.UTF8)
        assertEquals("abc", sd.write(KNodeBuffer.from("ab")) + sd.end(KNodeBuffer.from("c")))

        KNode.assert.ok(true)
        KNode.assert.equal(1, 1)
        KNode.assert.notEqual(1, 2)
        KNode.assert.notStrictEqual(1, 2)
        KNode.assert.deepStrictEqual(listOf(1, 2), listOf(1, 2))
        KNode.assert.notDeepStrictEqual(listOf(1), listOf(2))
        KNode.assert.doesNotThrow({})
        KNode.assert.match("abc123", Regex("\\d+"))
        KNode.assert.doesNotMatch("abc", Regex("\\d+"))
        val thrown = KNode.assert.throws({ throw IllegalStateException("node-err") })
        assertEquals("node-err", thrown.message)
        val rejErr = KNode.assert.rejects(KNodePromise.reject<Int>(IllegalStateException("rej"))).await()
        assertEquals("rej", rejErr.message)
        assertFailsWith<KNodeAssertionError> {
            KNode.assert.rejects(KNodePromise.resolve(1)).await()
        }
        KNode.assert.doesNotReject(KNodePromise.resolve(1)).await()
        assertFailsWith<KNodeAssertionError> {
            KNode.assert.doesNotReject(KNodePromise.reject<Int>(IllegalStateException("bad"))).await()
        }
        null
    }
}
