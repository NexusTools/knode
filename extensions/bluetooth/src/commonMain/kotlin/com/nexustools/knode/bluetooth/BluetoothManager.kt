package com.nexustools.knode.bluetooth

import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Coordinates Bluetooth discovery, device selection via [BluetoothDeviceChooser], GATT server
 * connections, characteristic/descriptor I/O, and notification subscriptions across platforms.
 */
class BluetoothManager(
    initialProvider: BluetoothProvider? = null
) {
    private val lock = KNodePlatformLock()
    private var defaultProvider: BluetoothProvider? = initialProvider
    private var providerOverride: BluetoothProvider? = null
    private var deviceChooser: BluetoothDeviceChooser? = null

    private val characteristicListeners =
        ArrayList<(deviceId: String, serviceUuid: String, characteristicUuid: String, value: ByteArray) -> Unit>()
    private val disconnectionListeners = ArrayList<(deviceId: String) -> Unit>()

    init {
        initialProvider?.let(::wireProviderListeners)
    }

    val isSupported: Boolean
        get() = currentProvider().isSupported

    val supportsGattServer: Boolean
        get() = currentProvider().supportsGattServer

    fun currentProvider(): BluetoothProvider = lock.withLock {
        providerOverride ?: defaultProvider ?: createPlatformBluetoothProvider().also {
            wireProviderListeners(it)
            defaultProvider = it
        }
    }

    fun setProviderOverride(provider: BluetoothProvider?) {
        lock.withLock {
            providerOverride = provider
            val active = provider ?: defaultProvider
            active?.let(::wireProviderListeners)
        }
    }

    fun setDeviceChooser(chooser: BluetoothDeviceChooser?) {
        lock.withLock {
            deviceChooser = chooser
        }
    }

    suspend fun getAvailability(): Boolean {
        val provider = currentProvider()
        if (!provider.isSupported) return false
        return provider.getAvailability()
    }

    suspend fun getDevices(): List<BluetoothDeviceInfo> {
        val provider = currentProvider()
        if (!provider.isSupported) return emptyList()
        return provider.getDevices()
    }

    suspend fun requestDevice(options: BluetoothRequestOptions): BluetoothDeviceInfo {
        options.validate()
        val provider = currentProvider()
        if (!provider.isSupported) {
            throw BluetoothException(
                BluetoothException.NOT_SUPPORTED_ERROR,
                "Bluetooth is not supported on backend '${provider.backendId}'."
            )
        }
        val scanned = provider.scanDevices(options)
        val candidates = scanned.filter { options.matches(it) }
        if (candidates.isEmpty()) {
            throw BluetoothException(
                BluetoothException.NOT_FOUND_ERROR,
                "No Bluetooth devices matching the request options were found."
            )
        }
        val chooser = lock.withLock { deviceChooser }
            ?: (provider as? BluetoothNativeChooserProvider)?.nativeChooser()
            ?: throw BluetoothException(
                BluetoothException.NOT_FOUND_ERROR,
                "No Bluetooth device chooser is installed to select from ${candidates.size} candidate(s)."
            )
        return chooser.choose(candidates, options)
            ?: throw BluetoothException(
                BluetoothException.NOT_FOUND_ERROR,
                "User cancelled Bluetooth device selection."
            )
    }

    suspend fun connect(deviceId: String): BluetoothDeviceInfo {
        val provider = requireSupportedProvider()
        return provider.connect(deviceId)
    }

    suspend fun disconnect(deviceId: String) {
        val provider = requireSupportedProvider()
        provider.disconnect(deviceId)
    }

    suspend fun getPrimaryServices(
        deviceId: String,
        serviceUuid: String? = null
    ): List<BluetoothGattServiceInfo> {
        val provider = requireSupportedProvider()
        val canonical = serviceUuid?.let { BluetoothUuidNormalizer.canonicalUuid(it) }
        return provider.getPrimaryServices(deviceId, canonical)
    }

    suspend fun getCharacteristics(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String? = null
    ): List<BluetoothGattCharacteristicInfo> {
        val provider = requireSupportedProvider()
        val canonSvc = BluetoothUuidNormalizer.canonicalUuid(serviceUuid)
        val canonChar = characteristicUuid?.let { BluetoothUuidNormalizer.canonicalUuid(it) }
        return provider.getCharacteristics(deviceId, canonSvc, canonChar)
    }

    suspend fun readCharacteristic(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String
    ): ByteArray {
        val provider = requireSupportedProvider()
        return provider.readCharacteristic(
            deviceId,
            BluetoothUuidNormalizer.canonicalUuid(serviceUuid),
            BluetoothUuidNormalizer.canonicalUuid(characteristicUuid)
        )
    }

    suspend fun writeCharacteristic(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        value: ByteArray,
        withResponse: Boolean = true
    ) {
        val provider = requireSupportedProvider()
        provider.writeCharacteristic(
            deviceId,
            BluetoothUuidNormalizer.canonicalUuid(serviceUuid),
            BluetoothUuidNormalizer.canonicalUuid(characteristicUuid),
            value,
            withResponse
        )
    }

    suspend fun readDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String
    ): ByteArray {
        val provider = requireSupportedProvider()
        return provider.readDescriptor(
            deviceId,
            BluetoothUuidNormalizer.canonicalUuid(serviceUuid),
            BluetoothUuidNormalizer.canonicalUuid(characteristicUuid),
            BluetoothUuidNormalizer.canonicalUuid(descriptorUuid)
        )
    }

    suspend fun writeDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String,
        value: ByteArray
    ) {
        val provider = requireSupportedProvider()
        provider.writeDescriptor(
            deviceId,
            BluetoothUuidNormalizer.canonicalUuid(serviceUuid),
            BluetoothUuidNormalizer.canonicalUuid(characteristicUuid),
            BluetoothUuidNormalizer.canonicalUuid(descriptorUuid),
            value
        )
    }

    suspend fun startNotifications(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String
    ) {
        val provider = requireSupportedProvider()
        provider.startNotifications(
            deviceId,
            BluetoothUuidNormalizer.canonicalUuid(serviceUuid),
            BluetoothUuidNormalizer.canonicalUuid(characteristicUuid)
        )
    }

    suspend fun stopNotifications(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String
    ) {
        val provider = requireSupportedProvider()
        provider.stopNotifications(
            deviceId,
            BluetoothUuidNormalizer.canonicalUuid(serviceUuid),
            BluetoothUuidNormalizer.canonicalUuid(characteristicUuid)
        )
    }

    fun addCharacteristicChangedListener(
        listener: (deviceId: String, serviceUuid: String, characteristicUuid: String, value: ByteArray) -> Unit
    ) {
        lock.withLock {
            if (listener !in characteristicListeners) {
                characteristicListeners.add(listener)
            }
        }
    }

    fun removeCharacteristicChangedListener(
        listener: (deviceId: String, serviceUuid: String, characteristicUuid: String, value: ByteArray) -> Unit
    ) {
        lock.withLock {
            characteristicListeners.remove(listener)
        }
    }

    fun addDisconnectionListener(listener: (deviceId: String) -> Unit) {
        lock.withLock {
            if (listener !in disconnectionListeners) {
                disconnectionListeners.add(listener)
            }
        }
    }

    fun removeDisconnectionListener(listener: (deviceId: String) -> Unit) {
        lock.withLock {
            disconnectionListeners.remove(listener)
        }
    }

    fun resetForTesting() {
        lock.withLock {
            providerOverride?.dispose()
            providerOverride = null
            deviceChooser = null
            characteristicListeners.clear()
            disconnectionListeners.clear()
        }
    }

    private fun requireSupportedProvider(): BluetoothProvider {
        val provider = currentProvider()
        if (!provider.isSupported) {
            throw BluetoothException(
                BluetoothException.NOT_SUPPORTED_ERROR,
                "Bluetooth is not supported on backend '${provider.backendId}'."
            )
        }
        return provider
    }

    private fun wireProviderListeners(provider: BluetoothProvider) {
        provider.setCharacteristicNotificationListener { deviceId, serviceUuid, characteristicUuid, value ->
            val snapshot = lock.withLock { characteristicListeners.toList() }
            for (listener in snapshot) {
                listener(deviceId, serviceUuid, characteristicUuid, value)
            }
        }
        provider.setDisconnectionListener { deviceId ->
            val snapshot = lock.withLock { disconnectionListeners.toList() }
            for (listener in snapshot) {
                listener(deviceId)
            }
        }
    }

    companion object {
        val shared: BluetoothManager by lazy { BluetoothManager() }
    }
}
