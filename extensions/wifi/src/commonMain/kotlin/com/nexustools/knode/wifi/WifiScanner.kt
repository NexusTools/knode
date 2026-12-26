package com.nexustools.knode.wifi

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Coordinates Wi-Fi access point scanning across platform providers.
 */
class WifiScanner(
    initialProvider: WifiProvider? = null
) {
    private val lock = KNodePlatformLock()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var defaultProvider: WifiProvider? = initialProvider
    private var providerOverride: WifiProvider? = null

    val isSupported: Boolean
        get() = currentProvider().isSupported

    fun currentProvider(): WifiProvider = lock.withLock {
        providerOverride ?: defaultProvider ?: createPlatformWifiProvider().also {
            defaultProvider = it
        }
    }

    fun setProviderOverride(provider: WifiProvider?) {
        lock.withLock {
            providerOverride?.dispose()
            providerOverride = provider
        }
    }

    fun scanAccessPoints(): KNodePromise<List<WifiAccessPointInfo>> {
        val callerLoop = KNodeEventLoop.currentOrNull()
        val provider = currentProvider()
        if (!provider.isSupported) {
            return KNodePromise.reject(
                WifiUnsupportedException("Wi-Fi scanning is not supported on backend '${provider.backendId}'."),
                callerLoop
            )
        }
        return KNodePromise.async(scope, callerLoop) {
            provider.scanAccessPoints()
        }
    }

    fun scanAccessPointsSync(): List<WifiAccessPointInfo> {
        val provider = currentProvider()
        if (!provider.isSupported) {
            throw WifiUnsupportedException("Wi-Fi scanning is not supported on backend '${provider.backendId}'.")
        }
        return provider.scanAccessPointsSync()
    }

    fun resetForTesting() {
        lock.withLock {
            providerOverride?.dispose()
            providerOverride = null
        }
    }

    companion object {
        val shared: WifiScanner by lazy { WifiScanner() }
    }
}
