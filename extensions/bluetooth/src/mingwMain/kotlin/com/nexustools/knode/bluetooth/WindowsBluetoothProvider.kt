@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.bluetooth

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.interpretCPointer
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.set
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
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
import platform.windows.LoadLibraryA
import platform.windows.MAX_PATH
import platform.windows.PROCESS_INFORMATION
import platform.windows.ReadFile
import platform.windows.SECURITY_ATTRIBUTES
import platform.windows.STARTF_USESTDHANDLES
import platform.windows.STARTUPINFOW
import platform.windows.SetHandleInformation
import platform.windows.WAIT_TIMEOUT
import platform.windows.WaitForSingleObject

/**
 * Windows (`mingwX64`) [BluetoothProvider] probing local radios via `bthprops.cpl`
 * (`BluetoothFindFirstRadio` / `BluetoothFindRadioClose`) and enumerating Windows Bluetooth PnP
 * devices via hidden `powershell.exe` (`Get-PnpDevice -Class Bluetooth`).
 */
internal class WindowsBluetoothProvider : BluetoothProvider {
    override val backendId: String = "windows-winrt-bth"
    override val isSupported: Boolean = true

    private var bthInitialized: Boolean = false
    private var bthModule: CPointer<HINSTANCE__>? = null
    private var findFirstRadioFn: CPointer<CFunction<(CPointer<UIntVar>, CPointer<COpaquePointerVar>) -> HANDLE?>>? = null
    private var findRadioCloseFn: CPointer<CFunction<(HANDLE) -> Int>>? = null

    private var notificationListener: ((String, String, String, ByteArray) -> Unit)? = null
    private var disconnectionListener: ((String) -> Unit)? = null

    private fun ensureBthPropsLoaded() {
        if (bthInitialized) return
        bthInitialized = true
        val mod = LoadLibraryA("bthprops.cpl") ?: LoadLibraryA("BluetoothAPIs.dll")
        bthModule = mod
        if (mod != null) {
            GetProcAddress(mod, "BluetoothFindFirstRadio")?.let {
                findFirstRadioFn = interpretCPointer<CFunction<(CPointer<UIntVar>, CPointer<COpaquePointerVar>) -> HANDLE?>>(it.rawValue)
            }
            GetProcAddress(mod, "BluetoothFindRadioClose")?.let {
                findRadioCloseFn = interpretCPointer<CFunction<(HANDLE) -> Int>>(it.rawValue)
            }
        }
    }

    override suspend fun getAvailability(): Boolean {
        ensureBthPropsLoaded()
        val firstFn = findFirstRadioFn
        if (firstFn != null) {
            val foundViaWin32 = memScoped {
                val params = alloc<UIntVar>()
                params.value = 4u
                val radioOut = alloc<COpaquePointerVar>()
                radioOut.value = null
                val hFind = firstFn(params.ptr, radioOut.ptr)
                if (hFind != null) {
                    findRadioCloseFn?.invoke(hFind)
                    radioOut.value?.let { CloseHandle(interpretCPointer(it.rawValue)) }
                    true
                } else {
                    false
                }
            }
            if (foundViaWin32) return true
        }
        val out = runHiddenPowerShell(
            "Get-PnpDevice -Class Bluetooth -ErrorAction SilentlyContinue | Where-Object { \$_.Status -eq 'OK' } | Select-Object -First 1 -ExpandProperty InstanceId"
        )
        return !out.isNullOrBlank()
    }

    override suspend fun getDevices(): List<BluetoothDeviceInfo> {
        val output = runHiddenPowerShell(
            "Get-PnpDevice -Class Bluetooth -ErrorAction SilentlyContinue | ForEach-Object { \$_.InstanceId + '|' + \$_.FriendlyName + '|' + \$_.Status }"
        ) ?: return emptyList()
        val devices = ArrayList<BluetoothDeviceInfo>()
        for (line in output.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val parts = trimmed.split('|')
            if (parts.size < 3) continue
            val instanceId = parts[0].trim()
            if (!instanceId.startsWith("BTH", ignoreCase = true)) continue
            val name = parts[1].trim().ifBlank { null }
            val statusOk = parts[2].trim().equals("OK", ignoreCase = true)
            val addr = extractMac(instanceId)
            devices.add(
                BluetoothDeviceInfo(
                    id = instanceId,
                    name = name,
                    address = addr,
                    connected = statusOk,
                    paired = true
                )
            )
        }
        return devices
    }

    override suspend fun scanDevices(options: BluetoothRequestOptions): List<BluetoothDeviceInfo> = getDevices()

    override suspend fun connect(deviceId: String): BluetoothDeviceInfo {
        val dev = getDevices().firstOrNull { it.id == deviceId }
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Bluetooth device '$deviceId' was not found.")
        if (!dev.connected) {
            throw BluetoothException(
                BluetoothException.NOT_SUPPORTED_ERROR,
                "Active GATT session requires WinRT BluetoothLEDevice apartment ownership for '$deviceId'."
            )
        }
        return dev
    }

    override suspend fun disconnect(deviceId: String) {
        disconnectionListener?.invoke(deviceId)
    }

    override suspend fun getPrimaryServices(deviceId: String, serviceUuid: String?): List<BluetoothGattServiceInfo> {
        val dev = getDevices().firstOrNull { it.id == deviceId }
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Bluetooth device '$deviceId' not found.")
        return if (serviceUuid == null) dev.services else dev.services.filter {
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
        throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "Direct GATT read requires an active WinRT GATT handle.")
    }

    override suspend fun writeCharacteristic(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        value: ByteArray,
        withResponse: Boolean
    ) {
        throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "Direct GATT write requires an active WinRT GATT handle.")
    }

    override suspend fun readDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String
    ): ByteArray {
        throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "Direct GATT descriptor read requires an active WinRT GATT handle.")
    }

    override suspend fun writeDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String,
        value: ByteArray
    ) {
        throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "Direct GATT descriptor write requires an active WinRT GATT handle.")
    }

    override suspend fun startNotifications(deviceId: String, serviceUuid: String, characteristicUuid: String) {
        throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "Direct GATT notifications require an active WinRT GATT handle.")
    }

    override suspend fun stopNotifications(deviceId: String, serviceUuid: String, characteristicUuid: String) {}

    override fun setCharacteristicNotificationListener(
        listener: ((deviceId: String, serviceUuid: String, characteristicUuid: String, value: ByteArray) -> Unit)?
    ) {
        notificationListener = listener
    }

    override fun setDisconnectionListener(listener: ((deviceId: String) -> Unit)?) {
        disconnectionListener = listener
    }

    override fun dispose() {
        notificationListener = null
        disconnectionListener = null
    }

    private fun extractMac(instanceId: String): String? {
        val match = Regex("([0-9A-Fa-f]{12})").findAll(instanceId).lastOrNull()?.value ?: return null
        return match.chunked(2).joinToString(":") { it.uppercase() }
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
            if (CreatePipe(readPipe.ptr, writePipe.ptr, sa.ptr, 0u) == 0) {
                return@memScoped null
            }
            val hRead: HANDLE? = readPipe.value
            val hWrite: HANDLE? = writePipe.value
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
                    platform.windows.TerminateProcess(hProc, 1u)
                }
                CloseHandle(hProc)
            }
            sb.toString()
        }
    }
}
