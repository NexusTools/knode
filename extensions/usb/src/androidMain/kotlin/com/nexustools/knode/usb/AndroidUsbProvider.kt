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
import java.util.concurrent.ConcurrentHashMap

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

    private val openConnections = ConcurrentHashMap<String, UsbDeviceConnection>()
    private val openDevices = ConcurrentHashMap<String, UsbDevice>()
    private val claimedInterfacesByDevice = ConcurrentHashMap<String, MutableMap<Int, UsbInterface>>()
    private var onConnectListener: ((UsbDeviceInfo) -> Unit)? = null
    private var onDisconnectListener: ((UsbDeviceInfo) -> Unit)? = null

    private fun resolveManager(): AndroidNativeUsbManager? {
        val ctx = contextProvider() ?: return null
        return ctx.getSystemService(Context.USB_SERVICE) as? AndroidNativeUsbManager
    }

    override val isSupported: Boolean
        get() {
            val ctx = contextProvider() ?: return false
            val hasHost = try {
                ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST)
            } catch (_: Throwable) {
                false
            }
            return hasHost && resolveManager() != null
        }

    override suspend fun getDevices(): List<UsbDeviceInfo> {
        val mgr = resolveManager() ?: return emptyList()
        return mgr.deviceList.values.map { dev -> toDeviceInfo(dev) }
    }

    override suspend fun scanDevices(filters: List<UsbDeviceFilter>): List<UsbDeviceInfo> {
        if (!isSupported) {
            throw UsbException(UsbException.NOT_SUPPORTED_ERROR, "Android USB Host is unavailable.")
        }
        return getDevices()
    }

    override suspend fun open(deviceId: String): UsbDeviceInfo {
        val mgr = resolveManager()
            ?: throw UsbException(UsbException.NOT_SUPPORTED_ERROR, "Android UsbManager unavailable.")
        val dev = mgr.deviceList.values.firstOrNull { it.deviceName == deviceId || it.deviceId.toString() == deviceId }
            ?: throw UsbException(UsbException.NOT_FOUND_ERROR, "USB device '$deviceId' not found.")
        if (!mgr.hasPermission(dev)) {
            throw UsbException(UsbException.SECURITY_ERROR, "Android USB permission has not been granted for '$deviceId'.")
        }
        val conn = openConnections[dev.deviceName] ?: mgr.openDevice(dev)
            ?: throw UsbException(UsbException.NETWORK_ERROR, "openDevice() failed for '$deviceId'.")
        openConnections[dev.deviceName] = conn
        openDevices[dev.deviceName] = dev
        claimedInterfacesByDevice.putIfAbsent(dev.deviceName, ConcurrentHashMap())
        return toDeviceInfo(dev)
    }

    override suspend fun close(deviceId: String) {
        val conn = openConnections.remove(deviceId) ?: return
        val claimed = claimedInterfacesByDevice.remove(deviceId)
        claimed?.values?.forEach { iface ->
            try {
                conn.releaseInterface(iface)
            } catch (_: Throwable) {
            }
        }
        openDevices.remove(deviceId)
        try {
            conn.close()
        } catch (_: Throwable) {
        }
    }

    override suspend fun selectConfiguration(deviceId: String, configurationValue: Int): UsbDeviceInfo {
        val dev = openDevices[deviceId]
            ?: throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
        val conn = openConnections[deviceId]
            ?: throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
        for (i in 0 until dev.configurationCount) {
            val cfg = dev.getConfiguration(i)
            if (cfg.id == configurationValue) {
                if (!conn.setConfiguration(cfg)) {
                    throw UsbException(UsbException.NETWORK_ERROR, "setConfiguration($configurationValue) failed.")
                }
                return toDeviceInfo(dev)
            }
        }
        throw UsbException(UsbException.NOT_FOUND_ERROR, "Configuration $configurationValue not found on '$deviceId'.")
    }

    override suspend fun claimInterface(deviceId: String, interfaceNumber: Int): UsbDeviceInfo {
        val dev = openDevices[deviceId]
            ?: throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
        val conn = openConnections[deviceId]
            ?: throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
        val iface = findInterface(dev, interfaceNumber)
            ?: throw UsbException(UsbException.NOT_FOUND_ERROR, "Interface $interfaceNumber not found.")
        if (!conn.claimInterface(iface, true)) {
            throw UsbException(UsbException.NETWORK_ERROR, "claimInterface($interfaceNumber) failed.")
        }
        claimedInterfacesByDevice.getOrPut(deviceId) { ConcurrentHashMap() }[interfaceNumber] = iface
        return toDeviceInfo(dev)
    }

    override suspend fun releaseInterface(deviceId: String, interfaceNumber: Int): UsbDeviceInfo {
        val dev = openDevices[deviceId]
            ?: throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
        val conn = openConnections[deviceId]
            ?: throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
        val iface = claimedInterfacesByDevice[deviceId]?.remove(interfaceNumber) ?: findInterface(dev, interfaceNumber)
        if (iface != null) {
            conn.releaseInterface(iface)
        }
        return toDeviceInfo(dev)
    }

    override suspend fun selectAlternateInterface(deviceId: String, interfaceNumber: Int, alternateSetting: Int): UsbDeviceInfo {
        val dev = openDevices[deviceId]
            ?: throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
        val conn = openConnections[deviceId]
            ?: throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
        for (i in 0 until dev.interfaceCount) {
            val iface = dev.getInterface(i)
            if (iface.id == interfaceNumber && iface.alternateSetting == alternateSetting) {
                if (!conn.setInterface(iface)) {
                    throw UsbException(UsbException.NETWORK_ERROR, "setInterface failed.")
                }
                claimedInterfacesByDevice.getOrPut(deviceId) { ConcurrentHashMap() }[interfaceNumber] = iface
                return toDeviceInfo(dev)
            }
        }
        throw UsbException(UsbException.NOT_FOUND_ERROR, "Alternate interface $alternateSetting not found.")
    }

    override suspend fun controlTransferIn(deviceId: String, setup: UsbControlTransferParams, length: Int): UsbTransferResult {
        val conn = openConnections[deviceId]
            ?: throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
        val buf = ByteArray(length)
        val count = conn.controlTransfer(
            setup.toBmRequestType(directionIn = true),
            setup.request,
            setup.value,
            setup.index,
            buf,
            length,
            5000
        )
        if (count < 0) {
            throw UsbException(UsbException.NETWORK_ERROR, "controlTransferIn failed ($count).")
        }
        return UsbTransferResult(status = UsbTransferStatus.OK, data = buf.copyOf(count))
    }

    override suspend fun controlTransferOut(deviceId: String, setup: UsbControlTransferParams, data: ByteArray?): UsbTransferResult {
        val conn = openConnections[deviceId]
            ?: throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
        val payload = data ?: ByteArray(0)
        val count = conn.controlTransfer(
            setup.toBmRequestType(directionIn = false),
            setup.request,
            setup.value,
            setup.index,
            payload,
            payload.size,
            5000
        )
        if (count < 0) {
            throw UsbException(UsbException.NETWORK_ERROR, "controlTransferOut failed ($count).")
        }
        return UsbTransferResult(status = UsbTransferStatus.OK, bytesWritten = count)
    }

    override suspend fun transferIn(deviceId: String, endpointNumber: Int, length: Int): UsbTransferResult {
        val conn = openConnections[deviceId]
            ?: throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
        val ep = findClaimedEndpoint(deviceId, endpointNumber, UsbConstants.USB_DIR_IN)
            ?: throw UsbException(UsbException.NOT_FOUND_ERROR, "IN endpoint $endpointNumber not found on claimed interfaces.")
        val buf = ByteArray(length)
        val count = conn.bulkTransfer(ep, buf, length, 5000)
        if (count < 0) {
            throw UsbException(UsbException.NETWORK_ERROR, "transferIn failed ($count).")
        }
        return UsbTransferResult(status = UsbTransferStatus.OK, data = buf.copyOf(count))
    }

    override suspend fun transferOut(deviceId: String, endpointNumber: Int, data: ByteArray): UsbTransferResult {
        val conn = openConnections[deviceId]
            ?: throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
        val ep = findClaimedEndpoint(deviceId, endpointNumber, UsbConstants.USB_DIR_OUT)
            ?: throw UsbException(UsbException.NOT_FOUND_ERROR, "OUT endpoint $endpointNumber not found on claimed interfaces.")
        val count = conn.bulkTransfer(ep, data, data.size, 5000)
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
        val conn = openConnections[deviceId]
            ?: throw UsbException(UsbException.INVALID_STATE_ERROR, "USB device '$deviceId' is not open.")
        // Re-select current configuration or close/reopen
        val dev = openDevices[deviceId] ?: return
        if (dev.configurationCount > 0) {
            conn.setConfiguration(dev.getConfiguration(0))
        }
    }

    override fun setConnectionListener(onConnect: ((UsbDeviceInfo) -> Unit)?, onDisconnect: ((UsbDeviceInfo) -> Unit)?) {
        onConnectListener = onConnect
        onDisconnectListener = onDisconnect
    }

    override fun dispose() {
        for (id in openConnections.keys.toList()) {
            openConnections.remove(id)?.close()
        }
        openDevices.clear()
        claimedInterfacesByDevice.clear()
        onConnectListener = null
        onDisconnectListener = null
    }

    private fun findInterface(dev: UsbDevice, interfaceNumber: Int): UsbInterface? {
        for (i in 0 until dev.interfaceCount) {
            val iface = dev.getInterface(i)
            if (iface.id == interfaceNumber) return iface
        }
        return null
    }

    private fun findClaimedEndpoint(deviceId: String, epNumber: Int, dir: Int): UsbEndpoint? {
        val claimed = claimedInterfacesByDevice[deviceId]?.values ?: return null
        for (iface in claimed) {
            for (i in 0 until iface.endpointCount) {
                val ep = iface.getEndpoint(i)
                if (ep.endpointNumber == epNumber && ep.direction == dir) return ep
            }
        }
        return null
    }

    private fun toDeviceInfo(dev: UsbDevice): UsbDeviceInfo {
        val claimedSet = claimedInterfacesByDevice[dev.deviceName]?.keys.orEmpty()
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
            opened = openConnections.containsKey(dev.deviceName),
            configuration = configs.firstOrNull(),
            configurations = configs,
            systemPath = dev.deviceName
        )
    }
}
