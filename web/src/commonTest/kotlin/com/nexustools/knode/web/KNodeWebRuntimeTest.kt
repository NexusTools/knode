@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.web

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeAssertionError
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.model.KNodeDgramSocketType
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess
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
import kotlin.test.assertTrue

class KNodeWebRuntimeTest {
    @BeforeTest
    fun setUp() {
        KNodeModuleRegistry.clear()
        KNodeWebRuntime.install()
    }

    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun installRegistersAll35ModulesLazilyAndConfiguresBrowserProcess() {
        assertEquals(35, KNodeModuleId.entries.size)
        for (id in KNodeModuleId.entries) {
            assertTrue(KNodeModuleRegistry.isRegistered(id), "Expected ${id.specifier} to be registered")
            assertFalse(KNode.isModuleLoaded(id), "Expected ${id.specifier} to remain unloaded after install()")
        }
        assertTrue(KNodeWebRuntime.isInstalled)
        assertEquals("browser", KNodeProcess.platform)
        assertEquals("/", KNodeProcess.cwd())
        KNodeProcess.chdir("/workspace/src")
        assertEquals("/workspace/src", KNodeProcess.cwd())
        KNodeProcess.chdir("../dist")
        assertEquals("/workspace/dist", KNodeProcess.cwd())
        KNodeProcess.env["KNODE_WEB"] = "1"
        assertEquals("1", KNodeProcess.env["KNODE_WEB"])
        assertTrue(KNodeProcess.hrtimeNanos() >= 0L)
    }

    @Test
    fun pathUrlQuerystringPunycodeUtilAssertAndStreamWorkInBrowserRuntime() {
        assertFalse(KNode.isModuleLoaded(KNodeModuleId.PATH))
        assertEquals("a/b", KNode.path.join("a", "b"))
        assertEquals("a\\b", KNode.path.win32.join("a", "b"))
        assertTrue(KNode.isModuleLoaded(KNodeModuleId.PATH))
        assertFalse(KNode.isModuleLoaded(KNodeModuleId.FS))

        val parsed = KNode.url.parseUrl("https://example.org:8443/v1/items?tag=alpha&tag=beta#frag")
        assertEquals("example.org", parsed.hostname)
        assertEquals("8443", parsed.port)
        assertEquals("/v1/items", parsed.pathname)
        assertEquals(listOf("alpha", "beta"), parsed.searchParams.getAll("tag"))

        val encoder = KNode.util.createTextEncoder()
        val decoder = KNode.util.createTextDecoder()
        val encoded = encoder.encode("knode-web")
        assertEquals("knode-web", decoder.decode(encoded))

        val qs = KNode.querystring.parse("mode=web&n=1&n=2")
        assertEquals(listOf("web"), qs["mode"])
        assertEquals(listOf("1", "2"), qs["n"])

        assertEquals("xn--mnchen-3ya.de", KNode.punycode.toASCII("m\u00FCnchen.de"))
        assertEquals("m\u00FCnchen.de", KNode.punycode.toUnicode("xn--mnchen-3ya.de"))

        val strDec = KNode.stringDecoder.createDecoder(KNodeBufferEncoding.UTF8)
        val rocket = "\uD83D\uDE80".encodeToByteArray()
        assertEquals(
            "\uD83D\uDE80",
            strDec.write(KNodeBuffer.wrap(rocket, 0, 2)) + strDec.write(KNodeBuffer.wrap(rocket, 2, 2))
        )

        KNode.assert.deepStrictEqual(listOf(1, 2, 3), listOf(1, 2, 3))
        assertFailsWith<KNodeAssertionError> {
            KNode.assert.strictEqual("a", "b", "expected mismatch")
        }

        val als = KNode.asyncHooks.createAsyncLocalStorage<String>()
        als.run("req-42") {
            assertEquals("req-42", als.getStore())
        }
        assertEquals(null, als.getStore())

        val seen = mutableListOf<Any?>()
        val sub = KNode.diagnosticsChannel.subscribe("web.test") { msg, _ -> seen.add(msg) }
        KNode.diagnosticsChannel.channel("web.test").publish("ping")
        sub.dispose()
        assertEquals(listOf<Any?>("ping"), seen)
    }

    @Test
    fun webCryptoSyncDigestRandomAndKeyDerivationWork() {
        val sha = KNode.crypto.createHash("sha256").update("hello").digest(KNodeBufferEncoding.HEX)
        assertEquals("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824", sha)

        val hmac = KNode.crypto.createHmac("sha256", KNodeBuffer.from("secret"))
            .update("payload")
            .digest(KNodeBufferEncoding.HEX)
        assertEquals(64, hmac.length)

        val rand = KNode.crypto.randomBytes(16)
        assertEquals(16, rand.length)
        assertEquals(36, KNode.crypto.randomUUID().length)
        assertTrue(KNode.crypto.timingSafeEqual(rand, KNodeBuffer.wrap(rand.toByteArray())))

        val derived = KNode.crypto.pbkdf2Sync(
            password = KNodeBuffer.from("password"),
            salt = KNodeBuffer.from("salt"),
            iterations = 2,
            keylen = 32,
            digest = "sha256"
        )
        assertEquals(32, derived.length)
    }

    @Test
    fun unsupportedBrowserCapabilitiesThrowExplicitExceptionsAndIpHelpersWork() {
        assertEquals(4, KNode.net.isIP("127.0.0.1"))
        assertEquals(6, KNode.net.isIP("2001:db8::1"))
        assertEquals(0, KNode.net.isIP("not-an-ip"))
        assertFalse(KNode.tty.isatty(0))
        assertTrue(KNode.module.isBuiltin("node:fetch"))

        assertFailsWith<KNodeUnsupportedCapabilityException> {
            KNode.net.createServer()
        }
        assertFailsWith<KNodeUnsupportedCapabilityException> {
            KNode.tls.connect(com.nexustools.knode.model.KNodeTlsConnectOptions(host = "example.com", port = 443))
        }
        assertFailsWith<KNodeUnsupportedCapabilityException> {
            KNode.dgram.createSocket(KNodeDgramSocketType.UDP4)
        }
        assertFailsWith<KNodeUnsupportedCapabilityException> {
            KNode.childProcess.spawn("echo", listOf("hi"))
        }
        assertFailsWith<KNodeUnsupportedCapabilityException> {
            KNode.cluster.fork()
        }
        assertFailsWith<KNodeUnsupportedCapabilityException> {
            KNode.http.createServer { _, _ -> }
        }
        assertFailsWith<KNodeUnsupportedCapabilityException> {
            KNode.fs.readFileSync("/demo.txt")
        }
        assertFailsWith<KNodeUnsupportedCapabilityException> {
            KNodeProcess.exit(0)
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    @Test
    fun webStreamsAndPromiseBridgeWorkAsync(): Promise<JsAny?> = GlobalScope.promise {
        val rs = KNode.webstreams.createReadableStream()
        assertFalse(rs.locked)
        val reader = rs.getReader()
        assertTrue(rs.locked)
        reader.cancel().await()

        val micro = WebPromiseBridge.resolved(123).await()
        assertEquals(123, micro)

        val derived = KNode.crypto.pbkdf2(
            password = KNodeBuffer.from("pw"),
            salt = KNodeBuffer.from("salt"),
            iterations = 100,
            keylen = 32,
            digest = "sha256"
        ).await()
        assertEquals(32, derived.length)

        var drainFired = 0
        val drainDisp = KNodeProcess.stdout.onDrain { drainFired++ }
        KNodeProcess.stdout.flush().await()
        assertEquals(1, drainFired)
        drainDisp.dispose()
        KNodeProcess.stdout.flush().await()
        assertEquals(1, drainFired)
        null
    }
}
