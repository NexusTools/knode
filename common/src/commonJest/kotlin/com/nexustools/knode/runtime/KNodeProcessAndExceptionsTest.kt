package com.nexustools.knode.runtime

import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.exception.KNodeAssertionError
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeParsedPath
import com.nexustools.knode.promise.KNodePromise
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

private class FakePathModule : KNodePathModule {
    override val sep: String = "/"
    override val delimiter: String = ":"
    override val posix: KNodePathModule get() = this
    override val win32: KNodePathModule get() = this
    override fun resolve(vararg paths: String): String = ""
    override fun normalize(path: String): String = path
    override fun isAbsolute(path: String): Boolean = path.startsWith("/")
    override fun join(vararg paths: String): String = paths.joinToString("/")
    override fun relative(from: String, to: String): String = to
    override fun toNamespacedPath(path: String): String = path
    override fun dirname(path: String): String = ""
    override fun basename(path: String, suffix: String?): String = path
    override fun extname(path: String): String = ""
    override fun parse(path: String): KNodeParsedPath = KNodeParsedPath()
    override fun format(pathObject: KNodeParsedPath): String = ""
    override fun matchesGlob(path: String, pattern: String): Boolean = false
}

private class TestProcessExitException(val code: Int) : RuntimeException("exit:$code")

@JestSuite("KNodeProcessAndExceptions")
val knodeProcessAndExceptionsSuite = jestSuite("KNodeProcessAndExceptions") {
    describe("KNodeProcessAndExceptions") {
        afterEach {
            KNodeProcess.resetBackend()
            KNodeProcess.exitCode = null
            KNodeModuleRegistry.clear()
        }

        it("exceptionTypesFormatDiagnosticsProperly") {
            val generated = KNodeAssertionError(operator = "===", actual = 1, expected = 2)
            expect(generated.code).toBe("ERR_ASSERTION")
            expect(generated.generatedMessage).toBe(true)
            expect(generated.operator).toBe("===")
            expect(generated.actual).toBe(1)
            expect(generated.expected).toBe(2)
            expect(generated.message).toContain("actual=1, expected=2")

            val custom = KNodeAssertionError(message = "custom failure")
            expect(custom.generatedMessage).toBe(false)
            expect(custom.message).toBe("custom failure")

            val sysNoPath = KNodeSystemException("EPIPE", -32, "write")
            expect(sysNoPath.code).toBe("EPIPE")
            expect(sysNoPath.errno).toBe(-32)
            expect(sysNoPath.syscall).toBe("write")
            expect(sysNoPath.message).toBe("EPIPE: write (errno=-32)")

            val sysWithDest = KNodeSystemException("EXDEV", -18, "rename", path = "/a", dest = "/b")
            expect(sysWithDest.message).toContain("'/a' -> '/b'")

            val abortErr = KNodeAbortError()
            expect(abortErr.code).toBe("ABORT_ERR")
        }

        it("moduleRegistryFastPathCachesAndResets") {
            var creations = 0
            KNodeModuleRegistry.registerFactory(KNodeModuleId.PATH) {
                creations++
                FakePathModule()
            }
            expect(KNodeModuleRegistry.isLoaded(KNodeModuleId.PATH)).toBe(false)
            expect(KNodeModuleRegistry.getFastOrNull(KNodeModuleId.PATH)).toBeNull()
            val first = KNodeModuleRegistry.getFastOrLoad(KNodeModuleId.PATH)
            expect(KNodeModuleRegistry.isLoaded(KNodeModuleId.PATH)).toBe(true)
            val second = KNodeModuleRegistry.getFastOrLoad(KNodeModuleId.PATH)
            expect(second).toBe(first)
            expect(creations).toBe(1)

            KNodeModuleRegistry.registerFactory(KNodeModuleId.PATH) {
                creations++
                FakePathModule()
            }
            expect(KNodeModuleRegistry.isLoaded(KNodeModuleId.PATH)).toBe(false)
            KNodeModuleRegistry.getFastOrLoad(KNodeModuleId.PATH)
            expect(creations).toBe(2)

            KNodeModuleRegistry.clear()
            expect(KNodeModuleRegistry.isLoaded(KNodeModuleId.PATH)).toBe(false)
            expect(KNodeModuleRegistry.isRegistered(KNodeModuleId.PATH)).toBe(false)
        }

        it("processDefaultAndCustomBackendCoverEnvStdioAndLifecycle") {
            KNodeProcess.resetBackend()
            expect(KNodeProcess.version).toBe("v20.18.0")
            expect(KNodeProcess.versions["node"]).toBe("20.18.0")
            KNodeProcess.title = "knode-test"
            expect(KNodeProcess.title).toBe("knode-test")
            expect(KNodeProcess.eventLoop).toBe(KNodeEventLoop.default)

            expect(KNodeProcess.pid).toBe(1)
            expect(KNodeProcess.ppid).toBe(0)
            expect(KNodeProcess.platform).toBe("unknown")
            expect(KNodeProcess.arch).toBe("unknown")
            expect(KNodeProcess.argv).toEqual(emptyList<String>())
            expect(KNodeProcess.execPath).toBe("")
            expect(KNodeProcess.argv0).toBe("")
            expect(KNodeProcess.execArgv).toEqual(emptyList<String>())
            expect(KNodeProcess.cwd()).toBe("/")
            KNodeProcess.chdir("/tmp/demo")
            expect(KNodeProcess.cwd()).toBe("/tmp/demo")

            KNodeProcess.env.clear()
            KNodeProcess.env["A"] = "1"
            KNodeProcess.env["B"] = "2"
            expect(KNodeProcess.env["A"]).toBe("1")
            val entry = KNodeProcess.env.entries.first { it.key == "A" }
            expect(entry.setValue("10")).toBe("1")
            expect(KNodeProcess.env["A"]).toBe("10")
            expect(KNodeProcess.env.remove("B")).toBe("2")
            expect(KNodeProcess.env["B"]).toBeNull()
            KNodeProcess.env.clear()
            expect(KNodeProcess.env.isEmpty()).toBe(true)

            val t0 = KNodeProcess.hrtime()
            val delta = KNodeProcess.hrtime(t0)
            expect(delta).toBeGreaterThanOrEqual(0L)
            expect(KNodeProcess.uptimeSeconds()).toBeGreaterThanOrEqual(0.0)
            expect(KNodeProcess.memoryUsage().rss).toBe(0L)

            expect { KNodeProcess.stdin.pause() }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { KNodeProcess.stdout.write(KNodeBuffer.from("x")) }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { KNodeProcess.stderr.flush() }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { KNodeProcess.exit(1) }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { KNodeProcess.abort() }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { KNodeProcess.kill(1) }.toThrow(KNodeUnsupportedCapabilityException::class)

            KNodeModuleRegistry.registerFactory(KNodeModuleId.PATH) { FakePathModule() }
            expect(KNodeProcess.getBuiltinModule("node:path") is FakePathModule).toBe(true)

            val customBackend = object : KNodeProcessBackend {
                private val envMap = linkedMapOf("K" to "V")
                private var dir = "/app"
                override val pid: Int = 777
                override val ppid: Int = 100
                override val platform: String = "testos"
                override val arch: String = "x64"
                override val argv: List<String> = listOf("/bin/knode", "app.js")
                override val execPath: String = "/bin/knode"
                override val execArgv: List<String> = listOf("--flag")
                override val stdin = null
                override val stdout: KNodeWritable? = null
                override val stderr: KNodeWritable? = null
                override fun cwd(): String = dir
                override fun chdir(directory: String) { dir = directory }
                override fun envSnapshot(): Map<String, String> = envMap.toMap()
                override fun getEnv(name: String): String? = envMap[name]
                override fun setEnv(name: String, value: String) { envMap[name] = value }
                override fun unsetEnv(name: String) { envMap.remove(name) }
                override fun memoryUsage(): KNodeMemoryUsage = KNodeMemoryUsage(10L, 20L, 5L)
                override fun hrtimeNanos(): Long = 123_456L
                override fun exit(code: Int): Nothing = throw TestProcessExitException(code)
                override fun abort(): Nothing = throw TestProcessExitException(134)
                override fun kill(pid: Int, signal: String): Boolean = pid == 777 && signal == "USR1"
            }

            KNodeProcess.installBackend(customBackend)
            expect(KNodeProcess.pid).toBe(777)
            expect(KNodeProcess.argv0).toBe("/bin/knode")
            expect(KNodeProcess.env["K"]).toBe("V")
            expect(KNodeProcess.hrtimeNanos()).toBe(123_456L)
            expect(KNodeProcess.memoryUsage().rss).toBe(10L)
            expect(KNodeProcess.kill(777, "USR1")).toBe(true)

            var exitObserved: Int? = null
            val exitDisp = KNodeProcess.subscribe("exit") { args ->
                exitObserved = args.firstOrNull() as? Int
            }
            try {
                var ex: TestProcessExitException? = null
                try {
                    KNodeProcess.exit(42)
                } catch (err: TestProcessExitException) {
                    ex = err
                }
                expect(ex).toBeNotNull()
                expect(ex!!.code).toBe(42)
                expect(exitObserved).toBe(42)
                expect(KNodeProcess.exitCode).toBe(42)
            } finally {
                exitDisp.dispose()
            }

            expect(KNodeSignalSupport.parsePosixSignalNumber("")).toBe(0)
            expect(KNodeSignalSupport.parsePosixSignalNumber("0")).toBe(0)
            expect(KNodeSignalSupport.parsePosixSignalNumber("SIGTERM")).toBe(15)
            expect(KNodeSignalSupport.parsePosixSignalNumber("SIGUSR1", darwin = true)).toBe(30)
            expect(KNodeSignalSupport.parsePosixSignalNumber("9")).toBe(9)
            var badSigCode: String? = null
            try {
                KNodeSignalSupport.parsePosixSignalNumber("SIGBOGUS")
            } catch (err: KNodeException) {
                badSigCode = err.code
            }
            expect(badSigCode).toBe("ERR_UNKNOWN_SIGNAL")
        }

        it("coversUnconfiguredStreamsDefaultKillNextTickExitAbortProcessListenersAndExceptionBranches") {
            KNodeProcess.resetBackend()
            val stdin = KNodeProcess.stdin
            expect(stdin.isReadable).toBe(false)
            expect(stdin.isPaused).toBe(true)
            expect(stdin.isEnded).toBe(true)
            expect(stdin.bytesRead).toBe(0L)
            expect(stdin.byteOrder).toBe(KNodeByteOrder.LITTLE_ENDIAN)
            stdin.byteOrder = KNodeByteOrder.BIG_ENDIAN
            expect(stdin.isDisposed).toBe(false)
            expect { stdin.read(16) }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { stdin.readAll() }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { stdin.resume() }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { stdin.unshift(KNodeBuffer.alloc(1)) }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { stdin.pipe(KNodeProcess.stdout, endDestination = true) }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { stdin.onData { } }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { stdin.onEnd { } }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { stdin.onError { } }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { stdin.onClose { } }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { stdin.close() }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { stdin.dispose() }.toThrow(KNodeUnsupportedCapabilityException::class)

            val stdout = KNodeProcess.stdout
            expect(stdout.isWritable).toBe(false)
            expect(stdout.isFinished).toBe(true)
            expect(stdout.bytesWritten).toBe(0L)
            expect(stdout.highWaterMark).toBe(16384)
            stdout.highWaterMark = 4096
            expect(stdout.byteOrder).toBe(KNodeByteOrder.LITTLE_ENDIAN)
            stdout.byteOrder = KNodeByteOrder.BIG_ENDIAN
            expect(stdout.isDisposed).toBe(false)
            expect { stdout.flush() }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { stdout.end(null) }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { stdout.onDrain { } }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { stdout.onFinish { } }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { stdout.onError { } }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { stdout.onClose { } }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { stdout.close() }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { stdout.dispose() }.toThrow(KNodeUnsupportedCapabilityException::class)

            // Custom backend default kill(pid), exit(), abort(), nextTick()
            var killSig: String? = null
            val custom = object : KNodeProcessBackend {
                override val pid: Int = 10
                override val ppid: Int = 1
                override val platform: String = "linux"
                override val arch: String = "arm64"
                override val argv: List<String> = emptyList()
                override val execPath: String = "/bin/knode"
                override val execArgv: List<String> = emptyList()
                override val stdin = null
                override val stdout = null
                override val stderr = null
                override fun cwd(): String = "/"
                override fun chdir(directory: String) {}
                override fun envSnapshot(): Map<String, String> = emptyMap()
                override fun getEnv(name: String): String? = null
                override fun setEnv(name: String, value: String) {}
                override fun unsetEnv(name: String) {}
                override fun memoryUsage(): KNodeMemoryUsage = KNodeMemoryUsage(0L, 0L, 0L)
                override fun hrtimeNanos(): Long = 1L
                override fun exit(code: Int): Nothing = throw TestProcessExitException(code)
                override fun abort(): Nothing = throw TestProcessExitException(134)
                override fun kill(pid: Int, signal: String): Boolean {
                    killSig = signal
                    return true
                }
            }
            KNodeProcess.installBackend(custom)
            expect(custom.kill(10)).toBe(true)
            expect(killSig).toBe("SIGTERM")
            expect(KNodeProcess.argv0).toBe("/bin/knode")

            KNodeProcess.exitCode = null
            var defaultExit = -1
            try {
                KNodeProcess.exit()
            } catch (err: TestProcessExitException) {
                defaultExit = err.code
            }
            expect(defaultExit).toBe(0)

            KNodeProcess.exitCode = 7
            var storedExit = -1
            try {
                KNodeProcess.exit()
            } catch (err: TestProcessExitException) {
                storedExit = err.code
            }
            expect(storedExit).toBe(7)

            var abortCode = -1
            try {
                KNodeProcess.abort()
            } catch (err: TestProcessExitException) {
                abortCode = err.code
            }
            expect(abortCode).toBe(134)

            val tickLoop = KNodeEventLoop()
            var ticked = false
            tickLoop.withCurrent {
                KNodeProcess.nextTick { ticked = true }
            }
            tickLoop.run()
            expect(ticked).toBe(true)

            // Process lifecycle & error/rejection forwarding listeners on KNodeEventLoop.default
            var sawBeforeExit = false
            var sawExit = false
            val sawUncaught = CompletableDeferred<String>()
            val sawUnhandled = CompletableDeferred<KNodePromise<*>>()
            val sawHandled = CompletableDeferred<Boolean>()
            val d1 = KNodeProcess.subscribe("beforeExit") { sawBeforeExit = true }
            val d2 = KNodeProcess.subscribe("exit") { sawExit = true }
            val d3 = KNodeProcess.subscribe("uncaughtException") { args ->
                sawUncaught.complete((args[0] as Throwable).message ?: "")
            }
            val d4 = KNodeProcess.subscribe("unhandledRejection") { args ->
                sawUnhandled.complete(args[1] as KNodePromise<*>)
            }
            val d5 = KNodeProcess.subscribe("rejectionHandled") {
                sawHandled.complete(true)
            }
            try {
                val defLoop = KNodeEventLoop.default
                if (!defLoop.isRunning && !defLoop.isAutoPumping && !defLoop.isAlive) {
                    expect(defLoop.run()).toBe(0)
                    expect(sawBeforeExit).toBe(true)
                    expect(sawExit).toBe(true)
                }
                defLoop.dispatchCallback { throw IllegalStateException("proc-uncaught-check") }
                expect(withTimeout(2_000L) { sawUncaught.await() }).toBe("proc-uncaught-check")

                val rejPromise = KNodePromise.reject<Int>(KNodeException("proc-unhandled-rej"), defLoop)
                defLoop.runOnce()
                val observedProm = withTimeout(2_000L) { sawUnhandled.await() }
                expect(observedProm === rejPromise).toBe(true)
                expect(rejPromise.catchError { 0 }.await()).toBe(0)
                expect(withTimeout(2_000L) { sawHandled.await() }).toBe(true)
            } finally {
                d1.dispose()
                d2.dispose()
                d3.dispose()
                d4.dispose()
                d5.dispose()
            }

            // KNodeAbortError, KNodeAssertionError, KNodeSignalSupport, and knodeBlockingIoDispatcher edges
            expect(KNodeAbortError(reason = IllegalStateException()).message).toContain("IllegalStateException")
            expect(KNodeAbortError(reason = "str-abort").message).toBe("str-abort")
            expect(KNodeAbortError(reason = "x", message = "custom-abort").message).toBe("custom-abort")
            expect(KNodeAssertionError(operator = null, actual = 1, expected = 2).message).toContain("actual=1, expected=2")

            var negSigErr: String? = null
            try {
                KNodeSignalSupport.parsePosixSignalNumber("-1")
            } catch (err: KNodeException) {
                negSigErr = err.code
            }
            expect(negSigErr).toBe("ERR_UNKNOWN_SIGNAL")

            var highSigErr: String? = null
            try {
                KNodeSignalSupport.parsePosixSignalNumber("65")
            } catch (err: KNodeException) {
                highSigErr = err.code
            }
            expect(highSigErr).toBe("ERR_UNKNOWN_SIGNAL")

            val ioRes = withContext(knodeBlockingIoDispatcher) { "io-ok" }
            expect(ioRes).toBe("io-ok")
        }
    }
}
