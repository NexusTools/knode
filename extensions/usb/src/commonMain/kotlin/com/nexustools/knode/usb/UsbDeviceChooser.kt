package com.nexustools.knode.usb

/**
 * Interactive or test-injected device picker invoked by [UsbManager.requestDevice] to select a
 * single USB device from matching candidates (returning `null` on cancellation).
 */
fun interface UsbDeviceChooser {
    suspend fun choose(
        candidates: List<UsbDeviceInfo>,
        filters: List<UsbDeviceFilter>
    ): UsbDeviceInfo?
}
