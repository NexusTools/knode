@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.usb

import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.interpretCPointer
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.toKStringFromUtf16
import kotlinx.cinterop.wcstr
import platform.posix.memset
import platform.windows.FreeLibrary
import platform.windows.GetProcAddress
import platform.windows.HANDLE
import platform.windows.HINSTANCE__
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.LoadLibraryA
import platform.windows.WCHARVar

/**
 * Windows (`mingwX64`) [UsbProvider] using `setupapi.dll` (`SetupDiGetClassDevsW`,
 * `SetupDiEnumDeviceInfo`, `SetupDiGetDeviceInstanceIdW`, `SetupDiGetDeviceRegistryPropertyW`)
 * to enumerate USB devices on Windows. Exclusive `winusb.dll` device I/O is not yet wired, so
 * [isSupported] honestly reports `false` for host USB transfer operations.
 */
internal class WindowsUsbProvider : UsbProvider {
    override val backendId: String = "windows-setupapi-winusb"
    override val isSupported: Boolean = false

    private val lock = KNodePlatformLock()
    private var setupApiInitialized: Boolean = false
    private var setupApiModule: CPointer<HINSTANCE__>? = null
    private var setupDiGetClassDevsWFn: CPointer<CFunction<(COpaquePointer?, CPointer<UShortVar>?, HANDLE?, UInt) -> HANDLE?>>? = null
    private var setupDiEnumDeviceInfoFn: CPointer<CFunction<(HANDLE?, UInt, CPointer<ByteVar>) -> Int>>? = null
    private var setupDiGetDeviceInstanceIdWFn: CPointer<CFunction<(HANDLE?, CPointer<ByteVar>, CPointer<WCHARVar>?, UInt, CPointer<UIntVar>?) -> Int>>? = null
    private var setupDiGetDeviceRegistryPropertyWFn: CPointer<CFunction<(HANDLE?, CPointer<ByteVar>, UInt, CPointer<UIntVar>?, CPointer<ByteVar>?, UInt, CPointer<UIntVar>?) -> Int>>? = null
    private var setupDiDestroyDeviceInfoListFn: CPointer<CFunction<(HANDLE?) -> Int>>? = null

    private var onConnectListener: ((UsbDeviceInfo) -> Unit)? = null
    private var onDisconnectListener: ((UsbDeviceInfo) -> Unit)? = null

    private fun ensureSetupApiLoaded() = lock.withLock {
        if (setupApiInitialized) return@withLock
        setupApiInitialized = true
        val mod = LoadLibraryA("setupapi.dll") ?: return@withLock
        setupApiModule = mod
        GetProcAddress(mod, "SetupDiGetClassDevsW")?.let {
            setupDiGetClassDevsWFn = interpretCPointer(it.rawValue)
        }
        GetProcAddress(mod, "SetupDiEnumDeviceInfo")?.let {
            setupDiEnumDeviceInfoFn = interpretCPointer(it.rawValue)
        }
        GetProcAddress(mod, "SetupDiGetDeviceInstanceIdW")?.let {
            setupDiGetDeviceInstanceIdWFn = interpretCPointer(it.rawValue)
        }
        GetProcAddress(mod, "SetupDiGetDeviceRegistryPropertyW")?.let {
            setupDiGetDeviceRegistryPropertyWFn = interpretCPointer(it.rawValue)
        }
        GetProcAddress(mod, "SetupDiDestroyDeviceInfoList")?.let {
            setupDiDestroyDeviceInfoListFn = interpretCPointer(it.rawValue)
        }
    }

    override suspend fun getDevices(): List<UsbDeviceInfo> {
        ensureSetupApiLoaded()
        val (getClassDevs, enumInfo, getInstId, destroyList) = lock.withLock {
            listOf(
                setupDiGetClassDevsWFn,
                setupDiEnumDeviceInfoFn,
                setupDiGetDeviceInstanceIdWFn,
                setupDiDestroyDeviceInfoListFn
            )
        }
        @Suppress("UNCHECKED_CAST")
        val cDevs = getClassDevs as? CPointer<CFunction<(COpaquePointer?, CPointer<UShortVar>?, HANDLE?, UInt) -> HANDLE?>>
        @Suppress("UNCHECKED_CAST")
        val eInfo = enumInfo as? CPointer<CFunction<(HANDLE?, UInt, CPointer<ByteVar>) -> Int>>
        @Suppress("UNCHECKED_CAST")
        val gInstId = getInstId as? CPointer<CFunction<(HANDLE?, CPointer<ByteVar>, CPointer<WCHARVar>?, UInt, CPointer<UIntVar>?) -> Int>>
        @Suppress("UNCHECKED_CAST")
        val dList = destroyList as? CPointer<CFunction<(HANDLE?) -> Int>>
        if (cDevs != null && eInfo != null && gInstId != null && dList != null) {
            return enumerateViaSetupApi(cDevs, eInfo, gInstId, dList)
        }
        return emptyList()
    }

    private fun enumerateViaSetupApi(
        getClassDevs: CPointer<CFunction<(COpaquePointer?, CPointer<UShortVar>?, HANDLE?, UInt) -> HANDLE?>>,
        enumInfo: CPointer<CFunction<(HANDLE?, UInt, CPointer<ByteVar>) -> Int>>,
        getInstId: CPointer<CFunction<(HANDLE?, CPointer<ByteVar>, CPointer<WCHARVar>?, UInt, CPointer<UIntVar>?) -> Int>>,
        destroyList: CPointer<CFunction<(HANDLE?) -> Int>>
    ): List<UsbDeviceInfo> = memScoped {
        val enumerator = "USB".wcstr.getPointer(this)
        val hDevInfo = getClassDevs(null, enumerator, null, DIGCF_PRESENT or DIGCF_ALLCLASSES)
            ?: return@memScoped emptyList()
        if (hDevInfo == INVALID_HANDLE_VALUE) return@memScoped emptyList()

        val out = ArrayList<UsbDeviceInfo>()
        try {
            // SP_DEVINFO_DATA on x64 is 32 bytes: cbSize(4) + ClassGuid(16) + DevInst(4) + Reserved(8) = 32
            val devInfoData = allocArray<ByteVar>(32)
            val devInfoCbSize = devInfoData.reinterpret<UIntVar>()
            val idBuf = allocArray<WCHARVar>(512)
            val propBuf = allocArray<ByteVar>(1024)
            var index = 0u
            while (true) {
                memset(devInfoData, 0, 32u)
                devInfoCbSize[0] = 32u
                if (enumInfo(hDevInfo, index, devInfoData) == 0) break
                index++

                memset(idBuf, 0, (512 * 2).convert())
                if (getInstId(hDevInfo, devInfoData, idBuf, 512u, null) == 0) continue
                val instanceId = idBuf.toKStringFromUtf16()
                val parsed = parseVidPid(instanceId) ?: continue
                val prodName = readRegProp(hDevInfo, devInfoData, SPDRP_FRIENDLYNAME, propBuf)
                    ?: readRegProp(hDevInfo, devInfoData, SPDRP_DEVICEDESC, propBuf)
                val mfg = readRegProp(hDevInfo, devInfoData, SPDRP_MFG, propBuf)
                val serial = instanceId.substringAfterLast('\\', "").takeIf { !it.contains('&') && it.isNotBlank() }
                out.add(
                    UsbDeviceInfo(
                        id = instanceId,
                        vendorId = parsed.first,
                        productId = parsed.second,
                        manufacturerName = mfg,
                        productName = prodName,
                        serialNumber = serial,
                        systemPath = instanceId
                    )
                )
            }
        } finally {
            destroyList(hDevInfo)
        }
        out
    }

    private fun readRegProp(
        hDevInfo: HANDLE,
        devInfoData: CPointer<ByteVar>,
        propCode: UInt,
        propBuf: CPointer<ByteVar>
    ): String? {
        val fn = setupDiGetDeviceRegistryPropertyWFn ?: return null
        memset(propBuf, 0, 1024u)
        if (fn(hDevInfo, devInfoData, propCode, null, propBuf, 1022u, null) == 0) return null
        val wstr = propBuf.reinterpret<UShortVar>()
        return wstr.toKStringFromUtf16().trim().ifEmpty { null }
    }

    private fun parseVidPid(instanceId: String): Pair<Int, Int>? {
        val m = VID_PID_REGEX.find(instanceId) ?: return null
        val vid = m.groupValues[1].toIntOrNull(16) ?: return null
        val pid = m.groupValues[2].toIntOrNull(16) ?: return null
        return vid to pid
    }

    override suspend fun scanDevices(filters: List<UsbDeviceFilter>): List<UsbDeviceInfo> {
        throw UsbUnsupportedException("WinUSB device chooser/transfer operations are not supported yet.")
    }

    override suspend fun open(deviceId: String): UsbDeviceInfo {
        throw UsbUnsupportedException("Opening exclusive WinUSB handle for '$deviceId' is not supported yet.")
    }

    override suspend fun close(deviceId: String) {
        throw UsbUnsupportedException("Closing WinUSB handle for '$deviceId' is not supported yet.")
    }

    override suspend fun selectConfiguration(deviceId: String, configurationValue: Int): UsbDeviceInfo {
        throw UsbUnsupportedException("WinUSB configuration selection is not supported yet.")
    }

    override suspend fun claimInterface(deviceId: String, interfaceNumber: Int): UsbDeviceInfo {
        throw UsbUnsupportedException("WinUSB interface claiming is not supported yet.")
    }

    override suspend fun releaseInterface(deviceId: String, interfaceNumber: Int): UsbDeviceInfo {
        throw UsbUnsupportedException("WinUSB interface release is not supported yet.")
    }

    override suspend fun selectAlternateInterface(deviceId: String, interfaceNumber: Int, alternateSetting: Int): UsbDeviceInfo {
        throw UsbUnsupportedException("WinUSB alternate interface selection is not supported yet.")
    }

    override suspend fun controlTransferIn(deviceId: String, setup: UsbControlTransferParams, length: Int): UsbTransferResult {
        throw UsbUnsupportedException("WinUSB controlTransferIn is not supported yet.")
    }

    override suspend fun controlTransferOut(deviceId: String, setup: UsbControlTransferParams, data: ByteArray?): UsbTransferResult {
        throw UsbUnsupportedException("WinUSB controlTransferOut is not supported yet.")
    }

    override suspend fun transferIn(deviceId: String, endpointNumber: Int, length: Int): UsbTransferResult {
        throw UsbUnsupportedException("WinUSB transferIn is not supported yet.")
    }

    override suspend fun transferOut(deviceId: String, endpointNumber: Int, data: ByteArray): UsbTransferResult {
        throw UsbUnsupportedException("WinUSB transferOut is not supported yet.")
    }

    override suspend fun clearHalt(deviceId: String, direction: String, endpointNumber: Int) {
        throw UsbUnsupportedException("WinUSB clearHalt is not supported yet.")
    }

    override suspend fun reset(deviceId: String) {
        throw UsbUnsupportedException("WinUSB reset is not supported yet.")
    }

    override fun setConnectionListener(onConnect: ((UsbDeviceInfo) -> Unit)?, onDisconnect: ((UsbDeviceInfo) -> Unit)?) {
        lock.withLock {
            onConnectListener = onConnect
            onDisconnectListener = onDisconnect
        }
    }

    override fun dispose() {
        val modToFree = lock.withLock {
            onConnectListener = null
            onDisconnectListener = null
            val mod = setupApiModule
            setupApiModule = null
            setupApiInitialized = false
            setupDiGetClassDevsWFn = null
            setupDiEnumDeviceInfoFn = null
            setupDiGetDeviceInstanceIdWFn = null
            setupDiGetDeviceRegistryPropertyWFn = null
            setupDiDestroyDeviceInfoListFn = null
            mod
        }
        modToFree?.let { FreeLibrary(it) }
    }

    private companion object {
        val VID_PID_REGEX = Regex("VID_([0-9A-Fa-f]{4})&PID_([0-9A-Fa-f]{4})")
        const val DIGCF_PRESENT: UInt = 0x00000002u
        const val DIGCF_ALLCLASSES: UInt = 0x00000004u
        const val SPDRP_DEVICEDESC: UInt = 0x00000000u
        const val SPDRP_MFG: UInt = 0x0000000Bu
        const val SPDRP_FRIENDLYNAME: UInt = 0x0000000Cu
    }
}

internal actual fun createPlatformUsbProvider(): UsbProvider = WindowsUsbProvider()
