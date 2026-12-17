package com.nexustools.knode.usb

import android.content.ContextWrapper
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val androidUsbProviderSuite = jestSuite("AndroidUsbProvider") {
    it("exercises AndroidUsbProvider null/stub context fallbacks, device guards, and lifecycle cleanup") {
        val noCtx = AndroidUsbProvider(contextProvider = { null })
        expect(noCtx.backendId).toBe("android-usb-host")
        expect(noCtx.isSupported).toBe(false)
        expect(noCtx.getDevices()).toEqual(emptyList<UsbDeviceInfo>())

        val setup = UsbControlTransferParams("vendor", "device", 1, 0, 0)
        expect.suspending { noCtx.scanDevices(emptyList()) }.rejects.toThrow(UsbUnsupportedException::class)
        expect.suspending { noCtx.open("usb-1") }.rejects.toThrow(UsbUnsupportedException::class)
        noCtx.close("usb-1")
        expect.suspending { noCtx.selectConfiguration("usb-1", 1) }.rejects.toThrow(UsbException::class)
        expect.suspending { noCtx.claimInterface("usb-1", 0) }.rejects.toThrow(UsbException::class)
        expect.suspending { noCtx.releaseInterface("usb-1", 0) }.rejects.toThrow(UsbException::class)
        expect.suspending { noCtx.selectAlternateInterface("usb-1", 0, 0) }.rejects.toThrow(UsbException::class)
        expect.suspending { noCtx.controlTransferIn("usb-1", setup, 8) }.rejects.toThrow(UsbException::class)
        expect.suspending { noCtx.controlTransferOut("usb-1", setup, byteArrayOf(1)) }.rejects.toThrow(UsbException::class)
        expect.suspending { noCtx.transferIn("usb-1", 1, 8) }.rejects.toThrow(UsbException::class)
        expect.suspending { noCtx.transferOut("usb-1", 1, byteArrayOf(1)) }.rejects.toThrow(UsbException::class)
        expect.suspending { noCtx.clearHalt("usb-1", "in", 1) }.rejects.toThrow(UsbException::class)
        expect.suspending { noCtx.reset("usb-1") }.rejects.toThrow(UsbException::class)

        noCtx.setConnectionListener(onConnect = {}, onDisconnect = {})
        noCtx.dispose()

        val stubCtx = AndroidUsbProvider(contextProvider = { ContextWrapper(null) })
        expect(stubCtx.isSupported).toBe(false)
        expect(stubCtx.getDevices()).toEqual(emptyList<UsbDeviceInfo>())
        expect.suspending { stubCtx.open("usb-1") }.rejects.toThrow(UsbUnsupportedException::class)
    }
}
