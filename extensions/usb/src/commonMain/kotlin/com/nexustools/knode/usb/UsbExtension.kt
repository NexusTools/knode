package com.nexustools.knode.usb

import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Extension bootstrap and lifecycle coordinator for `:extensions:usb`.
 */
object UsbExtension {
    private val lock = KNodePlatformLock()
    private var installedManager: UsbManager? = null

    fun install(manager: UsbManager = UsbManager.shared): UsbManager = lock.withLock {
        installedManager = manager
        manager
    }

    fun manager(): UsbManager = lock.withLock {
        installedManager ?: UsbManager.shared
    }

    fun resetForTesting() {
        UsbManager.shared.resetForTesting()
        lock.withLock {
            installedManager = null
        }
    }
}
