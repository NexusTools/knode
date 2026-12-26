package com.nexustools.knode.serial

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.mobile.android.KNodeAndroidRuntime
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.system.io.KNodeIoDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Android (`androidMain`) [SerialPortProvider] backed by `android.hardware.usb.UsbManager` and
 * `UsbDeviceConnection` supporting CDC-ACM, Silicon Labs CP210x, WCH CH340/CH341, FTDI, and
 * Prolific PL2303 USB-to-serial adapters.
 */
internal class AndroidSerialPortProvider(
    private val contextProvider: () -> Context? = {
        KNodeAndroidRuntime.applicationContextOrNull()
    }
) : SerialPortProvider {
    override val backendId: String = "android-usb-serial"
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private enum class BridgeChip {
        CDC_ACM,
        CP210X,
        CH340,
        FTDI,
        PL2303
    }

    private fun resolveContext(): Context? =
        contextProvider()?.let { it.applicationContext ?: it }

    private fun resolveUsbManager(ctx: Context): UsbManager? =
        ctx.getSystemService(Context.USB_SERVICE) as? UsbManager

    override val isSupported: Boolean
        get() {
            val ctx = resolveContext() ?: return false
            val pm = ctx.packageManager ?: return false
            return pm.hasSystemFeature(PackageManager.FEATURE_USB_HOST) && resolveUsbManager(ctx) != null
        }

    override suspend fun listPorts(): List<SerialPortInfo> {
        val ctx = resolveContext() ?: return emptyList()
        val mgr = resolveUsbManager(ctx) ?: return emptyList()
        return mgr.deviceList.values
            .filter { classifyChip(it) != null }
            .map { dev ->
                SerialPortInfo(
                    path = dev.deviceName,
                    id = dev.deviceName,
                    displayName = dev.productName ?: dev.deviceName,
                    manufacturer = dev.manufacturerName,
                    serialNumber = tryReadSerialNumber(mgr, dev),
                    vendorId = dev.vendorId,
                    productId = dev.productId
                )
            }
    }

    override suspend fun open(pathOrId: String, config: SerialConfig): SerialPortHandle {
        config.validate()
        val ctx = resolveContext()
            ?: throw SerialUnsupportedException("Android Context unavailable for USB serial.")
        val mgr = resolveUsbManager(ctx)
            ?: throw SerialUnsupportedException("Android UsbManager unavailable.")
        val dev = mgr.deviceList.values.firstOrNull {
            it.deviceName == pathOrId || it.deviceId.toString() == pathOrId
        } ?: throw SerialException(SerialException.NOT_FOUND_ERROR, "USB serial device '$pathOrId' not found.")

        val chip = classifyChip(dev)
            ?: throw SerialException(SerialException.NOT_SUPPORTED_ERROR, "USB device '${dev.deviceName}' is not a supported USB-serial adapter.")

        if (!mgr.hasPermission(dev)) {
            throw SerialException(SerialException.SECURITY_ERROR, "Android USB permission not granted for '${dev.deviceName}'.")
        }

        val (commIf, dataIf, epIn, epOut) = resolveEndpoints(dev)
            ?: throw SerialException(SerialException.NOT_FOUND_ERROR, "Bulk IN/OUT endpoints not found on '${dev.deviceName}'.")

        return KNodeIoDispatcher.shared.run {
            val conn = mgr.openDevice(dev)
                ?: throw SerialException(SerialException.NETWORK_ERROR, "UsbManager.openDevice() failed for '${dev.deviceName}'.")
            val claimed = ArrayList<UsbInterface>()
            try {
                if (commIf != null && commIf != dataIf) {
                    if (!conn.claimInterface(commIf, true)) {
                        throw SerialException(SerialException.NETWORK_ERROR, "Failed to claim CDC comm interface.")
                    }
                    claimed.add(commIf)
                }
                if (!conn.claimInterface(dataIf, true)) {
                    throw SerialException(SerialException.NETWORK_ERROR, "Failed to claim USB serial data interface.")
                }
                claimed.add(dataIf)

                configureChip(conn, chip, commIf?.id ?: dataIf.id, config)
                AndroidSerialPortHandle(
                    portId = dev.deviceName,
                    config = config,
                    chip = chip,
                    interfaceIndex = commIf?.id ?: dataIf.id,
                    connection = conn,
                    claimedInterfaces = claimed,
                    epIn = epIn,
                    epOut = epOut,
                    scope = ioScope
                )
            } catch (e: Throwable) {
                for (iface in claimed) {
                    conn.releaseInterface(iface)
                }
                conn.close()
                throw e
            }
        }
    }

    private fun tryReadSerialNumber(mgr: UsbManager, dev: UsbDevice): String? =
        if (mgr.hasPermission(dev)) dev.serialNumber else null

    private fun classifyChip(dev: UsbDevice): BridgeChip? {
        return when (dev.vendorId) {
            0x10C4 -> BridgeChip.CP210X
            0x1A86 -> BridgeChip.CH340
            0x0403 -> BridgeChip.FTDI
            0x067B -> BridgeChip.PL2303
            else -> {
                val hasCdc = dev.deviceClass == UsbConstants.USB_CLASS_COMM ||
                    (0 until dev.interfaceCount).any { dev.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_COMM }
                if (hasCdc) BridgeChip.CDC_ACM else null
            }
        }
    }

    private data class EndpointSet(
        val commIf: UsbInterface?,
        val dataIf: UsbInterface,
        val epIn: UsbEndpoint,
        val epOut: UsbEndpoint
    )

    private fun resolveEndpoints(dev: UsbDevice): EndpointSet? {
        var commIf: UsbInterface? = null
        var dataIf: UsbInterface? = null
        var epIn: UsbEndpoint? = null
        var epOut: UsbEndpoint? = null

        for (i in 0 until dev.interfaceCount) {
            val iface = dev.getInterface(i)
            if (iface.interfaceClass == UsbConstants.USB_CLASS_COMM && commIf == null) {
                commIf = iface
            }
            var candidateIn: UsbEndpoint? = null
            var candidateOut: UsbEndpoint? = null
            for (e in 0 until iface.endpointCount) {
                val ep = iface.getEndpoint(e)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_IN) candidateIn = ep
                    else candidateOut = ep
                }
            }
            if (candidateIn != null && candidateOut != null) {
                dataIf = iface
                epIn = candidateIn
                epOut = candidateOut
                break
            }
        }
        return if (dataIf != null && epIn != null && epOut != null) {
            EndpointSet(commIf, dataIf, epIn, epOut)
        } else {
            null
        }
    }

    private fun configureChip(
        conn: UsbDeviceConnection,
        chip: BridgeChip,
        ifaceIdx: Int,
        config: SerialConfig
    ) {
        when (chip) {
            BridgeChip.CDC_ACM, BridgeChip.PL2303 -> {
                val lineCoding = ByteArray(7)
                lineCoding[0] = (config.baudRate and 0xFF).toByte()
                lineCoding[1] = ((config.baudRate ushr 8) and 0xFF).toByte()
                lineCoding[2] = ((config.baudRate ushr 16) and 0xFF).toByte()
                lineCoding[3] = ((config.baudRate ushr 24) and 0xFF).toByte()
                lineCoding[4] = if (config.stopBits == 2) 2 else 0
                lineCoding[5] = when (config.parity) {
                    SerialParity.NONE -> 0
                    SerialParity.ODD -> 1
                    SerialParity.EVEN -> 2
                    SerialParity.MARK -> 3
                    SerialParity.SPACE -> 4
                }
                lineCoding[6] = config.dataBits.toByte()
                val rc = conn.controlTransfer(0x21, 0x20, 0, ifaceIdx, lineCoding, lineCoding.size, 2000)
                if (rc < 0) throw SerialException(SerialException.NETWORK_ERROR, "CDC SET_LINE_CODING failed.")
                conn.controlTransfer(0x21, 0x22, 0x03, ifaceIdx, null, 0, 2000)
            }
            BridgeChip.CP210X -> {
                conn.controlTransfer(0x41, 0x00, 0x0001, ifaceIdx, null, 0, 2000)
                val baudBuf = byteArrayOf(
                    (config.baudRate and 0xFF).toByte(),
                    ((config.baudRate ushr 8) and 0xFF).toByte(),
                    ((config.baudRate ushr 16) and 0xFF).toByte(),
                    ((config.baudRate ushr 24) and 0xFF).toByte()
                )
                val rc = conn.controlTransfer(0x41, 0x1E, 0, ifaceIdx, baudBuf, baudBuf.size, 2000)
                if (rc < 0) throw SerialException(SerialException.NETWORK_ERROR, "CP210x SET_BAUDRATE failed.")
                val parityBits = when (config.parity) {
                    SerialParity.NONE -> 0
                    SerialParity.ODD -> 1
                    SerialParity.EVEN -> 2
                    SerialParity.MARK -> 3
                    SerialParity.SPACE -> 4
                } shl 4
                val stopBits = if (config.stopBits == 2) 2 else 0
                val lineCtl = ((config.dataBits and 0x0F) shl 8) or parityBits or stopBits
                conn.controlTransfer(0x41, 0x03, lineCtl, ifaceIdx, null, 0, 2000)
                conn.controlTransfer(0x41, 0x07, 0x0303, ifaceIdx, null, 0, 2000)
            }
            BridgeChip.CH340 -> {
                conn.controlTransfer(0x40, 0xA1, 0, 0, null, 0, 2000)
                val (prescalar, div) = computeCh340Divisor(config.baudRate)
                conn.controlTransfer(0x40, 0x9A, 0x1312, (div shl 8) or prescalar, null, 0, 2000)
                conn.controlTransfer(0x40, 0x9A, 0x0F2C, 0x0008, null, 0, 2000)
                conn.controlTransfer(0x40, 0xA4, 0xFF9F, 0, null, 0, 2000)
            }
            BridgeChip.FTDI -> {
                conn.controlTransfer(0x40, 0x00, 0, ifaceIdx + 1, null, 0, 2000)
                val divisor = (3_000_000 / config.baudRate).coerceIn(1, 0xFFFF)
                conn.controlTransfer(0x40, 0x03, divisor, ifaceIdx + 1, null, 0, 2000)
                val pVal = when (config.parity) {
                    SerialParity.NONE -> 0
                    SerialParity.ODD -> 1 shl 8
                    SerialParity.EVEN -> 2 shl 8
                    SerialParity.MARK -> 3 shl 8
                    SerialParity.SPACE -> 4 shl 8
                }
                val sVal = if (config.stopBits == 2) (2 shl 11) else 0
                conn.controlTransfer(0x40, 0x04, (config.dataBits and 0xFF) or pVal or sVal, ifaceIdx + 1, null, 0, 2000)
                conn.controlTransfer(0x40, 0x01, 0x0303, ifaceIdx + 1, null, 0, 2000)
            }
        }
    }

    private fun computeCh340Divisor(baud: Int): Pair<Int, Int> {
        val factor = 1532620800 / baud
        var divisor = 3
        var f = factor
        while (f > 0xFFF0 && divisor > 0) {
            f = f shr 3
            divisor--
        }
        val effectiveDiv = (0x100 - f).coerceIn(0, 255)
        return (divisor or 0x80) to effectiveDiv
    }

    private class AndroidSerialPortHandle(
        override val portId: String,
        override val config: SerialConfig,
        private val chip: BridgeChip,
        private val interfaceIndex: Int,
        private val connection: UsbDeviceConnection,
        private val claimedInterfaces: List<UsbInterface>,
        private val epIn: UsbEndpoint,
        private val epOut: UsbEndpoint,
        private val scope: CoroutineScope
    ) : SerialPortHandle {
        private val lock = KNodePlatformLock()
        private var closed: Boolean = false
        private var dtrEnabled: Boolean = true
        private var rtsEnabled: Boolean = true

        override val isOpen: Boolean
            get() = lock.withLock { !closed }

        override fun read(maxBytes: Int): KNodePromise<ByteArray> {
            val loop = KNodeEventLoop.currentOrNull()
            if (maxBytes <= 0) {
                return KNodePromise.reject(SerialException(SerialException.TYPE_ERROR, "maxBytes must be > 0."), loop)
            }
            return KNodePromise.async(scope, loop) {
                KNodeIoDispatcher.shared.run {
                    requireOpen()
                    val buf = ByteArray(maxBytes)
                    val n = connection.bulkTransfer(epIn, buf, maxBytes, 100)
                    if (n < 0) ByteArray(0) else buf.copyOf(n.coerceIn(0, maxBytes))
                }
            }
        }

        override fun write(data: ByteArray): KNodePromise<Int> {
            val loop = KNodeEventLoop.currentOrNull()
            return KNodePromise.async(scope, loop) {
                if (data.isEmpty()) return@async 0
                KNodeIoDispatcher.shared.run {
                    requireOpen()
                    val n = connection.bulkTransfer(epOut, data, data.size, 2000)
                    if (n < 0) throw SerialException(SerialException.NETWORK_ERROR, "USB serial bulkTransfer OUT failed.")
                    n
                }
            }
        }

        override fun setDtr(enabled: Boolean): KNodePromise<Unit> {
            val loop = KNodeEventLoop.currentOrNull()
            return KNodePromise.async(scope, loop) {
                updateModemLines(newDtr = enabled, newRts = null)
            }
        }

        override fun setRts(enabled: Boolean): KNodePromise<Unit> {
            val loop = KNodeEventLoop.currentOrNull()
            return KNodePromise.async(scope, loop) {
                updateModemLines(newDtr = null, newRts = enabled)
            }
        }

        override fun close(): KNodePromise<Unit> {
            val loop = KNodeEventLoop.currentOrNull()
            return KNodePromise.async(scope, loop) {
                val shouldClose = lock.withLock {
                    if (closed) false else {
                        closed = true
                        true
                    }
                }
                if (shouldClose) {
                    KNodeIoDispatcher.shared.run {
                        for (iface in claimedInterfaces) {
                            connection.releaseInterface(iface)
                        }
                        connection.close()
                    }
                }
            }
        }

        private suspend fun updateModemLines(newDtr: Boolean?, newRts: Boolean?) {
            KNodeIoDispatcher.shared.run {
                val (dtr, rts) = lock.withLock {
                    if (closed) throw SerialException(SerialException.INVALID_STATE_ERROR, "Serial port '$portId' is closed.")
                    newDtr?.let { dtrEnabled = it }
                    newRts?.let { rtsEnabled = it }
                    dtrEnabled to rtsEnabled
                }
                when (chip) {
                    BridgeChip.CDC_ACM, BridgeChip.PL2303 -> {
                        val mask = (if (dtr) 0x01 else 0) or (if (rts) 0x02 else 0)
                        connection.controlTransfer(0x21, 0x22, mask, interfaceIndex, null, 0, 2000)
                    }
                    BridgeChip.CP210X -> {
                        val valBits = 0x0300 or (if (dtr) 0x01 else 0) or (if (rts) 0x02 else 0)
                        connection.controlTransfer(0x41, 0x07, valBits, interfaceIndex, null, 0, 2000)
                    }
                    BridgeChip.CH340 -> {
                        var ctrl = 0xFF
                        if (dtr) ctrl = ctrl and 0xDF
                        if (rts) ctrl = ctrl and 0xBF
                        connection.controlTransfer(0x40, 0xA4, ctrl, 0, null, 0, 2000)
                    }
                    BridgeChip.FTDI -> {
                        val dtrVal = 0x0100 or (if (dtr) 0x01 else 0)
                        val rtsVal = 0x0200 or (if (rts) 0x02 else 0)
                        connection.controlTransfer(0x40, 0x01, dtrVal or rtsVal, interfaceIndex + 1, null, 0, 2000)
                    }
                }
            }
        }

        private fun requireOpen() {
            lock.withLock {
                if (closed) throw SerialException(SerialException.INVALID_STATE_ERROR, "Serial port '$portId' is closed.")
            }
        }
    }
}

internal actual fun createPlatformSerialPortProvider(): SerialPortProvider = AndroidSerialPortProvider()
