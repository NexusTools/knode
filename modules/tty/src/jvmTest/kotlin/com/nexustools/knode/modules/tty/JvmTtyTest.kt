package com.nexustools.knode.modules.tty

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jvm.KNodeJvmRuntime
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeProcess
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.PrintStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JvmTtyTest {
    private inline fun withEnv(overrides: Map<String, String?>, block: () -> Unit) {
        val saved = LinkedHashMap<String, String?>()
        for (key in overrides.keys) {
            saved[key] = KNodeProcess.env[key]
        }
        try {
            for ((key, value) in overrides) {
                if (value == null) KNodeProcess.env.remove(key) else KNodeProcess.env[key] = value
            }
            block()
        } finally {
            for ((key, prev) in saved) {
                if (prev == null) KNodeProcess.env.remove(key) else KNodeProcess.env[key] = prev
            }
        }
    }

    @Test
    fun jvmTtyBackendWindowSizeWriteReadAndErrorBranchesWork() {
        KNodeJvmRuntime.install()
        val backend = JvmTtyBackend()

        assertFalse(backend.isatty(-1))
        assertFalse(backend.isatty(99))
        // Invoke fd 0..2 queries safely regardless of whether Gradle stdin/out is headless
        backend.isatty(0)
        backend.isatty(1)
        backend.isatty(2)

        withEnv(mapOf("COLUMNS" to "132", "LINES" to "45")) {
            assertEquals(132 to 45, backend.getWindowSize(1))
        }
        withEnv(mapOf("COLUMNS" to "invalid", "LINES" to "0")) {
            val (cols, rows) = backend.getWindowSize(1)
            assertTrue(cols > 0 && rows > 0)
        }
        withEnv(mapOf("COLUMNS" to null, "LINES" to null)) {
            val (cols, rows) = backend.getWindowSize(1)
            assertTrue(cols > 0 && rows > 0)
        }

        assertFailsWith<KNodeUnsupportedCapabilityException> {
            backend.setRawMode(999, true)
        }

        // Write to stdout (1) & stderr (2) captured cleanly, plus invalid fd -> IOException
        val origOut = System.out
        val origErr = System.err
        val outBuf = ByteArrayOutputStream()
        val errBuf = ByteArrayOutputStream()
        try {
            System.setOut(PrintStream(outBuf))
            System.setErr(PrintStream(errBuf))
            backend.writeToFd(1, "tty-out".encodeToByteArray())
            backend.writeToFd(2, "tty-err".encodeToByteArray())
        } finally {
            System.setOut(origOut)
            System.setErr(origErr)
        }
        assertEquals("tty-out", outBuf.toString())
        assertEquals("tty-err", errBuf.toString())
        assertFailsWith<IOException> {
            backend.writeToFd(99, byteArrayOf(1, 2))
        }

        // startReadFd returns null for fd != 0, and reads stdin chunks + EOF for fd == 0
        assertNull(backend.startReadFd(1) { })
        val origIn = System.`in`
        try {
            System.setIn(ByteArrayInputStream("jvm-tty-in".encodeToByteArray()))
            val rs = NativeTtyReadStream(0, backend)
            val loop = KNodeEventLoop()
            var received: KNodeBuffer? = null
            loop.nextTick {
                rs.readAll().then { received = it }
            }
            loop.run()
            assertEquals("jvm-tty-in", received?.toString())
            rs.dispose()
            assertNotNull(rs)
        } finally {
            System.setIn(origIn)
        }

        // NativeTtyWriteStream write/flush/end with empty and non-empty buffers
        val loop = KNodeEventLoop()
        val ws = NativeTtyWriteStream(1, backend)
        val capturedOut = ByteArrayOutputStream()
        val savedOut = System.out
        try {
            System.setOut(PrintStream(capturedOut))
            loop.nextTick {
                ws.write(KNodeBuffer.EMPTY)
                ws.end(KNodeBuffer.from("done"))
            }
            loop.run()
        } finally {
            System.setOut(savedOut)
        }
        assertEquals("done", capturedOut.toString())
        assertTrue(ws.columns > 0)
        assertTrue(ws.rows > 0)
    }
}
