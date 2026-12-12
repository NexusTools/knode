package com.nexustools.knode.nulllogger

import android.util.Log
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("AndroidNullLogger")
val androidNullLoggerSuite = jestSuite("AndroidNullLogger") {
    afterEach {
        NullLogger.reset()
    }

    it("maps LoggerLevel to android.util.Log priorities and truncates tags pre-API 26") {
        val records = mutableListOf<Triple<Int, String, String>>()
        val preOreoBackend = AndroidLogBackend(
            logSink = { priority, tag, msg -> records.add(Triple(priority, tag, msg)) },
            sdkIntProvider = { 24 }
        )

        NullLogger.active = preOreoBackend
        NullLogger.setMinLevel(LoggerLevel.GEARS)

        val log = NullLogger("RootScope", "cyan:VeryLongAndroidLoggerTagExceeding23Chars")
        log.gears("g")
            .debug("d")
            .perf("p")
            .info("i")
            .warn("w")
            .error("e")

        NullLogger.log(LoggerLevel.FATAL, log, listOf("f"))

        expect(records.map { it.first }).toEqual(
            listOf(Log.VERBOSE, Log.DEBUG, Log.DEBUG, Log.INFO, Log.WARN, Log.ERROR, Log.ASSERT)
        )
        expect(records[0].second).toBe("VeryLongAndroidLoggerTa")
        expect(records[0].second.length).toBe(23)
        expect(records[0].third).toBe("*RootScope* g")

        // API >= 26 preserves full tag, and empty scope falls back to "NullLogger"
        records.clear()
        val api26Backend = AndroidLogBackend(
            logSink = { priority, tag, msg -> records.add(Triple(priority, tag, msg)) },
            sdkIntProvider = { 33 }
        )
        NullLogger.active = api26Backend
        NullLogger("VeryLongAndroidLoggerTagExceeding23Chars").info("full-tag")
        NullLogger().warn("unscoped")

        expect(records[0].second).toBe("VeryLongAndroidLoggerTagExceeding23Chars")
        expect(records[0].third).toBe("full-tag")
        expect(records[1].second).toBe("NullLogger")
        expect(records[1].third).toBe("unscoped")
    }
}
