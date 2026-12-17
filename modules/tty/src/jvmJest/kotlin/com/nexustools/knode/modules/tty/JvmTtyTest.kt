package com.nexustools.knode.modules.tty

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jvm.KNodeJvmRuntime
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeProcess
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream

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

@JestSuite("JvmTty")
val jvmTtySuite = jestSuite("JvmTty") {
    describe("JvmTty") {
        it("jvmTtyBackendWindowSizeWriteReadAndErrorBranchesWork") {
            KNodeJvmRuntime.install()

            expect(PlatformTty.isatty(-1)).toBe(false)
            expect(PlatformTty.isatty(99)).toBe(false)
            // Invoke fd 0..2 queries safely regardless of whether Gradle stdin/out is headless
            PlatformTty.isatty(0)
            PlatformTty.isatty(1)
            PlatformTty.isatty(2)

            withEnv(mapOf("COLUMNS" to "132", "LINES" to "45")) {
                expect(PlatformTty.getWindowSize(1)).toEqual(132 to 45)
            }
            withEnv(mapOf("COLUMNS" to "invalid", "LINES" to "0")) {
                val (cols, rows) = PlatformTty.getWindowSize(1)
                expect(cols > 0 && rows > 0).toBe(true)
            }
            withEnv(mapOf("COLUMNS" to null, "LINES" to null)) {
                val (cols, rows) = PlatformTty.getWindowSize(1)
                expect(cols > 0 && rows > 0).toBe(true)
            }

            expect {
                PlatformTty.setRawMode(999, true)
            }.toThrow(KNodeUnsupportedCapabilityException::class)

            // Write to stdout (1) & stderr (2) captured cleanly, plus invalid fd -> IOException
            val origOut = System.out
            val origErr = System.err
            val outBuf = ByteArrayOutputStream()
            val errBuf = ByteArrayOutputStream()
            try {
                System.setOut(PrintStream(outBuf))
                System.setErr(PrintStream(errBuf))
                PlatformTty.writeToFd(1, "tty-out".encodeToByteArray())
                PlatformTty.writeToFd(2, "tty-err".encodeToByteArray())
            } finally {
                System.setOut(origOut)
                System.setErr(origErr)
            }
            expect(outBuf.toString()).toBe("tty-out")
            expect(errBuf.toString()).toBe("tty-err")
            expect {
                PlatformTty.writeToFd(99, byteArrayOf(1, 2))
            }.toThrow(KNodeSystemException::class)

            // SIGWINCH on KNodeProcess triggers NativeTtyWriteStream resize event
            val resizeStream = NativeTtyWriteStream(1)
            var jvmResizeCount = 0
            val resizeLoop = KNodeEventLoop()
            resizeLoop.withCurrent {
                val disp = resizeStream.onResize { jvmResizeCount++ }
                KNodeProcess.emit("SIGWINCH")
                resizeLoop.runOnce()
                disp.dispose()
                expect(disp.isDisposed).toBe(true)
            }
            expect(jvmResizeCount).toBe(1)
            resizeStream.dispose()

            // startReadFd returns null for fd != 0, and reads stdin chunks + EOF for fd == 0
            expect(PlatformTty.startReadFd(1) { }).toBeNull()
            val origIn = System.`in`
            try {
                System.setIn(ByteArrayInputStream("jvm-tty-in".encodeToByteArray()))
                val rs = NativeTtyReadStream(0)
                val loop = KNodeEventLoop()
                var received: KNodeBuffer? = null
                loop.nextTick {
                    rs.readAll().then { received = it }
                }
                loop.run()
                expect(received?.toString()).toBe("jvm-tty-in")
                rs.dispose()
                expect(rs).toBeNotNull()
            } finally {
                System.setIn(origIn)
            }

            // NativeTtyWriteStream ANSI controls + write/flush/end with empty and non-empty buffers
            val loop = KNodeEventLoop()
            val ws = NativeTtyWriteStream(1)
            val capturedOut = ByteArrayOutputStream()
            val savedOut = System.out
            try {
                System.setOut(PrintStream(capturedOut))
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
                    ws.write(KNodeBuffer.EMPTY)
                    ws.end(KNodeBuffer.from("done"))
                }
                loop.run()
            } finally {
                System.setOut(savedOut)
            }
            expect(capturedOut.toString()).toBe(
                "\u001B[1K\u001B[2K\u001B[0K\u001B[0J\u001B[5G\u001B[4;3H\u001B[2D\u001B[3B\u001B[5C\u001B[1Adone"
            )
            expect(ws.columns > 0).toBe(true)
            expect(ws.rows > 0).toBe(true)

            // NativeTtyWriteStream getColorDepth() and hasColors() across all environment combinations
            val colorEnvKeys = mapOf(
                "FORCE_COLOR" to null,
                "NO_COLOR" to null,
                "COLORTERM" to null,
                "WT_SESSION" to null,
                "TERM_PROGRAM" to null,
                "TERM" to null
            )
            withEnv(colorEnvKeys + mapOf("FORCE_COLOR" to "0")) {
                expect(ws.getColorDepth()).toBe(1)
                expect(ws.hasColors(2)).toBe(true)
                expect(ws.hasColors(16)).toBe(false)
            }
            withEnv(colorEnvKeys + mapOf("FORCE_COLOR" to "1")) {
                expect(ws.getColorDepth()).toBe(4)
                expect(ws.hasColors(16)).toBe(true)
                expect(ws.hasColors(256)).toBe(false)
            }
            withEnv(colorEnvKeys + mapOf("FORCE_COLOR" to "2")) {
                expect(ws.getColorDepth()).toBe(8)
                expect(ws.hasColors(256)).toBe(true)
                expect(ws.hasColors(16_777_216)).toBe(false)
            }
            withEnv(colorEnvKeys + mapOf("FORCE_COLOR" to "3")) {
                expect(ws.getColorDepth()).toBe(24)
                expect(ws.hasColors(16_777_216)).toBe(true)
            }
            withEnv(colorEnvKeys + mapOf("NO_COLOR" to "1")) {
                expect(ws.getColorDepth()).toBe(1)
            }
            withEnv(colorEnvKeys + mapOf("COLORTERM" to "truecolor")) {
                expect(ws.getColorDepth()).toBe(24)
            }
            withEnv(colorEnvKeys + mapOf("WT_SESSION" to "session-1")) {
                expect(ws.getColorDepth()).toBe(24)
            }
            withEnv(colorEnvKeys + mapOf("TERM" to "xterm-256color")) {
                expect(ws.getColorDepth()).toBe(8)
            }
            withEnv(colorEnvKeys + mapOf("TERM" to "dumb")) {
                expect(ws.getColorDepth()).toBe(1)
            }
            ws.dispose()

            // KNodeTty module + NativeTtyReadStream setRawMode/isTTY
            expect(KNodeTty.isatty(-1)).toBe(false)
            val ttyRs = NativeTtyReadStream(0)
            expect(ttyRs.isRaw).toBe(false)
            expect { ttyRs.setRawMode(true) }.toThrow(KNodeUnsupportedCapabilityException::class)
            ttyRs.dispose()

            // Partial COLUMNS/LINES env overrides, KNodeTty factories, IOException & dispose while reading fd=0
            withEnv(mapOf("COLUMNS" to "110", "LINES" to null)) {
                val (cols, rows) = PlatformTty.getWindowSize(1)
                expect(cols).toBe(110)
                expect(rows > 0).toBe(true)
            }
            withEnv(mapOf("COLUMNS" to null, "LINES" to "33")) {
                val (cols, rows) = PlatformTty.getWindowSize(1)
                expect(cols > 0).toBe(true)
                expect(rows).toBe(33)
            }
            val stderrWs = KNodeTty.createWriteStream(2)
            expect(stderrWs.columns > 0).toBe(true)
            stderrWs.dispose()

            val factoryRs = KNodeTty.createReadStream(1)
            expect(factoryRs.isTTY).toBe(PlatformTty.isatty(1))
            factoryRs.dispose()

            val origIn2 = System.`in`
            try {
                // InputStream throwing IOException on read pushes EOF cleanly via startReadFd
                System.setIn(object : java.io.InputStream() {
                    override fun read(): Int = throw java.io.IOException("simulated read failure")
                    override fun read(b: ByteArray, off: Int, len: Int): Int = throw java.io.IOException("simulated read failure")
                })
                var ioErrChunk: ByteArray? = byteArrayOf(1)
                val errLatch = java.util.concurrent.CountDownLatch(1)
                val dispErr = PlatformTty.startReadFd(0) { chunk ->
                    ioErrChunk = chunk
                    errLatch.countDown()
                }
                errLatch.await(2, java.util.concurrent.TimeUnit.SECONDS)
                expect(ioErrChunk).toBeNull()
                dispErr?.dispose()

                // Blocking PipedInputStream interrupted/disposed via NativeTtyReadStream.dispose()
                val pipeOut = java.io.PipedOutputStream()
                val pipeIn = java.io.PipedInputStream(pipeOut)
                System.setIn(pipeIn)
                val blockingDisp = PlatformTty.startReadFd(0) { }
                expect(blockingDisp?.isDisposed).toBe(false)
                blockingDisp?.dispose()
                blockingDisp?.dispose()
                expect(blockingDisp?.isDisposed).toBe(true)
                pipeIn.close()
                pipeOut.close()
            } finally {
                System.setIn(origIn2)
            }
        }
    }
}
