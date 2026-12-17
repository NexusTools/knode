@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.usb

import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.interpretCPointer
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDictionaryGetValue
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFGetTypeID
import platform.CoreFoundation.CFMutableDictionaryRefVar
import platform.CoreFoundation.CFNumberGetTypeID
import platform.CoreFoundation.CFNumberGetValue
import platform.CoreFoundation.CFNumberRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringCreateWithCString
import platform.CoreFoundation.CFStringGetCString
import platform.CoreFoundation.CFStringGetTypeID
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.kCFAllocatorDefault
import platform.CoreFoundation.kCFNumberIntType
import platform.CoreFoundation.kCFStringEncodingUTF8
import platform.IOKit.IOIteratorNext
import platform.IOKit.IOObjectRelease
import platform.IOKit.IORegistryEntryCreateCFProperties
import platform.IOKit.IORegistryEntryGetName
import platform.IOKit.IOServiceGetMatchingServices
import platform.IOKit.IOServiceMatching
import platform.IOKit.kIOMainPortDefault

/**
 * macOS (`macosArm64`) [UsbProvider] enumerating USB devices through `IOKit`
 * (`IOUSBHostDevice` / `IOUSBDevice` registry entries and `CFDictionary` properties).
 * Exclusive `IOUSBHostInterface` transfers are not yet wired, so [isSupported] reports `false`.
 */
internal class MacosUsbProvider : UsbProvider {
    override val backendId: String = "macos-iokit-usb"
    override val isSupported: Boolean = false

    private val lock = KNodePlatformLock()
    private var onConnectListener: ((UsbDeviceInfo) -> Unit)? = null
    private var onDisconnectListener: ((UsbDeviceInfo) -> Unit)? = null

    override suspend fun getDevices(): List<UsbDeviceInfo> {
        val primary = queryIoKitClass("IOUSBHostDevice")
        if (primary.isNotEmpty()) return primary
        return queryIoKitClass("IOUSBDevice")
    }

    private fun queryIoKitClass(serviceClass: String): List<UsbDeviceInfo> = memScoped {
        val matching = IOServiceMatching(serviceClass) ?: return@memScoped emptyList()
        val iteratorVar = alloc<UIntVar>()
        val kr = IOServiceGetMatchingServices(kIOMainPortDefault, matching, iteratorVar.ptr)
        if (kr != 0) return@memScoped emptyList()
        val iterator = iteratorVar.value
        val out = ArrayList<UsbDeviceInfo>()
        try {
            val propsVar = alloc<CFMutableDictionaryRefVar>()
            val nameBuf = allocArray<ByteVar>(256)
            while (true) {
                val service = IOIteratorNext(iterator)
                if (service == 0u) break
                try {
                    val regName = if (IORegistryEntryGetName(service, nameBuf) == 0) {
                        nameBuf.toKString().trim().ifEmpty { null }
                    } else null

                    propsVar.value = null
                    if (IORegistryEntryCreateCFProperties(service, propsVar.ptr, kCFAllocatorDefault, 0u) == 0) {
                        val dict = propsVar.value
                        if (dict != null) {
                            try {
                                val vid = readCfInt(dict, "idVendor")
                                val pid = readCfInt(dict, "idProduct")
                                if (vid != null && pid != null) {
                                    val devClass = readCfInt(dict, "bDeviceClass") ?: 0
                                    val devSub = readCfInt(dict, "bDeviceSubClass") ?: 0
                                    val devProto = readCfInt(dict, "bDeviceProtocol") ?: 0
                                    val bcdDev = readCfInt(dict, "bcdDevice") ?: 0x0100
                                    val bcdUsb = readCfInt(dict, "bcdUSB") ?: 0x0200
                                    val locId = readCfInt(dict, "locationID")
                                    val mfg = readCfString(dict, "USB Vendor Name")
                                    val prod = readCfString(dict, "USB Product Name") ?: regName
                                    val serial = readCfString(dict, "USB Serial Number")
                                    val id = locId?.let { "0x${it.toUInt().toString(16)}" }
                                        ?: "${vid.toString(16)}:${pid.toString(16)}:${serial ?: out.size}"
                                    out.add(
                                        UsbDeviceInfo(
                                            id = id,
                                            vendorId = vid,
                                            productId = pid,
                                            deviceClass = devClass,
                                            deviceSubclass = devSub,
                                            deviceProtocol = devProto,
                                            deviceVersionMajor = (bcdDev ushr 8) and 0xFF,
                                            deviceVersionMinor = (bcdDev ushr 4) and 0x0F,
                                            deviceVersionSubminor = bcdDev and 0x0F,
                                            usbVersionMajor = (bcdUsb ushr 8) and 0xFF,
                                            usbVersionMinor = (bcdUsb ushr 4) and 0x0F,
                                            usbVersionSubminor = bcdUsb and 0x0F,
                                            manufacturerName = mfg,
                                            productName = prod,
                                            serialNumber = serial
                                        )
                                    )
                                }
                            } finally {
                                CFRelease(dict)
                            }
                        }
                    }
                } finally {
                    IOObjectRelease(service)
                }
            }
        } finally {
            IOObjectRelease(iterator)
        }
        out
    }

    private fun readCfInt(dict: CFDictionaryRef, keyName: String): Int? = memScoped {
        val cfKey = CFStringCreateWithCString(kCFAllocatorDefault, keyName, kCFStringEncodingUTF8) ?: return@memScoped null
        try {
            val raw = CFDictionaryGetValue(dict, cfKey) ?: return@memScoped null
            if (CFGetTypeID(raw) != CFNumberGetTypeID()) return@memScoped null
            val numRef: CFNumberRef = interpretCPointer(raw.rawValue) ?: return@memScoped null
            val out = alloc<IntVar>()
            if (CFNumberGetValue(numRef, kCFNumberIntType, out.ptr)) out.value else null
        } finally {
            CFRelease(cfKey)
        }
    }

    private fun readCfString(dict: CFDictionaryRef, keyName: String): String? = memScoped {
        val cfKey = CFStringCreateWithCString(kCFAllocatorDefault, keyName, kCFStringEncodingUTF8) ?: return@memScoped null
        try {
            val raw = CFDictionaryGetValue(dict, cfKey) ?: return@memScoped null
            if (CFGetTypeID(raw) != CFStringGetTypeID()) return@memScoped null
            val strRef: CFStringRef = interpretCPointer(raw.rawValue) ?: return@memScoped null
            val buf = allocArray<ByteVar>(512)
            if (CFStringGetCString(strRef, buf, 512L, kCFStringEncodingUTF8)) {
                buf.toKString().trim().ifEmpty { null }
            } else null
        } finally {
            CFRelease(cfKey)
        }
    }

    override suspend fun scanDevices(filters: List<UsbDeviceFilter>): List<UsbDeviceInfo> {
        throw UsbUnsupportedException("IOUSBHostInterface transfer operations are not supported on macOS without a driver extension/entitlement.")
    }

    override suspend fun open(deviceId: String): UsbDeviceInfo {
        throw UsbUnsupportedException("Opening exclusive IOUSBHostInterface handle for '$deviceId' is not supported.")
    }

    override suspend fun close(deviceId: String) {
        throw UsbUnsupportedException("Closing IOUSBHostInterface handle for '$deviceId' is not supported.")
    }

    override suspend fun selectConfiguration(deviceId: String, configurationValue: Int): UsbDeviceInfo {
        throw UsbUnsupportedException("macOS IOUSB configuration selection is not supported.")
    }

    override suspend fun claimInterface(deviceId: String, interfaceNumber: Int): UsbDeviceInfo {
        throw UsbUnsupportedException("macOS IOUSB interface claiming is not supported.")
    }

    override suspend fun releaseInterface(deviceId: String, interfaceNumber: Int): UsbDeviceInfo {
        throw UsbUnsupportedException("macOS IOUSB interface release is not supported.")
    }

    override suspend fun selectAlternateInterface(deviceId: String, interfaceNumber: Int, alternateSetting: Int): UsbDeviceInfo {
        throw UsbUnsupportedException("macOS IOUSB alternate interface selection is not supported.")
    }

    override suspend fun controlTransferIn(deviceId: String, setup: UsbControlTransferParams, length: Int): UsbTransferResult {
        throw UsbUnsupportedException("macOS IOUSB controlTransferIn is not supported.")
    }

    override suspend fun controlTransferOut(deviceId: String, setup: UsbControlTransferParams, data: ByteArray?): UsbTransferResult {
        throw UsbUnsupportedException("macOS IOUSB controlTransferOut is not supported.")
    }

    override suspend fun transferIn(deviceId: String, endpointNumber: Int, length: Int): UsbTransferResult {
        throw UsbUnsupportedException("macOS IOUSB transferIn is not supported.")
    }

    override suspend fun transferOut(deviceId: String, endpointNumber: Int, data: ByteArray): UsbTransferResult {
        throw UsbUnsupportedException("macOS IOUSB transferOut is not supported.")
    }

    override suspend fun clearHalt(deviceId: String, direction: String, endpointNumber: Int) {
        throw UsbUnsupportedException("macOS IOUSB clearHalt is not supported.")
    }

    override suspend fun reset(deviceId: String) {
        throw UsbUnsupportedException("macOS IOUSB reset is not supported.")
    }

    override fun setConnectionListener(onConnect: ((UsbDeviceInfo) -> Unit)?, onDisconnect: ((UsbDeviceInfo) -> Unit)?) {
        lock.withLock {
            onConnectListener = onConnect
            onDisconnectListener = onDisconnect
        }
    }

    override fun dispose() {
        lock.withLock {
            onConnectListener = null
            onDisconnectListener = null
        }
    }
}

internal actual fun createPlatformUsbProvider(): UsbProvider = MacosUsbProvider()
