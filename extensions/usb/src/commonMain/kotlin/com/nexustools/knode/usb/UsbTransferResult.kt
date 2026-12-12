package com.nexustools.knode.usb

/**
 * Result of a USB IN or OUT control, bulk, or interrupt transfer.
 */
data class UsbTransferResult(
    val status: UsbTransferStatus,
    val data: ByteArray? = null,
    val bytesWritten: Int = 0
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is UsbTransferResult) return false
        if (status != other.status) return false
        if (bytesWritten != other.bytesWritten) return false
        val a = data
        val b = other.data
        if (a == null && b == null) return true
        if (a == null || b == null) return false
        return a.contentEquals(b)
    }

    override fun hashCode(): Int {
        var result = status.hashCode()
        result = 31 * result + (data?.contentHashCode() ?: 0)
        result = 31 * result + bytesWritten
        return result
    }
}
