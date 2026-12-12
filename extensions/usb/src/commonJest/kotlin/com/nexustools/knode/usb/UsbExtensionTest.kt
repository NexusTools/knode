package com.nexustools.knode.usb

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite

private class TestUsbProvider(
    override val isSupported: Boolean = true
) : UsbProvider {
    override val backendId: String = "test-usb"

    val devices = linkedMapOf<String, UsbDeviceInfo>()
    val openedIds = linkedSetOf<String>()
    val claimedByDevice = linkedMapOf<String, MutableSet<Int>>()
    val selectedAltByDevice = linkedMapOf<String, MutableMap<Int, Int>>()
    val controlInResponses = linkedMapOf<Int, ByteArray>()
    val bulkEchoQueue = ArrayDeque<ByteArray>()
    var clearedHalts = ArrayList<String>()
    var resetCount: Int = 0

    private var connectListener: ((UsbDeviceInfo) -> Unit)? = null
    private var disconnectListener: ((UsbDeviceInfo) -> Unit)? = null

    fun registerDevice(device: UsbDeviceInfo) {
        devices[device.id] = device
    }

    fun simulateConnect(device: UsbDeviceInfo) {
        devices[device.id] = device
        connectListener?.invoke(device)
    }

    fun simulateDisconnect(deviceId: String) {
        val prev = devices.remove(deviceId) ?: return
        openedIds.remove(deviceId)
        claimedByDevice.remove(deviceId)
        disconnectListener?.invoke(prev.copy(opened = false))
    }

    private fun snapshotDevice(deviceId: String): UsbDeviceInfo {
        val base = devices[deviceId] ?: throw UsbException(UsbException.NOT_FOUND_ERROR, "Unknown USB device $deviceId")
        val claimed = claimedByDevice[deviceId].orEmpty()
        val alts = selectedAltByDevice[deviceId].orEmpty()
        val updatedConfigs = base.configurations.map { cfg ->
            cfg.copy(
                interfaces = cfg.interfaces.map { iface ->
                    val chosenAltNum = alts[iface.interfaceNumber]
                    val activeAlt = if (chosenAltNum != null) {
                        iface.alternates.firstOrNull { it.alternateSetting == chosenAltNum } ?: iface.alternate
                    } else iface.alternate
                    iface.copy(
                        alternate = activeAlt,
                        claimed = iface.interfaceNumber in claimed
                    )
                }
            )
        }
        val activeCfg = updatedConfigs.firstOrNull { it.configurationValue == base.configuration?.configurationValue }
            ?: updatedConfigs.firstOrNull()
        return base.copy(
            opened = deviceId in openedIds,
            configuration = activeCfg,
            configurations = updatedConfigs
        )
    }

    override suspend fun getDevices(): List<UsbDeviceInfo> = devices.keys.map(::snapshotDevice)

    override suspend fun scanDevices(filters: List<UsbDeviceFilter>): List<UsbDeviceInfo> = getDevices()

    override suspend fun open(deviceId: String): UsbDeviceInfo {
        if (deviceId !in devices) throw UsbException(UsbException.NOT_FOUND_ERROR, "Unknown device $deviceId")
        openedIds.add(deviceId)
        return snapshotDevice(deviceId)
    }

    override suspend fun close(deviceId: String) {
        openedIds.remove(deviceId)
        claimedByDevice.remove(deviceId)
    }

    override suspend fun selectConfiguration(deviceId: String, configurationValue: Int): UsbDeviceInfo {
        if (deviceId !in openedIds) throw UsbException(UsbException.INVALID_STATE_ERROR, "Device $deviceId not opened")
        val dev = devices[deviceId]!!
        val cfg = dev.configurations.firstOrNull { it.configurationValue == configurationValue }
            ?: throw UsbException(UsbException.NOT_FOUND_ERROR, "Configuration $configurationValue not found")
        devices[deviceId] = dev.copy(configuration = cfg)
        return snapshotDevice(deviceId)
    }

    override suspend fun claimInterface(deviceId: String, interfaceNumber: Int): UsbDeviceInfo {
        if (deviceId !in openedIds) throw UsbException(UsbException.INVALID_STATE_ERROR, "Device $deviceId not opened")
        claimedByDevice.getOrPut(deviceId) { LinkedHashSet() }.add(interfaceNumber)
        return snapshotDevice(deviceId)
    }

    override suspend fun releaseInterface(deviceId: String, interfaceNumber: Int): UsbDeviceInfo {
        if (deviceId !in openedIds) throw UsbException(UsbException.INVALID_STATE_ERROR, "Device $deviceId not opened")
        claimedByDevice[deviceId]?.remove(interfaceNumber)
        return snapshotDevice(deviceId)
    }

    override suspend fun selectAlternateInterface(deviceId: String, interfaceNumber: Int, alternateSetting: Int): UsbDeviceInfo {
        if (deviceId !in openedIds) throw UsbException(UsbException.INVALID_STATE_ERROR, "Device $deviceId not opened")
        selectedAltByDevice.getOrPut(deviceId) { LinkedHashMap() }[interfaceNumber] = alternateSetting
        return snapshotDevice(deviceId)
    }

    override suspend fun controlTransferIn(deviceId: String, setup: UsbControlTransferParams, length: Int): UsbTransferResult {
        if (deviceId !in openedIds) throw UsbException(UsbException.INVALID_STATE_ERROR, "Device $deviceId not opened")
        val data = controlInResponses[setup.request] ?: ByteArray(length) { it.toByte() }
        return UsbTransferResult(UsbTransferStatus.OK, data = data.copyOf(minOf(length, data.size)))
    }

    override suspend fun controlTransferOut(deviceId: String, setup: UsbControlTransferParams, data: ByteArray?): UsbTransferResult {
        if (deviceId !in openedIds) throw UsbException(UsbException.INVALID_STATE_ERROR, "Device $deviceId not opened")
        val bytes = data ?: ByteArray(0)
        controlInResponses[setup.request] = bytes.copyOf()
        return UsbTransferResult(UsbTransferStatus.OK, bytesWritten = bytes.size)
    }

    override suspend fun transferIn(deviceId: String, endpointNumber: Int, length: Int): UsbTransferResult {
        if (deviceId !in openedIds) throw UsbException(UsbException.INVALID_STATE_ERROR, "Device $deviceId not opened")
        val data = if (bulkEchoQueue.isNotEmpty()) bulkEchoQueue.removeFirst() else ByteArray(0)
        return UsbTransferResult(UsbTransferStatus.OK, data = data.copyOf(minOf(length, data.size)))
    }

    override suspend fun transferOut(deviceId: String, endpointNumber: Int, data: ByteArray): UsbTransferResult {
        if (deviceId !in openedIds) throw UsbException(UsbException.INVALID_STATE_ERROR, "Device $deviceId not opened")
        bulkEchoQueue.addLast(data.copyOf())
        return UsbTransferResult(UsbTransferStatus.OK, bytesWritten = data.size)
    }

    override suspend fun clearHalt(deviceId: String, direction: String, endpointNumber: Int) {
        clearedHalts.add("$direction:$endpointNumber")
    }

    override suspend fun reset(deviceId: String) {
        resetCount++
    }

    override fun setConnectionListener(onConnect: ((UsbDeviceInfo) -> Unit)?, onDisconnect: ((UsbDeviceInfo) -> Unit)?) {
        connectListener = onConnect
        disconnectListener = onDisconnect
    }

    override fun dispose() {
        openedIds.clear()
        claimedByDevice.clear()
    }
}

@JestSuite
val usbExtensionSuite: JestSuiteNode = jestSuite("UsbExtensionTest") {

    beforeEach {
        UsbExtension.resetForTesting()
    }

    afterEach {
        UsbExtension.resetForTesting()
    }

    it("returns NotFoundError when no device matches or no chooser is installed", timeoutMs = 15_000L) {
        val provider = TestUsbProvider()
        provider.registerDevice(
            UsbDeviceInfo(id = "usb-1", vendorId = 0x1209, productId = 0x0001, productName = "TestGadget")
        )
        val manager = UsbManager(provider)

        var noChooserErr: UsbException? = null
        try {
            manager.requestDevice(listOf(UsbDeviceFilter(vendorId = 0x1209)))
        } catch (e: UsbException) {
            noChooserErr = e
        }
        expect(noChooserErr?.errorName).toEqual(UsbException.NOT_FOUND_ERROR)

        manager.setDeviceChooser { candidates, _ -> candidates.firstOrNull() }
        var noMatchErr: UsbException? = null
        try {
            manager.requestDevice(listOf(UsbDeviceFilter(vendorId = 0xDEAD)))
        } catch (e: UsbException) {
            noMatchErr = e
        }
        expect(noMatchErr?.errorName).toEqual(UsbException.NOT_FOUND_ERROR)
    }

    it("supports filter matching, open, configuration/interface claiming, control and bulk transfers, and hotplug events", timeoutMs = 15_000L) {
        val epIn = UsbEndpointInfo(endpointNumber = 1, direction = "in", type = "bulk", packetSize = 64)
        val epOut = UsbEndpointInfo(endpointNumber = 1, direction = "out", type = "bulk", packetSize = 64)
        val alt0 = UsbAlternateInterfaceInfo(
            alternateSetting = 0,
            interfaceClass = 0xFF,
            interfaceSubclass = 0x01,
            interfaceProtocol = 0x00,
            interfaceName = "VendorBulk",
            endpoints = listOf(epIn, epOut)
        )
        val iface0 = UsbInterfaceInfo(interfaceNumber = 0, alternate = alt0)
        val cfg1 = UsbConfigurationInfo(configurationValue = 1, configurationName = "Default", interfaces = listOf(iface0))
        val targetDevice = UsbDeviceInfo(
            id = "usb-dev-1",
            vendorId = 0x2341,
            productId = 0x8036,
            manufacturerName = "Arduino",
            productName = "Leonardo",
            serialNumber = "SN-001",
            configuration = cfg1,
            configurations = listOf(cfg1)
        )

        val provider = TestUsbProvider()
        provider.registerDevice(targetDevice)

        val manager = UsbExtension.install()
        manager.setProviderOverride(provider)
        manager.setDeviceChooser { candidates, _ -> candidates.firstOrNull() }

        val chosen = manager.requestDevice(
            listOf(UsbDeviceFilter(vendorId = 0x2341, productId = 0x8036, classCode = 0xFF))
        )
        expect(chosen.id).toEqual("usb-dev-1")

        val opened = manager.open(chosen.id)
        expect(opened.opened).toBe(true)

        val configured = manager.selectConfiguration(chosen.id, 1)
        expect(configured.configuration?.configurationValue).toEqual(1)

        val claimed = manager.claimInterface(chosen.id, 0)
        expect(claimed.configuration?.interfaces?.get(0)?.claimed).toBe(true)

        val outSetup = UsbControlTransferParams("vendor", "interface", request = 0x42, value = 1, index = 0)
        val ctrlOut = manager.controlTransferOut(chosen.id, outSetup, byteArrayOf(0xAA.toByte(), 0x55))
        expect(ctrlOut.status).toEqual(UsbTransferStatus.OK)
        expect(ctrlOut.bytesWritten).toEqual(2)

        val ctrlIn = manager.controlTransferIn(chosen.id, outSetup, 4)
        expect(ctrlIn.status).toEqual(UsbTransferStatus.OK)
        expect(ctrlIn.data?.toList()).toEqual(listOf(0xAA.toByte(), 0x55))

        val bulkOut = manager.transferOut(chosen.id, 1, byteArrayOf(10, 20, 30))
        expect(bulkOut.bytesWritten).toEqual(3)

        val bulkIn = manager.transferIn(chosen.id, 1, 16)
        expect(bulkIn.data?.toList()).toEqual(listOf(10.toByte(), 20.toByte(), 30.toByte()))

        manager.clearHalt(chosen.id, "in", 1)
        manager.reset(chosen.id)
        expect(provider.clearedHalts).toEqual(listOf("in:1"))
        expect(provider.resetCount).toEqual(1)

        val released = manager.releaseInterface(chosen.id, 0)
        expect(released.configuration?.interfaces?.get(0)?.claimed).toBe(false)

        val events = ArrayList<String>()
        manager.addConnectionListener(
            onConnect = { events.add("connect:${it.id}") },
            onDisconnect = { events.add("disconnect:${it.id}") }
        )
        provider.simulateConnect(targetDevice.copy(id = "usb-dev-2"))
        provider.simulateDisconnect("usb-dev-2")
        expect(events).toEqual(listOf("connect:usb-dev-2", "disconnect:usb-dev-2"))

        manager.close(chosen.id)
    }

    it("fails with NotSupportedError when provider reports unsupported", timeoutMs = 15_000L) {
        val manager = UsbManager(TestUsbProvider(isSupported = false))
        expect(manager.isSupported).toBe(false)

        var err: UsbException? = null
        try {
            manager.requestDevice()
        } catch (e: UsbException) {
            err = e
        }
        expect(err?.errorName).toEqual(UsbException.NOT_SUPPORTED_ERROR)
    }
}
