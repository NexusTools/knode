@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.bluetooth

import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.system.io.KNodeIoDispatcher
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.StableRef
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.asStableRef
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.interpretCPointer
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.toCPointer
import kotlinx.cinterop.toKStringFromUtf16
import kotlinx.cinterop.value
import kotlinx.cinterop.wcstr
import platform.posix.memcpy
import platform.posix.memset
import platform.windows.CloseHandle
import platform.windows.CreateFileW
import platform.windows.FILE_ATTRIBUTE_NORMAL
import platform.windows.FILE_SHARE_READ
import platform.windows.FILE_SHARE_WRITE
import platform.windows.FreeLibrary
import platform.windows.GENERIC_READ
import platform.windows.GENERIC_WRITE
import platform.windows.GetLastError
import platform.windows.GetProcAddress
import platform.windows.HANDLE
import platform.windows.HINSTANCE__
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.LoadLibraryA
import platform.windows.OPEN_EXISTING
import platform.windows.WCHARVar

/**
 * Windows (`mingwX64`) [BluetoothProvider] backed by `bthprops.cpl`, `setupapi.dll`, and
 * `BluetoothAPIs.dll` (`BluetoothFindFirstRadio`, `BluetoothFindFirstDevice`,
 * `BluetoothGATTGetServices`, `BluetoothGATTGetCharacteristics`, `BluetoothGATTGetDescriptors`,
 * `BluetoothGATTGetCharacteristicValue`, `BluetoothGATTSetCharacteristicValue`,
 * `BluetoothGATTGetDescriptorValue`, `BluetoothGATTSetDescriptorValue`,
 * `BluetoothGATTRegisterEvent`, `BluetoothGATTUnregisterEvent`).
 */
internal class WindowsBluetoothProvider : BluetoothProvider {
    override val backendId: String = "windows-win32-gatt"

    private class GattNotificationRegistration(
        val provider: WindowsBluetoothProvider,
        val deviceId: String,
        val serviceUuid: String,
        val characteristicUuid: String,
        var eventHandle: HANDLE? = null,
        var stableRef: StableRef<GattNotificationRegistration>? = null
    )

    private class ActiveGattSession(
        val deviceId: String,
        val devicePath: String,
        val deviceHandle: HANDLE,
        val serviceHandlesByUuid: LinkedHashMap<String, HANDLE> = LinkedHashMap(),
        val rawServicesByUuid: LinkedHashMap<String, ByteArray> = LinkedHashMap(),
        val rawCharsByKey: LinkedHashMap<String, ByteArray> = LinkedHashMap(),
        val rawDescsByKey: LinkedHashMap<String, ByteArray> = LinkedHashMap()
    )

    private val lock = KNodePlatformLock()
    private var loaded: Boolean = false
    private var bthPropsModule: CPointer<HINSTANCE__>? = null
    private var bthApisModule: CPointer<HINSTANCE__>? = null
    private var setupApiModule: CPointer<HINSTANCE__>? = null

    private var findFirstRadioFn: CPointer<CFunction<(CPointer<UIntVar>, CPointer<COpaquePointerVar>) -> HANDLE?>>? = null
    private var findRadioCloseFn: CPointer<CFunction<(HANDLE) -> Int>>? = null
    private var findFirstDeviceFn: CPointer<CFunction<(CPointer<ByteVar>, CPointer<ByteVar>) -> HANDLE?>>? = null
    private var findNextDeviceFn: CPointer<CFunction<(HANDLE, CPointer<ByteVar>) -> Int>>? = null
    private var findDeviceCloseFn: CPointer<CFunction<(HANDLE) -> Int>>? = null

    private var gattGetServicesFn: CPointer<CFunction<(HANDLE, UShort, CPointer<ByteVar>?, CPointer<UShortVar>, UInt) -> Int>>? = null
    private var gattGetCharacteristicsFn: CPointer<CFunction<(HANDLE, CPointer<ByteVar>?, UShort, CPointer<ByteVar>?, CPointer<UShortVar>, UInt) -> Int>>? = null
    private var gattGetDescriptorsFn: CPointer<CFunction<(HANDLE, CPointer<ByteVar>, UShort, CPointer<ByteVar>?, CPointer<UShortVar>, UInt) -> Int>>? = null
    private var gattGetCharValueFn: CPointer<CFunction<(HANDLE, CPointer<ByteVar>, UInt, CPointer<ByteVar>?, CPointer<UShortVar>?, UInt) -> Int>>? = null
    private var gattSetCharValueFn: CPointer<CFunction<(HANDLE, CPointer<ByteVar>, CPointer<ByteVar>, ULong, UInt) -> Int>>? = null
    private var gattGetDescValueFn: CPointer<CFunction<(HANDLE, CPointer<ByteVar>, UInt, CPointer<ByteVar>?, CPointer<UShortVar>?, UInt) -> Int>>? = null
    private var gattSetDescValueFn: CPointer<CFunction<(HANDLE, CPointer<ByteVar>, CPointer<ByteVar>, UInt) -> Int>>? = null
    private var gattRegisterEventFn: CPointer<CFunction<(HANDLE, Int, CPointer<ByteVar>, COpaquePointer, COpaquePointer?, CPointer<COpaquePointerVar>, UInt) -> Int>>? = null
    private var gattUnregisterEventFn: CPointer<CFunction<(HANDLE, UInt) -> Int>>? = null

    private var setupDiGetClassDevsWFn: CPointer<CFunction<(COpaquePointer?, CPointer<UShortVar>?, HANDLE?, UInt) -> HANDLE?>>? = null
    private var setupDiEnumDeviceInterfacesFn: CPointer<CFunction<(HANDLE?, COpaquePointer?, COpaquePointer, UInt, CPointer<ByteVar>) -> Int>>? = null
    private var setupDiGetDeviceInterfaceDetailWFn: CPointer<CFunction<(HANDLE?, CPointer<ByteVar>, CPointer<ByteVar>?, UInt, CPointer<UIntVar>?, CPointer<ByteVar>?) -> Int>>? = null
    private var setupDiGetDeviceInstanceIdWFn: CPointer<CFunction<(HANDLE?, CPointer<ByteVar>, CPointer<WCHARVar>?, UInt, CPointer<UIntVar>?) -> Int>>? = null
    private var setupDiGetDeviceRegistryPropertyWFn: CPointer<CFunction<(HANDLE?, CPointer<ByteVar>, UInt, CPointer<UIntVar>?, CPointer<ByteVar>?, UInt, CPointer<UIntVar>?) -> Int>>? = null
    private var setupDiDestroyDeviceInfoListFn: CPointer<CFunction<(HANDLE?) -> Int>>? = null

    private val discoveredDevicesById = LinkedHashMap<String, BluetoothDeviceInfo>()
    private val devicePathsById = LinkedHashMap<String, String>()
    private val activeSessions = LinkedHashMap<String, ActiveGattSession>()
    private val activeNotifications = LinkedHashMap<String, GattNotificationRegistration>()

    private var notificationListener: ((String, String, String, ByteArray) -> Unit)? = null
    private var disconnectionListener: ((String) -> Unit)? = null

    override val isSupported: Boolean
        get() {
            ensureLibrariesLoaded()
            return lock.withLock {
                gattGetServicesFn != null &&
                    gattGetCharacteristicsFn != null &&
                    setupDiGetClassDevsWFn != null
            }
        }

    private fun ensureLibrariesLoaded() = lock.withLock {
        if (loaded) return@withLock
        loaded = true

        val bthProps = LoadLibraryA("bthprops.cpl")
        bthPropsModule = bthProps
        val bthApis = LoadLibraryA("BluetoothAPIs.dll")
        bthApisModule = bthApis
        val setupApi = LoadLibraryA("setupapi.dll")
        setupApiModule = setupApi

        fun resolveBth(name: String): COpaquePointer? =
            bthApis?.let { GetProcAddress(it, name) } ?: bthProps?.let { GetProcAddress(it, name) }

        resolveBth("BluetoothFindFirstRadio")?.let { findFirstRadioFn = interpretCPointer(it.rawValue) }
        resolveBth("BluetoothFindRadioClose")?.let { findRadioCloseFn = interpretCPointer(it.rawValue) }
        resolveBth("BluetoothFindFirstDevice")?.let { findFirstDeviceFn = interpretCPointer(it.rawValue) }
        resolveBth("BluetoothFindNextDevice")?.let { findNextDeviceFn = interpretCPointer(it.rawValue) }
        resolveBth("BluetoothFindDeviceClose")?.let { findDeviceCloseFn = interpretCPointer(it.rawValue) }

        bthApis?.let { mod ->
            GetProcAddress(mod, "BluetoothGATTGetServices")?.let { gattGetServicesFn = interpretCPointer(it.rawValue) }
            GetProcAddress(mod, "BluetoothGATTGetCharacteristics")?.let { gattGetCharacteristicsFn = interpretCPointer(it.rawValue) }
            GetProcAddress(mod, "BluetoothGATTGetDescriptors")?.let { gattGetDescriptorsFn = interpretCPointer(it.rawValue) }
            GetProcAddress(mod, "BluetoothGATTGetCharacteristicValue")?.let { gattGetCharValueFn = interpretCPointer(it.rawValue) }
            GetProcAddress(mod, "BluetoothGATTSetCharacteristicValue")?.let { gattSetCharValueFn = interpretCPointer(it.rawValue) }
            GetProcAddress(mod, "BluetoothGATTGetDescriptorValue")?.let { gattGetDescValueFn = interpretCPointer(it.rawValue) }
            GetProcAddress(mod, "BluetoothGATTSetDescriptorValue")?.let { gattSetDescValueFn = interpretCPointer(it.rawValue) }
            GetProcAddress(mod, "BluetoothGATTRegisterEvent")?.let { gattRegisterEventFn = interpretCPointer(it.rawValue) }
            GetProcAddress(mod, "BluetoothGATTUnregisterEvent")?.let { gattUnregisterEventFn = interpretCPointer(it.rawValue) }
        }

        setupApi?.let { mod ->
            GetProcAddress(mod, "SetupDiGetClassDevsW")?.let { setupDiGetClassDevsWFn = interpretCPointer(it.rawValue) }
            GetProcAddress(mod, "SetupDiEnumDeviceInterfaces")?.let { setupDiEnumDeviceInterfacesFn = interpretCPointer(it.rawValue) }
            GetProcAddress(mod, "SetupDiGetDeviceInterfaceDetailW")?.let { setupDiGetDeviceInterfaceDetailWFn = interpretCPointer(it.rawValue) }
            GetProcAddress(mod, "SetupDiGetDeviceInstanceIdW")?.let { setupDiGetDeviceInstanceIdWFn = interpretCPointer(it.rawValue) }
            GetProcAddress(mod, "SetupDiGetDeviceRegistryPropertyW")?.let { setupDiGetDeviceRegistryPropertyWFn = interpretCPointer(it.rawValue) }
            GetProcAddress(mod, "SetupDiDestroyDeviceInfoList")?.let { setupDiDestroyDeviceInfoListFn = interpretCPointer(it.rawValue) }
        }
    }

    override suspend fun getAvailability(): Boolean {
        ensureLibrariesLoaded()
        return KNodeIoDispatcher.shared.run {
            val (firstFn, closeFn) = lock.withLock { findFirstRadioFn to findRadioCloseFn }
            if (firstFn == null) return@run false
            memScoped {
                val params = alloc<UIntVar>()
                params.value = 4u
                val radioOut = alloc<COpaquePointerVar>()
                radioOut.value = null
                val hFind = firstFn(params.ptr, radioOut.ptr)
                if (hFind != null && hFind != INVALID_HANDLE_VALUE) {
                    closeFn?.invoke(hFind)
                    radioOut.value?.let { CloseHandle(interpretCPointer(it.rawValue)) }
                    true
                } else {
                    false
                }
            }
        }
    }

    override suspend fun getDevices(): List<BluetoothDeviceInfo> {
        ensureLibrariesLoaded()
        return KNodeIoDispatcher.shared.run {
            enumerateDevicesInternal(issueInquiry = false)
        }
    }

    override suspend fun scanDevices(options: BluetoothRequestOptions): List<BluetoothDeviceInfo> {
        ensureLibrariesLoaded()
        if (!isSupported) {
            throw BluetoothException(
                BluetoothException.NOT_SUPPORTED_ERROR,
                "Bluetooth GATT APIs (BluetoothAPIs.dll / setupapi.dll) are unavailable."
            )
        }
        return KNodeIoDispatcher.shared.run {
            enumerateDevicesInternal(issueInquiry = true)
        }
    }

    override suspend fun connect(deviceId: String): BluetoothDeviceInfo {
        ensureLibrariesLoaded()
        if (!isSupported) {
            throw BluetoothException(
                BluetoothException.NOT_SUPPORTED_ERROR,
                "Bluetooth GATT APIs are unavailable on Windows."
            )
        }
        return KNodeIoDispatcher.shared.run {
            val existing = lock.withLock { activeSessions[deviceId] }
            if (existing != null) {
                val cached = lock.withLock { discoveredDevicesById[deviceId] }
                if (cached != null) return@run cached.copy(connected = true)
            }

            if (lock.withLock { devicePathsById[deviceId] } == null) {
                enumerateDevicesInternal(issueInquiry = false)
            }
            val devicePath = lock.withLock { devicePathsById[deviceId] }
                ?: throw BluetoothException(
                    BluetoothException.NOT_FOUND_ERROR,
                    "BLE GATT interface path not found for Bluetooth device '$deviceId'. Ensure the BLE device is paired."
                )

            val hDevice = openDeviceHandle(devicePath)
                ?: throw BluetoothException(
                    BluetoothException.NETWORK_ERROR,
                    "CreateFileW failed for BLE device '$deviceId' (Win32 error=${GetLastError()})."
                )

            val session = ActiveGattSession(deviceId = deviceId, devicePath = devicePath, deviceHandle = hDevice)
            try {
                val services = populateSessionGattTree(session)
                val baseInfo = lock.withLock {
                    activeSessions[deviceId] = session
                    val existingInfo = discoveredDevicesById[deviceId] ?: BluetoothDeviceInfo(id = deviceId)
                    val updated = existingInfo.copy(connected = true, services = services)
                    discoveredDevicesById[deviceId] = updated
                    updated
                }
                baseInfo
            } catch (e: Throwable) {
                closeSessionHandles(session)
                throw e
            }
        }
    }

    override suspend fun disconnect(deviceId: String) {
        KNodeIoDispatcher.shared.run {
            val (session, regs) = lock.withLock {
                val removedSession = activeSessions.remove(deviceId)
                val matchingKeys = activeNotifications.keys.filter { it.startsWith("$deviceId|") }
                val removedRegs = matchingKeys.mapNotNull { activeNotifications.remove(it) }
                discoveredDevicesById[deviceId]?.let {
                    discoveredDevicesById[deviceId] = it.copy(connected = false)
                }
                removedSession to removedRegs
            }
            for (reg in regs) {
                unregisterNotificationHandle(reg)
            }
            if (session != null) {
                closeSessionHandles(session)
            }
        }
        val listener = lock.withLock { disconnectionListener }
        listener?.invoke(deviceId)
    }

    override suspend fun getPrimaryServices(deviceId: String, serviceUuid: String?): List<BluetoothGattServiceInfo> {
        val session = requireSession(deviceId)
        val cached = lock.withLock { discoveredDevicesById[deviceId]?.services } ?: emptyList()
        val list = if (cached.isNotEmpty()) cached else KNodeIoDispatcher.shared.run { populateSessionGattTree(session) }
        return if (serviceUuid == null) list else list.filter {
            BluetoothUuidNormalizer.canonicalUuidOrNull(it.uuid) == serviceUuid
        }
    }

    override suspend fun getCharacteristics(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String?
    ): List<BluetoothGattCharacteristicInfo> {
        val svc = getPrimaryServices(deviceId, serviceUuid).firstOrNull()
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Service '$serviceUuid' not found on '$deviceId'.")
        return if (characteristicUuid == null) svc.characteristics else svc.characteristics.filter {
            BluetoothUuidNormalizer.canonicalUuidOrNull(it.uuid) == characteristicUuid
        }
    }

    override suspend fun readCharacteristic(deviceId: String, serviceUuid: String, characteristicUuid: String): ByteArray {
        val session = requireSession(deviceId)
        val fn = lock.withLock { gattGetCharValueFn }
            ?: throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "BluetoothGATTGetCharacteristicValue unavailable.")
        val rawChar = resolveRawCharacteristic(session, serviceUuid, characteristicUuid)
        val targetHandle = resolveServiceOrDeviceHandle(session, serviceUuid)

        return KNodeIoDispatcher.shared.run {
            memScoped {
                val charBuf = allocArray<ByteVar>(SIZE_GATT_CHARACTERISTIC)
                rawChar.copyIntoPtr(charBuf)
                val requiredSize = alloc<UShortVar>()
                requiredSize.value = 0u

                val hrSize = fn(targetHandle, charBuf, 0u, null, requiredSize.ptr, BLUETOOTH_GATT_FLAG_NONE)
                if (hrSize != 0 && !isMoreDataHresult(hrSize)) {
                    throw BluetoothException(
                        BluetoothException.NETWORK_ERROR,
                        "BluetoothGATTGetCharacteristicValue size query failed (hr=0x${hrSize.toUInt().toString(16)})."
                    )
                }
                val allocBytes = maxOf(requiredSize.value.toInt(), 8)
                val valBuf = allocArray<ByteVar>(allocBytes)
                memset(valBuf, 0, allocBytes.convert())
                val hrRead = fn(targetHandle, charBuf, allocBytes.toUInt(), valBuf, requiredSize.ptr, BLUETOOTH_GATT_FLAG_NONE)
                if (hrRead != 0) {
                    throw BluetoothException(
                        BluetoothException.NETWORK_ERROR,
                        "BluetoothGATTGetCharacteristicValue failed (hr=0x${hrRead.toUInt().toString(16)})."
                    )
                }
                val dataSize = readUInt32LE(valBuf, 0).toInt().coerceIn(0, allocBytes - 4)
                ByteArray(dataSize) { idx -> valBuf[4 + idx] }
            }
        }
    }

    override suspend fun writeCharacteristic(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        value: ByteArray,
        withResponse: Boolean
    ) {
        val session = requireSession(deviceId)
        val fn = lock.withLock { gattSetCharValueFn }
            ?: throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "BluetoothGATTSetCharacteristicValue unavailable.")
        val rawChar = resolveRawCharacteristic(session, serviceUuid, characteristicUuid)
        val targetHandle = resolveServiceOrDeviceHandle(session, serviceUuid)
        val flags = if (withResponse) BLUETOOTH_GATT_FLAG_NONE else BLUETOOTH_GATT_FLAG_WRITE_WITHOUT_RESPONSE

        KNodeIoDispatcher.shared.run {
            memScoped {
                val charBuf = allocArray<ByteVar>(SIZE_GATT_CHARACTERISTIC)
                rawChar.copyIntoPtr(charBuf)
                val totalBytes = 4 + maxOf(1, value.size)
                val valBuf = allocArray<ByteVar>(totalBytes)
                memset(valBuf, 0, totalBytes.convert())
                writeUInt32LE(valBuf, 0, value.size.toUInt())
                for (i in value.indices) {
                    valBuf[4 + i] = value[i]
                }
                val hr = fn(targetHandle, charBuf, valBuf, 0uL, flags)
                if (hr != 0) {
                    throw BluetoothException(
                        BluetoothException.NETWORK_ERROR,
                        "BluetoothGATTSetCharacteristicValue failed (hr=0x${hr.toUInt().toString(16)})."
                    )
                }
            }
        }
    }

    override suspend fun readDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String
    ): ByteArray {
        val session = requireSession(deviceId)
        val fn = lock.withLock { gattGetDescValueFn }
            ?: throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "BluetoothGATTGetDescriptorValue unavailable.")
        val rawDesc = resolveRawDescriptor(session, serviceUuid, characteristicUuid, descriptorUuid)
        val targetHandle = resolveServiceOrDeviceHandle(session, serviceUuid)

        return KNodeIoDispatcher.shared.run {
            memScoped {
                val descBuf = allocArray<ByteVar>(SIZE_GATT_DESCRIPTOR)
                rawDesc.copyIntoPtr(descBuf)
                val requiredSize = alloc<UShortVar>()
                requiredSize.value = 0u
                val hrSize = fn(targetHandle, descBuf, 0u, null, requiredSize.ptr, BLUETOOTH_GATT_FLAG_NONE)
                if (hrSize != 0 && !isMoreDataHresult(hrSize)) {
                    throw BluetoothException(
                        BluetoothException.NETWORK_ERROR,
                        "BluetoothGATTGetDescriptorValue size query failed (hr=0x${hrSize.toUInt().toString(16)})."
                    )
                }
                val allocBytes = maxOf(requiredSize.value.toInt(), SIZE_GATT_DESCRIPTOR_VALUE_HEADER + 4)
                val valBuf = allocArray<ByteVar>(allocBytes)
                memset(valBuf, 0, allocBytes.convert())
                val hrRead = fn(targetHandle, descBuf, allocBytes.toUInt(), valBuf, requiredSize.ptr, BLUETOOTH_GATT_FLAG_NONE)
                if (hrRead != 0) {
                    throw BluetoothException(
                        BluetoothException.NETWORK_ERROR,
                        "BluetoothGATTGetDescriptorValue failed (hr=0x${hrRead.toUInt().toString(16)})."
                    )
                }
                val descType = readUInt32LE(valBuf, 0).toInt()
                if (descType == 2) {
                    val notify = if (valBuf[24].toInt() != 0) 0x01 else 0x00
                    val indicate = if (valBuf[25].toInt() != 0) 0x02 else 0x00
                    byteArrayOf((notify or indicate).toByte(), 0x00)
                } else {
                    val dataSize = readUInt32LE(valBuf, 72).toInt().coerceIn(0, allocBytes - 76)
                    ByteArray(dataSize) { idx -> valBuf[76 + idx] }
                }
            }
        }
    }

    override suspend fun writeDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String,
        value: ByteArray
    ) {
        val session = requireSession(deviceId)
        val fn = lock.withLock { gattSetDescValueFn }
            ?: throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "BluetoothGATTSetDescriptorValue unavailable.")
        val rawDesc = resolveRawDescriptor(session, serviceUuid, characteristicUuid, descriptorUuid)
        val targetHandle = resolveServiceOrDeviceHandle(session, serviceUuid)

        KNodeIoDispatcher.shared.run {
            memScoped {
                val descBuf = allocArray<ByteVar>(SIZE_GATT_DESCRIPTOR)
                rawDesc.copyIntoPtr(descBuf)
                val descType = readUInt32LE(descBuf, 4).toInt()
                val allocBytes = SIZE_GATT_DESCRIPTOR_VALUE_HEADER + maxOf(1, value.size)
                val valBuf = allocArray<ByteVar>(allocBytes)
                memset(valBuf, 0, allocBytes.convert())
                // Copy DescriptorType (4 bytes at +4) and DescriptorUuid (20 bytes at +8) into valBuf[0..23]
                writeUInt32LE(valBuf, 0, descType.toUInt())
                for (i in 0 until 20) {
                    valBuf[4 + i] = descBuf[8 + i]
                }
                if (descType == 2) {
                    val bits = value.firstOrNull()?.toInt() ?: 0
                    valBuf[24] = if ((bits and 0x01) != 0) 1 else 0
                    valBuf[25] = if ((bits and 0x02) != 0) 1 else 0
                } else {
                    writeUInt32LE(valBuf, 72, value.size.toUInt())
                    for (i in value.indices) {
                        valBuf[76 + i] = value[i]
                    }
                }
                val hr = fn(targetHandle, descBuf, valBuf, BLUETOOTH_GATT_FLAG_NONE)
                if (hr != 0) {
                    throw BluetoothException(
                        BluetoothException.NETWORK_ERROR,
                        "BluetoothGATTSetDescriptorValue failed (hr=0x${hr.toUInt().toString(16)})."
                    )
                }
            }
        }
    }

    override suspend fun startNotifications(deviceId: String, serviceUuid: String, characteristicUuid: String) {
        val session = requireSession(deviceId)
        val regFn = lock.withLock { gattRegisterEventFn }
            ?: throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "BluetoothGATTRegisterEvent unavailable.")
        val rawChar = resolveRawCharacteristic(session, serviceUuid, characteristicUuid)
        val targetHandle = resolveServiceOrDeviceHandle(session, serviceUuid)
        val key = "$deviceId|$serviceUuid|$characteristicUuid"

        val already = lock.withLock { key in activeNotifications }
        if (already) return

        val reg = GattNotificationRegistration(this, deviceId, serviceUuid, characteristicUuid)
        val stableRef = StableRef.create(reg)
        reg.stableRef = stableRef

        val registered = KNodeIoDispatcher.shared.run {
            memScoped {
                // BLUETOOTH_GATT_VALUE_CHANGED_EVENT_REGISTRATION: USHORT NumCharacteristics (2 + 2 pad) + BTH_LE_GATT_CHARACTERISTIC (36) = 40 bytes
                val paramBuf = allocArray<ByteVar>(40)
                memset(paramBuf, 0, 40u)
                writeUInt16LE(paramBuf, 0, 1u)
                for (i in 0 until SIZE_GATT_CHARACTERISTIC) {
                    paramBuf[4 + i] = rawChar[i]
                }
                val eventHandleOut = alloc<COpaquePointerVar>()
                eventHandleOut.value = null
                val hr = regFn(
                    targetHandle,
                    0, // CharacteristicValueChangedEvent
                    paramBuf,
                    GATT_EVENT_CALLBACK,
                    stableRef.asCPointer(),
                    eventHandleOut.ptr,
                    BLUETOOTH_GATT_FLAG_NONE
                )
                if (hr != 0) {
                    throw BluetoothException(
                        BluetoothException.NETWORK_ERROR,
                        "BluetoothGATTRegisterEvent failed (hr=0x${hr.toUInt().toString(16)})."
                    )
                }
                eventHandleOut.value
            }
        }
        reg.eventHandle = registered
        lock.withLock {
            activeNotifications[key] = reg
        }
    }

    override suspend fun stopNotifications(deviceId: String, serviceUuid: String, characteristicUuid: String) {
        val key = "$deviceId|$serviceUuid|$characteristicUuid"
        val reg = lock.withLock { activeNotifications.remove(key) } ?: return
        KNodeIoDispatcher.shared.run {
            unregisterNotificationHandle(reg)
        }
    }

    override fun setCharacteristicNotificationListener(
        listener: ((deviceId: String, serviceUuid: String, characteristicUuid: String, value: ByteArray) -> Unit)?
    ) {
        lock.withLock {
            notificationListener = listener
        }
    }

    override fun setDisconnectionListener(listener: ((deviceId: String) -> Unit)?) {
        lock.withLock {
            disconnectionListener = listener
        }
    }

    override fun dispose() {
        val (sessions, regs, mods) = lock.withLock {
            notificationListener = null
            disconnectionListener = null
            val sList = activeSessions.values.toList()
            activeSessions.clear()
            val rList = activeNotifications.values.toList()
            activeNotifications.clear()
            discoveredDevicesById.clear()
            devicePathsById.clear()
            val mList = listOfNotNull(bthPropsModule, bthApisModule, setupApiModule)
            bthPropsModule = null
            bthApisModule = null
            setupApiModule = null
            loaded = false
            findFirstRadioFn = null
            findRadioCloseFn = null
            findFirstDeviceFn = null
            findNextDeviceFn = null
            findDeviceCloseFn = null
            gattGetServicesFn = null
            gattGetCharacteristicsFn = null
            gattGetDescriptorsFn = null
            gattGetCharValueFn = null
            gattSetCharValueFn = null
            gattGetDescValueFn = null
            gattSetDescValueFn = null
            gattRegisterEventFn = null
            gattUnregisterEventFn = null
            setupDiGetClassDevsWFn = null
            setupDiEnumDeviceInterfacesFn = null
            setupDiGetDeviceInterfaceDetailWFn = null
            setupDiGetDeviceInstanceIdWFn = null
            setupDiGetDeviceRegistryPropertyWFn = null
            setupDiDestroyDeviceInfoListFn = null
            Triple(sList, rList, mList)
        }
        for (reg in regs) {
            unregisterNotificationHandle(reg)
        }
        for (s in sessions) {
            closeSessionHandles(s)
        }
        for (m in mods) {
            FreeLibrary(m)
        }
    }

    private fun dispatchNotification(reg: GattNotificationRegistration, value: ByteArray) {
        val listener = lock.withLock { notificationListener }
        listener?.invoke(reg.deviceId, reg.serviceUuid, reg.characteristicUuid, value)
    }

    private fun unregisterNotificationHandle(reg: GattNotificationRegistration) {
        val hEvent = reg.eventHandle
        reg.eventHandle = null
        if (hEvent != null) {
            lock.withLock { gattUnregisterEventFn }?.invoke(hEvent, BLUETOOTH_GATT_FLAG_NONE)
        }
        reg.stableRef?.dispose()
        reg.stableRef = null
    }

    private fun closeSessionHandles(session: ActiveGattSession) {
        for (h in session.serviceHandlesByUuid.values) {
            if (h != session.deviceHandle) {
                CloseHandle(h)
            }
        }
        session.serviceHandlesByUuid.clear()
        CloseHandle(session.deviceHandle)
    }

    private fun requireSession(deviceId: String): ActiveGattSession = lock.withLock {
        activeSessions[deviceId]
            ?: throw BluetoothException(BluetoothException.INVALID_STATE_ERROR, "Bluetooth device '$deviceId' is not connected.")
    }

    private fun resolveRawCharacteristic(
        session: ActiveGattSession,
        serviceUuid: String,
        characteristicUuid: String
    ): ByteArray {
        val key = "${serviceUuid.lowercase()}|${characteristicUuid.lowercase()}"
        return lock.withLock { session.rawCharsByKey[key] }
            ?: throw BluetoothException(
                BluetoothException.NOT_FOUND_ERROR,
                "Characteristic '$characteristicUuid' not found in service '$serviceUuid'."
            )
    }

    private fun resolveRawDescriptor(
        session: ActiveGattSession,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String
    ): ByteArray {
        val key = "${serviceUuid.lowercase()}|${characteristicUuid.lowercase()}|${descriptorUuid.lowercase()}"
        return lock.withLock { session.rawDescsByKey[key] }
            ?: throw BluetoothException(
                BluetoothException.NOT_FOUND_ERROR,
                "Descriptor '$descriptorUuid' not found on characteristic '$characteristicUuid'."
            )
    }

    private fun resolveServiceOrDeviceHandle(session: ActiveGattSession, serviceUuid: String): HANDLE {
        return lock.withLock { session.serviceHandlesByUuid[serviceUuid.lowercase()] } ?: session.deviceHandle
    }

    private fun openDeviceHandle(path: String): HANDLE? = memScoped {
        val wPath = path.wcstr.getPointer(this)
        val h = CreateFileW(
            wPath,
            GENERIC_READ or GENERIC_WRITE.toUInt(),
            (FILE_SHARE_READ or FILE_SHARE_WRITE).toUInt(),
            null,
            OPEN_EXISTING.toUInt(),
            FILE_ATTRIBUTE_NORMAL.toUInt(),
            null
        )
        if (h == null || h == INVALID_HANDLE_VALUE) null else h
    }

    private fun enumerateDevicesInternal(issueInquiry: Boolean): List<BluetoothDeviceInfo> {
        val outById = LinkedHashMap<String, BluetoothDeviceInfo>()
        val pathsById = LinkedHashMap<String, String>()

        enumerateBleInterfaceDevices(outById, pathsById)
        enumerateBthFindDevices(outById, issueInquiry)

        lock.withLock {
            discoveredDevicesById.clear()
            discoveredDevicesById.putAll(outById)
            devicePathsById.clear()
            devicePathsById.putAll(pathsById)
            for ((id, session) in activeSessions) {
                discoveredDevicesById[id]?.let {
                    val connectedSnapshot = it.copy(connected = true)
                    discoveredDevicesById[id] = connectedSnapshot
                    outById[id] = connectedSnapshot
                } ?: run {
                    val fallback = BluetoothDeviceInfo(id = id, connected = true)
                    outById[id] = fallback
                }
            }
        }
        return outById.values.toList()
    }

    private fun enumerateBleInterfaceDevices(
        outById: MutableMap<String, BluetoothDeviceInfo>,
        pathsById: MutableMap<String, String>
    ) {
        val (getClassDevs, enumIf, getDetail, getInstId, getProp, destroyList) = lock.withLock {
            SetupApiFns(
                setupDiGetClassDevsWFn,
                setupDiEnumDeviceInterfacesFn,
                setupDiGetDeviceInterfaceDetailWFn,
                setupDiGetDeviceInstanceIdWFn,
                setupDiGetDeviceRegistryPropertyWFn,
                setupDiDestroyDeviceInfoListFn
            )
        }
        if (getClassDevs == null || enumIf == null || getDetail == null || destroyList == null) return

        memScoped {
            val bleGuid = allocArray<ByteVar>(16)
            writeGuidBytes(bleGuid, GUID_BLUETOOTHLE_DEVICE_INTERFACE_BYTES)
            val hDevInfo = getClassDevs(bleGuid, null, null, DIGCF_PRESENT or DIGCF_DEVICEINTERFACE)
                ?: return
            if (hDevInfo == INVALID_HANDLE_VALUE) return
            try {
                val ifData = allocArray<ByteVar>(32)
                val devInfoData = allocArray<ByteVar>(32)
                val idBuf = allocArray<WCHARVar>(512)
                val propBuf = allocArray<ByteVar>(1024)
                val reqSize = alloc<UIntVar>()
                var index = 0u
                while (true) {
                    memset(ifData, 0, 32u)
                    writeUInt32LE(ifData, 0, 32u)
                    if (enumIf(hDevInfo, null, bleGuid, index, ifData) == 0) break
                    index++

                    reqSize.value = 0u
                    memset(devInfoData, 0, 32u)
                    writeUInt32LE(devInfoData, 0, 32u)
                    getDetail(hDevInfo, ifData, null, 0u, reqSize.ptr, null)
                    val detailSize = reqSize.value.toInt()
                    if (detailSize <= 8) continue
                    val detailBuf = allocArray<ByteVar>(detailSize)
                    memset(detailBuf, 0, detailSize.convert())
                    writeUInt32LE(detailBuf, 0, 8u) // sizeof(SP_DEVICE_INTERFACE_DETAIL_DATA_W) on x64
                    if (getDetail(hDevInfo, ifData, detailBuf, detailSize.toUInt(), null, devInfoData) == 0) continue

                    val devicePath = (detailBuf + 4)!!.reinterpret<WCHARVar>().toKStringFromUtf16()
                    var instanceId = ""
                    if (getInstId != null) {
                        memset(idBuf, 0, (512 * 2).convert())
                        if (getInstId(hDevInfo, devInfoData, idBuf, 512u, null) != 0) {
                            instanceId = idBuf.toKStringFromUtf16()
                        }
                    }
                    val mac = extractMacFromString(instanceId) ?: extractMacFromString(devicePath)
                    val devId = mac ?: instanceId.ifBlank { devicePath }
                    val friendlyName = readSetupProp(getProp, hDevInfo, devInfoData, SPDRP_FRIENDLYNAME, propBuf)
                        ?: readSetupProp(getProp, hDevInfo, devInfoData, SPDRP_DEVICEDESC, propBuf)
                    pathsById[devId] = devicePath
                    outById[devId] = BluetoothDeviceInfo(
                        id = devId,
                        name = friendlyName,
                        address = mac,
                        paired = true
                    )
                }
            } finally {
                destroyList(hDevInfo)
            }
        }
    }

    private fun enumerateBthFindDevices(
        outById: MutableMap<String, BluetoothDeviceInfo>,
        issueInquiry: Boolean
    ) {
        val (firstFn, nextFn, closeFn) = lock.withLock {
            Triple(findFirstDeviceFn, findNextDeviceFn, findDeviceCloseFn)
        }
        if (firstFn == null || closeFn == null) return

        memScoped {
            val searchParams = allocArray<ByteVar>(40)
            memset(searchParams, 0, 40u)
            writeUInt32LE(searchParams, 0, 40u) // dwSize
            writeUInt32LE(searchParams, 4, 1u) // fReturnAuthenticated
            writeUInt32LE(searchParams, 8, 1u) // fReturnRemembered
            writeUInt32LE(searchParams, 12, if (issueInquiry) 1u else 0u) // fReturnUnknown
            writeUInt32LE(searchParams, 16, 1u) // fReturnConnected
            writeUInt32LE(searchParams, 20, if (issueInquiry) 1u else 0u) // fIssueInquiry
            searchParams[24] = if (issueInquiry) 2 else 0 // cTimeoutMultiplier

            val devInfo = allocArray<ByteVar>(560)
            memset(devInfo, 0, 560u)
            writeUInt32LE(devInfo, 0, 560u)

            val hFind = firstFn(searchParams, devInfo)
            if (hFind == null || hFind == INVALID_HANDLE_VALUE) return
            try {
                while (true) {
                    val mac = formatMacLE(devInfo, 8)
                    val connected = readUInt32LE(devInfo, 20) != 0u
                    val remembered = readUInt32LE(devInfo, 24) != 0u
                    val authenticated = readUInt32LE(devInfo, 28) != 0u
                    val name = (devInfo + 64)!!.reinterpret<WCHARVar>().toKStringFromUtf16().trim().ifEmpty { null }
                    val existing = outById[mac]
                    if (existing != null) {
                        outById[mac] = existing.copy(
                            name = existing.name ?: name,
                            connected = existing.connected || connected,
                            paired = existing.paired || remembered || authenticated
                        )
                    } else {
                        outById[mac] = BluetoothDeviceInfo(
                            id = mac,
                            name = name,
                            address = mac,
                            connected = connected,
                            paired = remembered || authenticated
                        )
                    }
                    memset(devInfo, 0, 560u)
                    writeUInt32LE(devInfo, 0, 560u)
                    if (nextFn == null || nextFn(hFind, devInfo) == 0) break
                }
            } finally {
                closeFn(hFind)
            }
        }
    }

    private fun populateSessionGattTree(session: ActiveGattSession): List<BluetoothGattServiceInfo> {
        val getServicesFn = lock.withLock { gattGetServicesFn } ?: return emptyList()
        val getCharsFn = lock.withLock { gattGetCharacteristicsFn }
        val getDescsFn = lock.withLock { gattGetDescriptorsFn }

        return memScoped {
            val svcCountOut = alloc<UShortVar>()
            svcCountOut.value = 0u
            val hrCount = getServicesFn(session.deviceHandle, 0u, null, svcCountOut.ptr, BLUETOOTH_GATT_FLAG_NONE)
            val svcCount = svcCountOut.value.toInt()
            if (svcCount <= 0 || (hrCount != 0 && !isMoreDataHresult(hrCount))) {
                return@memScoped emptyList()
            }
            val svcBuf = allocArray<ByteVar>(svcCount * SIZE_GATT_SERVICE)
            memset(svcBuf, 0, (svcCount * SIZE_GATT_SERVICE).convert())
            val hrList = getServicesFn(session.deviceHandle, svcCount.toUShort(), svcBuf, svcCountOut.ptr, BLUETOOTH_GATT_FLAG_NONE)
            if (hrList != 0) {
                throw BluetoothException(
                    BluetoothException.NETWORK_ERROR,
                    "BluetoothGATTGetServices failed (hr=0x${hrList.toUInt().toString(16)})."
                )
            }

            val actualSvcCount = svcCountOut.value.toInt().coerceAtMost(svcCount)
            val servicesOut = ArrayList<BluetoothGattServiceInfo>(actualSvcCount)

            for (sIdx in 0 until actualSvcCount) {
                val sOff = sIdx * SIZE_GATT_SERVICE
                val rawSvc = ByteArray(SIZE_GATT_SERVICE) { svcBuf[sOff + it] }
                val svcUuid = decodeBthLeUuid(svcBuf, sOff)
                val svcCanon = svcUuid.lowercase()
                lock.withLock { session.rawServicesByUuid[svcCanon] = rawSvc }

                val svcHandle = resolveServiceInterfaceHandle(session, svcUuid) ?: session.deviceHandle
                if (svcHandle != session.deviceHandle) {
                    lock.withLock { session.serviceHandlesByUuid[svcCanon] = svcHandle }
                }

                val charsOut = ArrayList<BluetoothGattCharacteristicInfo>()
                if (getCharsFn != null) {
                    val charCountOut = alloc<UShortVar>()
                    charCountOut.value = 0u
                    val svcPtr = (svcBuf + sOff)!!
                    val hrCharCount = getCharsFn(svcHandle, svcPtr, 0u, null, charCountOut.ptr, BLUETOOTH_GATT_FLAG_NONE)
                    val charCount = charCountOut.value.toInt()
                    if (charCount > 0 && (hrCharCount == 0 || isMoreDataHresult(hrCharCount))) {
                        val charBuf = allocArray<ByteVar>(charCount * SIZE_GATT_CHARACTERISTIC)
                        memset(charBuf, 0, (charCount * SIZE_GATT_CHARACTERISTIC).convert())
                        if (getCharsFn(svcHandle, svcPtr, charCount.toUShort(), charBuf, charCountOut.ptr, BLUETOOTH_GATT_FLAG_NONE) == 0) {
                            val actualChars = charCountOut.value.toInt().coerceAtMost(charCount)
                            for (cIdx in 0 until actualChars) {
                                val cOff = cIdx * SIZE_GATT_CHARACTERISTIC
                                val rawChar = ByteArray(SIZE_GATT_CHARACTERISTIC) { charBuf[cOff + it] }
                                val charUuid = decodeBthLeUuid(charBuf, cOff + 4)
                                val charCanon = charUuid.lowercase()
                                lock.withLock { session.rawCharsByKey["$svcCanon|$charCanon"] = rawChar }

                                val props = BluetoothCharacteristicProperties(
                                    broadcast = charBuf[cOff + 28].toInt() != 0,
                                    read = charBuf[cOff + 29].toInt() != 0,
                                    write = charBuf[cOff + 30].toInt() != 0,
                                    writeWithoutResponse = charBuf[cOff + 31].toInt() != 0,
                                    authenticatedSignedWrites = charBuf[cOff + 32].toInt() != 0,
                                    notify = charBuf[cOff + 33].toInt() != 0,
                                    indicate = charBuf[cOff + 34].toInt() != 0,
                                    writableAuxiliaries = charBuf[cOff + 35].toInt() != 0
                                )

                                val descsOut = ArrayList<BluetoothGattDescriptorInfo>()
                                if (getDescsFn != null) {
                                    val descCountOut = alloc<UShortVar>()
                                    descCountOut.value = 0u
                                    val charPtr = (charBuf + cOff)!!
                                    val hrDescCount = getDescsFn(svcHandle, charPtr, 0u, null, descCountOut.ptr, BLUETOOTH_GATT_FLAG_NONE)
                                    val descCount = descCountOut.value.toInt()
                                    if (descCount > 0 && (hrDescCount == 0 || isMoreDataHresult(hrDescCount))) {
                                        val descBuf = allocArray<ByteVar>(descCount * SIZE_GATT_DESCRIPTOR)
                                        memset(descBuf, 0, (descCount * SIZE_GATT_DESCRIPTOR).convert())
                                        if (getDescsFn(svcHandle, charPtr, descCount.toUShort(), descBuf, descCountOut.ptr, BLUETOOTH_GATT_FLAG_NONE) == 0) {
                                            val actualDescs = descCountOut.value.toInt().coerceAtMost(descCount)
                                            for (dIdx in 0 until actualDescs) {
                                                val dOff = dIdx * SIZE_GATT_DESCRIPTOR
                                                val rawDesc = ByteArray(SIZE_GATT_DESCRIPTOR) { descBuf[dOff + it] }
                                                val descUuid = decodeBthLeUuid(descBuf, dOff + 8)
                                                val descCanon = descUuid.lowercase()
                                                lock.withLock {
                                                    session.rawDescsByKey["$svcCanon|$charCanon|$descCanon"] = rawDesc
                                                }
                                                descsOut.add(BluetoothGattDescriptorInfo(uuid = descUuid))
                                            }
                                        }
                                    }
                                }

                                charsOut.add(
                                    BluetoothGattCharacteristicInfo(
                                        uuid = charUuid,
                                        serviceUuid = svcUuid,
                                        properties = props,
                                        descriptors = descsOut
                                    )
                                )
                            }
                        }
                    }
                }

                servicesOut.add(
                    BluetoothGattServiceInfo(
                        uuid = svcUuid,
                        isPrimary = true,
                        characteristics = charsOut
                    )
                )
            }

            servicesOut
        }
    }

    private fun resolveServiceInterfaceHandle(session: ActiveGattSession, serviceUuid: String): HANDLE? {
        val (getClassDevs, enumIf, getDetail, _, _, destroyList) = lock.withLock {
            SetupApiFns(
                setupDiGetClassDevsWFn,
                setupDiEnumDeviceInterfacesFn,
                setupDiGetDeviceInterfaceDetailWFn,
                setupDiGetDeviceInstanceIdWFn,
                setupDiGetDeviceRegistryPropertyWFn,
                setupDiDestroyDeviceInfoListFn
            )
        }
        if (getClassDevs == null || enumIf == null || getDetail == null || destroyList == null) return null
        val guidBytes = uuidStringToGuidBytes(serviceUuid) ?: return null
        val macHex = session.deviceId.replace(":", "").lowercase()

        return memScoped {
            val svcGuid = allocArray<ByteVar>(16)
            writeGuidBytes(svcGuid, guidBytes)
            val hDevInfo = getClassDevs(svcGuid, null, null, DIGCF_PRESENT or DIGCF_DEVICEINTERFACE)
                ?: return@memScoped null
            if (hDevInfo == INVALID_HANDLE_VALUE) return@memScoped null
            try {
                val ifData = allocArray<ByteVar>(32)
                val reqSize = alloc<UIntVar>()
                var index = 0u
                while (true) {
                    memset(ifData, 0, 32u)
                    writeUInt32LE(ifData, 0, 32u)
                    if (enumIf(hDevInfo, null, svcGuid, index, ifData) == 0) break
                    index++
                    reqSize.value = 0u
                    getDetail(hDevInfo, ifData, null, 0u, reqSize.ptr, null)
                    val detailSize = reqSize.value.toInt()
                    if (detailSize <= 8) continue
                    val detailBuf = allocArray<ByteVar>(detailSize)
                    memset(detailBuf, 0, detailSize.convert())
                    writeUInt32LE(detailBuf, 0, 8u)
                    if (getDetail(hDevInfo, ifData, detailBuf, detailSize.toUInt(), null, null) == 0) continue
                    val path = (detailBuf + 4)!!.reinterpret<WCHARVar>().toKStringFromUtf16()
                    if (macHex.length == 12 && path.lowercase().contains(macHex)) {
                        val h = openDeviceHandle(path)
                        if (h != null) return@memScoped h
                    }
                }
                null
            } finally {
                destroyList(hDevInfo)
            }
        }
    }

    private fun readSetupProp(
        fn: CPointer<CFunction<(HANDLE?, CPointer<ByteVar>, UInt, CPointer<UIntVar>?, CPointer<ByteVar>?, UInt, CPointer<UIntVar>?) -> Int>>?,
        hDevInfo: HANDLE,
        devInfoData: CPointer<ByteVar>,
        propCode: UInt,
        propBuf: CPointer<ByteVar>
    ): String? {
        if (fn == null) return null
        memset(propBuf, 0, 1024u)
        if (fn(hDevInfo, devInfoData, propCode, null, propBuf, 1022u, null) == 0) return null
        return propBuf.reinterpret<UShortVar>().toKStringFromUtf16().trim().ifEmpty { null }
    }

    private data class SetupApiFns(
        val getClassDevs: CPointer<CFunction<(COpaquePointer?, CPointer<UShortVar>?, HANDLE?, UInt) -> HANDLE?>>?,
        val enumIf: CPointer<CFunction<(HANDLE?, COpaquePointer?, COpaquePointer, UInt, CPointer<ByteVar>) -> Int>>?,
        val getDetail: CPointer<CFunction<(HANDLE?, CPointer<ByteVar>, CPointer<ByteVar>?, UInt, CPointer<UIntVar>?, CPointer<ByteVar>?) -> Int>>?,
        val getInstId: CPointer<CFunction<(HANDLE?, CPointer<ByteVar>, CPointer<WCHARVar>?, UInt, CPointer<UIntVar>?) -> Int>>?,
        val getProp: CPointer<CFunction<(HANDLE?, CPointer<ByteVar>, UInt, CPointer<UIntVar>?, CPointer<ByteVar>?, UInt, CPointer<UIntVar>?) -> Int>>?,
        val destroyList: CPointer<CFunction<(HANDLE?) -> Int>>?
    )

    private companion object {
        const val DIGCF_PRESENT: UInt = 0x00000002u
        const val DIGCF_DEVICEINTERFACE: UInt = 0x00000010u
        const val SPDRP_DEVICEDESC: UInt = 0x00000000u
        const val SPDRP_FRIENDLYNAME: UInt = 0x0000000Cu

        const val BLUETOOTH_GATT_FLAG_NONE: UInt = 0x00000000u
        const val BLUETOOTH_GATT_FLAG_WRITE_WITHOUT_RESPONSE: UInt = 0x00000020u

        const val SIZE_GATT_SERVICE: Int = 24
        const val SIZE_GATT_CHARACTERISTIC: Int = 36
        const val SIZE_GATT_DESCRIPTOR: Int = 32
        const val SIZE_GATT_DESCRIPTOR_VALUE_HEADER: Int = 76

        // {781aee18-7733-4ce4-add0-91f41c67b592}
        val GUID_BLUETOOTHLE_DEVICE_INTERFACE_BYTES = byteArrayOf(
            0x18, 0xEE.toByte(), 0x1A, 0x78,
            0x33, 0x77,
            0xE4.toByte(), 0x4C,
            0xAD.toByte(), 0xD0.toByte(),
            0x91.toByte(), 0xF4.toByte(), 0x1C, 0x67, 0xB5.toByte(), 0x92.toByte()
        )

        val MAC_UNDERSCORE_OR_HEX_REGEX = Regex("(?:DEV_|#)([0-9A-Fa-f]{12})(?:[#&_\\\\]|$)")

        val GATT_EVENT_CALLBACK = staticCFunction { eventType: Int, eventOutParameter: COpaquePointer?, context: COpaquePointer? ->
            if (eventType != 0 || eventOutParameter == null || context == null) return@staticCFunction
            val reg = context.asStableRef<GattNotificationRegistration>().get()
            val eventPtr = eventOutParameter.reinterpret<ByteVar>()
            val valuePtrLong = readUInt64LE(eventPtr, 16)
            if (valuePtrLong == 0L) return@staticCFunction
            val valuePtr = valuePtrLong.toCPointer<ByteVar>() ?: return@staticCFunction
            val dataSize = readUInt32LE(valuePtr, 0).toInt().coerceIn(0, 512)
            val bytes = ByteArray(dataSize) { idx -> valuePtr[4 + idx] }
            reg.provider.dispatchNotification(reg, bytes)
        }

        private operator fun CPointer<ByteVar>.plus(offset: Int): CPointer<ByteVar>? =
            interpretCPointer(this.rawValue + offset.toLong())

        private fun isMoreDataHresult(hr: Int): Boolean =
            hr == 234 || hr == 0x800700EA.toInt()

        private fun ByteArray.copyIntoPtr(dst: CPointer<ByteVar>) {
            for (i in indices) {
                dst[i] = this[i]
            }
        }

        private fun writeGuidBytes(dst: CPointer<ByteVar>, bytes: ByteArray) {
            for (i in 0 until 16) {
                dst[i] = bytes[i]
            }
        }

        private fun writeUInt16LE(buf: CPointer<ByteVar>, offset: Int, value: UShort) {
            val v = value.toInt()
            buf[offset] = (v and 0xFF).toByte()
            buf[offset + 1] = ((v ushr 8) and 0xFF).toByte()
        }

        private fun writeUInt32LE(buf: CPointer<ByteVar>, offset: Int, value: UInt) {
            val v = value.toInt()
            buf[offset] = (v and 0xFF).toByte()
            buf[offset + 1] = ((v ushr 8) and 0xFF).toByte()
            buf[offset + 2] = ((v ushr 16) and 0xFF).toByte()
            buf[offset + 3] = ((v ushr 24) and 0xFF).toByte()
        }

        private fun readUInt16LE(buf: CPointer<ByteVar>, offset: Int): Int =
            (buf[offset].toInt() and 0xFF) or ((buf[offset + 1].toInt() and 0xFF) shl 8)

        private fun readUInt32LE(buf: CPointer<ByteVar>, offset: Int): UInt =
            ((buf[offset].toInt() and 0xFF) or
                ((buf[offset + 1].toInt() and 0xFF) shl 8) or
                ((buf[offset + 2].toInt() and 0xFF) shl 16) or
                ((buf[offset + 3].toInt() and 0xFF) shl 24)).toUInt()

        private fun readUInt64LE(buf: CPointer<ByteVar>, offset: Int): Long {
            var acc = 0L
            for (i in 0 until 8) {
                acc = acc or ((buf[offset + i].toLong() and 0xFFL) shl (8 * i))
            }
            return acc
        }

        private fun decodeBthLeUuid(buf: CPointer<ByteVar>, offset: Int): String {
            val isShort = buf[offset].toInt() != 0
            return if (isShort) {
                val shortUuid = readUInt16LE(buf, offset + 4)
                val hex = shortUuid.toString(16).padStart(4, '0')
                "0000$hex-0000-1000-8000-00805f9b34fb"
            } else {
                val d1 = readUInt32LE(buf, offset + 4).toString(16).padStart(8, '0')
                val d2 = readUInt16LE(buf, offset + 8).toString(16).padStart(4, '0')
                val d3 = readUInt16LE(buf, offset + 10).toString(16).padStart(4, '0')
                val d4a = buildString {
                    append((buf[offset + 12].toInt() and 0xFF).toString(16).padStart(2, '0'))
                    append((buf[offset + 13].toInt() and 0xFF).toString(16).padStart(2, '0'))
                }
                val d4b = buildString {
                    for (i in 14 until 20) {
                        append((buf[offset + i].toInt() and 0xFF).toString(16).padStart(2, '0'))
                    }
                }
                "$d1-$d2-$d3-$d4a-$d4b".lowercase()
            }
        }

        private fun uuidStringToGuidBytes(uuid: String): ByteArray? {
            val clean = uuid.replace("-", "").trim()
            if (clean.length != 32) return null
            val bytes = ByteArray(16)
            // Data1 (LE 4 bytes)
            val d1 = clean.substring(0, 8).toULongOrNull(16) ?: return null
            bytes[0] = (d1 and 0xFFuL).toByte()
            bytes[1] = ((d1 shr 8) and 0xFFuL).toByte()
            bytes[2] = ((d1 shr 16) and 0xFFuL).toByte()
            bytes[3] = ((d1 shr 24) and 0xFFuL).toByte()
            // Data2 (LE 2 bytes)
            val d2 = clean.substring(8, 12).toIntOrNull(16) ?: return null
            bytes[4] = (d2 and 0xFF).toByte()
            bytes[5] = ((d2 ushr 8) and 0xFF).toByte()
            // Data3 (LE 2 bytes)
            val d3 = clean.substring(12, 16).toIntOrNull(16) ?: return null
            bytes[6] = (d3 and 0xFF).toByte()
            bytes[7] = ((d3 ushr 8) and 0xFF).toByte()
            // Data4 (BE 8 bytes)
            for (i in 0 until 8) {
                val b = clean.substring(16 + i * 2, 18 + i * 2).toIntOrNull(16) ?: return null
                bytes[8 + i] = b.toByte()
            }
            return bytes
        }

        private fun formatMacLE(buf: CPointer<ByteVar>, offset: Int): String =
            (5 downTo 0).joinToString(":") { i ->
                (buf[offset + i].toInt() and 0xFF).toString(16).padStart(2, '0').uppercase()
            }

        private fun extractMacFromString(text: String): String? {
            val hex = MAC_UNDERSCORE_OR_HEX_REGEX.find(text)?.groupValues?.get(1)?.uppercase() ?: return null
            return (0 until 12 step 2).joinToString(":") { hex.substring(it, it + 2) }
        }
    }
}

internal actual fun createPlatformBluetoothProvider(): BluetoothProvider = WindowsBluetoothProvider()
