package com.nexustools.knode.modules.tty

import android.system.ErrnoException
import android.system.Os
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.runtime.KNodeProcess
import java.io.FileDescriptor
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

internal actual object PlatformTty {
    actual fun isatty(fd: Int): Boolean {
        val desc = when (fd) {
            0 -> FileDescriptor.`in`
            1 -> FileDescriptor.out
            2 -> FileDescriptor.err
            else -> return false
        }
        return try {
            Os.isatty(desc)
        } catch (_: ErrnoException) {
            false
        }
    }

    actual fun getWindowSize(fd: Int): Pair<Int, Int> {
        val cols = KNodeProcess.env["COLUMNS"]?.toIntOrNull()?.takeIf { it > 0 } ?: 80
        val rows = KNodeProcess.env["LINES"]?.toIntOrNull()?.takeIf { it > 0 } ?: 24
        return cols to rows
    }

    actual fun setRawMode(fd: Int, mode: Boolean) {
        throw KNodeUnsupportedCapabilityException("TTY raw mode is not supported for fd=$fd on Android")
    }

    actual fun writeToFd(fd: Int, data: ByteArray) {
        when (fd) {
            1 -> {
                System.out.write(data)
                System.out.flush()
            }
            2 -> {
                System.err.write(data)
                System.err.flush()
            }
            else -> throw KNodeSystemException(
                code = "EBADF",
                errno = -9,
                syscall = "write",
                message = "Unsupported write fd=$fd on Android"
            )
        }
    }

    actual fun startReadFd(fd: Int, onChunk: (ByteArray?) -> Unit): KNodeDisposable? {
        if (fd != 0) return null
        val running = AtomicBoolean(true)
        val thread = Thread({
            val buf = ByteArray(4096)
            try {
                while (running.get()) {
                    val n = System.`in`.read(buf)
                    if (n < 0) {
                        onChunk(null)
                        break
                    }
                    if (n > 0) {
                        onChunk(buf.copyOf(n))
                    }
                }
            } catch (_: IOException) {
                if (running.get()) {
                    onChunk(null)
                }
            }
        }, "knode-tty-read-$fd").apply {
            isDaemon = true
            start()
        }
        return object : KNodeDisposable {
            override val isDisposed: Boolean get() = !running.get()
            override fun dispose() {
                if (running.compareAndSet(true, false)) {
                    thread.interrupt()
                }
            }
        }
    }

    actual fun startWatchResize(fd: Int, onResize: () -> Unit): KNodeDisposable? {
        val listener = KNodeEventListener { onResize() }
        return KNodeProcess.subscribe("SIGWINCH", listener)
    }
}
