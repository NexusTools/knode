package com.nexustools.knode.nulllogger

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.modules.stream.PassThrough
import com.nexustools.knode.runtime.KNodeProcess
import kotlinx.coroutines.delay

private data class CapturedLog(
    val level: LoggerLevel,
    val scopes: List<Any>,
    val messages: List<Any?>
)

private class CapturingLoggerBackend(
    override val id: String = "capturing",
    override val supportsColors: Boolean = false
) : NullLoggerBackend {
    val entries = mutableListOf<CapturedLog>()

    override fun log(level: LoggerLevel, scopes: List<Any>, messages: List<Any?>) {
        entries.add(CapturedLog(level, scopes, messages))
    }
}

private class TestExitException(val code: Int) : RuntimeException("exit:$code")

@JestSuite("NullLogger")
val nullLoggerSuite = jestSuite("NullLogger") {
    val savedEnv = linkedMapOf<String, String?>()
    val envKeys = listOf("VERBOSE", "LOGGER_NO_TIMESTAMP", "LOGGER_NO_LINEDOWN", "NULLLOGGER_NO_COLOR", "LOGGER_IMPL")

    beforeEach {
        for (k in envKeys) {
            savedEnv[k] = KNodeProcess.env[k]
            KNodeProcess.env.remove(k)
        }
        NullLogger.reset()
        NullLoggerBackendSelector.resetDefaults()
    }

    afterEach {
        NullLogger.reset()
        NullLoggerBackendSelector.resetDefaults()
        for ((k, v) in savedEnv) {
            if (v == null) KNodeProcess.env.remove(k) else KNodeProcess.env[k] = v
        }
    }

    describe("NullLogger core & node-nulllogger parity") {
        it("supports all verbosity strings, numeric inversion, unknown levels, and fatal exitHandler") {
            val captured = CapturingLoggerBackend()
            NullLogger.active = captured

            val stringLevels = listOf(
                "gears" to LoggerLevel.GEARS,
                "debug" to LoggerLevel.DEBUGGING,
                "debugging" to LoggerLevel.DEBUGGING,
                "perf" to LoggerLevel.PERFORMANCE,
                "performance" to LoggerLevel.PERFORMANCE,
                "default" to LoggerLevel.PERFORMANCE,
                "timer" to LoggerLevel.TIMER,
                "timers" to LoggerLevel.TIMER,
                "info" to LoggerLevel.INFORMATION,
                "information" to LoggerLevel.INFORMATION,
                "warn" to LoggerLevel.WARNING,
                "warning" to LoggerLevel.WARNING,
                "err" to LoggerLevel.ERROR,
                "error" to LoggerLevel.ERROR,
                "fatal" to LoggerLevel.FATAL,
                "silent" to LoggerLevel.SILENT
            )
            for ((name, expected) in stringLevels) {
                NullLogger.setMinLevel(name)
                expect(NullLogger.minLevel()).toBe(expected)
            }

            // Numeric string inversion: 7 - n
            for (n in 0..7) {
                NullLogger.setMinLevel(n.toString())
                expect(NullLogger.minLevel().value).toBe(7 - n)
            }

            // Direct integer levels 0..7
            var exitAttempts = 0
            NullLogger.exitHandler = { code ->
                exitAttempts++
                throw TestExitException(code)
            }

            for (lvl in 0..7) {
                NullLogger.setMinLevel(lvl)
                expect(NullLogger.minLevel().value).toBe(lvl)

                captured.entries.clear()
                val log = NullLogger("level=$lvl")
                log.gears("Gears")
                    .debug("Debug")
                    .debugging("Debugging")
                    .perf("Perf")
                    .performance("Performance")
                    .info("Info")
                    .information("Information")
                    .warn("Warn")
                    .warning("Warning")
                    .error("Error")

                var exitedWith: Int? = null
                try {
                    log.fatal("Fatal")
                } catch (e: TestExitException) {
                    exitedWith = e.code
                }
                expect(exitedWith).toBe(1)
                expect(captured.entries.all { it.level.value >= lvl }).toBe(true)
                expect(captured.entries.last().level).toBe(LoggerLevel.FATAL)
            }
            expect(exitAttempts).toBe(8)

            // Unknown numeric value lookup
            expect(LoggerLevel.fromValue(8)).toBeNull()
            expect(NullLoggerFormat.default().formatTag(" ??? ")).toContain("[ ??? ")
        }

        it("normalizes ColoredText names, single-letter aliases, numeric 0..255, and x/0x hex") {
            val aliases = listOf(
                "e" to "black", "E" to "black", "Black" to "black", "BLACK" to "black",
                "r" to "red", "R" to "red", "Red" to "red", "RED" to "red",
                "g" to "green", "G" to "green", "Green" to "green", "GREEN" to "green",
                "y" to "yellow", "Y" to "yellow", "Yellow" to "yellow", "YELLOW" to "yellow",
                "b" to "blue", "B" to "blue", "Blue" to "blue", "BLUE" to "blue",
                "m" to "magenta", "M" to "magenta", "Magenta" to "magenta", "MAGENTA" to "magenta",
                "c" to "cyan", "C" to "cyan", "Cyan" to "cyan", "CYAN" to "cyan",
                "w" to "white", "W" to "white", "White" to "white", "WHITE" to "white",
                "grey" to "blackBright", "gray" to "blackBright"
            )
            for ((input, expected) in aliases) {
                val ct = NullLogger.makeColored("txt", input)
                expect(ct.color).toBe(expected)
                expect(ct.toString()).toBe("txt")
            }

            // Numeric strings 0..7 map to named colors, 8..255 remain Int
            expect(ColoredText("a", "0").color).toBe("black")
            expect(ColoredText("a", "1").color).toBe("red")
            expect(ColoredText("a", "2").color).toBe("green")
            expect(ColoredText("a", "3").color).toBe("yellow")
            expect(ColoredText("a", "4").color).toBe("blue")
            expect(ColoredText("a", "5").color).toBe("magenta")
            expect(ColoredText("a", "6").color).toBe("cyan")
            expect(ColoredText("a", "7").color).toBe("white")
            expect(ColoredText("a", "42").color).toBe(42)
            expect(ColoredText("a", "255").color).toBe(255)

            // Hex x / 0x
            expect(ColoredText("a", "x00").color).toBe(0)
            expect(ColoredText("a", "xff").color).toBe(255)
            expect(ColoredText("a", "0x2a").color).toBe(42)

            // Raw Int stays Int
            expect(NullLogger.makeColored("raw", 196).color).toBe(196)
        }

        it("captures scope colors 0..255, hex, names, static levels, extend, group, and updateScopeName") {
            val captured = CapturingLoggerBackend()
            NullLogger.active = captured
            NullLogger.setMinLevel(LoggerLevel.GEARS)

            for (i in 0 until 255 step 17) {
                val hex = "x" + i.toString(16).padStart(2, '0')
                NullLogger.log(LoggerLevel.INFORMATION, listOf("$i:$i", "$hex:$hex"), listOf("Test"))
                expect(captured.entries.last().scopes.size).toBe(2)
            }

            NullLogger.gears("g")
            NullLogger.debug("d")
            NullLogger.debugging("dd")
            NullLogger.perf("p")
            NullLogger.performance("pp")
            NullLogger.info("i")
            NullLogger.information("ii")
            NullLogger.warn("w")
            NullLogger.warning("ww")
            NullLogger.error("e")
            expect(captured.entries.takeLast(10).map { it.level }).toEqual(
                listOf(
                    LoggerLevel.GEARS,
                    LoggerLevel.DEBUGGING,
                    LoggerLevel.DEBUGGING,
                    LoggerLevel.PERFORMANCE,
                    LoggerLevel.PERFORMANCE,
                    LoggerLevel.INFORMATION,
                    LoggerLevel.INFORMATION,
                    LoggerLevel.WARNING,
                    LoggerLevel.WARNING,
                    LoggerLevel.ERROR
                )
            )

            var log = NullLogger("Mocha").extend("green:Extended")
            expect(log.scopes).toEqual(listOf("Mocha", "green:Extended"))
            log.info("Hello", listOf(1, 2), mapOf("farm" to 43), Regex(".+"))
            expect(captured.entries.last().scopes).toEqual(
                listOf("Mocha", ColoredText("Extended", "green"))
            )

            log.updateScopeName("red:Updated")
            expect(log.scopeName()).toBe("red:Updated")
            log.updateScopeName("blue:Root", 0)
            expect(log.scopeName(0)).toBe("blue:Root")
            expect(log.scopeName(99)).toBeNull()
            expect(log.scopeName(-99)).toBeNull()

            log.group("cyan:Sub") { grouped ->
                expect(grouped.scopes).toEqual(listOf("blue:Root", "red:Updated", "cyan:Sub"))
                grouped.info("Inside group")
            }
            expect(captured.entries.last().scopes.last()).toEqual(ColoredText("Sub", "cyan"))
        }

        it("runs timer and timerAsync logging start, duration, and rethrowing errors") {
            val captured = CapturingLoggerBackend()
            NullLogger.active = captured
            NullLogger.setMinLevel(LoggerLevel.GEARS)

            val log = NullLogger("Svc")
            log.timer("SyncOp") { child ->
                child.info("working")
            }
            expect(captured.entries.size).toBe(3)
            expect(captured.entries[0].level).toBe(LoggerLevel.TIMER)
            expect(captured.entries[0].messages).toEqual(listOf("Running function", "SyncOp"))
            expect(captured.entries[1].level).toBe(LoggerLevel.INFORMATION)
            expect(captured.entries[2].level).toBe(LoggerLevel.TIMER)
            expect(captured.entries[2].messages.last().toString()).toContain("took ")

            captured.entries.clear()
            var asyncFailed = false
            try {
                log.timerAsync("AsyncOp") { child ->
                    delay(5L)
                    child.debug("before fail")
                    throw IllegalStateException("boom")
                }
            } catch (e: IllegalStateException) {
                asyncFailed = e.message == "boom"
            }
            expect(asyncFailed).toBe(true)
            expect(captured.entries.map { it.level }).toEqual(
                listOf(LoggerLevel.TIMER, LoggerLevel.DEBUGGING, LoggerLevel.ERROR, LoggerLevel.TIMER)
            )
        }

        it("writes formatted output to PassThrough for TextLoggerBackend and AnsiConsoleLoggerBackend") {
            val fixedFmt = NullLoggerFormat(
                tagMode = NullLoggerFormat.TagMode.DEFAULT,
                clock = { 1_700_000_000_000L } // Nov 14 2023 22:13:20.000 UTC
            )
            val outStream = PassThrough()
            val errStream = PassThrough()

            val textBackend = TextLoggerBackend(out = outStream, err = errStream, format = fixedFmt)
            NullLogger.active = textBackend
            NullLogger.setMinLevel(LoggerLevel.GEARS)

            val log = NullLogger("x2a:Cache", "NoColor")
            log.info("Fetched", mapOf("ok" to true), NullLogger.makeColored("plain", "red"))
            log.error("Failed", KNodeBuffer.from("AB"))

            outStream.end().await()
            errStream.end().await()
            val outText = outStream.readAll().await().toString()
            val errText = errStream.readAll().await().toString()
            expect(outText).toContain("[Info  Nov 14 2023 22:13:20.000]\n")
            expect(outText).toContain("*Cache* *NoColor* Fetched")
            expect(outText).toContain("ok: true")
            expect(outText).toContain("plain\n\n")
            expect(outText.contains("\u001B[")).toBe(false)

            expect(errText).toContain("[Error Nov 14 2023 22:13:20.000]\n")
            expect(errText).toContain("*Cache* *NoColor* Failed <Buffer 41 42>")

            // AnsiConsoleLoggerBackend emits ANSI escapes
            val ansiOutStream = PassThrough()
            val ansiErrStream = PassThrough()
            val noTsFmt = NullLoggerFormat(tagMode = NullLoggerFormat.TagMode.NO_TIMESTAMP, clock = { 0L })
            val ansiBackend = AnsiConsoleLoggerBackend(out = ansiOutStream, err = ansiErrStream, format = noTsFmt)
            NullLogger.active = ansiBackend
            NullLogger("cyan:HTTP", "invalid:Plain").warn(NullLogger.makeColored("caution", "r"), NullLogger.makeColored("x", 196))
            ansiOutStream.end().await()
            val ansiOut = ansiOutStream.readAll().await().toString()
            expect(ansiOut).toContain("\u001B[33m[Warn ] \u001B[39m")
            expect(ansiOut).toContain("\u001B[36m*HTTP*\u001B[39m *Plain*")
            expect(ansiOut).toContain("\u001B[31mcaution\u001B[39m")
            expect(ansiOut).toContain("\u001B[38;5;196mx\u001B[39m")
        }

        it("resolves SilentLoggerBackend, LOGGER_IMPL, custom registered backends, and rejects unknown ids") {
            NullLogger.setMinLevel("Silent")
            expect(NullLogger.impl()).toBe(SilentLoggerBackend.ID)
            // Silent drops everything including fatal log call
            var exited = false
            NullLogger.exitHandler = { code ->
                exited = true
                throw TestExitException(code)
            }
            try {
                NullLogger("Quiet").fatal("should not emit")
            } catch (_: TestExitException) {
            }
            expect(exited).toBe(true)

            NullLogger.reset()
            val custom = CapturingLoggerBackend(id = "custom-mem")
            NullLogger.registerBackend("custom-mem") { custom }
            KNodeProcess.env["LOGGER_IMPL"] = "custom-mem"
            expect(NullLogger.impl()).toBe("custom-mem")
            NullLogger("App").info("via env")
            expect(custom.entries.size).toBe(1)

            // Format env flags
            KNodeProcess.env["LOGGER_NO_LINEDOWN"] = "1"
            expect(NullLoggerFormat.TagMode.fromEnv()).toBe(NullLoggerFormat.TagMode.NO_LINEDOWN)
            KNodeProcess.env["LOGGER_NO_TIMESTAMP"] = "1"
            expect(NullLoggerFormat.TagMode.fromEnv()).toBe(NullLoggerFormat.TagMode.NO_TIMESTAMP)

            // Unknown backend throws KNodeException
            NullLogger.reset()
            KNodeProcess.env["LOGGER_IMPL"] = "non-existent-backend"
            var errCode: String? = null
            try {
                NullLogger.impl()
            } catch (e: KNodeException) {
                errCode = e.code
            }
            expect(errCode).toBe("ERR_UNKNOWN_LOGGER_BACKEND")
        }
    }
}
