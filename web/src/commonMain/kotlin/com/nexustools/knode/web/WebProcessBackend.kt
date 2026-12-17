@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.web

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeMemoryUsage
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.runtime.KNodeProcessBackend
import kotlin.js.ExperimentalWasmJsInterop

/**
 * Browser-backed [KNodeProcessBackend] exposing virtual OPFS cwd, in-memory env vars,
 * `console`-backed `stdout`/`stderr` streams, `performance.now()` hrtime, and honest
 * `KNodeUnsupportedCapabilityException` on native OS exit/abort/kill primitives.
 */
class WebProcessBackend : KNodeProcessBackend {
    private class SimpleDisposable(
        private val onDispose: () -> Unit
    ) : KNodeDisposable {
        override var isDisposed: Boolean = false

        override fun dispose() {
            if (!isDisposed) {
                isDisposed = true
                onDispose()
            }
        }
    }

    private class ConsoleWritable(
        private val method: String
    ) : KNodeWritable {
        private val lock = KNodePlatformLock()
        private val drainListeners = mutableListOf<() -> Unit>()
        private val finishListeners = mutableListOf<() -> Unit>()
        private val errorListeners = mutableListOf<(Throwable) -> Unit>()
        private val closeListeners = mutableListOf<() -> Unit>()
        private var finished = false
        private var closed = false
        private var writtenBytes = 0L

        override val isWritable: Boolean
            get() = lock.withLock { !finished && !closed }

        override val isFinished: Boolean
            get() = lock.withLock { finished }

        override val bytesWritten: Long
            get() = lock.withLock { writtenBytes }

        override var highWaterMark: Int = 16384
        override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN

        override val isDisposed: Boolean
            get() = lock.withLock { closed }

        override fun write(buffer: KNodeBuffer): Boolean {
            if (!isWritable) {
                val err = KNodeUnsupportedCapabilityException("Cannot write to closed $method stream")
                notifyError(err)
                throw err
            }
            val text = buffer.toString(KNodeBufferEncoding.UTF8)
            val consoleObj = WebPlatformBridge.consoleObject()
            if (consoleObj != null) {
                val clean = if (text.endsWith('\n')) text.dropLast(1) else text
                try {
                    WebPlatformBridge.call1(consoleObj, method, WebPlatformBridge.fromString(clean))
                } catch (t: Throwable) {
                    notifyError(t)
                    throw t
                }
            }
            lock.withLock {
                writtenBytes += buffer.length
            }
            return true
        }

        override fun flush(): KNodePromise<Unit> {
            val listeners = lock.withLock { drainListeners.toList() }
            for (listener in listeners) listener()
            return KNodePromise.resolve(Unit)
        }

        override fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> {
            if (finalBuffer != null && finalBuffer.length > 0) {
                write(finalBuffer)
            }
            val listeners = lock.withLock {
                if (finished) emptyList()
                else {
                    finished = true
                    finishListeners.toList()
                }
            }
            for (listener in listeners) listener()
            return KNodePromise.resolve(Unit)
        }

        override fun onDrain(listener: () -> Unit): KNodeDisposable {
            lock.withLock { drainListeners.add(listener) }
            return SimpleDisposable { lock.withLock { drainListeners.remove(listener) } }
        }

        override fun onFinish(listener: () -> Unit): KNodeDisposable {
            lock.withLock { finishListeners.add(listener) }
            return SimpleDisposable { lock.withLock { finishListeners.remove(listener) } }
        }

        override fun onError(listener: (Throwable) -> Unit): KNodeDisposable {
            lock.withLock { errorListeners.add(listener) }
            return SimpleDisposable { lock.withLock { errorListeners.remove(listener) } }
        }

        override fun onClose(listener: () -> Unit): KNodeDisposable {
            lock.withLock { closeListeners.add(listener) }
            return SimpleDisposable { lock.withLock { closeListeners.remove(listener) } }
        }

        override fun close(): KNodePromise<Unit> {
            val listeners = lock.withLock {
                if (closed) emptyList()
                else {
                    closed = true
                    finished = true
                    closeListeners.toList()
                }
            }
            for (listener in listeners) listener()
            return KNodePromise.resolve(Unit)
        }

        override fun dispose() {
            close()
        }

        private fun notifyError(error: Throwable) {
            val listeners = lock.withLock { errorListeners.toList() }
            for (listener in listeners) listener(error)
        }
    }

    private val lock = KNodePlatformLock()
    private val env = linkedMapOf<String, String>()
    private var currentDir: String = "/"

    override val pid: Int = 1
    override val ppid: Int = 0
    override val platform: String = "browser"
    override val arch: String = WebPlatformBridge.currentArch()
    override val argv: List<String> = emptyList()
    override val execPath: String = WebPlatformBridge.locationHostname() ?: ""
    override val execArgv: List<String> = emptyList()
    override val stdin: KNodeReadable? = null
    override val stdout: KNodeWritable = ConsoleWritable("log")
    override val stderr: KNodeWritable = ConsoleWritable("error")

    override fun cwd(): String = lock.withLock { currentDir }

    override fun chdir(directory: String) {
        val resolved = if (directory.startsWith('/')) {
            normalizePosix(directory)
        } else {
            val base = lock.withLock { currentDir }
            normalizePosix("$base/$directory")
        }
        lock.withLock {
            currentDir = resolved
        }
    }

    override fun envSnapshot(): Map<String, String> = lock.withLock { env.toMap() }

    override fun getEnv(name: String): String? = lock.withLock { env[name] }

    override fun setEnv(name: String, value: String) {
        lock.withLock {
            env[name] = value
        }
    }

    override fun unsetEnv(name: String) {
        lock.withLock {
            env.remove(name)
        }
    }

    override fun memoryUsage(): KNodeMemoryUsage {
        val info = WebPlatformBridge.performanceMemoryInfo()
        return if (info != null) {
            KNodeMemoryUsage(
                rss = info.first,
                heapTotal = info.first,
                heapUsed = info.second
            )
        } else {
            KNodeMemoryUsage(rss = 0L, heapTotal = 0L, heapUsed = 0L)
        }
    }

    override fun hrtimeNanos(): Long = (WebPlatformBridge.performanceNow() * 1_000_000.0).toLong()

    override fun exit(code: Int): Nothing =
        throw KNodeUnsupportedCapabilityException("process.exit($code) is unsupported in browser sandboxes")

    override fun abort(): Nothing =
        throw KNodeUnsupportedCapabilityException("process.abort() is unsupported in browser sandboxes")

    override fun kill(pid: Int, signal: String): Boolean =
        throw KNodeUnsupportedCapabilityException("process.kill($pid, $signal) is unsupported in browser sandboxes")

    private fun normalizePosix(path: String): String {
        val stack = mutableListOf<String>()
        for (segment in path.split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
                else -> stack.add(segment)
            }
        }
        return if (stack.isEmpty()) "/" else "/" + stack.joinToString("/")
    }
}
