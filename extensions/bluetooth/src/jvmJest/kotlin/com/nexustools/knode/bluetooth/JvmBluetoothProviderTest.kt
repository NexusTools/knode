package com.nexustools.knode.bluetooth

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import java.io.File
import java.nio.file.Files

@JestSuite
val jvmBluetoothProviderSuite = jestSuite("JvmBluetoothProvider") {
    it("exercises JvmBluetoothProvider unsupported operations, listener wiring, and dispose") {
        val provider = createPlatformBluetoothProvider()
        expect(provider.backendId).toBe("jvm-host-bluetooth")
        expect(provider.isSupported).toBe(false)

        val available = provider.getAvailability()
        val devices = provider.getDevices()
        val osName = System.getProperty("os.name").orEmpty().lowercase()
        if ("linux" !in osName) {
            expect(available).toBe(false)
            expect(devices).toEqual(emptyList<BluetoothDeviceInfo>())
        } else {
            expect(devices.all { it.id.isNotBlank() }).toBe(true)
        }

        expect.suspending { provider.scanDevices(BluetoothRequestOptions(acceptAllDevices = true)) }
            .rejects.toThrow(BluetoothException::class)
        expect.suspending { provider.connect("AA:BB:CC:DD:EE:FF") }
            .rejects.toThrow(BluetoothException::class)
        expect.suspending { provider.getPrimaryServices("missing-device", null) }
            .rejects.toThrow(BluetoothException::class)
        expect.suspending { provider.getCharacteristics("missing-device", "0x180D", null) }
            .rejects.toThrow(BluetoothException::class)
        expect.suspending { provider.readCharacteristic("dev", "0x180D", "0x2A37") }
            .rejects.toThrow(BluetoothException::class)
        expect.suspending { provider.writeCharacteristic("dev", "0x180D", "0x2A37", byteArrayOf(1), true) }
            .rejects.toThrow(BluetoothException::class)
        expect.suspending { provider.readDescriptor("dev", "0x180D", "0x2A37", "0x2902") }
            .rejects.toThrow(BluetoothException::class)
        expect.suspending { provider.writeDescriptor("dev", "0x180D", "0x2A37", "0x2902", byteArrayOf(1)) }
            .rejects.toThrow(BluetoothException::class)
        expect.suspending { provider.startNotifications("dev", "0x180D", "0x2A37") }
            .rejects.toThrow(BluetoothException::class)

        var disconnectedId: String? = null
        provider.setCharacteristicNotificationListener { _, _, _, _ -> }
        provider.setDisconnectionListener { disconnectedId = it }
        provider.stopNotifications("dev", "0x180D", "0x2A37")
        provider.disconnect("dev-42")
        expect(disconnectedId).toBe("dev-42")
        provider.dispose()
    }

    it("parses Linux /sys/class/bluetooth adapter dirs and /var/lib/bluetooth cached BlueZ devices") {
        val tempRoot = Files.createTempDirectory("jbt-sysfs").toFile()
        try {
            val jvmProvider = JvmBluetoothProvider()
            val sysBt = File(tempRoot, "sys-bt")
            expect(jvmProvider.hasBluetoothAdapter(sysBt)).toBe(false)
            sysBt.mkdirs()
            File(sysBt, "not-hci").mkdirs()
            expect(jvmProvider.hasBluetoothAdapter(sysBt)).toBe(false)
            File(sysBt, "hci0").mkdirs()
            expect(jvmProvider.hasBluetoothAdapter(sysBt)).toBe(true)

            val varBt = File(tempRoot, "var-bt")
            expect(jvmProvider.enumerateBluezDevices(varBt)).toEqual(emptyList<BluetoothDeviceInfo>())
            val isWindows = System.getProperty("os.name").orEmpty().lowercase().contains("win")
            if (!isWindows) {
                val devDir = File(varBt, "AA:11:22:33:44:55/BB:66:77:88:99:00").apply { mkdirs() }
                File(devDir, "info").writeText(
                    """
                    [General]
                    Name=SensorTag
                    UUIDs=0000180d-0000-1000-8000-00805f9b34fb;0x180f;invalid
                    """.trimIndent()
                )
                // Duplicate device dir without readable info file
                File(varBt, "stray-file").writeText("skip")
                File(varBt, "AA:11:22:33:44:55/empty-dev").mkdirs()

                val devs = jvmProvider.enumerateBluezDevices(varBt)
                expect(devs.size).toBe(1)
                expect(devs[0].id).toBe("BB:66:77:88:99:00")
                expect(devs[0].name).toBe("SensorTag")
                expect(devs[0].paired).toBe(true)
                expect(devs[0].advertisedServiceUuids.size).toBe(2)
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
