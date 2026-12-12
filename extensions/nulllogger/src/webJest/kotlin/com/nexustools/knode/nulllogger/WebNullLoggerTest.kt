package com.nexustools.knode.nulllogger

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("WebNullLogger")
val webNullLoggerSuite = jestSuite("WebNullLogger") {
    afterEach {
        NullLogger.reset()
    }

    it("formats %c CSS arguments and routes console methods by LoggerLevel") {
        val calls = mutableListOf<Pair<String, List<Any?>>>()
        val bridge = object : BrowserConsoleBridge {
            override fun logToConsole(method: String, args: List<Any?>) {
                calls.add(method to args)
            }
        }
        val fmt = NullLoggerFormat(tagMode = NullLoggerFormat.TagMode.NO_TIMESTAMP)
        val backend = BrowserConsoleBackend(consoleBridge = bridge, format = fmt)

        NullLogger.active = backend
        NullLogger.setMinLevel(LoggerLevel.GEARS)

        val log = NullLogger("cyan:WebUI")
        log.debug("100% ready")
        log.info(NullLogger.makeColored("ok", "g"))
        log.warn("slow")
        log.error("failed")

        expect(calls.map { it.first }).toEqual(listOf("debug", "info", "warn", "error"))
        val debugFmt = calls[0].second.first() as String
        expect(debugFmt).toContain("%c[Debug]%c")
        expect(debugFmt).toContain("%c*WebUI*%c")
        expect(calls[0].second).toContain("100% ready")

        val infoFmt = calls[1].second.first() as String
        expect(infoFmt).toContain("%cok%c")
        expect(calls[1].second).toContain("color:#0dbc79")

        expect(NullLoggerBackendSelector.registeredIds()).toContain(BrowserConsoleBackend.ID)
    }
}
