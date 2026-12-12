@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.exception.KNodeAssertionError
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeParsedPath
import com.nexustools.knode.model.KNodeQuerystringOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.js.ExperimentalWasmJsInterop

@JestSuite("NodeJsModulesAndHelpers")
val nodeJsModulesAndHelpersSuite = jestSuite("NodeJsModulesAndHelpers") {
    describe("NodeJsModulesAndHelpers") {
        beforeEach {
            KNodeModuleRegistry.clear()
            KNodeNodeJsRuntime.install()
        }

        afterEach {
            KNodeModuleRegistry.clear()
        }

        it("nodeJsHelpersConvertValuesMapsListsBuffersAndAddresses") {
            expect(NodeJsHelpers.toJsValue(null)).toBeNull()
            expect(NodeJsHelpers.fromJsValue(null)).toBeNull()

            val rawObj = NodeJsModuleBridge.newObject()
            val opaque = NodeJsOpaqueHandle(rawObj)
            expect(NodeJsHelpers.toJsValue(opaque)).toBe(rawObj)
            expect(NodeJsHelpers.fromJsValue(rawObj) is NodeJsOpaqueHandle).toBe(true)

            expect(NodeJsHelpers.fromJsValue(NodeJsHelpers.toJsValue("hi"))).toBe("hi")
            expect(NodeJsHelpers.fromJsValue(NodeJsHelpers.toJsValue(true))).toBe(true)
            expect(NodeJsHelpers.fromJsValue(NodeJsHelpers.toJsValue(42))).toBe(42.0)
            expect(NodeJsHelpers.fromJsValue(NodeJsHelpers.toJsValue(3.5))).toBe(3.5)
            expect(NodeJsHelpers.fromJsValue(NodeJsHelpers.toJsValue(1.5f))).toBe(1.5)
            expect(NodeJsHelpers.fromJsValue(NodeJsHelpers.toJsValue(99L))).toBe(99.0)
            expect(NodeJsHelpers.fromJsValue(NodeJsHelpers.toJsValue(5.toShort()))).toBe(5.0)
            expect(NodeJsHelpers.fromJsValue(NodeJsHelpers.toJsValue(6.toByte()))).toBe(6.0)

            expect(NodeJsHelpers.toKNodeBufferAny(NodeJsHelpers.toJsValue(KNodeBuffer.from("buf"))).toString()).toBe("buf")
            expect(NodeJsHelpers.toKNodeBufferAny(NodeJsHelpers.toJsValue("arr".encodeToByteArray())).toString()).toBe("arr")
            expect(NodeJsHelpers.toKNodeBufferAny(null)).toEqual(KNodeBuffer.EMPTY)
            expect(NodeJsHelpers.toKNodeBufferAny(NodeJsModuleBridge.fromString("text")).toString()).toBe("text")

            expect(NodeJsHelpers.toKotlinStringList(NodeJsHelpers.toJsStringArray("a", "b"))).toEqual(listOf("a", "b"))
            expect(NodeJsHelpers.toKotlinStringList(null)).toEqual(emptyList<String>())
            expect(NodeJsHelpers.toKotlinStringMap(NodeJsHelpers.toJsStringMap(mapOf("k1" to "v1", "k2" to "v2"))))
                .toEqual(mapOf("k1" to "v1", "k2" to "v2"))
            expect(NodeJsHelpers.toKotlinStringMap(null)).toEqual(emptyMap<String, String>())

            expect(NodeJsHelpers.mapSocketAddress(null)).toBeNull()
            val unixAddr = NodeJsHelpers.mapSocketAddress(NodeJsModuleBridge.fromString("/tmp/s.sock"))!!
            expect(unixAddr.address).toBe("/tmp/s.sock")
            expect(unixAddr.family).toBe("unix")
            val ipObj = NodeJsModuleBridge.newObject().also {
                NodeJsModuleBridge.setProp(it, "address", NodeJsModuleBridge.fromString("127.0.0.1"))
                NodeJsModuleBridge.setProp(it, "family", NodeJsModuleBridge.fromString("IPv4"))
                NodeJsModuleBridge.setProp(it, "port", NodeJsModuleBridge.fromInt(8080))
            }
            val ipAddr = NodeJsHelpers.mapSocketAddress(ipObj)!!
            expect(ipAddr.address).toBe("127.0.0.1")
            expect(ipAddr.family).toBe("IPv4")
            expect(ipAddr.port).toBe(8080)

            // attachAbortSignal pre-aborted and dynamic abort
            var preCount = 0
            val (sig1, disp1) = NodeJsHelpers.attachAbortSignal(KNodeAbortSignal.abort(KNodeAbortError("pre"))) { preCount++ }
            expect(sig1 != null).toBe(true)
            expect(disp1).toBeNull()
            expect(preCount).toBe(1)

            val ctrl = KNodeAbortController()
            var dynCount = 0
            val (sig2, disp2) = NodeJsHelpers.attachAbortSignal(ctrl.signal) { dynCount++ }
            expect(sig2 != null).toBe(true)
            ctrl.abort(KNodeAbortError("stop"))
            expect(dynCount).toBe(1)
            disp2?.dispose()
        }

        it("nodeJsPathUrlQuerystringPunycodeAndAssertModulesWork") {
            val posix = KNode.path.posix
            expect(posix.resolve("/a/b", "../c")).toBe("/a/c")
            expect(posix.normalize("a/./b")).toBe("a/b")
            expect(posix.isAbsolute("/tmp")).toBe(true)
            expect(posix.relative("/a/b", "/a/b/c")).toBe("c")
            expect(posix.dirname("/a/b.txt")).toBe("/a")
            expect(posix.basename("/a/b.txt", ".txt")).toBe("b")
            expect(posix.extname("/a/b.txt")).toBe(".txt")
            val parsed = posix.parse("/dir/file.kt")
            expect(parsed.name).toBe("file")
            expect(posix.format(KNodeParsedPath(dir = "/dir", base = "file.kt"))).toBe("/dir/file.kt")

            val url = KNode.url
            val fileUrl = url.pathToFileURL("/tmp/demo.txt")
            expect(fileUrl.protocol).toBe("file:")
            expect(url.fileURLToPath(fileUrl.href).endsWith("demo.txt")).toBe(true)
            expect(url.domainToASCII("m\u00FCnchen.de")).toBe("xn--mnchen-3ya.de")
            expect(url.domainToUnicode("xn--mnchen-3ya.de")).toBe("m\u00FCnchen.de")
            val sp = url.createSearchParams("b=2&a=1")
            sp.append("a", "3")
            sp.set("b", "20")
            sp.sort()
            expect(sp.getAll("a")).toEqual(listOf("1", "3"))
            expect(sp.get("b")).toBe("20")
            expect(sp.has("a")).toBe(true)
            sp.delete("b")
            expect(sp.has("b")).toBe(false)

            val qs = KNode.querystring
            expect(qs.stringify(mapOf("k" to listOf("1", "2")))).toBe("k=1&k=2")
            expect(qs.escape("a b")).toBe("a%20b")
            expect(qs.unescape("a%20b")).toBe("a b")
            val customParsed = qs.parse("x:1;y:2;z:3", sep = ";", eq = ":", options = KNodeQuerystringOptions(maxKeys = 2))
            expect(customParsed).toEqual(mapOf("x" to listOf("1"), "y" to listOf("2")))

            expect(KNode.punycode.toASCII("m\u00FCnchen.de")).toBe("xn--mnchen-3ya.de")
            expect(KNode.punycode.toUnicode("xn--mnchen-3ya.de")).toBe("m\u00FCnchen.de")

            val sd = KNode.stringDecoder.createDecoder(KNodeBufferEncoding.UTF8)
            expect(sd.write(KNodeBuffer.from("ab")) + sd.end(KNodeBuffer.from("c"))).toBe("abc")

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
            expect(thrown.message).toBe("node-err")
            val rejErr = KNode.assert.rejects(KNodePromise.reject<Int>(IllegalStateException("rej"))).await()
            expect(rejErr.message).toBe("rej")
            expect(KNode.assert.rejects(KNodePromise.resolve(1))).rejects.toThrow(KNodeAssertionError::class)
            KNode.assert.doesNotReject(KNodePromise.resolve(1)).await()
            expect(KNode.assert.doesNotReject(KNodePromise.reject<Int>(IllegalStateException("bad"))))
                .rejects.toThrow(KNodeAssertionError::class)
        }
    }
}
