package com.nexustools.knode.bluetooth

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * JVM desktop [BluetoothProvider] probing real OS Bluetooth radios and paired/discovered devices:
 * - Linux: `/sys/class/bluetooth/hci*` sysfs + `bluetoothctl devices`
 * - Windows: `powershell.exe` `Get-PnpDevice -Class Bluetooth` / WinRT radio check
 * - macOS: `system_profiler SPBluetoothDataType -json`
 */
internal class JvmBluetoothProvider : BluetoothProvider {
    override val backendId: String = "jvm-host-bluetooth"

    private val osName: String = System.getProperty("os.name").orEmpty().lowercase()
    private var notificationListener: ((String, String, String, ByteArray) -> Unit)? = null
    private var disconnectionListener: ((String) -> Unit)? = null

    override val isSupported: Boolean
        get() = isLinux() || isWindows() || isMacOs()

    override suspend fun getAvailability(): Boolean = when {
        isLinux() -> linuxHasBluetoothAdapter()
        isWindows() -> windowsHasBluetoothRadio()
        isMacOs() -> macosHasBluetoothAdapter()
        else -> false
    }

    override suspend fun getDevices(): List<BluetoothDeviceInfo> = when {
        isLinux() -> linuxEnumerateDevices()
        isWindows() -> windowsEnumerateDevices()
        isMacOs() -> macosEnumerateDevices()
        else -> emptyList()
    }

    override suspend fun scanDevices(options: BluetoothRequestOptions): List<BluetoothDeviceInfo> {
        if (!isSupported) {
            throw BluetoothException(
                BluetoothException.NOT_SUPPORTED_ERROR,
                "Bluetooth is not supported on host OS '$osName'."
            )
        }
        return getDevices()
    }

    override suspend fun connect(deviceId: String): BluetoothDeviceInfo {
        val dev = getDevices().firstOrNull { it.id == deviceId }
            ?: throw BluetoothException(
                BluetoothException.NOT_FOUND_ERROR,
                "Bluetooth device '$deviceId' was not found on host OS."
            )
        if (!dev.connected) {
            throw BluetoothException(
                BluetoothException.NOT_SUPPORTED_ERROR,
                "Active GATT connection to '$deviceId' requires native OS Bluetooth GATT session support."
            )
        }
        return dev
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
    private fun isWindows(): Boolean = osName.contains("win")
    private fun isMacOs(): Boolean = osName.contains("mac") || osName.contains("darwin")

    private fun linuxHasBluetoothAdapter(): Boolean {
        val dir = File("/sys/class/bluetooth")
        if (!dir.isDirectory) return false
        val entries = dir.listFiles() ?: return false
        return entries.any { it.name.startsWith("hci") }
    }

    private fun linuxEnumerateDevices(): List<BluetoothDeviceInfo> {
        val out = ArrayList<BluetoothDeviceInfo>()
        val seenIds = HashSet<String>()

        // 1. Parse BlueZ cached device metadata in /var/lib/bluetooth/<adapter>/<mac>/info if readable
        val varBt = File("/var/lib/bluetooth")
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

        // 2. Query bluetoothctl devices if present
        val btctlOut = runProcessCapture(listOf("bluetoothctl", "devices"), timeoutMs = 2_000L)
        if (!btctlOut.isNullOrBlank()) {
            for (line in btctlOut.lineSequence()) {
                val trimmed = line.trim()
                if (!trimmed.startsWith("Device ")) continue
                val rest = trimmed.removePrefix("Device ").trim()
                val spaceIdx = rest.indexOf(' ')
                if (spaceIdx <= 0) continue
                val addr = rest.substring(0, spaceIdx).trim()
                val devName = rest.substring(spaceIdx + 1).trim().ifBlank { null }
                if (seenIds.add(addr)) {
                    out.add(
                        BluetoothDeviceInfo(
                            id = addr,
                            name = devName,
                            address = addr,
                            paired = true
                        )
                    )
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
    } catch (_: Throwable) {
        null
    }

    private fun parseLinuxInfoUuids(file: File): List<String> = try {
        file.readLines()
            .firstOrNull { it.trim().startsWith("UUIDs=") }
            ?.substringAfter('=')
            ?.split(';')
            ?.mapNotNull { BluetoothUuidNormalizer.canonicalUuidOrNull(it) }
            .orEmpty()
    } catch (_: Throwable) {
        emptyList()
    }

    private fun windowsHasBluetoothRadio(): Boolean {
        val ps = resolvePowershellExe()
        val output = runProcessCapture(
            listOf(
                ps, "-NoProfile", "-NonInteractive", "-Command",
                "Get-PnpDevice -Class Bluetooth -ErrorAction SilentlyContinue | Where-Object { \$_.Status -eq 'OK' } | Select-Object -First 1 -ExpandProperty InstanceId"
            ),
            timeoutMs = 3_500L
        )
        return !output.isNullOrBlank()
    }

    private fun windowsEnumerateDevices(): List<BluetoothDeviceInfo> {
        val ps = resolvePowershellExe()
        val output = runProcessCapture(
            listOf(
                ps, "-NoProfile", "-NonInteractive", "-Command",
                "Get-PnpDevice -Class Bluetooth -ErrorAction SilentlyContinue | ForEach-Object { \$_.InstanceId + '|' + \$_.FriendlyName + '|' + \$_.Status }"
            ),
            timeoutMs = 4_000L
        ) ?: return emptyList()
        val out = ArrayList<BluetoothDeviceInfo>()
        for (line in output.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val parts = trimmed.split('|')
            if (parts.size < 3) continue
            val instanceId = parts[0].trim()
            if (!instanceId.startsWith("BTH", ignoreCase = true)) continue
            val name = parts[1].trim().ifBlank { null }
            val statusOk = parts[2].trim().equals("OK", ignoreCase = true)
            val addr = extractMacFromWindowsInstanceId(instanceId)
            out.add(
                BluetoothDeviceInfo(
                    id = instanceId,
                    name = name,
                    address = addr,
                    connected = statusOk,
                    paired = true
                )
            )
        }
        return out
    }

    private fun macosHasBluetoothAdapter(): Boolean {
        val output = runProcessCapture(
            listOf("system_profiler", "SPBluetoothDataType"),
            timeoutMs = 3_500L
        ) ?: return false
        return output.contains("State: On", ignoreCase = true) ||
            output.contains("Bluetooth Power: On", ignoreCase = true) ||
            output.contains("Controller Properties", ignoreCase = true)
    }

    private fun macosEnumerateDevices(): List<BluetoothDeviceInfo> {
        val output = runProcessCapture(
            listOf("system_profiler", "SPBluetoothDataType"),
            timeoutMs = 4_000L
        ) ?: return emptyList()
        val out = ArrayList<BluetoothDeviceInfo>()
        var currentName: String? = null
        var currentAddr: String? = null
        var currentConnected = false
        for (rawLine in output.lineSequence()) {
            val t = rawLine.trim()
            if (t.endsWith(":") && !t.startsWith("Address:") && !t.startsWith("State:") &&
                !t.startsWith("Bluetooth") && !t.startsWith("Devices") && !t.startsWith("Connected:") &&
                !t.startsWith("Not Connected:")
            ) {
                if (currentName != null && currentAddr != null) {
                    out.add(
                        BluetoothDeviceInfo(
                            id = currentAddr,
                            name = currentName,
                            address = currentAddr,
                            connected = currentConnected,
                            paired = true
                        )
                    )
                }
                currentName = t.removeSuffix(":").trim()
                currentAddr = null
                currentConnected = false
            } else if (t.startsWith("Address:")) {
                currentAddr = t.removePrefix("Address:").trim()
            } else if (t.startsWith("Connected:")) {
                currentConnected = t.removePrefix("Connected:").trim().equals("Yes", ignoreCase = true)
            }
        }
        if (currentName != null && currentAddr != null) {
            out.add(
                BluetoothDeviceInfo(
                    id = currentAddr,
                    name = currentName,
                    address = currentAddr,
                    connected = currentConnected,
                    paired = true
                )
            )
        }
        return out
    }

    private fun extractMacFromWindowsInstanceId(instanceId: String): String? {
        val regex = Regex("([0-9A-Fa-f]{12})")
        val match = regex.findAll(instanceId).lastOrNull()?.value ?: return null
        return match.chunked(2).joinToString(":") { it.uppercase() }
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
