package com.nexustools.knode.bluetooth

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite

private class TestBluetoothProvider(
    override val isSupported: Boolean = true,
    var available: Boolean = true
) : BluetoothProvider {
    override val backendId: String = "test-bluetooth"

    val devices = linkedMapOf<String, BluetoothDeviceInfo>()
    val connectedIds = linkedSetOf<String>()
    val characteristicValues = linkedMapOf<String, ByteArray>()
    val descriptorValues = linkedMapOf<String, ByteArray>()
    val activeNotifications = linkedSetOf<String>()
    private var notificationListener: ((String, String, String, ByteArray) -> Unit)? = null
    private var disconnectionListener: ((String) -> Unit)? = null

    fun registerDevice(device: BluetoothDeviceInfo) {
        devices[device.id] = device
        for (svc in device.services) {
            for (ch in svc.characteristics) {
                val cKey = "${device.id}|${svc.uuid.lowercase()}|${ch.uuid.lowercase()}"
                ch.value?.let { characteristicValues[cKey] = it.copyOf() }
                for (desc in ch.descriptors) {
                    val dKey = "$cKey|${desc.uuid.lowercase()}"
                    desc.value?.let { descriptorValues[dKey] = it.copyOf() }
                }
            }
        }
    }

    fun emitCharacteristicChange(deviceId: String, serviceUuid: String, characteristicUuid: String, value: ByteArray) {
        val key = "$deviceId|${serviceUuid.lowercase()}|${characteristicUuid.lowercase()}"
        characteristicValues[key] = value.copyOf()
        notificationListener?.invoke(deviceId, serviceUuid.lowercase(), characteristicUuid.lowercase(), value.copyOf())
    }

    override suspend fun getAvailability(): Boolean = isSupported && available

    override suspend fun getDevices(): List<BluetoothDeviceInfo> = devices.values.map {
        it.copy(connected = it.id in connectedIds)
    }

    override suspend fun scanDevices(options: BluetoothRequestOptions): List<BluetoothDeviceInfo> = getDevices()

    override suspend fun connect(deviceId: String): BluetoothDeviceInfo {
        val dev = devices[deviceId]
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Unknown device $deviceId")
        connectedIds.add(deviceId)
        return dev.copy(connected = true)
    }

    override suspend fun disconnect(deviceId: String) {
        val removed = connectedIds.remove(deviceId)
        if (removed) {
            disconnectionListener?.invoke(deviceId)
        }
    }

    override suspend fun getPrimaryServices(deviceId: String, serviceUuid: String?): List<BluetoothGattServiceInfo> {
        if (deviceId !in connectedIds) {
            throw BluetoothException(BluetoothException.INVALID_STATE_ERROR, "Device $deviceId is not connected")
        }
        val dev = devices[deviceId]
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Unknown device $deviceId")
        return if (serviceUuid == null) dev.services else dev.services.filter {
            it.uuid.equals(serviceUuid, ignoreCase = true)
        }
    }

    override suspend fun getCharacteristics(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String?
    ): List<BluetoothGattCharacteristicInfo> {
        val svc = getPrimaryServices(deviceId, serviceUuid).firstOrNull()
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Service $serviceUuid not found")
        return if (characteristicUuid == null) svc.characteristics else svc.characteristics.filter {
            it.uuid.equals(characteristicUuid, ignoreCase = true)
        }
    }

    override suspend fun readCharacteristic(deviceId: String, serviceUuid: String, characteristicUuid: String): ByteArray {
        val key = "$deviceId|${serviceUuid.lowercase()}|${characteristicUuid.lowercase()}"
        return characteristicValues[key]?.copyOf()
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Characteristic $characteristicUuid not found")
    }

    override suspend fun writeCharacteristic(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        value: ByteArray,
        withResponse: Boolean
    ) {
        val key = "$deviceId|${serviceUuid.lowercase()}|${characteristicUuid.lowercase()}"
        characteristicValues[key] = value.copyOf()
    }

    override suspend fun readDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String
    ): ByteArray {
        val key = "$deviceId|${serviceUuid.lowercase()}|${characteristicUuid.lowercase()}|${descriptorUuid.lowercase()}"
        return descriptorValues[key]?.copyOf()
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Descriptor $descriptorUuid not found")
    }

    override suspend fun writeDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String,
        value: ByteArray
    ) {
        val key = "$deviceId|${serviceUuid.lowercase()}|${characteristicUuid.lowercase()}|${descriptorUuid.lowercase()}"
        descriptorValues[key] = value.copyOf()
    }

    override suspend fun startNotifications(deviceId: String, serviceUuid: String, characteristicUuid: String) {
        activeNotifications.add("$deviceId|${serviceUuid.lowercase()}|${characteristicUuid.lowercase()}")
    }

    override suspend fun stopNotifications(deviceId: String, serviceUuid: String, characteristicUuid: String) {
        activeNotifications.remove("$deviceId|${serviceUuid.lowercase()}|${characteristicUuid.lowercase()}")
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
        connectedIds.clear()
        activeNotifications.clear()
    }
}

@JestSuite
val bluetoothExtensionSuite: JestSuiteNode = jestSuite("BluetoothExtensionTest") {

    beforeEach {
        BluetoothExtension.resetForTesting()
    }

    afterEach {
        BluetoothExtension.resetForTesting()
    }

    it("validates BluetoothRequestOptions and rejects empty or conflicting options with TypeError", timeoutMs = 15_000L) {
        val manager = BluetoothExtension.install()

        var errEmpty: BluetoothException? = null
        try {
            manager.requestDevice(BluetoothRequestOptions())
        } catch (e: BluetoothException) {
            errEmpty = e
        }
        expect(errEmpty?.errorName).toEqual(BluetoothException.TYPE_ERROR)

        var errBoth: BluetoothException? = null
        try {
            manager.requestDevice(
                BluetoothRequestOptions(
                    filters = listOf(BluetoothScanFilter(name = "Sensor")),
                    acceptAllDevices = true
                )
            )
        } catch (e: BluetoothException) {
            errBoth = e
        }
        expect(errBoth?.errorName).toEqual(BluetoothException.TYPE_ERROR)
    }

    it("returns NotFoundError when no chooser is installed or chooser cancels", timeoutMs = 15_000L) {
        val provider = TestBluetoothProvider()
        provider.registerDevice(
            BluetoothDeviceInfo(
                id = "ble-1",
                name = "HeartMonitor",
                advertisedServiceUuids = listOf("0000180d-0000-1000-8000-00805f9b34fb")
            )
        )
        val manager = BluetoothManager(provider)

        var noChooserErr: BluetoothException? = null
        try {
            manager.requestDevice(BluetoothRequestOptions(acceptAllDevices = true))
        } catch (e: BluetoothException) {
            noChooserErr = e
        }
        expect(noChooserErr?.errorName).toEqual(BluetoothException.NOT_FOUND_ERROR)

        manager.setDeviceChooser { _, _ -> null }
        var cancelledErr: BluetoothException? = null
        try {
            manager.requestDevice(BluetoothRequestOptions(acceptAllDevices = true))
        } catch (e: BluetoothException) {
            cancelledErr = e
        }
        expect(cancelledErr?.errorName).toEqual(BluetoothException.NOT_FOUND_ERROR)
    }

    it("supports discovery filtering, GATT connect, characteristic/descriptor read-write, notifications, and disconnect", timeoutMs = 15_000L) {
        val hrSvcUuid = "0000180d-0000-1000-8000-00805f9b34fb"
        val hrCharUuid = "00002a37-0000-1000-8000-00805f9b34fb"
        val descUuid = "00002902-0000-1000-8000-00805f9b34fb"

        val provider = TestBluetoothProvider()
        provider.registerDevice(
            BluetoothDeviceInfo(
                id = "dev-other",
                name = "Thermometer",
                advertisedServiceUuids = listOf("00001809-0000-1000-8000-00805f9b34fb")
            )
        )
        provider.registerDevice(
            BluetoothDeviceInfo(
                id = "dev-hr",
                name = "Polar H10",
                advertisedServiceUuids = listOf(hrSvcUuid),
                services = listOf(
                    BluetoothGattServiceInfo(
                        uuid = hrSvcUuid,
                        isPrimary = true,
                        characteristics = listOf(
                            BluetoothGattCharacteristicInfo(
                                uuid = hrCharUuid,
                                serviceUuid = hrSvcUuid,
                                properties = BluetoothCharacteristicProperties(read = true, write = true, notify = true),
                                value = byteArrayOf(0x00, 72),
                                descriptors = listOf(
                                    BluetoothGattDescriptorInfo(uuid = descUuid, value = byteArrayOf(0x00, 0x00))
                                )
                            )
                        )
                    )
                )
            )
        )

        val manager = BluetoothExtension.install()
        manager.setProviderOverride(provider)
        manager.setDeviceChooser { candidates, _ -> candidates.firstOrNull() }

        expect(manager.isSupported).toBe(true)
        expect(manager.getAvailability()).toBe(true)

        val chosen = manager.requestDevice(
            BluetoothRequestOptions(
                filters = listOf(BluetoothScanFilter(services = listOf("heart_rate"), namePrefix = "Polar"))
            )
        )
        expect(chosen.id).toEqual("dev-hr")

        val connected = manager.connect(chosen.id)
        expect(connected.connected).toBe(true)

        val svcs = manager.getPrimaryServices(chosen.id, "heart_rate")
        expect(svcs.size).toEqual(1)
        expect(svcs[0].uuid).toEqual(hrSvcUuid)

        val chars = manager.getCharacteristics(chosen.id, "heart_rate", "heart_rate_measurement")
        expect(chars.size).toEqual(1)
        expect(chars[0].properties.notify).toBe(true)

        val readInitial = manager.readCharacteristic(chosen.id, "heart_rate", "heart_rate_measurement")
        expect(readInitial.toList()).toEqual(listOf(0.toByte(), 72.toByte()))

        manager.writeCharacteristic(chosen.id, "heart_rate", "heart_rate_measurement", byteArrayOf(0x01, 88))
        val readAfter = manager.readCharacteristic(chosen.id, "heart_rate", "heart_rate_measurement")
        expect(readAfter.toList()).toEqual(listOf(1.toByte(), 88.toByte()))

        manager.writeDescriptor(chosen.id, "heart_rate", "heart_rate_measurement", "0x2902", byteArrayOf(0x01, 0x00))
        val descRead = manager.readDescriptor(chosen.id, "heart_rate", "heart_rate_measurement", "0x2902")
        expect(descRead.toList()).toEqual(listOf(1.toByte(), 0.toByte()))

        val receivedNotifications = ArrayList<ByteArray>()
        manager.addCharacteristicChangedListener { devId, _, charUuid, value ->
            if (devId == chosen.id && charUuid == hrCharUuid) {
                receivedNotifications.add(value)
            }
        }
        manager.startNotifications(chosen.id, "heart_rate", "heart_rate_measurement")
        provider.emitCharacteristicChange(chosen.id, hrSvcUuid, hrCharUuid, byteArrayOf(0x00, 95))
        expect(receivedNotifications.size).toEqual(1)
        expect(receivedNotifications[0].toList()).toEqual(listOf(0.toByte(), 95.toByte()))

        manager.stopNotifications(chosen.id, "heart_rate", "heart_rate_measurement")

        var disconnectedId: String? = null
        manager.addDisconnectionListener { disconnectedId = it }
        manager.disconnect(chosen.id)
        expect(disconnectedId).toEqual(chosen.id)
    }

    it("fails with NotSupportedError when provider reports unsupported", timeoutMs = 15_000L) {
        val manager = BluetoothManager(TestBluetoothProvider(isSupported = false))
        expect(manager.isSupported).toBe(false)
        expect(manager.getAvailability()).toBe(false)

        var err: BluetoothException? = null
        try {
            manager.requestDevice(BluetoothRequestOptions(acceptAllDevices = true))
        } catch (e: BluetoothException) {
            err = e
        }
        expect(err?.errorName).toEqual(BluetoothException.NOT_SUPPORTED_ERROR)
    }
}
