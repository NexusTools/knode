package com.nexustools.knode.modules.v8

import com.nexustools.knode.api.KNodeV8Module
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.model.KNodeV8HeapSpaceStatistics
import com.nexustools.knode.model.KNodeV8HeapStatistics
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.runtime.KNodeProcess

/**
 * Built-in `node:v8` module implementation providing heap introspection, deterministic cache
 * version tags, binary Structured Clone serialization, V8 flag registration, and coverage SPI.
 */
object KNodeV8 : KNodeV8Module {
    private val lock = KNodePlatformLock()
    private val configuredFlags = mutableListOf<String>()
    private var coverageHook: KNodeV8CoverageHook? = null
    private var flagsHook: KNodeV8FlagsHook? = null

    fun registerCoverageHook(hook: KNodeV8CoverageHook) {
        lock.withLock {
            coverageHook = hook
        }
    }

    fun clearCoverageHook() {
        lock.withLock {
            coverageHook = null
        }
    }

    fun registerFlagsHook(hook: KNodeV8FlagsHook) {
        lock.withLock {
            flagsHook = hook
        }
    }

    fun clearFlagsHook() {
        lock.withLock {
            flagsHook = null
        }
    }

    override fun getHeapStatistics(): KNodeV8HeapStatistics =
        V8PlatformStats.heapStatistics()

    override fun getHeapSpaceStatistics(): List<KNodeV8HeapSpaceStatistics> =
        V8PlatformStats.heapSpaceStatistics()

    fun cachedDataVersionTag(): Int {
        val signature = "${KNodeProcess.versions["node"]}|${KNodeProcess.versions["knode"]}|${KNodeProcess.arch}"
        var hash = 0x811C9DC5.toInt()
        for (ch in signature) {
            hash = hash xor ch.code
            hash *= 0x01000193
        }
        return hash
    }

    override fun serialize(value: Any?): KNodeBuffer =
        V8StructuredClone.serialize(value)

    override fun deserialize(buffer: KNodeBuffer): Any? =
        V8StructuredClone.deserialize(buffer)

    override fun setFlagsFromString(flags: String) {
        val tokens = flags.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        for (token in tokens) {
            if (!token.startsWith("-")) {
                throw KNodeException(
                    message = "Invalid V8 flag syntax: '$token'",
                    code = "ERR_INVALID_ARG_VALUE"
                )
            }
            if (token.startsWith("--max-old-space-size=")) {
                val rawVal = token.substringAfter('=')
                val mb = rawVal.toLongOrNull()
                if (mb == null || mb <= 0L) {
                    throw KNodeException(
                        message = "Invalid --max-old-space-size value: '$rawVal'",
                        code = "ERR_INVALID_ARG_VALUE"
                    )
                }
            }
        }
        val hook = lock.withLock {
            configuredFlags.addAll(tokens)
            flagsHook
        }
        hook?.setFlagsFromString(flags)
    }

    fun getFlags(): List<String> = lock.withLock { configuredFlags.toList() }

    override fun takeCoverage() {
        val hook = lock.withLock { coverageHook }
            ?: throw KNodeUnsupportedCapabilityException(
                capability = "v8.takeCoverage",
                message = "v8.takeCoverage requires a registered KNodeV8CoverageHook"
            )
        hook.takeCoverage()
    }

    override fun stopCoverage() {
        val hook = lock.withLock { coverageHook }
            ?: throw KNodeUnsupportedCapabilityException(
                capability = "v8.stopCoverage",
                message = "v8.stopCoverage requires a registered KNodeV8CoverageHook"
            )
        hook.stopCoverage()
    }
}
