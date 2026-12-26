package com.nexustools.knode.serial

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.system.io.KNodeIoDispatcher
import kotlinx.coroutines.CoroutineScope
import java.lang.invoke.MethodHandle
import java.lang.reflect.Array as ReflectArray
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.nio.charset.StandardCharsets
import java.util.Optional

/**
 * JDK 22+ `java.lang.foreign` FFM bridge to Windows `setupapi.dll`, `advapi32.dll`, and
 * `kernel32.dll` serial COM port APIs.
 */
internal class JvmWindowsSerialFfmBridge {
    private class Handles(
        val nullSeg: Any,
        val arenaOfConfinedMethod: Method,
        val arenaAllocateBytesMethod: Method,
        val arenaAllocateIntMethod: Method,
        val arenaAllocateAddrMethod: Method,
        val arenaCloseMethod: Method,
        val segAddressMethod: Method,
        val segFillMethod: Method,
        val segGetByteMethod: Method,
        val segSetByteMethod: Method,
        val segGetIntMethod: Method,
        val segSetIntMethod: Method,
        val segGetAddrMethod: Method,
        val segCopyToNativeMethod: Method,
        val segCopyFromNativeMethod: Method,
        val captureLayoutSize: Long,
        val getLastErrorOffset: Long,
        val javaByteLayout: Any,
        val javaIntLayout: Any,
        val addressLayout: Any,
        val createFileWFn: MethodHandle,
        val closeHandleFn: MethodHandle,
        val readFileFn: MethodHandle,
        val writeFileFn: MethodHandle,
        val getCommStateFn: MethodHandle,
        val setCommStateFn: MethodHandle,
        val setCommTimeoutsFn: MethodHandle,
        val escapeCommFunctionFn: MethodHandle,
        val setupDiGetClassDevsWFn: MethodHandle?,
        val setupDiEnumDeviceInfoFn: MethodHandle?,
        val setupDiOpenDevRegKeyFn: MethodHandle?,
        val setupDiGetDeviceInstanceIdWFn: MethodHandle?,
        val setupDiGetDeviceRegistryPropertyWFn: MethodHandle?,
        val setupDiDestroyDeviceInfoListFn: MethodHandle?,
        val regQueryValueExWFn: MethodHandle?,
        val regCloseKeyFn: MethodHandle?
    )

    private val handles: Handles? by lazy { initOrNull() }

    val isAvailable: Boolean
        get() = handles != null

    fun listPorts(): List<SerialPortInfo> {
        val h = handles ?: throw SerialUnsupportedException("Windows serial FFM bridge unavailable.")
        val getDevs = h.setupDiGetClassDevsWFn ?: return emptyList()
        val enumInfo = h.setupDiEnumDeviceInfoFn ?: return emptyList()
        val openReg = h.setupDiOpenDevRegKeyFn ?: return emptyList()
        val destroyList = h.setupDiDestroyDeviceInfoListFn ?: return emptyList()
        val regQuery = h.regQueryValueExWFn ?: return emptyList()
        val regClose = h.regCloseKeyFn ?: return emptyList()

        val arena = h.arenaOfConfinedMethod.invoke(null)
        try {
            val guidSeg = allocBytes(h, arena, 16)
            copyBytesToSeg(h, GUID_DEVINTERFACE_COMPORT_BYTES, guidSeg)
            val hDevInfo = getDevs.invokeWithArguments(guidSeg, h.nullSeg, h.nullSeg, 0x12)
            if (isInvalidHandle(h, hDevInfo)) return emptyList()

            val out = ArrayList<SerialPortInfo>()
            val seenPaths = HashSet<String>()
            try {
                val devInfoData = allocBytes(h, arena, 32)
                val idBuf = allocBytes(h, arena, 1024)
                val propBuf = allocBytes(h, arena, 1024)
                val valSize = h.arenaAllocateIntMethod.invoke(arena, h.javaIntLayout)
                val portValName = allocUtf16(h, arena, "PortName")
                var index = 0
                while (true) {
                    h.segFillMethod.invoke(devInfoData, 0.toByte())
                    h.segSetIntMethod.invoke(devInfoData, h.javaIntLayout, 0L, 32)
                    if ((enumInfo.invokeWithArguments(hDevInfo, index, devInfoData) as Int) == 0) break
                    index++

                    val hKey = openReg.invokeWithArguments(hDevInfo, devInfoData, 1, 0, 1, 0x20019)
                    if (isInvalidHandle(h, hKey)) continue
                    val portName = try {
                        h.segFillMethod.invoke(propBuf, 0.toByte())
                        h.segSetIntMethod.invoke(valSize, h.javaIntLayout, 0L, 1022)
                        val rc = regQuery.invokeWithArguments(hKey, portValName, h.nullSeg, h.nullSeg, propBuf, valSize) as Int
                        if (rc == 0) readUtf16Z(h, propBuf, 511).trim() else ""
                    } finally {
                        regClose.invokeWithArguments(hKey)
                    }
                    if (portName.isBlank()) continue
                    val normPath = normalizeComPath(portName)
                    if (!seenPaths.add(normPath)) continue

                    var instanceId = ""
                    if (h.setupDiGetDeviceInstanceIdWFn != null) {
                        h.segFillMethod.invoke(idBuf, 0.toByte())
                        if ((h.setupDiGetDeviceInstanceIdWFn.invokeWithArguments(hDevInfo, devInfoData, idBuf, 512, h.nullSeg) as Int) != 0) {
                            instanceId = readUtf16Z(h, idBuf, 511)
                        }
                    }
                    val vidPid = parseVidPid(instanceId)
                    val friendly = readRegProp(h, hDevInfo, devInfoData, 12, propBuf)
                        ?: readRegProp(h, hDevInfo, devInfoData, 0, propBuf)
                    val mfg = readRegProp(h, hDevInfo, devInfoData, 11, propBuf)
                    val serial = instanceId.substringAfterLast('\\', "").takeIf { !it.contains('&') && it.isNotBlank() }
                    out.add(SerialPortInfo(normPath, portName, friendly ?: portName, mfg, serial, vidPid?.first, vidPid?.second))
                }
            } finally {
                destroyList.invokeWithArguments(hDevInfo)
            }
            return out
        } finally {
            h.arenaCloseMethod.invoke(arena)
        }
    }

    fun open(pathOrId: String, config: SerialConfig, scope: CoroutineScope): SerialPortHandle {
        val h = handles ?: throw SerialUnsupportedException("Windows serial FFM bridge unavailable.")
        val normPath = normalizeComPath(pathOrId)
        val arena = h.arenaOfConfinedMethod.invoke(null)
        try {
            val capture = allocBytes(h, arena, h.captureLayoutSize.toInt())
            val wPath = allocUtf16(h, arena, normPath)
            val handleSeg = h.createFileWFn.invokeWithArguments(
                capture,
                wPath,
                0xC0000000.toInt(),
                0,
                h.nullSeg,
                3,
                0x80,
                h.nullSeg
            )
            if (isInvalidHandle(h, handleSeg)) {
                val err = h.segGetIntMethod.invoke(capture, h.javaIntLayout, h.getLastErrorOffset) as Int
                val code = when (err) {
                    2, 3 -> SerialException.NOT_FOUND_ERROR
                    5, 32 -> SerialException.SECURITY_ERROR
                    else -> SerialException.NETWORK_ERROR
                }
                throw SerialException(code, "CreateFileW failed for '$normPath' (Win32 error=$err).")
            }

            try {
                val dcb = allocBytes(h, arena, 28)
                h.segFillMethod.invoke(dcb, 0.toByte())
                h.segSetIntMethod.invoke(dcb, h.javaIntLayout, 0L, 28)
                if ((h.getCommStateFn.invokeWithArguments(capture, handleSeg, dcb) as Int) == 0) {
                    val err = h.segGetIntMethod.invoke(capture, h.javaIntLayout, h.getLastErrorOffset) as Int
                    throw SerialException(SerialException.NETWORK_ERROR, "GetCommState failed (Win32 error=$err).")
                }
                h.segSetIntMethod.invoke(dcb, h.javaIntLayout, 4L, config.baudRate)
                var flags = (h.segGetIntMethod.invoke(dcb, h.javaIntLayout, 8L) as Int)
                flags = flags and (0x00003033.inv())
                flags = flags or 0x00000001 // fBinary=1
                if (config.parity != SerialParity.NONE) flags = flags or 0x00000002
                flags = flags or (1 shl 4) or (1 shl 12) // DTR_CONTROL_ENABLE | RTS_CONTROL_ENABLE
                h.segSetIntMethod.invoke(dcb, h.javaIntLayout, 8L, flags)
                h.segSetByteMethod.invoke(dcb, h.javaByteLayout, 18L, config.dataBits.toByte())
                h.segSetByteMethod.invoke(
                    dcb,
                    h.javaByteLayout,
                    19L,
                    when (config.parity) {
                        SerialParity.NONE -> 0.toByte()
                        SerialParity.ODD -> 1.toByte()
                        SerialParity.EVEN -> 2.toByte()
                        SerialParity.MARK -> 3.toByte()
                        SerialParity.SPACE -> 4.toByte()
                    }
                )
                h.segSetByteMethod.invoke(
                    dcb,
                    h.javaByteLayout,
                    20L,
                    if (config.stopBits == 2) 2.toByte() else 0.toByte()
                )
                if ((h.setCommStateFn.invokeWithArguments(capture, handleSeg, dcb) as Int) == 0) {
                    val err = h.segGetIntMethod.invoke(capture, h.javaIntLayout, h.getLastErrorOffset) as Int
                    throw SerialException(SerialException.NETWORK_ERROR, "SetCommState failed (Win32 error=$err).")
                }

                val timeouts = allocBytes(h, arena, 20)
                h.segSetIntMethod.invoke(timeouts, h.javaIntLayout, 0L, -1)
                h.segSetIntMethod.invoke(timeouts, h.javaIntLayout, 4L, 0)
                h.segSetIntMethod.invoke(timeouts, h.javaIntLayout, 8L, 50)
                h.segSetIntMethod.invoke(timeouts, h.javaIntLayout, 12L, 0)
                h.segSetIntMethod.invoke(timeouts, h.javaIntLayout, 16L, 1000)
                if ((h.setCommTimeoutsFn.invokeWithArguments(capture, handleSeg, timeouts) as Int) == 0) {
                    val err = h.segGetIntMethod.invoke(capture, h.javaIntLayout, h.getLastErrorOffset) as Int
                    throw SerialException(SerialException.NETWORK_ERROR, "SetCommTimeouts failed (Win32 error=$err).")
                }
            } catch (e: Throwable) {
                h.closeHandleFn.invokeWithArguments(handleSeg)
                throw e
            }

            return Handle(normPath, config, handleSeg, h, scope)
        } finally {
            h.arenaCloseMethod.invoke(arena)
        }
    }

    private class Handle(
        override val portId: String,
        override val config: SerialConfig,
        private val handleSeg: Any,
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
                    val active = requireOpen()
                    val arena = h.arenaOfConfinedMethod.invoke(null)
                    try {
                        val capture = allocBytes(h, arena, h.captureLayoutSize.toInt())
                        val buf = allocBytes(h, arena, maxBytes)
                        val countBox = h.arenaAllocateIntMethod.invoke(arena, h.javaIntLayout)
                        h.segSetIntMethod.invoke(countBox, h.javaIntLayout, 0L, 0)
                        val ok = h.readFileFn.invokeWithArguments(capture, active, buf, maxBytes, countBox, h.nullSeg) as Int
                        if (ok == 0) {
                            val err = h.segGetIntMethod.invoke(capture, h.javaIntLayout, h.getLastErrorOffset) as Int
                            throw SerialException(SerialException.NETWORK_ERROR, "ReadFile failed (Win32 error=$err).")
                        }
                        val n = (h.segGetIntMethod.invoke(countBox, h.javaIntLayout, 0L) as Int).coerceIn(0, maxBytes)
                        val out = ByteArray(n)
                        if (n > 0) {
                            h.segCopyFromNativeMethod.invoke(null, buf, h.javaByteLayout, 0L, out, 0, n)
                        }
                        out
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
                    val active = requireOpen()
                    val arena = h.arenaOfConfinedMethod.invoke(null)
                    try {
                        val capture = allocBytes(h, arena, h.captureLayoutSize.toInt())
                        val buf = allocBytes(h, arena, data.size)
                        copyBytesToSeg(h, data, buf)
                        val countBox = h.arenaAllocateIntMethod.invoke(arena, h.javaIntLayout)
                        h.segSetIntMethod.invoke(countBox, h.javaIntLayout, 0L, 0)
                        val ok = h.writeFileFn.invokeWithArguments(capture, active, buf, data.size, countBox, h.nullSeg) as Int
                        if (ok == 0) {
                            val err = h.segGetIntMethod.invoke(capture, h.javaIntLayout, h.getLastErrorOffset) as Int
                            throw SerialException(SerialException.NETWORK_ERROR, "WriteFile failed (Win32 error=$err).")
                        }
                        h.segGetIntMethod.invoke(countBox, h.javaIntLayout, 0L) as Int
                    } finally {
                        h.arenaCloseMethod.invoke(arena)
                    }
                }
            }
        }

        override fun setDtr(enabled: Boolean): KNodePromise<Unit> = escapeComm(if (enabled) 5 else 6)
        override fun setRts(enabled: Boolean): KNodePromise<Unit> = escapeComm(if (enabled) 3 else 4)

        private fun escapeComm(funcCode: Int): KNodePromise<Unit> {
            val loop = KNodeEventLoop.currentOrNull()
            return KNodePromise.async(scope, loop) {
                KNodeIoDispatcher.shared.run {
                    val active = requireOpen()
                    val arena = h.arenaOfConfinedMethod.invoke(null)
                    try {
                        val capture = allocBytes(h, arena, h.captureLayoutSize.toInt())
                        if ((h.escapeCommFunctionFn.invokeWithArguments(capture, active, funcCode) as Int) == 0) {
                            val err = h.segGetIntMethod.invoke(capture, h.javaIntLayout, h.getLastErrorOffset) as Int
                            throw SerialException(SerialException.NETWORK_ERROR, "EscapeCommFunction($funcCode) failed (Win32 error=$err).")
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
                        h.closeHandleFn.invokeWithArguments(handleSeg)
                    }
                }
            }
        }

        private fun requireOpen(): Any = lock.withLock {
            if (closed) throw SerialException(SerialException.INVALID_STATE_ERROR, "Serial port '$portId' is closed.")
            handleSeg
        }
    }

    private fun readRegProp(h: Handles, hDevInfo: Any, devInfoData: Any, propCode: Int, propBuf: Any): String? {
        val fn = h.setupDiGetDeviceRegistryPropertyWFn ?: return null
        h.segFillMethod.invoke(propBuf, 0.toByte())
        if ((fn.invokeWithArguments(hDevInfo, devInfoData, propCode, h.nullSeg, propBuf, 1022, h.nullSeg) as Int) == 0) {
            return null
        }
        return readUtf16Z(h, propBuf, 510).trim().ifEmpty { null }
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
            val addrLayoutClass = Class.forName("java.lang.foreign.AddressLayout")
            val segClass = Class.forName("java.lang.foreign.MemorySegment")

            val nativeLinker = linkerClass.getMethod("nativeLinker").invoke(null)
            val globalArena = arenaClass.getMethod("ofAuto").invoke(null)
            val libraryLookupMethod = lookupClass.getMethod("libraryLookup", String::class.java, arenaClass)
            val findMethod = lookupClass.getMethod("find", String::class.java)

            val kernel32 = libraryLookupMethod.invoke(null, "kernel32", globalArena)
            val setupApi = try { libraryLookupMethod.invoke(null, "setupapi", globalArena) } catch (_: InvocationTargetException) { null }
            val advapi32 = try { libraryLookupMethod.invoke(null, "advapi32", globalArena) } catch (_: InvocationTargetException) { null }

            val captureOpt = optionClass.getMethod("captureCallState", Array<String>::class.java).invoke(null, arrayOf("GetLastError"))
            val captureLayout = optionClass.getMethod("captureStateLayout").invoke(null)
            val captureSize = memLayoutClass.getMethod("byteSize").invoke(captureLayout) as Long
            val pathElemArray = ReflectArray.newInstance(pathElemClass, 1)
            ReflectArray.set(pathElemArray, 0, pathElemClass.getMethod("groupElement", String::class.java).invoke(null, "GetLastError"))
            val getLastErrorOff = memLayoutClass.getMethod("byteOffset", pathElemArray.javaClass).invoke(captureLayout, pathElemArray) as Long

            val javaByte = valueLayoutClass.getField("JAVA_BYTE").get(null)
            val javaInt = valueLayoutClass.getField("JAVA_INT").get(null)
            val addressLayout = valueLayoutClass.getField("ADDRESS").get(null)

            val layoutArrayType = ReflectArray.newInstance(memLayoutClass, 0).javaClass
            val optionArrayType = ReflectArray.newInstance(optionClass, 0).javaClass
            val fdOfMethod = fdClass.getMethod("of", memLayoutClass, layoutArrayType)
            val downcallMethod = linkerClass.getMethod("downcallHandle", segClass, fdClass, optionArrayType)
            val noOptions = ReflectArray.newInstance(optionClass, 0)
            val captureOptions = ReflectArray.newInstance(optionClass, 1).also { ReflectArray.set(it, 0, captureOpt) }

            fun downcall(lookup: Any?, name: String, ret: Any, capture: Boolean, vararg args: Any): MethodHandle? {
                if (lookup == null) return null
                @Suppress("UNCHECKED_CAST")
                val opt = findMethod.invoke(lookup, name) as Optional<Any>
                if (!opt.isPresent) return null
                val argArray = ReflectArray.newInstance(memLayoutClass, args.size)
                for (i in args.indices) ReflectArray.set(argArray, i, args[i])
                val desc = fdOfMethod.invoke(null, ret, argArray)
                return downcallMethod.invoke(nativeLinker, opt.get(), desc, if (capture) captureOptions else noOptions) as MethodHandle
            }

            Handles(
                nullSeg = segClass.getField("NULL").get(null),
                arenaOfConfinedMethod = arenaClass.getMethod("ofConfined"),
                arenaAllocateBytesMethod = arenaClass.getMethod("allocate", memLayoutClass, Long::class.javaPrimitiveType),
                arenaAllocateIntMethod = arenaClass.getMethod("allocate", memLayoutClass),
                arenaAllocateAddrMethod = arenaClass.getMethod("allocate", memLayoutClass),
                arenaCloseMethod = arenaClass.getMethod("close"),
                segAddressMethod = segClass.getMethod("address"),
                segFillMethod = segClass.getMethod("fill", Byte::class.javaPrimitiveType),
                segGetByteMethod = segClass.getMethod("get", ofByteClass, Long::class.javaPrimitiveType),
                segSetByteMethod = segClass.getMethod("set", ofByteClass, Long::class.javaPrimitiveType, Byte::class.javaPrimitiveType),
                segGetIntMethod = segClass.getMethod("get", ofIntClass, Long::class.javaPrimitiveType),
                segSetIntMethod = segClass.getMethod("set", ofIntClass, Long::class.javaPrimitiveType, Int::class.javaPrimitiveType),
                segGetAddrMethod = segClass.getMethod("get", addrLayoutClass, Long::class.javaPrimitiveType),
                segCopyToNativeMethod = segClass.getMethod("copy", Any::class.java, Int::class.javaPrimitiveType, segClass, valueLayoutClass, Long::class.javaPrimitiveType, Int::class.javaPrimitiveType),
                segCopyFromNativeMethod = segClass.getMethod("copy", segClass, valueLayoutClass, Long::class.javaPrimitiveType, Any::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType),
                captureLayoutSize = captureSize,
                getLastErrorOffset = getLastErrorOff,
                javaByteLayout = javaByte,
                javaIntLayout = javaInt,
                addressLayout = addressLayout,
                createFileWFn = downcall(kernel32, "CreateFileW", addressLayout, true, addressLayout, javaInt, javaInt, addressLayout, javaInt, javaInt, addressLayout) ?: return null,
                closeHandleFn = downcall(kernel32, "CloseHandle", javaInt, false, addressLayout) ?: return null,
                readFileFn = downcall(kernel32, "ReadFile", javaInt, true, addressLayout, addressLayout, javaInt, addressLayout, addressLayout) ?: return null,
                writeFileFn = downcall(kernel32, "WriteFile", javaInt, true, addressLayout, addressLayout, javaInt, addressLayout, addressLayout) ?: return null,
                getCommStateFn = downcall(kernel32, "GetCommState", javaInt, true, addressLayout, addressLayout) ?: return null,
                setCommStateFn = downcall(kernel32, "SetCommState", javaInt, true, addressLayout, addressLayout) ?: return null,
                setCommTimeoutsFn = downcall(kernel32, "SetCommTimeouts", javaInt, true, addressLayout, addressLayout) ?: return null,
                escapeCommFunctionFn = downcall(kernel32, "EscapeCommFunction", javaInt, true, addressLayout, javaInt) ?: return null,
                setupDiGetClassDevsWFn = downcall(setupApi, "SetupDiGetClassDevsW", addressLayout, false, addressLayout, addressLayout, addressLayout, javaInt),
                setupDiEnumDeviceInfoFn = downcall(setupApi, "SetupDiEnumDeviceInfo", javaInt, false, addressLayout, javaInt, addressLayout),
                setupDiOpenDevRegKeyFn = downcall(setupApi, "SetupDiOpenDevRegKey", addressLayout, false, addressLayout, addressLayout, javaInt, javaInt, javaInt, javaInt),
                setupDiGetDeviceInstanceIdWFn = downcall(setupApi, "SetupDiGetDeviceInstanceIdW", javaInt, false, addressLayout, addressLayout, addressLayout, javaInt, addressLayout),
                setupDiGetDeviceRegistryPropertyWFn = downcall(setupApi, "SetupDiGetDeviceRegistryPropertyW", javaInt, false, addressLayout, addressLayout, javaInt, addressLayout, addressLayout, javaInt, addressLayout),
                setupDiDestroyDeviceInfoListFn = downcall(setupApi, "SetupDiDestroyDeviceInfoList", javaInt, false, addressLayout),
                regQueryValueExWFn = downcall(advapi32, "RegQueryValueExW", javaInt, false, addressLayout, addressLayout, addressLayout, addressLayout, addressLayout, addressLayout),
                regCloseKeyFn = downcall(advapi32, "RegCloseKey", javaInt, false, addressLayout)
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
        val COM_NAME_REGEX = Regex("^COM\\d+$", RegexOption.IGNORE_CASE)
        val VID_PID_REGEX = Regex("VID_([0-9A-Fa-f]{4})&PID_([0-9A-Fa-f]{4})")

        val GUID_DEVINTERFACE_COMPORT_BYTES = byteArrayOf(
            0xE0.toByte(), 0xD1.toByte(), 0xE0.toByte(), 0x86.toByte(),
            0x89.toByte(), 0x80.toByte(),
            0xD0.toByte(), 0x11,
            0x9C.toByte(), 0xE4.toByte(),
            0x08, 0x00, 0x3E, 0x30, 0x1F, 0x73
        )

        fun normalizeComPath(raw: String): String {
            val t = raw.trim()
            return if (COM_NAME_REGEX.matches(t)) "\\\\.\\${t.uppercase()}" else t
        }

        fun parseVidPid(instanceId: String): Pair<Int, Int>? {
            val m = VID_PID_REGEX.find(instanceId) ?: return null
            val vid = m.groupValues[1].toIntOrNull(16) ?: return null
            val pid = m.groupValues[2].toIntOrNull(16) ?: return null
            return vid to pid
        }

        fun isInvalidHandle(h: Handles, seg: Any?): Boolean {
            if (seg == null || seg === h.nullSeg) return true
            val addr = h.segAddressMethod.invoke(seg) as Long
            return addr == 0L || addr == -1L
        }

        fun allocBytes(h: Handles, arena: Any, count: Int): Any =
            h.arenaAllocateBytesMethod.invoke(arena, h.javaByteLayout, count.toLong())

        fun copyBytesToSeg(h: Handles, bytes: ByteArray, seg: Any) {
            if (bytes.isEmpty()) return
            h.segCopyToNativeMethod.invoke(null, bytes, 0, seg, h.javaByteLayout, 0L, bytes.size)
        }

        fun allocUtf16(h: Handles, arena: Any, text: String): Any {
            val bytes = (text + "\u0000").toByteArray(StandardCharsets.UTF_16LE)
            val seg = allocBytes(h, arena, bytes.size)
            copyBytesToSeg(h, bytes, seg)
            return seg
        }

        fun readUtf16Z(h: Handles, seg: Any, maxChars: Int): String {
            val raw = ByteArray(maxChars * 2)
            h.segCopyFromNativeMethod.invoke(null, seg, h.javaByteLayout, 0L, raw, 0, raw.size)
            var endBytes = raw.size
            for (i in 0 until raw.size step 2) {
                if (raw[i] == 0.toByte() && raw[i + 1] == 0.toByte()) {
                    endBytes = i
                    break
                }
            }
            return String(raw, 0, endBytes, StandardCharsets.UTF_16LE)
        }
    }
}
