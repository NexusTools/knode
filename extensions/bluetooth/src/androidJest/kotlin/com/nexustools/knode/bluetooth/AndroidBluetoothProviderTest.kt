package com.nexustools.knode.bluetooth

import android.content.ContextWrapper
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val androidBluetoothProviderSuite = jestSuite("AndroidBluetoothProvider") {
    it("exercises AndroidBluetoothProvider null/stub context paths, errors, and listener disposal") {
        val noCtxProvider = AndroidBluetoothProvider(contextProvider = { null })
        expect(noCtxProvider.backendId).toBe("android-bluetooth-gatt")
        expect(noCtxProvider.isSupported).toBe(false)
        expect(noCtxProvider.getAvailability()).toBe(false)
        expect(noCtxProvider.getDevices()).toEqual(emptyList<BluetoothDeviceInfo>())

        expect.suspending { noCtxProvider.scanDevices(BluetoothRequestOptions(acceptAllDevices = true)) }
            .rejects.toThrow(BluetoothException::class)
        expect.suspending { noCtxProvider.connect("AA:BB:CC:DD:EE:FF") }
            .rejects.toThrow(BluetoothException::class)
        noCtxProvider.disconnect("missing-id")
        expect.suspending { noCtxProvider.getPrimaryServices("missing-id", null) }
            .rejects.toThrow(BluetoothException::class)
        expect.suspending { noCtxProvider.getCharacteristics("missing-id", "0x180D", null) }
            .rejects.toThrow(BluetoothException::class)
        expect.suspending { noCtxProvider.readCharacteristic("missing-id", "0x180D", "0x2A37") }
            .rejects.toThrow(BluetoothException::class)
        expect.suspending { noCtxProvider.writeCharacteristic("missing-id", "0x180D", "0x2A37", byteArrayOf(1), true) }
            .rejects.toThrow(BluetoothException::class)
        expect.suspending { noCtxProvider.readDescriptor("missing-id", "0x180D", "0x2A37", "0x2902") }
            .rejects.toThrow(BluetoothException::class)
        expect.suspending { noCtxProvider.writeDescriptor("missing-id", "0x180D", "0x2A37", "0x2902", byteArrayOf(1)) }
            .rejects.toThrow(BluetoothException::class)
        expect.suspending { noCtxProvider.startNotifications("missing-id", "0x180D", "0x2A37") }
            .rejects.toThrow(BluetoothException::class)
        expect.suspending { noCtxProvider.stopNotifications("missing-id", "0x180D", "0x2A37") }
            .rejects.toThrow(BluetoothException::class)

        noCtxProvider.setCharacteristicNotificationListener { _, _, _, _ -> }
        noCtxProvider.setDisconnectionListener { }
        noCtxProvider.dispose()

        val stubCtxProvider = AndroidBluetoothProvider(contextProvider = { ContextWrapper(null) })
        expect(stubCtxProvider.isSupported).toBe(false)
        expect(stubCtxProvider.getAvailability()).toBe(false)
        expect(stubCtxProvider.getDevices()).toEqual(emptyList<BluetoothDeviceInfo>())
        expect.suspending { stubCtxProvider.scanDevices(BluetoothRequestOptions(acceptAllDevices = true)) }
            .rejects.toThrow(BluetoothException::class)
        expect.suspending { stubCtxProvider.connect("AA:BB:CC:DD:EE:FF") }
            .rejects.toThrow(BluetoothException::class)
    }
}
