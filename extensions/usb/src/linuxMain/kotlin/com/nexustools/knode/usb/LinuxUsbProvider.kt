@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.usb

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pin
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.set
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import platform.posix.EACCES
import platform.posix.ENOENT
import platform.posix.EPERM
import platform.posix.O_RDWR
import platform.posix.close
import platform.posix.closedir
import platform.posix.errno
import platform.posix.fclose
import platform.posix.fgets
import platform.posix.fopen
import platform.posix.ioctl
import platform.posix.open
import platform.posix.opendir
import platform.posix.readdir

/**
 * Linux (`linuxX64` & `linuxArm64`) [UsbProvider] reading `/sys/bus/usb/devices` descriptors and
 * performing raw `usbdevfs` ioctls on `/dev/bus/usb/BBB/DDD` when permitted.
 */
internal class LinuxUsbProvider : UsbProvider {
    override val backendId: String = "linux-sysfs-usbdevfs"
    override val isSupported: Boolean = true

    private val openFds = LinkedHashMap<String, Int>()
    private val claimedInterfaces = LinkedHashMap<String, MutableSet<Int>>()
    private var onConnectListener: ((UsbDeviceInfo) -> Unit)? = null
    private var onDisconnectListener: ((UsbDeviceInfo) -> Unit)? = null

    override suspend fun getDevices(): List<UsbDeviceInfo> {
        val dir = opendir("/sys/bus/usb/devices") ?: return emptyList()
        val out = ArrayList<UsbDeviceInfo>()
        try {
            while (true) {
                val entry = readdir(dir) ?: break
                val name = entry.pointed.d_name.toKString()
                if (name == "." || name == ".." || name.contains(':')) continue
                val base = "/sys/bus/usb/devices/$name"
                val vid = readHex("$base/idVendor") ?: continue
                val pid = readHex("$base/idProduct") ?: continue
                val devClass = readHex("$base/bDeviceClass") ?: 0
                val devSub = readHex("$base/bDeviceSubClass") ?: 0
                val devProto = readHex("$base/bDeviceProtocol") ?: 0
                val bcdDev = readHex("$base/bcdDevice") ?: 0x0100
                val bcdUsb = readHex("$base/bcdUSB") ?: 0x0200
                val mfg = readText("$base/manufacturer")
                val prod = readText("$base/product")
                val serial = readText("$base/serial")
                val busnum = readInt("$base/busnum")
                val devnum = readInt("$base/devnum")
                val devNode = if (busnum != null && devnum != null) {
                    "/dev/bus/usb/${busnum.toString().padStart(3, '0')}/${devnum.toString().padStart(3, '0')}"
                } else null
                val cfgVal = readInt("$base/bConfigurationValue") ?: 1
                val ifaces = readInterfaces(base, name, claimedInterfaces[name].orEmpty())
                val cfg = UsbConfigurationInfo(configurationValue = cfgVal, interfaces = ifaces)
                out.add(
                    UsbDeviceInfo(
                        id = name,
                        vendorId = vid,
                        productId = pid,
                        deviceClass = devClass,
                        deviceSubclass = devSub,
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
                        opened = name in openFds,
                        configuration = cfg,
                        configurations = listOf(cfg),
                        systemPath = devNode
                    )
                )
            }
        } finally {
            closedir(dir)
        }
        return out
    }

    override suspend fun scanDevices(filters: List<UsbDeviceFilter>): List<UsbDeviceInfo> = getDevices()

    override suspend fun open(deviceId: String): UsbDeviceInfo {
        val dev = getDevices().firstOrNull { it.id == deviceId }
            ?: throw UsbException(UsbException.NOT_FOUND_ERROR, "USB device '$deviceId' not found.")
        if (deviceId in openFds) return dev.copy(opened = true)
        val path = dev.systemPath
            ?: throw UsbException(UsbException.NOT_FOUND_ERROR, "Device node path unavailable for '$deviceId'.")
        val fd = open(path, O_RDWR)
        if (fd < 0) {
            val e = errno
            val errName = if (e == EACCES || e == EPERM) UsbException.SECURITY_ERROR else UsbException.NETWORK_ERROR
            throw UsbException(errName, "Unable to open '$path' (errno=$e).")
        }
        openFds[deviceId] = fd
        claimedInterfaces.getOrPut(deviceId) { LinkedHashSet() }
        return dev.copy(opened = true)
    }

    override suspend fun close(deviceId: String) {
        val fd = openFds.remove(deviceId) ?: return
        claimedInterfaces.remove(deviceId)
        close(fd)
    }

    override suspend fun selectConfiguration(deviceId: String, configurationValue: Int): UsbDeviceInfo {
        val fd = requireOpenFd(deviceId)
        val rc = memScoped {
            val cfg = alloc<IntVar>()
            cfg.value = configurationValue
            ioctl(fd, USBDEVFS_SETCONFIGURATION, cfg.ptr)
        }
        if (rc < 0) {
            throw UsbException(UsbException.NETWORK_ERROR, "USBDEVFS_SETCONFIGURATION failed (errno=$errno).")
        }
        return getDevices().firstOrNull { it.id == deviceId }?.copy(opened = true)
            ?: throw UsbException(UsbException.NOT_FOUND_ERROR, "USB device '$deviceId' not found.")
    }

    override suspend fun claimInterface(deviceId: String, interfaceNumber: Int): UsbDeviceInfo {
        val fd = requireOpenFd(deviceId)
        val rc = memScoped {
            val iface = alloc<UIntVar>()
            iface.value = interfaceNumber.toUInt()
            ioctl(fd, USBDEVFS_CLAIMINTERFACE, iface.ptr)
        }
        if (rc < 0) {
            throw UsbException(UsbException.NETWORK_ERROR, "USBDEVFS_CLAIMINTERFACE($interfaceNumber) failed (errno=$errno).")
        }
        claimedInterfaces.getOrPut(deviceId) { LinkedHashSet() }.add(interfaceNumber)
        return getDevices().firstOrNull { it.id == deviceId }?.copy(opened = true)
            ?: throw UsbException(UsbException.NOT_FOUND_ERROR, "USB device '$deviceId' not found.")
    }

    override suspend fun releaseInterface(deviceId: String, interfaceNumber: Int): UsbDeviceInfo {
        val fd = requireOpenFd(deviceId)
        val rc = memScoped {
            val iface = alloc<UIntVar>()
            iface.value = interfaceNumber.toUInt()
            ioctl(fd, USBDEVFS_RELEASEINTERFACE, iface.ptr)
        }
        if (rc < 0) {
            throw UsbException(UsbException.NETWORK_ERROR, "USBDEVFS_RELEASEINTERFACE($interfaceNumber) failed (errno=$errno).")
        }
        claimedInterfaces[deviceId]?.remove(interfaceNumber)
        return getDevices().firstOrNull { it.id == deviceId }?.copy(opened = true)
            ?: throw UsbException(UsbException.NOT_FOUND_ERROR, "USB device '$deviceId' not found.")
    }

    override suspend fun selectAlternateInterface(deviceId: String, interfaceNumber: Int, alternateSetting: Int): UsbDeviceInfo {
        val fd = requireOpenFd(deviceId)
        val rc = memScoped {
            val buf = allocArray<IntVar>(2)
            buf[0] = interfaceNumber
            buf[1] = alternateSetting
            ioctl(fd, USBDEVFS_SETINTERFACE, buf)
        }
        if (rc < 0) {
            throw UsbException(UsbException.NETWORK_ERROR, "USBDEVFS_SETINTERFACE failed (errno=$errno).")
        }
        return getDevices().firstOrNull { it.id == deviceId }?.copy(opened = true)
            ?: throw UsbException(UsbException.NOT_FOUND_ERROR, "USB device '$deviceId' not found.")
    }

    override suspend fun controlTransferIn(
        deviceId: String,
        setup: UsbControlTransferParams,
        length: Int
    ): UsbTransferResult {
        val fd = requireOpenFd(deviceId)
        val buffer = ByteArray(length.coerceAtLeast(1))
        val rc = memScoped {
            val ctrl = allocArray<ByteVar>(24)
            val bmReq = setup.toBmRequestType(directionIn = true)
            ctrl[0] = bmReq.toByte()
            ctrl[1] = setup.request.toByte()
            ctrl[2] = (setup.value and 0xFF).toByte()
            ctrl[3] = ((setup.value ushr 8) and 0xFF).toByte()
            ctrl[4] = (setup.index and 0xFF).toByte()
            ctrl[5] = ((setup.index ushr 8) and 0xFF).toByte()
            ctrl[6] = (length and 0xFF).toByte()
            ctrl[7] = ((length ushr 8) and 0xFF).toByte()
            // timeout = 5000ms (little-endian uint32 at offset 8)
            val timeout = 5000
            ctrl[8] = (timeout and 0xFF).toByte()
            ctrl[9] = ((timeout ushr 8) and 0xFF).toByte()
            ctrl[10] = ((timeout ushr 16) and 0xFF).toByte()
            ctrl[11] = ((timeout ushr 24) and 0xFF).toByte()
            val pinned = buffer.pin()
            try {
                val ptrVal = pinned.addressOf(0).toLong()
                for (b in 0 until 8) {
                    ctrl[16 + b] = ((ptrVal ushr (b * 8)) and 0xFFL).toByte()
                }
                ioctl(fd, USBDEVFS_CONTROL, ctrl)
            } finally {
                pinned.unpin()
            }
        }
        if (rc < 0) {
            throw UsbException(UsbException.NETWORK_ERROR, "USBDEVFS_CONTROL IN failed (errno=$errno).")
        }
        return UsbTransferResult(status = UsbTransferStatus.OK, data = buffer.copyOf(rc.coerceIn(0, length)))
    }

    override suspend fun controlTransferOut(
        deviceId: String,
        setup: UsbControlTransferParams,
        data: ByteArray?
    ): UsbTransferResult {
        val fd = requireOpenFd(deviceId)
        val payload = data ?: ByteArray(0)
        val rc = memScoped {
            val ctrl = allocArray<ByteVar>(24)
            val bmReq = setup.toBmRequestType(directionIn = false)
            ctrl[0] = bmReq.toByte()
            ctrl[1] = setup.request.toByte()
            ctrl[2] = (setup.value and 0xFF).toByte()
            ctrl[3] = ((setup.value ushr 8) and 0xFF).toByte()
            ctrl[4] = (setup.index and 0xFF).toByte()
            ctrl[5] = ((setup.index ushr 8) and 0xFF).toByte()
            ctrl[6] = (payload.size and 0xFF).toByte()
            ctrl[7] = ((payload.size ushr 8) and 0xFF).toByte()
            val timeout = 5000
            ctrl[8] = (timeout and 0xFF).toByte()
            ctrl[9] = ((timeout ushr 8) and 0xFF).toByte()
            ctrl[10] = ((timeout ushr 16) and 0xFF).toByte()
            ctrl[11] = ((timeout ushr 24) and 0xFF).toByte()
            val backing = if (payload.isEmpty()) ByteArray(1) else payload
            val pinned = backing.pin()
            try {
                val ptrVal = if (payload.isEmpty()) 0L else pinned.addressOf(0).toLong()
                for (b in 0 until 8) {
                    ctrl[16 + b] = ((ptrVal ushr (b * 8)) and 0xFFL).toByte()
                }
                ioctl(fd, USBDEVFS_CONTROL, ctrl)
            } finally {
                pinned.unpin()
            }
        }
        if (rc < 0) {
            throw UsbException(UsbException.NETWORK_ERROR, "USBDEVFS_CONTROL OUT failed (errno=$errno).")
        }
        return UsbTransferResult(status = UsbTransferStatus.OK, bytesWritten = rc.coerceAtLeast(0))
    }

    override suspend fun transferIn(deviceId: String, endpointNumber: Int, length: Int): UsbTransferResult {
        val fd = requireOpenFd(deviceId)
        val buffer = ByteArray(length.coerceAtLeast(1))
        val ep = (endpointNumber and 0x0F) or 0x80
        val rc = runBulkIoctl(fd, ep, buffer, length)
        if (rc < 0) {
            throw UsbException(UsbException.NETWORK_ERROR, "USBDEVFS_BULK IN failed (errno=$errno).")
        }
        return UsbTransferResult(status = UsbTransferStatus.OK, data = buffer.copyOf(rc.coerceIn(0, length)))
    }

    override suspend fun transferOut(deviceId: String, endpointNumber: Int, data: ByteArray): UsbTransferResult {
        val fd = requireOpenFd(deviceId)
        val ep = endpointNumber and 0x0F
        val backing = if (data.isEmpty()) ByteArray(1) else data
        val rc = runBulkIoctl(fd, ep, backing, data.size)
        if (rc < 0) {
            throw UsbException(UsbException.NETWORK_ERROR, "USBDEVFS_BULK OUT failed (errno=$errno).")
        }
        return UsbTransferResult(status = UsbTransferStatus.OK, bytesWritten = rc.coerceAtLeast(0))
    }

    override suspend fun clearHalt(deviceId: String, direction: String, endpointNumber: Int) {
        val fd = requireOpenFd(deviceId)
        val ep = (endpointNumber and 0x0F) or if (direction == "in") 0x80 else 0x00
        val rc = memScoped {
            val epVar = alloc<UIntVar>()
            epVar.value = ep.toUInt()
            ioctl(fd, USBDEVFS_CLEAR_HALT, epVar.ptr)
        }
        if (rc < 0) {
            throw UsbException(UsbException.NETWORK_ERROR, "USBDEVFS_CLEAR_HALT failed (errno=$errno).")
        }
    }

    override suspend fun reset(deviceId: String) {
        val fd = requireOpenFd(deviceId)
        val rc = ioctl(fd, USBDEVFS_RESET)
        if (rc < 0) {
            throw UsbException(UsbException.NETWORK_ERROR, "USBDEVFS_RESET failed (errno=$errno).")
        }
    }

    override fun setConnectionListener(onConnect: ((UsbDeviceInfo) -> Unit)?, onDisconnect: ((UsbDeviceInfo) -> Unit)?) {
        onConnectListener = onConnect
        onDisconnectListener = onDisconnect
    }

    override fun dispose() {
        for (fd in openFds.values) {
            close(fd)
        }
        openFds.clear()
        claimedInterfaces.clear()
        onConnectListener = null
        onDisconnectListener = null
    }

    private fun runBulkIoctl(fd: Int, ep: Int, buffer: ByteArray, length: Int): Int = memScoped {
        val bulk = allocArray<ByteVar>(24)
        bulk[0] = (ep and 0xFF).toByte()
        bulk[4] = (length and 0xFF).toByte()
        bulk[5] = ((length ushr 8) and 0xFF).toByte()
        bulk[6] = ((length ushr 16) and 0xFF).toByte()
        bulk[7] = ((length ushr 24) and 0xFF).toByte()
        val timeout = 5000
        bulk[8] = (timeout and 0xFF).toByte()
        bulk[9] = ((timeout ushr 8) and 0xFF).toByte()
        bulk[10] = ((timeout ushr 16) and 0xFF).toByte()
        bulk[11] = ((timeout ushr 24) and 0xFF).toByte()
        val pinned = buffer.pin()
        try {
            val ptrVal = pinned.addressOf(0).toLong()
            for (b in 0 until 8) {
                bulk[16 + b] = ((ptrVal ushr (b * 8)) and 0xFFL).toByte()
            }
            ioctl(fd, USBDEVFS_BULK, bulk)
        } finally {
            pinned.unpin()
        }
    }

    private fun requireOpenFd(deviceId: String): Int =
        openFds[deviceId]
            ?: throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")

    private fun readInterfaces(devicePath: String, prefix: String, claimed: Set<Int>): List<UsbInterfaceInfo> {
        val dir = opendir(devicePath) ?: return emptyList()
        val out = ArrayList<UsbInterfaceInfo>()
        try {
            while (true) {
                val entry = readdir(dir) ?: break
                val sub = entry.pointed.d_name.toKString()
                if (!sub.startsWith("$prefix:")) continue
                val ifacePath = "$devicePath/$sub"
                val ifaceNum = readHex("$ifacePath/bInterfaceNumber") ?: continue
                val altSet = readHex("$ifacePath/bAlternateSetting") ?: 0
                val iClass = readHex("$ifacePath/bInterfaceClass") ?: 0
                val iSub = readHex("$ifacePath/bInterfaceSubClass") ?: 0
                val iProto = readHex("$ifacePath/bInterfaceProtocol") ?: 0
                val iName = readText("$ifacePath/interface")
                val endpoints = readEndpoints(ifacePath)
                val alt = UsbAlternateInterfaceInfo(altSet, iClass, iSub, iProto, iName, endpoints)
                out.add(UsbInterfaceInfo(ifaceNum, alt, listOf(alt), claimed = ifaceNum in claimed))
            }
        } finally {
            closedir(dir)
        }
        return out.sortedBy { it.interfaceNumber }
    }

    private fun readEndpoints(ifacePath: String): List<UsbEndpointInfo> {
        val dir = opendir(ifacePath) ?: return emptyList()
        val eps = ArrayList<UsbEndpointInfo>()
        try {
            while (true) {
                val entry = readdir(dir) ?: break
                val name = entry.pointed.d_name.toKString()
                if (!name.startsWith("ep_")) continue
                val epPath = "$ifacePath/$name"
                val addr = readHex("$epPath/bEndpointAddress") ?: continue
                val attrs = readHex("$epPath/bmAttributes") ?: 0
                val maxPkt = readHex("$epPath/wMaxPacketSize") ?: 64
                val num = addr and 0x0F
                val dirStr = if ((addr and 0x80) != 0) "in" else "out"
                val typeStr = when (attrs and 0x03) {
                    1 -> "isochronous"
                    2 -> "bulk"
                    3 -> "interrupt"
                    else -> "control"
                }
                eps.add(UsbEndpointInfo(num, dirStr, typeStr, maxPkt))
            }
        } finally {
            closedir(dir)
        }
        return eps
    }

    private fun readHex(path: String): Int? = readText(path)?.removePrefix("0x")?.toIntOrNull(16)
    private fun readInt(path: String): Int? = readText(path)?.toIntOrNull()
    private fun readText(path: String): String? = memScoped {
        val fp = fopen(path, "r") ?: return@memScoped null
        try {
            val buf = allocArray<ByteVar>(512)
            val sb = StringBuilder()
            while (fgets(buf, 512, fp) != null) {
                sb.append(buf.toKString())
            }
            sb.toString().trim().ifEmpty { null }
        } finally {
            fclose(fp)
        }
    }

    private companion object {
        const val USBDEVFS_CONTROL: ULong = 0xC0185500uL
        const val USBDEVFS_BULK: ULong = 0xC0185502uL
        const val USBDEVFS_SETINTERFACE: ULong = 0x80085504uL
        const val USBDEVFS_SETCONFIGURATION: ULong = 0x80045505uL
        const val USBDEVFS_CLAIMINTERFACE: ULong = 0x8004550FuL
        const val USBDEVFS_RELEASEINTERFACE: ULong = 0x80045510uL
        const val USBDEVFS_RESET: ULong = 0x00005514uL
        const val USBDEVFS_CLEAR_HALT: ULong = 0x80045515uL
    }
}
