@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.wifi

import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.wifi.internal.WifiChannelFrequencyHelper
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.ShortVar
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.cstr
import kotlinx.cinterop.get
import kotlinx.cinterop.interpretCPointer
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toCPointer
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import platform.posix.RTLD_LAZY
import platform.posix.RTLD_LOCAL
import platform.posix.dlclose
import platform.posix.dlopen
import platform.posix.dlsym
import platform.posix.memset

/**
 * Dynamic `dlopen("libdbus-1.so.3")` client querying Linux `org.freedesktop.NetworkManager`
 * (and `fi.w1.wpa_supplicant1` fallback) over the system D-Bus for Wi-Fi access points.
 */
internal class LinuxWifiDBusClient {
    private val lock = KNodePlatformLock()
    private var loaded: Boolean = false
    private var libHandle: COpaquePointer? = null

    private var errorInitFn: CPointer<CFunction<(COpaquePointer) -> Unit>>? = null
    private var errorFreeFn: CPointer<CFunction<(COpaquePointer) -> Unit>>? = null
    private var errorIsSetFn: CPointer<CFunction<(COpaquePointer) -> Int>>? = null
    private var busGetFn: CPointer<CFunction<(Int, COpaquePointer) -> COpaquePointer?>>? = null
    private var connUnrefFn: CPointer<CFunction<(COpaquePointer) -> Unit>>? = null
    private var connSetExitOnDisconnectFn: CPointer<CFunction<(COpaquePointer, Int) -> Unit>>? = null
    private var connSendWithReplyAndBlockFn: CPointer<CFunction<(COpaquePointer, COpaquePointer, Int, COpaquePointer) -> COpaquePointer?>>? = null
    private var msgNewMethodCallFn: CPointer<CFunction<(CPointer<ByteVar>, CPointer<ByteVar>, CPointer<ByteVar>, CPointer<ByteVar>) -> COpaquePointer?>>? = null
    private var msgUnrefFn: CPointer<CFunction<(COpaquePointer) -> Unit>>? = null
    private var iterInitFn: CPointer<CFunction<(COpaquePointer, COpaquePointer) -> Int>>? = null
    private var iterInitAppendFn: CPointer<CFunction<(COpaquePointer, COpaquePointer) -> Unit>>? = null
    private var iterGetArgTypeFn: CPointer<CFunction<(COpaquePointer) -> Int>>? = null
    private var iterNextFn: CPointer<CFunction<(COpaquePointer) -> Int>>? = null
    private var iterRecurseFn: CPointer<CFunction<(COpaquePointer, COpaquePointer) -> Unit>>? = null
    private var iterGetBasicFn: CPointer<CFunction<(COpaquePointer, COpaquePointer) -> Unit>>? = null
    private var iterAppendBasicFn: CPointer<CFunction<(COpaquePointer, Int, COpaquePointer) -> Int>>? = null
    private var iterOpenContainerFn: CPointer<CFunction<(COpaquePointer, Int, CPointer<ByteVar>?, COpaquePointer) -> Int>>? = null
    private var iterCloseContainerFn: CPointer<CFunction<(COpaquePointer, COpaquePointer) -> Int>>? = null

    private var sysConn: COpaquePointer? = null

    fun isAvailable(): Boolean {
        ensureLoaded()
        return lock.withLock {
            libHandle != null && busGetFn != null && connSendWithReplyAndBlockFn != null && msgNewMethodCallFn != null
        }
    }

    private fun ensureLoaded() = lock.withLock {
        if (loaded) return@withLock
        loaded = true
        val handle = dlopen("libdbus-1.so.3", RTLD_LAZY or RTLD_LOCAL)
            ?: dlopen("libdbus-1.so", RTLD_LAZY or RTLD_LOCAL)
            ?: return@withLock
        libHandle = handle

        fun <T : kotlinx.cinterop.CPointed> sym(name: String): CPointer<T>? =
            dlsym(handle, name)?.let { interpretCPointer(it.rawValue) }

        errorInitFn = sym("dbus_error_init")
        errorFreeFn = sym("dbus_error_free")
        errorIsSetFn = sym("dbus_error_is_set")
        busGetFn = sym("dbus_bus_get")
        connUnrefFn = sym("dbus_connection_unref")
        connSetExitOnDisconnectFn = sym("dbus_connection_set_exit_on_disconnect")
        connSendWithReplyAndBlockFn = sym("dbus_connection_send_with_reply_and_block")
        msgNewMethodCallFn = sym("dbus_message_new_method_call")
        msgUnrefFn = sym("dbus_message_unref")
        iterInitFn = sym("dbus_message_iter_init")
        iterInitAppendFn = sym("dbus_message_iter_init_append")
        iterGetArgTypeFn = sym("dbus_message_iter_get_arg_type")
        iterNextFn = sym("dbus_message_iter_next")
        iterRecurseFn = sym("dbus_message_iter_recurse")
        iterGetBasicFn = sym("dbus_message_iter_get_basic")
        iterAppendBasicFn = sym("dbus_message_iter_append_basic")
        iterOpenContainerFn = sym("dbus_message_iter_open_container")
        iterCloseContainerFn = sym("dbus_message_iter_close_container")
    }

    private fun requireConnection(): COpaquePointer {
        if (!isAvailable()) {
            throw WifiUnsupportedException("libdbus-1.so.3 is unavailable on Linux.")
        }
        lock.withLock { sysConn }?.let { return it }
        val busGet = lock.withLock { busGetFn }!!
        val errInit = lock.withLock { errorInitFn }!!
        val errFree = lock.withLock { errorFreeFn }!!
        val errIsSet = lock.withLock { errorIsSetFn }!!

        val conn = memScoped {
            val err = allocArray<ByteVar>(SIZE_DBUS_ERROR)
            memset(err, 0, SIZE_DBUS_ERROR.toULong())
            errInit(err)
            val c = busGet(DBUS_BUS_SYSTEM, err)
            val msg = if (errIsSet(err) != 0) readDBusErrorMessage(err) else null
            errFree(err)
            if (c == null) {
                throw WifiException(WifiException.NETWORK_ERROR, "Failed to connect to system D-Bus: ${msg ?: "unknown"}.")
            }
            lock.withLock { connSetExitOnDisconnectFn }?.invoke(c, 0)
            c
        }
        return lock.withLock { sysConn ?: conn.also { sysConn = it } }
    }

    fun scanAllAccessPoints(): List<WifiAccessPointInfo> {
        return try {
            scanViaNetworkManager()
        } catch (nmErr: WifiException) {
            if (nmErr.errorName == WifiException.SECURITY_ERROR) throw nmErr
            scanViaWpaSupplicant()
        }
    }

    private fun scanViaNetworkManager(): List<WifiAccessPointInfo> {
        val devReply = callMethod(
            service = NM_SERVICE,
            path = NM_PATH,
            iface = NM_SERVICE,
            method = "GetDevices"
        )
        val devicePaths = readPathListReply(devReply)
        val results = ArrayList<WifiAccessPointInfo>()
        val seenBssids = HashSet<String>()

        for (devPath in devicePaths) {
            val devType = getProperty(NM_SERVICE, devPath, NM_DEVICE_IFACE, "DeviceType") as? Long ?: continue
            if (devType != 2L) continue // NM_DEVICE_TYPE_WIFI

            try {
                val scanReply = callMethod(NM_SERVICE, devPath, NM_WIRELESS_IFACE, "RequestScan") { appendIter ->
                    appendEmptyStringVariantDict(appendIter)
                }
                lock.withLock { msgUnrefFn }!!.invoke(scanReply)
            } catch (e: WifiException) {
                if (e.errorName == WifiException.SECURITY_ERROR) throw e
                // Continue to read cached APs if RequestScan is throttled or in progress.
            }

            val apsReply = callMethod(NM_SERVICE, devPath, NM_WIRELESS_IFACE, "GetAllAccessPoints")
            val apPaths = readPathListReply(apsReply)
            for (apPath in apPaths) {
                val props = getAllProperties(NM_SERVICE, apPath, NM_AP_IFACE)
                val ssidBytes = props["Ssid"] as? ByteArray ?: ByteArray(0)
                val ssid = ssidBytes.decodeToString()
                val bssid = (props["HwAddress"] as? String).orEmpty().uppercase()
                if (bssid.isBlank() || !seenBssids.add(bssid)) continue
                val strengthPct = (props["Strength"] as? Number)?.toInt() ?: 0
                val rssiDbm = (strengthPct / 2) - 100
                val freqMhz = (props["Frequency"] as? Number)?.toInt() ?: 0
                val channel = WifiChannelFrequencyHelper.frequencyMhzToChannel(freqMhz)
                val flags = ((props["Flags"] as? Number)?.toLong() ?: 0L).toUInt()
                val wpaFlags = ((props["WpaFlags"] as? Number)?.toLong() ?: 0L).toUInt()
                val rsnFlags = ((props["RsnFlags"] as? Number)?.toLong() ?: 0L).toUInt()
                val sec = WifiChannelFrequencyHelper.parseNetworkManagerSecurity(flags, wpaFlags, rsnFlags)
                results.add(
                    WifiAccessPointInfo(
                        ssid = ssid,
                        bssid = bssid,
                        rssiDbm = rssiDbm,
                        channel = channel,
                        frequencyMhz = freqMhz,
                        security = sec
                    )
                )
            }
        }
        return results
    }

    @Suppress("UNCHECKED_CAST")
    private fun scanViaWpaSupplicant(): List<WifiAccessPointInfo> {
        val ifaces = getProperty(WPA_SERVICE, WPA_PATH, WPA_SERVICE, "Interfaces") as? List<String> ?: emptyList()
        val results = ArrayList<WifiAccessPointInfo>()
        val seenBssids = HashSet<String>()

        for (ifacePath in ifaces) {
            val bssPaths = getProperty(WPA_SERVICE, ifacePath, WPA_IFACE, "BSSs") as? List<String> ?: continue
            for (bssPath in bssPaths) {
                val props = getAllProperties(WPA_SERVICE, bssPath, WPA_BSS_IFACE)
                val ssid = (props["SSID"] as? ByteArray)?.decodeToString().orEmpty()
                val bssidRaw = props["BSSID"] as? ByteArray ?: continue
                if (bssidRaw.size != 6) continue
                val bssid = bssidRaw.joinToString(":") { b ->
                    (b.toInt() and 0xFF).toString(16).padStart(2, '0').uppercase()
                }
                if (!seenBssids.add(bssid)) continue
                val rssiDbm = (props["Signal"] as? Number)?.toInt() ?: -100
                val freqMhz = (props["Frequency"] as? Number)?.toInt() ?: 0
                val channel = WifiChannelFrequencyHelper.frequencyMhzToChannel(freqMhz)
                val hasRsn = props["RSN"] != null
                val hasWpa = props["WPA"] != null
                val sec = when {
                    hasRsn -> WifiSecurityType.WPA2
                    hasWpa -> WifiSecurityType.WPA
                    else -> WifiSecurityType.OPEN
                }
                results.add(
                    WifiAccessPointInfo(
                        ssid = ssid,
                        bssid = bssid,
                        rssiDbm = rssiDbm,
                        channel = channel,
                        frequencyMhz = freqMhz,
                        security = sec
                    )
                )
            }
        }
        return results
    }

    private fun getProperty(service: String, path: String, iface: String, prop: String): Any? {
        val reply = callMethod(service, path, IFACE_DBUS_PROPERTIES, "Get") { appendIter ->
            appendBasicString(appendIter, iface)
            appendBasicString(appendIter, prop)
        }
        val msgUnref = lock.withLock { msgUnrefFn }!!
        val iterInit = lock.withLock { iterInitFn }!!
        val getArgType = lock.withLock { iterGetArgTypeFn }!!
        val recurse = lock.withLock { iterRecurseFn }!!
        try {
            return memScoped {
                val iter = allocArray<ByteVar>(SIZE_DBUS_ITER)
                if (iterInit(reply, iter) == 0 || getArgType(iter) != DBUS_TYPE_VARIANT) return@memScoped null
                val vIter = allocArray<ByteVar>(SIZE_DBUS_ITER)
                recurse(iter, vIter)
                readAnyValue(vIter)
            }
        } finally {
            msgUnref(reply)
        }
    }

    private fun getAllProperties(service: String, path: String, iface: String): Map<String, Any?> {
        val reply = callMethod(service, path, IFACE_DBUS_PROPERTIES, "GetAll") { appendIter ->
            appendBasicString(appendIter, iface)
        }
        val msgUnref = lock.withLock { msgUnrefFn }!!
        val iterInit = lock.withLock { iterInitFn }!!
        try {
            return memScoped {
                val iter = allocArray<ByteVar>(SIZE_DBUS_ITER)
                if (iterInit(reply, iter) == 0) emptyMap() else readStringVariantDict(iter)
            }
        } finally {
            msgUnref(reply)
        }
    }

    private fun readPathListReply(reply: COpaquePointer): List<String> {
        val msgUnref = lock.withLock { msgUnrefFn }!!
        val iterInit = lock.withLock { iterInitFn }!!
        try {
            return memScoped {
                val iter = allocArray<ByteVar>(SIZE_DBUS_ITER)
                if (iterInit(reply, iter) == 0) emptyList()
                else {
                    @Suppress("UNCHECKED_CAST")
                    (readAnyValue(iter) as? List<String>).orEmpty()
                }
            }
        } finally {
            msgUnref(reply)
        }
    }

    private fun callMethod(
        service: String,
        path: String,
        iface: String,
        method: String,
        timeoutMs: Int = 5_000,
        appendArgs: ((COpaquePointer) -> Unit)? = null
    ): COpaquePointer {
        val conn = requireConnection()
        val newCall = lock.withLock { msgNewMethodCallFn }!!
        val msgUnref = lock.withLock { msgUnrefFn }!!
        val sendBlock = lock.withLock { connSendWithReplyAndBlockFn }!!
        val errInit = lock.withLock { errorInitFn }!!
        val errFree = lock.withLock { errorFreeFn }!!
        val errIsSet = lock.withLock { errorIsSetFn }!!
        val iterInitAppend = lock.withLock { iterInitAppendFn }!!

        return memScoped {
            val msg = newCall(service.cstr.ptr, path.cstr.ptr, iface.cstr.ptr, method.cstr.ptr)
                ?: throw WifiException(WifiException.NETWORK_ERROR, "Failed to allocate D-Bus call $iface.$method.")
            try {
                if (appendArgs != null) {
                    val appendIter = allocArray<ByteVar>(SIZE_DBUS_ITER)
                    iterInitAppend(msg, appendIter)
                    appendArgs(appendIter)
                }
                val err = allocArray<ByteVar>(SIZE_DBUS_ERROR)
                memset(err, 0, SIZE_DBUS_ERROR.toULong())
                errInit(err)
                val reply = sendBlock(conn, msg, timeoutMs, err)
                val errName = if (errIsSet(err) != 0) readDBusErrorName(err) else null
                val errMsg = if (errIsSet(err) != 0) readDBusErrorMessage(err) else null
                errFree(err)
                if (reply == null || errMsg != null) {
                    val code = when {
                        errName != null && ("AccessDenied" in errName || "NotAuthorized" in errName) -> WifiException.SECURITY_ERROR
                        errName != null && ("ServiceUnknown" in errName || "NameHasNoOwner" in errName) -> WifiException.NOT_FOUND_ERROR
                        else -> WifiException.NETWORK_ERROR
                    }
                    throw WifiException(code, errMsg ?: "D-Bus call $iface.$method failed.")
                }
                reply
            } finally {
                msgUnref(msg)
            }
        }
    }

    private fun appendBasicString(iter: COpaquePointer, value: String) {
        val appendBasic = lock.withLock { iterAppendBasicFn }!!
        memScoped {
            val ptrVar = alloc<COpaquePointerVar>()
            ptrVar.value = value.cstr.getPointer(this)
            appendBasic(iter, DBUS_TYPE_STRING, ptrVar.ptr)
        }
    }

    private fun appendEmptyStringVariantDict(iter: COpaquePointer) {
        val openCont = lock.withLock { iterOpenContainerFn }!!
        val closeCont = lock.withLock { iterCloseContainerFn }!!
        memScoped {
            val arr = allocArray<ByteVar>(SIZE_DBUS_ITER)
            openCont(iter, DBUS_TYPE_ARRAY, "{sv}".cstr.ptr, arr)
            closeCont(iter, arr)
        }
    }

    private fun readStringVariantDict(iter: COpaquePointer): Map<String, Any?> {
        val getArgType = lock.withLock { iterGetArgTypeFn }!!
        val recurse = lock.withLock { iterRecurseFn }!!
        val next = lock.withLock { iterNextFn }!!
        if (getArgType(iter) != DBUS_TYPE_ARRAY) return emptyMap()
        val result = LinkedHashMap<String, Any?>()
        memScoped {
            val dictIter = allocArray<ByteVar>(SIZE_DBUS_ITER)
            recurse(iter, dictIter)
            while (getArgType(dictIter) == DBUS_TYPE_DICT_ENTRY) {
                val entryIter = allocArray<ByteVar>(SIZE_DBUS_ITER)
                recurse(dictIter, entryIter)
                val key = readBasicString(entryIter) ?: ""
                if (next(entryIter) != 0 && getArgType(entryIter) == DBUS_TYPE_VARIANT) {
                    val varIter = allocArray<ByteVar>(SIZE_DBUS_ITER)
                    recurse(entryIter, varIter)
                    result[key] = readAnyValue(varIter)
                }
                next(dictIter)
            }
        }
        return result
    }

    private fun readAnyValue(iter: COpaquePointer): Any? {
        val getArgType = lock.withLock { iterGetArgTypeFn }!!
        val recurse = lock.withLock { iterRecurseFn }!!
        val next = lock.withLock { iterNextFn }!!
        val getBasic = lock.withLock { iterGetBasicFn }!!
        return memScoped {
            when (getArgType(iter)) {
                DBUS_TYPE_STRING, DBUS_TYPE_OBJECT_PATH -> readBasicString(iter)
                DBUS_TYPE_BOOLEAN -> {
                    val v = alloc<UIntVar>()
                    getBasic(iter, v.ptr)
                    v.value != 0u
                }
                DBUS_TYPE_BYTE -> {
                    val v = alloc<UByteVar>()
                    getBasic(iter, v.ptr)
                    v.value.toInt()
                }
                DBUS_TYPE_INT16 -> {
                    val v = alloc<ShortVar>()
                    getBasic(iter, v.ptr)
                    v.value.toInt()
                }
                DBUS_TYPE_UINT16 -> {
                    val v = alloc<UShortVar>()
                    getBasic(iter, v.ptr)
                    v.value.toInt()
                }
                DBUS_TYPE_INT32 -> {
                    val v = alloc<IntVar>()
                    getBasic(iter, v.ptr)
                    v.value
                }
                DBUS_TYPE_UINT32 -> {
                    val v = alloc<UIntVar>()
                    getBasic(iter, v.ptr)
                    v.value.toLong()
                }
                DBUS_TYPE_ARRAY -> {
                    val sub = allocArray<ByteVar>(SIZE_DBUS_ITER)
                    recurse(iter, sub)
                    when (getArgType(sub)) {
                        DBUS_TYPE_BYTE -> {
                            val list = ArrayList<Byte>()
                            val bVar = alloc<UByteVar>()
                            while (getArgType(sub) == DBUS_TYPE_BYTE) {
                                getBasic(sub, bVar.ptr)
                                list.add(bVar.value.toByte())
                                next(sub)
                            }
                            list.toByteArray()
                        }
                        DBUS_TYPE_STRING, DBUS_TYPE_OBJECT_PATH -> {
                            val list = ArrayList<String>()
                            while (getArgType(sub) == DBUS_TYPE_STRING || getArgType(sub) == DBUS_TYPE_OBJECT_PATH) {
                                readBasicString(sub)?.let { list.add(it) }
                                next(sub)
                            }
                            list
                        }
                        DBUS_TYPE_DICT_ENTRY -> readStringVariantDict(iter)
                        else -> null
                    }
                }
                else -> null
            }
        }
    }

    private fun readBasicString(iter: COpaquePointer): String? {
        val getArgType = lock.withLock { iterGetArgTypeFn }!!
        val getBasic = lock.withLock { iterGetBasicFn }!!
        val t = getArgType(iter)
        if (t != DBUS_TYPE_STRING && t != DBUS_TYPE_OBJECT_PATH) return null
        return memScoped {
            val strPtr = alloc<COpaquePointerVar>()
            strPtr.value = null
            getBasic(iter, strPtr.ptr)
            strPtr.value?.let { interpretCPointer<ByteVar>(it.rawValue)?.toKString() }
        }
    }

    private fun readDBusErrorName(err: CPointer<ByteVar>): String? = readPointerAt(err, 0)?.toKString()
    private fun readDBusErrorMessage(err: CPointer<ByteVar>): String? = readPointerAt(err, 8)?.toKString()

    private fun readPointerAt(buf: CPointer<ByteVar>, offset: Int): CPointer<ByteVar>? {
        var addr = 0L
        for (i in 0 until 8) {
            addr = addr or ((buf[offset + i].toLong() and 0xFFL) shl (8 * i))
        }
        return if (addr == 0L) null else addr.toCPointer()
    }

    fun dispose() {
        val (conn, handle) = lock.withLock {
            val c = sysConn
            sysConn = null
            val h = libHandle
            libHandle = null
            loaded = false
            c to h
        }
        if (conn != null) connUnrefFn?.invoke(conn)
        if (handle != null) dlclose(handle)
    }

    private companion object {
        const val DBUS_BUS_SYSTEM = 1
        const val SIZE_DBUS_ERROR = 64
        const val SIZE_DBUS_ITER = 128

        val DBUS_TYPE_BYTE = 'y'.code
        val DBUS_TYPE_BOOLEAN = 'b'.code
        val DBUS_TYPE_INT16 = 'n'.code
        val DBUS_TYPE_UINT16 = 'q'.code
        val DBUS_TYPE_INT32 = 'i'.code
        val DBUS_TYPE_UINT32 = 'u'.code
        val DBUS_TYPE_STRING = 's'.code
        val DBUS_TYPE_OBJECT_PATH = 'o'.code
        val DBUS_TYPE_ARRAY = 'a'.code
        val DBUS_TYPE_VARIANT = 'v'.code
        val DBUS_TYPE_DICT_ENTRY = 'e'.code

        const val IFACE_DBUS_PROPERTIES = "org.freedesktop.DBus.Properties"
        const val NM_SERVICE = "org.freedesktop.NetworkManager"
        const val NM_PATH = "/org/freedesktop/NetworkManager"
        const val NM_DEVICE_IFACE = "org.freedesktop.NetworkManager.Device"
        const val NM_WIRELESS_IFACE = "org.freedesktop.NetworkManager.Device.Wireless"
        const val NM_AP_IFACE = "org.freedesktop.NetworkManager.AccessPoint"

        const val WPA_SERVICE = "fi.w1.wpa_supplicant1"
        const val WPA_PATH = "/fi/w1/wpa_supplicant1"
        const val WPA_IFACE = "fi.w1.wpa_supplicant1.Interface"
        const val WPA_BSS_IFACE = "fi.w1.wpa_supplicant1.BSS"
    }
}
