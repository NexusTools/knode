package com.nexustools.knode.usb

/**
 * USB device descriptor snapshot corresponding to W3C `USBDevice`.
 */
data class UsbDeviceInfo(
    val id: String,
    val vendorId: Int,
    val productId: Int,
    val deviceClass: Int = 0,
    val deviceSubclass: Int = 0,
    val deviceProtocol: Int = 0,
    val deviceVersionMajor: Int = 1,
    val deviceVersionMinor: Int = 0,
    val deviceVersionSubminor: Int = 0,
    val usbVersionMajor: Int = 2,
    val usbVersionMinor: Int = 0,
    val usbVersionSubminor: Int = 0,
    val manufacturerName: String? = null,
    val productName: String? = null,
    val serialNumber: String? = null,
    val opened: Boolean = false,
    val configuration: UsbConfigurationInfo? = null,
    val configurations: List<UsbConfigurationInfo> = emptyList(),
    val systemPath: String? = null
)
