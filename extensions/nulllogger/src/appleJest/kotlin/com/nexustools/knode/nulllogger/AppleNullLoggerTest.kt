package com.nexustools.knode.nulllogger

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("AppleNullLogger")
val appleNullLoggerSuite = jestSuite("AppleNullLogger") {
    afterEach {
        NullLogger.reset()
    }

    it("maps LoggerLevel to os_log_type_t and joins scope chain into category") {
        val entries = mutableListOf<List<Any>>()
        val backend = AppleOsLogBackend(
            subsystem = "com.nexustools.knode.test",
            emitSink = { sub, cat, type, msg -> entries.add(listOf(sub, cat, type, msg)) }
        )
        NullLogger.active = backend
        NullLogger.setMinLevel(LoggerLevel.GEARS)

        val log = NullLogger("cyan:Net", "HTTP")
        log.gears("g").debug("d").perf("p").info("i").warn("w").error("e")
        NullLogger.log(LoggerLevel.FATAL, emptyList<String>(), listOf("f"))

        expect(entries.map { it[2] }).toEqual(
            listOf(
                AppleOsLogBackend.OS_LOG_TYPE_DEBUG,
                AppleOsLogBackend.OS_LOG_TYPE_DEBUG,
                AppleOsLogBackend.OS_LOG_TYPE_INFO,
                AppleOsLogBackend.OS_LOG_TYPE_INFO,
                AppleOsLogBackend.OS_LOG_TYPE_DEFAULT,
                AppleOsLogBackend.OS_LOG_TYPE_ERROR,
                AppleOsLogBackend.OS_LOG_TYPE_FAULT
            )
        )
        expect(entries[0][0]).toBe("com.nexustools.knode.test")
        expect(entries[0][1]).toBe("Net.HTTP")
        expect(entries[0][3]).toBe("g")
        expect(entries.last()[1]).toBe("NullLogger")
    }
}
