package com.nexustools.knode.wifi

import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Extension bootstrap and lifecycle coordinator for `:extensions:wifi`.
 */
object KNodeWifiExtension {
    const val PROPERTY_SCANNER: String = "knode.wifi.scanner"

    private val lock = KNodePlatformLock()
    private var installedScanner: WifiScanner? = null

    fun install(scanner: WifiScanner = WifiScanner.shared): WifiScanner {
        lock.withLock {
            installedScanner = scanner
        }
        return scanner
    }

    fun scanner(): WifiScanner =
        lock.withLock { installedScanner } ?: WifiScanner.shared

    fun scanAccessPoints(): KNodePromise<List<WifiAccessPointInfo>> =
        scanner().scanAccessPoints()

    fun scanAccessPointsSync(): List<WifiAccessPointInfo> =
        scanner().scanAccessPointsSync()

    fun resetForTesting() {
        lock.withLock {
            installedScanner?.resetForTesting()
            installedScanner = null
        }
        WifiScanner.shared.resetForTesting()
    }
}
