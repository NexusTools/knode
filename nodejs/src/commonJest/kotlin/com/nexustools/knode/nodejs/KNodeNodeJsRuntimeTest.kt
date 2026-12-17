package com.nexustools.knode.nodejs

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeAssertionError
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess

@JestSuite("KNodeNodeJsRuntime")
val knodeNodeJsRuntimeSuite = jestSuite("KNodeNodeJsRuntime") {
    describe("KNodeNodeJsRuntime") {
        beforeEach {
            KNodeModuleRegistry.clear()
            KNodeNodeJsRuntime.install()
        }

        afterEach {
            KNodeModuleRegistry.clear()
        }

        it("installRegistersAll35ModulesLazilyWithoutLoadingAny") {
            expect(KNodeModuleId.entries.size).toBe(35)
            for (id in KNodeModuleId.entries) {
                expect(KNodeModuleRegistry.isRegistered(id)).toBe(true)
                expect(KNode.isModuleLoaded(id)).toBe(false)
            }
            expect(KNodeNodeJsRuntime.isInstalled).toBe(true)
            expect(KNodeProcess.pid).toBeGreaterThan(0)
            expect(KNodeProcess.cwd().isNotEmpty()).toBe(true)
            expect(KNodeProcess.hrtimeNanos()).toBeGreaterThan(0L)
            expect(KNodeProcess.memoryUsage().rss).toBeGreaterThan(0L)
        }

        it("accessingPathInvokesRealNodePathWhileFsAndCryptoStayUnloaded") {
            expect(KNode.isModuleLoaded(KNodeModuleId.PATH)).toBe(false)
            expect(KNode.isModuleLoaded(KNodeModuleId.FS)).toBe(false)
            expect(KNode.isModuleLoaded(KNodeModuleId.CRYPTO)).toBe(false)

            val joined = KNode.path.join("a", "b")
            expect(joined).toBe("a${KNode.path.sep}b")
            expect(KNode.path.posix.join("a", "b")).toBe("a/b")
            expect(KNode.path.win32.join("a", "b")).toBe("a\\b")
            expect(KNode.path.matchesGlob("src/main.kt", "src/*.kt")).toBe(true)

            expect(KNode.isModuleLoaded(KNodeModuleId.PATH)).toBe(true)
            expect(KNode.isModuleLoaded(KNodeModuleId.FS)).toBe(false)
            expect(KNode.isModuleLoaded(KNodeModuleId.CRYPTO)).toBe(false)
        }

        it("nodeBuiltinsDelegateOneToOneForSyncApis") {
            val osMod = KNode.os
            expect(osMod.platform().isNotEmpty()).toBe(true)
            expect(osMod.cpus().isNotEmpty()).toBe(true)
            expect(osMod.tmpdir().isNotEmpty()).toBe(true)

            val parsedUrl = KNode.url.parseUrl("https://example.com:8443/docs/api?lang=kt&mode=node#top")
            expect(parsedUrl.hostname).toBe("example.com")
            expect(parsedUrl.port).toBe("8443")
            expect(parsedUrl.pathname).toBe("/docs/api")
            expect(parsedUrl.searchParams.get("lang")).toBe("kt")
            expect(parsedUrl.searchParams.get("mode")).toBe("node")

            val qs = KNode.querystring.parse("k=1&k=2&v=ok")
            expect(qs["k"]).toEqual(listOf("1", "2"))
            expect(qs["v"]).toEqual(listOf("ok"))

            val encoder = KNode.util.createTextEncoder()
            val decoder = KNode.util.createTextDecoder()
            val encoded = encoder.encode("knode-node")
            expect(decoder.decode(encoded)).toBe("knode-node")
            expect(KNode.util.format("%s-%d", "knode", 26)).toBe("knode-26")
            expect(KNode.util.stripVTControlCharacters("\u001B[31mred\u001B[39m")).toBe("red")

            val strDec = KNode.stringDecoder.createDecoder(KNodeBufferEncoding.UTF8)
            val rocketBytes = "\uD83D\uDE80".encodeToByteArray()
            val part1 = strDec.write(KNodeBuffer.wrap(rocketBytes, 0, 2))
            val part2 = strDec.write(KNodeBuffer.wrap(rocketBytes, 2, 2))
            expect(part1 + part2).toBe("\uD83D\uDE80")

            val sha = KNode.crypto.createHash("sha256").update("hello").digest(KNodeBufferEncoding.HEX)
            expect(sha).toBe("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824")
            expect(KNode.crypto.randomBytes(16).length).toBe(16)
            expect(KNode.crypto.randomUUID().length).toBe(36)
            expect(KNode.crypto.timingSafeEqual(KNodeBuffer.from("abc"), KNodeBuffer.from("abc"))).toBe(true)

            val payload = KNodeBuffer.from("Hello real Node.js zlib! ".repeat(8))
            val gz = KNode.zlib.gzipSync(payload)
            expect(KNode.zlib.gunzipSync(gz)).toEqual(payload)
            val br = KNode.zlib.brotliCompressSync(payload)
            expect(KNode.zlib.brotliDecompressSync(br)).toEqual(payload)

            KNode.assert.strictEqual(10, 10)
            expect {
                KNode.assert.strictEqual(10, 20, "mismatch")
            }.toThrow(KNodeAssertionError::class)

            val tmpBase = KNode.path.join(osMod.tmpdir(), "knode-nodejs-test-")
            val tempDir = KNode.fs.mkdtempSync(tmpBase)
            try {
                val filePath = KNode.path.join(tempDir, "sample.txt")
                KNode.fs.writeTextFileSync(filePath, "real-node-fs")
                expect(KNode.fs.existsSync(filePath)).toBe(true)
                expect(KNode.fs.readTextFileSync(filePath)).toBe("real-node-fs")
                val stats = KNode.fs.statSync(filePath)
                expect(stats.isFile).toBe(true)
                expect(stats.size).toBe(12L)
                expect(KNode.fs.readdirSync(tempDir)).toEqual(listOf("sample.txt"))
            } finally {
                KNode.fs.rmSync(tempDir, KNodeFsRmOptions(recursive = true, force = true))
            }

            val vmRes = KNode.vm.runInNewContext("x + 2", mapOf("x" to 40)) as Double
            expect(vmRes).toBe(42.0)
            expect(KNode.v8.getHeapStatistics().totalHeapSize).toBeGreaterThan(0L)
            expect(KNode.module.isBuiltin("node:fs")).toBe(true)
        }

        it("asyncFsCryptoZlibTimersAndWebStreamsWorkOnRealNodeJs") {
            val osMod = KNode.os
            val tmpDir = KNode.fs.mkdtemp(KNode.path.join(osMod.tmpdir(), "knode-nodejs-async-")).await()
            try {
                val file = KNode.path.join(tmpDir, "async.bin")
                val data = KNodeBuffer.from("async-payload-12345")
                KNode.fs.writeFile(file, data).await()
                val readBack = KNode.fs.readFile(file).await()
                expect(readBack).toEqual(data)

                val gz = KNode.zlib.gzip(data).await()
                val ungz = KNode.zlib.gunzip(gz).await()
                expect(ungz).toEqual(data)

                val derived = KNode.crypto.pbkdf2(
                    password = KNodeBuffer.from("secret"),
                    salt = KNodeBuffer.from("salt"),
                    iterations = 1000,
                    keylen = 32,
                    digest = "sha256"
                ).await()
                expect(derived.length).toBe(32)

                KNode.timers.setTimeoutPromise(1L).await()

                val als = KNode.asyncHooks.createAsyncLocalStorage<String>()
                var observedInsideTimer: String? = null
                als.run("als-ctx-1") {
                    expect(als.getStore()).toBe("als-ctx-1")
                    KNode.timers.setTimeoutPromise(1L).then {
                        observedInsideTimer = als.getStore()
                    }
                }
                KNode.timers.setTimeoutPromise(10L).await()
                expect(observedInsideTimer).toBe("als-ctx-1")
                expect(als.getStore()).toBeNull()

                val rs = KNode.webstreams.createReadableStream()
                expect(rs.locked).toBe(false)
                val reader = rs.getReader()
                expect(rs.locked).toBe(true)
                reader.cancel().await()
            } finally {
                KNode.fs.rm(tmpDir, KNodeFsRmOptions(recursive = true, force = true)).await()
            }
        }
    }
}
