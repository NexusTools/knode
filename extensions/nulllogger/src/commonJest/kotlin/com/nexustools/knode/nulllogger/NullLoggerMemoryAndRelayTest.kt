package com.nexustools.knode.nulllogger

import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.modules.stream.PassThrough
import com.nexustools.knode.runtime.KNodeProcess

private class RecordingNullBackend(
    override val id: String,
    override val supportsColors: Boolean = false
) : NullLoggerBackend {
    val calls = mutableListOf<Triple<LoggerLevel, List<Any>, List<Any?>>>()

    override fun log(level: LoggerLevel, scopes: List<Any>, messages: List<Any?>) {
        calls.add(Triple(level, scopes, messages))
    }
}

@JestSuite("NullLoggerMemoryAndRelay")
val nullLoggerMemoryAndRelaySuite = jestSuite("NullLoggerMemoryAndRelay") {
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

    describe("NullLoggerMemoryBuffer, MemoryLoggerBackend, CompositeLoggerBackend, and Relays") {
        it("enforces ring eviction, tail, since, filter, exportText, and onEntry listeners") {
            val buffer = NullLoggerMemoryBuffer(capacity = 3)
            val observed = mutableListOf<Long>()
            val disposeListener = buffer.onEntry { entry ->
                observed.add(entry.sequence)
            }

            buffer.onLog(NullLoggerEntry(timestampMs = 10L, level = LoggerLevel.GEARS, scopes = listOf("boot"), message = "trace one"))
            buffer.onLog(NullLoggerEntry(timestampMs = 20L, level = LoggerLevel.DEBUGGING, scopes = listOf("ipc", "rx"), rawScopes = listOf("cyan:ipc", "rx"), message = "debug frame"))
            buffer.onLog(NullLoggerEntry(timestampMs = 30L, level = LoggerLevel.INFORMATION, scopes = listOf("sync"), message = "sync started"))
            buffer.onLog(NullLoggerEntry(timestampMs = 40L, level = LoggerLevel.WARNING, scopes = listOf("sync", "net"), message = "slow peer"))
            buffer.onLog(NullLoggerEntry(timestampMs = 50L, level = LoggerLevel.ERROR, scopes = emptyList(), message = "fatal socket"))

            expect(observed).toEqual(listOf(1L, 2L, 3L, 4L, 5L))
            expect(buffer.size).toEqual(3)
            expect(buffer.snapshot().map { it.sequence }).toEqual(listOf(3L, 4L, 5L))
            expect(buffer.tail(0).isEmpty()).toBe(true)
            expect(buffer.tail(2).map { it.sequence }).toEqual(listOf(4L, 5L))
            expect(buffer.since(3L).map { it.sequence }).toEqual(listOf(4L, 5L))
            expect(buffer.since(3L, limit = 1).map { it.sequence }).toEqual(listOf(4L))
            expect(buffer.since(5L).isEmpty()).toBe(true)

            val defaultEntry = buffer.snapshot().last()
            expect(defaultEntry.sourceLabel()).toBe("default")
            expect(defaultEntry.formatLine()).toContain("[50][Error][default] fatal socket")

            val scopeMatches = buffer.filter(minimumLevel = LoggerLevel.INFORMATION, scopeQuery = "SYNC")
            expect(scopeMatches.map { it.sequence }).toEqual(listOf(3L, 4L))

            val warnSearch = buffer.filter(minimumLevel = LoggerLevel.WARNING, scopeQuery = "net", searchQuery = "PEER")
            expect(warnSearch.map { it.sequence }).toEqual(listOf(4L))

            val exported = buffer.exportText(minimumLevel = LoggerLevel.WARNING)
            expect(exported).toContain("[40][Warn][sync:net] slow peer")
            expect(exported).toContain("[50][Error][default] fatal socket")
            expect(exported.contains("sync started")).toBe(false)

            disposeListener()
            buffer.onLog(NullLoggerEntry(timestampMs = 60L, level = LoggerLevel.INFORMATION, scopes = listOf("after"), message = "post"))
            expect(observed.size).toEqual(5)

            buffer.clear()
            expect(buffer.size).toEqual(0)
        }

        it("supports MemoryLoggerBackend via LOGGER_IMPL=memory and CompositeLoggerBackend delegation") {
            expect(NullLoggerBackendSelector.registeredIds()).toContain(MemoryLoggerBackend.ID)

            KNodeProcess.env["LOGGER_IMPL"] = MemoryLoggerBackend.ID
            NullLogger.setMinLevel(LoggerLevel.DEBUGGING)
            expect(NullLogger.impl()).toBe(MemoryLoggerBackend.ID)

            val memBackend = NullLogger.active as MemoryLoggerBackend
            NullLogger("cyan:HTTP", "Auth").info("Token ok", mapOf("uid" to 7))
            NullLogger("HTTP").debug("Trace header")
            NullLogger("HTTP").gears("Ignored below min")

            expect(memBackend.buffer.size).toEqual(2)
            val first = memBackend.buffer.snapshot().first()
            expect(first.scopes).toEqual(listOf("HTTP", "Auth"))
            expect(first.sourceLabel()).toBe("HTTP:Auth")
            expect(first.message).toContain("Token ok")
            expect(first.renderedLine).toContain("*HTTP* *Auth* Token ok")

            // CompositeLoggerBackend fans out in order and aggregates supportsColors
            val recA = RecordingNullBackend("a", supportsColors = false)
            val out = PassThrough()
            val ansi = AnsiConsoleLoggerBackend(out = out as KNodeWritable)
            val recB = RecordingNullBackend("b", supportsColors = false)
            val composite = CompositeLoggerBackend(listOf(recA, recB, ansi))
            expect(composite.id).toBe(CompositeLoggerBackend.ID)
            expect(composite.supportsColors).toBe(true)
            expect(CompositeLoggerBackend(listOf(recA, recB)).supportsColors).toBe(false)

            NullLogger.active = composite
            NullLogger("Comp").warn("multi")
            expect(recA.calls.size).toEqual(1)
            expect(recB.calls.size).toEqual(1)
            expect(recA.calls[0].first).toBe(LoggerLevel.WARNING)
        }

        it("delivers relays with independent lower minLevel, guards against re-entrancy loops, and clears on reset") {
            val primary = RecordingNullBackend("primary")
            NullLogger.active = primary
            NullLogger.setMinLevel(LoggerLevel.ERROR)

            val relayBuffer = NullLoggerMemoryBuffer(capacity = 50, minLevel = LoggerLevel.GEARS)
            val disposeRelay = NullLogger.addRelay(relayBuffer)

            NullLogger("c:Worker").gears("low-level detail")
            NullLogger("c:Worker").info("normal status")
            NullLogger("c:Worker").error("boom")

            // Primary backend only received ERROR, while relay captured GEARS + INFO + ERROR
            expect(primary.calls.size).toEqual(1)
            expect(primary.calls[0].first).toBe(LoggerLevel.ERROR)
            expect(relayBuffer.size).toEqual(3)
            expect(relayBuffer.snapshot()[0].rawScopes).toEqual(listOf("c:Worker"))
            expect(relayBuffer.snapshot()[0].scopes).toEqual(listOf("Worker"))

            // Re-entrancy guard: relay calling NullLogger must NOT infinitely recurse into relays,
            // while nested log still reaches primary backend if >= globalMin.
            var relayCalls = 0
            val reentrantRelay = object : NullLoggerRelay {
                override val minLevel: LoggerLevel = LoggerLevel.GEARS
                override fun onLog(entry: NullLoggerEntry) {
                    relayCalls++
                    NullLogger("Reentrant").error("nested from relay", entry.message)
                }
            }
            val disposeReentrant = NullLogger.addRelay(reentrantRelay)
            primary.calls.clear()
            relayBuffer.clear()

            NullLogger("Outer").error("trigger")
            expect(relayCalls).toEqual(1)
            expect(relayBuffer.size).toEqual(1)
            // Outer ERROR + nested ERROR both reached primary backend without infinite recursion
            expect(primary.calls.size).toEqual(2)
            expect(primary.calls[0].third).toEqual(listOf("trigger"))
            expect(primary.calls[1].third.first()).toBe("nested from relay")

            disposeReentrant()
            disposeRelay()
            NullLogger("After").error("gone")
            expect(relayBuffer.size).toEqual(1)

            // reset() clears relays
            NullLogger.addRelay(relayBuffer)
            NullLogger.reset()
            NullLogger.active = primary
            NullLogger.setMinLevel(LoggerLevel.GEARS)
            NullLogger("PostReset").error("after reset")
            expect(relayBuffer.size).toEqual(1)
        }

        it("formats Throwable messages and stack traces in NullLoggerFormat and relays") {
            val primary = RecordingNullBackend("primary")
            NullLogger.active = primary
            NullLogger.setMinLevel(LoggerLevel.GEARS)

            val relayBuffer = NullLoggerMemoryBuffer()
            NullLogger.addRelay(relayBuffer)

            val err = IllegalStateException("database offline")
            NullLogger("DB").error("Query failed:", err)

            val entry = relayBuffer.snapshot().single()
            expect(entry.message).toContain("Query failed:")
            expect(entry.message).toContain("database offline")
            expect(entry.message).toContain("IllegalStateException")

            val formatted = NullLoggerFormat.default().formatMessages(listOf(RuntimeException("direct-err")), colors = false)
            expect(formatted).toContain("direct-err")
            expect(formatted).toContain("RuntimeException")
        }
    }
}
