package com.nexustools.knode.usb

/**
 * Transfer completion status corresponding to W3C WebUSB `USBTransferStatus`.
 */
enum class UsbTransferStatus(val wireValue: String) {
    OK("ok"),
    STALL("stall"),
    BABBLE("babble");

    companion object {
        fun fromWireValue(raw: String?): UsbTransferStatus = when (raw?.lowercase()) {
            "stall" -> STALL
            "babble" -> BABBLE
            else -> OK
        }
    }
}
