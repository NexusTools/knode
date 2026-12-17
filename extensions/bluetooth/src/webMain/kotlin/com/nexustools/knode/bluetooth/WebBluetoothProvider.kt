package com.nexustools.knode.bluetooth

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Browser (`jsMain` & `wasmJsMain`) [BluetoothProvider] backed by W3C `navigator.bluetooth`.
 */
internal class WebBluetoothProvider : BluetoothProvider, BluetoothNativeChooserProvider {
    override val backendId: String = "web-bluetooth"

    private var notificationListener: ((String, String, String, ByteArray) -> Unit)? = null
    private var disconnectionListener: ((String) -> Unit)? = null

    override val isSupported: Boolean
        get() = WebBluetoothInterop.isSupported()

    override fun nativeChooser(): BluetoothDeviceChooser = BluetoothDeviceChooser { candidates, _ ->
        candidates.firstOrNull()
    }

    override suspend fun getAvailability(): Boolean {
        if (!isSupported) return false
        return suspendCancellableCoroutine { cont ->
            WebBluetoothInterop.getAvailability(
                onResult = { avail -> cont.resume(avail) },
                onError = { _, _ -> cont.resume(false) }
            )
        }
    }

    override suspend fun getDevices(): List<BluetoothDeviceInfo> {
        if (!isSupported) return emptyList()
        val encoded = suspendCancellableCoroutine<String> { cont ->
            WebBluetoothInterop.getDevices(
                onResult = { cont.resume(it) },
                onError = { name, msg -> cont.resumeWithException(BluetoothException(name, msg)) }
            )
        }
        return parseDevices(encoded)
    }

    override suspend fun scanDevices(options: BluetoothRequestOptions): List<BluetoothDeviceInfo> {
        if (!isSupported) {
            throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "Web Bluetooth (navigator.bluetooth) is unavailable.")
        }
        val json = encodeOptionsJson(options)
        val encoded = suspendCancellableCoroutine<String> { cont ->
            WebBluetoothInterop.requestDevice(
                optionsJson = json,
                onResult = { cont.resume(it) },
                onError = { name, msg -> cont.resumeWithException(BluetoothException(name, msg)) }
            )
        }
        return parseDevices(encoded)
    }

    override suspend fun connect(deviceId: String): BluetoothDeviceInfo {
        if (!isSupported) {
            throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "Web Bluetooth is unavailable.")
        }
        val encoded = suspendCancellableCoroutine<String> { cont ->
            WebBluetoothInterop.connect(
                deviceId = deviceId,
                onResult = { cont.resume(it) },
                onError = { name, msg -> cont.resumeWithException(BluetoothException(name, msg)) }
            )
        }
        return parseDevices(encoded).firstOrNull()
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Bluetooth device '$deviceId' not found.")
    }

    override suspend fun disconnect(deviceId: String) {
        if (!isSupported) return
        WebBluetoothInterop.disconnect(deviceId)
    }

    override suspend fun getPrimaryServices(
        deviceId: String,
        serviceUuid: String?
    ): List<BluetoothGattServiceInfo> {
        if (!isSupported) {
            throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "Web Bluetooth is unavailable.")
        }
        val encoded = suspendCancellableCoroutine<String> { cont ->
            WebBluetoothInterop.getPrimaryServices(
                deviceId = deviceId,
                serviceUuid = serviceUuid.orEmpty(),
                onResult = { cont.resume(it) },
                onError = { name, msg -> cont.resumeWithException(BluetoothException(name, msg)) }
            )
        }
        if (encoded.isEmpty()) return emptyList()
        return encoded.split('\u001E').mapNotNull { rec ->
            val parts = rec.split('\u001F')
            if (parts.isEmpty() || parts[0].isEmpty()) return@mapNotNull null
            BluetoothGattServiceInfo(
                uuid = parts[0],
                isPrimary = parts.getOrNull(1) != "0"
            )
        }
    }

    override suspend fun getCharacteristics(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String?
    ): List<BluetoothGattCharacteristicInfo> {
        if (!isSupported) {
            throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "Web Bluetooth is unavailable.")
        }
        val encoded = suspendCancellableCoroutine<String> { cont ->
            WebBluetoothInterop.getCharacteristics(
                deviceId = deviceId,
                serviceUuid = serviceUuid,
                characteristicUuid = characteristicUuid.orEmpty(),
                onResult = { cont.resume(it) },
                onError = { name, msg -> cont.resumeWithException(BluetoothException(name, msg)) }
            )
        }
        if (encoded.isEmpty()) return emptyList()
        return encoded.split('\u001E').mapNotNull { rec ->
            val parts = rec.split('\u001F')
            if (parts.size < 2 || parts[0].isEmpty()) return@mapNotNull null
            val mask = parts[1].toIntOrNull() ?: 0
            BluetoothGattCharacteristicInfo(
                uuid = parts[0],
                serviceUuid = serviceUuid,
                properties = BluetoothCharacteristicProperties(
                    broadcast = (mask and 1) != 0,
                    read = (mask and 2) != 0,
                    writeWithoutResponse = (mask and 4) != 0,
                    write = (mask and 8) != 0,
                    notify = (mask and 16) != 0,
                    indicate = (mask and 32) != 0,
                    authenticatedSignedWrites = (mask and 64) != 0,
                    reliableWrite = (mask and 128) != 0,
                    writableAuxiliaries = (mask and 256) != 0
                )
            )
        }
    }

    override suspend fun readCharacteristic(deviceId: String, serviceUuid: String, characteristicUuid: String): ByteArray {
        val hex = suspendCancellableCoroutine<String> { cont ->
            WebBluetoothInterop.readCharacteristic(
                deviceId = deviceId,
                serviceUuid = serviceUuid,
                characteristicUuid = characteristicUuid,
                onResult = { cont.resume(it) },
                onError = { name, msg -> cont.resumeWithException(BluetoothException(name, msg)) }
            )
        }
        return decodeHex(hex)
    }

    override suspend fun writeCharacteristic(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        value: ByteArray,
        withResponse: Boolean
    ) {
        suspendCancellableCoroutine<Unit> { cont ->
            WebBluetoothInterop.writeCharacteristic(
                deviceId = deviceId,
                serviceUuid = serviceUuid,
                characteristicUuid = characteristicUuid,
                hexBytes = encodeHex(value),
                withResponse = withResponse,
                onResult = { cont.resume(Unit) },
                onError = { name, msg -> cont.resumeWithException(BluetoothException(name, msg)) }
            )
        }
    }

    override suspend fun readDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String
    ): ByteArray {
        val hex = suspendCancellableCoroutine<String> { cont ->
            WebBluetoothInterop.readDescriptor(
                deviceId = deviceId,
                serviceUuid = serviceUuid,
                characteristicUuid = characteristicUuid,
                descriptorUuid = descriptorUuid,
                onResult = { cont.resume(it) },
                onError = { name, msg -> cont.resumeWithException(BluetoothException(name, msg)) }
            )
        }
        return decodeHex(hex)
    }

    override suspend fun writeDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String,
        value: ByteArray
    ) {
        suspendCancellableCoroutine<Unit> { cont ->
            WebBluetoothInterop.writeDescriptor(
                deviceId = deviceId,
                serviceUuid = serviceUuid,
                characteristicUuid = characteristicUuid,
                descriptorUuid = descriptorUuid,
                hexBytes = encodeHex(value),
                onResult = { cont.resume(Unit) },
                onError = { name, msg -> cont.resumeWithException(BluetoothException(name, msg)) }
            )
        }
    }

    override suspend fun startNotifications(deviceId: String, serviceUuid: String, characteristicUuid: String) {
        suspendCancellableCoroutine<Unit> { cont ->
            WebBluetoothInterop.startNotifications(
                deviceId = deviceId,
                serviceUuid = serviceUuid,
                characteristicUuid = characteristicUuid,
                onValueChanged = { dId, sUuid, cUuid, hex ->
                    notificationListener?.invoke(dId, sUuid, cUuid, decodeHex(hex))
                },
                onResult = { cont.resume(Unit) },
                onError = { name, msg -> cont.resumeWithException(BluetoothException(name, msg)) }
            )
        }
    }

    override suspend fun stopNotifications(deviceId: String, serviceUuid: String, characteristicUuid: String) {
        suspendCancellableCoroutine<Unit> { cont ->
            WebBluetoothInterop.stopNotifications(
                deviceId = deviceId,
                serviceUuid = serviceUuid,
                characteristicUuid = characteristicUuid,
                onResult = { cont.resume(Unit) },
                onError = { name, msg -> cont.resumeWithException(BluetoothException(name, msg)) }
            )
        }
    }

    override fun setCharacteristicNotificationListener(
        listener: ((deviceId: String, serviceUuid: String, characteristicUuid: String, value: ByteArray) -> Unit)?
    ) {
        notificationListener = listener
    }

    override fun setDisconnectionListener(listener: ((deviceId: String) -> Unit)?) {
        disconnectionListener = listener
        WebBluetoothInterop.setDisconnectionListener(listener)
    }

    override fun dispose() {
        notificationListener = null
        disconnectionListener = null
        WebBluetoothInterop.setDisconnectionListener(null)
    }

    private fun parseDevices(encoded: String): List<BluetoothDeviceInfo> {
        if (encoded.isEmpty()) return emptyList()
        return encoded.split('\u001E').mapNotNull { rec ->
            val parts = rec.split('\u001F')
            if (parts.size < 3 || parts[0].isEmpty()) return@mapNotNull null
            BluetoothDeviceInfo(
                id = parts[0],
                name = parts[1].ifEmpty { null },
                connected = parts[2] == "1"
            )
        }
    }

    private fun encodeOptionsJson(options: BluetoothRequestOptions): String {
        val sb = StringBuilder("{")
        if (options.acceptAllDevices) {
            sb.append("\"acceptAllDevices\":true")
        } else {
            sb.append("\"filters\":[")
            options.filters.forEachIndexed { idx, filter ->
                if (idx > 0) sb.append(',')
                sb.append('{')
                var hasField = false
                if (filter.services.isNotEmpty()) {
                    sb.append("\"services\":[")
                    filter.services.forEachIndexed { sIdx, s ->
                        if (sIdx > 0) sb.append(',')
                        sb.append('"').append(escapeJson(BluetoothUuidNormalizer.canonicalUuid(s))).append('"')
                    }
                    sb.append(']')
                    hasField = true
                }
                if (filter.name != null) {
                    if (hasField) sb.append(',')
                    sb.append("\"name\":\"").append(escapeJson(filter.name)).append('"')
                    hasField = true
                }
                if (filter.namePrefix != null) {
                    if (hasField) sb.append(',')
                    sb.append("\"namePrefix\":\"").append(escapeJson(filter.namePrefix)).append('"')
                }
                sb.append('}')
            }
            sb.append(']')
        }
        if (options.optionalServices.isNotEmpty()) {
            sb.append(",\"optionalServices\":[")
            options.optionalServices.forEachIndexed { idx, s ->
                if (idx > 0) sb.append(',')
                sb.append('"').append(escapeJson(BluetoothUuidNormalizer.canonicalUuid(s))).append('"')
            }
            sb.append(']')
        }
        sb.append('}')
        return sb.toString()
    }

    private fun escapeJson(value: String): String = buildString(value.length) {
        for (c in value) {
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(c)
            }
        }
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

internal actual fun createPlatformBluetoothProvider(): BluetoothProvider = WebBluetoothProvider()
