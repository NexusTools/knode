@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.bluetooth

import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.interpretCPointer
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.windows.CloseHandle
import platform.windows.FreeLibrary
import platform.windows.GetProcAddress
import platform.windows.HANDLE
import platform.windows.HINSTANCE__
import platform.windows.LoadLibraryA

/**
 * Windows (`mingwX64`) [BluetoothProvider] probing local radios via `bthprops.cpl`
 * (`BluetoothFindFirstRadio` / `BluetoothFindRadioClose`) without CLI shell-outs; full WinRT
 * GATT enumeration and transfers fail fast with [BluetoothException.NOT_SUPPORTED_ERROR].
 */
internal class WindowsBluetoothProvider : BluetoothProvider {
    override val backendId: String = "windows-winrt-bth"
    override val isSupported: Boolean = false

    private val lock = KNodePlatformLock()
    private var bthInitialized: Boolean = false
    private var bthModule: CPointer<HINSTANCE__>? = null
    private var findFirstRadioFn: CPointer<CFunction<(CPointer<UIntVar>, CPointer<COpaquePointerVar>) -> HANDLE?>>? = null
    private var findRadioCloseFn: CPointer<CFunction<(HANDLE) -> Int>>? = null

    private var notificationListener: ((String, String, String, ByteArray) -> Unit)? = null
    private var disconnectionListener: ((String) -> Unit)? = null

    private fun ensureBthPropsLoaded() = lock.withLock {
        if (bthInitialized) return@withLock
        bthInitialized = true
        val mod = LoadLibraryA("bthprops.cpl") ?: LoadLibraryA("BluetoothAPIs.dll")
        bthModule = mod
        if (mod != null) {
            GetProcAddress(mod, "BluetoothFindFirstRadio")?.let {
                findFirstRadioFn = interpretCPointer<CFunction<(CPointer<UIntVar>, CPointer<COpaquePointerVar>) -> HANDLE?>>(it.rawValue)
            }
            GetProcAddress(mod, "BluetoothFindRadioClose")?.let {
                findRadioCloseFn = interpretCPointer<CFunction<(HANDLE) -> Int>>(it.rawValue)
            }
        }
    }

    override suspend fun getAvailability(): Boolean {
        ensureBthPropsLoaded()
        val (firstFn, closeFn) = lock.withLock { findFirstRadioFn to findRadioCloseFn }
        if (firstFn == null) return false
        return memScoped {
            val params = alloc<UIntVar>()
            params.value = 4u
            val radioOut = alloc<COpaquePointerVar>()
            radioOut.value = null
            val hFind = firstFn(params.ptr, radioOut.ptr)
            if (hFind != null) {
                closeFn?.invoke(hFind)
                radioOut.value?.let { CloseHandle(interpretCPointer(it.rawValue)) }
                true
            } else {
                false
            }
        }
    }

    override suspend fun getDevices(): List<BluetoothDeviceInfo> = emptyList()

    override suspend fun scanDevices(options: BluetoothRequestOptions): List<BluetoothDeviceInfo> {
        throw BluetoothException(
            BluetoothException.NOT_SUPPORTED_ERROR,
            "Bluetooth LE scanning on Windows requires WinRT BluetoothLEAdvertisementWatcher bindings."
        )
    }

    override suspend fun connect(deviceId: String): BluetoothDeviceInfo {
        throw BluetoothException(
            BluetoothException.NOT_SUPPORTED_ERROR,
            "Active GATT session requires WinRT BluetoothLEDevice apartment ownership for '$deviceId'."
        )
    }

    override suspend fun disconnect(deviceId: String) {
        val listener = lock.withLock { disconnectionListener }
        listener?.invoke(deviceId)
    }

    override suspend fun getPrimaryServices(deviceId: String, serviceUuid: String?): List<BluetoothGattServiceInfo> {
        val dev = getDevices().firstOrNull { it.id == deviceId }
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Bluetooth device '$deviceId' not found.")
        return if (serviceUuid == null) dev.services else dev.services.filter {
            BluetoothUuidNormalizer.canonicalUuidOrNull(it.uuid) == serviceUuid
        }
    }

    override suspend fun getCharacteristics(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String?
    ): List<BluetoothGattCharacteristicInfo> {
        val svc = getPrimaryServices(deviceId, serviceUuid).firstOrNull()
            ?: throw BluetoothException(BluetoothException.NOT_FOUND_ERROR, "Service '$serviceUuid' not found on '$deviceId'.")
        return if (characteristicUuid == null) svc.characteristics else svc.characteristics.filter {
            BluetoothUuidNormalizer.canonicalUuidOrNull(it.uuid) == characteristicUuid
        }
    }

    override suspend fun readCharacteristic(deviceId: String, serviceUuid: String, characteristicUuid: String): ByteArray {
        throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "Direct GATT read requires an active WinRT GATT handle.")
    }

    override suspend fun writeCharacteristic(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        value: ByteArray,
        withResponse: Boolean
    ) {
        throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "Direct GATT write requires an active WinRT GATT handle.")
    }

    override suspend fun readDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String
    ): ByteArray {
        throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "Direct GATT descriptor read requires an active WinRT GATT handle.")
    }

    override suspend fun writeDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String,
        value: ByteArray
    ) {
        throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "Direct GATT descriptor write requires an active WinRT GATT handle.")
    }

    override suspend fun startNotifications(deviceId: String, serviceUuid: String, characteristicUuid: String) {
        throw BluetoothException(BluetoothException.NOT_SUPPORTED_ERROR, "Direct GATT notifications require an active WinRT GATT handle.")
    }

    override suspend fun stopNotifications(deviceId: String, serviceUuid: String, characteristicUuid: String) {}

    override fun setCharacteristicNotificationListener(
        listener: ((deviceId: String, serviceUuid: String, characteristicUuid: String, value: ByteArray) -> Unit)?
    ) {
        lock.withLock {
            notificationListener = listener
        }
    }

    override fun setDisconnectionListener(listener: ((deviceId: String) -> Unit)?) {
        lock.withLock {
            disconnectionListener = listener
        }
    }

    override fun dispose() {
        val mod = lock.withLock {
            notificationListener = null
            disconnectionListener = null
            findFirstRadioFn = null
            findRadioCloseFn = null
            bthInitialized = false
            bthModule.also { bthModule = null }
        }
        if (mod != null) {
            FreeLibrary(mod)
        }
    }
}

internal actual fun createPlatformBluetoothProvider(): BluetoothProvider = WindowsBluetoothProvider()
