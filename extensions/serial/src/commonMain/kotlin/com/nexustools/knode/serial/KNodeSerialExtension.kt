package com.nexustools.knode.serial

import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Extension bootstrap and lifecycle coordinator for `:extensions:serial`.
 */
object KNodeSerialExtension {
    const val PROPERTY_MANAGER: String = "knode.serial.manager"

    private val lock = KNodePlatformLock()
    private var installedManager: SerialPortManager? = null

    fun install(manager: SerialPortManager = SerialPortManager.shared): SerialPortManager {
        lock.withLock {
            installedManager = manager
        }
        return manager
    }

    fun manager(): SerialPortManager =
        lock.withLock { installedManager } ?: SerialPortManager.shared

    fun listPorts(): KNodePromise<List<SerialPortInfo>> = manager().listPorts()

    fun open(
        pathOrId: String,
        config: SerialConfig = SerialConfig()
    ): KNodePromise<SerialPortHandle> = manager().open(pathOrId, config)

    fun resetForTesting() {
        lock.withLock {
            installedManager?.resetForTesting()
            installedManager = null
        }
        SerialPortManager.shared.resetForTesting()
    }
}
