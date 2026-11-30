package com.nexustools.knode.modules.tty

import android.system.Os
import com.nexustools.knode.api.KNodeTtyModule
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.runtime.KNodeProcess
import java.io.FileDescriptor
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

internal class AndroidTtyBackend : TtyPlatformBackend {
    override fun isatty(fd: Int): Boolean {
        val desc = when (fd) {
            0 -> FileDescriptor.`in`
            1 -> FileDescriptor.out
            2 -> FileDescriptor.err
            else -> return false
        }
        return try {
            Os.isatty(desc)
        } catch (_: Throwable) {
            false
        }
    }

    override fun getWindowSize(fd: Int): Pair<Int, Int> {
        val cols = KNodeProcess.env["COLUMNS"]?.toIntOrNull()?.takeIf { it > 0 } ?: 80
        val rows = KNodeProcess.env["LINES"]?.toIntOrNull()?.takeIf { it > 0 } ?: 24
        return cols to rows
    }

    override fun setRawMode(fd: Int, mode: Boolean) {
        throw KNodeUnsupportedCapabilityException("TTY raw mode is not supported for fd=$fd on Android")
    }

    override fun writeToFd(fd: Int, data: ByteArray) {
        when (fd) {
            1 -> {
                System.out.write(data)
                System.out.flush()
            }
            2 -> {
                System.err.write(data)
                System.err.flush()
            }
            else -> throw IOException("Unsupported write fd=$fd on Android")
        }
    }

    override fun startReadFd(fd: Int, onChunk: (ByteArray?) -> Unit): KNodeDisposable? {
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
                onChunk(null)
            }
        }, "knode-tty-read-$fd").apply {
            isDaemon = true
            start()
        }
        return object : KNodeDisposable {
            override val isDisposed: Boolean get() = !running.get()
            override fun dispose() {
                running.set(false)
                thread.interrupt()
            }
        }
    }
}
