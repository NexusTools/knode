package com.nexustools.knode.usb

import com.nexustools.knode.runtime.KNodePlatformLock
import java.io.File
import java.io.IOException

/**
 * JVM desktop [UsbProvider].
 * - Linux: enumerates `/sys/bus/usb/devices` descriptors, configurations, interfaces, and endpoints.
 * - Windows / macOS: raw host USB enumeration and I/O require native platform drivers, so
 *   `isSupported` is reported honestly as `false` without shelling out to OS CLI tools.
 */
internal class JvmUsbProvider : UsbProvider {
    override val backendId: String = "jvm-host-usb"

    private val lock = KNodePlatformLock()
    private val osName: String = System.getProperty("os.name").orEmpty().lowercase()
    private var onConnectListener: ((UsbDeviceInfo) -> Unit)? = null
    private var onDisconnectListener: ((UsbDeviceInfo) -> Unit)? = null

    override val isSupported: Boolean
        get() = false

    override suspend fun getDevices(): List<UsbDeviceInfo> = if (isLinux()) {
        enumerateSysfsDevices()
    } else {
        emptyList()
    }

    override suspend fun scanDevices(filters: List<UsbDeviceFilter>): List<UsbDeviceInfo> {
        throw UsbUnsupportedException("Raw USB host operations are not supported on JVM host OS '$osName'.")
    }

    override suspend fun open(deviceId: String): UsbDeviceInfo {
        throw UsbUnsupportedException("Raw USB handle open for '$deviceId' is not supported on JVM host OS '$osName'.")
    }

    override suspend fun close(deviceId: String) {
        throw UsbUnsupportedException("Closing raw USB handle for '$deviceId' is not supported on JVM host OS '$osName'.")
    }

    override suspend fun selectConfiguration(deviceId: String, configurationValue: Int): UsbDeviceInfo {
        throw UsbUnsupportedException("USB configuration selection is not supported on JVM host OS '$osName'.")
    }

    override suspend fun claimInterface(deviceId: String, interfaceNumber: Int): UsbDeviceInfo {
        throw UsbUnsupportedException("USB interface claiming is not supported on JVM host OS '$osName'.")
    }

    override suspend fun releaseInterface(deviceId: String, interfaceNumber: Int): UsbDeviceInfo {
        throw UsbUnsupportedException("USB interface release is not supported on JVM host OS '$osName'.")
    }

    override suspend fun selectAlternateInterface(
        deviceId: String,
        interfaceNumber: Int,
        alternateSetting: Int
    ): UsbDeviceInfo {
        throw UsbUnsupportedException("USB alternate interface selection is not supported on JVM host OS '$osName'.")
    }

    override suspend fun controlTransferIn(deviceId: String, setup: UsbControlTransferParams, length: Int): UsbTransferResult {
        throw UsbUnsupportedException("USB controlTransferIn is not supported on JVM host OS '$osName'.")
    }

    override suspend fun controlTransferOut(deviceId: String, setup: UsbControlTransferParams, data: ByteArray?): UsbTransferResult {
        throw UsbUnsupportedException("USB controlTransferOut is not supported on JVM host OS '$osName'.")
    }

    override suspend fun transferIn(deviceId: String, endpointNumber: Int, length: Int): UsbTransferResult {
        throw UsbUnsupportedException("USB transferIn is not supported on JVM host OS '$osName'.")
    }

    override suspend fun transferOut(deviceId: String, endpointNumber: Int, data: ByteArray): UsbTransferResult {
        throw UsbUnsupportedException("USB transferOut is not supported on JVM host OS '$osName'.")
    }

    override suspend fun clearHalt(deviceId: String, direction: String, endpointNumber: Int) {
        throw UsbUnsupportedException("USB clearHalt is not supported on JVM host OS '$osName'.")
    }

    override suspend fun reset(deviceId: String) {
        throw UsbUnsupportedException("USB reset is not supported on JVM host OS '$osName'.")
    }

    override fun setConnectionListener(onConnect: ((UsbDeviceInfo) -> Unit)?, onDisconnect: ((UsbDeviceInfo) -> Unit)?) {
        lock.withLock {
            onConnectListener = onConnect
            onDisconnectListener = onDisconnect
        }
    }

    override fun dispose() {
        lock.withLock {
            onConnectListener = null
            onDisconnectListener = null
        }
    }

    private fun isLinux(): Boolean = osName.contains("linux")

    internal fun enumerateSysfsDevices(root: File = File("/sys/bus/usb/devices")): List<UsbDeviceInfo> {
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

    private fun readHexFile(file: File): Int? = readTextFile(file)?.removePrefix("0x")?.toIntOrNull(16)
    private fun readIntFile(file: File): Int? = readTextFile(file)?.toIntOrNull()
    private fun readTextFile(file: File): String? = try {
        if (file.isFile && file.canRead()) file.readText().trim().ifEmpty { null } else null
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }
}

internal actual fun createPlatformUsbProvider(): UsbProvider = JvmUsbProvider()
