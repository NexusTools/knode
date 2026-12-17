@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlinx.cinterop.BetaInteropApi::class,
    KNodeInternalNativeSpi::class
)

package com.nexustools.knode.bluetooth

import com.nexustools.knode.apple.AppleDataBridge
import com.nexustools.knode.runtime.KNodeInternalNativeSpi
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import platform.CoreBluetooth.CBAdvertisementDataServiceUUIDsKey
import platform.CoreBluetooth.CBCentralManager
import platform.CoreBluetooth.CBCentralManagerDelegateProtocol
import platform.CoreBluetooth.CBCharacteristic
import platform.CoreBluetooth.CBCharacteristicPropertyAuthenticatedSignedWrites
import platform.CoreBluetooth.CBCharacteristicPropertyBroadcast
import platform.CoreBluetooth.CBCharacteristicPropertyExtendedProperties
import platform.CoreBluetooth.CBCharacteristicPropertyIndicate
import platform.CoreBluetooth.CBCharacteristicPropertyNotify
import platform.CoreBluetooth.CBCharacteristicPropertyRead
import platform.CoreBluetooth.CBCharacteristicPropertyWrite
import platform.CoreBluetooth.CBCharacteristicPropertyWriteWithoutResponse
import platform.CoreBluetooth.CBCharacteristicWriteWithResponse
import platform.CoreBluetooth.CBCharacteristicWriteWithoutResponse
import platform.CoreBluetooth.CBDescriptor
import platform.CoreBluetooth.CBManagerStatePoweredOn
import platform.CoreBluetooth.CBManagerStateUnknown
import platform.CoreBluetooth.CBManagerStateUnsupported
import platform.CoreBluetooth.CBPeripheral
import platform.CoreBluetooth.CBPeripheralDelegateProtocol
import platform.CoreBluetooth.CBPeripheralStateConnected
import platform.CoreBluetooth.CBService
import platform.CoreBluetooth.CBUUID
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSNumber
import platform.darwin.NSObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Apple (`appleMain` — macOS & iOS) [BluetoothProvider] backed by `CoreBluetooth`
 * (`CBCentralManager`, `CBPeripheral`, `CBService`, `CBCharacteristic`, `CBDescriptor`).
 */
internal class AppleBluetoothProvider : BluetoothProvider {
    override val backendId: String = "apple-corebluetooth"

    private val lock = KNodePlatformLock()
    private var centralManager: CBCentralManager? = null
    private var centralDelegate: CentralDelegate? = null
    private var peripheralDelegate: PeripheralDelegate? = null
    private var lastState: Long = CBManagerStateUnknown

    private val peripheralsById = LinkedHashMap<String, CBPeripheral>()
    private val discoveredInfosById = LinkedHashMap<String, BluetoothDeviceInfo>()
    private val stateWaiters = ArrayList<CompletableDeferred<Long>>()

    private val connectWaiters = LinkedHashMap<String, CancellableContinuation<BluetoothDeviceInfo>>()
    private val servicesWaiters = LinkedHashMap<String, CancellableContinuation<List<BluetoothGattServiceInfo>>>()
    private val characteristicsWaiters = LinkedHashMap<String, CancellableContinuation<List<BluetoothGattCharacteristicInfo>>>()
    private val readCharWaiters = LinkedHashMap<String, CancellableContinuation<ByteArray>>()
    private val writeCharWaiters = LinkedHashMap<String, CancellableContinuation<Unit>>()
    private val readDescWaiters = LinkedHashMap<String, CancellableContinuation<ByteArray>>()
    private val writeDescWaiters = LinkedHashMap<String, CancellableContinuation<Unit>>()
    private val notifyWaiters = LinkedHashMap<String, CancellableContinuation<Unit>>()

    private var notificationListener: ((String, String, String, ByteArray) -> Unit)? = null
    private var disconnectionListener: ((String) -> Unit)? = null

    override val isSupported: Boolean
        get() = lock.withLock { lastState != CBManagerStateUnsupported }

    private fun ensureCentral(): CBCentralManager = lock.withLock {
        centralManager ?: run {
            val cDel = CentralDelegate()
            val pDel = PeripheralDelegate()
            val mgr = CBCentralManager(delegate = cDel, queue = null)
            centralDelegate = cDel
            peripheralDelegate = pDel
            centralManager = mgr
            lastState = mgr.state()
            mgr
        }
    }

    override suspend fun getAvailability(): Boolean {
        val mgr = ensureCentral()
        var pendingWaiter: CompletableDeferred<Long>? = null
        val immediate = lock.withLock {
            val current = mgr.state()
            if (current != CBManagerStateUnknown) {
                lastState = current
                current
            } else {
                val deferred = CompletableDeferred<Long>()
                pendingWaiter = deferred
                stateWaiters.add(deferred)
                null
            }
        }
        val state = if (immediate != null) {
            immediate
        } else {
            val awaited = withTimeoutOrNull(1_000L) {
                pendingWaiter!!.await()
            }
            if (awaited == null) {
                lock.withLock {
                    stateWaiters.remove(pendingWaiter)
                    mgr.state()
                }
            } else {
                awaited
            }
        }
        lock.withLock {
            lastState = state
        }
        return state == CBManagerStatePoweredOn
    }

    override suspend fun getDevices(): List<BluetoothDeviceInfo> =
        lock.withLock { discoveredInfosById.values.toList() }

    override suspend fun scanDevices(options: BluetoothRequestOptions): List<BluetoothDeviceInfo> {
        val mgr = ensureCentral()
        if (!getAvailability()) {
            val st = mgr.state()
            if (st == CBManagerStateUnsupported) {
                throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "CoreBluetooth is unsupported on this device.")
            }
            return emptyList()
        }
        val serviceUuids = options.filters
            .flatMap { it.services }
            .distinct()
            .mapNotNull { BluetoothUuidNormalizer.canonicalUuidOrNull(it) }
            .map { CBUUID.UUIDWithString(it) }
            .takeIf { it.isNotEmpty() }

        mgr.scanForPeripheralsWithServices(serviceUuids, null)
        try {
            delay(800L)
        } finally {
            mgr.stopScan()
        }
        return getDevices()
    }

    override suspend fun connect(deviceId: String): BluetoothDeviceInfo {
        val mgr = ensureCentral()
        val peripheral = lock.withLock { peripheralsById[deviceId] }
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Peripheral '$deviceId' not found.")

        if (peripheral.state() == CBPeripheralStateConnected) {
            return buildDeviceInfo(peripheral)
        }
        val res = withTimeoutOrNull(10_000L) {
            suspendCancellableCoroutine<BluetoothDeviceInfo> { cont ->
                lock.withLock {
                    connectWaiters[deviceId] = cont
                }
                mgr.connectPeripheral(peripheral, null)
            }
        }
        if (res == null) {
            lock.withLock {
                connectWaiters.remove(deviceId)
            }
            throw BluetoothException(BluetoothException.NETWORK_ERROR, "Timed out connecting to peripheral '$deviceId'.")
        }
        return res
    }

    override suspend fun disconnect(deviceId: String) {
        val mgr = ensureCentral()
        val peripheral = lock.withLock { peripheralsById[deviceId] } ?: return
        mgr.cancelPeripheralConnection(peripheral)
    }

    override suspend fun getPrimaryServices(
        deviceId: String,
        serviceUuid: String?
    ): List<BluetoothGattServiceInfo> {
        val peripheral = requireConnectedPeripheral(deviceId)
        val uuids = serviceUuid?.let { listOf(CBUUID.UUIDWithString(it)) }
        val discovered = withTimeoutOrNull(10_000L) {
            suspendCancellableCoroutine<List<BluetoothGattServiceInfo>> { cont ->
                lock.withLock {
                    servicesWaiters[deviceId] = cont
                }
                peripheral.discoverServices(uuids)
            }
        } ?: run {
            lock.withLock {
                servicesWaiters.remove(deviceId)
            }
            throw BluetoothException(BluetoothException.NETWORK_ERROR, "Timed out discovering GATT services on '$deviceId'.")
        }
        return if (serviceUuid == null) {
            discovered
        } else {
            discovered.filter { BluetoothUuidNormalizer.canonicalUuidOrNull(it.uuid) == serviceUuid }
        }
    }

    override suspend fun getCharacteristics(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String?
    ): List<BluetoothGattCharacteristicInfo> {
        val peripheral = requireConnectedPeripheral(deviceId)
        val service = findCbService(peripheral, serviceUuid)
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Service '$serviceUuid' not found on '$deviceId'.")
        val charUuids = characteristicUuid?.let { listOf(CBUUID.UUIDWithString(it)) }
        val key = "$deviceId|$serviceUuid"
        val discovered = withTimeoutOrNull(10_000L) {
            suspendCancellableCoroutine<List<BluetoothGattCharacteristicInfo>> { cont ->
                lock.withLock {
                    characteristicsWaiters[key] = cont
                }
                peripheral.discoverCharacteristics(charUuids, service)
            }
        } ?: run {
            lock.withLock {
                characteristicsWaiters.remove(key)
            }
            throw BluetoothException(BluetoothException.NETWORK_ERROR, "Timed out discovering characteristics for '$serviceUuid'.")
        }
        return if (characteristicUuid == null) {
            discovered
        } else {
            discovered.filter { BluetoothUuidNormalizer.canonicalUuidOrNull(it.uuid) == characteristicUuid }
        }
    }

    override suspend fun readCharacteristic(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String
    ): ByteArray {
        val peripheral = requireConnectedPeripheral(deviceId)
        val ch = findCbCharacteristic(peripheral, serviceUuid, characteristicUuid)
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Characteristic '$characteristicUuid' not found.")
        val key = "$deviceId|$serviceUuid|$characteristicUuid"
        return withTimeoutOrNull(10_000L) {
            suspendCancellableCoroutine<ByteArray> { cont ->
                lock.withLock {
                    readCharWaiters[key] = cont
                }
                peripheral.readValueForCharacteristic(ch)
            }
        } ?: run {
            lock.withLock {
                readCharWaiters.remove(key)
            }
            throw BluetoothException(BluetoothException.NETWORK_ERROR, "Timed out reading characteristic '$characteristicUuid'.")
        }
    }

    override suspend fun writeCharacteristic(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        value: ByteArray,
        withResponse: Boolean
    ) {
        val peripheral = requireConnectedPeripheral(deviceId)
        val ch = findCbCharacteristic(peripheral, serviceUuid, characteristicUuid)
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Characteristic '$characteristicUuid' not found.")
        val nsData = AppleDataBridge.byteArrayToNSData(value)
        if (!withResponse) {
            peripheral.writeValue(nsData, ch, CBCharacteristicWriteWithoutResponse)
            return
        }
        val key = "$deviceId|$serviceUuid|$characteristicUuid"
        val ok = withTimeoutOrNull(10_000L) {
            suspendCancellableCoroutine<Unit> { cont ->
                lock.withLock {
                    writeCharWaiters[key] = cont
                }
                peripheral.writeValue(nsData, ch, CBCharacteristicWriteWithResponse)
            }
        }
        if (ok == null) {
            lock.withLock {
                writeCharWaiters.remove(key)
            }
            throw BluetoothException(BluetoothException.NETWORK_ERROR, "Timed out writing characteristic '$characteristicUuid'.")
        }
    }

    override suspend fun readDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String
    ): ByteArray {
        val peripheral = requireConnectedPeripheral(deviceId)
        val desc = findCbDescriptor(peripheral, serviceUuid, characteristicUuid, descriptorUuid)
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Descriptor '$descriptorUuid' not found.")
        val key = "$deviceId|$serviceUuid|$characteristicUuid|$descriptorUuid"
        return withTimeoutOrNull(10_000L) {
            suspendCancellableCoroutine<ByteArray> { cont ->
                lock.withLock {
                    readDescWaiters[key] = cont
                }
                peripheral.readValueForDescriptor(desc)
            }
        } ?: run {
            lock.withLock {
                readDescWaiters.remove(key)
            }
            throw BluetoothException(BluetoothException.NETWORK_ERROR, "Timed out reading descriptor '$descriptorUuid'.")
        }
    }

    override suspend fun writeDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String,
        value: ByteArray
    ) {
        val peripheral = requireConnectedPeripheral(deviceId)
        val desc = findCbDescriptor(peripheral, serviceUuid, characteristicUuid, descriptorUuid)
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Descriptor '$descriptorUuid' not found.")
        val key = "$deviceId|$serviceUuid|$characteristicUuid|$descriptorUuid"
        val nsData = AppleDataBridge.byteArrayToNSData(value)
        val ok = withTimeoutOrNull(10_000L) {
            suspendCancellableCoroutine<Unit> { cont ->
                lock.withLock {
                    writeDescWaiters[key] = cont
                }
                peripheral.writeValue(nsData, desc)
            }
        }
        if (ok == null) {
            lock.withLock {
                writeDescWaiters.remove(key)
            }
            throw BluetoothException(BluetoothException.NETWORK_ERROR, "Timed out writing descriptor '$descriptorUuid'.")
        }
    }

    override suspend fun startNotifications(deviceId: String, serviceUuid: String, characteristicUuid: String) {
        setNotify(deviceId, serviceUuid, characteristicUuid, true)
    }

    override suspend fun stopNotifications(deviceId: String, serviceUuid: String, characteristicUuid: String) {
        setNotify(deviceId, serviceUuid, characteristicUuid, false)
    }

    private suspend fun setNotify(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        enabled: Boolean
    ) {
        val peripheral = requireConnectedPeripheral(deviceId)
        val ch = findCbCharacteristic(peripheral, serviceUuid, characteristicUuid)
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Characteristic '$characteristicUuid' not found.")
        val key = "$deviceId|$serviceUuid|$characteristicUuid"
        val ok = withTimeoutOrNull(10_000L) {
            suspendCancellableCoroutine<Unit> { cont ->
                lock.withLock {
                    notifyWaiters[key] = cont
                }
                peripheral.setNotifyValue(enabled, ch)
            }
        }
        if (ok == null) {
            lock.withLock {
                notifyWaiters.remove(key)
            }
            throw BluetoothException(BluetoothException.NETWORK_ERROR, "Timed out updating notification state for '$characteristicUuid'.")
        }
    }

    override fun setCharacteristicNotificationListener(
        listener: ((deviceId: String, serviceUuid: String, characteristicUuid: String, value: ByteArray) -> Unit)?
    ) {
        notificationListener = listener
    }

    override fun setDisconnectionListener(listener: ((deviceId: String) -> Unit)?) {
        disconnectionListener = listener
    }

    override fun dispose() {
        val waitersToCancel = lock.withLock {
            centralManager?.stopScan()
            centralManager = null
            centralDelegate = null
            peripheralDelegate = null
            peripheralsById.clear()
            discoveredInfosById.clear()
            val sw = stateWaiters.toList()
            stateWaiters.clear()
            connectWaiters.clear()
            servicesWaiters.clear()
            characteristicsWaiters.clear()
            readCharWaiters.clear()
            writeCharWaiters.clear()
            readDescWaiters.clear()
            writeDescWaiters.clear()
            notifyWaiters.clear()
            notificationListener = null
            disconnectionListener = null
            sw
        }
        for (waiter in waitersToCancel) {
            waiter.cancel()
        }
    }

    private fun requireConnectedPeripheral(deviceId: String): CBPeripheral {
        val peripheral = lock.withLock { peripheralsById[deviceId] }
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Peripheral '$deviceId' not found.")
        if (peripheral.state() != CBPeripheralStateConnected) {
            throw BluetoothException(BluetoothException.INVALID_STATE_ERROR, "GATT server for '$deviceId' is not connected.")
        }
        return peripheral
    }

    private fun findCbService(peripheral: CBPeripheral, canonicalSvcUuid: String): CBService? {
        val services = peripheral.services().orEmpty()
        for (raw in services) {
            val svc = raw as? CBService ?: continue
            val u = BluetoothUuidNormalizer.canonicalUuidOrNull(svc.UUID().UUIDString())
            if (u == canonicalSvcUuid) return svc
        }
        return null
    }

    private fun findCbCharacteristic(
        peripheral: CBPeripheral,
        canonicalSvcUuid: String,
        canonicalCharUuid: String
    ): CBCharacteristic? {
        val svc = findCbService(peripheral, canonicalSvcUuid) ?: return null
        val chars = svc.characteristics().orEmpty()
        for (raw in chars) {
            val ch = raw as? CBCharacteristic ?: continue
            val u = BluetoothUuidNormalizer.canonicalUuidOrNull(ch.UUID().UUIDString())
            if (u == canonicalCharUuid) return ch
        }
        return null
    }

    private fun findCbDescriptor(
        peripheral: CBPeripheral,
        canonicalSvcUuid: String,
        canonicalCharUuid: String,
        canonicalDescUuid: String
    ): CBDescriptor? {
        val ch = findCbCharacteristic(peripheral, canonicalSvcUuid, canonicalCharUuid) ?: return null
        val descs = ch.descriptors().orEmpty()
        for (raw in descs) {
            val d = raw as? CBDescriptor ?: continue
            val u = BluetoothUuidNormalizer.canonicalUuidOrNull(d.UUID().UUIDString())
            if (u == canonicalDescUuid) return d
        }
        return null
    }

    private fun buildDeviceInfo(peripheral: CBPeripheral, advertisedUuids: List<String> = emptyList(), rssi: Int? = null): BluetoothDeviceInfo {
        val id = peripheral.identifier().UUIDString()
        val svcs = peripheral.services().orEmpty().mapNotNull { raw ->
            (raw as? CBService)?.let(::mapService)
        }
        return BluetoothDeviceInfo(
            id = id,
            name = peripheral.name(),
            address = id,
            rssi = rssi,
            connected = peripheral.state() == CBPeripheralStateConnected,
            paired = false,
            services = svcs,
            advertisedServiceUuids = advertisedUuids
        )
    }

    private fun mapService(svc: CBService): BluetoothGattServiceInfo {
        val svcUuid = BluetoothUuidNormalizer.canonicalUuidOrNull(svc.UUID().UUIDString()) ?: svc.UUID().UUIDString().lowercase()
        val chars = svc.characteristics().orEmpty().mapNotNull { raw ->
            (raw as? CBCharacteristic)?.let { mapCharacteristic(it, svcUuid) }
        }
        return BluetoothGattServiceInfo(
            uuid = svcUuid,
            isPrimary = svc.isPrimary(),
            characteristics = chars
        )
    }

    private fun mapCharacteristic(ch: CBCharacteristic, svcUuid: String): BluetoothGattCharacteristicInfo {
        val charUuid = BluetoothUuidNormalizer.canonicalUuidOrNull(ch.UUID().UUIDString()) ?: ch.UUID().UUIDString().lowercase()
        val propsMask = ch.properties()
        val props = BluetoothCharacteristicProperties(
            broadcast = (propsMask and CBCharacteristicPropertyBroadcast) != 0uL,
            read = (propsMask and CBCharacteristicPropertyRead) != 0uL,
            writeWithoutResponse = (propsMask and CBCharacteristicPropertyWriteWithoutResponse) != 0uL,
            write = (propsMask and CBCharacteristicPropertyWrite) != 0uL,
            notify = (propsMask and CBCharacteristicPropertyNotify) != 0uL,
            indicate = (propsMask and CBCharacteristicPropertyIndicate) != 0uL,
            authenticatedSignedWrites = (propsMask and CBCharacteristicPropertyAuthenticatedSignedWrites) != 0uL,
            writableAuxiliaries = (propsMask and CBCharacteristicPropertyExtendedProperties) != 0uL
        )
        val descs = ch.descriptors().orEmpty().mapNotNull { raw ->
            val d = raw as? CBDescriptor ?: return@mapNotNull null
            val du = BluetoothUuidNormalizer.canonicalUuidOrNull(d.UUID().UUIDString()) ?: d.UUID().UUIDString().lowercase()
            val bytes = descriptorValueToBytes(d.value())
            BluetoothGattDescriptorInfo(uuid = du, value = bytes)
        }
        return BluetoothGattCharacteristicInfo(
            uuid = charUuid,
            serviceUuid = svcUuid,
            properties = props,
            value = ch.value()?.let(AppleDataBridge::nsDataToByteArray),
            descriptors = descs
        )
    }

    private fun descriptorValueToBytes(raw: Any?): ByteArray? = when (raw) {
        is NSData -> AppleDataBridge.nsDataToByteArray(raw)
        is String -> raw.encodeToByteArray()
        else -> null
    }

    private inner class CentralDelegate : NSObject(), CBCentralManagerDelegateProtocol {
        override fun centralManagerDidUpdateState(central: CBCentralManager) {
            val currentState = central.state()
            val waiters = lock.withLock {
                lastState = currentState
                if (currentState != CBManagerStateUnknown && stateWaiters.isNotEmpty()) {
                    stateWaiters.toList().also { stateWaiters.clear() }
                } else {
                    emptyList()
                }
            }
            for (waiter in waiters) {
                waiter.complete(currentState)
            }
        }

        override fun centralManager(
            central: CBCentralManager,
            didDiscoverPeripheral: CBPeripheral,
            advertisementData: Map<Any?, *>,
            RSSI: NSNumber
        ) {
            val id = didDiscoverPeripheral.identifier().UUIDString()
            val advUuids = (advertisementData[CBAdvertisementDataServiceUUIDsKey] as? List<*>)
                ?.mapNotNull { (it as? CBUUID)?.UUIDString()?.let(BluetoothUuidNormalizer::canonicalUuidOrNull) }
                .orEmpty()
            lock.withLock {
                peripheralsById[id] = didDiscoverPeripheral
                didDiscoverPeripheral.delegate = peripheralDelegate
                discoveredInfosById[id] = buildDeviceInfo(
                    didDiscoverPeripheral,
                    advertisedUuids = advUuids,
                    rssi = RSSI.intValue
                )
            }
        }

        override fun centralManager(central: CBCentralManager, didConnectPeripheral: CBPeripheral) {
            val id = didConnectPeripheral.identifier().UUIDString()
            didConnectPeripheral.delegate = peripheralDelegate
            val info = buildDeviceInfo(didConnectPeripheral)
            val cont = lock.withLock {
                peripheralsById[id] = didConnectPeripheral
                discoveredInfosById[id] = info
                connectWaiters.remove(id)
            }
            cont?.resume(info)
        }

        @ObjCSignatureOverride
        override fun centralManager(
            central: CBCentralManager,
            didFailToConnectPeripheral: CBPeripheral,
            error: NSError?
        ) {
            val id = didFailToConnectPeripheral.identifier().UUIDString()
            val cont = lock.withLock { connectWaiters.remove(id) }
            cont?.resumeWithException(
                BluetoothException(
                    BluetoothException.NETWORK_ERROR,
                    error?.localizedDescription ?: "Failed to connect to peripheral '$id'."
                )
            )
        }

        @ObjCSignatureOverride
        override fun centralManager(
            central: CBCentralManager,
            didDisconnectPeripheral: CBPeripheral,
            error: NSError?
        ) {
            val id = didDisconnectPeripheral.identifier().UUIDString()
            lock.withLock {
                discoveredInfosById[id] = buildDeviceInfo(didDisconnectPeripheral)
            }
            disconnectionListener?.invoke(id)
        }
    }

    private inner class PeripheralDelegate : NSObject(), CBPeripheralDelegateProtocol {
        override fun peripheral(peripheral: CBPeripheral, didDiscoverServices: NSError?) {
            val id = peripheral.identifier().UUIDString()
            val cont = lock.withLock { servicesWaiters.remove(id) } ?: return
            if (didDiscoverServices != null) {
                cont.resumeWithException(
                    BluetoothException(BluetoothException.NETWORK_ERROR, didDiscoverServices.localizedDescription)
                )
                return
            }
            val list = peripheral.services().orEmpty().mapNotNull { (it as? CBService)?.let(::mapService) }
            cont.resume(list)
        }

        override fun peripheral(
            peripheral: CBPeripheral,
            didDiscoverCharacteristicsForService: CBService,
            error: NSError?
        ) {
            val id = peripheral.identifier().UUIDString()
            val svcUuid = BluetoothUuidNormalizer.canonicalUuidOrNull(didDiscoverCharacteristicsForService.UUID().UUIDString())
                ?: didDiscoverCharacteristicsForService.UUID().UUIDString().lowercase()
            val key = "$id|$svcUuid"
            val cont = lock.withLock { characteristicsWaiters.remove(key) } ?: return
            if (error != null) {
                cont.resumeWithException(BluetoothException(BluetoothException.NETWORK_ERROR, error.localizedDescription))
                return
            }
            val mapped = mapService(didDiscoverCharacteristicsForService).characteristics
            cont.resume(mapped)
        }

        @ObjCSignatureOverride
        override fun peripheral(
            peripheral: CBPeripheral,
            didUpdateValueForCharacteristic: CBCharacteristic,
            error: NSError?
        ) {
            val id = peripheral.identifier().UUIDString()
            val svcUuid = didUpdateValueForCharacteristic.service()?.UUID()?.UUIDString()
                ?.let(BluetoothUuidNormalizer::canonicalUuidOrNull) ?: return
            val charUuid = BluetoothUuidNormalizer.canonicalUuidOrNull(didUpdateValueForCharacteristic.UUID().UUIDString())
                ?: return
            val key = "$id|$svcUuid|$charUuid"
            val bytes = didUpdateValueForCharacteristic.value()?.let(AppleDataBridge::nsDataToByteArray) ?: ByteArray(0)
            val cont = lock.withLock { readCharWaiters.remove(key) }
            if (cont != null) {
                if (error != null) {
                    cont.resumeWithException(BluetoothException(BluetoothException.NETWORK_ERROR, error.localizedDescription))
                } else {
                    cont.resume(bytes)
                }
            } else if (error == null) {
                notificationListener?.invoke(id, svcUuid, charUuid, bytes)
            }
        }

        @ObjCSignatureOverride
        override fun peripheral(
            peripheral: CBPeripheral,
            didWriteValueForCharacteristic: CBCharacteristic,
            error: NSError?
        ) {
            val id = peripheral.identifier().UUIDString()
            val svcUuid = didWriteValueForCharacteristic.service()?.UUID()?.UUIDString()
                ?.let(BluetoothUuidNormalizer::canonicalUuidOrNull) ?: return
            val charUuid = BluetoothUuidNormalizer.canonicalUuidOrNull(didWriteValueForCharacteristic.UUID().UUIDString())
                ?: return
            val key = "$id|$svcUuid|$charUuid"
            val cont = lock.withLock { writeCharWaiters.remove(key) } ?: return
            if (error != null) {
                cont.resumeWithException(BluetoothException(BluetoothException.NETWORK_ERROR, error.localizedDescription))
            } else {
                cont.resume(Unit)
            }
        }

        @ObjCSignatureOverride
        override fun peripheral(
            peripheral: CBPeripheral,
            didUpdateNotificationStateForCharacteristic: CBCharacteristic,
            error: NSError?
        ) {
            val id = peripheral.identifier().UUIDString()
            val svcUuid = didUpdateNotificationStateForCharacteristic.service()?.UUID()?.UUIDString()
                ?.let(BluetoothUuidNormalizer::canonicalUuidOrNull) ?: return
            val charUuid = BluetoothUuidNormalizer.canonicalUuidOrNull(didUpdateNotificationStateForCharacteristic.UUID().UUIDString())
                ?: return
            val key = "$id|$svcUuid|$charUuid"
            val cont = lock.withLock { notifyWaiters.remove(key) } ?: return
            if (error != null) {
                cont.resumeWithException(BluetoothException(BluetoothException.NETWORK_ERROR, error.localizedDescription))
            } else {
                cont.resume(Unit)
            }
        }

        @ObjCSignatureOverride
        override fun peripheral(
            peripheral: CBPeripheral,
            didUpdateValueForDescriptor: CBDescriptor,
            error: NSError?
        ) {
            val id = peripheral.identifier().UUIDString()
            val ch = didUpdateValueForDescriptor.characteristic() ?: return
            val svcUuid = ch.service()?.UUID()?.UUIDString()?.let(BluetoothUuidNormalizer::canonicalUuidOrNull) ?: return
            val charUuid = BluetoothUuidNormalizer.canonicalUuidOrNull(ch.UUID().UUIDString()) ?: return
            val descUuid = BluetoothUuidNormalizer.canonicalUuidOrNull(didUpdateValueForDescriptor.UUID().UUIDString()) ?: return
            val key = "$id|$svcUuid|$charUuid|$descUuid"
            val cont = lock.withLock { readDescWaiters.remove(key) } ?: return
            if (error != null) {
                cont.resumeWithException(BluetoothException(BluetoothException.NETWORK_ERROR, error.localizedDescription))
            } else {
                cont.resume(descriptorValueToBytes(didUpdateValueForDescriptor.value()) ?: ByteArray(0))
            }
        }

        @ObjCSignatureOverride
        override fun peripheral(
            peripheral: CBPeripheral,
            didWriteValueForDescriptor: CBDescriptor,
            error: NSError?
        ) {
            val id = peripheral.identifier().UUIDString()
            val ch = didWriteValueForDescriptor.characteristic() ?: return
            val svcUuid = ch.service()?.UUID()?.UUIDString()?.let(BluetoothUuidNormalizer::canonicalUuidOrNull) ?: return
            val charUuid = BluetoothUuidNormalizer.canonicalUuidOrNull(ch.UUID().UUIDString()) ?: return
            val descUuid = BluetoothUuidNormalizer.canonicalUuidOrNull(didWriteValueForDescriptor.UUID().UUIDString()) ?: return
            val key = "$id|$svcUuid|$charUuid|$descUuid"
            val cont = lock.withLock { writeDescWaiters.remove(key) } ?: return
            if (error != null) {
                cont.resumeWithException(BluetoothException(BluetoothException.NETWORK_ERROR, error.localizedDescription))
            } else {
                cont.resume(Unit)
            }
        }
    }
}

internal actual fun createPlatformBluetoothProvider(): BluetoothProvider = AppleBluetoothProvider()
