@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package com.nexustools.knode.modules.tty

import com.nexustools.knode.api.KNodeTtyReadStream
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.modules.stream.Readable
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlin.concurrent.atomics.AtomicBoolean

internal class NativeTtyReadStream(
    val fd: Int
) : Readable(), KNodeTtyReadStream {
    private val rawLock = KNodePlatformLock()
    private val rawModeFlag = AtomicBoolean(false)
    private var startedReading = false
    private var readerHandle: KNodeDisposable? = null

    override val isTTY: Boolean
        get() = PlatformTty.isatty(fd)

    override val isRaw: Boolean
        get() = rawModeFlag.load()

    override fun setRawMode(mode: Boolean): KNodeTtyReadStream {
        PlatformTty.setRawMode(fd, mode)
        rawModeFlag.store(mode)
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
        val handle = PlatformTty.startReadFd(fd) { bytes ->
            loop.enqueuePendingCallback {
                if (!isDisposed) {
                    push(bytes?.let { KNodeBuffer.wrap(it) })
                }
            }
            loop.hook.wakeUp()
        }
        val staleHandle = rawLock.withLock {
            if (isDisposed) {
                handle
            } else {
                readerHandle = handle
                null
            }
        }
        staleHandle?.dispose()
    }

    override fun dispose() {
        val handle = rawLock.withLock {
            val h = readerHandle
            readerHandle = null
            h
        }
        handle?.dispose()
        super.dispose()
    }
}
