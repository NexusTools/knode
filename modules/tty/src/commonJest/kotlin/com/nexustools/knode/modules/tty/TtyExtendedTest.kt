package com.nexustools.knode.modules.tty

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeProcess

@JestSuite("TtyExtended")
val ttyExtendedSuite = jestSuite("TtyExtended") {
    describe("TtyExtended") {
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

            val loop = KNodeEventLoop()
            val prevLoop = KNodeEventLoop.setCurrent(loop)
            try {
                var resizeCount = 0
                val disp = ws.onResize { resizeCount++ }
                (ws as KNodeEventEmitter).emit("resize")
                expect(resizeCount).toBe(1)
                disp.dispose()
                disp.dispose()
                ws.emit("resize")
                expect(resizeCount).toBe(1)

                loop.nextTick {
                    ws.write(KNodeBuffer.EMPTY)
                    ws.end()
                }
                loop.run()
            } finally {
                KNodeEventLoop.setCurrent(prevLoop)
            }
            ws.dispose()

            val rs = KNodeTty.createReadStream(9999)
            if (!rs.isTTY) {
                expect {
                    rs.setRawMode(true)
                }.toThrow(Throwable::class)
            }
            rs.dispose()
        }

        it("colorDepthHasColorsAndStreamEdgeCasesCoverAllBranches") {
            val probeWs = try {
                KNodeTty.createWriteStream(99)
            } catch (err: KNodeModuleNotEnabledException) {
                expect(err.moduleId).toBe(KNodeModuleId.TTY)
                return@it
            }
            val envKeys = listOf("FORCE_COLOR", "NO_COLOR", "COLORTERM", "WT_SESSION", "TERM_PROGRAM", "TERM")
            val saved = LinkedHashMap<String, String?>()
            for (k in envKeys) saved[k] = KNodeProcess.env[k]

            fun clearAll() {
                for (k in envKeys) KNodeProcess.env.remove(k)
            }

            try {
                clearAll()
                KNodeProcess.env["FORCE_COLOR"] = "0"
                expect(probeWs.getColorDepth()).toBe(1)
                expect(probeWs.hasColors(2)).toBe(true)
                expect(probeWs.hasColors(16)).toBe(false)

                KNodeProcess.env["FORCE_COLOR"] = "false"
                expect(probeWs.getColorDepth()).toBe(1)

                KNodeProcess.env["FORCE_COLOR"] = "1"
                expect(probeWs.getColorDepth()).toBe(4)
                expect(probeWs.hasColors(16)).toBe(true)
                expect(probeWs.hasColors(256)).toBe(false)

                KNodeProcess.env["FORCE_COLOR"] = "2"
                expect(probeWs.getColorDepth()).toBe(8)
                expect(probeWs.hasColors(256)).toBe(true)
                expect(probeWs.hasColors(16_777_216)).toBe(false)

                KNodeProcess.env["FORCE_COLOR"] = "3"
                expect(probeWs.getColorDepth()).toBe(24)
                expect(probeWs.hasColors(16_777_216)).toBe(true)

                clearAll()
                KNodeProcess.env["NO_COLOR"] = "1"
                expect(probeWs.getColorDepth()).toBe(1)

                clearAll()
                KNodeProcess.env["COLORTERM"] = "truecolor"
                expect(probeWs.getColorDepth()).toBe(24)

                KNodeProcess.env["COLORTERM"] = "24bit"
                expect(probeWs.getColorDepth()).toBe(24)

                clearAll()
                KNodeProcess.env["WT_SESSION"] = "session-1"
                expect(probeWs.getColorDepth()).toBe(24)

                clearAll()
                KNodeProcess.env["TERM_PROGRAM"] = "iTerm.app"
                expect(probeWs.getColorDepth()).toBe(24)

                clearAll()
                KNodeProcess.env["TERM"] = "xterm-256color"
                expect(probeWs.getColorDepth()).toBe(8)

                clearAll()
                KNodeProcess.env["TERM"] = "dumb"
                expect(probeWs.getColorDepth()).toBe(1)

                clearAll()
                expect(probeWs.getColorDepth()).toBe(1)
            } finally {
                for ((k, prev) in saved) {
                    if (prev == null) KNodeProcess.env.remove(k) else KNodeProcess.env[k] = prev
                }
                probeWs.dispose()
            }

            val rs = KNodeTty.createReadStream(99)
            rs.resume()
            rs.resume()
            rs.dispose()
            rs.resume()
            expect(rs.isDisposed).toBe(true)
        }
    }
}
