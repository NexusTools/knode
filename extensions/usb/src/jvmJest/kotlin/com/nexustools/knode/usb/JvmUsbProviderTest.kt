package com.nexustools.knode.usb

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import java.io.File
import java.nio.file.Files

@JestSuite
val jvmUsbProviderSuite = jestSuite("JvmUsbProvider") {
    it("exercises JvmUsbProvider capability probes and unsupported USB operations") {
        val provider = createPlatformUsbProvider()
        expect(provider.backendId).toBe("jvm-host-usb")
        expect(provider.isSupported).toBe(false)

        val devices = provider.getDevices()
        val osName = System.getProperty("os.name").orEmpty().lowercase()
        if ("linux" !in osName) {
            expect(devices).toEqual(emptyList<UsbDeviceInfo>())
        } else {
            expect(devices.all { it.id.isNotBlank() }).toBe(true)
        }

        val setup = UsbControlTransferParams("vendor", "device", 1, 0, 0)
        expect.suspending { provider.scanDevices(emptyList()) }.rejects.toThrow(UsbUnsupportedException::class)
        expect.suspending { provider.open("usb-1") }.rejects.toThrow(UsbUnsupportedException::class)
        expect.suspending { provider.close("usb-1") }.rejects.toThrow(UsbUnsupportedException::class)
        expect.suspending { provider.selectConfiguration("usb-1", 1) }.rejects.toThrow(UsbUnsupportedException::class)
        expect.suspending { provider.claimInterface("usb-1", 0) }.rejects.toThrow(UsbUnsupportedException::class)
        expect.suspending { provider.releaseInterface("usb-1", 0) }.rejects.toThrow(UsbUnsupportedException::class)
        expect.suspending { provider.selectAlternateInterface("usb-1", 0, 0) }.rejects.toThrow(UsbUnsupportedException::class)
        expect.suspending { provider.controlTransferIn("usb-1", setup, 8) }.rejects.toThrow(UsbUnsupportedException::class)
        expect.suspending { provider.controlTransferOut("usb-1", setup, byteArrayOf(1)) }.rejects.toThrow(UsbUnsupportedException::class)
        expect.suspending { provider.transferIn("usb-1", 1, 8) }.rejects.toThrow(UsbUnsupportedException::class)
        expect.suspending { provider.transferOut("usb-1", 1, byteArrayOf(1)) }.rejects.toThrow(UsbUnsupportedException::class)
        expect.suspending { provider.clearHalt("usb-1", "in", 1) }.rejects.toThrow(UsbUnsupportedException::class)
        expect.suspending { provider.reset("usb-1") }.rejects.toThrow(UsbUnsupportedException::class)

        provider.setConnectionListener(onConnect = {}, onDisconnect = {})
        provider.dispose()
    }

    it("parses Linux sysfs USB device, interface, and endpoint descriptor trees accurately") {
        val tempRoot = Files.createTempDirectory("jusb-sysfs").toFile()
        try {
            val jvmProvider = JvmUsbProvider()
            expect(jvmProvider.enumerateSysfsDevices(File(tempRoot, "missing"))).toEqual(emptyList<UsbDeviceInfo>())

            // Device directory with full descriptors + 4 endpoints covering control/isoc/bulk/interrupt
            val devDir = File(tempRoot, "1-1").apply { mkdirs() }
            File(devDir, "idVendor").writeText("0x1209")
            File(devDir, "idProduct").writeText("0001")
            File(devDir, "bDeviceClass").writeText("00")
            File(devDir, "bDeviceSubClass").writeText("00")
            File(devDir, "bDeviceProtocol").writeText("00")
            File(devDir, "bcdDevice").writeText("0214")
            File(devDir, "bcdUSB").writeText("0200")
            File(devDir, "manufacturer").writeText("Nexus Tools")
            File(devDir, "product").writeText("Widget")
            File(devDir, "serial").writeText("SN-42")
            File(devDir, "busnum").writeText("1")
            File(devDir, "devnum").writeText("7")
            File(devDir, "bConfigurationValue").writeText("1")

            val isWindows = System.getProperty("os.name").orEmpty().lowercase().contains("win")
            if (!isWindows) {
                val ifaceDir = File(devDir, "1-1:1.0").apply { mkdirs() }
                File(ifaceDir, "bInterfaceNumber").writeText("00")
                File(ifaceDir, "bAlternateSetting").writeText("00")
                File(ifaceDir, "bInterfaceClass").writeText("ff")
                File(ifaceDir, "bInterfaceSubClass").writeText("01")
                File(ifaceDir, "bInterfaceProtocol").writeText("02")
                File(ifaceDir, "interface").writeText("VendorIface")

                fun addEp(name: String, addr: String, attr: String, pkt: String) {
                    val epDir = File(ifaceDir, name).apply { mkdirs() }
                    File(epDir, "bEndpointAddress").writeText(addr)
                    File(epDir, "bmAttributes").writeText(attr)
                    File(epDir, "wMaxPacketSize").writeText(pkt)
                }
                addEp("ep_81", "81", "01", "200") // IN isochronous
                addEp("ep_02", "02", "02", "40")  // OUT bulk
                addEp("ep_83", "83", "03", "10")  // IN interrupt
                addEp("ep_00", "00", "00", "08")  // OUT control

                // Sibling interface-named top directory (skipped) + minimal incomplete dir (skipped)
                File(tempRoot, "1-1:1.0").mkdirs()
            }
            File(tempRoot, "hub-no-ids").mkdirs()

            val parsed = jvmProvider.enumerateSysfsDevices(tempRoot)
            expect(parsed.size).toBe(1)
            val d = parsed[0]
            expect(d.vendorId).toBe(0x1209)
            expect(d.productId).toBe(0x0001)
            expect(d.manufacturerName).toBe("Nexus Tools")
            expect(d.productName).toBe("Widget")
            expect(d.serialNumber).toBe("SN-42")
            expect(d.systemPath).toBe("/dev/bus/usb/001/007")
            expect(d.deviceVersionMajor).toBe(2)
            expect(d.deviceVersionMinor).toBe(1)
            expect(d.deviceVersionSubminor).toBe(4)
            if (!isWindows) {
                val iface = d.configuration!!.interfaces[0]
                expect(iface.interfaceNumber).toBe(0)
                expect(iface.alternate.endpoints.size).toBe(4)
                expect(iface.alternate.endpoints.map { it.type }.toSet())
                    .toEqual(setOf("isochronous", "bulk", "interrupt", "control"))
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
