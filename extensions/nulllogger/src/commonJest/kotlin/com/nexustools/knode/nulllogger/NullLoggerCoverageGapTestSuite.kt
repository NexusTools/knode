package com.nexustools.knode.nulllogger

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.modules.stream.PassThrough
import com.nexustools.knode.runtime.KNodeProcess

private class SentinelExitError(val code: Int) : RuntimeException("sentinel-exit-$code")

private class RecordingNullLoggerBackend(
    override val id: String = "recording"
) : NullLoggerBackend {
    val entries = mutableListOf<Triple<LoggerLevel, List<Any>, List<Any?>>>()
    override fun log(level: LoggerLevel, scopes: List<Any>, messages: List<Any?>) {
        entries.add(Triple(level, scopes, messages))
    }
}

@JestSuite("NullLoggerCoverageGap")
val nullLoggerCoverageGapSuite: JestSuiteNode = jestSuite("NullLoggerCoverageGap") {
    val envKeys = listOf("VERBOSE", "LOGGER_NO_TIMESTAMP", "LOGGER_NO_LINEDOWN", "NULLLOGGER_NO_COLOR", "LOGGER_IMPL")
    val savedEnv = linkedMapOf<String, String?>()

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
        for (k in envKeys) {
            val prev = savedEnv[k]
            if (prev == null) KNodeProcess.env.remove(k) else KNodeProcess.env[k] = prev
        }
    }

    it("covers ColoredText ANSI/CSS/xterm256 ranges and equality") {
        val red = ColoredText("err", "r")
        val redFull = ColoredText("err", "RED")
        expect(red).toEqual(redFull)
        expect(red.hashCode()).toEqual(redFull.hashCode())
        expect(red == ColoredText("other", "red")).toBe(false)
        expect(red == ColoredText("err", "blue")).toBe(false)
        expect(red.equals("err")).toBe(false)
        expect(red.toString()).toBe("err")
        expect(red.toAnsiWrapped()).toBe("\u001B[31merr\u001B[39m")
        expect(red.toCssColor()).toBe("#cd3131")

        // Numeric basic 0..7 -> normalized basic names, >=8 -> numeric index
        val idx1 = ColoredText("r", "1")
        expect(idx1.color).toBe("red")
        expect(idx1.toCssColor()).toBe("#cd3131")

        val bright9 = ColoredText("br", 9)
        expect(bright9.toAnsiWrapped()).toBe("\u001B[38;5;9mbr\u001B[39m")
        expect(bright9.toCssColor()).toBe("#f14c4c")

        // 6x6x6 color cube (with zero component 0 and non-zero component 1..5)
        val cubeZero = ColoredText("cz", "0x10") // 16 -> r=0, g=0, b=0
        expect(cubeZero.toCssColor()).toBe("#000000")
        val cubeRgb = ColoredText("rgb", "xC4") // 196 -> r=5(255), g=0, b=0
        expect(cubeRgb.toCssColor()).toBe("#ff0000")
        val cubeMid = ColoredText("mid", 231) // r=255, g=255, b=255
        expect(cubeMid.toCssColor()).toBe("#ffffff")

        // Grayscale ramp 232..255
        val gray = ColoredText("gray", 232) // 8 -> #080808
        expect(gray.toCssColor()).toBe("#080808")

        // Out-of-range xterm index and unknown named color
        val lowInvalid = ColoredText("low", -1)
        val highInvalid = ColoredText("high", 256)
        val unknown = ColoredText("unk", "notAColor")
        expect(lowInvalid.toAnsiWrapped()).toBe("low")
        expect(highInvalid.toAnsiWrapped()).toBe("high")
        expect(unknown.toAnsiWrapped()).toBe("unk")
        expect(lowInvalid.toCssColor()).toBeNull()
        expect(highInvalid.toCssColor()).toBeNull()
        expect(unknown.toCssColor()).toBeNull()
    }

    it("covers LoggerLevel labels and NullLoggerFormat tag modes, scopes, messages, and edge dates") {
        expect(LoggerLevel.entries.map { it.levelLabel() }).toEqual(
            listOf("Gears", "Debug", "Perf ", "Timer", "Info ", "Warn ", "Error", "Fatal")
        )

        val fixedClock = { 1_709_208_045_009L } // 2024-02-29T12:00:45.009Z (leap year + pad2/pad3 edges)
        val defaultFmt = NullLoggerFormat(NullLoggerFormat.TagMode.DEFAULT, fixedClock)
        val noLinedownFmt = NullLoggerFormat(NullLoggerFormat.TagMode.NO_LINEDOWN, fixedClock)
        val noTsFmt = NullLoggerFormat(NullLoggerFormat.TagMode.NO_TIMESTAMP, fixedClock)

        expect(defaultFmt.formatTag(LoggerLevel.INFORMATION)).toBe("[Info  Feb 29 2024 12:00:45.009]\n")
        expect(noLinedownFmt.formatTag(LoggerLevel.WARNING)).toBe("[Warn  Feb 29 2024 12:00:45.009] ")
        expect(noTsFmt.formatTag("Custom")).toBe("[Custom] ")

        // Negative epochMillis (pre-1970) and pad3 <10, <100, >=100
        expect(NullLoggerFormat.formatDate(-1L)).toBe("Dec 31 1969 23:59:59.999")
        expect(NullLoggerFormat.formatDate(42L)).toBe("Jan 1 1970 00:00:00.042")

        // formatScopes / formatMessages / formatLine edge branches
        expect(defaultFmt.formatScopes(emptyList())).toBe("")
        expect(
            defaultFmt.formatScopes(listOf(ColoredText("", "red"), "", 42, ColoredText("Net", "cyan")))
        ).toBe("*42* *Net*")
        expect(defaultFmt.formatMessages(emptyList(), colors = false)).toBe("")
        expect(
            defaultFmt.formatMessages(
                listOf("hello", ColoredText("warn", "red"), mapOf("k" to 1)),
                colors = false
            )
        ).toContain("hello warn")

        val scopeOnlyLine = noTsFmt.formatLine(LoggerLevel.DEBUGGING, listOf("HTTP"), emptyList())
        expect(scopeOnlyLine).toBe("[Debug] *HTTP*\n\n")
        val msgOnlyLine = noTsFmt.formatLine(LoggerLevel.ERROR, emptyList(), listOf("boom"))
        expect(msgOnlyLine).toBe("[Error] boom\n\n")

        expect(NullLoggerFormat.plainScopeName(ColoredText("Db", "blue"))).toBe("Db")
        expect(NullLoggerFormat.plainScopeName("cyan:Api")).toBe("Api")
        expect(NullLoggerFormat.plainScopeName("Plain")).toBe("Plain")
        expect(NullLoggerFormat.plainScopeName(99)).toBe("99")
    }

    it("covers AnsiConsoleLoggerBackend and TextLoggerBackend KNodeWritable constructors and all level colors") {
        val ansiOutStream = PassThrough()
        val ansiErrStream = PassThrough()

        val fmt = NullLoggerFormat(NullLoggerFormat.TagMode.NO_TIMESTAMP)
        val ansiBackend = AnsiConsoleLoggerBackend(out = ansiOutStream, err = ansiErrStream, format = fmt)
        NullLogger.active = ansiBackend
        NullLogger.setMinLevel(LoggerLevel.INFORMATION)
        // Filtered below minLevel
        ansiBackend.log(LoggerLevel.DEBUGGING, emptyList(), listOf("ignored"))

        NullLogger.setMinLevel(LoggerLevel.GEARS)
        for (lvl in LoggerLevel.entries) {
            ansiBackend.log(lvl, listOf(ColoredText("Tag", "cyan")), listOf(ColoredText("val", "yellow")))
        }
        ansiOutStream.end().await()
        ansiErrStream.end().await()
        val joinedOut = ansiOutStream.readAll().await().toString()
        val joinedErr = ansiErrStream.readAll().await().toString()
        expect(joinedOut.contains("ignored")).toBe(false)
        expect(joinedOut).toContain("\u001B[90m[Gears] \u001B[39m")
        expect(joinedOut).toContain("\u001B[37m[Debug] \u001B[39m")
        expect(joinedOut).toContain("\u001B[34m[Perf ] \u001B[39m")
        expect(joinedOut).toContain("\u001B[34m[Timer] \u001B[39m")
        expect(joinedOut).toContain("[Info ] ")
        expect(joinedOut).toContain("\u001B[33m[Warn ] \u001B[39m")
        expect(joinedErr).toContain("\u001B[31m[Error] \u001B[39m")
        expect(joinedErr).toContain("\u001B[31m[Fatal] \u001B[39m")

        val textOutStream = PassThrough()
        val textErrStream = PassThrough()

        val textBackend = TextLoggerBackend(out = textOutStream, err = textErrStream, format = fmt)
        expect(textBackend.supportsColors).toBe(false)
        NullLogger.setMinLevel(LoggerLevel.WARNING)
        textBackend.log(LoggerLevel.INFORMATION, emptyList(), listOf("skipped"))
        textBackend.log(LoggerLevel.WARNING, listOf("S"), listOf("warned"))
        textBackend.log(LoggerLevel.ERROR, listOf("S"), listOf("errored"))
        textOutStream.end().await()
        textErrStream.end().await()
        expect(textOutStream.readAll().await().toString()).toBe("[Warn ] *S* warned\n\n")
        expect(textErrStream.readAll().await().toString()).toBe("[Error] *S* errored\n\n")
    }

    it("covers NullLogger configure, selector blank-id validation, fatal, timer error rethrow, and static log") {
        // Blank backend id throws ERR_INVALID_ARG_VALUE
        var blankErr: KNodeException? = null
        try {
            NullLogger.registerBackend("   ") { RecordingNullLoggerBackend() }
        } catch (e: KNodeException) {
            blankErr = e
        }
        expect(blankErr?.code).toBe("ERR_INVALID_ARG_VALUE")

        val rec = RecordingNullLoggerBackend(id = "rec-custom")
        NullLogger.registerBackend("rec-custom") { rec }
        NullLogger.configure(
            minLevel = LoggerLevel.GEARS,
            impl = "rec-custom",
            noColor = true,
            tagMode = NullLoggerFormat.TagMode.NO_LINEDOWN
        )
        expect(NullLogger.impl()).toBe("rec-custom")
        expect(NullLogger.currentFormat().tagMode).toBe(NullLoggerFormat.TagMode.NO_LINEDOWN)

        // Switching unpinned SILENT <-> non-SILENT resets default backend resolution
        NullLogger.configure(minLevel = LoggerLevel.INFORMATION, impl = "")
        NullLogger.setMinLevel(LoggerLevel.FATAL)
        expect(NullLogger.impl()).toBe(SilentLoggerBackend.ID)
        NullLogger.setMinLevel(LoggerLevel.DEBUGGING)
        expect(NullLogger.impl() != SilentLoggerBackend.ID).toBe(true)

        // Explicit backend + static NullLogger.log with String / List / non-String scopes
        NullLogger.active = rec
        NullLogger.setMinLevel(LoggerLevel.GEARS)
        NullLogger.log(LoggerLevel.INFORMATION, "SingleScope", listOf("m1"))
        NullLogger.log(LoggerLevel.INFORMATION, listOf("cyan:A", null, "B"), listOf("m2"))
        NullLogger.log(LoggerLevel.INFORMATION, 777, listOf("m3"))
        expect(rec.entries[0].second).toEqual(listOf("SingleScope"))
        expect(rec.entries[1].second.map { NullLoggerFormat.plainScopeName(it) }).toEqual(listOf("A", "B"))
        expect(rec.entries[2].second).toEqual(listOf("777"))

        // Instance & companion fatal() log FATAL and invoke exitHandler
        var exitCode = 0
        NullLogger.exitHandler = { code ->
            exitCode = code
            throw SentinelExitError(code)
        }
        var caughtCompFatal = false
        try {
            NullLogger.fatal("comp-fatal")
        } catch (_: SentinelExitError) {
            caughtCompFatal = true
        }
        expect(caughtCompFatal).toBe(true)
        expect(exitCode).toBe(1)

        // timer() and timerAsync() error paths rethrow and emit ERROR + TIMER
        val tLogger = NullLogger("Svc")
        var syncErrCaught = false
        try {
            tLogger.timer("failSync") { throw IllegalStateException("sync-boom") }
        } catch (_: IllegalStateException) {
            syncErrCaught = true
        }
        expect(syncErrCaught).toBe(true)

        NullLogger.reset()
        NullLogger.active = rec
        NullLogger.setMinLevel(LoggerLevel.GEARS)
        var asyncErrCaught = false
        try {
            tLogger.timerAsync("failAsync") { throw IllegalArgumentException("async-boom") }
        } catch (_: IllegalArgumentException) {
            asyncErrCaught = true
        }
        expect(asyncErrCaught).toBe(true)
        expect(rec.entries.any { it.first == LoggerLevel.ERROR && it.third.contains("errored:") }).toBe(true)

        // Instance fatal(), non-throwing timerAsync() return, default configure()/log(), and unpinned SILENT backend clear
        NullLogger.exitHandler = { code ->
            exitCode = code
            throw SentinelExitError(code)
        }
        var instFatalCaught = false
        try {
            tLogger.fatal("inst-fatal")
        } catch (_: SentinelExitError) {
            instFatalCaught = true
        }
        expect(instFatalCaught).toBe(true)

        val returned = tLogger.timerAsync("okAsync") { child ->
            child.info("inside-async-timer")
        }
        expect(returned).toBe(tLogger)

        NullLogger.configure()
        expect(NullLogger.impl() != rec.id).toBe(true)
        NullLogger.active = rec
        NullLogger.setMinLevel(LoggerLevel.GEARS)
        NullLogger.log(LoggerLevel.INFORMATION, messages = listOf("default-scope-msg"))
        expect(rec.entries.any { it.second.isEmpty() && it.third == listOf("default-scope-msg") }).toBe(true)

        // Clear unpinned activeBackend when switching to SILENT
        NullLogger.reset()
        NullLoggerBackendSelector.resetDefaults()
        NullLogger.setMinLevel(LoggerLevel.INFORMATION)
        expect(NullLogger.impl() != SilentLoggerBackend.ID).toBe(true)
        NullLogger.setMinLevel(LoggerLevel.SILENT)
        expect(NullLogger.impl()).toBe(SilentLoggerBackend.ID)

        // 0-arg and 1-arg backend convenience constructors
        NullLogger.setMinLevel(LoggerLevel.INFORMATION)
        val ansiStream = PassThrough()
        val textStream = PassThrough()
        val ansiSingle = AnsiConsoleLoggerBackend(out = ansiStream)
        val textSingle = TextLoggerBackend(out = textStream)
        val ansiDefault = AnsiConsoleLoggerBackend()
        val textDefault = TextLoggerBackend()
        expect(ansiDefault.supportsColors).toBe(true)
        expect(textDefault.supportsColors).toBe(false)
        ansiSingle.log(LoggerLevel.INFORMATION, listOf("A"), listOf("ansi1"))
        textSingle.log(LoggerLevel.INFORMATION, listOf("T"), listOf("text1"))
        ansiStream.end().await()
        textStream.end().await()
        expect((ansiStream.readAll().await()?.toByteArray()?.decodeToString() ?: "")).toContain("ansi1")
        expect((textStream.readAll().await()?.toByteArray()?.decodeToString() ?: "")).toContain("text1")
        NullLogger.reset()
    }
}
