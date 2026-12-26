package com.nexustools.knode.wifi

import com.nexustools.knode.wifi.internal.WifiChannelFrequencyHelper
import java.lang.invoke.MethodHandle
import java.lang.reflect.Array as ReflectArray
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.Optional

/**
 * JDK 22+ `java.lang.foreign` FFM bridge to Linux `libdbus-1.so.3` querying
 * `org.freedesktop.NetworkManager` for Wi-Fi access points.
 */
internal class JvmLinuxWifiDBusFfmBridge {
    private class Handles(
        val nullSeg: Any,
        val arenaOfConfinedMethod: Method,
        val arenaAllocateBytesMethod: Method,
        val arenaAllocateAddrMethod: Method,
        val arenaAllocateUtf8Method: Method,
        val arenaCloseMethod: Method,
        val segAddressMethod: Method,
        val segReinterpretMethod: Method,
        val segGetByteMethod: Method,
        val segGetShortMethod: Method,
        val segGetIntMethod: Method,
        val segGetAddrMethod: Method,
        val segSetAddrMethod: Method,
        val segFillMethod: Method,
        val javaByteLayout: Any,
        val javaShortLayout: Any,
        val javaIntLayout: Any,
        val addressLayout: Any,
        val errorInitFn: MethodHandle,
        val errorFreeFn: MethodHandle,
        val errorIsSetFn: MethodHandle,
        val busGetFn: MethodHandle,
        val connSetExitOnDisconnectFn: MethodHandle?,
        val connSendWithReplyAndBlockFn: MethodHandle,
        val msgNewMethodCallFn: MethodHandle,
        val msgUnrefFn: MethodHandle,
        val iterInitFn: MethodHandle,
        val iterInitAppendFn: MethodHandle,
        val iterGetArgTypeFn: MethodHandle,
        val iterNextFn: MethodHandle,
        val iterRecurseFn: MethodHandle,
        val iterGetBasicFn: MethodHandle,
        val iterAppendBasicFn: MethodHandle,
        val iterOpenContainerFn: MethodHandle,
        val iterCloseContainerFn: MethodHandle
    )

    private val handles: Handles? by lazy { initOrNull() }

    val isAvailable: Boolean
        get() = handles != null

    fun scanAccessPoints(): List<WifiAccessPointInfo> {
        val h = handles ?: throw WifiUnsupportedException("libdbus-1.so.3 FFM bridge is unavailable.")
        val arena = h.arenaOfConfinedMethod.invoke(null)
        try {
            val err = h.arenaAllocateBytesMethod.invoke(arena, h.javaByteLayout, 64L)
            h.segFillMethod.invoke(err, 0.toByte())
            h.errorInitFn.invokeWithArguments(err)
            val conn = h.busGetFn.invokeWithArguments(1, err)
            val isErr = (h.errorIsSetFn.invokeWithArguments(err) as Int) != 0
            val errMsg = if (isErr) readCString(h, h.segGetAddrMethod.invoke(err, h.addressLayout, 8L)) else null
            h.errorFreeFn.invokeWithArguments(err)
            if (isNullSeg(h, conn)) {
                throw WifiException(WifiException.NETWORK_ERROR, "Failed to connect to Linux system D-Bus: ${errMsg ?: "unknown"}.")
            }
            h.connSetExitOnDisconnectFn?.invokeWithArguments(conn, 0)

            val devReply = callMethod(h, arena, conn, NM_SERVICE, NM_PATH, NM_SERVICE, "GetDevices", null)
            val devicePaths = readPathList(h, arena, devReply)
            val out = ArrayList<WifiAccessPointInfo>()
            val seenBssids = HashSet<String>()

            for (devPath in devicePaths) {
                val devType = getProperty(h, arena, conn, NM_SERVICE, devPath, NM_DEVICE_IFACE, "DeviceType") as? Number ?: continue
                if (devType.toInt() != 2) continue
                try {
                    val scanReply = callMethod(h, arena, conn, NM_SERVICE, devPath, NM_WIRELESS_IFACE, "RequestScan") { appendIter ->
                        val arrIter = h.arenaAllocateBytesMethod.invoke(arena, h.javaByteLayout, 128L)
                        val sig = h.arenaAllocateUtf8Method.invoke(arena, "{sv}")
                        h.iterOpenContainerFn.invokeWithArguments(appendIter, 'a'.code, sig, arrIter)
                        h.iterCloseContainerFn.invokeWithArguments(appendIter, arrIter)
                    }
                    h.msgUnrefFn.invokeWithArguments(scanReply)
                } catch (e: WifiException) {
                    if (e.errorName == WifiException.SECURITY_ERROR) throw e
                }

                val apsReply = callMethod(h, arena, conn, NM_SERVICE, devPath, NM_WIRELESS_IFACE, "GetAllAccessPoints", null)
                val apPaths = readPathList(h, arena, apsReply)
                for (apPath in apPaths) {
                    val props = getAllProperties(h, arena, conn, NM_SERVICE, apPath, NM_AP_IFACE)
                    val ssid = (props["Ssid"] as? ByteArray)?.decodeToString().orEmpty()
                    val bssid = (props["HwAddress"] as? String).orEmpty().uppercase()
                    if (bssid.isBlank() || !seenBssids.add(bssid)) continue
                    val strength = (props["Strength"] as? Number)?.toInt() ?: 0
                    val rssiDbm = (strength / 2) - 100
                    val freqMhz = (props["Frequency"] as? Number)?.toInt() ?: 0
                    val channel = WifiChannelFrequencyHelper.frequencyMhzToChannel(freqMhz)
                    val flags = ((props["Flags"] as? Number)?.toLong() ?: 0L).toUInt()
                    val wpaFlags = ((props["WpaFlags"] as? Number)?.toLong() ?: 0L).toUInt()
                    val rsnFlags = ((props["RsnFlags"] as? Number)?.toLong() ?: 0L).toUInt()
                    out.add(
                        WifiAccessPointInfo(
                            ssid = ssid,
                            bssid = bssid,
                            rssiDbm = rssiDbm,
                            channel = channel,
                            frequencyMhz = freqMhz,
                            security = WifiChannelFrequencyHelper.parseNetworkManagerSecurity(flags, wpaFlags, rsnFlags)
                        )
                    )
                }
            }
            return out
        } finally {
            h.arenaCloseMethod.invoke(arena)
        }
    }

    private fun getProperty(
        h: Handles,
        arena: Any,
        conn: Any,
        service: String,
        path: String,
        iface: String,
        prop: String
    ): Any? {
        val reply = callMethod(h, arena, conn, service, path, IFACE_DBUS_PROPERTIES, "Get") { appendIter ->
            appendString(h, arena, appendIter, iface)
            appendString(h, arena, appendIter, prop)
        }
        try {
            val iter = h.arenaAllocateBytesMethod.invoke(arena, h.javaByteLayout, 128L)
            if ((h.iterInitFn.invokeWithArguments(reply, iter) as Int) == 0) return null
            if ((h.iterGetArgTypeFn.invokeWithArguments(iter) as Int) != 'v'.code) return null
            val vIter = h.arenaAllocateBytesMethod.invoke(arena, h.javaByteLayout, 128L)
            h.iterRecurseFn.invokeWithArguments(iter, vIter)
            return readAnyValue(h, arena, vIter)
        } finally {
            h.msgUnrefFn.invokeWithArguments(reply)
        }
    }

    private fun getAllProperties(
        h: Handles,
        arena: Any,
        conn: Any,
        service: String,
        path: String,
        iface: String
    ): Map<String, Any?> {
        val reply = callMethod(h, arena, conn, service, path, IFACE_DBUS_PROPERTIES, "GetAll") { appendIter ->
            appendString(h, arena, appendIter, iface)
        }
        try {
            val iter = h.arenaAllocateBytesMethod.invoke(arena, h.javaByteLayout, 128L)
            if ((h.iterInitFn.invokeWithArguments(reply, iter) as Int) == 0) return emptyMap()
            return readStringVariantDict(h, arena, iter)
        } finally {
            h.msgUnrefFn.invokeWithArguments(reply)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun readPathList(h: Handles, arena: Any, reply: Any): List<String> {
        try {
            val iter = h.arenaAllocateBytesMethod.invoke(arena, h.javaByteLayout, 128L)
            if ((h.iterInitFn.invokeWithArguments(reply, iter) as Int) == 0) return emptyList()
            return (readAnyValue(h, arena, iter) as? List<String>).orEmpty()
        } finally {
            h.msgUnrefFn.invokeWithArguments(reply)
        }
    }

    private fun callMethod(
        h: Handles,
        arena: Any,
        conn: Any,
        service: String,
        path: String,
        iface: String,
        method: String,
        appendArgs: ((Any) -> Unit)?
    ): Any {
        val sSeg = h.arenaAllocateUtf8Method.invoke(arena, service)
        val pSeg = h.arenaAllocateUtf8Method.invoke(arena, path)
        val iSeg = h.arenaAllocateUtf8Method.invoke(arena, iface)
        val mSeg = h.arenaAllocateUtf8Method.invoke(arena, method)
        val msg = h.msgNewMethodCallFn.invokeWithArguments(sSeg, pSeg, iSeg, mSeg)
        if (isNullSeg(h, msg)) {
            throw WifiException(WifiException.NETWORK_ERROR, "Out of memory creating D-Bus call $iface.$method.")
        }
        try {
            if (appendArgs != null) {
                val appendIter = h.arenaAllocateBytesMethod.invoke(arena, h.javaByteLayout, 128L)
                h.iterInitAppendFn.invokeWithArguments(msg, appendIter)
                appendArgs(appendIter)
            }
            val err = h.arenaAllocateBytesMethod.invoke(arena, h.javaByteLayout, 64L)
            h.segFillMethod.invoke(err, 0.toByte())
            h.errorInitFn.invokeWithArguments(err)
            val reply = h.connSendWithReplyAndBlockFn.invokeWithArguments(conn, msg, 5_000, err)
            val isErr = (h.errorIsSetFn.invokeWithArguments(err) as Int) != 0
            val errName = if (isErr) readCString(h, h.segGetAddrMethod.invoke(err, h.addressLayout, 0L)) else null
            val errMsg = if (isErr) readCString(h, h.segGetAddrMethod.invoke(err, h.addressLayout, 8L)) else null
            h.errorFreeFn.invokeWithArguments(err)
            if (isNullSeg(h, reply) || errMsg != null) {
                val code = if (errName != null && ("AccessDenied" in errName || "NotAuthorized" in errName)) {
                    WifiException.SECURITY_ERROR
                } else {
                    WifiException.NETWORK_ERROR
                }
                throw WifiException(code, errMsg ?: "D-Bus call $iface.$method failed.")
            }
            return reply
        } finally {
            h.msgUnrefFn.invokeWithArguments(msg)
        }
    }

    private fun appendString(h: Handles, arena: Any, iter: Any, value: String) {
        val strSeg = h.arenaAllocateUtf8Method.invoke(arena, value)
        val ptrBox = h.arenaAllocateAddrMethod.invoke(arena, h.addressLayout)
        h.segSetAddrMethod.invoke(ptrBox, h.addressLayout, 0L, strSeg)
        h.iterAppendBasicFn.invokeWithArguments(iter, 's'.code, ptrBox)
    }

    private fun readStringVariantDict(h: Handles, arena: Any, iter: Any): Map<String, Any?> {
        if ((h.iterGetArgTypeFn.invokeWithArguments(iter) as Int) != 'a'.code) return emptyMap()
        val dictIter = h.arenaAllocateBytesMethod.invoke(arena, h.javaByteLayout, 128L)
        val entryIter = h.arenaAllocateBytesMethod.invoke(arena, h.javaByteLayout, 128L)
        val varIter = h.arenaAllocateBytesMethod.invoke(arena, h.javaByteLayout, 128L)
        h.iterRecurseFn.invokeWithArguments(iter, dictIter)
        val out = LinkedHashMap<String, Any?>()
        while ((h.iterGetArgTypeFn.invokeWithArguments(dictIter) as Int) == 'e'.code) {
            h.iterRecurseFn.invokeWithArguments(dictIter, entryIter)
            val key = readBasicString(h, arena, entryIter) ?: ""
            if ((h.iterNextFn.invokeWithArguments(entryIter) as Int) != 0 &&
                (h.iterGetArgTypeFn.invokeWithArguments(entryIter) as Int) == 'v'.code
            ) {
                h.iterRecurseFn.invokeWithArguments(entryIter, varIter)
                out[key] = readAnyValue(h, arena, varIter)
            }
            h.iterNextFn.invokeWithArguments(dictIter)
        }
        return out
    }

    private fun readAnyValue(h: Handles, arena: Any, iter: Any): Any? {
        return when (h.iterGetArgTypeFn.invokeWithArguments(iter) as Int) {
            's'.code, 'o'.code -> readBasicString(h, arena, iter)
            'y'.code -> {
                val box = h.arenaAllocateBytesMethod.invoke(arena, h.javaByteLayout, 4L)
                h.iterGetBasicFn.invokeWithArguments(iter, box)
                (h.segGetByteMethod.invoke(box, h.javaByteLayout, 0L) as Byte).toInt() and 0xFF
            }
            'u'.code, 'i'.code, 'b'.code -> {
                val box = h.arenaAllocateBytesMethod.invoke(arena, h.javaByteLayout, 4L)
                h.iterGetBasicFn.invokeWithArguments(iter, box)
                h.segGetIntMethod.invoke(box, h.javaIntLayout, 0L) as Int
            }
            'n'.code, 'q'.code -> {
                val box = h.arenaAllocateBytesMethod.invoke(arena, h.javaByteLayout, 4L)
                h.iterGetBasicFn.invokeWithArguments(iter, box)
                (h.segGetShortMethod.invoke(box, h.javaShortLayout, 0L) as Short).toInt()
            }
            'a'.code -> {
                val sub = h.arenaAllocateBytesMethod.invoke(arena, h.javaByteLayout, 128L)
                h.iterRecurseFn.invokeWithArguments(iter, sub)
                when (h.iterGetArgTypeFn.invokeWithArguments(sub) as Int) {
                    'y'.code -> {
                        val bytes = ArrayList<Byte>()
                        val box = h.arenaAllocateBytesMethod.invoke(arena, h.javaByteLayout, 4L)
                        while ((h.iterGetArgTypeFn.invokeWithArguments(sub) as Int) == 'y'.code) {
                            h.iterGetBasicFn.invokeWithArguments(sub, box)
                            bytes.add(h.segGetByteMethod.invoke(box, h.javaByteLayout, 0L) as Byte)
                            h.iterNextFn.invokeWithArguments(sub)
                        }
                        bytes.toByteArray()
                    }
                    's'.code, 'o'.code -> {
                        val list = ArrayList<String>()
                        while ((h.iterGetArgTypeFn.invokeWithArguments(sub) as Int).let { it == 's'.code || it == 'o'.code }) {
                            readBasicString(h, arena, sub)?.let { list.add(it) }
                            h.iterNextFn.invokeWithArguments(sub)
                        }
                        list
                    }
                    'e'.code -> readStringVariantDict(h, arena, iter)
                    else -> null
                }
            }
            else -> null
        }
    }

    private fun readBasicString(h: Handles, arena: Any, iter: Any): String? {
        val t = h.iterGetArgTypeFn.invokeWithArguments(iter) as Int
        if (t != 's'.code && t != 'o'.code) return null
        val ptrBox = h.arenaAllocateAddrMethod.invoke(arena, h.addressLayout)
        h.iterGetBasicFn.invokeWithArguments(iter, ptrBox)
        return readCString(h, h.segGetAddrMethod.invoke(ptrBox, h.addressLayout, 0L))
    }

    private fun readCString(h: Handles, seg: Any?): String? {
        if (isNullSeg(h, seg)) return null
        val bounded = h.segReinterpretMethod.invoke(seg, 1024L)
        val bytes = ArrayList<Byte>()
        for (i in 0L until 1023L) {
            val b = h.segGetByteMethod.invoke(bounded, h.javaByteLayout, i) as Byte
            if (b == 0.toByte()) break
            bytes.add(b)
        }
        return bytes.toByteArray().decodeToString()
    }

    private fun isNullSeg(h: Handles, seg: Any?): Boolean =
        seg == null || seg === h.nullSeg || (h.segAddressMethod.invoke(seg) as Long) == 0L

    private fun initOrNull(): Handles? {
        return try {
            val linkerClass = Class.forName("java.lang.foreign.Linker")
            val optionClass = Class.forName("java.lang.foreign.Linker\$Option")
            val arenaClass = Class.forName("java.lang.foreign.Arena")
            val lookupClass = Class.forName("java.lang.foreign.SymbolLookup")
            val fdClass = Class.forName("java.lang.foreign.FunctionDescriptor")
            val memLayoutClass = Class.forName("java.lang.foreign.MemoryLayout")
            val valueLayoutClass = Class.forName("java.lang.foreign.ValueLayout")
            val ofByteClass = Class.forName("java.lang.foreign.ValueLayout\$OfByte")
            val ofShortClass = Class.forName("java.lang.foreign.ValueLayout\$OfShort")
            val ofIntClass = Class.forName("java.lang.foreign.ValueLayout\$OfInt")
            val addrLayoutClass = Class.forName("java.lang.foreign.AddressLayout")
            val segClass = Class.forName("java.lang.foreign.MemorySegment")

            val nativeLinker = linkerClass.getMethod("nativeLinker").invoke(null)
            val globalArena = arenaClass.getMethod("ofAuto").invoke(null)
            val libraryLookupMethod = lookupClass.getMethod("libraryLookup", String::class.java, arenaClass)
            val findMethod = lookupClass.getMethod("find", String::class.java)
            val dbusLookup = listOf("libdbus-1.so.3", "libdbus-1.so").firstNotNullOfOrNull { name ->
                try {
                    libraryLookupMethod.invoke(null, name, globalArena)
                } catch (_: InvocationTargetException) {
                    null
                }
            } ?: return null

            val javaByte = valueLayoutClass.getField("JAVA_BYTE").get(null)
            val javaShort = valueLayoutClass.getField("JAVA_SHORT").get(null)
            val javaInt = valueLayoutClass.getField("JAVA_INT").get(null)
            val addressLayout = valueLayoutClass.getField("ADDRESS").get(null)

            val layoutArrayType = ReflectArray.newInstance(memLayoutClass, 0).javaClass
            val optionArrayType = ReflectArray.newInstance(optionClass, 0).javaClass
            val fdOfMethod = fdClass.getMethod("of", memLayoutClass, layoutArrayType)
            val fdOfVoidMethod = fdClass.getMethod("ofVoid", layoutArrayType)
            val downcallMethod = linkerClass.getMethod("downcallHandle", segClass, fdClass, optionArrayType)
            val noOptions = ReflectArray.newInstance(optionClass, 0)

            fun downcall(name: String, ret: Any?, vararg args: Any): MethodHandle? {
                @Suppress("UNCHECKED_CAST")
                val opt = findMethod.invoke(dbusLookup, name) as Optional<Any>
                if (!opt.isPresent) return null
                val argArray = ReflectArray.newInstance(memLayoutClass, args.size)
                for (i in args.indices) ReflectArray.set(argArray, i, args[i])
                val desc = if (ret == null) fdOfVoidMethod.invoke(null, argArray) else fdOfMethod.invoke(null, ret, argArray)
                return downcallMethod.invoke(nativeLinker, opt.get(), desc, noOptions) as MethodHandle
            }

            Handles(
                nullSeg = segClass.getField("NULL").get(null),
                arenaOfConfinedMethod = arenaClass.getMethod("ofConfined"),
                arenaAllocateBytesMethod = arenaClass.getMethod("allocate", memLayoutClass, Long::class.javaPrimitiveType),
                arenaAllocateAddrMethod = arenaClass.getMethod("allocate", memLayoutClass),
                arenaAllocateUtf8Method = arenaClass.getMethod("allocateFrom", String::class.java),
                arenaCloseMethod = arenaClass.getMethod("close"),
                segAddressMethod = segClass.getMethod("address"),
                segReinterpretMethod = segClass.getMethod("reinterpret", Long::class.javaPrimitiveType),
                segGetByteMethod = segClass.getMethod("get", ofByteClass, Long::class.javaPrimitiveType),
                segGetShortMethod = segClass.getMethod("get", ofShortClass, Long::class.javaPrimitiveType),
                segGetIntMethod = segClass.getMethod("get", ofIntClass, Long::class.javaPrimitiveType),
                segGetAddrMethod = segClass.getMethod("get", addrLayoutClass, Long::class.javaPrimitiveType),
                segSetAddrMethod = segClass.getMethod("set", addrLayoutClass, Long::class.javaPrimitiveType, segClass),
                segFillMethod = segClass.getMethod("fill", Byte::class.javaPrimitiveType),
                javaByteLayout = javaByte,
                javaShortLayout = javaShort,
                javaIntLayout = javaInt,
                addressLayout = addressLayout,
                errorInitFn = downcall("dbus_error_init", null, addressLayout) ?: return null,
                errorFreeFn = downcall("dbus_error_free", null, addressLayout) ?: return null,
                errorIsSetFn = downcall("dbus_error_is_set", javaInt, addressLayout) ?: return null,
                busGetFn = downcall("dbus_bus_get", addressLayout, javaInt, addressLayout) ?: return null,
                connSetExitOnDisconnectFn = downcall("dbus_connection_set_exit_on_disconnect", null, addressLayout, javaInt),
                connSendWithReplyAndBlockFn = downcall("dbus_connection_send_with_reply_and_block", addressLayout, addressLayout, addressLayout, javaInt, addressLayout) ?: return null,
                msgNewMethodCallFn = downcall("dbus_message_new_method_call", addressLayout, addressLayout, addressLayout, addressLayout, addressLayout) ?: return null,
                msgUnrefFn = downcall("dbus_message_unref", null, addressLayout) ?: return null,
                iterInitFn = downcall("dbus_message_iter_init", javaInt, addressLayout, addressLayout) ?: return null,
                iterInitAppendFn = downcall("dbus_message_iter_init_append", null, addressLayout, addressLayout) ?: return null,
                iterGetArgTypeFn = downcall("dbus_message_iter_get_arg_type", javaInt, addressLayout) ?: return null,
                iterNextFn = downcall("dbus_message_iter_next", javaInt, addressLayout) ?: return null,
                iterRecurseFn = downcall("dbus_message_iter_recurse", null, addressLayout, addressLayout) ?: return null,
                iterGetBasicFn = downcall("dbus_message_iter_get_basic", null, addressLayout, addressLayout) ?: return null,
                iterAppendBasicFn = downcall("dbus_message_iter_append_basic", javaInt, addressLayout, javaInt, addressLayout) ?: return null,
                iterOpenContainerFn = downcall("dbus_message_iter_open_container", javaInt, addressLayout, javaInt, addressLayout, addressLayout) ?: return null,
                iterCloseContainerFn = downcall("dbus_message_iter_close_container", javaInt, addressLayout, addressLayout) ?: return null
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
        const val IFACE_DBUS_PROPERTIES = "org.freedesktop.DBus.Properties"
        const val NM_SERVICE = "org.freedesktop.NetworkManager"
        const val NM_PATH = "/org/freedesktop/NetworkManager"
        const val NM_DEVICE_IFACE = "org.freedesktop.NetworkManager.Device"
        const val NM_WIRELESS_IFACE = "org.freedesktop.NetworkManager.Device.Wireless"
        const val NM_AP_IFACE = "org.freedesktop.NetworkManager.AccessPoint"
    }
}
