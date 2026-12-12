@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.bluetooth

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.toKString
import platform.posix.closedir
import platform.posix.fclose
import platform.posix.fgets
import platform.posix.fopen
import platform.posix.opendir
import platform.posix.pclose
import platform.posix.popen
import platform.posix.readdir

/**
 * Linux (`linuxX64` & `linuxArm64`) [BluetoothProvider] reading `/sys/class/bluetooth` HCI adapters,
 * `/var/lib/bluetooth` paired info descriptors, and `bluetoothctl devices`.
 */
internal class LinuxBluetoothProvider : BluetoothProvider {
    override val backendId: String = "linux-sysfs-bluez"
    override val isSupported: Boolean = true

    private var notificationListener: ((String, String, String, ByteArray) -> Unit)? = null
    private var disconnectionListener: ((String) -> Unit)? = null

    override suspend fun getAvailability(): Boolean {
        val dir = opendir("/sys/class/bluetooth") ?: return false
        return try {
            var hasHci = false
            while (true) {
                val entry = readdir(dir) ?: break
                val name = entry.pointed.d_name.toKString()
                if (name.startsWith("hci")) {
                    hasHci = true
                    break
                }
            }
            hasHci
        } finally {
            closedir(dir)
        }
    }

    override suspend fun getDevices(): List<BluetoothDeviceInfo> {
        val result = ArrayList<BluetoothDeviceInfo>()
        val seen = HashSet<String>()

        // Inspect /var/lib/bluetooth/<adapter>/<mac>/info
        val rootDir = opendir("/var/lib/bluetooth")
        if (rootDir != null) {
            try {
                while (true) {
                    val adapterEntry = readdir(rootDir) ?: break
                    val adapterName = adapterEntry.pointed.d_name.toKString()
                    if (adapterName == "." || adapterName == "..") continue
                    val adapterPath = "/var/lib/bluetooth/$adapterName"
                    val devDir = opendir(adapterPath) ?: continue
                    try {
                        while (true) {
                            val devEntry = readdir(devDir) ?: break
                            val devName = devEntry.pointed.d_name.toKString()
                            if (devName == "." || devName == ".." || !devName.contains(':')) continue
                            val infoText = readSmallTextFile("$adapterPath/$devName/info") ?: continue
                            val parsedName = extractIniField(infoText, "Name")
                            val uuids = extractIniField(infoText, "UUIDs")
                                ?.split(';')
                                ?.mapNotNull { BluetoothUuidNormalizer.canonicalUuidOrNull(it) }
                                .orEmpty()
                            if (seen.add(devName)) {
                                result.add(
                                    BluetoothDeviceInfo(
                                        id = devName,
                                        name = parsedName,
                                        address = devName,
                                        paired = true,
                                        advertisedServiceUuids = uuids
                                    )
                                )
                            }
                        }
                    } finally {
                        closedir(devDir)
                    }
                }
            } finally {
                closedir(rootDir)
            }
        }

        // Also query bluetoothctl devices if available on PATH
        val btOut = readCommandOutput("bluetoothctl devices 2>/dev/null")
        if (!btOut.isNullOrBlank()) {
            for (line in btOut.lineSequence()) {
                val trimmed = line.trim()
                if (!trimmed.startsWith("Device ")) continue
                val rest = trimmed.removePrefix("Device ").trim()
                val spaceIdx = rest.indexOf(' ')
                if (spaceIdx <= 0) continue
                val addr = rest.substring(0, spaceIdx).trim()
                val name = rest.substring(spaceIdx + 1).trim().ifBlank { null }
                if (seen.add(addr)) {
                    result.add(
                        BluetoothDeviceInfo(
                            id = addr,
                            name = name,
                            address = addr,
                            paired = true
                        )
                    )
                }
            }
        }
        return result
    }

    override suspend fun scanDevices(options: BluetoothRequestOptions): List<BluetoothDeviceInfo> = getDevices()

    override suspend fun connect(deviceId: String): BluetoothDeviceInfo {
        val found = getDevices().firstOrNull { it.id == deviceId }
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Bluetooth device '$deviceId' not found.")
        if (!found.connected) {
            throw BluetoothException(
                BluetoothException.NOT_SUPPORTED_ERROR,
                "GATT connection on Linux requires BlueZ D-Bus session access for '$deviceId'."
            )
        }
        return found
    }

    override suspend fun disconnect(deviceId: String) {
        disconnectionListener?.invoke(deviceId)
    }

    override suspend fun getPrimaryServices(deviceId: String, serviceUuid: String?): List<BluetoothGattServiceInfo> {
        val dev = getDevices().firstOrNull { it.id == deviceId }
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Bluetooth device '$deviceId' not found.")
        return if (serviceUuid == null) dev.services else dev.services.filter {
            BluetoothUuidNormalizer.canonicalUuidOrNull(it.uuid) == serviceUuid
        }
    }

    override suspend fun getCharacteristics(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String?
    ): List<BluetoothGattCharacteristicInfo> {
        val svc = getPrimaryServices(deviceId, serviceUuid).firstOrNull()
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Service '$serviceUuid' not found on '$deviceId'.")
        return if (characteristicUuid == null) svc.characteristics else svc.characteristics.filter {
            BluetoothUuidNormalizer.canonicalUuidOrNull(it.uuid) == characteristicUuid
        }
    }

    override suspend fun readCharacteristic(deviceId: String, serviceUuid: String, characteristicUuid: String): ByteArray {
        throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "GATT read requires an active BlueZ D-Bus connection.")
    }

    override suspend fun writeCharacteristic(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        value: ByteArray,
        withResponse: Boolean
    ) {
        throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "GATT write requires an active BlueZ D-Bus connection.")
    }

    override suspend fun readDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String
    ): ByteArray {
        throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "GATT descriptor read requires an active BlueZ D-Bus connection.")
    }

    override suspend fun writeDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String,
        value: ByteArray
    ) {
        throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "GATT descriptor write requires an active BlueZ D-Bus connection.")
    }

    override suspend fun startNotifications(deviceId: String, serviceUuid: String, characteristicUuid: String) {
        throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "GATT notifications require an active BlueZ D-Bus connection.")
    }

    override suspend fun stopNotifications(deviceId: String, serviceUuid: String, characteristicUuid: String) {}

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

    private fun extractIniField(content: String, key: String): String? {
        val prefix = "$key="
        for (line in content.lineSequence()) {
            val t = line.trim()
            if (t.startsWith(prefix)) {
                return t.substring(prefix.length).trim().ifEmpty { null }
            }
        }
        return null
    }

    private fun readSmallTextFile(path: String): String? = memScoped {
        val fp = fopen(path, "r") ?: return@memScoped null
        try {
            val sb = StringBuilder()
            val buf = allocArray<ByteVar>(1024)
            while (fgets(buf, 1024, fp) != null) {
                sb.append(buf.toKString())
            }
            sb.toString()
        } finally {
            fclose(fp)
        }
    }

    private fun readCommandOutput(command: String): String? = memScoped {
        val fp = popen(command, "r") ?: return@memScoped null
        try {
            val sb = StringBuilder()
            val buf = allocArray<ByteVar>(2048)
            while (fgets(buf, 2048, fp) != null) {
                sb.append(buf.toKString())
            }
            sb.toString()
        } finally {
            pclose(fp)
        }
    }
}
