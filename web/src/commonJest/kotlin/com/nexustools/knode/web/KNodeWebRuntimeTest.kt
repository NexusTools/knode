package com.nexustools.knode.web

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeAssertionError
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeAsyncHookCallbacks
import com.nexustools.knode.model.KNodeDgramSocketType
import com.nexustools.knode.model.KNodeWorkerOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess

@JestSuite("KNodeWebRuntime")
val knodeWebRuntimeSuite = jestSuite("KNodeWebRuntime") {
    describe("KNodeWebRuntime") {
        beforeEach {
            KNodeModuleRegistry.clear()
            KNodeWebRuntime.install()
        }

        afterEach {
            KNodeModuleRegistry.clear()
        }

        it("installRegistersAll35ModulesLazilyAndConfiguresBrowserProcess") {
            expect(KNodeModuleId.entries.size).toBe(35)
            for (id in KNodeModuleId.entries) {
                expect(KNodeModuleRegistry.isRegistered(id)).toBe(true)
                expect(KNode.isModuleLoaded(id)).toBe(false)
            }
            expect(KNodeWebRuntime.isInstalled).toBe(true)
            expect(KNodeProcess.platform).toBe("browser")
            expect(KNodeProcess.cwd()).toBe("/")
            KNodeProcess.chdir("/workspace/src")
            expect(KNodeProcess.cwd()).toBe("/workspace/src")
            KNodeProcess.chdir("../dist")
            expect(KNodeProcess.cwd()).toBe("/workspace/dist")
            KNodeProcess.env["KNODE_WEB"] = "1"
            expect(KNodeProcess.env["KNODE_WEB"]).toBe("1")
            expect(KNodeProcess.hrtimeNanos()).toBeGreaterThanOrEqual(0L)
        }

        it("pathUrlQuerystringPunycodeUtilAssertAndStreamWorkInBrowserRuntime") {
            expect(KNode.isModuleLoaded(KNodeModuleId.PATH)).toBe(false)
            expect(KNode.path.join("a", "b")).toBe("a/b")
            expect(KNode.path.win32.join("a", "b")).toBe("a\\b")
            expect(KNode.isModuleLoaded(KNodeModuleId.PATH)).toBe(true)
            expect(KNode.isModuleLoaded(KNodeModuleId.FS)).toBe(false)

            val parsed = KNode.url.parseUrl("https://example.org:8443/v1/items?tag=alpha&tag=beta#frag")
            expect(parsed.hostname).toBe("example.org")
            expect(parsed.port).toBe("8443")
            expect(parsed.pathname).toBe("/v1/items")
            expect(parsed.searchParams.getAll("tag")).toEqual(listOf("alpha", "beta"))

            val encoder = KNode.util.createTextEncoder()
            val decoder = KNode.util.createTextDecoder()
            val encoded = encoder.encode("knode-web")
            expect(decoder.decode(encoded)).toBe("knode-web")

            val qs = KNode.querystring.parse("mode=web&n=1&n=2")
            expect(qs["mode"]).toEqual(listOf("web"))
            expect(qs["n"]).toEqual(listOf("1", "2"))

            expect(KNode.punycode.toASCII("m\u00FCnchen.de")).toBe("xn--mnchen-3ya.de")
            expect(KNode.punycode.toUnicode("xn--mnchen-3ya.de")).toBe("m\u00FCnchen.de")

            val strDec = KNode.stringDecoder.createDecoder(KNodeBufferEncoding.UTF8)
            val rocket = "\uD83D\uDE80".encodeToByteArray()
            expect(
                strDec.write(KNodeBuffer.wrap(rocket, 0, 2)) + strDec.write(KNodeBuffer.wrap(rocket, 2, 2))
            ).toBe("\uD83D\uDE80")

            KNode.assert.deepStrictEqual(listOf(1, 2, 3), listOf(1, 2, 3))
            expect {
                KNode.assert.strictEqual("a", "b", "expected mismatch")
            }.toThrow(KNodeAssertionError::class)

            val als = KNode.asyncHooks.createAsyncLocalStorage<String>()
            als.run("req-42") {
                expect(als.getStore()).toBe("req-42")
            }
            expect(als.getStore()).toBeNull()

            val seen = mutableListOf<Any?>()
            val sub = KNode.diagnosticsChannel.subscribe("web.test") { msg, _ -> seen.add(msg) }
            KNode.diagnosticsChannel.channel("web.test").publish("ping")
            sub.dispose()
            expect(seen).toEqual(listOf<Any?>("ping"))
        }

        it("webCryptoSyncDigestRandomAndKeyDerivationWork") {
            val sha = KNode.crypto.createHash("sha256").update("hello").digest(KNodeBufferEncoding.HEX)
            expect(sha).toBe("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824")

            val hmac = KNode.crypto.createHmac("sha256", KNodeBuffer.from("secret"))
                .update("payload")
                .digest(KNodeBufferEncoding.HEX)
            expect(hmac.length).toBe(64)

            val rand = KNode.crypto.randomBytes(16)
            expect(rand.length).toBe(16)
            expect(KNode.crypto.randomUUID().length).toBe(36)
            expect(KNode.crypto.timingSafeEqual(rand, KNodeBuffer.wrap(rand.toByteArray()))).toBe(true)

            val derived = KNode.crypto.pbkdf2Sync(
                password = KNodeBuffer.from("password"),
                salt = KNodeBuffer.from("salt"),
                iterations = 2,
                keylen = 32,
                digest = "sha256"
            )
            expect(derived.length).toBe(32)
        }

        it("unsupportedBrowserCapabilitiesThrowExplicitExceptionsAndIpHelpersWork") {
            expect(KNode.net.isIP("127.0.0.1")).toBe(4)
            expect(KNode.net.isIP("2001:db8::1")).toBe(6)
            expect(KNode.net.isIP("not-an-ip")).toBe(0)
            expect(KNode.tty.isatty(0)).toBe(false)
            expect(KNode.module.isBuiltin("node:fetch")).toBe(true)

            expect {
                KNode.net.createServer()
            }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect {
                KNode.tls.connect(com.nexustools.knode.model.KNodeTlsConnectOptions(host = "example.com", port = 443))
            }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect {
                KNode.dgram.createSocket(KNodeDgramSocketType.UDP4)
            }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect {
                KNode.childProcess.spawn("echo", listOf("hi"))
            }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect {
                KNode.cluster.fork()
            }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect {
                KNode.http.createServer { _, _ -> }
            }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect {
                KNode.fs.readFileSync("/demo.txt")
            }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect {
                KNodeProcess.exit(0)
            }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect {
                KNode.asyncHooks.createHook(KNodeAsyncHookCallbacks())
            }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect {
                KNode.workerThreads.createWorker("worker.js", KNodeWorkerOptions(workerData = "init"))
            }.toThrow(KNodeUnsupportedCapabilityException::class)
        }

        it("webStreamsAndPromiseBridgeWorkAsync") {
            val rs = KNode.webstreams.createReadableStream()
            expect(rs.locked).toBe(false)
            val reader = rs.getReader()
            expect(rs.locked).toBe(true)
            reader.cancel().await()

            val micro = WebPromiseBridge.resolved(123).await()
            expect(micro).toBe(123)

            val derived = KNode.crypto.pbkdf2(
                password = KNodeBuffer.from("pw"),
                salt = KNodeBuffer.from("salt"),
                iterations = 100,
                keylen = 32,
                digest = "sha256"
            ).await()
            expect(derived.length).toBe(32)

            var drainFired = 0
            val drainDisp = KNodeProcess.stdout.onDrain { drainFired++ }
            KNodeProcess.stdout.flush().await()
            expect(drainFired).toBe(1)
            drainDisp.dispose()
            KNodeProcess.stdout.flush().await()
            expect(drainFired).toBe(1)
        }
    }
}
