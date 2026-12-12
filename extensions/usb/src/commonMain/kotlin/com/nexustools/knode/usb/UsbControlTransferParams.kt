package com.nexustools.knode.usb

/**
 * Setup packet parameters for USB control transfers (`controlTransferIn` / `controlTransferOut`).
 */
data class UsbControlTransferParams(
    val requestType: String,
    val recipient: String,
    val request: Int,
    val value: Int,
    val index: Int
) {
    fun validate() {
        val rt = requestType.lowercase()
        if (rt != "standard" && rt != "class" && rt != "vendor") {
            throw UsbException(UsbException.TYPE_ERROR, "Invalid USB control requestType '$requestType'.")
        }
        val rec = recipient.lowercase()
        if (rec != "device" && rec != "interface" && rec != "endpoint" && rec != "other") {
            throw UsbException(UsbException.TYPE_ERROR, "Invalid USB control recipient '$recipient'.")
        }
    }

    fun toBmRequestType(directionIn: Boolean): Int {
        val dirBit = if (directionIn) 0x80 else 0x00
        val typeBits = when (requestType.lowercase()) {
            "class" -> 0x20
            "vendor" -> 0x40
            else -> 0x00
        }
        val recBits = when (recipient.lowercase()) {
            "interface" -> 0x01
            "endpoint" -> 0x02
            "other" -> 0x03
            else -> 0x00
        }
        return dirBit or typeBits or recBits
    }
}
