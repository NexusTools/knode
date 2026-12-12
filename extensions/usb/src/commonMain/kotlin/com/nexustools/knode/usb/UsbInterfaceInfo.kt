package com.nexustools.knode.usb

/**
 * USB interface descriptor and claim state corresponding to W3C `USBInterface`.
 */
data class UsbInterfaceInfo(
    val interfaceNumber: Int,
    val alternate: UsbAlternateInterfaceInfo,
    val alternates: List<UsbAlternateInterfaceInfo> = listOf(alternate),
    val claimed: Boolean = false
)
