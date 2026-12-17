@file:OptIn(ExperimentalWasmJsInterop::class, KNodeInternalNativeSpi::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.exception.KNodeAssertionError
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFsMkdirOptions
import com.nexustools.knode.model.KNodeFsReaddirOptions
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeParsedPath
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeInternalNativeSpi
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess
import kotlin.js.ExperimentalWasmJsInterop

@JestSuite("NodeJsBufferBridgeAndDirect")
val nodeJsBufferBridgeAndDirectSuite = jestSuite("NodeJsBufferBridgeAndDirect") {
    describe("NodeJsBufferBridgeAndDirect") {
        beforeEach {
            KNodeModuleRegistry.clear()
            KNodeNodeJsRuntime.install()
        }

        afterEach {
            KNodeModuleRegistry.clear()
        }

        it("roundTripsAll256ByteValuesAndLazyJsBackedHandlesWithCopyOnMutateIsolation") {
            val allBytes = ByteArray(256) { i -> i.toByte() }
            val fullBuf = KNodeBuffer.wrap(allBytes)
            val jsFull = kBufferToJsView(fullBuf)
            val roundTripped = jsViewToKBuffer(jsFull)

            expect(roundTripped.length).toBe(256)
            expect(roundTripped.rawJsHandleOrNull() != null).toBe(true)

            // 0-copy pipeline: pass unmaterialized lazy buffer directly to crypto & zlib
            val directSha = KNode.crypto.createHash("sha256").update(roundTripped).digest(KNodeBufferEncoding.HEX)
            val baselineSha = KNode.crypto.createHash("sha256").update(fullBuf).digest(KNodeBufferEncoding.HEX)
            expect(directSha).toBe(baselineSha)
            expect(roundTripped.rawJsHandleOrNull() != null).toBe(true)

            val gz = KNode.zlib.gzipSync(roundTripped)
            val ungz = KNode.zlib.gunzipSync(gz)
            expect(ungz).toEqual(fullBuf)

            // Subarray on lazy JS-backed buffer round-trips exact slice
            val sub = roundTripped.subarray(128, 256)
            val subBack = jsViewToKBuffer(kBufferToJsView(sub))
            for (i in 0 until 128) {
                expect(subBack[i]).toBe((128 + i).toByte())
            }

            // Copy-on-mutate isolation: mutating Kotlin buffer materializes & does not mutate JS source
            val isolated = jsViewToKBuffer(jsFull)
            val origZero = isolated[0]
            isolated[0] = (origZero.toInt() xor 0xFF).toByte()
            expect(isolated.rawJsHandleOrNull()).toBeNull()
            expect(isolated[0]).toBe((origZero.toInt() xor 0xFF).toByte())

            val freshFromSameJs = jsViewToKBuffer(jsFull)
            expect(freshFromSameJs[0]).toBe(0.toByte())
            for (i in 0 until 256) {
                expect(freshFromSameJs[i]).toBe(i.toByte())
            }

            // Empty buffer & copyJsViewInto edge cases
            val emptyView = bytesToJsView(ByteArray(0), 0, 0)
            expect(jsViewToKBuffer(emptyView)).toEqual(KNodeBuffer.EMPTY)

            val target = KNodeBuffer.alloc(32)
            val copied = copyJsViewInto(jsFull, target, 4, 16)
            expect(copied).toBe(16)
            for (i in 0 until 16) {
                expect(target[4 + i]).toBe(i.toByte())
            }
            expect(copyJsViewInto(jsFull, target, 32, 8)).toBe(0)
        }

        it("exercisesNodeJsDirectFsAndPathAndOsAndCryptoFacades") {
            // Direct Path
            expect(NodeJsDirectPath.sep.isNotEmpty()).toBe(true)
            expect(NodeJsDirectPath.delimiter.isNotEmpty()).toBe(true)
            expect(NodeJsDirectPath.join("a")).toBe("a")
            expect(NodeJsDirectPath.join("a", "b")).toBe(KNode.path.join("a", "b"))
            expect(NodeJsDirectPath.join("a", "b", "c")).toBe(KNode.path.join("a", "b", "c"))
            expect(NodeJsDirectPath.join("a", "b", "c", "d")).toBe(KNode.path.join("a", "b", "c", "d"))
            expect(NodeJsDirectPath.join("a", "b", "c", "d", "e")).toBe(KNode.path.join("a", "b", "c", "d", "e"))
            expect(NodeJsDirectPath.resolve("a")).toBe(KNode.path.resolve("a"))
            expect(NodeJsDirectPath.resolve("a", "b")).toBe(KNode.path.resolve("a", "b"))
            expect(NodeJsDirectPath.resolve("a", "b", "c", "d", "e")).toBe(KNode.path.resolve("a", "b", "c", "d", "e"))
            expect(NodeJsDirectPath.normalize("a/./b")).toBe(KNode.path.normalize("a/./b"))
            expect(NodeJsDirectPath.isAbsolute("/tmp")).toBe(KNode.path.isAbsolute("/tmp"))
            expect(NodeJsDirectPath.relative("/a/b", "/a/b/c")).toBe("c")
            expect(NodeJsDirectPath.dirname("/a/b.kt")).toBe("/a")
            expect(NodeJsDirectPath.basename("/a/b.kt")).toBe("b.kt")
            expect(NodeJsDirectPath.basename("/a/b.kt", ".kt")).toBe("b")
            expect(NodeJsDirectPath.extname("/a/b.kt")).toBe(".kt")
            val parsed = NodeJsDirectPath.parse("/dir/app.kt")
            expect(parsed.name).toBe("app")
            expect(NodeJsDirectPath.format(KNodeParsedPath(dir = "/dir", base = "app.kt"))).toBe(
                KNode.path.format(KNodeParsedPath(dir = "/dir", base = "app.kt"))
            )
            expect(NodeJsDirectPath.matchesGlob("a/b.kt", "a/*.kt")).toBe(true)

            // Direct OS
            expect(NodeJsDirectOs.eol.isNotEmpty()).toBe(true)
            expect(NodeJsDirectOs.devNull.isNotEmpty()).toBe(true)
            expect(NodeJsDirectOs.arch().isNotEmpty()).toBe(true)
            expect(NodeJsDirectOs.platform().isNotEmpty()).toBe(true)
            expect(NodeJsDirectOs.type().isNotEmpty()).toBe(true)
            expect(NodeJsDirectOs.release().isNotEmpty()).toBe(true)
            expect(NodeJsDirectOs.version().isNotEmpty()).toBe(true)
            expect(NodeJsDirectOs.machine().isNotEmpty()).toBe(true)
            val endian = NodeJsDirectOs.endianness()
            expect(endian == KNode.os.endianness()).toBe(true)
            expect(NodeJsDirectOs.hostname().isNotEmpty()).toBe(true)
            expect(NodeJsDirectOs.homedir().isNotEmpty()).toBe(true)
            expect(NodeJsDirectOs.tmpdir().isNotEmpty()).toBe(true)
            expect(NodeJsDirectOs.freemem()).toBeGreaterThan(0L)
            expect(NodeJsDirectOs.totalmem()).toBeGreaterThan(0L)
            expect(NodeJsDirectOs.uptime()).toBeGreaterThan(0.0)
            expect(NodeJsDirectOs.loadavg().size).toBe(3)
            val cpus = NodeJsDirectOs.cpus()
            expect(cpus.isNotEmpty()).toBe(true)
            expect(cpus[0].model.isNotEmpty()).toBe(true)
            expect(NodeJsDirectOs.networkInterfaces().isNotEmpty()).toBe(true)
            expect(NodeJsDirectOs.userInfo().username.isNotEmpty()).toBe(true)

            // Direct Crypto (including String UTF8 & HEX/BASE64/BASE64URL fast paths)
            expect(NodeJsDirectCrypto.getHashes().contains("sha256")).toBe(true)
            expect(NodeJsDirectCrypto.getCiphers().isNotEmpty()).toBe(true)
            val h1 = NodeJsDirectCrypto.createHash("sha256").update("hello", KNodeBufferEncoding.UTF8)
            val h2 = h1.copy()
            expect(h1.digest(KNodeBufferEncoding.HEX)).toBe(
                "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824"
            )
            expect(h2.digest(KNodeBufferEncoding.BASE64)).toBe("LPJNul+wow4m6DsqxbninhsWHlwfp0JecwQzYpOLmCQ=")
            expect(NodeJsDirectCrypto.createHash("sha256").update("hello", KNodeBufferEncoding.UTF8)
                .digest(KNodeBufferEncoding.BASE64URL)).toBe("LPJNul-wow4m6DsqxbninhsWHlwfp0JecwQzYpOLmCQ")
            expect(NodeJsDirectCrypto.createHash("sha256").update("68656c6c6f", KNodeBufferEncoding.HEX)
                .digest(KNodeBufferEncoding.LATIN1).length).toBe(32)

            val hmac = NodeJsDirectCrypto.createHmac("sha256", KNodeBuffer.from("key"))
            expect(hmac.update("msg").digest(KNodeBufferEncoding.HEX).length).toBe(64)
            expect(NodeJsDirectCrypto.createHmac("sha256", KNodeBuffer.from("key"))
                .update("6d7367", KNodeBufferEncoding.HEX).digest(KNodeBufferEncoding.BASE64).isNotEmpty()).toBe(true)

            expect(NodeJsDirectCrypto.randomBytes(12).length).toBe(12)
            expect(NodeJsDirectCrypto.randomBytesAsync(12).await().length).toBe(12)
            val rInt = NodeJsDirectCrypto.randomInt(10, 20)
            expect(rInt >= 10 && rInt < 20).toBe(true)
            expect(NodeJsDirectCrypto.randomUUID().length).toBe(36)
            expect(NodeJsDirectCrypto.timingSafeEqual(KNodeBuffer.from("ab"), KNodeBuffer.from("ab"))).toBe(true)
            expect(NodeJsDirectCrypto.pbkdf2Sync(KNodeBuffer.from("pw"), KNodeBuffer.from("s"), 100, 16, "sha256").length).toBe(16)
            expect(NodeJsDirectCrypto.hkdfSync("sha256", KNodeBuffer.from("ikm"), KNodeBuffer.from("salt"), KNodeBuffer.from("info"), 16).length).toBe(16)

            // Direct FS
            val dir = NodeJsDirectFs.mkdtempSync(NodeJsDirectPath.join(NodeJsDirectOs.tmpdir(), "knode-direct-"))
            try {
                val subDir = NodeJsDirectPath.join(dir, "nested", "leaf")
                NodeJsDirectFs.mkdirSync(subDir, KNodeFsMkdirOptions(recursive = true))
                val file = NodeJsDirectPath.join(subDir, "data.txt")
                NodeJsDirectFs.writeTextFileSync(file, "hello-direct")
                expect(NodeJsDirectFs.existsSync(file)).toBe(true)
                expect(NodeJsDirectFs.readTextFileSync(file)).toBe("hello-direct")
                expect(NodeJsDirectFs.readTextFileSync(file, KNodeBufferEncoding.LATIN1)).toBe("hello-direct")

                NodeJsDirectFs.writeTextFileSync(file, "6162", KNodeBufferEncoding.HEX)
                expect(NodeJsDirectFs.readTextFileSync(file)).toBe("ab")

                val bin = ByteArray(256) { it.toByte() }
                NodeJsDirectFs.writeFileSync(file, KNodeBuffer.wrap(bin))
                NodeJsDirectFs.appendFileSync(file, KNodeBuffer.from("!"))
                val readAll = NodeJsDirectFs.readFileSync(file)
                expect(readAll.length).toBe(257)
                expect(readAll[256]).toBe('!'.code.toByte())

                val st = NodeJsDirectFs.statSync(file)
                expect(st.isFile).toBe(true)
                expect(st.size).toBe(257L)
                expect(NodeJsDirectFs.lstatSync(file).isFile).toBe(true)
                expect(NodeJsDirectFs.readdirSync(subDir, KNodeFsReaddirOptions())).toEqual(listOf("data.txt"))

                // Sync fd readSync / writeSync (with & without position)
                val fd = NodeJsDirectFs.openSync(file, "r+")
                try {
                    val patch = KNodeBuffer.from("XYZ")
                    expect(NodeJsDirectFs.writeSync(fd, patch, 0, 3, 10L)).toBe(3)
                    expect(NodeJsDirectFs.writeSync(fd, patch, 0, 3, 13L)).toBe(3)

                    val recv = KNodeBuffer.alloc(16)
                    expect(NodeJsDirectFs.readSync(fd, recv, 2, 6, 10L)).toBe(6)
                    expect(recv.toString(KNodeBufferEncoding.UTF8, 2, 8)).toBe("XYZXYZ")

                    expect(NodeJsDirectFs.writeSync(fd, patch, 0, 3, null)).toBe(3)
                    val head = KNodeBuffer.alloc(3)
                    expect(NodeJsDirectFs.readSync(fd, head, 0, 3, 0L)).toBe(3)
                    expect(head.toString(KNodeBufferEncoding.UTF8)).toBe("XYZ")

                    val recv2 = KNodeBuffer.alloc(4)
                    expect(NodeJsDirectFs.readSync(fd, recv2, 0, 3, null)).toBe(3)
                    expect(recv2[0]).toBe(3.toByte())
                } finally {
                    NodeJsDirectFs.closeSync(fd)
                }

                // Async Direct FS
                val asyncFile = NodeJsDirectPath.join(dir, "async.txt")
                NodeJsDirectFs.writeTextFile(asyncFile, "async-utf8").await()
                expect(NodeJsDirectFs.readTextFile(asyncFile).await()).toBe("async-utf8")
                expect(NodeJsDirectFs.readTextFile(asyncFile, KNodeBufferEncoding.LATIN1).await()).toBe("async-utf8")
                NodeJsDirectFs.writeTextFile(asyncFile, "6f6b", KNodeBufferEncoding.HEX).await()
                expect(NodeJsDirectFs.readFile(asyncFile).await().toString()).toBe("ok")

                NodeJsDirectFs.unlinkSync(asyncFile)
                expect(NodeJsDirectFs.existsSync(asyncFile)).toBe(false)
            } finally {
                NodeJsDirectFs.rmSync(dir, KNodeFsRmOptions(recursive = true, force = true))
            }
        }

        it("exercisesNodeJsDirectNetLoopbackAndErrorMappingAndProcessBackend") {
            expect(NodeJsDirectNet.isIP("127.0.0.1")).toBe(4)
            expect(NodeJsDirectNet.isIPv4("127.0.0.1")).toBe(true)
            expect(NodeJsDirectNet.isIPv6("::1")).toBe(true)

            val received = KNodePromise.withResolvers<String>(KNodeEventLoop.default)
            val server = NodeJsDirectNet.createServer { sock ->
                sock.onData { buf ->
                    sock.end(buf)
                }
            }
            val listening = KNodePromise.withResolvers<Int>(KNodeEventLoop.default)
            server.listen(0, "127.0.0.1") {
                listening.resolve(server.address()!!.port)
            }
            val port = listening.promise.await()

            val client = NodeJsDirectNet.connect(port, "127.0.0.1") {
                // connected
            }
            client.onData { chunk ->
                received.resolve(chunk.toString())
            }
            client.write("ping-direct")
            expect(received.promise.await()).toBe("ping-direct")
            client.closeSocket().await()
            server.close().await()

            // Also test connect(options)
            val server2 = NodeJsDirectNet.createServer { sock -> sock.end() }
            val listen2 = KNodePromise.withResolvers<Int>(KNodeEventLoop.default)
            server2.listen(0, "127.0.0.1") { listen2.resolve(server2.address()!!.port) }
            val port2 = listen2.promise.await()
            val closed2 = KNodePromise.withResolvers<Unit>(KNodeEventLoop.default)
            val client2 = NodeJsDirectNet.connect(
                KNodeNetConnectOptions(port = port2, host = "127.0.0.1", noDelay = true, keepAlive = true, timeoutMs = 5000L)
            )
            client2.onClose { closed2.resolve(Unit) }
            closed2.promise.await()
            server2.close().await()

            // Error mapping: ENOENT -> KNodeSystemException
            var sysErr: KNodeSystemException? = null
            try {
                NodeJsDirectFs.readFileSync("/__nonexistent_knode_path_xyz__")
            } catch (e: KNodeSystemException) {
                sysErr = e
            }
            expect(sysErr != null).toBe(true)
            expect(sysErr!!.code).toBe("ENOENT")
            expect(sysErr.syscall.isNotEmpty()).toBe(true)

            // Error mapping: AbortError -> KNodeAbortError
            val ac = KNodeAbortController()
            ac.abort(KNodeAbortError("cancelled"))
            var abortErr: KNodeAbortError? = null
            try {
                KNode.timers.setTimeoutPromise(5000L, ac.signal).await()
            } catch (e: KNodeAbortError) {
                abortErr = e
            }
            expect(abortErr != null).toBe(true)

            // Error mapping: Generic JS error -> KNodeException
            var vmErr: KNodeException? = null
            try {
                KNode.vm.runInNewContext("{{{invalid")
            } catch (e: KNodeException) {
                vmErr = e
            }
            expect(vmErr != null).toBe(true)

            // toJsError + mapJsFailure round-trip
            val jsSysErr = toJsError(KNodeSystemException(code = "EACCES", errno = -13, syscall = "open", path = "/a", dest = "/b", message = "denied"))
            val mappedSys = mapJsFailure(jsSysErr) as KNodeSystemException
            expect(mappedSys.code).toBe("EACCES")
            expect(mappedSys.errno).toBe(-13)
            expect(mappedSys.syscall).toBe("open")
            expect(mappedSys.path).toBe("/a")
            expect(mappedSys.dest).toBe("/b")
            expect(mapJsFailure(null, "fallback").message).toBe("fallback")

            // ProcessBackend & EventLoopHook
            expect(KNodeProcess.ppid).toBeGreaterThan(-1)
            expect(KNodeProcess.platform.isNotEmpty()).toBe(true)
            expect(KNodeProcess.arch.isNotEmpty()).toBe(true)
            expect(KNodeProcess.argv.isNotEmpty()).toBe(true)
            expect(KNodeProcess.execPath.isNotEmpty()).toBe(true)
            expect(KNodeProcess.env.isNotEmpty()).toBe(true)
            KNodeProcess.env["KNODE_TEST_ENV_VAR"] = "val123"
            expect(KNodeProcess.env["KNODE_TEST_ENV_VAR"]).toBe("val123")
            expect(KNodeNodeJsRuntime.processBackend.getEnv("KNODE_TEST_ENV_VAR")).toBe("val123")
            KNodeProcess.env.remove("KNODE_TEST_ENV_VAR")
            expect(KNodeProcess.env["KNODE_TEST_ENV_VAR"]).toBeNull()
            KNodeNodeJsRuntime.processBackend.setEnv("KNODE_TEST_ENV_VAR", "val456")
            expect(KNodeNodeJsRuntime.processBackend.envSnapshot()["KNODE_TEST_ENV_VAR"]).toBe("val456")
            KNodeNodeJsRuntime.processBackend.unsetEnv("KNODE_TEST_ENV_VAR")
            expect(KNodeNodeJsRuntime.processBackend.getEnv("KNODE_TEST_ENV_VAR")).toBeNull()

            val hook = KNodeNodeJsRuntime.eventLoopHook
            expect(hook.currentTimeMillis()).toBeGreaterThan(0L)
            expect(hook.monotonicNanos()).toBeGreaterThan(0L)
            hook.wakeUp()
            val customLoop = KNodeNodeJsRuntime.createEventLoop()
            expect(customLoop.isRunning).toBe(false)
            expect(KNode.isModuleLoaded(KNodeModuleId.TTY)).toBe(false)
        }
    }
}
