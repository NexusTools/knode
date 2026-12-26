package com.nexustools.knode.serial

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Coordinates serial port enumeration and opening across platform providers.
 */
class SerialPortManager(
    initialProvider: SerialPortProvider? = null
) {
    private val lock = KNodePlatformLock()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var defaultProvider: SerialPortProvider? = initialProvider
    private var providerOverride: SerialPortProvider? = null

    val isSupported: Boolean
        get() = currentProvider().isSupported

    fun currentProvider(): SerialPortProvider = lock.withLock {
        providerOverride ?: defaultProvider ?: createPlatformSerialPortProvider().also {
            defaultProvider = it
        }
    }

    fun setProviderOverride(provider: SerialPortProvider?) {
        lock.withLock {
            providerOverride?.dispose()
            providerOverride = provider
        }
    }

    fun listPorts(): KNodePromise<List<SerialPortInfo>> {
        val callerLoop = KNodeEventLoop.currentOrNull()
        val provider = currentProvider()
        if (!provider.isSupported) {
            return KNodePromise.reject(
                SerialUnsupportedException("Serial port enumeration is not supported on backend '${provider.backendId}'."),
                callerLoop
            )
        }
        return KNodePromise.async(scope, callerLoop) {
            provider.listPorts()
        }
    }

    fun open(
        pathOrId: String,
        config: SerialConfig = SerialConfig()
    ): KNodePromise<SerialPortHandle> {
        val callerLoop = KNodeEventLoop.currentOrNull()
        if (pathOrId.isBlank()) {
            return KNodePromise.reject(
                SerialException(SerialException.TYPE_ERROR, "Serial port pathOrId must not be blank."),
                callerLoop
            )
        }
        try {
            config.validate()
        } catch (err: SerialException) {
            return KNodePromise.reject(err, callerLoop)
        }
        val provider = currentProvider()
        if (!provider.isSupported) {
            return KNodePromise.reject(
                SerialUnsupportedException("Serial port access is not supported on backend '${provider.backendId}'."),
                callerLoop
            )
        }
        return KNodePromise.async(scope, callerLoop) {
            provider.open(pathOrId.trim(), config)
        }
    }

    fun resetForTesting() {
        lock.withLock {
            providerOverride?.dispose()
            providerOverride = null
        }
    }

    companion object {
        val shared: SerialPortManager by lazy { SerialPortManager() }
    }
}
