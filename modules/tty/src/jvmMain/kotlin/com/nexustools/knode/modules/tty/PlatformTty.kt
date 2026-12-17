package com.nexustools.knode.modules.tty

import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.jvm.KNodeJvmFfmLookup
import com.nexustools.knode.runtime.KNodeProcess
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

internal actual object PlatformTty {
    private val osName: String by lazy { System.getProperty("os.name").orEmpty().lowercase() }
    private val isWindows: Boolean get() = osName.contains("win")
    private val isMacos: Boolean get() = osName.contains("mac") || osName.contains("darwin")
    private val isLinux: Boolean get() = osName.contains("linux")

    actual fun isatty(fd: Int): Boolean {
        if (fd < 0) return false
        if (KNodeJvmFfmLookup.isSupported()) {
            ffmIsatty(fd)?.let { return it }
        }
        return fd in 0..2 && System.console() != null
    }

    actual fun getWindowSize(fd: Int): Pair<Int, Int> {
        val envCols = KNodeProcess.env["COLUMNS"]?.toIntOrNull()?.takeIf { it > 0 }
        val envRows = KNodeProcess.env["LINES"]?.toIntOrNull()?.takeIf { it > 0 }
        if (envCols != null && envRows != null) return envCols to envRows
        if (KNodeJvmFfmLookup.isSupported()) {
            ffmWindowSize(fd)?.let { return it }
        }
        return (envCols ?: 80) to (envRows ?: 24)
    }

    actual fun setRawMode(fd: Int, mode: Boolean) {
        if (!isatty(fd)) {
            throw KNodeUnsupportedCapabilityException("Cannot set raw mode on non-TTY fd=$fd")
        }
        throw KNodeUnsupportedCapabilityException("TTY raw mode modification on JVM requires native/Win32 runtime")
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
                message = "Unsupported write fd=$fd on JVM"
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
            } catch (err: IOException) {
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

    private fun ffmIsatty(fd: Int): Boolean? {
        if (fd !in 0..2) return false
        val lookup = KNodeJvmFfmLookup.open()
        val vlClass = Class.forName("java.lang.foreign.ValueLayout")
        val jInt = vlClass.getField("JAVA_INT").get(null)!!
        val jAddr = vlClass.getField("ADDRESS").get(null)!!
        val mlClass = Class.forName("java.lang.foreign.MemoryLayout")
        val fdClass = Class.forName("java.lang.foreign.FunctionDescriptor")
        val ofMethod = fdClass.getMethod("of", mlClass, java.lang.reflect.Array.newInstance(mlClass, 0).javaClass)

        fun arr(vararg items: Any): Any {
            val a = java.lang.reflect.Array.newInstance(mlClass, items.size)
            for (i in items.indices) java.lang.reflect.Array.set(a, i, items[i])
            return a
        }

        val arena = lookup.newConfinedArena()
        return try {
            if (isWindows) {
                val k32 = lookup.loadLibraryLookup("kernel32.dll", arena)
                val getStdSym = lookup.findSymbol(k32, "GetStdHandle") ?: return null
                val getFileTypeSym = lookup.findSymbol(k32, "GetFileType") ?: return null
                val getConsoleModeSym = lookup.findSymbol(k32, "GetConsoleMode") ?: return null
                val getStdMh = lookup.downcallHandle(getStdSym, ofMethod.invoke(null, jAddr, arr(jInt))!!) as java.lang.invoke.MethodHandle
                val getFileTypeMh = lookup.downcallHandle(getFileTypeSym, ofMethod.invoke(null, jInt, arr(jAddr))!!) as java.lang.invoke.MethodHandle
                val getConsoleModeMh = lookup.downcallHandle(getConsoleModeSym, ofMethod.invoke(null, jInt, arr(jAddr, jAddr))!!) as java.lang.invoke.MethodHandle

                val stdId = when (fd) {
                    0 -> -10
                    1 -> -11
                    2 -> -12
                    else -> return false
                }
                val handle = getStdMh.invoke(stdId)
                val fileType = getFileTypeMh.invoke(handle) as Int
                if (fileType != 2) return false // FILE_TYPE_CHAR
                val allocateMethod = Class.forName("java.lang.foreign.SegmentAllocator").getMethod("allocate", Long::class.javaPrimitiveType, Long::class.javaPrimitiveType)
                val modeBuf = allocateMethod.invoke(arena, 4L, 4L)!!
                (getConsoleModeMh.invoke(handle, modeBuf) as Int) != 0
            } else {
                val sym = lookup.findSymbolInDefaultLookup("isatty") ?: return null
                val mh = lookup.downcallHandle(sym, ofMethod.invoke(null, jInt, arr(jInt))!!) as java.lang.invoke.MethodHandle
                (mh.invoke(fd) as Int) != 0
            }
        } catch (_: IllegalCallerException) {
            // Native FFM access restricted by module flags; fall back cleanly.
            null
        } finally {
            arena.close()
        }
    }

    private fun ffmWindowSize(fd: Int): Pair<Int, Int>? {
        val lookup = KNodeJvmFfmLookup.open()
        val vlClass = Class.forName("java.lang.foreign.ValueLayout")
        val jInt = vlClass.getField("JAVA_INT").get(null)!!
        val jLong = vlClass.getField("JAVA_LONG").get(null)!!
        val jShort = vlClass.getField("JAVA_SHORT").get(null)!!
        val jAddr = vlClass.getField("ADDRESS").get(null)!!
        val mlClass = Class.forName("java.lang.foreign.MemoryLayout")
        val fdClass = Class.forName("java.lang.foreign.FunctionDescriptor")
        val ofMethod = fdClass.getMethod("of", mlClass, java.lang.reflect.Array.newInstance(mlClass, 0).javaClass)

        fun arr(vararg items: Any): Any {
            val a = java.lang.reflect.Array.newInstance(mlClass, items.size)
            for (i in items.indices) java.lang.reflect.Array.set(a, i, items[i])
            return a
        }

        val arena = lookup.newConfinedArena()
        return try {
            val allocateMethod = Class.forName("java.lang.foreign.SegmentAllocator").getMethod("allocate", Long::class.javaPrimitiveType, Long::class.javaPrimitiveType)
            val ofShortClass = Class.forName("java.lang.foreign.ValueLayout\$OfShort")
            val segClass = Class.forName("java.lang.foreign.MemorySegment")
            val getShort = segClass.getMethod("get", ofShortClass, Long::class.javaPrimitiveType)

            if (isWindows) {
                val k32 = lookup.loadLibraryLookup("kernel32.dll", arena)
                val getStdSym = lookup.findSymbol(k32, "GetStdHandle") ?: return null
                val getInfoSym = lookup.findSymbol(k32, "GetConsoleScreenBufferInfo") ?: return null
                val getStdMh = lookup.downcallHandle(getStdSym, ofMethod.invoke(null, jAddr, arr(jInt))!!) as java.lang.invoke.MethodHandle
                val getInfoMh = lookup.downcallHandle(getInfoSym, ofMethod.invoke(null, jInt, arr(jAddr, jAddr))!!) as java.lang.invoke.MethodHandle

                val stdId = when (fd) {
                    0 -> -10
                    1 -> -11
                    2 -> -12
                    else -> return null
                }
                val handle = getStdMh.invoke(stdId)
                val seg = allocateMethod.invoke(arena, 32L, 4L)!!
                val ok = getInfoMh.invoke(handle, seg) as Int
                if (ok == 0) return null
                val left = (getShort.invoke(seg, jShort, 10L) as Short).toInt()
                val top = (getShort.invoke(seg, jShort, 12L) as Short).toInt()
                val right = (getShort.invoke(seg, jShort, 14L) as Short).toInt()
                val bottom = (getShort.invoke(seg, jShort, 16L) as Short).toInt()
                val cols = (right - left + 1).coerceAtLeast(1)
                val rows = (bottom - top + 1).coerceAtLeast(1)
                cols to rows
            } else {
                val tiocgwinsz = when {
                    isMacos -> 0x40087468L
                    isLinux -> 0x5413L
                    else -> return null
                }
                val ioctlSym = lookup.findSymbolInDefaultLookup("ioctl") ?: return null
                val optionClass = Class.forName("java.lang.foreign.Linker\$Option")
                val firstVariadicArg = optionClass.getMethod("firstVariadicArg", Int::class.javaPrimitiveType)
                val variadicOpt = firstVariadicArg.invoke(null, 2)!!
                val ioctlMh = lookup.downcallHandle(
                    ioctlSym,
                    ofMethod.invoke(null, jInt, arr(jInt, jLong, jAddr))!!,
                    variadicOpt
                ) as java.lang.invoke.MethodHandle
                // struct winsize { unsigned short ws_row, ws_col, ws_xpixel, ws_ypixel; }
                val seg = allocateMethod.invoke(arena, 8L, 2L)!!
                val rc = ioctlMh.invoke(fd, tiocgwinsz, seg) as Int
                if (rc != 0) return null
                val rows = (getShort.invoke(seg, jShort, 0L) as Short).toInt() and 0xFFFF
                val cols = (getShort.invoke(seg, jShort, 2L) as Short).toInt() and 0xFFFF
                if (cols > 0 && rows > 0) cols to rows else null
            }
        } catch (_: IllegalCallerException) {
            null
        } finally {
            arena.close()
        }
    }
}
