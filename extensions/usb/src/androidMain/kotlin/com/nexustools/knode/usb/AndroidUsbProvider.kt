package com.nexustools.knode.usb

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager as AndroidNativeUsbManager
import android.os.Build
import com.nexustools.knode.mobile.android.KNodeAndroidRuntime
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.system.io.KNodeIoDispatcher

/**
 * Android [UsbProvider] backed by `android.hardware.usb.UsbManager`, `UsbDevice`, and
 * `UsbDeviceConnection`.
 */
internal class AndroidUsbProvider(
    private val contextProvider: () -> Context? = {
        KNodeAndroidRuntime.applicationContextOrNull()
    }
) : UsbProvider {
    override val backendId: String = "android-usb-host"

    private val lock = KNodePlatformLock()
    private val openConnections = LinkedHashMap<String, UsbDeviceConnection>()
    private val openDevices = LinkedHashMap<String, UsbDevice>()
    private val claimedInterfacesByDevice = LinkedHashMap<String, LinkedHashMap<Int, UsbInterface>>()
    private var onConnectListener: ((UsbDeviceInfo) -> Unit)? = null
    private var onDisconnectListener: ((UsbDeviceInfo) -> Unit)? = null

    private fun resolveManager(): AndroidNativeUsbManager? {
        val ctx = contextProvider() ?: return null
        return ctx.getSystemService(Context.USB_SERVICE) as? AndroidNativeUsbManager
    }

    override val isSupported: Boolean
        get() {
            val ctx = contextProvider() ?: return false
            val pm = ctx.packageManager ?: return false
            return pm.hasSystemFeature(PackageManager.FEATURE_USB_HOST) && resolveManager() != null
        }

    override suspend fun getDevices(): List<UsbDeviceInfo> {
        val mgr = resolveManager() ?: return emptyList()
        return mgr.deviceList.values.map { dev -> toDeviceInfoSnapshot(dev) }
    }

    override suspend fun scanDevices(filters: List<UsbDeviceFilter>): List<UsbDeviceInfo> {
        if (!isSupported) {
            throw UsbUnsupportedException("Android USB Host is unavailable.")
        }
        return getDevices()
    }

    override suspend fun open(deviceId: String): UsbDeviceInfo {
        val mgr = resolveManager()
            ?: throw UsbUnsupportedException("Android UsbManager unavailable.")
        val dev = mgr.deviceList.values.firstOrNull { it.deviceName == deviceId || it.deviceId.toString() == deviceId }
            ?: throw UsbException(UsbException.NOT_FOUND_ERROR, "USB device '$deviceId' not found.")
        if (!mgr.hasPermission(dev)) {
            throw UsbException(UsbException.SECURITY_ERROR, "Android USB permission has not been granted for '$deviceId'.")
        }
        val existing = lock.withLock { openConnections[dev.deviceName] }
        if (existing != null) {
            return toDeviceInfoSnapshot(dev)
        }
        val opened = KNodeIoDispatcher.shared.run { mgr.openDevice(dev) }
            ?: throw UsbException(UsbException.NETWORK_ERROR, "openDevice() failed for '$deviceId'.")
        var duplicateToClose: UsbDeviceConnection? = null
        lock.withLock {
            if (dev.deviceName in openConnections) {
                duplicateToClose = opened
            } else {
                openConnections[dev.deviceName] = opened
                openDevices[dev.deviceName] = dev
                claimedInterfacesByDevice.getOrPut(dev.deviceName) { LinkedHashMap() }
            }
        }
        duplicateToClose?.let { KNodeIoDispatcher.shared.run { it.close() } }
        return toDeviceInfoSnapshot(dev)
    }

    override suspend fun close(deviceId: String) {
        val (conn, claimed) = lock.withLock {
            val c = openConnections.remove(deviceId)
            val ifaces = claimedInterfacesByDevice.remove(deviceId)?.values?.toList().orEmpty()
            openDevices.remove(deviceId)
            c to ifaces
        }
        if (conn == null) return
        KNodeIoDispatcher.shared.run {
            var failure: RuntimeException? = null
            for (iface in claimed) {
                try {
                    conn.releaseInterface(iface)
                } catch (e: RuntimeException) {
                    if (failure == null) failure = e else failure.addSuppressed(e)
                }
            }
            try {
                conn.close()
            } catch (e: RuntimeException) {
                if (failure == null) failure = e else failure.addSuppressed(e)
            }
            failure?.let { throw it }
        }
    }

    override suspend fun selectConfiguration(deviceId: String, configurationValue: Int): UsbDeviceInfo {
        val (dev, conn) = requireOpenDeviceAndConn(deviceId)
        for (i in 0 until dev.configurationCount) {
            val cfg = dev.getConfiguration(i)
            if (cfg.id == configurationValue) {
                val ok = KNodeIoDispatcher.shared.run { conn.setConfiguration(cfg) }
                if (!ok) {
                    throw UsbException(UsbException.NETWORK_ERROR, "setConfiguration($configurationValue) failed.")
                }
                return toDeviceInfoSnapshot(dev)
            }
        }
        throw UsbException(UsbException.NOT_FOUND_ERROR, "Configuration $configurationValue not found on '$deviceId'.")
    }

    override suspend fun claimInterface(deviceId: String, interfaceNumber: Int): UsbDeviceInfo {
        val (dev, conn) = requireOpenDeviceAndConn(deviceId)
        val iface = findInterface(dev, interfaceNumber)
            ?: throw UsbException(UsbException.NOT_FOUND_ERROR, "Interface $interfaceNumber not found.")
        val ok = KNodeIoDispatcher.shared.run { conn.claimInterface(iface, true) }
        if (!ok) {
            throw UsbException(UsbException.NETWORK_ERROR, "claimInterface($interfaceNumber) failed.")
        }
        lock.withLock {
            if (deviceId in openConnections) {
                claimedInterfacesByDevice.getOrPut(deviceId) { LinkedHashMap() }[interfaceNumber] = iface
            }
        }
        return toDeviceInfoSnapshot(dev)
    }

    override suspend fun releaseInterface(deviceId: String, interfaceNumber: Int): UsbDeviceInfo {
        val (dev, conn) = requireOpenDeviceAndConn(deviceId)
        val iface = lock.withLock {
            claimedInterfacesByDevice[deviceId]?.remove(interfaceNumber)
        } ?: findInterface(dev, interfaceNumber)
        if (iface != null) {
            KNodeIoDispatcher.shared.run { conn.releaseInterface(iface) }
        }
        return toDeviceInfoSnapshot(dev)
    }

    override suspend fun selectAlternateInterface(deviceId: String, interfaceNumber: Int, alternateSetting: Int): UsbDeviceInfo {
        val (dev, conn) = requireOpenDeviceAndConn(deviceId)
        for (i in 0 until dev.interfaceCount) {
            val iface = dev.getInterface(i)
            if (iface.id == interfaceNumber && iface.alternateSetting == alternateSetting) {
                val ok = KNodeIoDispatcher.shared.run { conn.setInterface(iface) }
                if (!ok) {
                    throw UsbException(UsbException.NETWORK_ERROR, "setInterface failed.")
                }
                lock.withLock {
                    if (deviceId in openConnections) {
                        claimedInterfacesByDevice.getOrPut(deviceId) { LinkedHashMap() }[interfaceNumber] = iface
                    }
                }
                return toDeviceInfoSnapshot(dev)
            }
        }
        throw UsbException(UsbException.NOT_FOUND_ERROR, "Alternate interface $alternateSetting not found.")
    }

    override suspend fun controlTransferIn(deviceId: String, setup: UsbControlTransferParams, length: Int): UsbTransferResult {
        val conn = requireOpenConn(deviceId)
        val buf = ByteArray(length)
        val bmReq = setup.toBmRequestType(directionIn = true)
        val count = KNodeIoDispatcher.shared.run {
            conn.controlTransfer(
                bmReq,
                setup.request,
                setup.value,
                setup.index,
                buf,
                length,
                5000
            )
        }
        if (count < 0) {
            throw UsbException(UsbException.NETWORK_ERROR, "controlTransferIn failed ($count).")
        }
        return UsbTransferResult(status = UsbTransferStatus.OK, data = buf.copyOf(count))
    }

    override suspend fun controlTransferOut(deviceId: String, setup: UsbControlTransferParams, data: ByteArray?): UsbTransferResult {
        val conn = requireOpenConn(deviceId)
        val payload = data ?: ByteArray(0)
        val bmReq = setup.toBmRequestType(directionIn = false)
        val count = KNodeIoDispatcher.shared.run {
            conn.controlTransfer(
                bmReq,
                setup.request,
                setup.value,
                setup.index,
                payload,
                payload.size,
                5000
            )
        }
        if (count < 0) {
            throw UsbException(UsbException.NETWORK_ERROR, "controlTransferOut failed ($count).")
        }
        return UsbTransferResult(status = UsbTransferStatus.OK, bytesWritten = count)
    }

    override suspend fun transferIn(deviceId: String, endpointNumber: Int, length: Int): UsbTransferResult {
        val (conn, ep) = lock.withLock {
            val c = openConnections[deviceId]
                ?: throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
            val endpoint = findClaimedEndpointLocked(deviceId, endpointNumber, UsbConstants.USB_DIR_IN)
                ?: throw UsbException(UsbException.NOT_FOUND_ERROR, "IN endpoint $endpointNumber not found on claimed interfaces.")
            c to endpoint
        }
        val buf = ByteArray(length)
        val count = KNodeIoDispatcher.shared.run { conn.bulkTransfer(ep, buf, length, 5000) }
        if (count < 0) {
            throw UsbException(UsbException.NETWORK_ERROR, "transferIn failed ($count).")
        }
        return UsbTransferResult(status = UsbTransferStatus.OK, data = buf.copyOf(count))
    }

    override suspend fun transferOut(deviceId: String, endpointNumber: Int, data: ByteArray): UsbTransferResult {
        val (conn, ep) = lock.withLock {
            val c = openConnections[deviceId]
                ?: throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
            val endpoint = findClaimedEndpointLocked(deviceId, endpointNumber, UsbConstants.USB_DIR_OUT)
                ?: throw UsbException(UsbException.NOT_FOUND_ERROR, "OUT endpoint $endpointNumber not found on claimed interfaces.")
            c to endpoint
        }
        val count = KNodeIoDispatcher.shared.run { conn.bulkTransfer(ep, data, data.size, 5000) }
        if (count < 0) {
            throw UsbException(UsbException.NETWORK_ERROR, "transferOut failed ($count).")
        }
        return UsbTransferResult(status = UsbTransferStatus.OK, bytesWritten = count)
    }

    override suspend fun clearHalt(deviceId: String, direction: String, endpointNumber: Int) {
        val dirBit = if (direction == "in") 0x80 else 0x00
        controlTransferOut(
            deviceId,
            UsbControlTransferParams("standard", "endpoint", 0x01, 0x00, endpointNumber or dirBit),
            null
        )
    }

    override suspend fun reset(deviceId: String) {
        val (dev, conn) = requireOpenDeviceAndConn(deviceId)
        if (dev.configurationCount > 0) {
            KNodeIoDispatcher.shared.run { conn.setConfiguration(dev.getConfiguration(0)) }
        }
    }

    override fun setConnectionListener(onConnect: ((UsbDeviceInfo) -> Unit)?, onDisconnect: ((UsbDeviceInfo) -> Unit)?) {
        lock.withLock {
            onConnectListener = onConnect
            onDisconnectListener = onDisconnect
        }
    }

    override fun dispose() {
        val toClose = lock.withLock {
            val list = openConnections.values.toList()
            openConnections.clear()
            openDevices.clear()
            claimedInterfacesByDevice.clear()
            onConnectListener = null
            onDisconnectListener = null
            list
        }
        for (conn in toClose) {
            conn.close()
        }
    }

    private fun requireOpenConn(deviceId: String): UsbDeviceConnection = lock.withLock {
        openConnections[deviceId]
            ?: throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
    }

    private fun requireOpenDeviceAndConn(deviceId: String): Pair<UsbDevice, UsbDeviceConnection> = lock.withLock {
        val dev = openDevices[deviceId]
            ?: throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
        val conn = openConnections[deviceId]
            ?: throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
        dev to conn
    }

    private fun toDeviceInfoSnapshot(dev: UsbDevice): UsbDeviceInfo {
        val (opened, claimedSet) = lock.withLock {
            val isOpened = openConnections.containsKey(dev.deviceName)
            val set = claimedInterfacesByDevice[dev.deviceName]?.keys?.toSet().orEmpty()
            isOpened to set
        }
        return toDeviceInfo(dev, opened, claimedSet)
    }

    private fun findInterface(dev: UsbDevice, interfaceNumber: Int): UsbInterface? {
        for (i in 0 until dev.interfaceCount) {
            val iface = dev.getInterface(i)
            if (iface.id == interfaceNumber) return iface
        }
        return null
    }

    private fun findClaimedEndpointLocked(deviceId: String, epNumber: Int, dir: Int): UsbEndpoint? {
        val claimed = claimedInterfacesByDevice[deviceId]?.values ?: return null
        for (iface in claimed) {
            for (i in 0 until iface.endpointCount) {
                val ep = iface.getEndpoint(i)
                if (ep.endpointNumber == epNumber && ep.direction == dir) return ep
            }
        }
        return null
    }

    private fun toDeviceInfo(dev: UsbDevice, opened: Boolean, claimedSet: Set<Int>): UsbDeviceInfo {
        val configs = (0 until dev.configurationCount).map { idx ->
            val cfg = dev.getConfiguration(idx)
            val ifaces = (0 until cfg.interfaceCount).map { iIdx ->
                val iface = cfg.getInterface(iIdx)
                val eps = (0 until iface.endpointCount).map { eIdx ->
                    val ep = iface.getEndpoint(eIdx)
                    UsbEndpointInfo(
                        endpointNumber = ep.endpointNumber,
                        direction = if (ep.direction == UsbConstants.USB_DIR_IN) "in" else "out",
                        type = when (ep.type) {
                            UsbConstants.USB_ENDPOINT_XFER_ISOC -> "isochronous"
                            UsbConstants.USB_ENDPOINT_XFER_BULK -> "bulk"
                            UsbConstants.USB_ENDPOINT_XFER_INT -> "interrupt"
                            else -> "control"
                        },
                        packetSize = ep.maxPacketSize
                    )
                }
                val alt = UsbAlternateInterfaceInfo(
                    alternateSetting = iface.alternateSetting,
                    interfaceClass = iface.interfaceClass,
                    interfaceSubclass = iface.interfaceSubclass,
                    interfaceProtocol = iface.interfaceProtocol,
                    interfaceName = iface.name,
                    endpoints = eps
                )
                UsbInterfaceInfo(
                    interfaceNumber = iface.id,
                    alternate = alt,
                    alternates = listOf(alt),
                    claimed = iface.id in claimedSet
                )
            }
            UsbConfigurationInfo(
                configurationValue = cfg.id,
                configurationName = cfg.name,
                interfaces = ifaces
            )
        }
        val serial = try {
            if (Build.VERSION.SDK_INT >= 21) dev.serialNumber else null
        } catch (_: SecurityException) {
            null
        }
        return UsbDeviceInfo(
            id = dev.deviceName,
            vendorId = dev.vendorId,
            productId = dev.productId,
            deviceClass = dev.deviceClass,
            deviceSubclass = dev.deviceSubclass,
            deviceProtocol = dev.deviceProtocol,
            manufacturerName = dev.manufacturerName,
            productName = dev.productName,
            serialNumber = serial,
            opened = opened,
            configuration = configs.firstOrNull(),
            configurations = configs,
            systemPath = dev.deviceName
        )
    }
}

internal actual fun createPlatformUsbProvider(): UsbProvider = AndroidUsbProvider()
