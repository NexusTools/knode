@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.web

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeAssertionError
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.model.KNodeParsedPath
import com.nexustools.knode.model.KNodeQuerystringOptions
import com.nexustools.knode.promise.KNodePromise
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.promise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.Promise
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebModulesUnitTest {
    @Test
    fun webPathModuleCoversPosixAndWin32Operations() {
        val posix = WebPathModule().posix
        val win32 = WebPathModule().win32
        assertEquals("/", posix.sep)
        assertEquals(":", posix.delimiter)
        assertEquals("\\", win32.sep)
        assertEquals(";", win32.delimiter)

        assertEquals("/a/c", posix.resolve("/a/b", "../c"))
        assertEquals(".", posix.resolve("", ""))
        assertEquals("C:\\dir\\sub", win32.resolve("C:\\dir", "other\\..\\sub"))
        assertEquals("\\\\server\\share\\file.txt", win32.resolve("\\\\server\\share\\a", "..\\file.txt"))

        assertEquals(".", posix.normalize(""))
        assertEquals("/", posix.normalize("/a/.."))
        assertEquals("a/b/", posix.normalize("a/./b/"))
        assertEquals("C:\\a\\b\\", win32.normalize("C:/a/c/../b/"))

        assertTrue(posix.isAbsolute("/var/log"))
        assertFalse(posix.isAbsolute("var/log"))
        assertTrue(win32.isAbsolute("D:\\data"))
        assertTrue(win32.isAbsolute("\\root"))
        assertFalse(win32.isAbsolute("rel\\path"))

        assertEquals(".", posix.join("", ""))
        assertEquals("a/b", posix.join("a", "", "b"))
        assertEquals("../c", posix.relative("/a/b", "/a/c"))
        assertEquals("", posix.relative("/a/b", "/a/b"))
        assertEquals("..\\c", win32.relative("C:\\A\\B", "c:\\a\\c"))

        assertEquals("/tmp/x", posix.toNamespacedPath("/tmp/x"))
        assertEquals("\\\\?\\C:\\tmp\\x", win32.toNamespacedPath("C:\\tmp\\x"))
        assertEquals("\\\\?\\UNC\\srv\\shr\\f", win32.toNamespacedPath("\\\\srv\\shr\\f"))
        assertEquals("\\\\?\\C:\\keep", win32.toNamespacedPath("\\\\?\\C:\\keep"))

        assertEquals(".", posix.dirname(""))
        assertEquals("/a", posix.dirname("/a/b.txt"))
        assertEquals("", posix.basename(""))
        assertEquals("", posix.basename("/"))
        assertEquals("", win32.basename("C:\\"))
        assertEquals("file", posix.basename("/a/file.kt", ".kt"))
        assertEquals(".kt", posix.extname("/a/file.kt"))
        assertEquals("", posix.extname("/a/.gitignore"))
        assertEquals("", posix.extname(".."))

        val parsed = posix.parse("/dir/app.min.js")
        assertEquals(KNodeParsedPath(root = "/", dir = "/dir", base = "app.min.js", ext = ".js", name = "app.min"), parsed)
        assertEquals("/dir/app.min.js", posix.format(parsed))
        assertEquals("app.js", posix.format(KNodeParsedPath(name = "app", ext = ".js")))
        assertEquals("\\root", win32.parse("C:\\root").let { win32.format(it).substringAfter(":") })

        assertTrue(posix.matchesGlob("src/com/App.kt", "src/**/*.kt"))
        assertTrue(posix.matchesGlob("a1.txt", "a?.{txt,md}"))
        assertFalse(posix.matchesGlob("a/b.txt", "a/*.txt"))
        assertTrue(win32.matchesGlob("a\\b.kt", "a/*.kt"))
    }

    @Test
    fun webUrlQuerystringPunycodeAndStringDecoderWork() {
        val urlMod = WebUrlModule()
        val u = urlMod.parseUrl("/v2/users?b=2&a=1&a=3#top", base = "https://user:pass@example.org:8443")
        assertEquals("https://example.org:8443", u.origin)
        assertEquals("https:", u.protocol)
        assertEquals("user", u.username)
        assertEquals("pass", u.password)
        assertEquals("example.org:8443", u.host)
        assertEquals("example.org", u.hostname)
        assertEquals("8443", u.port)
        assertEquals("/v2/users", u.pathname)
        assertEquals("?b=2&a=1&a=3", u.search)
        assertEquals("#top", u.hash)
        assertEquals(u.href, urlMod.format(u))
        assertEquals(u.href, u.toString())

        val sp = u.searchParams
        assertEquals(3, sp.size)
        assertTrue(sp.has("a"))
        assertTrue(sp.has("a", "3"))
        assertFalse(sp.has("a", "9"))
        sp.append("c", "4")
        sp.set("b", "20")
        sp.delete("a", "1")
        assertEquals(listOf("3"), sp.getAll("a"))
        sp.sort()
        assertEquals(listOf("a", "b", "c"), sp.keys())
        assertEquals(listOf("3", "20", "4"), sp.values())
        assertEquals(listOf("a" to "3", "b" to "20", "c" to "4"), sp.entries())
        sp.delete("c")
        assertEquals("a=3&b=20", sp.toString())

        val sp2 = urlMod.createSearchParams("x=1&y=2")
        assertEquals("1", sp2.get("x"))

        val fileUrl = urlMod.pathToFileURL("/tmp/hello world.txt")
        assertEquals("file:", fileUrl.protocol)
        assertEquals("/tmp/hello world.txt", urlMod.fileURLToPath(fileUrl.href))
        assertFailsWith<KNodeException> { urlMod.fileURLToPath("https://example.com/a") }
        assertEquals("", urlMod.domainToASCII(""))
        assertEquals("", urlMod.domainToUnicode(""))
        assertEquals("xn--mnchen-3ya.de", urlMod.domainToASCII("m\u00FCnchen.de"))
        assertEquals("m\u00FCnchen.de", urlMod.domainToUnicode("xn--mnchen-3ya.de"))

        val qs = WebQueryStringModule()
        assertEquals(emptyMap(), qs.parse(""))
        val parsedQs = qs.parse("a+b:1;c:2;d:3", sep = ";", eq = ":", options = KNodeQuerystringOptions(maxKeys = 2))
        assertEquals(mapOf("a b" to listOf("1"), "c" to listOf("2")), parsedQs)
        assertEquals("k=1&k=2", qs.stringify(mapOf("k" to listOf("1", "2"))))
        assertEquals("a%20b", qs.escape("a b"))
        assertEquals("a b", qs.unescape("a%20b"))

        val puny = WebPunycodeModule()
        assertEquals("2.3.1", puny.version)
        val encoded = puny.encode("b\u00FCcher")
        assertEquals("b\u00FCcher", puny.decode(encoded))
        val emoji = "\uD83D\uDE80"
        assertEquals(emoji, puny.decode(puny.encode(emoji)))
        assertFailsWith<KNodeException> { puny.decode("bad!") }

        val sdMod = WebStringDecoderModule()
        val utf16Dec = sdMod.createDecoder(KNodeBufferEncoding.UTF16LE)
        assertEquals("AB", utf16Dec.write(KNodeBuffer.from("AB", KNodeBufferEncoding.UTF16LE)) + utf16Dec.end(null))
        val hexDec = sdMod.createDecoder(KNodeBufferEncoding.HEX)
        assertEquals("4142", hexDec.write(KNodeBuffer.from("AB")) + hexDec.end(KNodeBuffer.EMPTY))
    }

    @OptIn(DelicateCoroutinesApi::class)
    @Test
    fun webAssertModuleAndHelpersCoverAllEqualityAndConversionBranches(): Promise<JsAny?> = GlobalScope.promise {
        WebAssertModule.ok(1)
        WebAssertModule.ok("nonempty")
        assertFailsWith<KNodeAssertionError> { WebAssertModule.ok(0) }
        assertFailsWith<KNodeAssertionError> { WebAssertModule.ok(Double.NaN) }
        assertFailsWith<KNodeAssertionError> { WebAssertModule.ok("") }
        assertFailsWith<KNodeAssertionError> { WebAssertModule.ok(false, "custom") }

        WebAssertModule.equal(1, 1.0)
        WebAssertModule.notEqual(1, 2)
        assertFailsWith<KNodeAssertionError> { WebAssertModule.equal(1, 2) }
        assertFailsWith<KNodeAssertionError> { WebAssertModule.notEqual(1, 1.0) }

        WebAssertModule.strictEqual(Double.NaN, Double.NaN)
        WebAssertModule.strictEqual(Float.NaN, Float.NaN)
        WebAssertModule.notStrictEqual(-0.0, 0.0)
        assertFailsWith<KNodeAssertionError> { WebAssertModule.strictEqual(-0.0, 0.0) }
        assertFailsWith<KNodeAssertionError> { WebAssertModule.notStrictEqual(5, 5) }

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
        assertFailsWith<KNodeAssertionError> { WebAssertModule.deepStrictEqual(intArrayOf(1), intArrayOf(2)) }
        assertFailsWith<KNodeAssertionError> { WebAssertModule.notDeepStrictEqual(listOf(1), listOf(1)) }

        val thrown = WebAssertModule.throws({ error("kaboom") })
        assertEquals("kaboom", thrown.message)
        assertFailsWith<KNodeAssertionError> { WebAssertModule.throws({}) }
        WebAssertModule.doesNotThrow({})
        assertFailsWith<KNodeAssertionError> { WebAssertModule.doesNotThrow({ error("oops") }) }

        WebAssertModule.match("hello123", Regex("\\d+"))
        WebAssertModule.doesNotMatch("hello", Regex("\\d+"))
        assertFailsWith<KNodeAssertionError> { WebAssertModule.match("abc", Regex("\\d+")) }
        assertFailsWith<KNodeAssertionError> { WebAssertModule.doesNotMatch("123", Regex("\\d+")) }
        assertFailsWith<KNodeAssertionError> { WebAssertModule.fail("boom") }

        val rejErr = WebAssertModule.rejects(KNodePromise.reject<Int>(IllegalStateException("rej"))).await()
        assertEquals("rej", rejErr.message)
        assertFailsWith<KNodeAssertionError> {
            WebAssertModule.rejects(KNodePromise.resolve(1)).await()
        }
        WebAssertModule.doesNotReject(KNodePromise.resolve(1)).await()
        assertFailsWith<KNodeAssertionError> {
            WebAssertModule.doesNotReject(KNodePromise.reject<Int>(IllegalStateException("bad"))).await()
        }

        // WebHelpers
        assertNull(WebHelpers.toJsValue(null))
        val rawObj = WebPlatformBridge.newObject()
        assertEquals(rawObj, WebHelpers.toJsValue(WebOpaqueHandle(rawObj)))
        assertEquals("hi", WebPlatformBridge.asString(WebHelpers.toJsValue("hi")))
        assertEquals(true, WebPlatformBridge.asBoolean(WebHelpers.toJsValue(true)))
        assertEquals(7, WebPlatformBridge.asInt(WebHelpers.toJsValue(7)))
        assertEquals(2.5, WebPlatformBridge.asDouble(WebHelpers.toJsValue(2.5)))
        assertEquals(1.5, WebPlatformBridge.asDouble(WebHelpers.toJsValue(1.5f)))
        assertEquals(100.0, WebPlatformBridge.asDouble(WebHelpers.toJsValue(100L)))
        assertEquals(3, WebPlatformBridge.asInt(WebHelpers.toJsValue(3.toShort())))
        assertEquals(4, WebPlatformBridge.asInt(WebHelpers.toJsValue(4.toByte())))
        assertEquals("ok", WebHelpers.toKNodeBufferAny(WebHelpers.toJsValue(KNodeBuffer.from("ok"))).toString())
        assertEquals("ab", WebHelpers.toKNodeBufferAny(WebHelpers.toJsValue("ab".encodeToByteArray())).toString())
        assertEquals(KNodeBuffer.EMPTY, WebHelpers.toKNodeBufferAny(null))
        assertEquals(listOf("x", "y"), WebHelpers.toKotlinStringList(WebHelpers.toJsStringArray(listOf("x", "y"))))
        assertEquals(emptyList(), WebHelpers.toKotlinStringList(null))
        val jsMap = WebHelpers.toJsStringMap(mapOf("a" to "1"))
        assertEquals("1", WebPlatformBridge.asString(WebPlatformBridge.getProp(jsMap, "a")))
        assertEquals(2, WebPlatformBridge.arrayLength(WebHelpers.toJsValue(listOf("a", "b"))!!))
        assertEquals("1", WebPlatformBridge.asString(WebPlatformBridge.getProp(WebHelpers.toJsValue(mapOf("k" to 1))!!, "k")))
        assertEquals("null <Buffer 4142> 5", WebHelpers.formatArgs(arrayOf(null, KNodeBuffer.from("AB"), 5)))
        null
    }
}
