package com.nexustools.knode.serial

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.system.io.KNodeIoDispatcher
import kotlinx.coroutines.CoroutineScope
import java.io.File
import java.lang.invoke.MethodHandle
import java.lang.reflect.Array as ReflectArray
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.Optional

/**
 * JDK 22+ `java.lang.foreign` FFM bridge to POSIX `termios` (`open`, `close`, `read`, `write`,
 * `tcgetattr`, `cfsetispeed`, `cfsetospeed`, `tcsetattr`, `ioctl`) on Linux and macOS.
 */
internal class JvmPosixSerialFfmBridge(
    private val isMacOs: Boolean
) {
    private class Handles(
        val arenaOfConfinedMethod: Method,
        val arenaAllocateBytesMethod: Method,
        val arenaAllocateIntMethod: Method,
        val arenaAllocateUtf8Method: Method,
        val arenaCloseMethod: Method,
        val segFillMethod: Method,
        val segGetByteMethod: Method,
        val segSetByteMethod: Method,
        val segGetIntMethod: Method,
        val segSetIntMethod: Method,
        val segGetLongMethod: Method,
        val segSetLongMethod: Method,
        val segCopyToNativeMethod: Method,
        val segCopyFromNativeMethod: Method,
        val captureLayoutSize: Long,
        val errnoOffset: Long,
        val javaByteLayout: Any,
        val javaIntLayout: Any,
        val javaLongLayout: Any,
        val openFn: MethodHandle,
        val closeFn: MethodHandle,
        val readFn: MethodHandle,
        val writeFn: MethodHandle,
        val tcgetattrFn: MethodHandle,
        val tcsetattrFn: MethodHandle,
        val cfsetispeedFn: MethodHandle,
        val cfsetospeedFn: MethodHandle,
        val ioctlFn: MethodHandle
    )

    private val handles: Handles? by lazy { initOrNull() }

    val isAvailable: Boolean
        get() = handles != null

    fun listPorts(): List<SerialPortInfo> {
        return if (isMacOs) {
            File("/dev").listFiles().orEmpty()
                .filter { it.name.startsWith("cu.") }
                .sortedBy { it.name }
                .map { SerialPortInfo(it.absolutePath, it.name, it.name.removePrefix("cu.")) }
        } else {
            val sysTty = File("/sys/class/tty")
            if (!sysTty.isDirectory) return emptyList()
            sysTty.listFiles().orEmpty()
                .filter { dir ->
                    val name = dir.name
                    (name.startsWith("ttyUSB") || name.startsWith("ttyACM") || name.startsWith("ttyAMA") || name.startsWith("ttyS")) &&
                        File(dir, "device").exists() &&
                        File("/dev/$name").exists()
                }
                .sortedBy { it.name }
                .map { dir ->
                    val usbParent = File(dir, "device/../..")
                    val vid = readTrimmedOrNull(File(usbParent, "idVendor"))?.toIntOrNull(16)
                    val pid = readTrimmedOrNull(File(usbParent, "idProduct"))?.toIntOrNull(16)
                    val mfg = readTrimmedOrNull(File(usbParent, "manufacturer"))
                    val prod = readTrimmedOrNull(File(usbParent, "product"))
                    val serial = readTrimmedOrNull(File(usbParent, "serial"))
                    SerialPortInfo("/dev/${dir.name}", dir.name, prod ?: dir.name, mfg, serial, vid, pid)
                }
        }
    }

    fun open(pathOrId: String, config: SerialConfig, scope: CoroutineScope): SerialPortHandle {
        val h = handles ?: throw SerialUnsupportedException("POSIX serial FFM bridge unavailable.")
        val devPath = if (pathOrId.startsWith("/")) pathOrId else "/dev/$pathOrId"
        val oRdwrNocttyNonblock = if (isMacOs) (0x0002 or 0x20000 or 0x0004) else (0x0002 or 0x0100 or 0x0800)

        val arena = h.arenaOfConfinedMethod.invoke(null)
        try {
            val capture = h.arenaAllocateBytesMethod.invoke(arena, h.javaByteLayout, h.captureLayoutSize)
            val pathSeg = h.arenaAllocateUtf8Method.invoke(arena, devPath)
            val fd = h.openFn.invokeWithArguments(capture, pathSeg, oRdwrNocttyNonblock) as Int
            if (fd < 0) {
                val err = h.segGetIntMethod.invoke(capture, h.javaIntLayout, h.errnoOffset) as Int
                val code = when (err) {
                    2 -> SerialException.NOT_FOUND_ERROR
                    1, 13 -> SerialException.SECURITY_ERROR
                    else -> SerialException.NETWORK_ERROR
                }
                throw SerialException(code, "open('$devPath') failed (errno=$err).")
            }

            try {
                val tio = h.arenaAllocateBytesMethod.invoke(arena, h.javaByteLayout, 128L)
                h.segFillMethod.invoke(tio, 0.toByte())
                if ((h.tcgetattrFn.invokeWithArguments(capture, fd, tio) as Int) != 0) {
                    val err = h.segGetIntMethod.invoke(capture, h.javaIntLayout, h.errnoOffset) as Int
                    throw SerialException(SerialException.NETWORK_ERROR, "tcgetattr failed (errno=$err).")
                }

                if (isMacOs) {
                    val baseSpeed = if (config.baudRate <= 230400) config.baudRate.toLong() else 9600L
                    h.cfsetispeedFn.invokeWithArguments(capture, tio, baseSpeed)
                    h.cfsetospeedFn.invokeWithArguments(capture, tio, baseSpeed)

                    val iflag = (h.segGetLongMethod.invoke(tio, h.javaLongLayout, 0L) as Long) and (0x0001L or 0x0040L or 0x0100L or 0x0020L or 0x0200L or 0x0400L or 0x0800L).inv()
                    val oflag = (h.segGetLongMethod.invoke(tio, h.javaLongLayout, 8L) as Long) and 0x0001L.inv()
                    var cflag = (h.segGetLongMethod.invoke(tio, h.javaLongLayout, 16L) as Long) and (0x0300L or 0x1000L or 0x2000L or 0x0400L).inv()
                    cflag = cflag or when (config.dataBits) {
                        5 -> 0x0000L
                        6 -> 0x0100L
                        7 -> 0x0200L
                        else -> 0x0300L
                    }
                    cflag = cflag or when (config.parity) {
                        SerialParity.NONE -> 0L
                        SerialParity.ODD -> 0x1000L or 0x2000L
                        SerialParity.EVEN -> 0x1000L
                        SerialParity.MARK, SerialParity.SPACE ->
                            throw SerialException(SerialException.NOT_SUPPORTED_ERROR, "Parity ${config.parity} unsupported on macOS.")
                    }
                    if (config.stopBits == 2) cflag = cflag or 0x0400L
                    cflag = cflag or 0x8000L or 0x0800L // CLOCAL | CREAD
                    val lflag = (h.segGetLongMethod.invoke(tio, h.javaLongLayout, 24L) as Long) and (0x0008L or 0x0100L or 0x0080L or 0x0400L).inv()

                    h.segSetLongMethod.invoke(tio, h.javaLongLayout, 0L, iflag)
                    h.segSetLongMethod.invoke(tio, h.javaLongLayout, 8L, oflag)
                    h.segSetLongMethod.invoke(tio, h.javaLongLayout, 16L, cflag)
                    h.segSetLongMethod.invoke(tio, h.javaLongLayout, 24L, lflag)
                    h.segSetByteMethod.invoke(tio, h.javaByteLayout, 32L + 16L, 0.toByte()) // VMIN
                    h.segSetByteMethod.invoke(tio, h.javaByteLayout, 32L + 17L, 1.toByte()) // VTIME
                } else {
                    val baudCode = mapLinuxBaudRate(config.baudRate)
                        ?: throw SerialException(SerialException.TYPE_ERROR, "Unsupported Linux baudRate: ${config.baudRate}.")
                    h.cfsetispeedFn.invokeWithArguments(capture, tio, baudCode.toLong())
                    h.cfsetospeedFn.invokeWithArguments(capture, tio, baudCode.toLong())

                    val iflag = (h.segGetIntMethod.invoke(tio, h.javaIntLayout, 0L) as Int) and (0x0001 or 0x0040 or 0x0100 or 0x0020 or 0x0400 or 0x1000 or 0x0800).inv()
                    val oflag = (h.segGetIntMethod.invoke(tio, h.javaIntLayout, 4L) as Int) and 0x0001.inv()
                    var cflag = (h.segGetIntMethod.invoke(tio, h.javaIntLayout, 8L) as Int) and (0x0030 or 0x0100 or 0x0200 or 0x40000000 or 0x0040 or 0x80000000.toInt()).inv()
                    cflag = cflag or when (config.dataBits) {
                        5 -> 0x0000
                        6 -> 0x0010
                        7 -> 0x0020
                        else -> 0x0030
                    }
                    cflag = cflag or when (config.parity) {
                        SerialParity.NONE -> 0
                        SerialParity.ODD -> 0x0100 or 0x0200
                        SerialParity.EVEN -> 0x0100
                        SerialParity.MARK -> 0x0100 or 0x0200 or 0x40000000
                        SerialParity.SPACE -> 0x0100 or 0x40000000
                    }
                    if (config.stopBits == 2) cflag = cflag or 0x0040
                    cflag = cflag or 0x0800 or 0x0080 // CLOCAL | CREAD
                    val lflag = (h.segGetIntMethod.invoke(tio, h.javaIntLayout, 12L) as Int) and (0x0008 or 0x0002 or 0x0001 or 0x8000).inv()

                    h.segSetIntMethod.invoke(tio, h.javaIntLayout, 0L, iflag)
                    h.segSetIntMethod.invoke(tio, h.javaIntLayout, 4L, oflag)
                    h.segSetIntMethod.invoke(tio, h.javaIntLayout, 8L, cflag)
                    h.segSetIntMethod.invoke(tio, h.javaIntLayout, 12L, lflag)
                    h.segSetByteMethod.invoke(tio, h.javaByteLayout, 17L + 5L, 1.toByte()) // VTIME
                    h.segSetByteMethod.invoke(tio, h.javaByteLayout, 17L + 6L, 0.toByte()) // VMIN
                }

                if ((h.tcsetattrFn.invokeWithArguments(capture, fd, 0, tio) as Int) != 0) {
                    val err = h.segGetIntMethod.invoke(capture, h.javaIntLayout, h.errnoOffset) as Int
                    throw SerialException(SerialException.NETWORK_ERROR, "tcsetattr failed (errno=$err).")
                }
                if (isMacOs && config.baudRate > 230400) {
                    val speedBox = h.arenaAllocateIntMethod.invoke(arena, h.javaIntLayout)
                    h.segSetIntMethod.invoke(speedBox, h.javaIntLayout, 0L, config.baudRate)
                    if ((h.ioctlFn.invokeWithArguments(capture, fd, 0x80045402L, speedBox) as Int) != 0) {
                        val err = h.segGetIntMethod.invoke(capture, h.javaIntLayout, h.errnoOffset) as Int
                        throw SerialException(SerialException.TYPE_ERROR, "IOSSIOSPEED failed (errno=$err).")
                    }
                }
            } catch (e: Throwable) {
                h.closeFn.invokeWithArguments(capture, fd)
                throw e
            }

            return Handle(devPath, config, fd, isMacOs, h, scope)
        } finally {
            h.arenaCloseMethod.invoke(arena)
        }
    }

    private class Handle(
        override val portId: String,
        override val config: SerialConfig,
        private val fd: Int,
        private val isMacOs: Boolean,
        private val h: Handles,
        private val scope: CoroutineScope
    ) : SerialPortHandle {
        private val lock = KNodePlatformLock()
        private var closed: Boolean = false

        override val isOpen: Boolean
            get() = lock.withLock { !closed }

        override fun read(maxBytes: Int): KNodePromise<ByteArray> {
            val loop = KNodeEventLoop.currentOrNull()
            if (maxBytes <= 0) {
                return KNodePromise.reject(SerialException(SerialException.TYPE_ERROR, "maxBytes must be > 0."), loop)
            }
            return KNodePromise.async(scope, loop) {
                KNodeIoDispatcher.shared.run {
                    val activeFd = requireOpenFd()
                    val arena = h.arenaOfConfinedMethod.invoke(null)
                    try {
                        val capture = h.arenaAllocateBytesMethod.invoke(arena, h.javaByteLayout, h.captureLayoutSize)
                        val buf = h.arenaAllocateBytesMethod.invoke(arena, h.javaByteLayout, maxBytes.toLong())
                        val got = h.readFn.invokeWithArguments(capture, activeFd, buf, maxBytes.toLong()) as Long
                        if (got < 0L) {
                            val err = h.segGetIntMethod.invoke(capture, h.javaIntLayout, h.errnoOffset) as Int
                            val eagain = if (isMacOs) 35 else 11
                            if (err == eagain || err == 4) ByteArray(0)
                            else throw SerialException(SerialException.NETWORK_ERROR, "read failed (errno=$err).")
                        } else if (got == 0L) {
                            ByteArray(0)
                        } else {
                            val n = got.toInt().coerceIn(0, maxBytes)
                            val out = ByteArray(n)
                            h.segCopyFromNativeMethod.invoke(null, buf, h.javaByteLayout, 0L, out, 0, n)
                            out
                        }
                    } finally {
                        h.arenaCloseMethod.invoke(arena)
                    }
                }
            }
        }

        override fun write(data: ByteArray): KNodePromise<Int> {
            val loop = KNodeEventLoop.currentOrNull()
            return KNodePromise.async(scope, loop) {
                if (data.isEmpty()) return@async 0
                KNodeIoDispatcher.shared.run {
                    val activeFd = requireOpenFd()
                    val arena = h.arenaOfConfinedMethod.invoke(null)
                    try {
                        val capture = h.arenaAllocateBytesMethod.invoke(arena, h.javaByteLayout, h.captureLayoutSize)
                        val buf = h.arenaAllocateBytesMethod.invoke(arena, h.javaByteLayout, data.size.toLong())
                        h.segCopyToNativeMethod.invoke(null, data, 0, buf, h.javaByteLayout, 0L, data.size)
                        val wrote = h.writeFn.invokeWithArguments(capture, activeFd, buf, data.size.toLong()) as Long
                        if (wrote < 0L) {
                            val err = h.segGetIntMethod.invoke(capture, h.javaIntLayout, h.errnoOffset) as Int
                            throw SerialException(SerialException.NETWORK_ERROR, "write failed (errno=$err).")
                        }
                        wrote.toInt()
                    } finally {
                        h.arenaCloseMethod.invoke(arena)
                    }
                }
            }
        }

        override fun setDtr(enabled: Boolean): KNodePromise<Unit> = setModemBit(0x002, enabled)
        override fun setRts(enabled: Boolean): KNodePromise<Unit> = setModemBit(0x004, enabled)

        private fun setModemBit(bit: Int, enabled: Boolean): KNodePromise<Unit> {
            val loop = KNodeEventLoop.currentOrNull()
            return KNodePromise.async(scope, loop) {
                KNodeIoDispatcher.shared.run {
                    val activeFd = requireOpenFd()
                    val arena = h.arenaOfConfinedMethod.invoke(null)
                    try {
                        val capture = h.arenaAllocateBytesMethod.invoke(arena, h.javaByteLayout, h.captureLayoutSize)
                        val bitBox = h.arenaAllocateIntMethod.invoke(arena, h.javaIntLayout)
                        h.segSetIntMethod.invoke(bitBox, h.javaIntLayout, 0L, bit)
                        val req = if (isMacOs) {
                            if (enabled) 0x8004746CL else 0x8004746BL
                        } else {
                            if (enabled) 0x5416L else 0x5417L
                        }
                        if ((h.ioctlFn.invokeWithArguments(capture, activeFd, req, bitBox) as Int) != 0) {
                            val err = h.segGetIntMethod.invoke(capture, h.javaIntLayout, h.errnoOffset) as Int
                            throw SerialException(SerialException.NETWORK_ERROR, "ioctl modem bit failed (errno=$err).")
                        }
                    } finally {
                        h.arenaCloseMethod.invoke(arena)
                    }
                }
            }
        }

        override fun close(): KNodePromise<Unit> {
            val loop = KNodeEventLoop.currentOrNull()
            return KNodePromise.async(scope, loop) {
                val shouldClose = lock.withLock {
                    if (closed) false else {
                        closed = true
                        true
                    }
                }
                if (shouldClose) {
                    KNodeIoDispatcher.shared.run {
                        val arena = h.arenaOfConfinedMethod.invoke(null)
                        try {
                            val capture = h.arenaAllocateBytesMethod.invoke(arena, h.javaByteLayout, h.captureLayoutSize)
                            h.closeFn.invokeWithArguments(capture, fd)
                        } finally {
                            h.arenaCloseMethod.invoke(arena)
                        }
                    }
                }
            }
        }

        private fun requireOpenFd(): Int = lock.withLock {
            if (closed) throw SerialException(SerialException.INVALID_STATE_ERROR, "Serial port '$portId' is closed.")
            fd
        }
    }

    private fun initOrNull(): Handles? {
        return try {
            val linkerClass = Class.forName("java.lang.foreign.Linker")
            val optionClass = Class.forName("java.lang.foreign.Linker\$Option")
            val arenaClass = Class.forName("java.lang.foreign.Arena")
            val lookupClass = Class.forName("java.lang.foreign.SymbolLookup")
            val fdClass = Class.forName("java.lang.foreign.FunctionDescriptor")
            val memLayoutClass = Class.forName("java.lang.foreign.MemoryLayout")
            val pathElemClass = Class.forName("java.lang.foreign.MemoryLayout\$PathElement")
            val valueLayoutClass = Class.forName("java.lang.foreign.ValueLayout")
            val ofByteClass = Class.forName("java.lang.foreign.ValueLayout\$OfByte")
            val ofIntClass = Class.forName("java.lang.foreign.ValueLayout\$OfInt")
            val ofLongClass = Class.forName("java.lang.foreign.ValueLayout\$OfLong")
            val segClass = Class.forName("java.lang.foreign.MemorySegment")

            val nativeLinker = linkerClass.getMethod("nativeLinker").invoke(null)
            val defaultLookup = linkerClass.getMethod("defaultLookup").invoke(nativeLinker)
            val findMethod = lookupClass.getMethod("find", String::class.java)

            val captureOpt = optionClass.getMethod("captureCallState", Array<String>::class.java).invoke(null, arrayOf("errno"))
            val captureLayout = optionClass.getMethod("captureStateLayout").invoke(null)
            val captureSize = memLayoutClass.getMethod("byteSize").invoke(captureLayout) as Long
            val pathElemArray = ReflectArray.newInstance(pathElemClass, 1)
            ReflectArray.set(pathElemArray, 0, pathElemClass.getMethod("groupElement", String::class.java).invoke(null, "errno"))
            val errnoOff = memLayoutClass.getMethod("byteOffset", pathElemArray.javaClass).invoke(captureLayout, pathElemArray) as Long

            val javaByte = valueLayoutClass.getField("JAVA_BYTE").get(null)
            val javaInt = valueLayoutClass.getField("JAVA_INT").get(null)
            val javaLong = valueLayoutClass.getField("JAVA_LONG").get(null)
            val addressLayout = valueLayoutClass.getField("ADDRESS").get(null)

            val layoutArrayType = ReflectArray.newInstance(memLayoutClass, 0).javaClass
            val optionArrayType = ReflectArray.newInstance(optionClass, 0).javaClass
            val fdOfMethod = fdClass.getMethod("of", memLayoutClass, layoutArrayType)
            val downcallMethod = linkerClass.getMethod("downcallHandle", segClass, fdClass, optionArrayType)
            val captureOptions = ReflectArray.newInstance(optionClass, 1).also { ReflectArray.set(it, 0, captureOpt) }
            val variadicOpt = optionClass.getMethod("firstVariadicArg", Int::class.javaPrimitiveType).invoke(null, 2)
            val ioctlOptions = ReflectArray.newInstance(optionClass, 2).also {
                ReflectArray.set(it, 0, captureOpt)
                ReflectArray.set(it, 1, variadicOpt)
            }

            fun downcall(name: String, ret: Any, opts: Any, vararg args: Any): MethodHandle? {
                @Suppress("UNCHECKED_CAST")
                val opt = findMethod.invoke(defaultLookup, name) as Optional<Any>
                if (!opt.isPresent) return null
                val argArray = ReflectArray.newInstance(memLayoutClass, args.size)
                for (i in args.indices) ReflectArray.set(argArray, i, args[i])
                val desc = fdOfMethod.invoke(null, ret, argArray)
                return downcallMethod.invoke(nativeLinker, opt.get(), desc, opts) as MethodHandle
            }

            Handles(
                arenaOfConfinedMethod = arenaClass.getMethod("ofConfined"),
                arenaAllocateBytesMethod = arenaClass.getMethod("allocate", memLayoutClass, Long::class.javaPrimitiveType),
                arenaAllocateIntMethod = arenaClass.getMethod("allocate", memLayoutClass),
                arenaAllocateUtf8Method = arenaClass.getMethod("allocateFrom", String::class.java),
                arenaCloseMethod = arenaClass.getMethod("close"),
                segFillMethod = segClass.getMethod("fill", Byte::class.javaPrimitiveType),
                segGetByteMethod = segClass.getMethod("get", ofByteClass, Long::class.javaPrimitiveType),
                segSetByteMethod = segClass.getMethod("set", ofByteClass, Long::class.javaPrimitiveType, Byte::class.javaPrimitiveType),
                segGetIntMethod = segClass.getMethod("get", ofIntClass, Long::class.javaPrimitiveType),
                segSetIntMethod = segClass.getMethod("set", ofIntClass, Long::class.javaPrimitiveType, Int::class.javaPrimitiveType),
                segGetLongMethod = segClass.getMethod("get", ofLongClass, Long::class.javaPrimitiveType),
                segSetLongMethod = segClass.getMethod("set", ofLongClass, Long::class.javaPrimitiveType, Long::class.javaPrimitiveType),
                segCopyToNativeMethod = segClass.getMethod("copy", Any::class.java, Int::class.javaPrimitiveType, segClass, valueLayoutClass, Long::class.javaPrimitiveType, Int::class.javaPrimitiveType),
                segCopyFromNativeMethod = segClass.getMethod("copy", segClass, valueLayoutClass, Long::class.javaPrimitiveType, Any::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType),
                captureLayoutSize = captureSize,
                errnoOffset = errnoOff,
                javaByteLayout = javaByte,
                javaIntLayout = javaInt,
                javaLongLayout = javaLong,
                openFn = downcall("open", javaInt, captureOptions, addressLayout, javaInt) ?: return null,
                closeFn = downcall("close", javaInt, captureOptions, javaInt) ?: return null,
                readFn = downcall("read", javaLong, captureOptions, javaInt, addressLayout, javaLong) ?: return null,
                writeFn = downcall("write", javaLong, captureOptions, javaInt, addressLayout, javaLong) ?: return null,
                tcgetattrFn = downcall("tcgetattr", javaInt, captureOptions, javaInt, addressLayout) ?: return null,
                tcsetattrFn = downcall("tcsetattr", javaInt, captureOptions, javaInt, javaInt, addressLayout) ?: return null,
                cfsetispeedFn = downcall("cfsetispeed", javaInt, captureOptions, addressLayout, javaLong) ?: return null,
                cfsetospeedFn = downcall("cfsetospeed", javaInt, captureOptions, addressLayout, javaLong) ?: return null,
                ioctlFn = downcall("ioctl", javaInt, if (isMacOs) ioctlOptions else captureOptions, javaInt, javaLong, addressLayout) ?: return null
            )
        } catch (_: ClassNotFoundException) {
            null
        } catch (_: NoSuchMethodException) {
            null
        } catch (_: NoSuchFieldException) {
            null
        } catch (_: LinkageError) {
            null
        } catch (_: SecurityException) {
            null
        } catch (_: UnsupportedOperationException) {
            null
        } catch (e: InvocationTargetException) {
            val c = e.cause
            if (c is IllegalCallerException || c is IllegalArgumentException || c is SecurityException || c is UnsupportedOperationException || c is LinkageError) {
                null
            } else {
                throw e
            }
        } catch (_: IllegalCallerException) {
            null
        }
    }

    private companion object {
        fun readTrimmedOrNull(file: File): String? =
            if (file.isFile && file.canRead()) file.readText().trim().ifEmpty { null } else null

        fun mapLinuxBaudRate(baud: Int): Int? = when (baud) {
            300 -> 7
            1200 -> 9
            2400 -> 11
            4800 -> 12
            9600 -> 13
            19200 -> 14
            38400 -> 15
            57600 -> 4097
            115200 -> 4098
            230400 -> 4099
            460800 -> 4100
            500000 -> 4101
            576000 -> 4102
            921600 -> 4103
            1000000 -> 4104
            1500000 -> 4107
            2000000 -> 4108
            3000000 -> 4110
            4000000 -> 4112
            else -> null
        }
    }
}
