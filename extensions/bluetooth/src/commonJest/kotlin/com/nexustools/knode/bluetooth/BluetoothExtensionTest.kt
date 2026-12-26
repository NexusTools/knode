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
        expect(manager.supportsGattServer).toBe(false)
        expect(provider.supportsGattServer).toBe(false)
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

    it("exercises active platform BluetoothProvider without CLI shell-outs", timeoutMs = 15_000L) {
        val directProvider = createPlatformBluetoothProvider()
        expect(directProvider.backendId.isNotBlank()).toBe(true)

        val manager = BluetoothExtension.install()
        val provider = manager.currentProvider()
        val available = manager.getAvailability()
        val devices = manager.getDevices()
        expect(devices.size >= 0).toBe(true)
        if (!provider.isSupported) {
            expect(available).toBe(false)
            var scanErr: BluetoothException? = null
            try {
                manager.requestDevice(BluetoothRequestOptions(acceptAllDevices = true))
            } catch (e: BluetoothException) {
                scanErr = e
            }
            expect(scanErr?.errorName).toEqual(BluetoothException.NOT_SUPPORTED_ERROR)
        }
    }

    it("covers BluetoothScanFilter, UUID normalizer, model equals/hashCode, and BluetoothManager error paths", timeoutMs = 15_000L) {
        // BluetoothUuidNormalizer full coverage
        expect(BluetoothUuidNormalizer.canonicalUuid("battery_level")).toBe("00002a19-0000-1000-8000-00805f9b34fb")
        expect(BluetoothUuidNormalizer.canonicalUuid("gatt.client_characteristic_configuration"))
            .toBe("00002902-0000-1000-8000-00805f9b34fb")
        expect(BluetoothUuidNormalizer.canonicalUuid("0x180D")).toBe("0000180d-0000-1000-8000-00805f9b34fb")
        expect(BluetoothUuidNormalizer.canonicalUuid("12345678-1234-1234-1234-1234567890ab"))
            .toBe("12345678-1234-1234-1234-1234567890ab")
        expect { BluetoothUuidNormalizer.canonicalUuid("  ") }.toThrow(BluetoothException::class)
        expect { BluetoothUuidNormalizer.canonicalUuid("not-a-valid-uuid-at-all") }.toThrow(BluetoothException::class)
        expect(BluetoothUuidNormalizer.canonicalUuidOrNull("  ")).toBeNull()
        expect(BluetoothUuidNormalizer.canonicalUuidOrNull("12345678_1234_1234_1234_1234567890ab")).toBeNull()
        expect(BluetoothUuidNormalizer.canonicalUuidOrNull("12345678-1234-1234-1234-1234567890zz")).toBeNull()

        // BluetoothScanFilter branches
        expect(BluetoothScanFilter().isEmpty()).toBe(true)
        val dev = BluetoothDeviceInfo(
            id = "d1",
            name = "Thermometer-1",
            address = "AA:BB:CC:DD:EE:FF",
            rssi = -55,
            advertisedServiceUuids = listOf("0x1809"),
            services = listOf(BluetoothGattServiceInfo("0x180A", isPrimary = true)),
            manufacturerData = mapOf(0x004C to byteArrayOf(0x10, 0x2F, 0x30))
        )
        expect(BluetoothScanFilter().matches(dev)).toBe(false)
        expect(BluetoothScanFilter(name = "Other").matches(dev)).toBe(false)
        expect(BluetoothScanFilter(namePrefix = "Scale").matches(dev)).toBe(false)
        expect(BluetoothScanFilter(namePrefix = "Therm").matches(dev.copy(name = null))).toBe(false)
        expect(BluetoothScanFilter(services = listOf("bad-uuid")).matches(dev)).toBe(false)
        expect(BluetoothScanFilter(services = listOf("0x180F")).matches(dev)).toBe(false)
        expect(BluetoothScanFilter(manufacturerId = 0x0006).matches(dev)).toBe(false)
        expect(
            BluetoothScanFilter(
                manufacturerId = 0x004C,
                manufacturerDataPrefix = byteArrayOf(0x10, 0x20, 0x30, 0x40)
            ).matches(dev)
        ).toBe(false)
        expect(
            BluetoothScanFilter(
                manufacturerId = 0x004C,
                manufacturerDataPrefix = byteArrayOf(0x10, 0x20),
                manufacturerDataMask = byteArrayOf(0xFF.toByte(), 0xF0.toByte())
            ).matches(dev)
        ).toBe(true)
        expect(
            BluetoothScanFilter(
                manufacturerId = 0x004C,
                manufacturerDataPrefix = byteArrayOf(0x10, 0x90.toByte()),
                manufacturerDataMask = byteArrayOf(0xFF.toByte(), 0xF0.toByte())
            ).matches(dev)
        ).toBe(false)

        val f1 = BluetoothScanFilter(
            services = listOf("0x1809"),
            name = "N",
            namePrefix = "N",
            manufacturerId = 1,
            manufacturerDataPrefix = byteArrayOf(1),
            manufacturerDataMask = byteArrayOf(2)
        )
        val f2 = f1.copy(manufacturerDataPrefix = byteArrayOf(1), manufacturerDataMask = byteArrayOf(2))
        val f3 = f1.copy(manufacturerDataMask = null)
        expect(f1 == f1).toBe(true)
        expect(f1.equals("bad")).toBe(false)
        expect(f1 == f2).toBe(true)
        expect(f1 == f3).toBe(false)
        expect(f1.hashCode()).toBe(f2.hashCode())
        expect(f3.hashCode() != 0).toBe(true)

        // Device, Characteristic, Descriptor equals/hashCode
        val dCopy = dev.copy(manufacturerData = mapOf(0x004C to byteArrayOf(0x10, 0x2F, 0x30)))
        expect(dev == dev).toBe(true)
        expect(dev.equals("x")).toBe(false)
        expect(dev == dCopy).toBe(true)
        expect(dev == dev.copy(manufacturerData = mapOf(0x004C to byteArrayOf(0x99.toByte())))).toBe(false)
        expect(dev == dev.copy(manufacturerData = emptyMap())).toBe(false)
        expect(dev.hashCode()).toBe(dCopy.hashCode())

        val desc1 = BluetoothGattDescriptorInfo("0x2902", byteArrayOf(1, 0))
        val desc2 = BluetoothGattDescriptorInfo("0x2902", null)
        expect(desc1 == desc1).toBe(true)
        expect(desc1.equals(1)).toBe(false)
        expect(desc1 == BluetoothGattDescriptorInfo("0x2902", byteArrayOf(1, 0))).toBe(true)
        expect(desc1 == desc2).toBe(false)
        expect(desc2 == BluetoothGattDescriptorInfo("0x2902", null)).toBe(true)
        expect(desc1.hashCode() != desc2.hashCode()).toBe(true)

        val char1 = BluetoothGattCharacteristicInfo("0x2A37", "0x180D", value = byteArrayOf(5), descriptors = listOf(desc1))
        val char2 = char1.copy(value = null)
        expect(char1 == char1).toBe(true)
        expect(char1.equals(1)).toBe(false)
        expect(char1 == char1.copy(value = byteArrayOf(5))).toBe(true)
        expect(char1 == char2).toBe(false)
        expect(char1.hashCode() != char2.hashCode()).toBe(true)

        // BluetoothManager error branches & listener removal
        val unsupportedMgr = BluetoothManager(TestBluetoothProvider(isSupported = false))
        expect.suspending { unsupportedMgr.connect("id") }.rejects.toThrow(BluetoothException::class)
        expect.suspending { unsupportedMgr.getPrimaryServices("id") }.rejects.toThrow(BluetoothException::class)

        val emptyProv = TestBluetoothProvider(isSupported = true)
        val mgr = BluetoothManager(emptyProv)
        val cl: (String, String, String, ByteArray) -> Unit = { _, _, _, _ -> }
        val dl: (String) -> Unit = {}
        mgr.addCharacteristicChangedListener(cl)
        mgr.removeCharacteristicChangedListener(cl)
        mgr.addDisconnectionListener(dl)
        mgr.removeDisconnectionListener(dl)
        expect.suspending { mgr.requestDevice(BluetoothRequestOptions(acceptAllDevices = true)) }
            .rejects.toThrow(BluetoothException::class)
        emptyProv.registerDevice(dev)
        expect.suspending { mgr.requestDevice(BluetoothRequestOptions(acceptAllDevices = true)) }
            .rejects.toThrow(BluetoothException::class)
        mgr.setDeviceChooser(BluetoothDeviceChooser { _, _ -> null })
        expect.suspending { mgr.requestDevice(BluetoothRequestOptions(acceptAllDevices = true)) }
            .rejects.toThrow(BluetoothException::class)
        mgr.setProviderOverride(null)
    }
}
