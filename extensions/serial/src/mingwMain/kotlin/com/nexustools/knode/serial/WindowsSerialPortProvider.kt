@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.serial

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.system.io.KNodeIoDispatcher
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.addressOf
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
import kotlinx.cinterop.toKStringFromUtf16
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.cinterop.wcstr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import platform.posix.memset
import platform.windows.CLRDTR
import platform.windows.CLRRTS
import platform.windows.COMMTIMEOUTS
import platform.windows.CloseHandle
import platform.windows.CreateFileW
import platform.windows.DCB
import platform.windows.DTR_CONTROL_ENABLE
import platform.windows.ERROR_ACCESS_DENIED
import platform.windows.ERROR_FILE_NOT_FOUND
import platform.windows.ERROR_PATH_NOT_FOUND
import platform.windows.ERROR_SHARING_VIOLATION
import platform.windows.EVENPARITY
import platform.windows.EscapeCommFunction
import platform.windows.FILE_ATTRIBUTE_NORMAL
import platform.windows.FreeLibrary
import platform.windows.GENERIC_READ
import platform.windows.GENERIC_WRITE
import platform.windows.GetCommState
import platform.windows.GetLastError
import platform.windows.GetProcAddress
import platform.windows.HANDLE
import platform.windows.HINSTANCE__
import platform.windows.HKEY
import platform.windows.HKEYVar
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.KEY_READ
import platform.windows.LoadLibraryA
import platform.windows.MARKPARITY
import platform.windows.NOPARITY
import platform.windows.ODDPARITY
import platform.windows.ONESTOPBIT
import platform.windows.OPEN_EXISTING
import platform.windows.RTS_CONTROL_ENABLE
import platform.windows.ReadFile
import platform.windows.RegCloseKey
import platform.windows.RegQueryValueExW
import platform.windows.SETDTR
import platform.windows.SETRTS
import platform.windows.SPACEPARITY
import platform.windows.SetCommState
import platform.windows.SetCommTimeouts
import platform.windows.TWOSTOPBITS
import platform.windows.WCHARVar
import platform.windows.WriteFile

/**
 * Windows (`mingwX64`) [SerialPortProvider] backed by `setupapi.dll` (`GUID_DEVINTERFACE_COMPORT`
 * + `SetupDiOpenDevRegKey` `"PortName"`) and Win32 Communications APIs (`CreateFileW`,
 * `GetCommState`, `SetCommState`, `SetCommTimeouts`, `ReadFile`, `WriteFile`, `EscapeCommFunction`).
 */
internal class WindowsSerialPortProvider : SerialPortProvider {
    override val backendId: String = "windows-win32-com"
    override val isSupported: Boolean = true

    private val lock = KNodePlatformLock()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var setupApiLoaded: Boolean = false
    private var setupApiModule: CPointer<HINSTANCE__>? = null
    private var setupDiGetClassDevsWFn: CPointer<CFunction<(COpaquePointer?, CPointer<UShortVar>?, HANDLE?, UInt) -> HANDLE?>>? = null
    private var setupDiEnumDeviceInfoFn: CPointer<CFunction<(HANDLE?, UInt, CPointer<ByteVar>) -> Int>>? = null
    private var setupDiOpenDevRegKeyFn: CPointer<CFunction<(HANDLE?, CPointer<ByteVar>, UInt, UInt, UInt, UInt) -> HKEY?>>? = null
    private var setupDiGetDeviceInstanceIdWFn: CPointer<CFunction<(HANDLE?, CPointer<ByteVar>, CPointer<WCHARVar>?, UInt, CPointer<UIntVar>?) -> Int>>? = null
    private var setupDiGetDeviceRegistryPropertyWFn: CPointer<CFunction<(HANDLE?, CPointer<ByteVar>, UInt, CPointer<UIntVar>?, CPointer<ByteVar>?, UInt, CPointer<UIntVar>?) -> Int>>? = null
    private var setupDiDestroyDeviceInfoListFn: CPointer<CFunction<(HANDLE?) -> Int>>? = null

    private fun ensureSetupApiLoaded() = lock.withLock {
        if (setupApiLoaded) return@withLock
        setupApiLoaded = true
        val mod = LoadLibraryA("setupapi.dll") ?: return@withLock
        setupApiModule = mod
        GetProcAddress(mod, "SetupDiGetClassDevsW")?.let { setupDiGetClassDevsWFn = interpretCPointer(it.rawValue) }
        GetProcAddress(mod, "SetupDiEnumDeviceInfo")?.let { setupDiEnumDeviceInfoFn = interpretCPointer(it.rawValue) }
        GetProcAddress(mod, "SetupDiOpenDevRegKey")?.let { setupDiOpenDevRegKeyFn = interpretCPointer(it.rawValue) }
        GetProcAddress(mod, "SetupDiGetDeviceInstanceIdW")?.let { setupDiGetDeviceInstanceIdWFn = interpretCPointer(it.rawValue) }
        GetProcAddress(mod, "SetupDiGetDeviceRegistryPropertyW")?.let { setupDiGetDeviceRegistryPropertyWFn = interpretCPointer(it.rawValue) }
        GetProcAddress(mod, "SetupDiDestroyDeviceInfoList")?.let { setupDiDestroyDeviceInfoListFn = interpretCPointer(it.rawValue) }
    }

    override suspend fun listPorts(): List<SerialPortInfo> {
        ensureSetupApiLoaded()
        return KNodeIoDispatcher.shared.run {
            enumerateComPorts()
        }
    }

    override suspend fun open(pathOrId: String, config: SerialConfig): SerialPortHandle {
        config.validate()
        val normalizedPath = normalizeComPath(pathOrId)
        return KNodeIoDispatcher.shared.run {
            memScoped {
                val wPath = normalizedPath.wcstr.getPointer(this)
                val handle = CreateFileW(
                    wPath,
                    GENERIC_READ or GENERIC_WRITE.toUInt(),
                    0u,
                    null,
                    OPEN_EXISTING.toUInt(),
                    FILE_ATTRIBUTE_NORMAL.toUInt(),
                    null
                )
                if (handle == null || handle == INVALID_HANDLE_VALUE) {
                    val err = GetLastError().toInt()
                    val code = when (err) {
                        ERROR_FILE_NOT_FOUND, ERROR_PATH_NOT_FOUND -> SerialException.NOT_FOUND_ERROR
                        ERROR_ACCESS_DENIED, ERROR_SHARING_VIOLATION -> SerialException.SECURITY_ERROR
                        else -> SerialException.NETWORK_ERROR
                    }
                    throw SerialException(code, "Failed to open serial port '$normalizedPath' (Win32 error=$err).")
                }

                try {
                    val dcb = alloc<DCB>()
                    memset(dcb.ptr, 0, sizeOf<DCB>().convert())
                    dcb.DCBlength = sizeOf<DCB>().convert()
                    if (GetCommState(handle, dcb.ptr) == 0) {
                        throw SerialException(SerialException.NETWORK_ERROR, "GetCommState failed (Win32 error=${GetLastError()}).")
                    }
                    dcb.BaudRate = config.baudRate.convert()
                    dcb.ByteSize = config.dataBits.convert()
                    dcb.Parity = when (config.parity) {
                        SerialParity.NONE -> NOPARITY.convert()
                        SerialParity.ODD -> ODDPARITY.convert()
                        SerialParity.EVEN -> EVENPARITY.convert()
                        SerialParity.MARK -> MARKPARITY.convert()
                        SerialParity.SPACE -> SPACEPARITY.convert()
                    }
                    dcb.StopBits = when (config.stopBits) {
                        2 -> TWOSTOPBITS.convert()
                        else -> ONESTOPBIT.convert()
                    }
                    dcb.fBinary = 1u
                    dcb.fParity = if (config.parity == SerialParity.NONE) 0u else 1u
                    dcb.fDtrControl = DTR_CONTROL_ENABLE.convert()
                    dcb.fRtsControl = RTS_CONTROL_ENABLE.convert()
                    if (SetCommState(handle, dcb.ptr) == 0) {
                        throw SerialException(SerialException.NETWORK_ERROR, "SetCommState failed (Win32 error=${GetLastError()}).")
                    }

                    val timeouts = alloc<COMMTIMEOUTS>()
                    timeouts.ReadIntervalTimeout = 0xFFFFFFFFu
                    timeouts.ReadTotalTimeoutMultiplier = 0u
                    timeouts.ReadTotalTimeoutConstant = 50u
                    timeouts.WriteTotalTimeoutMultiplier = 0u
                    timeouts.WriteTotalTimeoutConstant = 1000u
                    if (SetCommTimeouts(handle, timeouts.ptr) == 0) {
                        throw SerialException(SerialException.NETWORK_ERROR, "SetCommTimeouts failed (Win32 error=${GetLastError()}).")
                    }
                } catch (e: Throwable) {
                    CloseHandle(handle)
                    throw e
                }

                WindowsSerialPortHandle(normalizedPath, config, handle, ioScope)
            }
        }
    }

    override fun dispose() {
        val mod = lock.withLock {
            setupApiLoaded = false
            setupDiGetClassDevsWFn = null
            setupDiEnumDeviceInfoFn = null
            setupDiOpenDevRegKeyFn = null
            setupDiGetDeviceInstanceIdWFn = null
            setupDiGetDeviceRegistryPropertyWFn = null
            setupDiDestroyDeviceInfoListFn = null
            setupApiModule.also { setupApiModule = null }
        }
        mod?.let { FreeLibrary(it) }
    }

    private fun enumerateComPorts(): List<SerialPortInfo> {
        val getClassDevs = lock.withLock { setupDiGetClassDevsWFn } ?: return emptyList()
        val enumInfo = lock.withLock { setupDiEnumDeviceInfoFn } ?: return emptyList()
        val openReg = lock.withLock { setupDiOpenDevRegKeyFn } ?: return emptyList()
        val getInstId = lock.withLock { setupDiGetDeviceInstanceIdWFn }
        val destroyList = lock.withLock { setupDiDestroyDeviceInfoListFn } ?: return emptyList()

        val out = ArrayList<SerialPortInfo>()
        val seenPaths = HashSet<String>()

        memScoped {
            val guidBuf = allocArray<ByteVar>(16)
            for (i in 0 until 16) guidBuf[i] = GUID_DEVINTERFACE_COMPORT_BYTES[i]
            val hDevInfo = getClassDevs(guidBuf, null, null, DIGCF_PRESENT or DIGCF_DEVICEINTERFACE)
                ?: return@memScoped
            if (hDevInfo == INVALID_HANDLE_VALUE) return@memScoped

            try {
                val devInfoData = allocArray<ByteVar>(32)
                val idBuf = allocArray<WCHARVar>(512)
                val propBuf = allocArray<ByteVar>(1024)
                val valSize = alloc<UIntVar>()
                val portValName = "PortName".wcstr.getPointer(this)
                var index = 0u
                while (true) {
                    memset(devInfoData, 0, 32u)
                    writeUInt32LE(devInfoData, 0, 32u)
                    if (enumInfo(hDevInfo, index, devInfoData) == 0) break
                    index++

                    val hKey = openReg(hDevInfo, devInfoData, DICS_FLAG_GLOBAL, 0u, DIREG_DEV, KEY_READ.toUInt())
                    if (hKey == null || hKey.rawValue.toLong() == -1L) continue
                    val portName = try {
                        memset(propBuf, 0, 1024u)
                        valSize.value = 1022u
                        val rc = RegQueryValueExW(hKey, portValName, null, null, propBuf.reinterpret(), valSize.ptr)
                        if (rc == 0) propBuf.reinterpret<UShortVar>().toKStringFromUtf16().trim() else ""
                    } finally {
                        RegCloseKey(hKey)
                    }
                    if (portName.isBlank()) continue
                    val path = normalizeComPath(portName)
                    if (!seenPaths.add(path)) continue

                    var instanceId = ""
                    if (getInstId != null) {
                        memset(idBuf, 0, (512 * 2).convert())
                        if (getInstId(hDevInfo, devInfoData, idBuf, 512u, null) != 0) {
                            instanceId = idBuf.toKStringFromUtf16()
                        }
                    }
                    val vidPid = parseVidPid(instanceId)
                    val friendly = readRegProp(hDevInfo, devInfoData, SPDRP_FRIENDLYNAME, propBuf)
                        ?: readRegProp(hDevInfo, devInfoData, SPDRP_DEVICEDESC, propBuf)
                    val mfg = readRegProp(hDevInfo, devInfoData, SPDRP_MFG, propBuf)
                    val serial = instanceId.substringAfterLast('\\', "").takeIf { !it.contains('&') && it.isNotBlank() }

                    out.add(
                        SerialPortInfo(
                            path = path,
                            id = portName,
                            displayName = friendly ?: portName,
                            manufacturer = mfg,
                            serialNumber = serial,
                            vendorId = vidPid?.first,
                            productId = vidPid?.second
                        )
                    )
                }
            } finally {
                destroyList(hDevInfo)
            }
        }
        return out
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

    private class WindowsSerialPortHandle(
        override val portId: String,
        override val config: SerialConfig,
        private val handle: HANDLE,
        private val scope: CoroutineScope
    ) : SerialPortHandle {
        private val handleLock = KNodePlatformLock()
        private var closed: Boolean = false

        override val isOpen: Boolean
            get() = handleLock.withLock { !closed }

        override fun read(maxBytes: Int): KNodePromise<ByteArray> {
            val loop = KNodeEventLoop.currentOrNull()
            if (maxBytes <= 0) {
                return KNodePromise.reject(SerialException(SerialException.TYPE_ERROR, "maxBytes must be > 0."), loop)
            }
            return KNodePromise.async(scope, loop) {
                KNodeIoDispatcher.shared.run {
                    val h = requireOpenHandle()
                    memScoped {
                        val buf = ByteArray(maxBytes)
                        val bytesRead = alloc<UIntVar>()
                        bytesRead.value = 0u
                        val ok = buf.usePinned { pinned ->
                            ReadFile(h, pinned.addressOf(0), maxBytes.toUInt(), bytesRead.ptr, null)
                        }
                        if (ok == 0) {
                            throw SerialException(SerialException.NETWORK_ERROR, "ReadFile failed (Win32 error=${GetLastError()}).")
                        }
                        buf.copyOf(bytesRead.value.toInt().coerceIn(0, maxBytes))
                    }
                }
            }
        }

        override fun write(data: ByteArray): KNodePromise<Int> {
            val loop = KNodeEventLoop.currentOrNull()
            return KNodePromise.async(scope, loop) {
                if (data.isEmpty()) return@async 0
                KNodeIoDispatcher.shared.run {
                    val h = requireOpenHandle()
                    memScoped {
                        val written = alloc<UIntVar>()
                        written.value = 0u
                        val ok = data.usePinned { pinned ->
                            WriteFile(h, pinned.addressOf(0), data.size.toUInt(), written.ptr, null)
                        }
                        if (ok == 0) {
                            throw SerialException(SerialException.NETWORK_ERROR, "WriteFile failed (Win32 error=${GetLastError()}).")
                        }
                        written.value.toInt()
                    }
                }
            }
        }

        override fun setDtr(enabled: Boolean): KNodePromise<Unit> {
            val loop = KNodeEventLoop.currentOrNull()
            return KNodePromise.async(scope, loop) {
                KNodeIoDispatcher.shared.run {
                    val h = requireOpenHandle()
                    if (EscapeCommFunction(h, (if (enabled) SETDTR else CLRDTR).toUInt()) == 0) {
                        throw SerialException(SerialException.NETWORK_ERROR, "EscapeCommFunction(DTR) failed (Win32 error=${GetLastError()}).")
                    }
                }
            }
        }

        override fun setRts(enabled: Boolean): KNodePromise<Unit> {
            val loop = KNodeEventLoop.currentOrNull()
            return KNodePromise.async(scope, loop) {
                KNodeIoDispatcher.shared.run {
                    val h = requireOpenHandle()
                    if (EscapeCommFunction(h, (if (enabled) SETRTS else CLRRTS).toUInt()) == 0) {
                        throw SerialException(SerialException.NETWORK_ERROR, "EscapeCommFunction(RTS) failed (Win32 error=${GetLastError()}).")
                    }
                }
            }
        }

        override fun close(): KNodePromise<Unit> {
            val loop = KNodeEventLoop.currentOrNull()
            return KNodePromise.async(scope, loop) {
                val shouldClose = handleLock.withLock {
                    if (closed) false else {
                        closed = true
                        true
                    }
                }
                if (shouldClose) {
                    KNodeIoDispatcher.shared.run {
                        CloseHandle(handle)
                    }
                }
            }
        }

        private fun requireOpenHandle(): HANDLE = handleLock.withLock {
            if (closed) {
                throw SerialException(SerialException.INVALID_STATE_ERROR, "Serial port '$portId' is closed.")
            }
            handle
        }
    }

    private companion object {
        val COM_NAME_REGEX = Regex("^COM\\d+$", RegexOption.IGNORE_CASE)
        val VID_PID_REGEX = Regex("VID_([0-9A-Fa-f]{4})&PID_([0-9A-Fa-f]{4})")

        const val DIGCF_PRESENT: UInt = 0x00000002u
        const val DIGCF_DEVICEINTERFACE: UInt = 0x00000010u
        const val DICS_FLAG_GLOBAL: UInt = 0x00000001u
        const val DIREG_DEV: UInt = 0x00000001u
        const val SPDRP_DEVICEDESC: UInt = 0x00000000u
        const val SPDRP_MFG: UInt = 0x0000000Bu
        const val SPDRP_FRIENDLYNAME: UInt = 0x0000000Cu

        // {86E0D1E0-8089-11D0-9CE4-08003E301F73}
        val GUID_DEVINTERFACE_COMPORT_BYTES = byteArrayOf(
            0xE0.toByte(), 0xD1.toByte(), 0xE0.toByte(), 0x86.toByte(),
            0x89.toByte(), 0x80.toByte(),
            0xD0.toByte(), 0x11,
            0x9C.toByte(), 0xE4.toByte(),
            0x08, 0x00, 0x3E, 0x30, 0x1F, 0x73
        )

        private fun normalizeComPath(raw: String): String {
            val t = raw.trim()
            return if (COM_NAME_REGEX.matches(t)) "\\\\.\\${t.uppercase()}" else t
        }

        private fun parseVidPid(instanceId: String): Pair<Int, Int>? {
            val m = VID_PID_REGEX.find(instanceId) ?: return null
            val vid = m.groupValues[1].toIntOrNull(16) ?: return null
            val pid = m.groupValues[2].toIntOrNull(16) ?: return null
            return vid to pid
        }

        private fun writeUInt32LE(buf: CPointer<ByteVar>, offset: Int, value: UInt) {
            val v = value.toInt()
            buf[offset] = (v and 0xFF).toByte()
            buf[offset + 1] = ((v ushr 8) and 0xFF).toByte()
            buf[offset + 2] = ((v ushr 16) and 0xFF).toByte()
            buf[offset + 3] = ((v ushr 24) and 0xFF).toByte()
        }
    }
}

internal actual fun createPlatformSerialPortProvider(): SerialPortProvider = WindowsSerialPortProvider()
