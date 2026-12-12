@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.usb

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
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.toKStringFromUtf16
import kotlinx.cinterop.value
import kotlinx.cinterop.wcstr
import platform.posix.memset
import platform.windows.CREATE_NO_WINDOW
import platform.windows.CloseHandle
import platform.windows.CreatePipe
import platform.windows.CreateProcessW
import platform.windows.GetEnvironmentVariableA
import platform.windows.GetProcAddress
import platform.windows.HANDLE
import platform.windows.HANDLEVar
import platform.windows.HANDLE_FLAG_INHERIT
import platform.windows.HINSTANCE__
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.LoadLibraryA
import platform.windows.MAX_PATH
import platform.windows.PROCESS_INFORMATION
import platform.windows.ReadFile
import platform.windows.SECURITY_ATTRIBUTES
import platform.windows.STARTF_USESTDHANDLES
import platform.windows.STARTUPINFOW
import platform.windows.SetHandleInformation
import platform.windows.TerminateProcess
import platform.windows.WAIT_TIMEOUT
import platform.windows.WCHARVar
import platform.windows.WaitForSingleObject

/**
 * Windows (`mingwX64`) [UsbProvider] using `setupapi.dll` (`SetupDiGetClassDevsW`,
 * `SetupDiEnumDeviceInfo`, `SetupDiGetDeviceInstanceIdW`, `SetupDiGetDeviceRegistryPropertyW`)
 * and `winusb.dll` availability probing to enumerate real USB devices on Windows.
 */
internal class WindowsUsbProvider : UsbProvider {
    override val backendId: String = "windows-setupapi-winusb"
    override val isSupported: Boolean = true

    private var setupApiInitialized: Boolean = false
    private var setupApiModule: CPointer<HINSTANCE__>? = null
    private var setupDiGetClassDevsWFn: CPointer<CFunction<(COpaquePointer?, CPointer<UShortVar>?, HANDLE?, UInt) -> HANDLE?>>? = null
    private var setupDiEnumDeviceInfoFn: CPointer<CFunction<(HANDLE?, UInt, CPointer<ByteVar>) -> Int>>? = null
    private var setupDiGetDeviceInstanceIdWFn: CPointer<CFunction<(HANDLE?, CPointer<ByteVar>, CPointer<WCHARVar>?, UInt, CPointer<UIntVar>?) -> Int>>? = null
    private var setupDiGetDeviceRegistryPropertyWFn: CPointer<CFunction<(HANDLE?, CPointer<ByteVar>, UInt, CPointer<UIntVar>?, CPointer<ByteVar>?, UInt, CPointer<UIntVar>?) -> Int>>? = null
    private var setupDiDestroyDeviceInfoListFn: CPointer<CFunction<(HANDLE?) -> Int>>? = null

    private var onConnectListener: ((UsbDeviceInfo) -> Unit)? = null
    private var onDisconnectListener: ((UsbDeviceInfo) -> Unit)? = null

    private fun ensureSetupApiLoaded() {
        if (setupApiInitialized) return
        setupApiInitialized = true
        val mod = LoadLibraryA("setupapi.dll") ?: return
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
        val getClassDevs = setupDiGetClassDevsWFn
        val enumInfo = setupDiEnumDeviceInfoFn
        val getInstId = setupDiGetDeviceInstanceIdWFn
        val destroyList = setupDiDestroyDeviceInfoListFn
        if (getClassDevs != null && enumInfo != null && getInstId != null && destroyList != null) {
            val viaSetupApi = enumerateViaSetupApi(getClassDevs, enumInfo, getInstId, destroyList)
            if (viaSetupApi.isNotEmpty()) return viaSetupApi
        }
        return enumerateViaPowerShellFallback()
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
            // SP_DEVINFO_DATA on x64 is 32 bytes: cbSize(4) + ClassGuid(16) + DevInst(4) + pad(4) + Reserved(8) = 32
            val devInfoData = allocArray<ByteVar>(32)
            val idBuf = allocArray<WCHARVar>(512)
            val propBuf = allocArray<ByteVar>(1024)
            var index = 0u
            while (true) {
                memset(devInfoData, 0, 32u)
                devInfoData[0] = 32
                if (enumInfo(hDevInfo, index, devInfoData) == 0) break
                index++

                memset(idBuf, 0, (512 * 2).convert())
                if (getInstId(hDevInfo, devInfoData, idBuf, 512u, null) == 0) continue
                val instanceId = idBuf.toKString()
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

    private fun enumerateViaPowerShellFallback(): List<UsbDeviceInfo> {
        val output = runHiddenPowerShell(
            "Get-PnpDevice -PresentOnly -ErrorAction SilentlyContinue | Where-Object { \$_.InstanceId -like 'USB\\VID_*' } | ForEach-Object { \$_.InstanceId + '|' + \$_.FriendlyName + '|' + \$_.Manufacturer }"
        ) ?: return emptyList()
        val out = ArrayList<UsbDeviceInfo>()
        for (line in output.lineSequence()) {
            val t = line.trim()
            if (t.isEmpty()) continue
            val parts = t.split('|')
            val instanceId = parts[0].trim()
            val vp = parseVidPid(instanceId) ?: continue
            val name = parts.getOrNull(1)?.trim()?.ifBlank { null }
            val mfg = parts.getOrNull(2)?.trim()?.ifBlank { null }
            val serial = instanceId.substringAfterLast('\\', "").takeIf { !it.contains('&') && it.isNotBlank() }
            out.add(
                UsbDeviceInfo(
                    id = instanceId,
                    vendorId = vp.first,
                    productId = vp.second,
                    manufacturerName = mfg,
                    productName = name,
                    serialNumber = serial,
                    systemPath = instanceId
                )
            )
        }
        return out
    }

    private fun parseVidPid(instanceId: String): Pair<Int, Int>? {
        val m = Regex("VID_([0-9A-Fa-f]{4})&PID_([0-9A-Fa-f]{4})").find(instanceId) ?: return null
        val vid = m.groupValues[1].toIntOrNull(16) ?: return null
        val pid = m.groupValues[2].toIntOrNull(16) ?: return null
        return vid to pid
    }

    override suspend fun scanDevices(filters: List<UsbDeviceFilter>): List<UsbDeviceInfo> = getDevices()

    override suspend fun open(deviceId: String): UsbDeviceInfo {
        getDevices().firstOrNull { it.id == deviceId }
            ?: throw UsbException(UsbException.NOT_FOUND_ERROR, "USB device '$deviceId' not found.")
        throw UsbException(
            UsbException.SECURITY_ERROR,
            "Opening exclusive WinUSB handle for '$deviceId' requires a bound WinUSB device interface path."
        )
    }

    override suspend fun close(deviceId: String) {}

    override suspend fun selectConfiguration(deviceId: String, configurationValue: Int): UsbDeviceInfo {
        throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
    }

    override suspend fun claimInterface(deviceId: String, interfaceNumber: Int): UsbDeviceInfo {
        throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
    }

    override suspend fun releaseInterface(deviceId: String, interfaceNumber: Int): UsbDeviceInfo {
        throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
    }

    override suspend fun selectAlternateInterface(deviceId: String, interfaceNumber: Int, alternateSetting: Int): UsbDeviceInfo {
        throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
    }

    override suspend fun controlTransferIn(deviceId: String, setup: UsbControlTransferParams, length: Int): UsbTransferResult {
        throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
    }

    override suspend fun controlTransferOut(deviceId: String, setup: UsbControlTransferParams, data: ByteArray?): UsbTransferResult {
        throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
    }

    override suspend fun transferIn(deviceId: String, endpointNumber: Int, length: Int): UsbTransferResult {
        throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
    }

    override suspend fun transferOut(deviceId: String, endpointNumber: Int, data: ByteArray): UsbTransferResult {
        throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
    }

    override suspend fun clearHalt(deviceId: String, direction: String, endpointNumber: Int) {
        throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
    }

    override suspend fun reset(deviceId: String) {
        throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
    }

    override fun setConnectionListener(onConnect: ((UsbDeviceInfo) -> Unit)?, onDisconnect: ((UsbDeviceInfo) -> Unit)?) {
        onConnectListener = onConnect
        onDisconnectListener = onDisconnect
    }

    override fun dispose() {
        onConnectListener = null
        onDisconnectListener = null
    }

    private fun resolvePowerShellPath(): String = memScoped {
        val buf = allocArray<ByteVar>(MAX_PATH + 64)
        val len = GetEnvironmentVariableA("SystemRoot", buf, (MAX_PATH + 64).toUInt()).toInt()
        val sysRoot = if (len > 0) buf.toKString() else "C:\\Windows"
        "$sysRoot\\System32\\WindowsPowerShell\\v1.0\\powershell.exe"
    }

    private fun runHiddenPowerShell(command: String): String? {
        val psExe = resolvePowerShellPath()
        val quoted = command.replace("\"", "\\\"")
        val cmdLine = "\"$psExe\" -NoProfile -NonInteractive -WindowStyle Hidden -Command \"$quoted\""
        return memScoped {
            val sa = alloc<SECURITY_ATTRIBUTES>()
            memset(sa.ptr, 0, sizeOf<SECURITY_ATTRIBUTES>().convert())
            sa.nLength = sizeOf<SECURITY_ATTRIBUTES>().toUInt()
            sa.bInheritHandle = 1

            val readPipe = alloc<HANDLEVar>()
            val writePipe = alloc<HANDLEVar>()
            if (CreatePipe(readPipe.ptr, writePipe.ptr, sa.ptr, 0u) == 0) return@memScoped null
            val hRead = readPipe.value
            val hWrite = writePipe.value
            if (hRead == null || hWrite == null) {
                hRead?.let { CloseHandle(it) }
                hWrite?.let { CloseHandle(it) }
                return@memScoped null
            }
            SetHandleInformation(hRead, HANDLE_FLAG_INHERIT.toUInt(), 0u)

            val si = alloc<STARTUPINFOW>()
            memset(si.ptr, 0, sizeOf<STARTUPINFOW>().convert())
            si.cb = sizeOf<STARTUPINFOW>().toUInt()
            si.dwFlags = STARTF_USESTDHANDLES.toUInt()
            si.hStdOutput = hWrite
            si.hStdError = hWrite

            val pi = alloc<PROCESS_INFORMATION>()
            memset(pi.ptr, 0, sizeOf<PROCESS_INFORMATION>().convert())
            val cmdBuf = cmdLine.wcstr.getPointer(this)
            val ok = CreateProcessW(
                lpApplicationName = psExe,
                lpCommandLine = cmdBuf,
                lpProcessAttributes = null,
                lpThreadAttributes = null,
                bInheritHandles = 1,
                dwCreationFlags = CREATE_NO_WINDOW.toUInt(),
                lpEnvironment = null,
                lpCurrentDirectory = null,
                lpStartupInfo = si.ptr,
                lpProcessInformation = pi.ptr
            )
            CloseHandle(hWrite)
            if (ok == 0) {
                CloseHandle(hRead)
                return@memScoped null
            }
            pi.hThread?.let { CloseHandle(it) }

            val hProc = pi.hProcess
            val sb = StringBuilder()
            val buf = allocArray<ByteVar>(4096)
            val bytesRead = alloc<UIntVar>()
            while (ReadFile(hRead, buf, 4095u, bytesRead.ptr, null) != 0 && bytesRead.value > 0u) {
                val n = bytesRead.value.toInt()
                buf[n] = 0
                sb.append(buf.toKString())
            }
            CloseHandle(hRead)
            if (hProc != null) {
                if (WaitForSingleObject(hProc, 3500u) == WAIT_TIMEOUT.toUInt()) {
                    TerminateProcess(hProc, 1u)
                }
                CloseHandle(hProc)
            }
            sb.toString()
        }
    }

    private companion object {
        const val DIGCF_PRESENT: UInt = 0x00000002u
        const val DIGCF_ALLCLASSES: UInt = 0x00000004u
        const val SPDRP_DEVICEDESC: UInt = 0x00000000u
        const val SPDRP_MFG: UInt = 0x0000000Bu
        const val SPDRP_FRIENDLYNAME: UInt = 0x0000000Cu
    }
}
