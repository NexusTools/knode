package com.nexustools.knode.usb

import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Coordinates USB device discovery, user/test chooser selection via [UsbDeviceChooser],
 * configuration/interface claiming, control and bulk/interrupt endpoint transfers, and
 * hotplug connection/disconnection notifications across platforms.
 */
class UsbManager(
    initialProvider: UsbProvider? = null
) {
    private val lock = KNodePlatformLock()
    private var defaultProvider: UsbProvider? = initialProvider
    private var providerOverride: UsbProvider? = null
    private var deviceChooser: UsbDeviceChooser? = null

    private val connectListeners = ArrayList<(UsbDeviceInfo) -> Unit>()
    private val disconnectListeners = ArrayList<(UsbDeviceInfo) -> Unit>()

    init {
        initialProvider?.let(::wireProviderListeners)
    }

    val isSupported: Boolean
        get() = currentProvider().isSupported

    fun currentProvider(): UsbProvider = lock.withLock {
        providerOverride ?: defaultProvider ?: UsbProviderFactory.createProvider().also {
            wireProviderListeners(it)
            defaultProvider = it
        }
    }

    fun setProviderOverride(provider: UsbProvider?) {
        lock.withLock {
            providerOverride = provider
            val active = provider ?: defaultProvider
            active?.let(::wireProviderListeners)
        }
    }

    fun setDeviceChooser(chooser: UsbDeviceChooser?) {
        lock.withLock {
            deviceChooser = chooser
        }
    }

    suspend fun getDevices(): List<UsbDeviceInfo> {
        val provider = currentProvider()
        if (!provider.isSupported) return emptyList()
        return provider.getDevices()
    }

    suspend fun requestDevice(filters: List<UsbDeviceFilter> = emptyList()): UsbDeviceInfo {
        val provider = currentProvider()
        if (!provider.isSupported) {
            throw UsbException(
                UsbException.NOT_SUPPORTED_ERROR,
                "USB is not supported on backend '${provider.backendId}'."
            )
        }
        val scanned = provider.scanDevices(filters)
        val candidates = if (filters.isEmpty()) {
            scanned
        } else {
            scanned.filter { dev -> filters.any { it.matches(dev) } }
        }
        if (candidates.isEmpty()) {
            throw UsbException(
                UsbException.NOT_FOUND_ERROR,
                "No USB devices matching the requested filters were found."
            )
        }
        val chooser = lock.withLock { deviceChooser }
            ?: (provider as? UsbNativeChooserProvider)?.nativeChooser()
            ?: throw UsbException(
                UsbException.NOT_FOUND_ERROR,
                "No USB device chooser is installed to select from ${candidates.size} candidate(s)."
            )
        return chooser.choose(candidates, filters)
            ?: throw UsbException(
                UsbException.NOT_FOUND_ERROR,
                "User cancelled USB device selection."
            )
    }

    suspend fun open(deviceId: String): UsbDeviceInfo =
        requireSupportedProvider().open(deviceId)

    suspend fun close(deviceId: String) {
        requireSupportedProvider().close(deviceId)
    }

    suspend fun selectConfiguration(deviceId: String, configurationValue: Int): UsbDeviceInfo =
        requireSupportedProvider().selectConfiguration(deviceId, configurationValue)

    suspend fun claimInterface(deviceId: String, interfaceNumber: Int): UsbDeviceInfo =
        requireSupportedProvider().claimInterface(deviceId, interfaceNumber)

    suspend fun releaseInterface(deviceId: String, interfaceNumber: Int): UsbDeviceInfo =
        requireSupportedProvider().releaseInterface(deviceId, interfaceNumber)

    suspend fun selectAlternateInterface(
        deviceId: String,
        interfaceNumber: Int,
        alternateSetting: Int
    ): UsbDeviceInfo =
        requireSupportedProvider().selectAlternateInterface(deviceId, interfaceNumber, alternateSetting)

    suspend fun controlTransferIn(
        deviceId: String,
        setup: UsbControlTransferParams,
        length: Int
    ): UsbTransferResult {
        setup.validate()
        if (length < 0) {
            throw UsbException(UsbException.TYPE_ERROR, "USB controlTransferIn length must be non-negative.")
        }
        return requireSupportedProvider().controlTransferIn(deviceId, setup, length)
    }

    suspend fun controlTransferOut(
        deviceId: String,
        setup: UsbControlTransferParams,
        data: ByteArray? = null
    ): UsbTransferResult {
        setup.validate()
        return requireSupportedProvider().controlTransferOut(deviceId, setup, data)
    }

    suspend fun transferIn(
        deviceId: String,
        endpointNumber: Int,
        length: Int
    ): UsbTransferResult {
        if (endpointNumber <= 0 || length < 0) {
            throw UsbException(UsbException.TYPE_ERROR, "Invalid endpointNumber=$endpointNumber or length=$length.")
        }
        return requireSupportedProvider().transferIn(deviceId, endpointNumber, length)
    }

    suspend fun transferOut(
        deviceId: String,
        endpointNumber: Int,
        data: ByteArray
    ): UsbTransferResult {
        if (endpointNumber <= 0) {
            throw UsbException(UsbException.TYPE_ERROR, "Invalid endpointNumber=$endpointNumber.")
        }
        return requireSupportedProvider().transferOut(deviceId, endpointNumber, data)
    }

    suspend fun clearHalt(deviceId: String, direction: String, endpointNumber: Int) {
        val dir = direction.lowercase()
        if (dir != "in" && dir != "out") {
            throw UsbException(UsbException.TYPE_ERROR, "Invalid USB endpoint direction '$direction'.")
        }
        requireSupportedProvider().clearHalt(deviceId, dir, endpointNumber)
    }

    suspend fun reset(deviceId: String) {
        requireSupportedProvider().reset(deviceId)
    }

    fun addConnectionListener(
        onConnect: ((UsbDeviceInfo) -> Unit)? = null,
        onDisconnect: ((UsbDeviceInfo) -> Unit)? = null
    ) {
        lock.withLock {
            if (onConnect != null && onConnect !in connectListeners) {
                connectListeners.add(onConnect)
            }
            if (onDisconnect != null && onDisconnect !in disconnectListeners) {
                disconnectListeners.add(onDisconnect)
            }
        }
    }

    fun removeConnectionListeners() {
        lock.withLock {
            connectListeners.clear()
            disconnectListeners.clear()
        }
    }

    fun emitDeviceConnected(device: UsbDeviceInfo) {
        val snapshot = lock.withLock { connectListeners.toList() }
        for (listener in snapshot) {
            listener(device)
        }
    }

    fun emitDeviceDisconnected(device: UsbDeviceInfo) {
        val snapshot = lock.withLock { disconnectListeners.toList() }
        for (listener in snapshot) {
            listener(device)
        }
    }

    fun resetForTesting() {
        lock.withLock {
            providerOverride?.dispose()
            providerOverride = null
            deviceChooser = null
            connectListeners.clear()
            disconnectListeners.clear()
        }
    }

    private fun requireSupportedProvider(): UsbProvider {
        val provider = currentProvider()
        if (!provider.isSupported) {
            throw UsbException(
                UsbException.NOT_SUPPORTED_ERROR,
                "USB is not supported on backend '${provider.backendId}'."
            )
        }
        return provider
    }

    private fun wireProviderListeners(provider: UsbProvider) {
        provider.setConnectionListener(
            onConnect = { dev -> emitDeviceConnected(dev) },
            onDisconnect = { dev -> emitDeviceDisconnected(dev) }
        )
    }

    companion object {
        val shared: UsbManager by lazy { UsbManager() }
    }
}
