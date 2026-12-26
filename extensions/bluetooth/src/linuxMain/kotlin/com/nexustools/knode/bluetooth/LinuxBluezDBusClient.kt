@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.bluetooth

import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.DoubleVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.ShortVar
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.ULongVar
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
 * Dynamic `dlopen("libdbus-1.so.3")` client for BlueZ `org.bluez` D-Bus object manager,
 * adapter discovery, device connect/disconnect, GATT characteristic/descriptor I/O, and
 * `PropertiesChanged` signal polling.
 */
internal class LinuxBluezDBusClient {
    data class ManagedObjectMap(
        val adapters: List<AdapterEntry>,
        val devices: List<DeviceEntry>,
        val services: List<ServiceEntry>,
        val characteristics: List<CharacteristicEntry>,
        val descriptors: List<DescriptorEntry>
    )

    data class AdapterEntry(
        val path: String,
        val address: String,
        val name: String,
        val powered: Boolean,
        val discovering: Boolean
    )

    data class DeviceEntry(
        val path: String,
        val adapterPath: String,
        val address: String,
        val name: String?,
        val rssi: Int?,
        val connected: Boolean,
        val paired: Boolean,
        val servicesResolved: Boolean,
        val uuids: List<String>,
        val manufacturerData: Map<Int, ByteArray>
    )

    data class ServiceEntry(
        val path: String,
        val devicePath: String,
        val uuid: String,
        val isPrimary: Boolean
    )

    data class CharacteristicEntry(
        val path: String,
        val servicePath: String,
        val uuid: String,
        val flags: List<String>,
        val value: ByteArray?
    )

    data class DescriptorEntry(
        val path: String,
        val characteristicPath: String,
        val uuid: String,
        val value: ByteArray?
    )

    data class DBusSignalEvent(
        val path: String,
        val ifaceName: String,
        val changedProperties: Map<String, Any?>
    )

    private val lock = KNodePlatformLock()
    private var loaded: Boolean = false
    private var libHandle: COpaquePointer? = null

    private var threadsInitDefaultFn: CPointer<CFunction<() -> Int>>? = null
    private var errorInitFn: CPointer<CFunction<(COpaquePointer) -> Unit>>? = null
    private var errorFreeFn: CPointer<CFunction<(COpaquePointer) -> Unit>>? = null
    private var errorIsSetFn: CPointer<CFunction<(COpaquePointer) -> Int>>? = null
    private var busGetFn: CPointer<CFunction<(Int, COpaquePointer) -> COpaquePointer?>>? = null
    private var busGetPrivateFn: CPointer<CFunction<(Int, COpaquePointer) -> COpaquePointer?>>? = null
    private var connUnrefFn: CPointer<CFunction<(COpaquePointer) -> Unit>>? = null
    private var connCloseFn: CPointer<CFunction<(COpaquePointer) -> Unit>>? = null
    private var connSetExitOnDisconnectFn: CPointer<CFunction<(COpaquePointer, Int) -> Unit>>? = null
    private var connSendWithReplyAndBlockFn: CPointer<CFunction<(COpaquePointer, COpaquePointer, Int, COpaquePointer) -> COpaquePointer?>>? = null
    private var connReadWriteFn: CPointer<CFunction<(COpaquePointer, Int) -> Int>>? = null
    private var connPopMessageFn: CPointer<CFunction<(COpaquePointer) -> COpaquePointer?>>? = null
    private var connFlushFn: CPointer<CFunction<(COpaquePointer) -> Unit>>? = null
    private var busAddMatchFn: CPointer<CFunction<(COpaquePointer, CPointer<ByteVar>, COpaquePointer) -> Unit>>? = null
    private var busRemoveMatchFn: CPointer<CFunction<(COpaquePointer, CPointer<ByteVar>, COpaquePointer) -> Unit>>? = null
    private var msgNewMethodCallFn: CPointer<CFunction<(CPointer<ByteVar>, CPointer<ByteVar>, CPointer<ByteVar>, CPointer<ByteVar>) -> COpaquePointer?>>? = null
    private var msgUnrefFn: CPointer<CFunction<(COpaquePointer) -> Unit>>? = null
    private var msgGetPathFn: CPointer<CFunction<(COpaquePointer) -> CPointer<ByteVar>?>>? = null
    private var msgIsSignalFn: CPointer<CFunction<(COpaquePointer, CPointer<ByteVar>, CPointer<ByteVar>) -> Int>>? = null
    private var iterInitFn: CPointer<CFunction<(COpaquePointer, COpaquePointer) -> Int>>? = null
    private var iterInitAppendFn: CPointer<CFunction<(COpaquePointer, COpaquePointer) -> Unit>>? = null
    private var iterGetArgTypeFn: CPointer<CFunction<(COpaquePointer) -> Int>>? = null
    private var iterNextFn: CPointer<CFunction<(COpaquePointer) -> Int>>? = null
    private var iterRecurseFn: CPointer<CFunction<(COpaquePointer, COpaquePointer) -> Unit>>? = null
    private var iterGetBasicFn: CPointer<CFunction<(COpaquePointer, COpaquePointer) -> Unit>>? = null
    private var iterAppendBasicFn: CPointer<CFunction<(COpaquePointer, Int, COpaquePointer) -> Int>>? = null
    private var iterOpenContainerFn: CPointer<CFunction<(COpaquePointer, Int, CPointer<ByteVar>?, COpaquePointer) -> Int>>? = null
    private var iterCloseContainerFn: CPointer<CFunction<(COpaquePointer, COpaquePointer) -> Int>>? = null

    private var methodConn: COpaquePointer? = null
    private var signalConn: COpaquePointer? = null

    fun isAvailable(): Boolean {
        ensureLoaded()
        return lock.withLock {
            libHandle != null &&
                busGetFn != null &&
                connSendWithReplyAndBlockFn != null &&
                msgNewMethodCallFn != null &&
                iterInitFn != null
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

        threadsInitDefaultFn = sym("dbus_threads_init_default")
        errorInitFn = sym("dbus_error_init")
        errorFreeFn = sym("dbus_error_free")
        errorIsSetFn = sym("dbus_error_is_set")
        busGetFn = sym("dbus_bus_get")
        busGetPrivateFn = sym("dbus_bus_get_private")
        connUnrefFn = sym("dbus_connection_unref")
        connCloseFn = sym("dbus_connection_close")
        connSetExitOnDisconnectFn = sym("dbus_connection_set_exit_on_disconnect")
        connSendWithReplyAndBlockFn = sym("dbus_connection_send_with_reply_and_block")
        connReadWriteFn = sym("dbus_connection_read_write")
        connPopMessageFn = sym("dbus_connection_pop_message")
        connFlushFn = sym("dbus_connection_flush")
        busAddMatchFn = sym("dbus_bus_add_match")
        busRemoveMatchFn = sym("dbus_bus_remove_match")
        msgNewMethodCallFn = sym("dbus_message_new_method_call")
        msgUnrefFn = sym("dbus_message_unref")
        msgGetPathFn = sym("dbus_message_get_path")
        msgIsSignalFn = sym("dbus_message_is_signal")
        iterInitFn = sym("dbus_message_iter_init")
        iterInitAppendFn = sym("dbus_message_iter_init_append")
        iterGetArgTypeFn = sym("dbus_message_iter_get_arg_type")
        iterNextFn = sym("dbus_message_iter_next")
        iterRecurseFn = sym("dbus_message_iter_recurse")
        iterGetBasicFn = sym("dbus_message_iter_get_basic")
        iterAppendBasicFn = sym("dbus_message_iter_append_basic")
        iterOpenContainerFn = sym("dbus_message_iter_open_container")
        iterCloseContainerFn = sym("dbus_message_iter_close_container")

        threadsInitDefaultFn?.invoke()
    }

    private fun requireMethodConnection(): COpaquePointer {
        if (!isAvailable()) {
            throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "libdbus-1.so.3 is unavailable on Linux.")
        }
        lock.withLock { methodConn }?.let { return it }
        val busGet = lock.withLock { busGetFn }!!
        val errInit = lock.withLock { errorInitFn }!!
        val errFree = lock.withLock { errorFreeFn }!!
        val errIsSet = lock.withLock { errorIsSetFn }!!
        val setExit = lock.withLock { connSetExitOnDisconnectFn }

        val conn = memScoped {
            val err = allocArray<ByteVar>(SIZE_DBUS_ERROR)
            memset(err, 0, SIZE_DBUS_ERROR.toULong())
            errInit(err)
            val c = busGet(DBUS_BUS_SYSTEM, err)
            val errMsg = if (errIsSet(err) != 0) readDBusErrorMessage(err) else null
            errFree(err)
            if (c == null) {
                throw BluetoothException(
                    BluetoothException.NETWORK_ERROR,
                    "Failed to connect to Linux system D-Bus: ${errMsg ?: "unknown error"}."
                )
            }
            setExit?.invoke(c, 0)
            c
        }
        return lock.withLock {
            methodConn ?: conn.also { methodConn = it }
        }
    }

    fun ensureSignalConnection(): COpaquePointer? {
        if (!isAvailable()) return null
        lock.withLock { signalConn }?.let { return it }
        val getPriv = lock.withLock { busGetPrivateFn } ?: return null
        val errInit = lock.withLock { errorInitFn }!!
        val errFree = lock.withLock { errorFreeFn }!!
        val errIsSet = lock.withLock { errorIsSetFn }!!
        val setExit = lock.withLock { connSetExitOnDisconnectFn }

        val conn = memScoped {
            val err = allocArray<ByteVar>(SIZE_DBUS_ERROR)
            memset(err, 0, SIZE_DBUS_ERROR.toULong())
            errInit(err)
            val c = getPriv(DBUS_BUS_SYSTEM, err)
            val isErr = errIsSet(err) != 0
            errFree(err)
            if (c == null || isErr) return@memScoped null
            setExit?.invoke(c, 0)
            c
        } ?: return null

        return lock.withLock {
            val existing = signalConn
            if (existing != null) {
                connCloseFn?.invoke(conn)
                connUnrefFn?.invoke(conn)
                existing
            } else {
                signalConn = conn
                conn
            }
        }
    }

    fun addSignalMatch(rule: String) {
        val conn = ensureSignalConnection() ?: return
        val addFn = lock.withLock { busAddMatchFn } ?: return
        val flushFn = lock.withLock { connFlushFn }
        val errInit = lock.withLock { errorInitFn }!!
        val errFree = lock.withLock { errorFreeFn }!!
        memScoped {
            val err = allocArray<ByteVar>(SIZE_DBUS_ERROR)
            memset(err, 0, SIZE_DBUS_ERROR.toULong())
            errInit(err)
            addFn(conn, rule.cstr.ptr, err)
            flushFn?.invoke(conn)
            errFree(err)
        }
    }

    fun removeSignalMatch(rule: String) {
        val conn = lock.withLock { signalConn } ?: return
        val remFn = lock.withLock { busRemoveMatchFn } ?: return
        val flushFn = lock.withLock { connFlushFn }
        val errInit = lock.withLock { errorInitFn }!!
        val errFree = lock.withLock { errorFreeFn }!!
        memScoped {
            val err = allocArray<ByteVar>(SIZE_DBUS_ERROR)
            memset(err, 0, SIZE_DBUS_ERROR.toULong())
            errInit(err)
            remFn(conn, rule.cstr.ptr, err)
            flushFn?.invoke(conn)
            errFree(err)
        }
    }

    fun pollSignalEvents(timeoutMs: Int = 50): List<DBusSignalEvent> {
        val conn = lock.withLock { signalConn } ?: return emptyList()
        val rwFn = lock.withLock { connReadWriteFn } ?: return emptyList()
        val popFn = lock.withLock { connPopMessageFn } ?: return emptyList()
        val msgUnref = lock.withLock { msgUnrefFn } ?: return emptyList()
        val isSignal = lock.withLock { msgIsSignalFn } ?: return emptyList()
        val getPath = lock.withLock { msgGetPathFn } ?: return emptyList()
        val iterInit = lock.withLock { iterInitFn } ?: return emptyList()

        rwFn(conn, timeoutMs)
        val events = ArrayList<DBusSignalEvent>()
        while (true) {
            val msg = popFn(conn) ?: break
            try {
                memScoped {
                    if (isSignal(msg, IFACE_DBUS_PROPERTIES.cstr.ptr, "PropertiesChanged".cstr.ptr) != 0) {
                        val path = getPath(msg)?.toKString() ?: return@memScoped
                        val iter = allocArray<ByteVar>(SIZE_DBUS_ITER)
                        if (iterInit(msg, iter) != 0) {
                            val ifaceName = readBasicString(iter) ?: ""
                            if (iterNextFn!!.invoke(iter) != 0) {
                                val props = readStringVariantDict(iter)
                                events.add(DBusSignalEvent(path, ifaceName, props))
                            }
                        }
                    }
                }
            } finally {
                msgUnref(msg)
            }
        }
        return events
    }

    fun getManagedObjects(): ManagedObjectMap {
        val reply = callBluezMethod(
            path = "/",
            iface = IFACE_DBUS_OBJECT_MANAGER,
            method = "GetManagedObjects",
            timeoutMs = 5_000
        )
        val msgUnref = lock.withLock { msgUnrefFn }!!
        val iterInit = lock.withLock { iterInitFn }!!
        val getArgType = lock.withLock { iterGetArgTypeFn }!!
        val recurse = lock.withLock { iterRecurseFn }!!
        val next = lock.withLock { iterNextFn }!!

        try {
            val adapters = ArrayList<AdapterEntry>()
            val devices = ArrayList<DeviceEntry>()
            val services = ArrayList<ServiceEntry>()
            val characteristics = ArrayList<CharacteristicEntry>()
            val descriptors = ArrayList<DescriptorEntry>()

            memScoped {
                val rootIter = allocArray<ByteVar>(SIZE_DBUS_ITER)
                if (iterInit(reply, rootIter) == 0) {
                    return@memScoped ManagedObjectMap(adapters, devices, services, characteristics, descriptors)
                }
                if (getArgType(rootIter) != DBUS_TYPE_ARRAY) {
                    return@memScoped ManagedObjectMap(adapters, devices, services, characteristics, descriptors)
                }
                val objDictIter = allocArray<ByteVar>(SIZE_DBUS_ITER)
                recurse(rootIter, objDictIter)
                while (getArgType(objDictIter) == DBUS_TYPE_DICT_ENTRY) {
                    val objEntryIter = allocArray<ByteVar>(SIZE_DBUS_ITER)
                    recurse(objDictIter, objEntryIter)
                    val objPath = readBasicString(objEntryIter) ?: ""
                    if (next(objEntryIter) != 0 && getArgType(objEntryIter) == DBUS_TYPE_ARRAY) {
                        val ifaceDictIter = allocArray<ByteVar>(SIZE_DBUS_ITER)
                        recurse(objEntryIter, ifaceDictIter)
                        while (getArgType(ifaceDictIter) == DBUS_TYPE_DICT_ENTRY) {
                            val ifaceEntryIter = allocArray<ByteVar>(SIZE_DBUS_ITER)
                            recurse(ifaceDictIter, ifaceEntryIter)
                            val ifaceName = readBasicString(ifaceEntryIter) ?: ""
                            if (next(ifaceEntryIter) != 0) {
                                val props = readStringVariantDict(ifaceEntryIter)
                                when (ifaceName) {
                                    IFACE_BLUEZ_ADAPTER -> adapters.add(
                                        AdapterEntry(
                                            path = objPath,
                                            address = props["Address"] as? String ?: "",
                                            name = props["Name"] as? String ?: "",
                                            powered = props["Powered"] as? Boolean ?: false,
                                            discovering = props["Discovering"] as? Boolean ?: false
                                        )
                                    )
                                    IFACE_BLUEZ_DEVICE -> {
                                        @Suppress("UNCHECKED_CAST")
                                        val rawUuids = (props["UUIDs"] as? List<String>).orEmpty()
                                        @Suppress("UNCHECKED_CAST")
                                        val mfg = (props["ManufacturerData"] as? Map<Int, ByteArray>).orEmpty()
                                        devices.add(
                                            DeviceEntry(
                                                path = objPath,
                                                adapterPath = props["Adapter"] as? String ?: "",
                                                address = props["Address"] as? String ?: objPath,
                                                name = (props["Name"] as? String) ?: (props["Alias"] as? String),
                                                rssi = (props["RSSI"] as? Number)?.toInt(),
                                                connected = props["Connected"] as? Boolean ?: false,
                                                paired = props["Paired"] as? Boolean ?: false,
                                                servicesResolved = props["ServicesResolved"] as? Boolean ?: false,
                                                uuids = rawUuids.mapNotNull { BluetoothUuidNormalizer.canonicalUuidOrNull(it) },
                                                manufacturerData = mfg
                                            )
                                        )
                                    }
                                    IFACE_BLUEZ_GATT_SERVICE -> {
                                        val uuid = (props["UUID"] as? String)?.let { BluetoothUuidNormalizer.canonicalUuidOrNull(it) }
                                        val devPath = props["Device"] as? String ?: ""
                                        if (uuid != null) {
                                            services.add(
                                                ServiceEntry(
                                                    path = objPath,
                                                    devicePath = devPath,
                                                    uuid = uuid,
                                                    isPrimary = props["Primary"] as? Boolean ?: true
                                                )
                                            )
                                        }
                                    }
                                    IFACE_BLUEZ_GATT_CHARACTERISTIC -> {
                                        val uuid = (props["UUID"] as? String)?.let { BluetoothUuidNormalizer.canonicalUuidOrNull(it) }
                                        val svcPath = props["Service"] as? String ?: ""
                                        @Suppress("UNCHECKED_CAST")
                                        val flags = (props["Flags"] as? List<String>).orEmpty()
                                        val value = props["Value"] as? ByteArray
                                        if (uuid != null) {
                                            characteristics.add(
                                                CharacteristicEntry(
                                                    path = objPath,
                                                    servicePath = svcPath,
                                                    uuid = uuid,
                                                    flags = flags,
                                                    value = value
                                                )
                                            )
                                        }
                                    }
                                    IFACE_BLUEZ_GATT_DESCRIPTOR -> {
                                        val uuid = (props["UUID"] as? String)?.let { BluetoothUuidNormalizer.canonicalUuidOrNull(it) }
                                        val charPath = props["Characteristic"] as? String ?: ""
                                        val value = props["Value"] as? ByteArray
                                        if (uuid != null) {
                                            descriptors.add(
                                                DescriptorEntry(
                                                    path = objPath,
                                                    characteristicPath = charPath,
                                                    uuid = uuid,
                                                    value = value
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                            next(ifaceDictIter)
                        }
                    }
                    next(objDictIter)
                }
            }
            return ManagedObjectMap(adapters, devices, services, characteristics, descriptors)
        } finally {
            msgUnref(reply)
        }
    }

    fun callVoidMethod(path: String, iface: String, method: String, timeoutMs: Int = 10_000) {
        val reply = callBluezMethod(path, iface, method, timeoutMs)
        lock.withLock { msgUnrefFn }!!.invoke(reply)
    }

    fun readGattValue(path: String, iface: String): ByteArray {
        val reply = callBluezMethod(path, iface, "ReadValue", timeoutMs = 10_000) { appendIter ->
            appendEmptyStringVariantDict(appendIter)
        }
        val msgUnref = lock.withLock { msgUnrefFn }!!
        val iterInit = lock.withLock { iterInitFn }!!
        try {
            return memScoped {
                val iter = allocArray<ByteVar>(SIZE_DBUS_ITER)
                if (iterInit(reply, iter) == 0) return@memScoped ByteArray(0)
                readByteArray(iter)
            }
        } finally {
            msgUnref(reply)
        }
    }

    fun writeGattValue(path: String, iface: String, bytes: ByteArray, writeType: String? = null) {
        val reply = callBluezMethod(path, iface, "WriteValue", timeoutMs = 10_000) { appendIter ->
            appendByteArray(appendIter, bytes)
            if (writeType != null) {
                appendSingleStringVariantDict(appendIter, "type", writeType)
            } else {
                appendEmptyStringVariantDict(appendIter)
            }
        }
        lock.withLock { msgUnrefFn }!!.invoke(reply)
    }

    private fun callBluezMethod(
        path: String,
        iface: String,
        method: String,
        timeoutMs: Int,
        appendArgs: ((COpaquePointer) -> Unit)? = null
    ): COpaquePointer {
        val conn = requireMethodConnection()
        val newCall = lock.withLock { msgNewMethodCallFn }!!
        val msgUnref = lock.withLock { msgUnrefFn }!!
        val sendBlock = lock.withLock { connSendWithReplyAndBlockFn }!!
        val errInit = lock.withLock { errorInitFn }!!
        val errFree = lock.withLock { errorFreeFn }!!
        val errIsSet = lock.withLock { errorIsSetFn }!!
        val iterInitAppend = lock.withLock { iterInitAppendFn }!!

        return memScoped {
            val msg = newCall(
                BLUEZ_SERVICE.cstr.ptr,
                path.cstr.ptr,
                iface.cstr.ptr,
                method.cstr.ptr
            ) ?: throw BluetoothException(BluetoothException.NETWORK_ERROR, "Out of memory creating D-Bus call $iface.$method.")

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
                    throw mapDBusErrorToBluetoothException(errName, errMsg ?: "BlueZ D-Bus call $iface.$method failed")
                }
                reply
            } finally {
                msgUnref(msg)
            }
        }
    }

    private fun appendByteArray(iter: COpaquePointer, bytes: ByteArray) {
        val openCont = lock.withLock { iterOpenContainerFn }!!
        val closeCont = lock.withLock { iterCloseContainerFn }!!
        val appendBasic = lock.withLock { iterAppendBasicFn }!!
        memScoped {
            val sub = allocArray<ByteVar>(SIZE_DBUS_ITER)
            openCont(iter, DBUS_TYPE_ARRAY, "y".cstr.ptr, sub)
            val bVar = alloc<UByteVar>()
            for (b in bytes) {
                bVar.value = b.toUByte()
                appendBasic(sub, DBUS_TYPE_BYTE, bVar.ptr)
            }
            closeCont(iter, sub)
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

    private fun appendSingleStringVariantDict(iter: COpaquePointer, key: String, value: String) {
        val openCont = lock.withLock { iterOpenContainerFn }!!
        val closeCont = lock.withLock { iterCloseContainerFn }!!
        val appendBasic = lock.withLock { iterAppendBasicFn }!!
        memScoped {
            val arr = allocArray<ByteVar>(SIZE_DBUS_ITER)
            openCont(iter, DBUS_TYPE_ARRAY, "{sv}".cstr.ptr, arr)
            val entry = allocArray<ByteVar>(SIZE_DBUS_ITER)
            openCont(arr, DBUS_TYPE_DICT_ENTRY, null, entry)
            val keyPtr = alloc<COpaquePointerVar>()
            keyPtr.value = key.cstr.getPointer(this)
            appendBasic(entry, DBUS_TYPE_STRING, keyPtr.ptr)
            val variant = allocArray<ByteVar>(SIZE_DBUS_ITER)
            openCont(entry, DBUS_TYPE_VARIANT, "s".cstr.ptr, variant)
            val valPtr = alloc<COpaquePointerVar>()
            valPtr.value = value.cstr.getPointer(this)
            appendBasic(variant, DBUS_TYPE_STRING, valPtr.ptr)
            closeCont(entry, variant)
            closeCont(arr, entry)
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
                DBUS_TYPE_DOUBLE -> {
                    val v = alloc<DoubleVar>()
                    getBasic(iter, v.ptr)
                    v.value
                }
                DBUS_TYPE_ARRAY -> {
                    val sub = allocArray<ByteVar>(SIZE_DBUS_ITER)
                    recurse(iter, sub)
                    when (getArgType(sub)) {
                        DBUS_TYPE_BYTE -> readByteArrayFromSub(sub)
                        DBUS_TYPE_STRING, DBUS_TYPE_OBJECT_PATH -> {
                            val list = ArrayList<String>()
                            while (getArgType(sub) == DBUS_TYPE_STRING || getArgType(sub) == DBUS_TYPE_OBJECT_PATH) {
                                readBasicString(sub)?.let { list.add(it) }
                                next(sub)
                            }
                            list
                        }
                        DBUS_TYPE_DICT_ENTRY -> {
                            val mfg = LinkedHashMap<Int, ByteArray>()
                            while (getArgType(sub) == DBUS_TYPE_DICT_ENTRY) {
                                val entry = allocArray<ByteVar>(SIZE_DBUS_ITER)
                                recurse(sub, entry)
                                val entryType = getArgType(entry)
                                val idKey = when (entryType) {
                                    DBUS_TYPE_UINT16 -> {
                                        val v = alloc<UShortVar>()
                                        getBasic(entry, v.ptr)
                                        v.value.toInt()
                                    }
                                    DBUS_TYPE_INT16 -> {
                                        val v = alloc<ShortVar>()
                                        getBasic(entry, v.ptr)
                                        v.value.toInt() and 0xFFFF
                                    }
                                    else -> null
                                }
                                if (idKey != null && next(entry) != 0 && getArgType(entry) == DBUS_TYPE_VARIANT) {
                                    val vIter = allocArray<ByteVar>(SIZE_DBUS_ITER)
                                    recurse(entry, vIter)
                                    val bytes = readAnyValue(vIter) as? ByteArray
                                    if (bytes != null) mfg[idKey] = bytes
                                }
                                next(sub)
                            }
                            mfg
                        }
                        else -> null
                    }
                }
                else -> null
            }
        }
    }

    private fun readByteArray(iter: COpaquePointer): ByteArray {
        val getArgType = lock.withLock { iterGetArgTypeFn }!!
        val recurse = lock.withLock { iterRecurseFn }!!
        if (getArgType(iter) != DBUS_TYPE_ARRAY) return ByteArray(0)
        return memScoped {
            val sub = allocArray<ByteVar>(SIZE_DBUS_ITER)
            recurse(iter, sub)
            readByteArrayFromSub(sub)
        }
    }

    private fun readByteArrayFromSub(sub: COpaquePointer): ByteArray {
        val getArgType = lock.withLock { iterGetArgTypeFn }!!
        val getBasic = lock.withLock { iterGetBasicFn }!!
        val next = lock.withLock { iterNextFn }!!
        val bytes = ArrayList<Byte>()
        memScoped {
            val bVar = alloc<UByteVar>()
            while (getArgType(sub) == DBUS_TYPE_BYTE) {
                getBasic(sub, bVar.ptr)
                bytes.add(bVar.value.toByte())
                next(sub)
            }
        }
        return bytes.toByteArray()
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

    private fun readDBusErrorName(err: CPointer<ByteVar>): String? =
        readPointerAt(err, 0)?.toKString()

    private fun readDBusErrorMessage(err: CPointer<ByteVar>): String? =
        readPointerAt(err, 8)?.toKString()

    private fun readPointerAt(buf: CPointer<ByteVar>, offset: Int): CPointer<ByteVar>? {
        var addr = 0L
        for (i in 0 until 8) {
            addr = addr or ((buf[offset + i].toLong() and 0xFFL) shl (8 * i))
        }
        return if (addr == 0L) null else addr.toCPointer()
    }

    private fun mapDBusErrorToBluetoothException(errName: String?, errMsg: String): BluetoothException {
        val code = when {
            errName == null -> BluetoothException.NETWORK_ERROR
            "AccessDenied" in errName || "NotAuthorized" in errName -> BluetoothException.SECURITY_ERROR
            "UnknownObject" in errName || "DoesNotExist" in errName -> BluetoothException.NOT_FOUND_ERROR
            "NotSupported" in errName -> BluetoothException.NOT_SUPPORTED_ERROR
            "NotReady" in errName || "InProgress" in errName -> BluetoothException.INVALID_STATE_ERROR
            else -> BluetoothException.NETWORK_ERROR
        }
        return BluetoothException(code, errMsg)
    }

    fun dispose() {
        val (sConn, mConn, handle) = lock.withLock {
            val sc = signalConn
            signalConn = null
            val mc = methodConn
            methodConn = null
            val lh = libHandle
            libHandle = null
            loaded = false
            Triple(sc, mc, lh)
        }
        if (sConn != null) {
            connCloseFn?.invoke(sConn)
            connUnrefFn?.invoke(sConn)
        }
        if (mConn != null) {
            connUnrefFn?.invoke(mConn)
        }
        if (handle != null) {
            dlclose(handle)
        }
    }

    companion object {
        private const val DBUS_BUS_SYSTEM = 1
        private const val SIZE_DBUS_ERROR = 64
        private const val SIZE_DBUS_ITER = 128

        private const val DBUS_TYPE_BYTE = 'y'.code
        private const val DBUS_TYPE_BOOLEAN = 'b'.code
        private const val DBUS_TYPE_INT16 = 'n'.code
        private const val DBUS_TYPE_UINT16 = 'q'.code
        private const val DBUS_TYPE_INT32 = 'i'.code
        private const val DBUS_TYPE_UINT32 = 'u'.code
        private const val DBUS_TYPE_DOUBLE = 'd'.code
        private const val DBUS_TYPE_STRING = 's'.code
        private const val DBUS_TYPE_OBJECT_PATH = 'o'.code
        private const val DBUS_TYPE_ARRAY = 'a'.code
        private const val DBUS_TYPE_VARIANT = 'v'.code
        private const val DBUS_TYPE_DICT_ENTRY = 'e'.code

        const val BLUEZ_SERVICE = "org.bluez"
        const val IFACE_DBUS_OBJECT_MANAGER = "org.freedesktop.DBus.ObjectManager"
        const val IFACE_DBUS_PROPERTIES = "org.freedesktop.DBus.Properties"
        const val IFACE_BLUEZ_ADAPTER = "org.bluez.Adapter1"
        const val IFACE_BLUEZ_DEVICE = "org.bluez.Device1"
        const val IFACE_BLUEZ_GATT_SERVICE = "org.bluez.GattService1"
        const val IFACE_BLUEZ_GATT_CHARACTERISTIC = "org.bluez.GattCharacteristic1"
        const val IFACE_BLUEZ_GATT_DESCRIPTOR = "org.bluez.GattDescriptor1"
    }
}
