package com.nexustools.knode.runtime

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise

/**
 * Node.js-compatible `process` singleton exposing environment, stdio, lifecycle hooks,
 * timing, memory metrics, and built-in module access.
 */
object KNodeProcess : KNodeEventEmitter() {
    private class DefaultProcessBackend : KNodeProcessBackend {
        private val lock = KNodePlatformLock()
        private val envVars = linkedMapOf<String, String>()
        private var currentDir: String = "/"

        override val pid: Int = 1
        override val ppid: Int = 0
        override val platform: String = "unknown"
        override val arch: String = "unknown"
        override val argv: List<String> = emptyList()
        override val execPath: String = ""
        override val execArgv: List<String> = emptyList()
        override val stdin: KNodeReadable? = null
        override val stdout: KNodeWritable? = null
        override val stderr: KNodeWritable? = null

        override fun cwd(): String = lock.withLock { currentDir }

        override fun chdir(directory: String) {
            lock.withLock {
                currentDir = directory
            }
        }

        override fun envSnapshot(): Map<String, String> = lock.withLock { envVars.toMap() }

        override fun getEnv(name: String): String? = lock.withLock { envVars[name] }

        override fun setEnv(name: String, value: String) {
            lock.withLock {
                envVars[name] = value
            }
        }

        override fun unsetEnv(name: String) {
            lock.withLock {
                envVars.remove(name)
            }
        }

        override fun memoryUsage(): KNodeMemoryUsage = KNodeMemoryUsage(
            rss = 0L,
            heapTotal = 0L,
            heapUsed = 0L
        )

        override fun hrtimeNanos(): Long = KNodeEventLoop.default.hook.monotonicNanos()

        override fun exit(code: Int): Nothing =
            throw KNodeUnsupportedCapabilityException("process.exit($code) requires an installed platform backend")

        override fun abort(): Nothing =
            throw KNodeUnsupportedCapabilityException("process.abort() requires an installed platform backend")

        override fun kill(pid: Int, signal: String): Boolean =
            throw KNodeUnsupportedCapabilityException("process.kill($pid, $signal) requires an installed platform backend")
    }

    private class UnconfiguredReadable(private val name: String) : KNodeReadable {
        override val isReadable: Boolean = false
        override val isPaused: Boolean = true
        override val isEnded: Boolean = true
        override val bytesRead: Long = 0L
        override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
        override val isDisposed: Boolean = false

        private fun fail(): Nothing =
            throw KNodeUnsupportedCapabilityException("$name requires an installed platform backend")

        override fun read(maxBytes: Int): KNodePromise<KNodeBuffer?> = fail()
        override fun readAll(): KNodePromise<KNodeBuffer> = fail()
        override fun pause(): KNodeReadable = fail()
        override fun resume(): KNodeReadable = fail()
        override fun unshift(buffer: KNodeBuffer) = fail()
        override fun pipe(destination: KNodeWritable, endDestination: Boolean): KNodePromise<Long> = fail()
        override fun onData(listener: (KNodeBuffer) -> Unit): KNodeDisposable = fail()
        override fun onEnd(listener: () -> Unit): KNodeDisposable = fail()
        override fun onError(listener: (Throwable) -> Unit): KNodeDisposable = fail()
        override fun onClose(listener: () -> Unit): KNodeDisposable = fail()
        override fun close(): KNodePromise<Unit> = fail()
        override fun dispose() = fail()
    }

    private class UnconfiguredWritable(private val name: String) : KNodeWritable {
        override val isWritable: Boolean = false
        override val isFinished: Boolean = true
        override val bytesWritten: Long = 0L
        override var highWaterMark: Int = 16384
        override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
        override val isDisposed: Boolean = false

        private fun fail(): Nothing =
            throw KNodeUnsupportedCapabilityException("$name requires an installed platform backend")

        override fun write(buffer: KNodeBuffer): Boolean = fail()
        override fun flush(): KNodePromise<Unit> = fail()
        override fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> = fail()
        override fun onDrain(listener: () -> Unit): KNodeDisposable = fail()
        override fun onFinish(listener: () -> Unit): KNodeDisposable = fail()
        override fun onError(listener: (Throwable) -> Unit): KNodeDisposable = fail()
        override fun onClose(listener: () -> Unit): KNodeDisposable = fail()
        override fun close(): KNodePromise<Unit> = fail()
        override fun dispose() = fail()
    }

    private val backendLock = KNodePlatformLock()
    private val defaultBackend = DefaultProcessBackend()
    private var activeBackend: KNodeProcessBackend = defaultBackend
    private val startTimeNanos: Long = KNodeEventLoop.default.hook.monotonicNanos()

    private val unconfiguredStdin = UnconfiguredReadable("process.stdin")
    private val unconfiguredStdout = UnconfiguredWritable("process.stdout")
    private val unconfiguredStderr = UnconfiguredWritable("process.stderr")

    init {
        val loop = KNodeEventLoop.default
        loop.onBeforeExit { code ->
            if (listenerCount("beforeExit") > 0) {
                emit("beforeExit", code)
            }
        }
        loop.onExit { code ->
            if (listenerCount("exit") > 0) {
                emit("exit", code)
            }
        }
        loop.uncaughtExceptionHandler = { error ->
            if (listenerCount("uncaughtException") > 0) {
                emit("uncaughtException", error, "uncaughtException")
            } else {
                throw error
            }
        }
        KNodePromise.addUnhandledRejectionListener { reason, promise ->
            if (listenerCount("unhandledRejection") > 0) {
                emit("unhandledRejection", reason, promise)
            }
        }
        KNodePromise.addRejectionHandledListener { promise ->
            if (listenerCount("rejectionHandled") > 0) {
                emit("rejectionHandled", promise)
            }
        }
    }

    val version: String = "v20.18.0"

    val versions: Map<String, String> = mapOf(
        "node" to "20.18.0",
        "knode" to "0.1.0",
        "kotlin" to KotlinVersion.CURRENT.toString()
    )

    var title: String = "knode"
    var exitCode: Int? = null

    val eventLoop: KNodeEventLoop
        get() = KNodeEventLoop.default

    val pid: Int
        get() = currentBackend().pid

    val ppid: Int
        get() = currentBackend().ppid

    val platform: String
        get() = currentBackend().platform

    val arch: String
        get() = currentBackend().arch

    val argv: List<String>
        get() = currentBackend().argv

    val argv0: String
        get() = currentBackend().argv.firstOrNull() ?: execPath

    val execPath: String
        get() = currentBackend().execPath

    val execArgv: List<String>
        get() = currentBackend().execArgv

    val stdin: KNodeReadable
        get() = currentBackend().stdin ?: unconfiguredStdin

    val stdout: KNodeWritable
        get() = currentBackend().stdout ?: unconfiguredStdout

    val stderr: KNodeWritable
        get() = currentBackend().stderr ?: unconfiguredStderr

    val env: MutableMap<String, String> = object : AbstractMutableMap<String, String>() {
        override val entries: MutableSet<MutableMap.MutableEntry<String, String>>
            get() {
                val snapshot = currentBackend().envSnapshot()
                return snapshot.entries.mapTo(linkedSetOf()) { entry ->
                    object : MutableMap.MutableEntry<String, String> {
                        override val key: String = entry.key
                        override var value: String = entry.value
                        override fun setValue(newValue: String): String {
                            val prev = value
                            value = newValue
                            currentBackend().setEnv(key, newValue)
                            return prev
                        }
                    }
                }
            }

        override fun get(key: String): String? = currentBackend().getEnv(key)

        override fun put(key: String, value: String): String? {
            val prev = currentBackend().getEnv(key)
            currentBackend().setEnv(key, value)
            return prev
        }

        override fun remove(key: String): String? {
            val prev = currentBackend().getEnv(key)
            currentBackend().unsetEnv(key)
            return prev
        }

        override fun clear() {
            for (k in currentBackend().envSnapshot().keys) {
                currentBackend().unsetEnv(k)
            }
        }
    }

    fun installBackend(backend: KNodeProcessBackend) {
        backendLock.withLock {
            activeBackend = backend
        }
    }

    internal fun resetBackend() {
        backendLock.withLock {
            activeBackend = defaultBackend
        }
    }

    fun cwd(): String = currentBackend().cwd()

    fun chdir(directory: String) {
        currentBackend().chdir(directory)
    }

    fun nextTick(callback: () -> Unit) {
        KNodeEventLoop.current().nextTick(callback)
    }

    fun hrtimeNanos(): Long = currentBackend().hrtimeNanos()

    fun hrtime(previousNanos: Long? = null): Long {
        val now = hrtimeNanos()
        return if (previousNanos == null) now else now - previousNanos
    }

    fun uptimeSeconds(): Double {
        val elapsed = (hrtimeNanos() - startTimeNanos).coerceAtLeast(0L)
        return elapsed.toDouble() / 1_000_000_000.0
    }

    fun memoryUsage(): KNodeMemoryUsage = currentBackend().memoryUsage()

    fun exit(code: Int = exitCode ?: 0): Nothing {
        exitCode = code
        emit("exit", code)
        currentBackend().exit(code)
    }

    fun abort(): Nothing = currentBackend().abort()

    fun kill(pid: Int, signal: String = "SIGTERM"): Boolean =
        currentBackend().kill(pid, signal)

    fun getBuiltinModule(specifier: String): KNodeBuiltinModule? =
        KNode.getBuiltinModule(specifier)

    private fun currentBackend(): KNodeProcessBackend =
        backendLock.withLock { activeBackend }
}
