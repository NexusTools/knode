package com.nexustools.knode.nulllogger

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("MingwNullLogger")
val mingwNullLoggerSuite = jestSuite("MingwNullLogger") {
    afterEach {
        NullLogger.reset()
    }

    it("forwards formatted entries to OutputDebugStringW sink and stderr") {
        val debugLines = mutableListOf<String>()
        val errLines = mutableListOf<String>()
        val fmt = NullLoggerFormat(tagMode = NullLoggerFormat.TagMode.NO_TIMESTAMP)
        val backend = WindowsDebugOutputBackend(
            debugSink = { debugLines.add(it) },
            errWriter = { errLines.add(it) },
            format = fmt
        )

        NullLogger.active = backend
        NullLogger.setMinLevel(LoggerLevel.WARNING)
        val log = NullLogger("WinSvc")
        log.info("ignored")
        log.warn("watch out")
        log.error("broken")

        expect(debugLines.size).toBe(2)
        expect(errLines.size).toBe(2)
        expect(debugLines[0]).toBe("[Warn ] *WinSvc* watch out\n\n")
        expect(debugLines[1]).toBe("[Error] *WinSvc* broken\n\n")
        expect(NullLoggerBackendSelector.registeredIds()).toContain(WindowsDebugOutputBackend.ID)
    }
}
