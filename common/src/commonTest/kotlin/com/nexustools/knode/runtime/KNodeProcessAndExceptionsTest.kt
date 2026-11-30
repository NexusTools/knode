package com.nexustools.knode.runtime

import com.nexustools.knode.KNode
import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.exception.KNodeAssertionError
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeParsedPath
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeProcessAndExceptionsTest {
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

    @AfterTest
    fun tearDown() {
        KNodeProcess.resetBackend()
        KNodeProcess.exitCode = null
        KNodeModuleRegistry.clear()
    }

    @Test
    fun exceptionTypesFormatDiagnosticsProperly() {
        val generated = KNodeAssertionError(operator = "===", actual = 1, expected = 2)
        assertEquals("ERR_ASSERTION", generated.code)
        assertTrue(generated.generatedMessage)
        assertEquals("===", generated.operator)
        assertEquals(1, generated.actual)
        assertEquals(2, generated.expected)
        assertTrue(generated.message.contains("actual=1, expected=2"))

        val custom = KNodeAssertionError(message = "custom failure")
        assertFalse(custom.generatedMessage)
        assertEquals("custom failure", custom.message)

        val sysNoPath = KNodeSystemException("EPIPE", -32, "write")
        assertEquals("EPIPE", sysNoPath.code)
        assertEquals(-32, sysNoPath.errno)
        assertEquals("write", sysNoPath.syscall)
        assertEquals("EPIPE: write (errno=-32)", sysNoPath.message)

        val sysWithDest = KNodeSystemException("EXDEV", -18, "rename", path = "/a", dest = "/b")
        assertTrue(sysWithDest.message.contains("'/a' -> '/b'"))

        val abortErr = KNodeAbortError()
        assertEquals("ABORT_ERR", abortErr.code)
    }

    @Test
    fun lazyModuleSlotCachesAndResets() {
        var creations = 0
        val slot = KNodeLazyModuleSlot(KNodeModuleId.PATH) {
            creations++
            FakePathModule()
        }
        assertFalse(slot.isLoaded)
        val first = slot.get()
        assertTrue(slot.isLoaded)
        val second = slot.get()
        assertSame(first, second)
        assertEquals(1, creations)

        slot.reset()
        assertFalse(slot.isLoaded)
        slot.get()
        assertEquals(2, creations)
    }

    @Test
    fun processDefaultAndCustomBackendCoverEnvStdioAndLifecycle() {
        KNodeProcess.resetBackend()
        assertEquals("v20.18.0", KNodeProcess.version)
        assertEquals("20.18.0", KNodeProcess.versions["node"])
        KNodeProcess.title = "knode-test"
        assertEquals("knode-test", KNodeProcess.title)
        assertSame(KNodeEventLoop.default, KNodeProcess.eventLoop)

        assertEquals(1, KNodeProcess.pid)
        assertEquals(0, KNodeProcess.ppid)
        assertEquals("unknown", KNodeProcess.platform)
        assertEquals("unknown", KNodeProcess.arch)
        assertEquals(emptyList(), KNodeProcess.argv)
        assertEquals("", KNodeProcess.execPath)
        assertEquals("", KNodeProcess.argv0)
        assertEquals(emptyList(), KNodeProcess.execArgv)
        assertEquals("/", KNodeProcess.cwd())
        KNodeProcess.chdir("/tmp/demo")
        assertEquals("/tmp/demo", KNodeProcess.cwd())

        KNodeProcess.env.clear()
        KNodeProcess.env["A"] = "1"
        KNodeProcess.env["B"] = "2"
        assertEquals("1", KNodeProcess.env["A"])
        val entry = KNodeProcess.env.entries.first { it.key == "A" }
        assertEquals("1", entry.setValue("10"))
        assertEquals("10", KNodeProcess.env["A"])
        assertEquals("2", KNodeProcess.env.remove("B"))
        assertNull(KNodeProcess.env["B"])
        KNodeProcess.env.clear()
        assertTrue(KNodeProcess.env.isEmpty())

        val t0 = KNodeProcess.hrtime()
        val delta = KNodeProcess.hrtime(t0)
        assertTrue(delta >= 0L)
        assertTrue(KNodeProcess.uptimeSeconds() >= 0.0)
        assertEquals(0L, KNodeProcess.memoryUsage().rss)

        assertFailsWith<KNodeUnsupportedCapabilityException> { KNodeProcess.stdin.pause() }
        assertFailsWith<KNodeUnsupportedCapabilityException> { KNodeProcess.stdout.write(KNodeBuffer.from("x")) }
        assertFailsWith<KNodeUnsupportedCapabilityException> { KNodeProcess.stderr.flush() }
        assertFailsWith<KNodeUnsupportedCapabilityException> { KNodeProcess.exit(1) }
        assertFailsWith<KNodeUnsupportedCapabilityException> { KNodeProcess.abort() }
        assertFailsWith<KNodeUnsupportedCapabilityException> { KNodeProcess.kill(1) }

        KNodeModuleRegistry.registerFactory(KNodeModuleId.PATH) { FakePathModule() }
        assertTrue(KNodeProcess.getBuiltinModule("node:path") is FakePathModule)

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
        assertEquals(777, KNodeProcess.pid)
        assertEquals("/bin/knode", KNodeProcess.argv0)
        assertEquals("V", KNodeProcess.env["K"])
        assertEquals(123_456L, KNodeProcess.hrtimeNanos())
        assertEquals(10L, KNodeProcess.memoryUsage().rss)
        assertTrue(KNodeProcess.kill(777, "USR1"))

        var exitObserved: Int? = null
        val exitDisp = KNodeProcess.subscribe("exit") { args ->
            exitObserved = args.firstOrNull() as? Int
        }
        try {
            val ex = assertFailsWith<TestProcessExitException> { KNodeProcess.exit(42) }
            assertEquals(42, ex.code)
            assertEquals(42, exitObserved)
            assertEquals(42, KNodeProcess.exitCode)
        } finally {
            exitDisp.dispose()
        }
    }
}
