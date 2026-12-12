@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.web

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeAssertionError
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.model.KNodeParsedPath
import com.nexustools.knode.model.KNodeQuerystringOptions
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop

@JestSuite("WebModulesUnit")
val webModulesUnitSuite = jestSuite("WebModulesUnit") {
    describe("WebModulesUnit") {
        it("webPathModuleCoversPosixAndWin32Operations") {
            val posix = WebPathModule().posix
            val win32 = WebPathModule().win32
            expect(posix.sep).toBe("/")
            expect(posix.delimiter).toBe(":")
            expect(win32.sep).toBe("\\")
            expect(win32.delimiter).toBe(";")

            expect(posix.resolve("/a/b", "../c")).toBe("/a/c")
            expect(posix.resolve("", "")).toBe(".")
            expect(win32.resolve("C:\\dir", "other\\..\\sub")).toBe("C:\\dir\\sub")
            expect(win32.resolve("\\\\server\\share\\a", "..\\file.txt")).toBe("\\\\server\\share\\file.txt")

            expect(posix.normalize("")).toBe(".")
            expect(posix.normalize("/a/..")).toBe("/")
            expect(posix.normalize("a/./b/")).toBe("a/b/")
            expect(win32.normalize("C:/a/c/../b/")).toBe("C:\\a\\b\\")

            expect(posix.isAbsolute("/var/log")).toBe(true)
            expect(posix.isAbsolute("var/log")).toBe(false)
            expect(win32.isAbsolute("D:\\data")).toBe(true)
            expect(win32.isAbsolute("\\root")).toBe(true)
            expect(win32.isAbsolute("rel\\path")).toBe(false)

            expect(posix.join("", "")).toBe(".")
            expect(posix.join("a", "", "b")).toBe("a/b")
            expect(posix.relative("/a/b", "/a/c")).toBe("../c")
            expect(posix.relative("/a/b", "/a/b")).toBe("")
            expect(win32.relative("C:\\A\\B", "c:\\a\\c")).toBe("..\\c")

            expect(posix.toNamespacedPath("/tmp/x")).toBe("/tmp/x")
            expect(win32.toNamespacedPath("C:\\tmp\\x")).toBe("\\\\?\\C:\\tmp\\x")
            expect(win32.toNamespacedPath("\\\\srv\\shr\\f")).toBe("\\\\?\\UNC\\srv\\shr\\f")
            expect(win32.toNamespacedPath("\\\\?\\C:\\keep")).toBe("\\\\?\\C:\\keep")

            expect(posix.dirname("")).toBe(".")
            expect(posix.dirname("/a/b.txt")).toBe("/a")
            expect(posix.basename("")).toBe("")
            expect(posix.basename("/")).toBe("")
            expect(win32.basename("C:\\")).toBe("")
            expect(posix.basename("/a/file.kt", ".kt")).toBe("file")
            expect(posix.extname("/a/file.kt")).toBe(".kt")
            expect(posix.extname("/a/.gitignore")).toBe("")
            expect(posix.extname("..")).toBe("")

            val parsed = posix.parse("/dir/app.min.js")
            expect(parsed).toEqual(KNodeParsedPath(root = "/", dir = "/dir", base = "app.min.js", ext = ".js", name = "app.min"))
            expect(posix.format(parsed)).toBe("/dir/app.min.js")
            expect(posix.format(KNodeParsedPath(name = "app", ext = ".js"))).toBe("app.js")
            expect(win32.parse("C:\\root").let { win32.format(it).substringAfter(":") }).toBe("\\root")

            expect(posix.matchesGlob("src/com/App.kt", "src/**/*.kt")).toBe(true)
            expect(posix.matchesGlob("a1.txt", "a?.{txt,md}")).toBe(true)
            expect(posix.matchesGlob("a/b.txt", "a/*.txt")).toBe(false)
            expect(win32.matchesGlob("a\\b.kt", "a/*.kt")).toBe(true)
        }

        it("webUrlQuerystringPunycodeAndStringDecoderWork") {
            val urlMod = WebUrlModule()
            val u = urlMod.parseUrl("/v2/users?b=2&a=1&a=3#top", base = "https://user:pass@example.org:8443")
            expect(u.origin).toBe("https://example.org:8443")
            expect(u.protocol).toBe("https:")
            expect(u.username).toBe("user")
            expect(u.password).toBe("pass")
            expect(u.host).toBe("example.org:8443")
            expect(u.hostname).toBe("example.org")
            expect(u.port).toBe("8443")
            expect(u.pathname).toBe("/v2/users")
            expect(u.search).toBe("?b=2&a=1&a=3")
            expect(u.hash).toBe("#top")
            expect(urlMod.format(u)).toBe(u.href)
            expect(u.toString()).toBe(u.href)

            val sp = u.searchParams
            expect(sp.size).toBe(3)
            expect(sp.has("a")).toBe(true)
            expect(sp.has("a", "3")).toBe(true)
            expect(sp.has("a", "9")).toBe(false)
            sp.append("c", "4")
            sp.set("b", "20")
            sp.delete("a", "1")
            expect(sp.getAll("a")).toEqual(listOf("3"))
            sp.sort()
            expect(sp.keys()).toEqual(listOf("a", "b", "c"))
            expect(sp.values()).toEqual(listOf("3", "20", "4"))
            expect(sp.entries()).toEqual(listOf("a" to "3", "b" to "20", "c" to "4"))
            sp.delete("c")
            expect(sp.toString()).toBe("a=3&b=20")

            val sp2 = urlMod.createSearchParams("x=1&y=2")
            expect(sp2.get("x")).toBe("1")

            val fileUrl = urlMod.pathToFileURL("/tmp/hello world.txt")
            expect(fileUrl.protocol).toBe("file:")
            expect(urlMod.fileURLToPath(fileUrl.href)).toBe("/tmp/hello world.txt")
            expect { urlMod.fileURLToPath("https://example.com/a") }.toThrow(KNodeException::class)
            expect(urlMod.domainToASCII("")).toBe("")
            expect(urlMod.domainToUnicode("")).toBe("")
            expect(urlMod.domainToASCII("m\u00FCnchen.de")).toBe("xn--mnchen-3ya.de")
            expect(urlMod.domainToUnicode("xn--mnchen-3ya.de")).toBe("m\u00FCnchen.de")

            val qs = WebQueryStringModule()
            expect(qs.parse("")).toEqual(emptyMap<String, List<String>>())
            val parsedQs = qs.parse("a+b:1;c:2;d:3", sep = ";", eq = ":", options = KNodeQuerystringOptions(maxKeys = 2))
            expect(parsedQs).toEqual(mapOf("a b" to listOf("1"), "c" to listOf("2")))
            expect(qs.stringify(mapOf("k" to listOf("1", "2")))).toBe("k=1&k=2")
            expect(qs.escape("a b")).toBe("a%20b")
            expect(qs.unescape("a%20b")).toBe("a b")

            val puny = WebPunycodeModule()
            expect(puny.version).toBe("2.3.1")
            val encoded = puny.encode("b\u00FCcher")
            expect(puny.decode(encoded)).toBe("b\u00FCcher")
            val emoji = "\uD83D\uDE80"
            expect(puny.decode(puny.encode(emoji))).toBe(emoji)
            expect { puny.decode("bad!") }.toThrow(KNodeException::class)

            val sdMod = WebStringDecoderModule()
            val utf16Dec = sdMod.createDecoder(KNodeBufferEncoding.UTF16LE)
            expect(utf16Dec.write(KNodeBuffer.from("AB", KNodeBufferEncoding.UTF16LE)) + utf16Dec.end(null)).toBe("AB")
            val hexDec = sdMod.createDecoder(KNodeBufferEncoding.HEX)
            expect(hexDec.write(KNodeBuffer.from("AB")) + hexDec.end(KNodeBuffer.EMPTY)).toBe("4142")
        }

        it("webAssertModuleAndHelpersCoverAllEqualityAndConversionBranches") {
            WebAssertModule.ok(1)
            WebAssertModule.ok("nonempty")
            expect { WebAssertModule.ok(0) }.toThrow(KNodeAssertionError::class)
            expect { WebAssertModule.ok(Double.NaN) }.toThrow(KNodeAssertionError::class)
            expect { WebAssertModule.ok("") }.toThrow(KNodeAssertionError::class)
            expect { WebAssertModule.ok(false, "custom") }.toThrow(KNodeAssertionError::class)

            WebAssertModule.equal(1, 1.0)
            WebAssertModule.notEqual(1, 2)
            expect { WebAssertModule.equal(1, 2) }.toThrow(KNodeAssertionError::class)
            expect { WebAssertModule.notEqual(1, 1.0) }.toThrow(KNodeAssertionError::class)

            WebAssertModule.strictEqual(Double.NaN, Double.NaN)
            WebAssertModule.strictEqual(Float.NaN, Float.NaN)
            WebAssertModule.notStrictEqual(-0.0, 0.0)
            expect { WebAssertModule.strictEqual(-0.0, 0.0) }.toThrow(KNodeAssertionError::class)
            expect { WebAssertModule.notStrictEqual(5, 5) }.toThrow(KNodeAssertionError::class)

            WebAssertModule.deepStrictEqual(KNodeBuffer.from("hi"), KNodeBuffer.from("hi"))
            WebAssertModule.deepStrictEqual(byteArrayOf(1, 2), byteArrayOf(1, 2))
            WebAssertModule.deepStrictEqual(intArrayOf(1, 2), intArrayOf(1, 2))
            WebAssertModule.deepStrictEqual(longArrayOf(1L, 2L), longArrayOf(1L, 2L))
            WebAssertModule.deepStrictEqual(floatArrayOf(Float.NaN), floatArrayOf(Float.NaN))
            WebAssertModule.deepStrictEqual(doubleArrayOf(Double.NaN), doubleArrayOf(Double.NaN))
            WebAssertModule.deepStrictEqual(booleanArrayOf(true, false), booleanArrayOf(true, false))
            WebAssertModule.deepStrictEqual(arrayOf("a", "b"), arrayOf("a", "b"))
            WebAssertModule.deepStrictEqual(setOf(1, 2), setOf(2, 1))
            WebAssertModule.deepStrictEqual(mapOf("k" to listOf(1, 2)), mapOf("k" to listOf(1, 2)))
            WebAssertModule.notDeepStrictEqual(mapOf("k" to 1), mapOf("k" to 2))
            expect { WebAssertModule.deepStrictEqual(intArrayOf(1), intArrayOf(2)) }.toThrow(KNodeAssertionError::class)
            expect { WebAssertModule.notDeepStrictEqual(listOf(1), listOf(1)) }.toThrow(KNodeAssertionError::class)

            val thrown = WebAssertModule.throws({ error("kaboom") })
            expect(thrown.message).toBe("kaboom")
            expect { WebAssertModule.throws({}) }.toThrow(KNodeAssertionError::class)
            WebAssertModule.doesNotThrow({})
            expect { WebAssertModule.doesNotThrow({ error("oops") }) }.toThrow(KNodeAssertionError::class)

            WebAssertModule.match("hello123", Regex("\\d+"))
            WebAssertModule.doesNotMatch("hello", Regex("\\d+"))
            expect { WebAssertModule.match("abc", Regex("\\d+")) }.toThrow(KNodeAssertionError::class)
            expect { WebAssertModule.doesNotMatch("123", Regex("\\d+")) }.toThrow(KNodeAssertionError::class)
            expect { WebAssertModule.fail("boom") }.toThrow(KNodeAssertionError::class)

            val rejErr = WebAssertModule.rejects(KNodePromise.reject<Int>(IllegalStateException("rej"))).await()
            expect(rejErr.message).toBe("rej")
            expect(WebAssertModule.rejects(KNodePromise.resolve(1))).rejects.toThrow(KNodeAssertionError::class)
            WebAssertModule.doesNotReject(KNodePromise.resolve(1)).await()
            expect(WebAssertModule.doesNotReject(KNodePromise.reject<Int>(IllegalStateException("bad"))))
                .rejects.toThrow(KNodeAssertionError::class)

            // WebHelpers
            expect(WebHelpers.toJsValue(null)).toBeNull()
            val rawObj = WebPlatformBridge.newObject()
            expect(WebHelpers.toJsValue(WebOpaqueHandle(rawObj))).toBe(rawObj)
            expect(WebPlatformBridge.asString(WebHelpers.toJsValue("hi"))).toBe("hi")
            expect(WebPlatformBridge.asBoolean(WebHelpers.toJsValue(true))).toBe(true)
            expect(WebPlatformBridge.asInt(WebHelpers.toJsValue(7))).toBe(7)
            expect(WebPlatformBridge.asDouble(WebHelpers.toJsValue(2.5))).toBe(2.5)
            expect(WebPlatformBridge.asDouble(WebHelpers.toJsValue(1.5f))).toBe(1.5)
            expect(WebPlatformBridge.asDouble(WebHelpers.toJsValue(100L))).toBe(100.0)
            expect(WebPlatformBridge.asInt(WebHelpers.toJsValue(3.toShort()))).toBe(3)
            expect(WebPlatformBridge.asInt(WebHelpers.toJsValue(4.toByte()))).toBe(4)
            expect(WebHelpers.toKNodeBufferAny(WebHelpers.toJsValue(KNodeBuffer.from("ok"))).toString()).toBe("ok")
            expect(WebHelpers.toKNodeBufferAny(WebHelpers.toJsValue("ab".encodeToByteArray())).toString()).toBe("ab")
            expect(WebHelpers.toKNodeBufferAny(null)).toEqual(KNodeBuffer.EMPTY)
            expect(WebHelpers.toKotlinStringList(WebHelpers.toJsStringArray(listOf("x", "y")))).toEqual(listOf("x", "y"))
            expect(WebHelpers.toKotlinStringList(null)).toEqual(emptyList<String>())
            val jsMap = WebHelpers.toJsStringMap(mapOf("a" to "1"))
            expect(WebPlatformBridge.asString(WebPlatformBridge.getProp(jsMap, "a"))).toBe("1")
            expect(WebPlatformBridge.arrayLength(WebHelpers.toJsValue(listOf("a", "b"))!!)).toBe(2)
            expect(WebPlatformBridge.asString(WebPlatformBridge.getProp(WebHelpers.toJsValue(mapOf("k" to 1))!!, "k"))).toBe("1")
            expect(WebHelpers.formatArgs(arrayOf(null, KNodeBuffer.from("AB"), 5))).toBe("null <Buffer 4142> 5")
        }

        it("webFetchModuleValidatesAndForwardsCacheMode") {
            val fetchMod = WebFetchModule()
            var invalidCode: String? = null
            try {
                fetchMod.fetch("https://example.com/bad", KNodeFetchRequestInit(cache = "bogus-cache")).await()
            } catch (err: KNodeException) {
                invalidCode = err.code
            }
            expect(invalidCode).toBe("ERR_INVALID_ARG_VALUE")

            val g = WebPlatformBridge.globalThisObject()
            val prevFetch = WebPlatformBridge.getProp(g, "fetch")
            var capturedCache: String? = null
            var capturedUrl: String? = null
            val fakeFetch = WebPlatformBridge.fn2Ret { urlArg, initArg ->
                capturedUrl = WebPlatformBridge.asString(urlArg)
                capturedCache = initArg?.let { WebPlatformBridge.asString(WebPlatformBridge.getProp(it, "cache")) }
                val resp = WebPlatformBridge.newObject()
                WebPlatformBridge.setProp(resp, "status", WebPlatformBridge.fromInt(200))
                WebPlatformBridge.setProp(resp, "statusText", WebPlatformBridge.fromString("OK"))
                WebPlatformBridge.setProp(resp, "ok", WebPlatformBridge.fromBoolean(true))
                WebPlatformBridge.setProp(resp, "url", WebPlatformBridge.fromString(capturedUrl ?: ""))
                WebPlatformBridge.setProp(resp, "redirected", WebPlatformBridge.fromBoolean(false))
                WebPlatformBridge.setProp(resp, "headers", WebPlatformBridge.createHeaders(emptyMap()))
                WebPlatformBridge.setProp(resp, "body", null)
                WebPlatformBridge.setProp(resp, "bodyUsed", WebPlatformBridge.fromBoolean(false))
                val promiseCtor = WebPlatformBridge.getProp(g, "Promise")!!
                WebPlatformBridge.call1(promiseCtor, "resolve", resp)
            }
            WebPlatformBridge.setProp(g, "fetch", fakeFetch)
            try {
                val resp = fetchMod.fetch(
                    "https://example.com/resource",
                    KNodeFetchRequestInit(cache = "no-cache")
                ).await()
                expect(resp.status).toBe(200)
                expect(capturedUrl).toBe("https://example.com/resource")
                expect(capturedCache).toBe("no-cache")
            } finally {
                WebPlatformBridge.setProp(g, "fetch", prevFetch)
            }
        }
    }
}
