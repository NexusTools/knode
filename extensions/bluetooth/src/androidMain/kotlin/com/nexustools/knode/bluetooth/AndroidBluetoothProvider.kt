package com.nexustools.knode.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager as AndroidBtManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.nexustools.knode.mobile.android.KNodeAndroidRuntime
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Android [BluetoothProvider] backed by `android.bluetooth.BluetoothManager`, `BluetoothAdapter`,
 * `BluetoothLeScanner`, and `BluetoothGatt`.
 */
@SuppressLint("MissingPermission")
internal class AndroidBluetoothProvider(
    private val contextProvider: () -> Context? = {
        KNodeAndroidRuntime.applicationContextOrNull()
    }
) : BluetoothProvider {
    override val backendId: String = "android-bluetooth-gatt"

    private val lock = Any()
    private val discoveredDevices = ConcurrentHashMap<String, BluetoothDevice>()
    private val gattByDeviceId = ConcurrentHashMap<String, BluetoothGatt>()

    private val connectWaiters = ConcurrentHashMap<String, CancellableContinuation<BluetoothDeviceInfo>>()
    private val servicesWaiters = ConcurrentHashMap<String, CancellableContinuation<List<BluetoothGattServiceInfo>>>()
    private val readCharWaiters = ConcurrentHashMap<String, CancellableContinuation<ByteArray>>()
    private val writeCharWaiters = ConcurrentHashMap<String, CancellableContinuation<Unit>>()
    private val readDescWaiters = ConcurrentHashMap<String, CancellableContinuation<ByteArray>>()
    private val writeDescWaiters = ConcurrentHashMap<String, CancellableContinuation<Unit>>()

    private var notificationListener: ((String, String, String, ByteArray) -> Unit)? = null
    private var disconnectionListener: ((String) -> Unit)? = null

    private fun resolveManager(): AndroidBtManager? {
        val ctx = contextProvider() ?: return null
        return ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? AndroidBtManager
    }

    private fun resolveAdapter(): BluetoothAdapter? = resolveManager()?.adapter

    override val isSupported: Boolean
        get() {
            val ctx = contextProvider() ?: return false
            val pm = ctx.packageManager ?: return false
            val hasBle = pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) ||
                pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH)
            return hasBle && resolveAdapter() != null
        }

    override suspend fun getAvailability(): Boolean = try {
        resolveAdapter()?.isEnabled == true
    } catch (_: SecurityException) {
        false
    }

    override suspend fun getDevices(): List<BluetoothDeviceInfo> {
        val adapter = resolveAdapter() ?: return emptyList()
        val out = LinkedHashMap<String, BluetoothDeviceInfo>()
        val bondedDevices = try {
            adapter.bondedDevices.orEmpty()
        } catch (_: SecurityException) {
            emptySet()
        }
        for (dev in bondedDevices) {
            discoveredDevices[dev.address] = dev
            out[dev.address] = toDeviceInfo(dev, paired = true)
        }
        for ((addr, dev) in discoveredDevices) {
            if (addr !in out) {
                out[addr] = toDeviceInfo(dev, paired = false)
            }
        }
        return out.values.toList()
    }

    override suspend fun scanDevices(options: BluetoothRequestOptions): List<BluetoothDeviceInfo> {
        val adapter = resolveAdapter()
            ?: throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "Bluetooth adapter unavailable.")
        val scanner = adapter.bluetoothLeScanner
        if (scanner != null && getAvailability()) {
            val callback = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    val dev = result.device ?: return
                    discoveredDevices[dev.address] = dev
                }
            }
            var scanStarted = false
            var primaryError: Throwable? = null
            try {
                scanner.startScan(callback)
                scanStarted = true
                delay(800L)
            } catch (sec: SecurityException) {
                val err = BluetoothException(BluetoothException.SECURITY_ERROR, sec.message ?: "Bluetooth scan permission denied.", sec)
                primaryError = err
                throw err
            } catch (ise: IllegalStateException) {
                val err = BluetoothException(BluetoothException.INVALID_STATE_ERROR, ise.message ?: "Bluetooth scanner unavailable.", ise)
                primaryError = err
                throw err
            } catch (t: Throwable) {
                primaryError = t
                throw t
            } finally {
                if (scanStarted) {
                    try {
                        scanner.stopScan(callback)
                    } catch (sec: SecurityException) {
                        val stopErr = BluetoothException(
                            BluetoothException.SECURITY_ERROR,
                            sec.message ?: "Bluetooth scan stop permission denied.",
                            sec
                        )
                        val existing = primaryError
                        if (existing != null) {
                            existing.addSuppressed(stopErr)
                        } else {
                            throw stopErr
                        }
                    } catch (ise: IllegalStateException) {
                        val stopErr = BluetoothException(
                            BluetoothException.INVALID_STATE_ERROR,
                            ise.message ?: "Bluetooth scanner unavailable while stopping scan.",
                            ise
                        )
                        val existing = primaryError
                        if (existing != null) {
                            existing.addSuppressed(stopErr)
                        } else {
                            throw stopErr
                        }
                    }
                }
            }
        }
        return getDevices()
    }

    override suspend fun connect(deviceId: String): BluetoothDeviceInfo {
        val ctx = contextProvider()
            ?: throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "Android Context unavailable.")
        val dev = discoveredDevices[deviceId] ?: try {
            resolveAdapter()?.bondedDevices?.firstOrNull { it.address == deviceId }
        } catch (_: SecurityException) {
            null
        } ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Bluetooth device '$deviceId' not found.")

        synchronized(lock) { gattByDeviceId[deviceId] }?.let { existing ->
            val mgr = resolveManager()
            if (mgr != null && mgr.getConnectionState(dev, BluetoothProfile.GATT) == BluetoothProfile.STATE_CONNECTED) {
                return toDeviceInfo(dev, paired = true, gatt = existing)
            }
        }

        val info = withTimeoutOrNull(10_000L) {
            suspendCancellableCoroutine<BluetoothDeviceInfo> { cont ->
                connectWaiters[deviceId] = cont
                try {
                    val gatt = if (Build.VERSION.SDK_INT >= 23) {
                        dev.connectGatt(ctx, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
                    } else {
                        dev.connectGatt(ctx, false, gattCallback)
                    }
                    if (gatt == null) {
                        connectWaiters.remove(deviceId)
                        cont.resumeWithException(BluetoothException(BluetoothException.NETWORK_ERROR, "connectGatt returned null."))
                    } else {
                        synchronized(lock) {
                            gattByDeviceId[deviceId] = gatt
                        }
                    }
                } catch (sec: SecurityException) {
                    connectWaiters.remove(deviceId)
                    cont.resumeWithException(BluetoothException(BluetoothException.SECURITY_ERROR, sec.message ?: "Permission denied.", sec))
                }
            }
        }
        return info ?: run {
            connectWaiters.remove(deviceId)
            throw BluetoothException(BluetoothException.NETWORK_ERROR, "Timed out connecting to '$deviceId'.")
        }
    }

    override suspend fun disconnect(deviceId: String) {
        val gatt = synchronized(lock) { gattByDeviceId.remove(deviceId) } ?: return
        try {
            gatt.disconnect()
            gatt.close()
        } catch (sec: SecurityException) {
            throw BluetoothException(BluetoothException.SECURITY_ERROR, sec.message ?: "Permission denied disconnecting '$deviceId'.", sec)
        } finally {
            val listener = synchronized(lock) { disconnectionListener }
            listener?.invoke(deviceId)
        }
    }

    override suspend fun getPrimaryServices(deviceId: String, serviceUuid: String?): List<BluetoothGattServiceInfo> {
        val gatt = requireConnectedGatt(deviceId)
        val services = if (gatt.services.isNotEmpty()) {
            gatt.services.map(::mapService)
        } else {
            withTimeoutOrNull(10_000L) {
                suspendCancellableCoroutine<List<BluetoothGattServiceInfo>> { cont ->
                    servicesWaiters[deviceId] = cont
                    if (!gatt.discoverServices()) {
                        servicesWaiters.remove(deviceId)
                        cont.resumeWithException(BluetoothException(BluetoothException.NETWORK_ERROR, "discoverServices() failed."))
                    }
                }
            } ?: run {
                servicesWaiters.remove(deviceId)
                throw BluetoothException(BluetoothException.NETWORK_ERROR, "Timed out discovering services.")
            }
        }
        return if (serviceUuid == null) services else services.filter {
            BluetoothUuidNormalizer.canonicalUuidOrNull(it.uuid) == serviceUuid
        }
    }

    override suspend fun getCharacteristics(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String?
    ): List<BluetoothGattCharacteristicInfo> {
        val svc = getPrimaryServices(deviceId, serviceUuid).firstOrNull()
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Service '$serviceUuid' not found.")
        return if (characteristicUuid == null) svc.characteristics else svc.characteristics.filter {
            BluetoothUuidNormalizer.canonicalUuidOrNull(it.uuid) == characteristicUuid
        }
    }

    override suspend fun readCharacteristic(deviceId: String, serviceUuid: String, characteristicUuid: String): ByteArray {
        val gatt = requireConnectedGatt(deviceId)
        val ch = findCharacteristic(gatt, serviceUuid, characteristicUuid)
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Characteristic '$characteristicUuid' not found.")
        val key = "$deviceId|$serviceUuid|$characteristicUuid"
        return withTimeoutOrNull(10_000L) {
            suspendCancellableCoroutine<ByteArray> { cont ->
                readCharWaiters[key] = cont
                if (!gatt.readCharacteristic(ch)) {
                    readCharWaiters.remove(key)
                    cont.resumeWithException(BluetoothException(BluetoothException.NETWORK_ERROR, "readCharacteristic() failed."))
                }
            }
        } ?: run {
            readCharWaiters.remove(key)
            throw BluetoothException(BluetoothException.NETWORK_ERROR, "Timed out reading characteristic '$characteristicUuid'.")
        }
    }

    @Suppress("DEPRECATION")
    override suspend fun writeCharacteristic(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        value: ByteArray,
        withResponse: Boolean
    ) {
        val gatt = requireConnectedGatt(deviceId)
        val ch = findCharacteristic(gatt, serviceUuid, characteristicUuid)
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Characteristic '$characteristicUuid' not found.")
        val writeType = if (withResponse) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        val key = "$deviceId|$serviceUuid|$characteristicUuid"
        if (Build.VERSION.SDK_INT >= 33) {
            if (!withResponse) {
                val status = gatt.writeCharacteristic(ch, value, writeType)
                if (status != android.bluetooth.BluetoothStatusCodes.SUCCESS) {
                    throw BluetoothException(BluetoothException.NETWORK_ERROR, "writeCharacteristic failed with status=$status")
                }
                return
            }
            withTimeoutOrNull(10_000L) {
                suspendCancellableCoroutine<Unit> { cont ->
                    writeCharWaiters[key] = cont
                    val status = gatt.writeCharacteristic(ch, value, writeType)
                    if (status != android.bluetooth.BluetoothStatusCodes.SUCCESS) {
                        writeCharWaiters.remove(key)
                        cont.resumeWithException(
                            BluetoothException(BluetoothException.NETWORK_ERROR, "writeCharacteristic failed with status=$status")
                        )
                    }
                }
            } ?: run {
                writeCharWaiters.remove(key)
                throw BluetoothException(BluetoothException.NETWORK_ERROR, "Timed out waiting for write response.")
            }
            return
        }
        ch.writeType = writeType
        ch.value = value
        withTimeoutOrNull(10_000L) {
            suspendCancellableCoroutine<Unit> { cont ->
                writeCharWaiters[key] = cont
                if (!gatt.writeCharacteristic(ch)) {
                    writeCharWaiters.remove(key)
                    cont.resumeWithException(BluetoothException(BluetoothException.NETWORK_ERROR, "writeCharacteristic() failed."))
                }
            }
        } ?: run {
            writeCharWaiters.remove(key)
            throw BluetoothException(BluetoothException.NETWORK_ERROR, "Timed out writing characteristic.")
        }
    }

    @Suppress("DEPRECATION")
    override suspend fun readDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String
    ): ByteArray {
        val gatt = requireConnectedGatt(deviceId)
        val desc = findDescriptor(gatt, serviceUuid, characteristicUuid, descriptorUuid)
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Descriptor '$descriptorUuid' not found.")
        val key = "$deviceId|$serviceUuid|$characteristicUuid|$descriptorUuid"
        return withTimeoutOrNull(10_000L) {
            suspendCancellableCoroutine<ByteArray> { cont ->
                readDescWaiters[key] = cont
                if (!gatt.readDescriptor(desc)) {
                    readDescWaiters.remove(key)
                    cont.resumeWithException(BluetoothException(BluetoothException.NETWORK_ERROR, "readDescriptor() failed."))
                }
            }
        } ?: run {
            readDescWaiters.remove(key)
            throw BluetoothException(BluetoothException.NETWORK_ERROR, "Timed out reading descriptor.")
        }
    }

    @Suppress("DEPRECATION")
    override suspend fun writeDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String,
        value: ByteArray
    ) {
        val gatt = requireConnectedGatt(deviceId)
        val desc = findDescriptor(gatt, serviceUuid, characteristicUuid, descriptorUuid)
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Descriptor '$descriptorUuid' not found.")
        val key = "$deviceId|$serviceUuid|$characteristicUuid|$descriptorUuid"
        withTimeoutOrNull(10_000L) {
            suspendCancellableCoroutine<Unit> { cont ->
                writeDescWaiters[key] = cont
                if (Build.VERSION.SDK_INT >= 33) {
                    val status = gatt.writeDescriptor(desc, value)
                    if (status != android.bluetooth.BluetoothStatusCodes.SUCCESS) {
                        writeDescWaiters.remove(key)
                        cont.resumeWithException(
                            BluetoothException(BluetoothException.NETWORK_ERROR, "writeDescriptor failed with status=$status")
                        )
                    }
                } else {
                    desc.value = value
                    if (!gatt.writeDescriptor(desc)) {
                        writeDescWaiters.remove(key)
                        cont.resumeWithException(
                            BluetoothException(BluetoothException.NETWORK_ERROR, "writeDescriptor() failed.")
                        )
                    }
                }
            }
        } ?: run {
            writeDescWaiters.remove(key)
            throw BluetoothException(BluetoothException.NETWORK_ERROR, "Timed out writing descriptor.")
        }
    }

    @Suppress("DEPRECATION")
    override suspend fun startNotifications(deviceId: String, serviceUuid: String, characteristicUuid: String) {
        val gatt = requireConnectedGatt(deviceId)
        val ch = findCharacteristic(gatt, serviceUuid, characteristicUuid)
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Characteristic '$characteristicUuid' not found.")
        if (!gatt.setCharacteristicNotification(ch, true)) {
            throw BluetoothException(BluetoothException.NETWORK_ERROR, "setCharacteristicNotification(true) failed.")
        }
        val cccd = ch.getDescriptor(UUID.fromString(CCCD_UUID))
        if (cccd != null) {
            val props = ch.properties
            val enableVal = if ((props and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0) {
                BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            } else {
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            }
            writeDescriptor(deviceId, serviceUuid, characteristicUuid, CCCD_UUID, enableVal)
        }
    }

    @Suppress("DEPRECATION")
    override suspend fun stopNotifications(deviceId: String, serviceUuid: String, characteristicUuid: String) {
        val gatt = requireConnectedGatt(deviceId)
        val ch = findCharacteristic(gatt, serviceUuid, characteristicUuid) ?: return
        gatt.setCharacteristicNotification(ch, false)
        val cccd = ch.getDescriptor(UUID.fromString(CCCD_UUID))
        if (cccd != null) {
            writeDescriptor(deviceId, serviceUuid, characteristicUuid, CCCD_UUID, BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE)
        }
    }

    override fun setCharacteristicNotificationListener(
        listener: ((deviceId: String, serviceUuid: String, characteristicUuid: String, value: ByteArray) -> Unit)?
    ) {
        synchronized(lock) {
            notificationListener = listener
        }
    }

    override fun setDisconnectionListener(listener: ((deviceId: String) -> Unit)?) {
        synchronized(lock) {
            disconnectionListener = listener
        }
    }

    override fun dispose() {
        val gatts = synchronized(lock) {
            notificationListener = null
            disconnectionListener = null
            discoveredDevices.clear()
            gattByDeviceId.values.toList().also { gattByDeviceId.clear() }
        }
        var securityFailure: SecurityException? = null
        for (gatt in gatts) {
            try {
                gatt.disconnect()
                gatt.close()
            } catch (sec: SecurityException) {
                if (securityFailure == null) {
                    securityFailure = sec
                } else {
                    securityFailure.addSuppressed(sec)
                }
            }
        }
        if (securityFailure != null) {
            throw BluetoothException(
                BluetoothException.SECURITY_ERROR,
                securityFailure.message ?: "SecurityException while closing Android Bluetooth GATT.",
                securityFailure
            )
        }
    }

    private fun requireConnectedGatt(deviceId: String): BluetoothGatt =
        synchronized(lock) { gattByDeviceId[deviceId] }
            ?: throw BluetoothException(BluetoothException.INVALID_STATE_ERROR, "GATT server for '$deviceId' is not connected.")

    private fun findCharacteristic(gatt: BluetoothGatt, svcUuid: String, charUuid: String): BluetoothGattCharacteristic? {
        val svc = gatt.services.firstOrNull {
            BluetoothUuidNormalizer.canonicalUuidOrNull(it.uuid.toString()) == svcUuid
        } ?: return null
        return svc.characteristics.firstOrNull {
            BluetoothUuidNormalizer.canonicalUuidOrNull(it.uuid.toString()) == charUuid
        }
    }

    private fun findDescriptor(
        gatt: BluetoothGatt,
        svcUuid: String,
        charUuid: String,
        descUuid: String
    ): BluetoothGattDescriptor? {
        val ch = findCharacteristic(gatt, svcUuid, charUuid) ?: return null
        return ch.descriptors.firstOrNull {
            BluetoothUuidNormalizer.canonicalUuidOrNull(it.uuid.toString()) == descUuid
        }
    }

    private fun toDeviceInfo(dev: BluetoothDevice, paired: Boolean, gatt: BluetoothGatt? = null): BluetoothDeviceInfo {
        val name = try { dev.name } catch (_: SecurityException) { null }
        val svcs = gatt?.services?.map(::mapService).orEmpty()
        return BluetoothDeviceInfo(
            id = dev.address,
            name = name,
            address = dev.address,
            connected = gatt != null,
            paired = paired,
            services = svcs
        )
    }

    @Suppress("DEPRECATION")
    private fun mapService(svc: BluetoothGattService): BluetoothGattServiceInfo {
        val svcUuid = svc.uuid.toString().lowercase()
        val chars = svc.characteristics.map { ch ->
            val p = ch.properties
            BluetoothGattCharacteristicInfo(
                uuid = ch.uuid.toString().lowercase(),
                serviceUuid = svcUuid,
                properties = BluetoothCharacteristicProperties(
                    broadcast = (p and BluetoothGattCharacteristic.PROPERTY_BROADCAST) != 0,
                    read = (p and BluetoothGattCharacteristic.PROPERTY_READ) != 0,
                    writeWithoutResponse = (p and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0,
                    write = (p and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0,
                    notify = (p and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0,
                    indicate = (p and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0,
                    authenticatedSignedWrites = (p and BluetoothGattCharacteristic.PROPERTY_SIGNED_WRITE) != 0,
                    writableAuxiliaries = (p and BluetoothGattCharacteristic.PROPERTY_EXTENDED_PROPS) != 0
                ),
                value = ch.value,
                descriptors = ch.descriptors.map { d ->
                    BluetoothGattDescriptorInfo(uuid = d.uuid.toString().lowercase(), value = d.value)
                }
            )
        }
        return BluetoothGattServiceInfo(
            uuid = svcUuid,
            isPrimary = svc.type == BluetoothGattService.SERVICE_TYPE_PRIMARY,
            characteristics = chars
        )
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            val id = gatt.device.address
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                val cont = connectWaiters.remove(id)
                cont?.resume(toDeviceInfo(gatt.device, paired = true, gatt = gatt))
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                synchronized(lock) { gattByDeviceId.remove(id) }
                val cont = connectWaiters.remove(id)
                cont?.resumeWithException(BluetoothException(BluetoothException.NETWORK_ERROR, "Disconnected (status=$status)."))
                synchronized(lock) { disconnectionListener }?.invoke(id)
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            val id = gatt.device.address
            val cont = servicesWaiters.remove(id) ?: return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                cont.resume(gatt.services.map(::mapService))
            } else {
                cont.resumeWithException(BluetoothException(BluetoothException.NETWORK_ERROR, "Service discovery failed (status=$status)."))
            }
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            onCharacteristicRead(gatt, characteristic, characteristic.value ?: ByteArray(0), status)
        }

        override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            val id = gatt.device.address
            val svcUuid = characteristic.service?.uuid?.toString()?.lowercase().orEmpty()
            val charUuid = characteristic.uuid.toString().lowercase()
            val cont = readCharWaiters.remove("$id|$svcUuid|$charUuid") ?: return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                cont.resume(value)
            } else {
                cont.resumeWithException(BluetoothException(BluetoothException.NETWORK_ERROR, "Characteristic read failed (status=$status)."))
            }
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            val id = gatt.device.address
            val svcUuid = characteristic.service?.uuid?.toString()?.lowercase().orEmpty()
            val charUuid = characteristic.uuid.toString().lowercase()
            val cont = writeCharWaiters.remove("$id|$svcUuid|$charUuid") ?: return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                cont.resume(Unit)
            } else {
                cont.resumeWithException(BluetoothException(BluetoothException.NETWORK_ERROR, "Characteristic write failed (status=$status)."))
            }
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            onCharacteristicChanged(gatt, characteristic, characteristic.value ?: ByteArray(0))
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            val id = gatt.device.address
            val svcUuid = characteristic.service?.uuid?.toString()?.lowercase().orEmpty()
            val charUuid = characteristic.uuid.toString().lowercase()
            synchronized(lock) { notificationListener }?.invoke(id, svcUuid, charUuid, value)
        }

        @Deprecated("Deprecated in API 33")
        override fun onDescriptorRead(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            onDescriptorRead(gatt, descriptor, status, descriptor.value ?: ByteArray(0))
        }

        override fun onDescriptorRead(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int, value: ByteArray) {
            val id = gatt.device.address
            val ch = descriptor.characteristic ?: return
            val svcUuid = ch.service?.uuid?.toString()?.lowercase().orEmpty()
            val charUuid = ch.uuid.toString().lowercase()
            val descUuid = descriptor.uuid.toString().lowercase()
            val cont = readDescWaiters.remove("$id|$svcUuid|$charUuid|$descUuid") ?: return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                cont.resume(value)
            } else {
                cont.resumeWithException(BluetoothException(BluetoothException.NETWORK_ERROR, "Descriptor read failed (status=$status)."))
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            val id = gatt.device.address
            val ch = descriptor.characteristic ?: return
            val svcUuid = ch.service?.uuid?.toString()?.lowercase().orEmpty()
            val charUuid = ch.uuid.toString().lowercase()
            val descUuid = descriptor.uuid.toString().lowercase()
            val cont = writeDescWaiters.remove("$id|$svcUuid|$charUuid|$descUuid") ?: return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                cont.resume(Unit)
            } else {
                cont.resumeWithException(BluetoothException(BluetoothException.NETWORK_ERROR, "Descriptor write failed (status=$status)."))
            }
        }
    }

    private companion object {
        const val CCCD_UUID: String = "00002902-0000-1000-8000-00805f9b34fb"
    }
}

internal actual fun createPlatformBluetoothProvider(): BluetoothProvider = AndroidBluetoothProvider()
