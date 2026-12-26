package com.nexustools.knode.nulllogger.js

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nulllogger.LoggerLevel
import com.nexustools.knode.nulllogger.NullLogger
import com.nexustools.knode.nulllogger.NullLoggerBackendSelector
import com.nexustools.knode.runtime.KNodeProcess
import kotlinx.coroutines.await
import kotlin.js.Promise

private class JsTestExitSentinel(val code: Int) : RuntimeException("js-exit-$code")

private fun hasNodeProcessEnv(): Boolean = js(
    "typeof globalThis.process !== 'undefined' && globalThis.process !== null && globalThis.process.env != null"
) as Boolean

private fun getNodeProcessEnv(key: String): String? {
    if (!hasNodeProcessEnv()) return null
    val raw: dynamic = js("globalThis.process.env")[key]
    return if (raw != null && raw !== undefined) raw.toString() else null
}

private fun setNodeProcessEnv(key: String, value: String?) {
    if (!hasNodeProcessEnv()) return
    val env: dynamic = js("globalThis.process.env")
    if (value == null) {
        js("(obj, k) => { delete obj[k]; }")(env, key)
    } else {
        env[key] = value
    }
}

@JestSuite("JsNullLogger")
val jsNullLoggerSuite = jestSuite("JsNullLogger") {
    val envKeys = listOf(
        "VERBOSE",
        "LOGGER_NO_TIMESTAMP",
        "LOGGER_NO_LINEDOWN",
        "NULLLOGGER_NO_COLOR",
        "LOGGER_IMPL"
    )
    val savedKNodeEnv = linkedMapOf<String, String?>()
    val savedProcessEnv = linkedMapOf<String, String?>()

    beforeEach {
        for (k in envKeys) {
            savedKNodeEnv[k] = KNodeProcess.env[k]
            KNodeProcess.env.remove(k)
            savedProcessEnv[k] = getNodeProcessEnv(k)
            setNodeProcessEnv(k, null)
        }
        JsNullLogger.reset()
        NullLoggerBackendSelector.resetDefaults()
    }

    afterEach {
        JsNullLogger.reset()
        NullLoggerBackendSelector.resetDefaults()
        for (k in envKeys) {
            val prevKNode = savedKNodeEnv[k]
            if (prevKNode == null) KNodeProcess.env.remove(k) else KNodeProcess.env[k] = prevKNode
            setNodeProcessEnv(k, savedProcessEnv[k])
        }
    }

    describe("JsNullLogger v2 ESM facade") {
        it("supports LoggerLevel, ColoredText, TagMode, and NullLoggerFormat") {
            expect(JsLoggerLevel.SILENT).toBe(JsLoggerLevel.FATAL)
            expect(JsLoggerLevel.fromValue(0)).toBe(JsLoggerLevel.GEARS)
            expect(JsLoggerLevel.fromValue(4)).toBe(JsLoggerLevel.INFORMATION)
            expect(JsLoggerLevel.fromValue(99)).toBeNull()
            expect(JsLoggerLevel.WARNING.levelLabel()).toBe("Warn ")

            val c1 = JsNullLogger.makeColored("warn", "r")
            val c2 = JsColoredText("warn", "red")
            val cNum = JsNullLogger.makeColored("x", 196)
            expect(c1 == c2).toBe(true)
            expect(c1.hashCode()).toEqual(c2.hashCode())
            expect(c1.toString()).toBe("warn")
            expect(cNum.color).toBe(196)

            val fmt = JsNullLoggerFormat(
                tagMode = JsNullLoggerTagMode.NO_TIMESTAMP,
                clock = { 1_700_000_000_000.0 }
            )
            expect(fmt.tagMode).toBe(JsNullLoggerTagMode.NO_TIMESTAMP)
            expect(fmt.formatTag(JsLoggerLevel.INFORMATION)).toBe("[Info ] ")
            expect(fmt.formatTag("Custom")).toBe("[Custom] ")
            expect(JsNullLoggerFormat.formatDate(1_700_000_000_000.0)).toBe("Nov 14 2023 22:13:20.000")

            val parsed = JsNullLoggerFormat.parseScopes(arrayOf("cyan:HTTP", "Auth"))
            expect(parsed.size).toEqual(2)
            expect(parsed[0] is JsColoredText).toBe(true)
            expect(JsNullLoggerFormat.plainScopeName(parsed[0])).toBe("HTTP")
            expect(JsNullLoggerFormat.plainScopeName("Plain")).toBe("Plain")

            val formattedScopes = fmt.formatScopes(parsed) { ct -> "<${ct.color}:${ct.text}>" }
            expect(formattedScopes).toBe("<cyan:*HTTP*> *Auth*")
            val formattedMsgs = fmt.formatMessages(arrayOf("hello", c1)) { ct -> "[${ct.color}:${ct.text}]" }
            expect(formattedMsgs).toBe("hello [red:warn]")
            val line = fmt.formatLine(JsLoggerLevel.WARNING, arrayOf("API"), arrayOf("slow"))
            expect(line).toBe("[Warn ] *API* slow\n\n")
            expect(JsNullLoggerFormat.default().tagMode).toBe(JsNullLoggerTagMode.DEFAULT)
        }

        it("supports scopes, chainable methods, extend, group, updateScopeName, fatal, and static shortcuts") {
            val mem = JsMemoryLoggerBackend(
                buffer = JsNullLoggerMemoryBuffer(capacity = 50),
                format = JsNullLoggerFormat(JsNullLoggerTagMode.NO_TIMESTAMP)
            )
            JsNullLogger.active = mem
            expect(JsNullLogger.active).toBe(mem)
            expect(JsNullLogger.impl()).toBe(JsMemoryLoggerBackend.ID)

            JsNullLogger.setMinLevel(JsLoggerLevel.GEARS)
            expect(JsNullLogger.minLevel()).toBe(JsLoggerLevel.GEARS)

            val log = JsNullLogger("cyan:Root", "Sub")
            expect(log.scopes.toList()).toEqual(listOf("cyan:Root", "Sub"))

            val chained = log
                .gears("g")
                .debugging("d1")
                .debug("d2")
                .performance("p1")
                .perf("p2")
                .information("i1")
                .info("i2", JsNullLogger.makeColored("ok", "green"))
                .warning("w1")
                .warn("w2")
                .error("e1")
            expect(chained).toBe(log)
            expect(mem.buffer.size).toEqual(10)

            val extended = log.extend("yellow:Leaf")
            expect(extended.scopes.toList()).toEqual(listOf("cyan:Root", "Sub", "yellow:Leaf"))

            log.updateScopeName("red:Updated")
            expect(log.scopeName()).toBe("red:Updated")
            expect(log.scopeName(0)).toBe("cyan:Root")
            expect(log.scopeName(99)).toBeNull()

            log.group("blue:Grouped") { g ->
                g.info("inside-group")
            }
            expect(mem.buffer.tail(1)[0].scopes.toList()).toEqual(listOf("Root", "Updated", "Grouped"))

            // Companion static shortcuts & log()
            JsNullLogger.gears("sg")
            JsNullLogger.debug("sd")
            JsNullLogger.debugging("sdd")
            JsNullLogger.perf("sp")
            JsNullLogger.performance("spp")
            JsNullLogger.info("si")
            JsNullLogger.information("sii")
            JsNullLogger.warn("sw")
            JsNullLogger.warning("sww")
            JsNullLogger.error("se")
            JsNullLogger.log(JsLoggerLevel.WARNING, arrayOf("cyan:Static"), arrayOf("msg"))
            expect(mem.buffer.tail(1)[0].scopes.toList()).toEqual(listOf("Static"))

            var exitCode = -1
            JsNullLogger.exitHandler = { code ->
                exitCode = code
                throw JsTestExitSentinel(code)
            }
            var fatalCaught = false
            try {
                log.fatal("fatal-inst")
            } catch (_: JsTestExitSentinel) {
                fatalCaught = true
            }
            expect(fatalCaught).toBe(true)
            expect(exitCode).toBe(1)

            var staticFatalCaught = false
            try {
                JsNullLogger.fatal("fatal-static")
            } catch (_: JsTestExitSentinel) {
                staticFatalCaught = true
            }
            expect(staticFatalCaught).toBe(true)
        }

        it("supports timer (sync & Promise-returning) and timerAsync") {
            val mem = JsMemoryLoggerBackend(
                buffer = JsNullLoggerMemoryBuffer(capacity = 50),
                format = JsNullLoggerFormat(JsNullLoggerTagMode.NO_TIMESTAMP)
            )
            JsNullLogger.active = mem
            JsNullLogger.setMinLevel(JsLoggerLevel.GEARS)

            val log = JsNullLogger("TimerSvc")

            // Sync timer
            val syncRet = log.timer("syncOk") { child ->
                child.info("sync-step")
            }
            expect(syncRet).toBe(log)
            expect(mem.buffer.snapshot().map { it.level }).toEqual(
                listOf(JsLoggerLevel.TIMER, JsLoggerLevel.INFORMATION, JsLoggerLevel.TIMER)
            )

            // Sync timer throwing error
            var syncFailed = false
            try {
                log.timer("syncErr") { throw IllegalStateException("sync-fail") }
            } catch (e: IllegalStateException) {
                syncFailed = e.message == "sync-fail"
            }
            expect(syncFailed).toBe(true)

            // Promise-returning timer() resolve & reject
            mem.buffer.clear()
            val promiseRet = log.timer("promiseOk") { child ->
                Promise<Int> { resolve, _ ->
                    child.debug("async-in-timer")
                    resolve(123)
                }
            }
            @Suppress("UNCHECKED_CAST")
            val resolvedTimerVal = (promiseRet as Promise<Int>).await()
            expect(resolvedTimerVal).toEqual(123)
            expect(mem.buffer.snapshot().map { it.level }).toEqual(
                listOf(JsLoggerLevel.TIMER, JsLoggerLevel.DEBUGGING, JsLoggerLevel.TIMER)
            )

            mem.buffer.clear()
            var timerPromiseRejected = false
            try {
                @Suppress("UNCHECKED_CAST")
                val rejPromise = log.timer("promiseErr") { _ ->
                    Promise.reject(IllegalStateException("timer-promise-boom"))
                } as Promise<Any?>
                rejPromise.await()
            } catch (e: IllegalStateException) {
                timerPromiseRejected = e.message == "timer-promise-boom"
            }
            expect(timerPromiseRejected).toBe(true)
            expect(mem.buffer.snapshot().map { it.level }).toEqual(
                listOf(JsLoggerLevel.TIMER, JsLoggerLevel.ERROR, JsLoggerLevel.TIMER)
            )

            // timerAsync() resolving, rejecting, and sync throw
            mem.buffer.clear()
            val asyncVal = log.timerAsync("asyncOk") { child ->
                Promise<String> { resolve, _ ->
                    child.info("async-body")
                    resolve("done")
                }
            }.await()
            expect(asyncVal).toBe("done")
            expect(mem.buffer.snapshot().last().message).toContain("took ")

            var asyncRejected = false
            try {
                log.timerAsync("asyncErr") { _ ->
                    Promise.reject(IllegalArgumentException("async-boom"))
                }.await()
            } catch (e: IllegalArgumentException) {
                asyncRejected = e.message == "async-boom"
            }
            expect(asyncRejected).toBe(true)
            expect(mem.buffer.snapshot().any { it.level == JsLoggerLevel.ERROR && it.message.contains("errored:") }).toBe(true)

            mem.buffer.clear()
            var syncThrowRejected = false
            try {
                log.timerAsync("asyncSyncThrow") { _ ->
                    throw IllegalStateException("sync-inside-async")
                }.await()
            } catch (e: IllegalStateException) {
                syncThrowRejected = e.message == "sync-inside-async"
            }
            expect(syncThrowRejected).toBe(true)
            expect(mem.buffer.snapshot().map { it.level }).toEqual(
                listOf(JsLoggerLevel.TIMER, JsLoggerLevel.ERROR, JsLoggerLevel.TIMER)
            )
        }

        it("supports MemoryBuffer queries, Composite, Text, Ansi, Silent, custom backends, and relays") {
            val outLines = mutableListOf<String>()
            val errLines = mutableListOf<String>()
            val fmt = JsNullLoggerFormat(JsNullLoggerTagMode.NO_TIMESTAMP)

            val text = JsTextLoggerBackend(
                outWriter = { outLines.add(it) },
                errWriter = { errLines.add(it) },
                format = fmt
            )
            val ansiLines = mutableListOf<String>()
            val ansi = JsAnsiConsoleLoggerBackend(
                outWriter = { ansiLines.add(it) },
                errWriter = { ansiLines.add(it) },
                format = fmt
            )
            val mem = JsMemoryLoggerBackend(JsNullLoggerMemoryBuffer(capacity = 3), fmt)
            val composite = JsCompositeLoggerBackend(mem, text, ansi)
            expect(composite.id).toBe(JsCompositeLoggerBackend.ID)
            expect(composite.supportsColors).toBe(true)

            JsNullLogger.active = composite
            JsNullLogger.setMinLevel(JsLoggerLevel.INFORMATION)

            val log = JsNullLogger("cyan:Comp")
            log.debug("filtered")
            log.info("one")
            log.warn("two")
            log.error("three")
            log.warn("four")

            expect(outLines.size).toEqual(3)
            expect(errLines.size).toEqual(1)
            expect(ansiLines.size).toEqual(4)
            expect(ansiLines[0]).toContain("\u001B[36m*Comp*\u001B[39m")
            expect(mem.buffer.size).toEqual(3)
            expect(mem.buffer.tail(2).map { it.message }).toEqual(listOf("three", "four"))
            expect(mem.buffer.since(mem.buffer.snapshot().first().sequence).size).toEqual(2)
            expect(mem.buffer.filter(JsLoggerLevel.ERROR).size).toEqual(1)
            expect(mem.buffer.exportText(JsLoggerLevel.ERROR)).toContain("three")

            val observedSeqs = mutableListOf<Double>()
            val disposeEntry = mem.buffer.onEntry { observedSeqs.add(it.sequence) }
            mem.buffer.append(JsNullLoggerEntry(timestampMs = 42.0, level = JsLoggerLevel.WARNING, message = "manual"))
            expect(observedSeqs.size).toEqual(1)
            disposeEntry()
            mem.buffer.clear()
            expect(mem.buffer.size).toEqual(0)

            // Plain JS object relay & MemoryBuffer relay
            val jsRelayCaptured = mutableListOf<JsNullLoggerEntry>()
            val plainRelay: dynamic = js("({})")
            plainRelay.minLevel = JsLoggerLevel.GEARS
            plainRelay.onLog = { e: JsNullLoggerEntry -> jsRelayCaptured.add(e) }

            val disposeRelay = JsNullLogger.addRelay(plainRelay)
            log.gears("relay-gears")
            expect(jsRelayCaptured.size).toEqual(1)
            expect(jsRelayCaptured[0].level).toBe(JsLoggerLevel.GEARS)

            JsNullLogger.removeRelay(plainRelay)
            log.error("after-remove")
            expect(jsRelayCaptured.size).toEqual(1)
            disposeRelay()

            JsNullLogger.addRelay(plainRelay)
            JsNullLogger.clearRelays()
            log.error("after-clear")
            expect(jsRelayCaptured.size).toEqual(1)

            // Custom plain JS backend & BackendSelector
            val customCalls = mutableListOf<String>()
            val customBackend: dynamic = js("({})")
            customBackend.id = "js-custom"
            customBackend.supportsColors = false
            customBackend.log = { lvl: JsLoggerLevel, scopes: Array<Any>, msgs: Array<Any?> ->
                customCalls.add("${lvl.name}:${scopes.joinToString(",")}:${msgs.joinToString(" ")}")
            }
            JsNullLoggerBackendSelector.registerBackend("js-custom") {
                customBackend.unsafeCast<JsNullLoggerBackend>()
            }
            expect(JsNullLoggerBackendSelector.registeredIds().toList()).toContain("js-custom")
            JsNullLogger.configure(
                JsNullLoggerConfigureOptions(
                    minLevel = JsLoggerLevel.DEBUGGING,
                    impl = "js-custom"
                )
            )
            expect(JsNullLogger.impl()).toBe("js-custom")
            JsNullLogger("cyan:UI").debug("rendered")
            expect(customCalls.size).toEqual(1)
            expect(customCalls[0]).toContain("DEBUGGING:UI:rendered")

            // Silent backend
            JsNullLogger.active = JsSilentLoggerBackend()
            expect(JsNullLogger.impl()).toBe(JsSilentLoggerBackend.ID)
        }

        it("supports JS rest-argument calls for constructors, extend, log methods, and static methods") {
            val mem = JsMemoryLoggerBackend(
                buffer = JsNullLoggerMemoryBuffer(capacity = 50),
                format = JsNullLoggerFormat(JsNullLoggerTagMode.NO_TIMESTAMP)
            )
            val textLines = mutableListOf<String>()
            val text = JsTextLoggerBackend(
                outWriter = { textLines.add(it) },
                errWriter = { textLines.add(it) },
                format = JsNullLoggerFormat(JsNullLoggerTagMode.NO_TIMESTAMP)
            )

            // CompositeLoggerBackend via real JS constructor with rest args, array arg, and 0 args
            val compCtor: dynamic = JsCompositeLoggerBackend::class.js
            val compRest = js("(C, a, b) => new C(a, b)")(compCtor, mem, text).unsafeCast<JsCompositeLoggerBackend>()
            val compArr = js("(C, arr) => new C(arr)")(compCtor, arrayOf(mem)).unsafeCast<JsCompositeLoggerBackend>()
            val compEmpty = js("(C) => new C()")(compCtor).unsafeCast<JsCompositeLoggerBackend>()
            expect(compEmpty.id).toBe(JsCompositeLoggerBackend.ID)
            expect(compArr.id).toBe(JsCompositeLoggerBackend.ID)

            JsNullLogger.active = compRest
            JsNullLogger.setMinLevel(JsLoggerLevel.GEARS)

            // NullLogger via real JS constructor: rest args, array arg, and 0 args
            val nlCtor: dynamic = JsNullLogger::class.js
            val jsLogRest = js("(C) => new C('HTTP', 'Router')")(nlCtor).unsafeCast<JsNullLogger>()
            val jsLogArr = js("(C) => new C(['RPC', 'V2'])")(nlCtor).unsafeCast<JsNullLogger>()
            val jsLogEmpty = js("(C) => new C()")(nlCtor).unsafeCast<JsNullLogger>()
            expect(jsLogRest.scopes.toList()).toEqual(listOf("HTTP", "Router"))
            expect(jsLogArr.scopes.toList()).toEqual(listOf("RPC", "V2"))
            expect(jsLogEmpty.scopes.toList()).toEqual(emptyList<String>())

            // extend() via JS rest args & array arg
            val extRest = jsLogRest.asDynamic().extend("Auth", "JWT").unsafeCast<JsNullLogger>()
            val extArr = jsLogRest.asDynamic().extend(arrayOf("Metrics")).unsafeCast<JsNullLogger>()
            expect(extRest.scopes.toList()).toEqual(listOf("HTTP", "Router", "Auth", "JWT"))
            expect(extArr.scopes.toList()).toEqual(listOf("HTTP", "Router", "Metrics"))

            // Variadic JS log calls (multiple args, 0 args, and intentional single array arg NOT flattened)
            jsLogRest.asDynamic().info("listening", 8080)
            jsLogRest.asDynamic().debug()
            jsLogRest.asDynamic().warn(arrayOf(1, 2, 3))
            expect(mem.buffer.size).toEqual(3)
            expect(mem.buffer.snapshot()[0].message).toContain("listening 8080")
            expect(mem.buffer.snapshot()[1].message).toBe("")
            expect(mem.buffer.snapshot()[2].message).toContain("[ 1, 2, 3 ]")

            // Static variadic calls via dynamic / JS Class
            nlCtor.info("static", 42)
            nlCtor.gears("static-g", 1, 2)
            expect(mem.buffer.size).toEqual(5)
            expect(mem.buffer.tail(2)[0].message).toContain("static 42")
            expect(mem.buffer.tail(1)[0].message).toContain("static-g 1 2")

            // NullLoggerBackendSelector static methods
            val selClass: dynamic = JsNullLoggerBackendSelector::class.js
            val ids = selClass.registeredIds().unsafeCast<Array<String>>()
            expect(ids.toList()).toContain(JsMemoryLoggerBackend.ID)
            val dynBackend: dynamic = js("({})")
            dynBackend.id = "dyn-selector-backend"
            dynBackend.supportsColors = false
            dynBackend.log = { _: JsLoggerLevel, _: Array<Any>, _: Array<Any?> -> }
            selClass.registerBackend("dyn-selector-backend") { dynBackend }
            expect(JsNullLoggerBackendSelector.registeredIds().toList()).toContain("dyn-selector-backend")
        }

        it("anchors state on globalThis[Symbol.for('nexustools.nulllogger.state')] across independent consumers") {
            val sym: dynamic = js("Symbol.for('nexustools.nulllogger.state')")
            val g: dynamic = js("globalThis")

            val plainConfigure: dynamic = js("({})")
            plainConfigure.minLevel = JsLoggerLevel.DEBUGGING
            plainConfigure.tagMode = "NO_TIMESTAMP"
            JsNullLogger.configure(plainConfigure)

            val shared = g[sym]
            expect(shared != null && shared !== undefined).toBe(true)
            expect((shared.configuredMinLevel as Number).toInt()).toEqual(LoggerLevel.DEBUGGING.value)
            expect(shared.configuredTagMode as String).toBe("NO_TIMESTAMP")

            // Simulate a second independent bundle reading/writing via Symbol.for state
            val crossRelayEvents = mutableListOf<String>()
            val foreignRelay: dynamic = js("({})")
            foreignRelay.bundleToken = js("({})") // distinct token
            foreignRelay.raw = js("({})")
            foreignRelay.minLevelValue = LoggerLevel.GEARS.value
            foreignRelay.jsOnLog = { entry: dynamic ->
                crossRelayEvents.add("${entry.levelValue}:${entry.scopes[0]}:${entry.message}")
            }
            shared.relays.push(foreignRelay)

            val crossBackendCalls = mutableListOf<String>()
            val foreignBackend: dynamic = js("({})")
            foreignBackend.bundleToken = js("({})") // distinct token
            foreignBackend.raw = js("({})")
            foreignBackend.id = "foreign-bundle-backend"
            foreignBackend.supportsColors = true
            foreignBackend.jsLog = { lvlVal: Int, scopes: Array<Any>, msgs: Array<Any?> ->
                val firstScope: dynamic = scopes[0]
                val scopeText = if (firstScope.__knodeColoredText == true) firstScope.text as String else firstScope.toString()
                crossBackendCalls.add("$lvlVal:$scopeText:${msgs[0]}")
            }
            shared.activeBackendEntry = foreignBackend
            shared.explicitlyAssignedBackend = true

            expect(JsNullLogger.impl()).toBe("foreign-bundle-backend")
            expect(JsNullLogger.active.supportsColors).toBe(true)

            JsNullLogger("cyan:Cross").debug("hello-shared")
            expect(crossBackendCalls).toEqual(listOf("${LoggerLevel.DEBUGGING.value}:Cross:hello-shared"))
            expect(crossRelayEvents).toEqual(listOf("${LoggerLevel.DEBUGGING.value}:Cross:hello-shared"))

            // Foreign registered backend factory
            val foreignFactoryEntry: dynamic = js("({})")
            foreignFactoryEntry.bundleToken = js("({})")
            foreignFactoryEntry.rawFactory = { js("({})") }
            foreignFactoryEntry.jsFactory = { foreignBackend }
            shared.registeredBackends["foreign-factory"] = foreignFactoryEntry

            JsNullLogger.configure(JsNullLoggerConfigureOptions(impl = "foreign-factory"))
            expect(JsNullLogger.impl()).toBe("foreign-bundle-backend")
        }

        it("respects env variables via KNodeProcess.env and Node process.env") {
            JsNullLogger.setMinLevel("warn")
            expect(JsNullLogger.minLevel()).toBe(JsLoggerLevel.WARNING)
            JsNullLogger.setMinLevel(6)
            expect(JsNullLogger.minLevel()).toBe(JsLoggerLevel.ERROR)
            JsNullLogger.setMinLevel("0") // 7 - 0 = 7 (FATAL)
            expect(JsNullLogger.minLevel()).toBe(JsLoggerLevel.FATAL)

            JsNullLogger.reset()

            if (hasNodeProcessEnv() && KNodeProcess.platform == "unknown") {
                setNodeProcessEnv("VERBOSE", "debug")
                setNodeProcessEnv("LOGGER_IMPL", JsMemoryLoggerBackend.ID)
                setNodeProcessEnv("LOGGER_NO_TIMESTAMP", "1")
                expect(JsNullLogger.minLevel()).toBe(JsLoggerLevel.DEBUGGING)
                expect(JsNullLogger.impl()).toBe(JsMemoryLoggerBackend.ID)
                expect(JsNullLoggerTagMode.fromEnv()).toBe(JsNullLoggerTagMode.NO_TIMESTAMP)
            } else {
                KNodeProcess.env["VERBOSE"] = "debug"
                KNodeProcess.env["LOGGER_IMPL"] = JsMemoryLoggerBackend.ID
                KNodeProcess.env["LOGGER_NO_TIMESTAMP"] = "1"
                expect(JsNullLogger.minLevel()).toBe(JsLoggerLevel.DEBUGGING)
                expect(JsNullLogger.impl()).toBe(JsMemoryLoggerBackend.ID)
                expect(JsNullLoggerTagMode.fromEnv()).toBe(JsNullLoggerTagMode.NO_TIMESTAMP)
            }

            // Unknown backend raises KNodeException
            JsNullLogger.reset()
            KNodeProcess.env["LOGGER_IMPL"] = "missing-backend-id"
            var caughtCode: String? = null
            try {
                JsNullLogger.impl()
            } catch (e: KNodeException) {
                caughtCode = e.code
            }
            expect(caughtCode).toBe("ERR_UNKNOWN_LOGGER_BACKEND")
        }
    }
}
