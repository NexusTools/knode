package com.nexustools.knode.modules.tty

import com.nexustools.knode.api.KNodeTtyModule
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.jvm.KNodeJvmFfmLookup
import com.nexustools.knode.runtime.KNodeProcess
import java.io.FileOutputStream
import java.io.IOException

internal class JvmTtyBackend : TtyPlatformBackend {
    private val isWindows = System.getProperty("os.name").orEmpty().lowercase().contains("win")

    override fun isatty(fd: Int): Boolean {
        if (fd < 0) return false
        if (KNodeJvmFfmLookup.isSupported()) {
            ffmIsatty(fd)?.let { return it }
        }
        return fd in 0..2 && System.console() != null
    }

    override fun getWindowSize(fd: Int): Pair<Int, Int> {
        val envCols = KNodeProcess.env["COLUMNS"]?.toIntOrNull()?.takeIf { it > 0 }
        val envRows = KNodeProcess.env["LINES"]?.toIntOrNull()?.takeIf { it > 0 }
        if (envCols != null && envRows != null) return envCols to envRows
        if (KNodeJvmFfmLookup.isSupported()) {
            ffmWindowSize(fd)?.let { return it }
        }
        return (envCols ?: 80) to (envRows ?: 24)
    }

    override fun setRawMode(fd: Int, mode: Boolean) {
        if (!isatty(fd)) {
            throw KNodeUnsupportedCapabilityException("Cannot set raw mode on non-TTY fd=$fd")
        }
        throw KNodeUnsupportedCapabilityException("TTY raw mode modification on JVM requires native/Win32 runtime")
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
            else -> throw IOException("Unsupported write fd=$fd on JVM")
        }
    }

    override fun startReadFd(fd: Int, onChunk: (ByteArray?) -> Unit): KNodeDisposable? {
        if (fd != 0) return null
        var running = true
        val thread = Thread({
            val buf = ByteArray(4096)
            try {
                while (running) {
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
            override val isDisposed: Boolean get() = !running
            override fun dispose() {
                running = false
                thread.interrupt()
            }
        }
    }

    private fun ffmIsatty(fd: Int): Boolean? {
        if (fd !in 0..2) return false
        return try {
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
            try {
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
                    val allocateMethod = arena.javaClass.getMethod("allocate", Long::class.javaPrimitiveType, Long::class.javaPrimitiveType)
                    val modeBuf = allocateMethod.invoke(arena, 4L, 4L)!!
                    (getConsoleModeMh.invoke(handle, modeBuf) as Int) != 0
                } else {
                    val sym = lookup.findSymbolInDefaultLookup("isatty") ?: return null
                    val mh = lookup.downcallHandle(sym, ofMethod.invoke(null, jInt, arr(jInt))!!) as java.lang.invoke.MethodHandle
                    (mh.invoke(fd) as Int) != 0
                }
            } finally {
                arena.close()
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun ffmWindowSize(fd: Int): Pair<Int, Int>? {
        if (!isWindows) return null
        return try {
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
            try {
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
                // CONSOLE_SCREEN_BUFFER_INFO is 22 bytes; allocate 32
                val allocateMethod = arena.javaClass.getMethod("allocate", Long::class.javaPrimitiveType, Long::class.javaPrimitiveType)
                val seg = allocateMethod.invoke(arena, 32L, 4L)!!
                val ok = getInfoMh.invoke(handle, seg) as Int
                if (ok == 0) return null
                val jShort = vlClass.getField("JAVA_SHORT").get(null)!!
                val getShort = seg.javaClass.getMethod("get", Class.forName("java.lang.foreign.ValueLayout\$OfShort"), Long::class.javaPrimitiveType)
                // srWindow: Left=10, Top=12, Right=14, Bottom=16
                val left = (getShort.invoke(seg, jShort, 10L) as Short).toInt()
                val top = (getShort.invoke(seg, jShort, 12L) as Short).toInt()
                val right = (getShort.invoke(seg, jShort, 14L) as Short).toInt()
                val bottom = (getShort.invoke(seg, jShort, 16L) as Short).toInt()
                val cols = (right - left + 1).coerceAtLeast(1)
                val rows = (bottom - top + 1).coerceAtLeast(1)
                cols to rows
            } finally {
                arena.close()
            }
        } catch (_: Throwable) {
            null
        }
    }
}
