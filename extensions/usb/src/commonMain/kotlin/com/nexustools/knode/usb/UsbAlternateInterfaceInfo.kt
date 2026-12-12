package com.nexustools.knode.usb

/**
 * USB alternate interface descriptor corresponding to W3C `USBAlternateInterface`.
 */
data class UsbAlternateInterfaceInfo(
    val alternateSetting: Int,
    val interfaceClass: Int,
    val interfaceSubclass: Int,
    val interfaceProtocol: Int,
    val interfaceName: String? = null,
    val endpoints: List<UsbEndpointInfo> = emptyList()
)
