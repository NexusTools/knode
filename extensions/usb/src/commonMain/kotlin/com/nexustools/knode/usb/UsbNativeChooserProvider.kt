package com.nexustools.knode.usb

/**
 * Internal marker implemented by providers whose platform discovery call already executes a
 * native OS/browser interactive chooser (for example WebUSB `navigator.usb.requestDevice`).
 */
internal interface UsbNativeChooserProvider {
    fun nativeChooser(): UsbDeviceChooser
}
