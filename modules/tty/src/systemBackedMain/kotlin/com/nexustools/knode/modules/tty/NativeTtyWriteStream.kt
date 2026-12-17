@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package com.nexustools.knode.modules.tty

import com.nexustools.knode.api.KNodeTtyWriteStream
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.modules.stream.Writable
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.runtime.KNodeProcess
import com.nexustools.knode.runtime.knodeBlockingIoDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.concurrent.atomics.AtomicBoolean

internal class NativeTtyWriteStream(
    val fd: Int
) : Writable(), KNodeTtyWriteStream {
    private val resizeLock = KNodePlatformLock()
    private val streamDisposed = AtomicBoolean(false)
    private var resizeListenerCount = 0
    private var resizeWatcher: KNodeDisposable? = null

    override val isTTY: Boolean
        get() = PlatformTty.isatty(fd)

    override val columns: Int
        get() = PlatformTty.getWindowSize(fd).first

    override val rows: Int
        get() = PlatformTty.getWindowSize(fd).second

    override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
        if (chunk.length == 0) return KNodePromise.resolve(Unit)
        val loop = KNodeEventLoop.current()
        val resolvers = KNodePromise.withResolvers<Unit>(loop)
        val bytes = chunk.toByteArray()
        loop.addRef()
        writeScope.launch {
            var failure: Throwable? = null
            try {
                PlatformTty.writeToFd(fd, bytes)
            } catch (t: Throwable) {
                failure = t
            }
            loop.enqueuePendingCallback {
                try {
                    val err = failure
                    if (err == null) {
                        resolvers.resolve(Unit)
                    } else {
                        resolvers.reject(err)
                    }
                } finally {
                    loop.removeRef()
                }
            }
            loop.hook.wakeUp()
        }
        return resolvers.promise
    }

    override fun clearLine(dir: Int): Boolean {
        val seq = when {
            dir < 0 -> "\u001B[1K"
            dir > 0 -> "\u001B[0K"
            else -> "\u001B[2K"
        }
        return write(seq)
    }

    override fun clearScreenDown(): Boolean = write("\u001B[0J")

    override fun cursorTo(x: Int, y: Int?): Boolean {
        val seq = if (y != null) {
            "\u001B[${y + 1};${x + 1}H"
        } else {
            "\u001B[${x + 1}G"
        }
        return write(seq)
    }

    override fun moveCursor(dx: Int, dy: Int): Boolean {
        val sb = StringBuilder()
        if (dx < 0) sb.append("\u001B[").append(-dx).append('D')
        else if (dx > 0) sb.append("\u001B[").append(dx).append('C')
        if (dy < 0) sb.append("\u001B[").append(-dy).append('A')
        else if (dy > 0) sb.append("\u001B[").append(dy).append('B')
        return if (sb.isNotEmpty()) write(sb.toString()) else true
    }

    override fun getColorDepth(): Int {
        val forceColor = KNodeProcess.env["FORCE_COLOR"]?.trim()
        when (forceColor) {
            "0", "false" -> return 1
            "1" -> return 4
            "2" -> return 8
            "3" -> return 24
        }
        if (KNodeProcess.env.containsKey("NO_COLOR") && KNodeProcess.env["NO_COLOR"]?.isNotEmpty() == true) {
            return 1
        }
        val colorTerm = KNodeProcess.env["COLORTERM"]?.lowercase().orEmpty()
        if (colorTerm == "truecolor" || colorTerm == "24bit") return 24
        if (KNodeProcess.env.containsKey("WT_SESSION") || KNodeProcess.env["TERM_PROGRAM"] == "iTerm.app") return 24
        val term = KNodeProcess.env["TERM"]?.lowercase().orEmpty()
        if (term.contains("256color")) return 8
        if (term == "dumb") return 1
        return if (isTTY) 4 else 1
    }

    override fun hasColors(count: Int): Boolean {
        val depth = getColorDepth()
        val supported = when {
            depth >= 24 -> 16_777_216
            depth >= 8 -> 256
            depth >= 4 -> 16
            else -> 2
        }
        return supported >= count
    }

    override fun onResize(listener: () -> Unit): KNodeDisposable {
        val eventListener = KNodeEventListener { listener() }
        addListener("resize", eventListener)
        val loop = KNodeEventLoop.current()
        val shouldStart = resizeLock.withLock {
            if (streamDisposed.load()) {
                false
            } else {
                resizeListenerCount++
                resizeListenerCount == 1 && resizeWatcher == null
            }
        }
        if (shouldStart) {
            val watcher = PlatformTty.startWatchResize(fd) {
                loop.enqueuePendingCallback {
                    if (!isDisposed) {
                        emit("resize")
                    }
                }
                loop.hook.wakeUp()
            }
            val staleWatcher = resizeLock.withLock {
                if (streamDisposed.load() || resizeListenerCount == 0) {
                    watcher
                } else {
                    resizeWatcher = watcher
                    null
                }
            }
            staleWatcher?.dispose()
        }
        val listenerDisposed = AtomicBoolean(false)
        return object : KNodeDisposable {
            override val isDisposed: Boolean
                get() = listenerDisposed.load()

            override fun dispose() {
                if (!listenerDisposed.compareAndSet(expectedValue = false, newValue = true)) return
                removeListener("resize", eventListener)
                val toDispose = resizeLock.withLock {
                    if (resizeListenerCount > 0) resizeListenerCount--
                    if (resizeListenerCount == 0) {
                        val w = resizeWatcher
                        resizeWatcher = null
                        w
                    } else {
                        null
                    }
                }
                toDispose?.dispose()
            }
        }
    }

    override fun dispose() {
        if (streamDisposed.compareAndSet(expectedValue = false, newValue = true)) {
            val watcher = resizeLock.withLock {
                resizeListenerCount = 0
                val w = resizeWatcher
                resizeWatcher = null
                w
            }
            watcher?.dispose()
        }
        super.dispose()
    }

    private companion object {
        private val writeScope by lazy { CoroutineScope(SupervisorJob() + knodeBlockingIoDispatcher) }
    }
}
