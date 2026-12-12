package com.nexustools.knode.usb

/**
 * USB endpoint descriptor corresponding to W3C `USBEndpoint`.
 */
data class UsbEndpointInfo(
    val endpointNumber: Int,
    val direction: String,
    val type: String,
    val packetSize: Int = 64
)
