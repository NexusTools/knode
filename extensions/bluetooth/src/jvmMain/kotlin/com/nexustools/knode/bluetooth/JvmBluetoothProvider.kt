package com.nexustools.knode.bluetooth

import java.io.File
import java.io.IOException

/**
 * JVM desktop [BluetoothProvider] probing Linux `/sys/class/bluetooth/hci*` and `/var/lib/bluetooth`
 * metadata without CLI shell-outs; active GATT I/O and host radio drivers on non-native JVM targets
 * fail fast as unsupported until native JNI/FFM Bluetooth bindings are wired.
 */
internal class JvmBluetoothProvider : BluetoothProvider {
    override val backendId: String = "jvm-host-bluetooth"

    private val osName: String = System.getProperty("os.name").orEmpty().lowercase()
    private var notificationListener: ((String, String, String, ByteArray) -> Unit)? = null
    private var disconnectionListener: ((String) -> Unit)? = null

    override val isSupported: Boolean = false

    override suspend fun getAvailability(): Boolean = when {
        isLinux() -> hasBluetoothAdapter()
        else -> false
    }

    override suspend fun getDevices(): List<BluetoothDeviceInfo> = when {
        isLinux() -> enumerateBluezDevices()
        else -> emptyList()
    }

    override suspend fun scanDevices(options: BluetoothRequestOptions): List<BluetoothDeviceInfo> {
        throw BluetoothException(
            BluetoothException.NOT_SUPPORTED_ERROR,
            "Active Bluetooth scanning is not supported on JVM ($osName) without native GATT driver bindings."
        )
    }

    override suspend fun connect(deviceId: String): BluetoothDeviceInfo {
        throw BluetoothException(
            BluetoothException.NOT_SUPPORTED_ERROR,
            "Active GATT connection to '$deviceId' is not supported on JVM ($osName)."
        )
    }

    override suspend fun disconnect(deviceId: String) {
        disconnectionListener?.invoke(deviceId)
    }

    override suspend fun getPrimaryServices(
        deviceId: String,
        serviceUuid: String?
    ): List<BluetoothGattServiceInfo> {
        val dev = getDevices().firstOrNull { it.id == deviceId }
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Bluetooth device '$deviceId' not found.")
        return if (serviceUuid == null) {
            dev.services
        } else {
            dev.services.filter {
                BluetoothUuidNormalizer.canonicalUuidOrNull(it.uuid) == serviceUuid
            }
        }
    }

    override suspend fun getCharacteristics(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String?
    ): List<BluetoothGattCharacteristicInfo> {
        val svc = getPrimaryServices(deviceId, serviceUuid).firstOrNull()
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Service '$serviceUuid' not found on '$deviceId'.")
        return if (characteristicUuid == null) {
            svc.characteristics
        } else {
            svc.characteristics.filter {
                BluetoothUuidNormalizer.canonicalUuidOrNull(it.uuid) == characteristicUuid
            }
        }
    }

    override suspend fun readCharacteristic(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String
    ): ByteArray {
        throw BluetoothException(
            BluetoothException.NOT_SUPPORTED_ERROR,
            "Direct GATT characteristic read is unavailable without an active native GATT handle on JVM ($osName)."
        )
    }

    override suspend fun writeCharacteristic(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        value: ByteArray,
        withResponse: Boolean
    ) {
        throw BluetoothException(
            BluetoothException.NOT_SUPPORTED_ERROR,
            "Direct GATT characteristic write is unavailable without an active native GATT handle on JVM ($osName)."
        )
    }

    override suspend fun readDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String
    ): ByteArray {
        throw BluetoothException(
            BluetoothException.NOT_SUPPORTED_ERROR,
            "Direct GATT descriptor read is unavailable without an active native GATT handle on JVM ($osName)."
        )
    }

    override suspend fun writeDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String,
        value: ByteArray
    ) {
        throw BluetoothException(
            BluetoothException.NOT_SUPPORTED_ERROR,
            "Direct GATT descriptor write is unavailable without an active native GATT handle on JVM ($osName)."
        )
    }

    override suspend fun startNotifications(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String
    ) {
        throw BluetoothException(
            BluetoothException.NOT_SUPPORTED_ERROR,
            "Direct GATT notifications require an active native GATT handle on JVM ($osName)."
        )
    }

    override suspend fun stopNotifications(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String
    ) {
    }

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

    private fun isLinux(): Boolean = osName.contains("linux")

    internal fun hasBluetoothAdapter(dir: File = File("/sys/class/bluetooth")): Boolean {
        if (!dir.isDirectory) return false
        val entries = dir.listFiles() ?: return false
        return entries.any { it.name.startsWith("hci") }
    }

    internal fun enumerateBluezDevices(varBt: File = File("/var/lib/bluetooth")): List<BluetoothDeviceInfo> {
        val out = ArrayList<BluetoothDeviceInfo>()
        val seenIds = HashSet<String>()

        // Parse BlueZ cached device metadata in /var/lib/bluetooth/<adapter>/<mac>/info if readable
        if (varBt.isDirectory) {
            for (adapterDir in varBt.listFiles().orEmpty()) {
                if (!adapterDir.isDirectory) continue
                for (devDir in adapterDir.listFiles().orEmpty()) {
                    if (!devDir.isDirectory) continue
                    val infoFile = File(devDir, "info")
                    if (!infoFile.isFile || !infoFile.canRead()) continue
                    val addr = devDir.name
                    val name = parseIniValue(infoFile, "Name")
                    val uuids = parseLinuxInfoUuids(infoFile)
                    if (seenIds.add(addr)) {
                        out.add(
                            BluetoothDeviceInfo(
                                id = addr,
                                name = name,
                                address = addr,
                                paired = true,
                                advertisedServiceUuids = uuids
                            )
                        )
                    }
                }
            }
        }
        return out
    }

    private fun parseIniValue(file: File, key: String): String? = try {
        val prefix = "$key="
        file.readLines().firstNotNullOfOrNull { line ->
            val t = line.trim()
            if (t.startsWith(prefix)) t.substring(prefix.length).trim().ifEmpty { null } else null
        }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }

    private fun parseLinuxInfoUuids(file: File): List<String> = try {
        file.readLines()
            .firstOrNull { it.trim().startsWith("UUIDs=") }
            ?.substringAfter('=')
            ?.split(';')
            ?.mapNotNull { BluetoothUuidNormalizer.canonicalUuidOrNull(it) }
            .orEmpty()
    } catch (_: IOException) {
        emptyList()
    } catch (_: SecurityException) {
        emptyList()
    }
}

internal actual fun createPlatformBluetoothProvider(): BluetoothProvider = JvmBluetoothProvider()
