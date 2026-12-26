@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.usb

import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.system.io.KNodeIoDispatcher
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.interpretCPointer
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.toKStringFromUtf16
import kotlinx.cinterop.value
import kotlinx.cinterop.wcstr
import platform.posix.memset
import platform.windows.CloseHandle
import platform.windows.CreateFileW
import platform.windows.ERROR_ACCESS_DENIED
import platform.windows.ERROR_SHARING_VIOLATION
import platform.windows.FILE_FLAG_OVERLAPPED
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
 * Windows (`mingwX64`) [UsbProvider] backed by `setupapi.dll` (`GUID_DEVINTERFACE_USB_DEVICE`
 * enumeration) and `winusb.dll` (`WinUsb_Initialize`, `WinUsb_Free`, `WinUsb_GetDescriptor`,
 * `WinUsb_QueryInterfaceSettings`, `WinUsb_QueryPipe`, `WinUsb_SetCurrentAlternateSetting`,
 * `WinUsb_GetAssociatedInterface`, `WinUsb_ControlTransfer`, `WinUsb_ReadPipe`,
 * `WinUsb_WritePipe`, `WinUsb_ResetPipe`). Devices bound to non-WinUSB kernel drivers fail
 * fast with `UsbException(UsbException.SECURITY_ERROR, ...)`.
 */
internal class WindowsUsbProvider : UsbProvider {
    override val backendId: String = "windows-setupapi-winusb"

    private class EnumeratedMeta(
        val info: UsbDeviceInfo,
        val devicePath: String?,
        val driverService: String?
    )

    private class OpenWinUsbSession(
        val deviceId: String,
        val baseInfo: UsbDeviceInfo,
        val deviceHandle: HANDLE,
        val rootWinUsbHandle: COpaquePointer,
        val claimedHandles: LinkedHashMap<Int, COpaquePointer> = LinkedHashMap(),
        val primaryInterfaceNumber: Int,
        val selectedAlternates: LinkedHashMap<Int, Int> = LinkedHashMap(),
        val endpointsByPipeId: LinkedHashMap<Int, Int> = LinkedHashMap() // pipeId -> interfaceNumber
    )

    private val lock = KNodePlatformLock()
    private var loaded: Boolean = false
    private var setupApiModule: CPointer<HINSTANCE__>? = null
    private var winUsbModule: CPointer<HINSTANCE__>? = null

    private var setupDiGetClassDevsWFn: CPointer<CFunction<(COpaquePointer?, CPointer<UShortVar>?, HANDLE?, UInt) -> HANDLE?>>? = null
    private var setupDiEnumDeviceInfoFn: CPointer<CFunction<(HANDLE?, UInt, CPointer<ByteVar>) -> Int>>? = null
    private var setupDiEnumDeviceInterfacesFn: CPointer<CFunction<(HANDLE?, COpaquePointer?, COpaquePointer, UInt, CPointer<ByteVar>) -> Int>>? = null
    private var setupDiGetDeviceInterfaceDetailWFn: CPointer<CFunction<(HANDLE?, CPointer<ByteVar>, CPointer<ByteVar>?, UInt, CPointer<UIntVar>?, CPointer<ByteVar>?) -> Int>>? = null
    private var setupDiGetDeviceInstanceIdWFn: CPointer<CFunction<(HANDLE?, CPointer<ByteVar>, CPointer<WCHARVar>?, UInt, CPointer<UIntVar>?) -> Int>>? = null
    private var setupDiGetDeviceRegistryPropertyWFn: CPointer<CFunction<(HANDLE?, CPointer<ByteVar>, UInt, CPointer<UIntVar>?, CPointer<ByteVar>?, UInt, CPointer<UIntVar>?) -> Int>>? = null
    private var setupDiDestroyDeviceInfoListFn: CPointer<CFunction<(HANDLE?) -> Int>>? = null

    private var winUsbInitFn: CPointer<CFunction<(HANDLE, CPointer<COpaquePointerVar>) -> Int>>? = null
    private var winUsbFreeFn: CPointer<CFunction<(COpaquePointer) -> Int>>? = null
    private var winUsbGetAssociatedInterfaceFn: CPointer<CFunction<(COpaquePointer, UByte, CPointer<COpaquePointerVar>) -> Int>>? = null
    private var winUsbGetDescriptorFn: CPointer<CFunction<(COpaquePointer, UByte, UByte, UShort, CPointer<ByteVar>?, UInt, CPointer<UIntVar>) -> Int>>? = null
    private var winUsbQueryInterfaceSettingsFn: CPointer<CFunction<(COpaquePointer, UByte, CPointer<ByteVar>) -> Int>>? = null
    private var winUsbSetCurrentAlternateSettingFn: CPointer<CFunction<(COpaquePointer, UByte) -> Int>>? = null
    private var winUsbQueryPipeFn: CPointer<CFunction<(COpaquePointer, UByte, UByte, CPointer<ByteVar>) -> Int>>? = null
    private var winUsbReadPipeFn: CPointer<CFunction<(COpaquePointer, UByte, CPointer<ByteVar>?, UInt, CPointer<UIntVar>?, COpaquePointer?) -> Int>>? = null
    private var winUsbWritePipeFn: CPointer<CFunction<(COpaquePointer, UByte, CPointer<ByteVar>?, UInt, CPointer<UIntVar>?, COpaquePointer?) -> Int>>? = null
    private var winUsbControlTransferFn: CPointer<CFunction<(COpaquePointer, ULong, CPointer<ByteVar>?, UInt, CPointer<UIntVar>?, COpaquePointer?) -> Int>>? = null
    private var winUsbResetPipeFn: CPointer<CFunction<(COpaquePointer, UByte) -> Int>>? = null

    private val cachedDevices = LinkedHashMap<String, EnumeratedMeta>()
    private val openSessions = LinkedHashMap<String, OpenWinUsbSession>()

    private var onConnectListener: ((UsbDeviceInfo) -> Unit)? = null
    private var onDisconnectListener: ((UsbDeviceInfo) -> Unit)? = null

    override val isSupported: Boolean
        get() {
            ensureLibrariesLoaded()
            return lock.withLock {
                setupDiGetClassDevsWFn != null &&
                    winUsbInitFn != null &&
                    winUsbControlTransferFn != null &&
                    winUsbReadPipeFn != null &&
                    winUsbWritePipeFn != null
            }
        }

    private fun ensureLibrariesLoaded() = lock.withLock {
        if (loaded) return@withLock
        loaded = true

        val setupMod = LoadLibraryA("setupapi.dll")
        setupApiModule = setupMod
        if (setupMod != null) {
            GetProcAddress(setupMod, "SetupDiGetClassDevsW")?.let { setupDiGetClassDevsWFn = interpretCPointer(it.rawValue) }
            GetProcAddress(setupMod, "SetupDiEnumDeviceInfo")?.let { setupDiEnumDeviceInfoFn = interpretCPointer(it.rawValue) }
            GetProcAddress(setupMod, "SetupDiEnumDeviceInterfaces")?.let { setupDiEnumDeviceInterfacesFn = interpretCPointer(it.rawValue) }
            GetProcAddress(setupMod, "SetupDiGetDeviceInterfaceDetailW")?.let { setupDiGetDeviceInterfaceDetailWFn = interpretCPointer(it.rawValue) }
            GetProcAddress(setupMod, "SetupDiGetDeviceInstanceIdW")?.let { setupDiGetDeviceInstanceIdWFn = interpretCPointer(it.rawValue) }
            GetProcAddress(setupMod, "SetupDiGetDeviceRegistryPropertyW")?.let { setupDiGetDeviceRegistryPropertyWFn = interpretCPointer(it.rawValue) }
            GetProcAddress(setupMod, "SetupDiDestroyDeviceInfoList")?.let { setupDiDestroyDeviceInfoListFn = interpretCPointer(it.rawValue) }
        }

        val wusbMod = LoadLibraryA("winusb.dll")
        winUsbModule = wusbMod
        if (wusbMod != null) {
            GetProcAddress(wusbMod, "WinUsb_Initialize")?.let { winUsbInitFn = interpretCPointer(it.rawValue) }
            GetProcAddress(wusbMod, "WinUsb_Free")?.let { winUsbFreeFn = interpretCPointer(it.rawValue) }
            GetProcAddress(wusbMod, "WinUsb_GetAssociatedInterface")?.let { winUsbGetAssociatedInterfaceFn = interpretCPointer(it.rawValue) }
            GetProcAddress(wusbMod, "WinUsb_GetDescriptor")?.let { winUsbGetDescriptorFn = interpretCPointer(it.rawValue) }
            GetProcAddress(wusbMod, "WinUsb_QueryInterfaceSettings")?.let { winUsbQueryInterfaceSettingsFn = interpretCPointer(it.rawValue) }
            GetProcAddress(wusbMod, "WinUsb_SetCurrentAlternateSetting")?.let { winUsbSetCurrentAlternateSettingFn = interpretCPointer(it.rawValue) }
            GetProcAddress(wusbMod, "WinUsb_QueryPipe")?.let { winUsbQueryPipeFn = interpretCPointer(it.rawValue) }
            GetProcAddress(wusbMod, "WinUsb_ReadPipe")?.let { winUsbReadPipeFn = interpretCPointer(it.rawValue) }
            GetProcAddress(wusbMod, "WinUsb_WritePipe")?.let { winUsbWritePipeFn = interpretCPointer(it.rawValue) }
            GetProcAddress(wusbMod, "WinUsb_ControlTransfer")?.let { winUsbControlTransferFn = interpretCPointer(it.rawValue) }
            GetProcAddress(wusbMod, "WinUsb_ResetPipe")?.let { winUsbResetPipeFn = interpretCPointer(it.rawValue) }
        }
    }

    override suspend fun getDevices(): List<UsbDeviceInfo> {
        ensureLibrariesLoaded()
        return KNodeIoDispatcher.shared.run {
            enumerateDevicesInternal()
        }
    }

    override suspend fun scanDevices(filters: List<UsbDeviceFilter>): List<UsbDeviceInfo> {
        ensureLibrariesLoaded()
        if (!isSupported) {
            throw UsbUnsupportedException("WinUSB APIs (winusb.dll / setupapi.dll) are unavailable.")
        }
        return getDevices()
    }

    override suspend fun open(deviceId: String): UsbDeviceInfo {
        ensureLibrariesLoaded()
        if (!isSupported) {
            throw UsbUnsupportedException("WinUSB APIs are unavailable.")
        }
        return KNodeIoDispatcher.shared.run {
            lock.withLock { openSessions[deviceId] }?.let { return@run buildSnapshot(it) }

            var meta = lock.withLock { cachedDevices[deviceId] }
            if (meta == null) {
                enumerateDevicesInternal()
                meta = lock.withLock { cachedDevices[deviceId] }
            }
            if (meta == null) {
                throw UsbException(UsbException.NOT_FOUND_ERROR, "USB device '$deviceId' not found.")
            }

            val devPath = meta.devicePath
            val driverSvc = meta.driverService
            if (devPath == null) {
                throw UsbException(
                    UsbException.SECURITY_ERROR,
                    "USB device '$deviceId' uses driver '${driverSvc ?: "unknown"}' without a WinUSB device interface."
                )
            }

            val hDevice = memScoped {
                val wPath = devPath.wcstr.getPointer(this)
                CreateFileW(
                    wPath,
                    GENERIC_READ or GENERIC_WRITE.toUInt(),
                    (FILE_SHARE_READ or FILE_SHARE_WRITE).toUInt(),
                    null,
                    OPEN_EXISTING.toUInt(),
                    FILE_FLAG_OVERLAPPED.toUInt(),
                    null
                )
            }
            if (hDevice == null || hDevice == INVALID_HANDLE_VALUE) {
                val err = GetLastError().toInt()
                if (err == ERROR_ACCESS_DENIED || err == ERROR_SHARING_VIOLATION ||
                    (driverSvc != null && !driverSvc.equals("WinUSB", ignoreCase = true))
                ) {
                    throw UsbException(
                        UsbException.SECURITY_ERROR,
                        "Cannot open WinUSB handle for '$deviceId' (driver='${driverSvc ?: "unknown"}', Win32 error=$err)."
                    )
                }
                throw UsbException(UsbException.NETWORK_ERROR, "CreateFileW failed for '$deviceId' (Win32 error=$err).")
            }

            val initFn = lock.withLock { winUsbInitFn }!!
            val hWinUsb = memScoped {
                val outHandle = alloc<COpaquePointerVar>()
                outHandle.value = null
                if (initFn(hDevice, outHandle.ptr) == 0 || outHandle.value == null) {
                    val err = GetLastError().toInt()
                    CloseHandle(hDevice)
                    throw UsbException(
                        UsbException.SECURITY_ERROR,
                        "WinUsb_Initialize failed for '$deviceId' (driver='${driverSvc ?: "unknown"}', Win32 error=$err). Device must use the WinUSB driver."
                    )
                }
                outHandle.value!!
            }

            val primaryIfaceNum = queryInterfaceNumber(hWinUsb, 0u) ?: 0
            val config = readWinUsbConfiguration(hWinUsb, meta.info)
            val session = OpenWinUsbSession(
                deviceId = deviceId,
                baseInfo = meta.info.copy(configuration = config, configurations = listOfNotNull(config)),
                deviceHandle = hDevice,
                rootWinUsbHandle = hWinUsb,
                primaryInterfaceNumber = primaryIfaceNum
            )
            lock.withLock {
                openSessions[deviceId] = session
            }
            buildSnapshot(session)
        }
    }

    override suspend fun close(deviceId: String) {
        val session = lock.withLock { openSessions.remove(deviceId) } ?: return
        KNodeIoDispatcher.shared.run {
            closeSessionHandles(session)
        }
    }

    override suspend fun selectConfiguration(deviceId: String, configurationValue: Int): UsbDeviceInfo {
        val session = requireSession(deviceId)
        val cfg = session.baseInfo.configurations.firstOrNull { it.configurationValue == configurationValue }
            ?: throw UsbException(UsbException.NOT_FOUND_ERROR, "Configuration $configurationValue not found on '$deviceId'.")
        return buildSnapshot(session).copy(configuration = cfg)
    }

    override suspend fun claimInterface(deviceId: String, interfaceNumber: Int): UsbDeviceInfo {
        val session = requireSession(deviceId)
        return KNodeIoDispatcher.shared.run {
            val existing = lock.withLock { session.claimedHandles[interfaceNumber] }
            if (existing != null) return@run buildSnapshot(session)

            val ifaceHandle: COpaquePointer = if (interfaceNumber == session.primaryInterfaceNumber) {
                session.rootWinUsbHandle
            } else {
                resolveAssociatedInterfaceHandle(session.rootWinUsbHandle, interfaceNumber)
                    ?: throw UsbException(
                        UsbException.NOT_FOUND_ERROR,
                        "Interface $interfaceNumber not found or could not be claimed on '$deviceId'."
                    )
            }
            val alt = lock.withLock { session.selectedAlternates[interfaceNumber] ?: 0 }
            val pipeIds = queryPipeIdsForHandle(ifaceHandle, alt.toUByte())
            lock.withLock {
                session.claimedHandles[interfaceNumber] = ifaceHandle
                for (pid in pipeIds) {
                    session.endpointsByPipeId[pid] = interfaceNumber
                }
            }
            buildSnapshot(session)
        }
    }

    override suspend fun releaseInterface(deviceId: String, interfaceNumber: Int): UsbDeviceInfo {
        val session = requireSession(deviceId)
        val freeFn = lock.withLock { winUsbFreeFn }
        val removed = lock.withLock {
            val h = session.claimedHandles.remove(interfaceNumber)
            val toDrop = session.endpointsByPipeId.filterValues { it == interfaceNumber }.keys.toList()
            for (k in toDrop) session.endpointsByPipeId.remove(k)
            h
        }
        if (removed != null && removed != session.rootWinUsbHandle) {
            KNodeIoDispatcher.shared.run {
                freeFn?.invoke(removed)
            }
        }
        return buildSnapshot(session)
    }

    override suspend fun selectAlternateInterface(
        deviceId: String,
        interfaceNumber: Int,
        alternateSetting: Int
    ): UsbDeviceInfo {
        val session = requireSession(deviceId)
        val ifaceHandle = lock.withLock { session.claimedHandles[interfaceNumber] }
            ?: throw UsbException(UsbException.INVALID_STATE_ERROR, "Interface $interfaceNumber is not claimed on '$deviceId'.")
        val setAltFn = lock.withLock { winUsbSetCurrentAlternateSettingFn }
            ?: throw UsbUnsupportedException("WinUsb_SetCurrentAlternateSetting unavailable.")

        return KNodeIoDispatcher.shared.run {
            if (setAltFn(ifaceHandle, alternateSetting.toUByte()) == 0) {
                throw UsbException(
                    UsbException.NETWORK_ERROR,
                    "WinUsb_SetCurrentAlternateSetting($alternateSetting) failed (Win32 error=${GetLastError()})."
                )
            }
            val pipeIds = queryPipeIdsForHandle(ifaceHandle, alternateSetting.toUByte())
            lock.withLock {
                session.selectedAlternates[interfaceNumber] = alternateSetting
                val stale = session.endpointsByPipeId.filterValues { it == interfaceNumber }.keys.toList()
                for (k in stale) session.endpointsByPipeId.remove(k)
                for (pid in pipeIds) session.endpointsByPipeId[pid] = interfaceNumber
            }
            buildSnapshot(session)
        }
    }

    override suspend fun controlTransferIn(
        deviceId: String,
        setup: UsbControlTransferParams,
        length: Int
    ): UsbTransferResult {
        setup.validate()
        if (length < 0 || length > 65535) {
            throw UsbException(UsbException.TYPE_ERROR, "Invalid controlTransferIn length $length.")
        }
        val session = requireSession(deviceId)
        val ctrlFn = lock.withLock { winUsbControlTransferFn }
            ?: throw UsbUnsupportedException("WinUsb_ControlTransfer unavailable.")

        val bmReqType = setup.toBmRequestType(directionIn = true)
        val packed = packSetupPacket(bmReqType, setup.request, setup.value, setup.index, length)
        return KNodeIoDispatcher.shared.run {
            memScoped {
                val buf = if (length > 0) allocArray<ByteVar>(length) else null
                if (buf != null) memset(buf, 0, length.convert())
                val transferred = alloc<UIntVar>()
                transferred.value = 0u
                val ok = ctrlFn(session.rootWinUsbHandle, packed, buf, length.toUInt(), transferred.ptr, null)
                if (ok == 0) {
                    val err = GetLastError().toInt()
                    throw UsbException(UsbException.NETWORK_ERROR, "WinUsb_ControlTransfer IN failed (Win32 error=$err).")
                }
                val count = transferred.value.toInt().coerceIn(0, length)
                val outBytes = if (buf != null) ByteArray(count) { i -> buf[i] } else ByteArray(0)
                UsbTransferResult(status = UsbTransferStatus.OK, data = outBytes)
            }
        }
    }

    override suspend fun controlTransferOut(
        deviceId: String,
        setup: UsbControlTransferParams,
        data: ByteArray?
    ): UsbTransferResult {
        setup.validate()
        val payload = data ?: ByteArray(0)
        if (payload.size > 65535) {
            throw UsbException(UsbException.TYPE_ERROR, "Control transfer payload exceeds 65535 bytes.")
        }
        val session = requireSession(deviceId)
        val ctrlFn = lock.withLock { winUsbControlTransferFn }
            ?: throw UsbUnsupportedException("WinUsb_ControlTransfer unavailable.")

        val bmReqType = setup.toBmRequestType(directionIn = false)
        val packed = packSetupPacket(bmReqType, setup.request, setup.value, setup.index, payload.size)
        return KNodeIoDispatcher.shared.run {
            memScoped {
                val buf = if (payload.isNotEmpty()) {
                    allocArray<ByteVar>(payload.size).also { arr ->
                        for (i in payload.indices) arr[i] = payload[i]
                    }
                } else {
                    null
                }
                val transferred = alloc<UIntVar>()
                transferred.value = 0u
                val ok = ctrlFn(session.rootWinUsbHandle, packed, buf, payload.size.toUInt(), transferred.ptr, null)
                if (ok == 0) {
                    val err = GetLastError().toInt()
                    throw UsbException(UsbException.NETWORK_ERROR, "WinUsb_ControlTransfer OUT failed (Win32 error=$err).")
                }
                UsbTransferResult(status = UsbTransferStatus.OK, bytesWritten = transferred.value.toInt())
            }
        }
    }

    override suspend fun transferIn(deviceId: String, endpointNumber: Int, length: Int): UsbTransferResult {
        if (endpointNumber <= 0 || length < 0) {
            throw UsbException(UsbException.TYPE_ERROR, "Invalid endpointNumber=$endpointNumber or length=$length.")
        }
        val session = requireSession(deviceId)
        val pipeId = 0x80 or (endpointNumber and 0x0F)
        val ifaceHandle = resolveHandleForPipe(session, pipeId)
        val readFn = lock.withLock { winUsbReadPipeFn }
            ?: throw UsbUnsupportedException("WinUsb_ReadPipe unavailable.")

        return KNodeIoDispatcher.shared.run {
            memScoped {
                val buf = if (length > 0) allocArray<ByteVar>(length) else null
                if (buf != null) memset(buf, 0, length.convert())
                val transferred = alloc<UIntVar>()
                transferred.value = 0u
                val ok = readFn(ifaceHandle, pipeId.toUByte(), buf, length.toUInt(), transferred.ptr, null)
                if (ok == 0) {
                    val err = GetLastError().toInt()
                    throw UsbException(UsbException.NETWORK_ERROR, "WinUsb_ReadPipe(0x${pipeId.toString(16)}) failed (Win32 error=$err).")
                }
                val count = transferred.value.toInt().coerceIn(0, length)
                val outBytes = if (buf != null) ByteArray(count) { i -> buf[i] } else ByteArray(0)
                UsbTransferResult(status = UsbTransferStatus.OK, data = outBytes)
            }
        }
    }

    override suspend fun transferOut(deviceId: String, endpointNumber: Int, data: ByteArray): UsbTransferResult {
        if (endpointNumber <= 0) {
            throw UsbException(UsbException.TYPE_ERROR, "Invalid OUT endpointNumber=$endpointNumber.")
        }
        val session = requireSession(deviceId)
        val pipeId = endpointNumber and 0x0F
        val ifaceHandle = resolveHandleForPipe(session, pipeId)
        val writeFn = lock.withLock { winUsbWritePipeFn }
            ?: throw UsbUnsupportedException("WinUsb_WritePipe unavailable.")

        return KNodeIoDispatcher.shared.run {
            memScoped {
                val buf = if (data.isNotEmpty()) {
                    allocArray<ByteVar>(data.size).also { arr ->
                        for (i in data.indices) arr[i] = data[i]
                    }
                } else {
                    null
                }
                val transferred = alloc<UIntVar>()
                transferred.value = 0u
                val ok = writeFn(ifaceHandle, pipeId.toUByte(), buf, data.size.toUInt(), transferred.ptr, null)
                if (ok == 0) {
                    val err = GetLastError().toInt()
                    throw UsbException(UsbException.NETWORK_ERROR, "WinUsb_WritePipe(0x${pipeId.toString(16)}) failed (Win32 error=$err).")
                }
                UsbTransferResult(status = UsbTransferStatus.OK, bytesWritten = transferred.value.toInt())
            }
        }
    }

    override suspend fun clearHalt(deviceId: String, direction: String, endpointNumber: Int) {
        val dir = direction.lowercase()
        if (dir != "in" && dir != "out") {
            throw UsbException(UsbException.TYPE_ERROR, "Invalid USB endpoint direction '$direction'.")
        }
        val session = requireSession(deviceId)
        val pipeId = if (dir == "in") (0x80 or (endpointNumber and 0x0F)) else (endpointNumber and 0x0F)
        val ifaceHandle = resolveHandleForPipe(session, pipeId)
        val resetFn = lock.withLock { winUsbResetPipeFn }
            ?: throw UsbUnsupportedException("WinUsb_ResetPipe unavailable.")

        KNodeIoDispatcher.shared.run {
            if (resetFn(ifaceHandle, pipeId.toUByte()) == 0) {
                throw UsbException(
                    UsbException.NETWORK_ERROR,
                    "WinUsb_ResetPipe(0x${pipeId.toString(16)}) failed (Win32 error=${GetLastError()})."
                )
            }
        }
    }

    override suspend fun reset(deviceId: String) {
        val session = requireSession(deviceId)
        val resetFn = lock.withLock { winUsbResetPipeFn }
            ?: throw UsbUnsupportedException("WinUsb_ResetPipe unavailable.")
        val pairs = lock.withLock {
            session.endpointsByPipeId.entries.mapNotNull { (pid, ifNum) ->
                session.claimedHandles[ifNum]?.let { h -> pid to h }
            }
        }
        KNodeIoDispatcher.shared.run {
            for ((pid, h) in pairs) {
                resetFn(h, pid.toUByte())
            }
        }
    }

    override fun setConnectionListener(onConnect: ((UsbDeviceInfo) -> Unit)?, onDisconnect: ((UsbDeviceInfo) -> Unit)?) {
        lock.withLock {
            onConnectListener = onConnect
            onDisconnectListener = onDisconnect
        }
    }

    override fun dispose() {
        val (sessions, mods) = lock.withLock {
            onConnectListener = null
            onDisconnectListener = null
            val sList = openSessions.values.toList()
            openSessions.clear()
            cachedDevices.clear()
            val mList = listOfNotNull(setupApiModule, winUsbModule)
            setupApiModule = null
            winUsbModule = null
            loaded = false
            setupDiGetClassDevsWFn = null
            setupDiEnumDeviceInfoFn = null
            setupDiEnumDeviceInterfacesFn = null
            setupDiGetDeviceInterfaceDetailWFn = null
            setupDiGetDeviceInstanceIdWFn = null
            setupDiGetDeviceRegistryPropertyWFn = null
            setupDiDestroyDeviceInfoListFn = null
            winUsbInitFn = null
            winUsbFreeFn = null
            winUsbGetAssociatedInterfaceFn = null
            winUsbGetDescriptorFn = null
            winUsbQueryInterfaceSettingsFn = null
            winUsbSetCurrentAlternateSettingFn = null
            winUsbQueryPipeFn = null
            winUsbReadPipeFn = null
            winUsbWritePipeFn = null
            winUsbControlTransferFn = null
            winUsbResetPipeFn = null
            sList to mList
        }
        for (s in sessions) {
            closeSessionHandles(s)
        }
        for (m in mods) {
            FreeLibrary(m)
        }
    }

    private fun closeSessionHandles(session: OpenWinUsbSession) {
        val freeFn = lock.withLock { winUsbFreeFn }
        val handles = lock.withLock {
            val hList = session.claimedHandles.values.toList()
            session.claimedHandles.clear()
            session.endpointsByPipeId.clear()
            hList
        }
        for (h in handles) {
            if (h != session.rootWinUsbHandle) {
                freeFn?.invoke(h)
            }
        }
        freeFn?.invoke(session.rootWinUsbHandle)
        CloseHandle(session.deviceHandle)
    }

    private fun requireSession(deviceId: String): OpenWinUsbSession = lock.withLock {
        openSessions[deviceId]
            ?: throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
    }

    private fun resolveHandleForPipe(session: OpenWinUsbSession, pipeId: Int): COpaquePointer {
        return lock.withLock {
            val ifNum = session.endpointsByPipeId[pipeId]
            if (ifNum != null) {
                session.claimedHandles[ifNum]
            } else {
                session.claimedHandles.values.firstOrNull()
            }
        } ?: throw UsbException(
            UsbException.INVALID_STATE_ERROR,
            "No claimed WinUSB interface holds endpoint pipe 0x${pipeId.toString(16)} on '${session.deviceId}'."
        )
    }

    private fun resolveAssociatedInterfaceHandle(rootHandle: COpaquePointer, targetInterfaceNumber: Int): COpaquePointer? {
        val assocFn = lock.withLock { winUsbGetAssociatedInterfaceFn } ?: return null
        val freeFn = lock.withLock { winUsbFreeFn }
        return memScoped {
            val outHandle = alloc<COpaquePointerVar>()
            for (idx in 0 until 16) {
                outHandle.value = null
                if (assocFn(rootHandle, idx.toUByte(), outHandle.ptr) == 0) break
                val h = outHandle.value ?: continue
                val num = queryInterfaceNumber(h, 0u)
                if (num == targetInterfaceNumber) {
                    return@memScoped h
                }
                freeFn?.invoke(h)
            }
            null
        }
    }

    private fun queryInterfaceNumber(winUsbHandle: COpaquePointer, altSetting: UByte): Int? {
        val queryIfFn = lock.withLock { winUsbQueryInterfaceSettingsFn } ?: return null
        return memScoped {
            val desc = allocArray<ByteVar>(16)
            memset(desc, 0, 16u)
            if (queryIfFn(winUsbHandle, altSetting, desc) == 0) return@memScoped null
            desc[2].toInt() and 0xFF
        }
    }

    private fun queryPipeIdsForHandle(winUsbHandle: COpaquePointer, altSetting: UByte): List<Int> {
        val queryIfFn = lock.withLock { winUsbQueryInterfaceSettingsFn } ?: return emptyList()
        val queryPipeFn = lock.withLock { winUsbQueryPipeFn } ?: return emptyList()
        return memScoped {
            val ifDesc = allocArray<ByteVar>(16)
            memset(ifDesc, 0, 16u)
            if (queryIfFn(winUsbHandle, altSetting, ifDesc) == 0) return@memScoped emptyList()
            val numEndpoints = ifDesc[4].toInt() and 0xFF
            val pipeBuf = allocArray<ByteVar>(16)
            val ids = ArrayList<Int>(numEndpoints)
            for (pIdx in 0 until numEndpoints) {
                memset(pipeBuf, 0, 16u)
                if (queryPipeFn(winUsbHandle, altSetting, pIdx.toUByte(), pipeBuf) != 0) {
                    ids.add(pipeBuf[4].toInt() and 0xFF)
                }
            }
            ids
        }
    }

    private fun readWinUsbConfiguration(rootHandle: COpaquePointer, baseInfo: UsbDeviceInfo): UsbConfigurationInfo? {
        val queryIfFn = lock.withLock { winUsbQueryInterfaceSettingsFn } ?: return baseInfo.configuration
        val queryPipeFn = lock.withLock { winUsbQueryPipeFn }
        val assocFn = lock.withLock { winUsbGetAssociatedInterfaceFn }
        val freeFn = lock.withLock { winUsbFreeFn }
        val getDescFn = lock.withLock { winUsbGetDescriptorFn }

        var cfgValue = 1
        if (getDescFn != null) {
            memScoped {
                val cfgBuf = allocArray<ByteVar>(16)
                memset(cfgBuf, 0, 16u)
                val xfer = alloc<UIntVar>()
                xfer.value = 0u
                if (getDescFn(rootHandle, 2u, 0u, 0u, cfgBuf, 9u, xfer.ptr) != 0 && xfer.value >= 6u) {
                    cfgValue = cfgBuf[5].toInt() and 0xFF
                }
            }
        }

        val interfaces = ArrayList<UsbInterfaceInfo>()
        fun collectForHandle(h: COpaquePointer) {
            memScoped {
                val ifDesc = allocArray<ByteVar>(16)
                val pipeBuf = allocArray<ByteVar>(16)
                val alternates = ArrayList<UsbAlternateInterfaceInfo>()
                var ifaceNum = 0
                for (altIdx in 0 until 8) {
                    memset(ifDesc, 0, 16u)
                    if (queryIfFn(h, altIdx.toUByte(), ifDesc) == 0) break
                    ifaceNum = ifDesc[2].toInt() and 0xFF
                    val altSetting = ifDesc[3].toInt() and 0xFF
                    val numEps = ifDesc[4].toInt() and 0xFF
                    val cls = ifDesc[5].toInt() and 0xFF
                    val sub = ifDesc[6].toInt() and 0xFF
                    val proto = ifDesc[7].toInt() and 0xFF
                    val eps = ArrayList<UsbEndpointInfo>(numEps)
                    if (queryPipeFn != null) {
                        for (pIdx in 0 until numEps) {
                            memset(pipeBuf, 0, 16u)
                            if (queryPipeFn(h, altIdx.toUByte(), pIdx.toUByte(), pipeBuf) != 0) {
                                val pipeTypeInt = pipeBuf[0].toInt() and 0xFF
                                val pipeId = pipeBuf[4].toInt() and 0xFF
                                val maxPkt = (pipeBuf[6].toInt() and 0xFF) or ((pipeBuf[7].toInt() and 0xFF) shl 8)
                                eps.add(
                                    UsbEndpointInfo(
                                        endpointNumber = pipeId and 0x0F,
                                        direction = if ((pipeId and 0x80) != 0) "in" else "out",
                                        type = when (pipeTypeInt) {
                                            1 -> "isochronous"
                                            3 -> "interrupt"
                                            else -> "bulk"
                                        },
                                        packetSize = maxPkt
                                    )
                                )
                            }
                        }
                    }
                    alternates.add(
                        UsbAlternateInterfaceInfo(
                            alternateSetting = altSetting,
                            interfaceClass = cls,
                            interfaceSubclass = sub,
                            interfaceProtocol = proto,
                            endpoints = eps
                        )
                    )
                }
                if (alternates.isNotEmpty()) {
                    interfaces.add(
                        UsbInterfaceInfo(
                            interfaceNumber = ifaceNum,
                            alternate = alternates.first(),
                            alternates = alternates
                        )
                    )
                }
            }
        }

        collectForHandle(rootHandle)
        if (assocFn != null) {
            memScoped {
                val outHandle = alloc<COpaquePointerVar>()
                for (idx in 0 until 16) {
                    outHandle.value = null
                    if (assocFn(rootHandle, idx.toUByte(), outHandle.ptr) == 0) break
                    val assoc = outHandle.value ?: continue
                    try {
                        collectForHandle(assoc)
                    } finally {
                        freeFn?.invoke(assoc)
                    }
                }
            }
        }

        return UsbConfigurationInfo(configurationValue = cfgValue, interfaces = interfaces)
    }

    private fun buildSnapshot(session: OpenWinUsbSession): UsbDeviceInfo {
        val claimed = lock.withLock { session.claimedHandles.keys.toSet() }
        val alts = lock.withLock { session.selectedAlternates.toMap() }
        val updatedConfigs = session.baseInfo.configurations.map { cfg ->
            cfg.copy(
                interfaces = cfg.interfaces.map { iface ->
                    val chosenAlt = alts[iface.interfaceNumber]
                    val activeAlt = if (chosenAlt != null) {
                        iface.alternates.firstOrNull { it.alternateSetting == chosenAlt } ?: iface.alternate
                    } else {
                        iface.alternate
                    }
                    iface.copy(
                        alternate = activeAlt,
                        claimed = iface.interfaceNumber in claimed
                    )
                }
            )
        }
        val activeCfg = updatedConfigs.firstOrNull { it.configurationValue == session.baseInfo.configuration?.configurationValue }
            ?: updatedConfigs.firstOrNull()
        return session.baseInfo.copy(
            opened = true,
            configuration = activeCfg,
            configurations = updatedConfigs
        )
    }

    private fun enumerateDevicesInternal(): List<UsbDeviceInfo> {
        val metas = LinkedHashMap<String, EnumeratedMeta>()
        enumerateDeviceInterfaces(metas)
        enumerateAllUsbNodes(metas)

        lock.withLock {
            cachedDevices.clear()
            cachedDevices.putAll(metas)
        }
        return metas.entries.map { (id, meta) ->
            val openSession = lock.withLock { openSessions[id] }
            if (openSession != null) buildSnapshot(openSession) else meta.info
        }
    }

    private fun enumerateDeviceInterfaces(out: MutableMap<String, EnumeratedMeta>) {
        val getClassDevs = lock.withLock { setupDiGetClassDevsWFn } ?: return
        val enumIf = lock.withLock { setupDiEnumDeviceInterfacesFn } ?: return
        val getDetail = lock.withLock { setupDiGetDeviceInterfaceDetailWFn } ?: return
        val getInstId = lock.withLock { setupDiGetDeviceInstanceIdWFn } ?: return
        val destroyList = lock.withLock { setupDiDestroyDeviceInfoListFn } ?: return

        memScoped {
            val usbGuid = allocArray<ByteVar>(16)
            for (i in 0 until 16) usbGuid[i] = GUID_DEVINTERFACE_USB_DEVICE_BYTES[i]
            val hDevInfo = getClassDevs(usbGuid, null, null, DIGCF_PRESENT or DIGCF_DEVICEINTERFACE)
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
                    if (enumIf(hDevInfo, null, usbGuid, index, ifData) == 0) break
                    index++

                    reqSize.value = 0u
                    memset(devInfoData, 0, 32u)
                    writeUInt32LE(devInfoData, 0, 32u)
                    getDetail(hDevInfo, ifData, null, 0u, reqSize.ptr, null)
                    val detailSize = reqSize.value.toInt()
                    if (detailSize <= 8) continue
                    val detailBuf = allocArray<ByteVar>(detailSize)
                    memset(detailBuf, 0, detailSize.convert())
                    writeUInt32LE(detailBuf, 0, 8u)
                    if (getDetail(hDevInfo, ifData, detailBuf, detailSize.toUInt(), null, devInfoData) == 0) continue

                    val devPath = (detailBuf + 4)!!.reinterpret<WCHARVar>().toKStringFromUtf16()
                    memset(idBuf, 0, (512 * 2).convert())
                    if (getInstId(hDevInfo, devInfoData, idBuf, 512u, null) == 0) continue
                    val instanceId = idBuf.toKStringFromUtf16()
                    val parsed = parseVidPid(instanceId) ?: continue
                    val prodName = readRegProp(hDevInfo, devInfoData, SPDRP_FRIENDLYNAME, propBuf)
                        ?: readRegProp(hDevInfo, devInfoData, SPDRP_DEVICEDESC, propBuf)
                    val mfg = readRegProp(hDevInfo, devInfoData, SPDRP_MFG, propBuf)
                    val service = readRegProp(hDevInfo, devInfoData, SPDRP_SERVICE, propBuf)
                    val serial = instanceId.substringAfterLast('\\', "").takeIf { !it.contains('&') && it.isNotBlank() }

                    out[instanceId] = EnumeratedMeta(
                        info = UsbDeviceInfo(
                            id = instanceId,
                            vendorId = parsed.first,
                            productId = parsed.second,
                            manufacturerName = mfg,
                            productName = prodName,
                            serialNumber = serial,
                            systemPath = devPath
                        ),
                        devicePath = devPath,
                        driverService = service
                    )
                }
            } finally {
                destroyList(hDevInfo)
            }
        }
    }

    private fun enumerateAllUsbNodes(out: MutableMap<String, EnumeratedMeta>) {
        val getClassDevs = lock.withLock { setupDiGetClassDevsWFn } ?: return
        val enumInfo = lock.withLock { setupDiEnumDeviceInfoFn } ?: return
        val getInstId = lock.withLock { setupDiGetDeviceInstanceIdWFn } ?: return
        val destroyList = lock.withLock { setupDiDestroyDeviceInfoListFn } ?: return

        memScoped {
            val enumerator = "USB".wcstr.getPointer(this)
            val hDevInfo = getClassDevs(null, enumerator, null, DIGCF_PRESENT or DIGCF_ALLCLASSES)
                ?: return
            if (hDevInfo == INVALID_HANDLE_VALUE) return
            try {
                val devInfoData = allocArray<ByteVar>(32)
                val idBuf = allocArray<WCHARVar>(512)
                val propBuf = allocArray<ByteVar>(1024)
                var index = 0u
                while (true) {
                    memset(devInfoData, 0, 32u)
                    writeUInt32LE(devInfoData, 0, 32u)
                    if (enumInfo(hDevInfo, index, devInfoData) == 0) break
                    index++

                    memset(idBuf, 0, (512 * 2).convert())
                    if (getInstId(hDevInfo, devInfoData, idBuf, 512u, null) == 0) continue
                    val instanceId = idBuf.toKStringFromUtf16()
                    if (instanceId in out) continue
                    val parsed = parseVidPid(instanceId) ?: continue
                    val prodName = readRegProp(hDevInfo, devInfoData, SPDRP_FRIENDLYNAME, propBuf)
                        ?: readRegProp(hDevInfo, devInfoData, SPDRP_DEVICEDESC, propBuf)
                    val mfg = readRegProp(hDevInfo, devInfoData, SPDRP_MFG, propBuf)
                    val service = readRegProp(hDevInfo, devInfoData, SPDRP_SERVICE, propBuf)
                    val serial = instanceId.substringAfterLast('\\', "").takeIf { !it.contains('&') && it.isNotBlank() }

                    out[instanceId] = EnumeratedMeta(
                        info = UsbDeviceInfo(
                            id = instanceId,
                            vendorId = parsed.first,
                            productId = parsed.second,
                            manufacturerName = mfg,
                            productName = prodName,
                            serialNumber = serial,
                            systemPath = instanceId
                        ),
                        devicePath = null,
                        driverService = service
                    )
                }
            } finally {
                destroyList(hDevInfo)
            }
        }
    }

    private fun readRegProp(
        hDevInfo: HANDLE,
        devInfoData: CPointer<ByteVar>,
        propCode: UInt,
        propBuf: CPointer<ByteVar>
    ): String? {
        val fn = lock.withLock { setupDiGetDeviceRegistryPropertyWFn } ?: return null
        memset(propBuf, 0, 1024u)
        if (fn(hDevInfo, devInfoData, propCode, null, propBuf, 1022u, null) == 0) return null
        return propBuf.reinterpret<UShortVar>().toKStringFromUtf16().trim().ifEmpty { null }
    }

    private fun parseVidPid(instanceId: String): Pair<Int, Int>? {
        val m = VID_PID_REGEX.find(instanceId) ?: return null
        val vid = m.groupValues[1].toIntOrNull(16) ?: return null
        val pid = m.groupValues[2].toIntOrNull(16) ?: return null
        return vid to pid
    }

    private companion object {
        val VID_PID_REGEX = Regex("VID_([0-9A-Fa-f]{4})&PID_([0-9A-Fa-f]{4})")
        const val DIGCF_PRESENT: UInt = 0x00000002u
        const val DIGCF_ALLCLASSES: UInt = 0x00000004u
        const val DIGCF_DEVICEINTERFACE: UInt = 0x00000010u
        const val SPDRP_DEVICEDESC: UInt = 0x00000000u
        const val SPDRP_SERVICE: UInt = 0x00000004u
        const val SPDRP_MFG: UInt = 0x0000000Bu
        const val SPDRP_FRIENDLYNAME: UInt = 0x0000000Cu

        // {A5DCBF10-6530-11D2-901F-00C04FB951ED}
        val GUID_DEVINTERFACE_USB_DEVICE_BYTES = byteArrayOf(
            0x10, 0xBF.toByte(), 0xDC.toByte(), 0xA5.toByte(),
            0x30, 0x65,
            0xD2.toByte(), 0x11,
            0x90.toByte(), 0x1F,
            0x00, 0xC0.toByte(), 0x4F, 0xB9.toByte(), 0x51, 0xED.toByte()
        )

        private operator fun CPointer<ByteVar>.plus(offset: Int): CPointer<ByteVar>? =
            interpretCPointer(this.rawValue + offset.toLong())

        private fun writeUInt32LE(buf: CPointer<ByteVar>, offset: Int, value: UInt) {
            val v = value.toInt()
            buf[offset] = (v and 0xFF).toByte()
            buf[offset + 1] = ((v ushr 8) and 0xFF).toByte()
            buf[offset + 2] = ((v ushr 16) and 0xFF).toByte()
            buf[offset + 3] = ((v ushr 24) and 0xFF).toByte()
        }

        private fun packSetupPacket(
            requestType: Int,
            request: Int,
            value: Int,
            index: Int,
            length: Int
        ): ULong =
            (requestType.toULong() and 0xFFuL) or
                ((request.toULong() and 0xFFuL) shl 8) or
                ((value.toULong() and 0xFFFFuL) shl 16) or
                ((index.toULong() and 0xFFFFuL) shl 32) or
                ((length.toULong() and 0xFFFFuL) shl 48)
    }
}

internal actual fun createPlatformUsbProvider(): UsbProvider = WindowsUsbProvider()
