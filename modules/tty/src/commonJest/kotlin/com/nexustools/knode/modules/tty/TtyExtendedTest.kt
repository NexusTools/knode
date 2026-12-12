package com.nexustools.knode.modules.tty

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeProcess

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

@JestSuite("TtyExtended")
val ttyExtendedSuite = jestSuite("TtyExtended") {
    describe("TtyExtended") {
        it("basePlatformTtyModuleAndStreamsEmitAnsiControlsAndReadChunks") {
            val backend = FakeTtyBackend()
            val tty = BasePlatformTtyModule(backend)
            expect(tty.isatty(-1)).toBe(false)
            expect(tty.isatty(0)).toBe(true)
            expect(tty.isatty(1)).toBe(true)
            expect(tty.isatty(2)).toBe(false)

            val ws = tty.createWriteStream(1) as NativeTtyWriteStream
            expect(ws.isTTY).toBe(true)
            expect(ws.columns).toBe(120)
            expect(ws.rows).toBe(40)

            val loop = KNodeEventLoop()
            val prevLoop = KNodeEventLoop.setCurrent(loop)
            try {
                loop.withCurrent {
                    ws.clearLine(-1)
                    ws.clearLine(0)
                    ws.clearLine(1)
                    ws.clearScreenDown()
                    ws.cursorTo(4, null)
                    ws.cursorTo(2, 3)
                    expect(ws.moveCursor(0, 0)).toBe(true)
                    ws.moveCursor(-2, 3)
                    ws.moveCursor(5, -1)
                }
                loop.run()

                expect(backend.written.toString()).toBe(
                    "\u001B[1K\u001B[2K\u001B[0K\u001B[0J\u001B[5G\u001B[4;3H\u001B[2D\u001B[3B\u001B[5C\u001B[1A"
                )

                val depth = ws.getColorDepth()
                expect(depth >= 1).toBe(true)
                expect(ws.hasColors(2)).toBe(true)
                expect(ws.hasColors(Int.MAX_VALUE)).toBe(false)

                var resizeCount = 0
                val disp = ws.onResize { resizeCount++ }
                ws.emit("resize")
                expect(resizeCount).toBe(1)
                disp.dispose()
                disp.dispose()
                ws.emit("resize")
                expect(resizeCount).toBe(1)
                ws.dispose()

                // ReadStream with setRawMode, chunk delivery, EOF, and dispose
                val rs = tty.createReadStream(0) as NativeTtyReadStream
                expect(rs.isTTY).toBe(true)
                expect(rs.isRaw).toBe(false)
                rs.setRawMode(true)
                expect(rs.isRaw).toBe(true)
                expect(backend.lastRawMode).toBe(true)
                rs.setRawMode(false)
                expect(rs.isRaw).toBe(false)

                var readOut: KNodeBuffer? = null
                loop.withCurrent {
                    rs.readAll().then { readOut = it }
                    loop.setTimeout(10L) {
                        backend.onChunkCallback?.invoke("tty-input".encodeToByteArray())
                        backend.onChunkCallback?.invoke(null)
                    }
                }
                loop.run()
                expect(readOut?.toString()).toBe("tty-input")
                rs.dispose()
                expect(backend.readerDisposed).toBe(true)
            } finally {
                KNodeEventLoop.setCurrent(prevLoop)
            }
        }

        it("hostTtyModuleValidatesWriteAndRawModeErrors") {
            val ws = try {
                KNodeTty.createWriteStream(1)
            } catch (err: KNodeModuleNotEnabledException) {
                expect(err.moduleId).toBe(KNodeModuleId.TTY)
                return@it
            }
            expect(KNodeTty.isatty(-5)).toBe(false)
            expect(ws.columns > 0).toBe(true)
            expect(ws.rows > 0).toBe(true)
            expect(ws.getColorDepth() >= 1).toBe(true)
            ws.dispose()

            val rs = KNodeTty.createReadStream(9999)
            if (!rs.isTTY) {
                expect {
                    rs.setRawMode(true)
                }.toThrow(KNodeUnsupportedCapabilityException::class)
            }
            rs.dispose()
        }

        it("colorDepthHasColorsAndStreamEdgeCasesCoverAllBranches") {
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
                expect(ttyWs.getColorDepth()).toBe(1)
                expect(ttyWs.hasColors(2)).toBe(true)
                expect(ttyWs.hasColors(16)).toBe(false)

                KNodeProcess.env["FORCE_COLOR"] = "false"
                expect(ttyWs.getColorDepth()).toBe(1)

                KNodeProcess.env["FORCE_COLOR"] = "1"
                expect(ttyWs.getColorDepth()).toBe(4)
                expect(ttyWs.hasColors(16)).toBe(true)
                expect(ttyWs.hasColors(256)).toBe(false)

                KNodeProcess.env["FORCE_COLOR"] = "2"
                expect(ttyWs.getColorDepth()).toBe(8)
                expect(ttyWs.hasColors(256)).toBe(true)
                expect(ttyWs.hasColors(16_777_216)).toBe(false)

                KNodeProcess.env["FORCE_COLOR"] = "3"
                expect(ttyWs.getColorDepth()).toBe(24)
                expect(ttyWs.hasColors(16_777_216)).toBe(true)

                clearAll()
                KNodeProcess.env["NO_COLOR"] = "1"
                expect(ttyWs.getColorDepth()).toBe(1)

                clearAll()
                KNodeProcess.env["COLORTERM"] = "truecolor"
                expect(ttyWs.getColorDepth()).toBe(24)

                KNodeProcess.env["COLORTERM"] = "24bit"
                expect(ttyWs.getColorDepth()).toBe(24)

                clearAll()
                KNodeProcess.env["WT_SESSION"] = "session-1"
                expect(ttyWs.getColorDepth()).toBe(24)

                clearAll()
                KNodeProcess.env["TERM_PROGRAM"] = "iTerm.app"
                expect(ttyWs.getColorDepth()).toBe(24)

                clearAll()
                KNodeProcess.env["TERM"] = "xterm-256color"
                expect(ttyWs.getColorDepth()).toBe(8)

                clearAll()
                KNodeProcess.env["TERM"] = "dumb"
                expect(ttyWs.getColorDepth()).toBe(1)

                clearAll()
                expect(ttyWs.getColorDepth()).toBe(4)
                expect(nonTtyWs.getColorDepth()).toBe(1)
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
            expect(ttyBackend.readerDisposed).toBe(true)
        }
    }
}
