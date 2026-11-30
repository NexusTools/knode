package com.nexustools.knode.modules.tty

import com.nexustools.knode.api.KNodeTtyModule
import com.nexustools.knode.api.KNodeTtyReadStream
import com.nexustools.knode.api.KNodeTtyWriteStream
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.modules.stream.Readable
import com.nexustools.knode.modules.stream.Writable
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeProcess
import com.nexustools.knode.runtime.KNodePlatformLock

internal interface TtyPlatformBackend {
    fun isatty(fd: Int): Boolean
    fun getWindowSize(fd: Int): Pair<Int, Int>
    fun setRawMode(fd: Int, mode: Boolean)
    fun writeToFd(fd: Int, data: ByteArray)
    fun startReadFd(fd: Int, onChunk: (ByteArray?) -> Unit): KNodeDisposable?
}

internal class BasePlatformTtyModule(
    private val backend: TtyPlatformBackend
) : KNodeTtyModule {
    override fun isatty(fd: Int): Boolean {
        if (fd < 0) return false
        return backend.isatty(fd)
    }

    override fun createReadStream(fd: Int): KNodeTtyReadStream =
        NativeTtyReadStream(fd, backend)

    override fun createWriteStream(fd: Int): KNodeTtyWriteStream =
        NativeTtyWriteStream(fd, backend)
}

internal class NativeTtyReadStream(
    val fd: Int,
    private val backend: TtyPlatformBackend
) : Readable(), KNodeTtyReadStream {
    private val rawLock = KNodePlatformLock()
    private var rawModeFlag = false
    private var startedReading = false
    private var readerHandle: KNodeDisposable? = null

    override val isTTY: Boolean
        get() = backend.isatty(fd)

    override val isRaw: Boolean
        get() = rawLock.withLock { rawModeFlag }

    override fun setRawMode(mode: Boolean): KNodeTtyReadStream {
        backend.setRawMode(fd, mode)
        rawLock.withLock {
            rawModeFlag = mode
        }
        return this
    }

    override fun constructRead(size: Int) {
        val shouldStart = rawLock.withLock {
            if (startedReading || isDisposed) false else {
                startedReading = true
                true
            }
        }
        if (!shouldStart) return
        val loop = KNodeEventLoop.current()
        readerHandle = backend.startReadFd(fd) { bytes ->
            loop.enqueuePendingCallback {
                if (!isDisposed) {
                    push(bytes?.let { KNodeBuffer.from(it) })
                }
            }
            loop.hook.wakeUp()
        }
    }

    override fun dispose() {
        readerHandle?.dispose()
        readerHandle = null
        super.dispose()
    }
}

internal class NativeTtyWriteStream(
    val fd: Int,
    private val backend: TtyPlatformBackend
) : Writable(), KNodeTtyWriteStream {
    override val isTTY: Boolean
        get() = backend.isatty(fd)

    override val columns: Int
        get() = backend.getWindowSize(fd).first

    override val rows: Int
        get() = backend.getWindowSize(fd).second

    override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
        if (chunk.length > 0) {
            backend.writeToFd(fd, chunk.toByteArray())
        }
        return KNodePromise.resolve(Unit)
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
        return object : KNodeDisposable {
            private var disposedFlag = false
            override val isDisposed: Boolean get() = disposedFlag
            override fun dispose() {
                if (!disposedFlag) {
                    disposedFlag = true
                    removeListener("resize", eventListener)
                }
            }
        }
    }
}
