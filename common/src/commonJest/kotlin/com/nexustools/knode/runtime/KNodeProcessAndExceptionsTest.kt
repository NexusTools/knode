package com.nexustools.knode.runtime

import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.exception.KNodeAssertionError
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeParsedPath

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

        it("lazyModuleSlotCachesAndResets") {
            var creations = 0
            val slot = KNodeLazyModuleSlot(KNodeModuleId.PATH) {
                creations++
                FakePathModule()
            }
            expect(slot.isLoaded).toBe(false)
            val first = slot.get()
            expect(slot.isLoaded).toBe(true)
            val second = slot.get()
            expect(second).toBe(first)
            expect(creations).toBe(1)

            slot.reset()
            expect(slot.isLoaded).toBe(false)
            slot.get()
            expect(creations).toBe(2)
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
        }
    }
}
