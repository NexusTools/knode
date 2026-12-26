@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.bluetooth

import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.system.io.KNodeIoDispatcher
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.toKString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import platform.posix.closedir
import platform.posix.fclose
import platform.posix.fgets
import platform.posix.fopen
import platform.posix.opendir
import platform.posix.readdir

/**
 * Linux (`linuxX64` & `linuxArm64`) [BluetoothProvider] backed by `libdbus-1.so.3`
 * BlueZ D-Bus (`org.bluez.Adapter1`, `org.bluez.Device1`, `org.bluez.GattService1`,
 * `org.bluez.GattCharacteristic1`, `org.bluez.GattDescriptor1`) with `StartNotify`
 * `PropertiesChanged` signal subscription and `/sys/class/bluetooth` fallback probes.
 */
internal class LinuxBluetoothProvider : BluetoothProvider {
    override val backendId: String = "linux-bluez-dbus"

    private data class NotifyTarget(
        val key: String,
        val deviceId: String,
        val devicePath: String,
        val serviceUuid: String,
        val characteristicUuid: String,
        val charPath: String,
        val matchRule: String
    )

    private val lock = KNodePlatformLock()
    private val client = LinuxBluezDBusClient()
    private val monitorScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var monitorJob: Job? = null

    private val notifyTargetsByCharPath = LinkedHashMap<String, NotifyTarget>()
    private val deviceIdByDevicePath = LinkedHashMap<String, String>()
    private val deviceMatchRulesById = LinkedHashMap<String, String>()

    private var notificationListener: ((String, String, String, ByteArray) -> Unit)? = null
    private var disconnectionListener: ((String) -> Unit)? = null

    override val isSupported: Boolean
        get() = client.isAvailable()

    override suspend fun getAvailability(): Boolean {
        if (client.isAvailable()) {
            try {
                val managed = KNodeIoDispatcher.shared.run { client.getManagedObjects() }
                if (managed.adapters.any { it.powered }) {
                    return true
                }
                if (managed.adapters.isNotEmpty()) {
                    return true
                }
            } catch (err: BluetoothException) {
                if (err.errorName == BluetoothException.SECURITY_ERROR) throw err
            }
        }
        return hasSysfsHciAdapter()
    }

    override suspend fun getDevices(): List<BluetoothDeviceInfo> {
        if (client.isAvailable()) {
            try {
                val managed = KNodeIoDispatcher.shared.run { client.getManagedObjects() }
                return buildDeviceInfos(managed)
            } catch (err: BluetoothException) {
                if (err.errorName == BluetoothException.SECURITY_ERROR) throw err
            }
        }
        return readSysfsCachedDevices()
    }

    override suspend fun scanDevices(options: BluetoothRequestOptions): List<BluetoothDeviceInfo> {
        if (!client.isAvailable()) {
            throw BluetoothException(
                BluetoothException.NOT_SUPPORTED_ERROR,
                "Bluetooth LE scanning on Linux requires libdbus-1.so.3 and BlueZ."
            )
        }
        val initial = KNodeIoDispatcher.shared.run { client.getManagedObjects() }
        val adapter = initial.adapters.firstOrNull { it.powered }
            ?: initial.adapters.firstOrNull()
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "No BlueZ Bluetooth adapter found.")

        val startedHere = !adapter.discovering
        if (startedHere) {
            KNodeIoDispatcher.shared.run {
                client.callVoidMethod(adapter.path, LinuxBluezDBusClient.IFACE_BLUEZ_ADAPTER, "StartDiscovery")
            }
        }
        return try {
            delay(1_500L)
            val updated = KNodeIoDispatcher.shared.run { client.getManagedObjects() }
            buildDeviceInfos(updated)
        } finally {
            if (startedHere) {
                try {
                    KNodeIoDispatcher.shared.run {
                        client.callVoidMethod(adapter.path, LinuxBluezDBusClient.IFACE_BLUEZ_ADAPTER, "StopDiscovery")
                    }
                } catch (err: BluetoothException) {
                    if (err.errorName != BluetoothException.NOT_FOUND_ERROR &&
                        err.errorName != BluetoothException.INVALID_STATE_ERROR &&
                        err.errorName != BluetoothException.NOT_SUPPORTED_ERROR
                    ) {
                        throw err
                    }
                }
            }
        }
    }

    override suspend fun connect(deviceId: String): BluetoothDeviceInfo {
        if (!client.isAvailable()) {
            throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "libdbus-1.so.3 unavailable.")
        }
        var managed = KNodeIoDispatcher.shared.run { client.getManagedObjects() }
        val dev = findDeviceEntry(managed, deviceId)
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Bluetooth device '$deviceId' not found.")

        if (!dev.connected) {
            KNodeIoDispatcher.shared.run {
                client.callVoidMethod(dev.path, LinuxBluezDBusClient.IFACE_BLUEZ_DEVICE, "Connect", timeoutMs = 15_000)
            }
        }
        // Wait briefly for ServicesResolved if services are still populating.
        var attempts = 0
        while (attempts < 20) {
            managed = KNodeIoDispatcher.shared.run { client.getManagedObjects() }
            val updatedDev = findDeviceEntry(managed, deviceId)
            if (updatedDev != null && updatedDev.servicesResolved) break
            delay(100L)
            attempts++
        }

        val devRule = "type='signal',interface='${LinuxBluezDBusClient.IFACE_DBUS_PROPERTIES}',member='PropertiesChanged',path='${dev.path}'"
        lock.withLock {
            deviceIdByDevicePath[dev.path] = dev.address
            deviceMatchRulesById[dev.address] = devRule
        }
        KNodeIoDispatcher.shared.run { client.addSignalMatch(devRule) }
        ensureMonitorLoopRunning()

        return buildDeviceInfos(managed).firstOrNull { it.id.equals(dev.address, ignoreCase = true) || it.id == deviceId }
            ?: BluetoothDeviceInfo(id = dev.address, name = dev.name, address = dev.address, connected = true)
    }

    override suspend fun disconnect(deviceId: String) {
        val (devPath, devRule, removedTargets) = lock.withLock {
            val path = deviceIdByDevicePath.entries.firstOrNull { it.value.equals(deviceId, ignoreCase = true) }?.key
            val rule = deviceMatchRulesById.remove(deviceId)
            if (path != null) deviceIdByDevicePath.remove(path)
            val targets = notifyTargetsByCharPath.values.filter { it.deviceId.equals(deviceId, ignoreCase = true) }
            for (t in targets) {
                notifyTargetsByCharPath.remove(t.charPath)
            }
            Triple(path, rule, targets)
        }

        if (client.isAvailable()) {
            KNodeIoDispatcher.shared.run {
                for (t in removedTargets) {
                    client.removeSignalMatch(t.matchRule)
                }
                if (devRule != null) {
                    client.removeSignalMatch(devRule)
                }
                val resolvedPath = devPath ?: findDevicePathOrNull(deviceId)
                if (resolvedPath != null) {
                    try {
                        client.callVoidMethod(resolvedPath, LinuxBluezDBusClient.IFACE_BLUEZ_DEVICE, "Disconnect")
                    } catch (err: BluetoothException) {
                        if (err.errorName != BluetoothException.NOT_FOUND_ERROR &&
                            err.errorName != BluetoothException.INVALID_STATE_ERROR &&
                            err.errorName != BluetoothException.NOT_SUPPORTED_ERROR
                        ) {
                            throw err
                        }
                    }
                }
            }
        }
        stopMonitorLoopIfIdle()
        lock.withLock { disconnectionListener }?.invoke(deviceId)
    }

    override suspend fun getPrimaryServices(deviceId: String, serviceUuid: String?): List<BluetoothGattServiceInfo> {
        val managed = KNodeIoDispatcher.shared.run { client.getManagedObjects() }
        val devInfo = buildDeviceInfos(managed).firstOrNull {
            it.id.equals(deviceId, ignoreCase = true) || it.address.equals(deviceId, ignoreCase = true)
        } ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Bluetooth device '$deviceId' not found.")
        return if (serviceUuid == null) devInfo.services else devInfo.services.filter {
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
        val charEntry = resolveCharacteristicEntry(deviceId, serviceUuid, characteristicUuid)
        return KNodeIoDispatcher.shared.run {
            client.readGattValue(charEntry.path, LinuxBluezDBusClient.IFACE_BLUEZ_GATT_CHARACTERISTIC)
        }
    }

    override suspend fun writeCharacteristic(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        value: ByteArray,
        withResponse: Boolean
    ) {
        val charEntry = resolveCharacteristicEntry(deviceId, serviceUuid, characteristicUuid)
        val writeType = if (withResponse) "request" else "command"
        KNodeIoDispatcher.shared.run {
            client.writeGattValue(charEntry.path, LinuxBluezDBusClient.IFACE_BLUEZ_GATT_CHARACTERISTIC, value, writeType)
        }
    }

    override suspend fun readDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String
    ): ByteArray {
        val descEntry = resolveDescriptorEntry(deviceId, serviceUuid, characteristicUuid, descriptorUuid)
        return KNodeIoDispatcher.shared.run {
            client.readGattValue(descEntry.path, LinuxBluezDBusClient.IFACE_BLUEZ_GATT_DESCRIPTOR)
        }
    }

    override suspend fun writeDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String,
        value: ByteArray
    ) {
        val descEntry = resolveDescriptorEntry(deviceId, serviceUuid, characteristicUuid, descriptorUuid)
        KNodeIoDispatcher.shared.run {
            client.writeGattValue(descEntry.path, LinuxBluezDBusClient.IFACE_BLUEZ_GATT_DESCRIPTOR, value, null)
        }
    }

    override suspend fun startNotifications(deviceId: String, serviceUuid: String, characteristicUuid: String) {
        val managed = KNodeIoDispatcher.shared.run { client.getManagedObjects() }
        val dev = findDeviceEntry(managed, deviceId)
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Bluetooth device '$deviceId' not found.")
        val charEntry = findCharacteristicEntry(managed, dev.path, serviceUuid, characteristicUuid)
            ?: throw BluetoothException(
                BluetoothException.NOT_FOUND_ERROR,
                "Characteristic '$characteristicUuid' not found in service '$serviceUuid'."
            )
        val key = "${dev.address}|$serviceUuid|$characteristicUuid"
        val matchRule =
            "type='signal',interface='${LinuxBluezDBusClient.IFACE_DBUS_PROPERTIES}',member='PropertiesChanged',path='${charEntry.path}'"
        val target = NotifyTarget(
            key = key,
            deviceId = dev.address,
            devicePath = dev.path,
            serviceUuid = serviceUuid,
            characteristicUuid = characteristicUuid,
            charPath = charEntry.path,
            matchRule = matchRule
        )
        lock.withLock {
            notifyTargetsByCharPath[charEntry.path] = target
        }
        KNodeIoDispatcher.shared.run {
            client.addSignalMatch(matchRule)
            client.callVoidMethod(charEntry.path, LinuxBluezDBusClient.IFACE_BLUEZ_GATT_CHARACTERISTIC, "StartNotify")
        }
        ensureMonitorLoopRunning()
    }

    override suspend fun stopNotifications(deviceId: String, serviceUuid: String, characteristicUuid: String) {
        val target = lock.withLock {
            val found = notifyTargetsByCharPath.values.firstOrNull {
                (it.deviceId.equals(deviceId, ignoreCase = true) || it.devicePath == deviceId) &&
                    it.serviceUuid == serviceUuid &&
                    it.characteristicUuid == characteristicUuid
            }
            if (found != null) notifyTargetsByCharPath.remove(found.charPath)
            found
        } ?: return

        if (client.isAvailable()) {
            KNodeIoDispatcher.shared.run {
                client.removeSignalMatch(target.matchRule)
                try {
                    client.callVoidMethod(target.charPath, LinuxBluezDBusClient.IFACE_BLUEZ_GATT_CHARACTERISTIC, "StopNotify")
                } catch (err: BluetoothException) {
                    if (err.errorName != BluetoothException.NOT_FOUND_ERROR &&
                        err.errorName != BluetoothException.INVALID_STATE_ERROR &&
                        err.errorName != BluetoothException.NOT_SUPPORTED_ERROR
                    ) {
                        throw err
                    }
                }
            }
        }
        stopMonitorLoopIfIdle()
    }

    override fun setCharacteristicNotificationListener(
        listener: ((deviceId: String, serviceUuid: String, characteristicUuid: String, value: ByteArray) -> Unit)?
    ) {
        lock.withLock {
            notificationListener = listener
        }
    }

    override fun setDisconnectionListener(listener: ((deviceId: String) -> Unit)?) {
        lock.withLock {
            disconnectionListener = listener
        }
    }

    override fun dispose() {
        val jobToCancel = lock.withLock {
            notificationListener = null
            disconnectionListener = null
            notifyTargetsByCharPath.clear()
            deviceIdByDevicePath.clear()
            deviceMatchRulesById.clear()
            monitorJob.also { monitorJob = null }
        }
        jobToCancel?.cancel()
        client.dispose()
    }

    private fun ensureMonitorLoopRunning() {
        lock.withLock {
            if (monitorJob?.isActive == true) return
            monitorJob = monitorScope.launch {
                while (isActive) {
                    val hasWatches = lock.withLock {
                        notifyTargetsByCharPath.isNotEmpty() || deviceMatchRulesById.isNotEmpty()
                    }
                    if (!hasWatches) break
                    val events = KNodeIoDispatcher.shared.run { client.pollSignalEvents(50) }
                    for (ev in events) {
                        handleSignalEvent(ev)
                    }
                }
            }
        }
    }

    private fun stopMonitorLoopIfIdle() {
        val jobToCancel = lock.withLock {
            if (notifyTargetsByCharPath.isEmpty() && deviceMatchRulesById.isEmpty()) {
                monitorJob.also { monitorJob = null }
            } else {
                null
            }
        }
        jobToCancel?.cancel()
    }

    private fun handleSignalEvent(ev: LinuxBluezDBusClient.DBusSignalEvent) {
        if (ev.ifaceName == LinuxBluezDBusClient.IFACE_BLUEZ_GATT_CHARACTERISTIC) {
            val value = ev.changedProperties["Value"] as? ByteArray ?: return
            val target = lock.withLock { notifyTargetsByCharPath[ev.path] } ?: return
            val listener = lock.withLock { notificationListener }
            listener?.invoke(target.deviceId, target.serviceUuid, target.characteristicUuid, value)
        } else if (ev.ifaceName == LinuxBluezDBusClient.IFACE_BLUEZ_DEVICE) {
            val connected = ev.changedProperties["Connected"] as? Boolean ?: return
            if (!connected) {
                val devId = lock.withLock { deviceIdByDevicePath[ev.path] } ?: return
                val listener = lock.withLock { disconnectionListener }
                listener?.invoke(devId)
            }
        }
    }

    private suspend fun resolveCharacteristicEntry(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String
    ): LinuxBluezDBusClient.CharacteristicEntry {
        val managed = KNodeIoDispatcher.shared.run { client.getManagedObjects() }
        val dev = findDeviceEntry(managed, deviceId)
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Bluetooth device '$deviceId' not found.")
        return findCharacteristicEntry(managed, dev.path, serviceUuid, characteristicUuid)
            ?: throw BluetoothException(
                BluetoothException.NOT_FOUND_ERROR,
                "Characteristic '$characteristicUuid' not found in service '$serviceUuid'."
            )
    }

    private suspend fun resolveDescriptorEntry(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String
    ): LinuxBluezDBusClient.DescriptorEntry {
        val managed = KNodeIoDispatcher.shared.run { client.getManagedObjects() }
        val dev = findDeviceEntry(managed, deviceId)
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Bluetooth device '$deviceId' not found.")
        val ch = findCharacteristicEntry(managed, dev.path, serviceUuid, characteristicUuid)
            ?: throw BluetoothException(
                BluetoothException.NOT_FOUND_ERROR,
                "Characteristic '$characteristicUuid' not found in service '$serviceUuid'."
            )
        return managed.descriptors.firstOrNull {
            it.characteristicPath == ch.path && it.uuid.equals(descriptorUuid, ignoreCase = true)
        } ?: throw BluetoothException(
            BluetoothException.NOT_FOUND_ERROR,
            "Descriptor '$descriptorUuid' not found on characteristic '$characteristicUuid'."
        )
    }

    private fun findDevicePathOrNull(deviceId: String): String? {
        val managed = client.getManagedObjects()
        return findDeviceEntry(managed, deviceId)?.path
    }

    private fun findDeviceEntry(
        managed: LinuxBluezDBusClient.ManagedObjectMap,
        deviceId: String
    ): LinuxBluezDBusClient.DeviceEntry? =
        managed.devices.firstOrNull {
            it.address.equals(deviceId, ignoreCase = true) || it.path == deviceId
        }

    private fun findCharacteristicEntry(
        managed: LinuxBluezDBusClient.ManagedObjectMap,
        devicePath: String,
        serviceUuid: String,
        characteristicUuid: String
    ): LinuxBluezDBusClient.CharacteristicEntry? {
        val svcPaths = managed.services
            .filter { it.devicePath == devicePath && it.uuid.equals(serviceUuid, ignoreCase = true) }
            .mapTo(HashSet()) { it.path }
        if (svcPaths.isEmpty()) return null
        return managed.characteristics.firstOrNull {
            it.servicePath in svcPaths && it.uuid.equals(characteristicUuid, ignoreCase = true)
        }
    }

    private fun buildDeviceInfos(managed: LinuxBluezDBusClient.ManagedObjectMap): List<BluetoothDeviceInfo> {
        val descsByChar = managed.descriptors.groupBy { it.characteristicPath }
        val charsBySvc = managed.characteristics.groupBy { it.servicePath }
        val svcsByDev = managed.services.groupBy { it.devicePath }

        return managed.devices.map { dev ->
            val svcInfos = svcsByDev[dev.path].orEmpty().map { svc ->
                val charInfos = charsBySvc[svc.path].orEmpty().map { ch ->
                    val descInfos = descsByChar[ch.path].orEmpty().map { d ->
                        BluetoothGattDescriptorInfo(uuid = d.uuid, value = d.value)
                    }
                    BluetoothGattCharacteristicInfo(
                        uuid = ch.uuid,
                        serviceUuid = svc.uuid,
                        properties = parseFlags(ch.flags),
                        value = ch.value,
                        descriptors = descInfos
                    )
                }
                BluetoothGattServiceInfo(
                    uuid = svc.uuid,
                    isPrimary = svc.isPrimary,
                    characteristics = charInfos
                )
            }
            BluetoothDeviceInfo(
                id = dev.address,
                name = dev.name,
                address = dev.address,
                rssi = dev.rssi,
                connected = dev.connected,
                paired = dev.paired,
                services = svcInfos,
                advertisedServiceUuids = dev.uuids,
                manufacturerData = dev.manufacturerData
            )
        }
    }

    private fun parseFlags(flags: List<String>): BluetoothCharacteristicProperties {
        val set = flags.mapTo(HashSet()) { it.lowercase() }
        return BluetoothCharacteristicProperties(
            broadcast = "broadcast" in set,
            read = "read" in set,
            writeWithoutResponse = "write-without-response" in set,
            write = "write" in set,
            notify = "notify" in set,
            indicate = "indicate" in set,
            authenticatedSignedWrites = "authenticated-signed-writes" in set,
            reliableWrite = "reliable-write" in set,
            writableAuxiliaries = "writable-auxiliaries" in set
        )
    }

    private fun hasSysfsHciAdapter(): Boolean {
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

    private fun readSysfsCachedDevices(): List<BluetoothDeviceInfo> {
        val result = ArrayList<BluetoothDeviceInfo>()
        val seen = HashSet<String>()
        val rootDir = opendir("/var/lib/bluetooth") ?: return result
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
        return result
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
}

internal actual fun createPlatformBluetoothProvider(): BluetoothProvider = LinuxBluetoothProvider()
