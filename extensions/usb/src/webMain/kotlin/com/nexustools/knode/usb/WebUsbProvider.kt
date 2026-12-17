package com.nexustools.knode.usb

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Browser (`jsMain` & `wasmJsMain`) [UsbProvider] backed by W3C `navigator.usb`.
 */
internal class WebUsbProvider : UsbProvider, UsbNativeChooserProvider {
    override val backendId: String = "web-usb"

    private var onConnectListener: ((UsbDeviceInfo) -> Unit)? = null
    private var onDisconnectListener: ((UsbDeviceInfo) -> Unit)? = null

    override val isSupported: Boolean
        get() = WebUsbInterop.isSupported()

    override fun nativeChooser(): UsbDeviceChooser = UsbDeviceChooser { candidates, _ ->
        candidates.firstOrNull()
    }

    override suspend fun getDevices(): List<UsbDeviceInfo> {
        if (!isSupported) return emptyList()
        val encoded = suspendCancellableCoroutine<String> { cont ->
            WebUsbInterop.getDevices(
                onResult = { cont.resume(it) },
                onError = { name, msg -> cont.resumeWithException(UsbException(name, msg)) }
            )
        }
        return parseDeviceList(encoded)
    }

    override suspend fun scanDevices(filters: List<UsbDeviceFilter>): List<UsbDeviceInfo> {
        if (!isSupported) {
            throw UsbUnsupportedException("WebUSB (navigator.usb) is unavailable.")
        }
        val json = encodeFiltersJson(filters)
        val encoded = suspendCancellableCoroutine<String> { cont ->
            WebUsbInterop.requestDevice(
                filtersJson = json,
                onResult = { cont.resume(it) },
                onError = { name, msg -> cont.resumeWithException(UsbException(name, msg)) }
            )
        }
        return parseDeviceList(encoded)
    }

    override suspend fun open(deviceId: String): UsbDeviceInfo {
        if (!isSupported) {
            throw UsbUnsupportedException("WebUSB (navigator.usb) is unavailable.")
        }
        val encoded = suspendCancellableCoroutine<String> { cont ->
            WebUsbInterop.open(
                deviceId = deviceId,
                onResult = { cont.resume(it) },
                onError = { name, msg -> cont.resumeWithException(UsbException(name, msg)) }
            )
        }
        return parseDeviceList(encoded).firstOrNull()
            ?: throw UsbException(UsbException.NOT_FOUND_ERROR, "USB device '$deviceId' not found.")
    }

    override suspend fun close(deviceId: String) {
        suspendCancellableCoroutine<Unit> { cont ->
            WebUsbInterop.close(
                deviceId = deviceId,
                onResult = { cont.resume(Unit) },
                onError = { name, msg -> cont.resumeWithException(UsbException(name, msg)) }
            )
        }
    }

    override suspend fun selectConfiguration(deviceId: String, configurationValue: Int): UsbDeviceInfo {
        val encoded = suspendCancellableCoroutine<String> { cont ->
            WebUsbInterop.selectConfiguration(
                deviceId = deviceId,
                configurationValue = configurationValue,
                onResult = { cont.resume(it) },
                onError = { name, msg -> cont.resumeWithException(UsbException(name, msg)) }
            )
        }
        return parseDeviceList(encoded).firstOrNull()
            ?: throw UsbException(UsbException.NOT_FOUND_ERROR, "USB device '$deviceId' not found.")
    }

    override suspend fun claimInterface(deviceId: String, interfaceNumber: Int): UsbDeviceInfo {
        val encoded = suspendCancellableCoroutine<String> { cont ->
            WebUsbInterop.claimInterface(
                deviceId = deviceId,
                interfaceNumber = interfaceNumber,
                onResult = { cont.resume(it) },
                onError = { name, msg -> cont.resumeWithException(UsbException(name, msg)) }
            )
        }
        return parseDeviceList(encoded).firstOrNull()
            ?: throw UsbException(UsbException.NOT_FOUND_ERROR, "USB device '$deviceId' not found.")
    }

    override suspend fun releaseInterface(deviceId: String, interfaceNumber: Int): UsbDeviceInfo {
        val encoded = suspendCancellableCoroutine<String> { cont ->
            WebUsbInterop.releaseInterface(
                deviceId = deviceId,
                interfaceNumber = interfaceNumber,
                onResult = { cont.resume(it) },
                onError = { name, msg -> cont.resumeWithException(UsbException(name, msg)) }
            )
        }
        return parseDeviceList(encoded).firstOrNull()
            ?: throw UsbException(UsbException.NOT_FOUND_ERROR, "USB device '$deviceId' not found.")
    }

    override suspend fun selectAlternateInterface(deviceId: String, interfaceNumber: Int, alternateSetting: Int): UsbDeviceInfo {
        val encoded = suspendCancellableCoroutine<String> { cont ->
            WebUsbInterop.selectAlternateInterface(
                deviceId = deviceId,
                interfaceNumber = interfaceNumber,
                alternateSetting = alternateSetting,
                onResult = { cont.resume(it) },
                onError = { name, msg -> cont.resumeWithException(UsbException(name, msg)) }
            )
        }
        return parseDeviceList(encoded).firstOrNull()
            ?: throw UsbException(UsbException.NOT_FOUND_ERROR, "USB device '$deviceId' not found.")
    }

    override suspend fun controlTransferIn(deviceId: String, setup: UsbControlTransferParams, length: Int): UsbTransferResult =
        suspendCancellableCoroutine { cont ->
            WebUsbInterop.controlTransferIn(
                deviceId = deviceId,
                requestType = setup.requestType,
                recipient = setup.recipient,
                request = setup.request,
                value = setup.value,
                index = setup.index,
                length = length,
                onResult = { status, hex ->
                    cont.resume(UsbTransferResult(UsbTransferStatus.fromWireValue(status), data = decodeHex(hex)))
                },
                onError = { name, msg -> cont.resumeWithException(UsbException(name, msg)) }
            )
        }

    override suspend fun controlTransferOut(deviceId: String, setup: UsbControlTransferParams, data: ByteArray?): UsbTransferResult =
        suspendCancellableCoroutine { cont ->
            WebUsbInterop.controlTransferOut(
                deviceId = deviceId,
                requestType = setup.requestType,
                recipient = setup.recipient,
                request = setup.request,
                value = setup.value,
                index = setup.index,
                hexData = encodeHex(data ?: ByteArray(0)),
                onResult = { status, written ->
                    cont.resume(UsbTransferResult(UsbTransferStatus.fromWireValue(status), bytesWritten = written))
                },
                onError = { name, msg -> cont.resumeWithException(UsbException(name, msg)) }
            )
        }

    override suspend fun transferIn(deviceId: String, endpointNumber: Int, length: Int): UsbTransferResult =
        suspendCancellableCoroutine { cont ->
            WebUsbInterop.transferIn(
                deviceId = deviceId,
                endpointNumber = endpointNumber,
                length = length,
                onResult = { status, hex ->
                    cont.resume(UsbTransferResult(UsbTransferStatus.fromWireValue(status), data = decodeHex(hex)))
                },
                onError = { name, msg -> cont.resumeWithException(UsbException(name, msg)) }
            )
        }

    override suspend fun transferOut(deviceId: String, endpointNumber: Int, data: ByteArray): UsbTransferResult =
        suspendCancellableCoroutine { cont ->
            WebUsbInterop.transferOut(
                deviceId = deviceId,
                endpointNumber = endpointNumber,
                hexData = encodeHex(data),
                onResult = { status, written ->
                    cont.resume(UsbTransferResult(UsbTransferStatus.fromWireValue(status), bytesWritten = written))
                },
                onError = { name, msg -> cont.resumeWithException(UsbException(name, msg)) }
            )
        }

    override suspend fun clearHalt(deviceId: String, direction: String, endpointNumber: Int) {
        suspendCancellableCoroutine<Unit> { cont ->
            WebUsbInterop.clearHalt(
                deviceId = deviceId,
                direction = direction,
                endpointNumber = endpointNumber,
                onResult = { cont.resume(Unit) },
                onError = { name, msg -> cont.resumeWithException(UsbException(name, msg)) }
            )
        }
    }

    override suspend fun reset(deviceId: String) {
        suspendCancellableCoroutine<Unit> { cont ->
            WebUsbInterop.reset(
                deviceId = deviceId,
                onResult = { cont.resume(Unit) },
                onError = { name, msg -> cont.resumeWithException(UsbException(name, msg)) }
            )
        }
    }

    override fun setConnectionListener(onConnect: ((UsbDeviceInfo) -> Unit)?, onDisconnect: ((UsbDeviceInfo) -> Unit)?) {
        onConnectListener = onConnect
        onDisconnectListener = onDisconnect
        WebUsbInterop.setConnectionListeners(
            onConnect = onConnect?.let { cb ->
                { encoded ->
                    parseDeviceList(encoded).firstOrNull()?.let(cb)
                }
            },
            onDisconnect = onDisconnect?.let { cb ->
                { encoded ->
                    parseDeviceList(encoded).firstOrNull()?.let(cb)
                }
            }
        )
    }

    override fun dispose() {
        onConnectListener = null
        onDisconnectListener = null
        WebUsbInterop.setConnectionListeners(null, null)
    }

    private fun parseDeviceList(encoded: String): List<UsbDeviceInfo> {
        if (encoded.isEmpty()) return emptyList()
        return encoded.split('\u001E').mapNotNull { rec ->
            val p = rec.split('\u001F')
            if (p.size < 10 || p[0].isEmpty()) return@mapNotNull null
            UsbDeviceInfo(
                id = p[0],
                vendorId = p[1].toIntOrNull() ?: 0,
                productId = p[2].toIntOrNull() ?: 0,
                deviceClass = p[3].toIntOrNull() ?: 0,
                deviceSubclass = p[4].toIntOrNull() ?: 0,
                deviceProtocol = p[5].toIntOrNull() ?: 0,
                manufacturerName = p[6].ifEmpty { null },
                productName = p[7].ifEmpty { null },
                serialNumber = p[8].ifEmpty { null },
                opened = p[9] == "1"
            )
        }
    }

    private fun encodeFiltersJson(filters: List<UsbDeviceFilter>): String {
        val sb = StringBuilder("[")
        filters.forEachIndexed { idx, f ->
            if (idx > 0) sb.append(',')
            sb.append('{')
            var has = false
            fun field(name: String, v: String) {
                if (has) sb.append(',')
                sb.append('"').append(name).append("\":").append(v)
                has = true
            }
            f.vendorId?.let { field("vendorId", it.toString()) }
            f.productId?.let { field("productId", it.toString()) }
            f.classCode?.let { field("classCode", it.toString()) }
            f.subclassCode?.let { field("subclassCode", it.toString()) }
            f.protocolCode?.let { field("protocolCode", it.toString()) }
            f.serialNumber?.let { field("serialNumber", "\"${it.replace("\"", "\\\"")}\"") }
            sb.append('}')
        }
        sb.append(']')
        return sb.toString()
    }

    private fun encodeHex(bytes: ByteArray): String {
        val digits = "0123456789abcdef"
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(digits[v ushr 4])
            sb.append(digits[v and 0x0F])
        }
        return sb.toString()
    }

    private fun decodeHex(hex: String): ByteArray {
        val len = hex.length / 2
        val out = ByteArray(len)
        for (i in 0 until len) {
            val hi = hex[i * 2].digitToIntOrNull(16) ?: 0
            val lo = hex[i * 2 + 1].digitToIntOrNull(16) ?: 0
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }
}

internal actual fun createPlatformUsbProvider(): UsbProvider = WebUsbProvider()
