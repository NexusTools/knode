package com.nexustools.knode.nulllogger

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import java.util.ResourceBundle

@JestSuite("JvmNullLogger")
val jvmNullLoggerSuite = jestSuite("JvmNullLogger") {
    afterEach {
        NullLogger.reset()
    }

    it("maps LoggerLevel to System.Logger.Level and registers jvm-system backend") {
        val captured = mutableListOf<Triple<String, System.Logger.Level, String>>()
        val backend = JvmSystemLoggerBackend(
            loggerProvider = { name ->
                object : System.Logger {
                    override fun getName(): String = name
                    override fun isLoggable(level: System.Logger.Level): Boolean = true
                    override fun log(level: System.Logger.Level, msg: String?) {
                        captured.add(Triple(name, level, msg.orEmpty()))
                    }
                    override fun log(level: System.Logger.Level, bundle: ResourceBundle?, msg: String?, thrown: Throwable?) {
                        captured.add(Triple(name, level, msg.orEmpty()))
                    }
                    override fun log(level: System.Logger.Level, bundle: ResourceBundle?, format: String?, vararg params: Any?) {
                        captured.add(Triple(name, level, format.orEmpty()))
                    }
                }
            }
        )

        NullLogger.active = backend
        NullLogger.setMinLevel(LoggerLevel.GEARS)

        val log = NullLogger("cyan:Server", "Auth")
        log.gears("g").debug("d").perf("p").info("i").warn("w").error("e")
        NullLogger.log(LoggerLevel.FATAL, emptyList<String>(), listOf("f"))

        expect(captured.map { it.second }).toEqual(
            listOf(
                System.Logger.Level.TRACE,
                System.Logger.Level.DEBUG,
                System.Logger.Level.DEBUG,
                System.Logger.Level.INFO,
                System.Logger.Level.WARNING,
                System.Logger.Level.ERROR,
                System.Logger.Level.ERROR
            )
        )
        expect(captured[0].first).toBe("Server.Auth")
        expect(captured[0].third).toBe("g")
        expect(captured.last().first).toBe("NullLogger")
        expect(NullLoggerBackendSelector.registeredIds()).toContain(JvmSystemLoggerBackend.ID)
    }
}
