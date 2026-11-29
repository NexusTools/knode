@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeAssertionError
import com.nexustools.knode.model.KNodeFsRmOptions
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

class KNodeNodeJsRuntimeTest {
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
    fun installRegistersAll35ModulesLazilyWithoutLoadingAny() {
        assertEquals(35, KNodeModuleId.entries.size)
        for (id in KNodeModuleId.entries) {
            assertTrue(KNodeModuleRegistry.isRegistered(id), "Expected ${id.specifier} to be registered")
            assertFalse(KNode.isModuleLoaded(id), "Expected ${id.specifier} to stay unloaded after install()")
        }
        assertTrue(KNodeNodeJsRuntime.isInstalled)
        assertTrue(KNodeProcess.pid > 0)
        assertTrue(KNodeProcess.cwd().isNotEmpty())
        assertTrue(KNodeProcess.hrtimeNanos() > 0L)
        assertTrue(KNodeProcess.memoryUsage().rss > 0L)
    }

    @Test
    fun accessingPathInvokesRealNodePathWhileFsAndCryptoStayUnloaded() {
        assertFalse(KNode.isModuleLoaded(KNodeModuleId.PATH))
        assertFalse(KNode.isModuleLoaded(KNodeModuleId.FS))
        assertFalse(KNode.isModuleLoaded(KNodeModuleId.CRYPTO))

        val joined = KNode.path.join("a", "b")
        assertEquals("a${KNode.path.sep}b", joined)
        assertEquals("a/b", KNode.path.posix.join("a", "b"))
        assertEquals("a\\b", KNode.path.win32.join("a", "b"))
        assertTrue(KNode.path.matchesGlob("src/main.kt", "src/*.kt"))

        assertTrue(KNode.isModuleLoaded(KNodeModuleId.PATH))
        assertFalse(KNode.isModuleLoaded(KNodeModuleId.FS))
        assertFalse(KNode.isModuleLoaded(KNodeModuleId.CRYPTO))
    }

    @Test
    fun nodeBuiltinsDelegateOneToOneForSyncApis() {
        val osMod = KNode.os
        assertTrue(osMod.platform().isNotEmpty())
        assertTrue(osMod.cpus().isNotEmpty())
        assertTrue(osMod.tmpdir().isNotEmpty())

        val parsedUrl = KNode.url.parseUrl("https://example.com:8443/docs/api?lang=kt&mode=node#top")
        assertEquals("example.com", parsedUrl.hostname)
        assertEquals("8443", parsedUrl.port)
        assertEquals("/docs/api", parsedUrl.pathname)
        assertEquals("kt", parsedUrl.searchParams.get("lang"))
        assertEquals("node", parsedUrl.searchParams.get("mode"))

        val qs = KNode.querystring.parse("k=1&k=2&v=ok")
        assertEquals(listOf("1", "2"), qs["k"])
        assertEquals(listOf("ok"), qs["v"])

        val encoder = KNode.util.createTextEncoder()
        val decoder = KNode.util.createTextDecoder()
        val encoded = encoder.encode("knode-node")
        assertEquals("knode-node", decoder.decode(encoded))
        assertEquals("knode-26", KNode.util.format("%s-%d", "knode", 26))
        assertEquals("red", KNode.util.stripVTControlCharacters("\u001B[31mred\u001B[39m"))

        val strDec = KNode.stringDecoder.createDecoder(KNodeBufferEncoding.UTF8)
        val rocketBytes = "\uD83D\uDE80".encodeToByteArray()
        val part1 = strDec.write(KNodeBuffer.wrap(rocketBytes, 0, 2))
        val part2 = strDec.write(KNodeBuffer.wrap(rocketBytes, 2, 2))
        assertEquals("\uD83D\uDE80", part1 + part2)

        val sha = KNode.crypto.createHash("sha256").update("hello").digest(KNodeBufferEncoding.HEX)
        assertEquals("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824", sha)
        assertEquals(16, KNode.crypto.randomBytes(16).length)
        assertEquals(36, KNode.crypto.randomUUID().length)
        assertTrue(KNode.crypto.timingSafeEqual(KNodeBuffer.from("abc"), KNodeBuffer.from("abc")))

        val payload = KNodeBuffer.from("Hello real Node.js zlib! ".repeat(8))
        val gz = KNode.zlib.gzipSync(payload)
        assertEquals(payload, KNode.zlib.gunzipSync(gz))
        val br = KNode.zlib.brotliCompressSync(payload)
        assertEquals(payload, KNode.zlib.brotliDecompressSync(br))

        KNode.assert.strictEqual(10, 10)
        assertFailsWith<KNodeAssertionError> {
            KNode.assert.strictEqual(10, 20, "mismatch")
        }

        val tmpBase = KNode.path.join(osMod.tmpdir(), "knode-nodejs-test-")
        val tempDir = KNode.fs.mkdtempSync(tmpBase)
        try {
            val filePath = KNode.path.join(tempDir, "sample.txt")
            KNode.fs.writeTextFileSync(filePath, "real-node-fs")
            assertTrue(KNode.fs.existsSync(filePath))
            assertEquals("real-node-fs", KNode.fs.readTextFileSync(filePath))
            val stats = KNode.fs.statSync(filePath)
            assertTrue(stats.isFile)
            assertEquals(12L, stats.size)
            assertEquals(listOf("sample.txt"), KNode.fs.readdirSync(tempDir))
        } finally {
            KNode.fs.rmSync(tempDir, KNodeFsRmOptions(recursive = true, force = true))
        }

        val vmRes = KNode.vm.runInNewContext("x + 2", mapOf("x" to 40)) as Double
        assertEquals(42.0, vmRes)
        assertTrue(KNode.v8.getHeapStatistics().totalHeapSize > 0L)
        assertTrue(KNode.module.isBuiltin("node:fs"))
    }

    @OptIn(DelicateCoroutinesApi::class)
    @Test
    fun asyncFsCryptoZlibTimersAndWebStreamsWorkOnRealNodeJs(): Promise<JsAny?> = GlobalScope.promise {
        val osMod = KNode.os
        val tmpDir = KNode.fs.mkdtemp(KNode.path.join(osMod.tmpdir(), "knode-nodejs-async-")).await()
        try {
            val file = KNode.path.join(tmpDir, "async.bin")
            val data = KNodeBuffer.from("async-payload-12345")
            KNode.fs.writeFile(file, data).await()
            val readBack = KNode.fs.readFile(file).await()
            assertEquals(data, readBack)

            val gz = KNode.zlib.gzip(data).await()
            val ungz = KNode.zlib.gunzip(gz).await()
            assertEquals(data, ungz)

            val derived = KNode.crypto.pbkdf2(
                password = KNodeBuffer.from("secret"),
                salt = KNodeBuffer.from("salt"),
                iterations = 1000,
                keylen = 32,
                digest = "sha256"
            ).await()
            assertEquals(32, derived.length)

            KNode.timers.setTimeoutPromise(1L).await()

            val rs = KNode.webstreams.createReadableStream()
            assertFalse(rs.locked)
            val reader = rs.getReader()
            assertTrue(rs.locked)
            reader.cancel().await()
        } finally {
            KNode.fs.rm(tmpDir, KNodeFsRmOptions(recursive = true, force = true)).await()
        }
        null
    }
}
