package com.nexustools.knode.usb

/**
 * USB configuration descriptor corresponding to W3C `USBConfiguration`.
 */
data class UsbConfigurationInfo(
    val configurationValue: Int,
    val configurationName: String? = null,
    val interfaces: List<UsbInterfaceInfo> = emptyList()
)
