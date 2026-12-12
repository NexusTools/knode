package com.nexustools.knode.usb

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * JVM desktop [UsbProvider] enumerating genuine OS USB hardware:
 * - Linux: `/sys/bus/usb/devices` descriptors, configurations, interfaces, and endpoints
 * - Windows: `powershell.exe` `Get-PnpDevice` / `Win32_PnPEntity` (`USB\VID_...&PID_...`)
 * - macOS: `system_profiler SPUSBDataType` / `ioreg -p IOUSB -l -w 0`
 */
internal class JvmUsbProvider : UsbProvider {
    override val backendId: String = "jvm-host-usb"

    private val osName: String = System.getProperty("os.name").orEmpty().lowercase()
    private var onConnectListener: ((UsbDeviceInfo) -> Unit)? = null
    private var onDisconnectListener: ((UsbDeviceInfo) -> Unit)? = null

    override val isSupported: Boolean
        get() = isLinux() || isWindows() || isMacOs()

    override suspend fun getDevices(): List<UsbDeviceInfo> = when {
        isLinux() -> linuxEnumerateSysfsDevices()
        isWindows() -> windowsEnumeratePnpDevices()
        isMacOs() -> macosEnumerateUsbDevices()
        else -> emptyList()
    }

    override suspend fun scanDevices(filters: List<UsbDeviceFilter>): List<UsbDeviceInfo> {
        if (!isSupported) {
            throw UsbException(UsbException.NOT_SUPPORTED_ERROR, "USB is not supported on host OS '$osName'.")
        }
        return getDevices()
    }

    override suspend fun open(deviceId: String): UsbDeviceInfo {
        val dev = getDevices().firstOrNull { it.id == deviceId }
            ?: throw UsbException(UsbException.NOT_FOUND_ERROR, "USB device '$deviceId' not found.")
        throw UsbException(
            UsbException.SECURITY_ERROR,
            "Opening raw USB handle for '${dev.id}' on JVM requires kernel driver/udev permission or native WinUSB/IOUSB claim."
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

    override suspend fun selectAlternateInterface(
        deviceId: String,
        interfaceNumber: Int,
        alternateSetting: Int
    ): UsbDeviceInfo {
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

    private fun isLinux(): Boolean = osName.contains("linux")
    private fun isWindows(): Boolean = osName.contains("win")
    private fun isMacOs(): Boolean = osName.contains("mac") || osName.contains("darwin")

    private fun linuxEnumerateSysfsDevices(): List<UsbDeviceInfo> {
        val root = File("/sys/bus/usb/devices")
        if (!root.isDirectory) return emptyList()
        val out = ArrayList<UsbDeviceInfo>()
        for (dir in root.listFiles().orEmpty()) {
            if (!dir.isDirectory) continue
            val dirName = dir.name
            if (dirName.contains(':')) continue // skip interface directories; handled under parent device
            val vid = readHexFile(File(dir, "idVendor")) ?: continue
            val pid = readHexFile(File(dir, "idProduct")) ?: continue
            val devClass = readHexFile(File(dir, "bDeviceClass")) ?: 0
            val devSubclass = readHexFile(File(dir, "bDeviceSubClass")) ?: 0
            val devProto = readHexFile(File(dir, "bDeviceProtocol")) ?: 0
            val bcdDev = readHexFile(File(dir, "bcdDevice")) ?: 0x0100
            val bcdUsb = readHexFile(File(dir, "bcdUSB")) ?: 0x0200
            val mfg = readTextFile(File(dir, "manufacturer"))
            val prod = readTextFile(File(dir, "product"))
            val serial = readTextFile(File(dir, "serial"))
            val busnum = readIntFile(File(dir, "busnum"))
            val devnum = readIntFile(File(dir, "devnum"))
            val devNode = if (busnum != null && devnum != null) {
                "/dev/bus/usb/${busnum.toString().padStart(3, '0')}/${devnum.toString().padStart(3, '0')}"
            } else null

            val cfgVal = readIntFile(File(dir, "bConfigurationValue")) ?: 1
            val interfaces = linuxReadInterfaces(dir, dirName)
            val cfg = UsbConfigurationInfo(configurationValue = cfgVal, interfaces = interfaces)

            out.add(
                UsbDeviceInfo(
                    id = dirName,
                    vendorId = vid,
                    productId = pid,
                    deviceClass = devClass,
                    deviceSubclass = devSubclass,
                    deviceProtocol = devProto,
                    deviceVersionMajor = (bcdDev ushr 8) and 0xFF,
                    deviceVersionMinor = (bcdDev ushr 4) and 0x0F,
                    deviceVersionSubminor = bcdDev and 0x0F,
                    usbVersionMajor = (bcdUsb ushr 8) and 0xFF,
                    usbVersionMinor = (bcdUsb ushr 4) and 0x0F,
                    usbVersionSubminor = bcdUsb and 0x0F,
                    manufacturerName = mfg,
                    productName = prod,
                    serialNumber = serial,
                    configuration = cfg,
                    configurations = listOf(cfg),
                    systemPath = devNode
                )
            )
        }
        return out
    }

    private fun linuxReadInterfaces(deviceDir: File, prefix: String): List<UsbInterfaceInfo> {
        val list = ArrayList<UsbInterfaceInfo>()
        for (sub in deviceDir.listFiles().orEmpty()) {
            if (!sub.isDirectory || !sub.name.startsWith("$prefix:")) continue
            val ifaceNum = readHexFile(File(sub, "bInterfaceNumber")) ?: continue
            val altSetting = readHexFile(File(sub, "bAlternateSetting")) ?: 0
            val iClass = readHexFile(File(sub, "bInterfaceClass")) ?: 0
            val iSub = readHexFile(File(sub, "bInterfaceSubClass")) ?: 0
            val iProto = readHexFile(File(sub, "bInterfaceProtocol")) ?: 0
            val iName = readTextFile(File(sub, "interface"))
            val endpoints = ArrayList<UsbEndpointInfo>()
            for (epDir in sub.listFiles().orEmpty()) {
                if (!epDir.isDirectory || !epDir.name.startsWith("ep_")) continue
                val addr = readHexFile(File(epDir, "bEndpointAddress")) ?: continue
                val attrs = readHexFile(File(epDir, "bmAttributes")) ?: 0
                val maxPkt = readHexFile(File(epDir, "wMaxPacketSize")) ?: 64
                val epNum = addr and 0x0F
                val dirStr = if ((addr and 0x80) != 0) "in" else "out"
                val typeStr = when (attrs and 0x03) {
                    1 -> "isochronous"
                    2 -> "bulk"
                    3 -> "interrupt"
                    else -> "control"
                }
                endpoints.add(UsbEndpointInfo(epNum, dirStr, typeStr, maxPkt))
            }
            val alt = UsbAlternateInterfaceInfo(altSetting, iClass, iSub, iProto, iName, endpoints)
            list.add(UsbInterfaceInfo(ifaceNum, alt, listOf(alt), claimed = false))
        }
        return list.sortedBy { it.interfaceNumber }
    }

    private fun windowsEnumeratePnpDevices(): List<UsbDeviceInfo> {
        val ps = resolvePowershellExe()
        val output = runProcessCapture(
            listOf(
                ps, "-NoProfile", "-NonInteractive", "-Command",
                "Get-PnpDevice -PresentOnly -ErrorAction SilentlyContinue | Where-Object { \$_.InstanceId -like 'USB\\VID_*' } | ForEach-Object { \$_.InstanceId + '|' + \$_.FriendlyName + '|' + \$_.Manufacturer }"
            ),
            timeoutMs = 4_000L
        ) ?: return emptyList()
        val out = ArrayList<UsbDeviceInfo>()
        val vidPidRegex = Regex("VID_([0-9A-Fa-f]{4})&PID_([0-9A-Fa-f]{4})")
        for (line in output.lineSequence()) {
            val t = line.trim()
            if (t.isEmpty()) continue
            val parts = t.split('|')
            val instanceId = parts[0].trim()
            val m = vidPidRegex.find(instanceId) ?: continue
            val vid = m.groupValues[1].toIntOrNull(16) ?: continue
            val pid = m.groupValues[2].toIntOrNull(16) ?: continue
            val name = parts.getOrNull(1)?.trim()?.ifBlank { null }
            val mfg = parts.getOrNull(2)?.trim()?.ifBlank { null }
            val serial = instanceId.substringAfterLast('\\', "").takeIf { !it.contains('&') && it.isNotBlank() }
            out.add(
                UsbDeviceInfo(
                    id = instanceId,
                    vendorId = vid,
                    productId = pid,
                    manufacturerName = mfg,
                    productName = name,
                    serialNumber = serial,
                    systemPath = instanceId
                )
            )
        }
        return out
    }

    private fun macosEnumerateUsbDevices(): List<UsbDeviceInfo> {
        val output = runProcessCapture(
            listOf("ioreg", "-p", "IOUSB", "-l", "-w", "0"),
            timeoutMs = 3_500L
        ) ?: return emptyList()
        val out = ArrayList<UsbDeviceInfo>()
        var curName: String? = null
        var curVid: Int? = null
        var curPid: Int? = null
        var curSerial: String? = null
        var curMfg: String? = null
        var curLoc: String? = null
        fun flush() {
            val v = curVid
            val p = curPid
            if (v != null && p != null) {
                val id = curLoc ?: "${v.toString(16)}:${p.toString(16)}:${curSerial ?: out.size}"
                out.add(
                    UsbDeviceInfo(
                        id = id,
                        vendorId = v,
                        productId = p,
                        manufacturerName = curMfg,
                        productName = curName,
                        serialNumber = curSerial
                    )
                )
            }
            curName = null; curVid = null; curPid = null; curSerial = null; curMfg = null; curLoc = null
        }
        for (line in output.lineSequence()) {
            val t = line.trim()
            if (t.startsWith("+-o ")) {
                flush()
                curName = t.removePrefix("+-o ").substringBefore("  ").trim().ifBlank { null }
            } else if (t.startsWith("\"idVendor\" = ")) {
                curVid = t.substringAfter("= ").trim().toIntOrNull()
            } else if (t.startsWith("\"idProduct\" = ")) {
                curPid = t.substringAfter("= ").trim().toIntOrNull()
            } else if (t.startsWith("\"USB Serial Number\" = ")) {
                curSerial = t.substringAfter("= ").trim().removeSurrounding("\"")
            } else if (t.startsWith("\"USB Vendor Name\" = ")) {
                curMfg = t.substringAfter("= ").trim().removeSurrounding("\"")
            } else if (t.startsWith("\"USB Product Name\" = ")) {
                curName = t.substringAfter("= ").trim().removeSurrounding("\"")
            } else if (t.startsWith("\"locationID\" = ")) {
                curLoc = t.substringAfter("= ").trim()
            }
        }
        flush()
        return out
    }

    private fun readHexFile(file: File): Int? = readTextFile(file)?.removePrefix("0x")?.toIntOrNull(16)
    private fun readIntFile(file: File): Int? = readTextFile(file)?.toIntOrNull()
    private fun readTextFile(file: File): String? = try {
        if (file.isFile && file.canRead()) file.readText().trim().ifEmpty { null } else null
    } catch (_: Throwable) {
        null
    }

    private fun resolvePowershellExe(): String {
        val sysRoot = System.getenv("SystemRoot") ?: System.getenv("WINDIR") ?: "C:\\Windows"
        val candidate = File("$sysRoot\\System32\\WindowsPowerShell\\v1.0\\powershell.exe")
        return if (candidate.isFile) candidate.absolutePath else "powershell.exe"
    }

    private fun runProcessCapture(command: List<String>, timeoutMs: Long): String? = try {
        val pb = ProcessBuilder(command)
        pb.redirectErrorStream(true)
        val proc = pb.start()
        val finished = proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        if (!finished) {
            proc.destroyForcibly()
            null
        } else {
            proc.inputStream.bufferedReader().use { it.readText() }
        }
    } catch (_: Throwable) {
        null
    }
}
