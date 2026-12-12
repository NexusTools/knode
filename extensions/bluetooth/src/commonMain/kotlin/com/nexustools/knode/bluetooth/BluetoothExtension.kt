package com.nexustools.knode.bluetooth

import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Extension bootstrap and lifecycle coordinator for `:extensions:bluetooth`.
 */
object BluetoothExtension {
    const val PROPERTY_MANAGER: String = "knode.bluetooth.manager"

    private val lock = KNodePlatformLock()
    private var installedManager: BluetoothManager? = null

    fun install(manager: BluetoothManager = BluetoothManager.shared): BluetoothManager {
        lock.withLock {
            installedManager = manager
        }
        return manager
    }

    fun manager(): BluetoothManager =
        lock.withLock { installedManager } ?: BluetoothManager.shared

    fun canonicalUuid(raw: String): String = BluetoothUuidNormalizer.canonicalUuid(raw)

    fun resetForTesting() {
        lock.withLock {
            installedManager?.resetForTesting()
            installedManager = null
        }
        BluetoothManager.shared.resetForTesting()
    }
}
