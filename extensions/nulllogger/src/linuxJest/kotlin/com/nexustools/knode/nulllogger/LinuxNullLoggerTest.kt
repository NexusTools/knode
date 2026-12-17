package com.nexustools.knode.nulllogger

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import platform.posix.LOG_CRIT
import platform.posix.LOG_DEBUG
import platform.posix.LOG_ERR
import platform.posix.LOG_INFO
import platform.posix.LOG_USER
import platform.posix.LOG_WARNING

@JestSuite("LinuxNullLogger")
val linuxNullLoggerSuite = jestSuite("LinuxNullLogger") {
    afterEach {
        NullLogger.reset()
    }

    it("maps LoggerLevel to LOG_USER syslog priorities and formats payload") {
        val calls = mutableListOf<Pair<Int, String>>()
        val backend = SyslogBackend(
            ident = "knode-test",
            syslogSink = { pri, msg -> calls.add(pri to msg) }
        )

        NullLogger.active = backend
        NullLogger.setMinLevel(LoggerLevel.GEARS)
        val log = NullLogger("cyan:Daemon")
        log.gears("g").debug("d").perf("p").info("i").warn("w").error("e")
        NullLogger.log(LoggerLevel.FATAL, log, listOf("f"))

        expect(calls.map { it.first }).toEqual(
            listOf(
                LOG_USER or LOG_DEBUG,
                LOG_USER or LOG_DEBUG,
                LOG_USER or LOG_INFO,
                LOG_USER or LOG_INFO,
                LOG_USER or LOG_WARNING,
                LOG_USER or LOG_ERR,
                LOG_USER or LOG_CRIT
            )
        )
        expect(calls[0].second).toBe("*Daemon* g")
        expect(NullLoggerBackendSelector.registeredIds()).toContain(SyslogBackend.ID)
    }

    it("allocates persistent native ident for openlog and releases it on close") {
        val backend = SyslogBackend(ident = "knode-persistent-test")
        NullLogger.active = backend
        NullLogger.setMinLevel(LoggerLevel.INFORMATION)
        expect(backend.hasPersistentIdent).toBe(false)
        NullLogger("Syslog").info("persistent ident check")
        expect(backend.hasPersistentIdent).toBe(true)
        backend.close()
        expect(backend.hasPersistentIdent).toBe(false)
    }
}
