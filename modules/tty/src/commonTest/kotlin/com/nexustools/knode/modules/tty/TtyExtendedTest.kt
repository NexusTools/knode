package com.nexustools.knode.modules.tty

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeProcess
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TtyExtendedTest {
    private class FakeTtyBackend(
        private val ttyFds: Set<Int> = setOf(0, 1),
        private val windowCols: Int = 120,
        private val windowRows: Int = 40
    ) : TtyPlatformBackend {
        val written = StringBuilder()
        var lastRawMode: Boolean? = null
        var onChunkCallback: ((ByteArray?) -> Unit)? = null
        var readerDisposed = false

        override fun isatty(fd: Int): Boolean = fd in ttyFds
        override fun getWindowSize(fd: Int): Pair<Int, Int> = windowCols to windowRows
        override fun setRawMode(fd: Int, mode: Boolean) {
            lastRawMode = mode
        }

        override fun writeToFd(fd: Int, data: ByteArray) {
            written.append(data.decodeToString())
        }

        override fun startReadFd(fd: Int, onChunk: (ByteArray?) -> Unit): KNodeDisposable {
            onChunkCallback = onChunk
            return object : KNodeDisposable {
                override val isDisposed: Boolean get() = readerDisposed
                override fun dispose() {
                    readerDisposed = true
                }
            }
        }
    }

    @Test
    fun basePlatformTtyModuleAndStreamsEmitAnsiControlsAndReadChunks() {
        val backend = FakeTtyBackend()
        val tty = BasePlatformTtyModule(backend)
        assertFalse(tty.isatty(-1))
        assertTrue(tty.isatty(0))
        assertTrue(tty.isatty(1))
        assertFalse(tty.isatty(2))

        val ws = tty.createWriteStream(1) as NativeTtyWriteStream
        assertTrue(ws.isTTY)
        assertEquals(120, ws.columns)
        assertEquals(40, ws.rows)

        val loop = KNodeEventLoop.current()
        loop.withCurrent {
            ws.clearLine(-1)
            ws.clearLine(0)
            ws.clearLine(1)
            ws.clearScreenDown()
            ws.cursorTo(4, null)
            ws.cursorTo(2, 3)
            assertTrue(ws.moveCursor(0, 0))
            ws.moveCursor(-2, 3)
            ws.moveCursor(5, -1)
        }
        loop.run()

        assertEquals(
            "\u001B[1K\u001B[2K\u001B[0K\u001B[0J\u001B[5G\u001B[4;3H\u001B[2D\u001B[3B\u001B[5C\u001B[1A",
            backend.written.toString()
        )

        val depth = ws.getColorDepth()
        assertTrue(depth >= 1)
        assertTrue(ws.hasColors(2))
        assertFalse(ws.hasColors(Int.MAX_VALUE))

        var resizeCount = 0
        val disp = ws.onResize { resizeCount++ }
        ws.emit("resize")
        assertEquals(1, resizeCount)
        disp.dispose()
        disp.dispose()
        ws.emit("resize")
        assertEquals(1, resizeCount)
        ws.dispose()

        // ReadStream with setRawMode, chunk delivery, EOF, and dispose
        val rs = tty.createReadStream(0) as NativeTtyReadStream
        assertTrue(rs.isTTY)
        assertFalse(rs.isRaw)
        rs.setRawMode(true)
        assertTrue(rs.isRaw)
        assertEquals(true, backend.lastRawMode)
        rs.setRawMode(false)
        assertFalse(rs.isRaw)

        var readOut: KNodeBuffer? = null
        loop.withCurrent {
            rs.readAll().then { readOut = it }
            loop.setTimeout(10L) {
                backend.onChunkCallback?.invoke("tty-input".encodeToByteArray())
                backend.onChunkCallback?.invoke(null)
            }
        }
        loop.run()
        assertEquals("tty-input", readOut?.toString())
        rs.dispose()
        assertTrue(backend.readerDisposed)
    }

    @Test
    fun hostTtyModuleValidatesWriteAndRawModeErrors() {
        val ws = try {
            KNodeTty.createWriteStream(1)
        } catch (err: KNodeModuleNotEnabledException) {
            assertEquals(KNodeModuleId.TTY, err.moduleId)
            return
        }
        assertFalse(KNodeTty.isatty(-5))
        assertTrue(ws.columns > 0)
        assertTrue(ws.rows > 0)
        assertTrue(ws.getColorDepth() >= 1)
        ws.dispose()

        val rs = KNodeTty.createReadStream(9999)
        if (!rs.isTTY) {
            assertFailsWith<KNodeUnsupportedCapabilityException> {
                rs.setRawMode(true)
            }
        }
        rs.dispose()
    }

    @Test
    fun colorDepthHasColorsAndStreamEdgeCasesCoverAllBranches() {
        val envKeys = listOf("FORCE_COLOR", "NO_COLOR", "COLORTERM", "WT_SESSION", "TERM_PROGRAM", "TERM")
        val saved = LinkedHashMap<String, String?>()
        for (k in envKeys) saved[k] = KNodeProcess.env[k]

        fun clearAll() {
            for (k in envKeys) KNodeProcess.env.remove(k)
        }

        val ttyBackend = FakeTtyBackend(ttyFds = setOf(0, 1))
        val nonTtyBackend = FakeTtyBackend(ttyFds = emptySet())
        val ttyWs = NativeTtyWriteStream(1, ttyBackend)
        val nonTtyWs = NativeTtyWriteStream(1, nonTtyBackend)

        try {
            clearAll()
            KNodeProcess.env["FORCE_COLOR"] = "0"
            assertEquals(1, ttyWs.getColorDepth())
            assertTrue(ttyWs.hasColors(2))
            assertFalse(ttyWs.hasColors(16))

            KNodeProcess.env["FORCE_COLOR"] = "false"
            assertEquals(1, ttyWs.getColorDepth())

            KNodeProcess.env["FORCE_COLOR"] = "1"
            assertEquals(4, ttyWs.getColorDepth())
            assertTrue(ttyWs.hasColors(16))
            assertFalse(ttyWs.hasColors(256))

            KNodeProcess.env["FORCE_COLOR"] = "2"
            assertEquals(8, ttyWs.getColorDepth())
            assertTrue(ttyWs.hasColors(256))
            assertFalse(ttyWs.hasColors(16_777_216))

            KNodeProcess.env["FORCE_COLOR"] = "3"
            assertEquals(24, ttyWs.getColorDepth())
            assertTrue(ttyWs.hasColors(16_777_216))

            clearAll()
            KNodeProcess.env["NO_COLOR"] = "1"
            assertEquals(1, ttyWs.getColorDepth())

            clearAll()
            KNodeProcess.env["COLORTERM"] = "truecolor"
            assertEquals(24, ttyWs.getColorDepth())

            KNodeProcess.env["COLORTERM"] = "24bit"
            assertEquals(24, ttyWs.getColorDepth())

            clearAll()
            KNodeProcess.env["WT_SESSION"] = "session-1"
            assertEquals(24, ttyWs.getColorDepth())

            clearAll()
            KNodeProcess.env["TERM_PROGRAM"] = "iTerm.app"
            assertEquals(24, ttyWs.getColorDepth())

            clearAll()
            KNodeProcess.env["TERM"] = "xterm-256color"
            assertEquals(8, ttyWs.getColorDepth())

            clearAll()
            KNodeProcess.env["TERM"] = "dumb"
            assertEquals(1, ttyWs.getColorDepth())

            clearAll()
            assertEquals(4, ttyWs.getColorDepth())
            assertEquals(1, nonTtyWs.getColorDepth())
        } finally {
            for ((k, prev) in saved) {
                if (prev == null) KNodeProcess.env.remove(k) else KNodeProcess.env[k] = prev
            }
        }

        // Write empty chunk & double constructRead/dispose paths
        val loop = KNodeEventLoop()
        loop.nextTick {
            ttyWs.write(KNodeBuffer.EMPTY)
            ttyWs.end()
        }
        loop.run()
        ttyWs.dispose()
        nonTtyWs.dispose()

        val rs = NativeTtyReadStream(0, ttyBackend)
        rs.resume()
        rs.resume() // second read pump trigger is a no-op while already reading
        rs.dispose()
        rs.resume() // after dispose does not restart reader
        assertTrue(ttyBackend.readerDisposed)
    }
}
