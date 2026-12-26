@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.wifi

import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.system.io.KNodeIoDispatcher
import com.nexustools.knode.wifi.internal.WifiChannelFrequencyHelper
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.StableRef
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.asStableRef
import kotlinx.cinterop.get
import kotlinx.cinterop.interpretCPointer
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.value
import platform.posix.memset
import platform.windows.CloseHandle
import platform.windows.CreateEventW
import platform.windows.ERROR_ACCESS_DENIED
import platform.windows.ERROR_SUCCESS
import platform.windows.FreeLibrary
import platform.windows.GetProcAddress
import platform.windows.HANDLE
import platform.windows.HINSTANCE__
import platform.windows.LoadLibraryA
import platform.windows.SetEvent
import platform.windows.WaitForSingleObject

/**
 * Windows (`mingwX64`) [WifiProvider] backed by `wlanapi.dll` (`WlanOpenHandle`,
 * `WlanEnumInterfaces`, `WlanRegisterNotification`, `WlanScan`,
 * `WlanGetAvailableNetworkList`, `WlanGetNetworkBssList`, `WlanFreeMemory`, `WlanCloseHandle`).
 */
internal class WindowsWifiProvider : WifiProvider {
    override val backendId: String = "windows-wlanapi"

    private class ScanWaitContext(val eventHandle: HANDLE)

    private val lock = KNodePlatformLock()
    private var loaded: Boolean = false
    private var wlanModule: CPointer<HINSTANCE__>? = null
    private var wlanOpenHandleFn: CPointer<CFunction<(UInt, COpaquePointer?, CPointer<UIntVar>, CPointer<COpaquePointerVar>) -> UInt>>? = null
    private var wlanCloseHandleFn: CPointer<CFunction<(HANDLE, COpaquePointer?) -> UInt>>? = null
    private var wlanEnumInterfacesFn: CPointer<CFunction<(HANDLE, COpaquePointer?, CPointer<COpaquePointerVar>) -> UInt>>? = null
    private var wlanScanFn: CPointer<CFunction<(HANDLE, COpaquePointer, COpaquePointer?, COpaquePointer?, COpaquePointer?) -> UInt>>? = null
    private var wlanGetAvailableNetworkListFn: CPointer<CFunction<(HANDLE, COpaquePointer, UInt, COpaquePointer?, CPointer<COpaquePointerVar>) -> UInt>>? = null
    private var wlanGetNetworkBssListFn: CPointer<CFunction<(HANDLE, COpaquePointer, COpaquePointer?, Int, Int, COpaquePointer?, CPointer<COpaquePointerVar>) -> UInt>>? = null
    private var wlanRegisterNotificationFn: CPointer<CFunction<(HANDLE, UInt, Int, COpaquePointer?, COpaquePointer?, COpaquePointer?, CPointer<UIntVar>?) -> UInt>>? = null
    private var wlanFreeMemoryFn: CPointer<CFunction<(COpaquePointer) -> Unit>>? = null

    override val isSupported: Boolean
        get() {
            ensureLoaded()
            val (openFn, closeFn, enumFn, bssFn) = lock.withLock {
                Quad(wlanOpenHandleFn, wlanCloseHandleFn, wlanEnumInterfacesFn, wlanGetNetworkBssListFn)
            }
            if (openFn == null || closeFn == null || enumFn == null || bssFn == null) return false
            return memScoped {
                val negVer = alloc<UIntVar>()
                val handleOut = alloc<COpaquePointerVar>()
                handleOut.value = null
                val rc = openFn(2u, null, negVer.ptr, handleOut.ptr)
                if (rc == ERROR_SUCCESS.toUInt() && handleOut.value != null) {
                    val h = handleOut.value!!
                    closeFn(h, null)
                    true
                } else {
                    false
                }
            }
        }

    private fun ensureLoaded() = lock.withLock {
        if (loaded) return@withLock
        loaded = true
        val mod = LoadLibraryA("wlanapi.dll") ?: return@withLock
        wlanModule = mod
        GetProcAddress(mod, "WlanOpenHandle")?.let { wlanOpenHandleFn = interpretCPointer(it.rawValue) }
        GetProcAddress(mod, "WlanCloseHandle")?.let { wlanCloseHandleFn = interpretCPointer(it.rawValue) }
        GetProcAddress(mod, "WlanEnumInterfaces")?.let { wlanEnumInterfacesFn = interpretCPointer(it.rawValue) }
        GetProcAddress(mod, "WlanScan")?.let { wlanScanFn = interpretCPointer(it.rawValue) }
        GetProcAddress(mod, "WlanGetAvailableNetworkList")?.let { wlanGetAvailableNetworkListFn = interpretCPointer(it.rawValue) }
        GetProcAddress(mod, "WlanGetNetworkBssList")?.let { wlanGetNetworkBssListFn = interpretCPointer(it.rawValue) }
        GetProcAddress(mod, "WlanRegisterNotification")?.let { wlanRegisterNotificationFn = interpretCPointer(it.rawValue) }
        GetProcAddress(mod, "WlanFreeMemory")?.let { wlanFreeMemoryFn = interpretCPointer(it.rawValue) }
    }

    override suspend fun scanAccessPoints(): List<WifiAccessPointInfo> =
        KNodeIoDispatcher.shared.run { scanAccessPointsSync() }

    override fun scanAccessPointsSync(): List<WifiAccessPointInfo> {
        ensureLoaded()
        val openFn = lock.withLock { wlanOpenHandleFn }
            ?: throw WifiUnsupportedException("wlanapi.dll is unavailable on Windows.")
        val closeFn = lock.withLock { wlanCloseHandleFn }
            ?: throw WifiUnsupportedException("WlanCloseHandle unavailable.")
        val enumFn = lock.withLock { wlanEnumInterfacesFn }
            ?: throw WifiUnsupportedException("WlanEnumInterfaces unavailable.")
        val freeFn = lock.withLock { wlanFreeMemoryFn }
            ?: throw WifiUnsupportedException("WlanFreeMemory unavailable.")
        val scanFn = lock.withLock { wlanScanFn }
        val availFn = lock.withLock { wlanGetAvailableNetworkListFn }
        val bssFn = lock.withLock { wlanGetNetworkBssListFn }
            ?: throw WifiUnsupportedException("WlanGetNetworkBssList unavailable.")
        val regNotifyFn = lock.withLock { wlanRegisterNotificationFn }

        return memScoped {
            val negVer = alloc<UIntVar>()
            val handleOut = alloc<COpaquePointerVar>()
            handleOut.value = null
            val openRc = openFn(2u, null, negVer.ptr, handleOut.ptr)
            if (openRc != ERROR_SUCCESS.toUInt() || handleOut.value == null) {
                throw WifiUnsupportedException("WlanOpenHandle failed (Win32 error=$openRc).")
            }
            val hClient = handleOut.value!!
            try {
                val ifListPtrOut = alloc<COpaquePointerVar>()
                ifListPtrOut.value = null
                val enumRc = enumFn(hClient, null, ifListPtrOut.ptr)
                if (enumRc != ERROR_SUCCESS.toUInt() || ifListPtrOut.value == null) {
                    throw WifiException(WifiException.NETWORK_ERROR, "WlanEnumInterfaces failed (Win32 error=$enumRc).")
                }
                val ifListPtr = ifListPtrOut.value!!.reinterpret<ByteVar>()
                try {
                    val ifCount = readUInt32LE(ifListPtr, 0).toInt()
                    val results = ArrayList<WifiAccessPointInfo>()
                    val seenBssid = HashSet<String>()

                    for (i in 0 until ifCount) {
                        val guidPtr = (ifListPtr + (8 + i * SIZE_WLAN_INTERFACE_INFO))!!

                        // Trigger an active scan and wait up to 2.5s for scan completion notification.
                        if (scanFn != null) {
                            val eventHandle = CreateEventW(null, 1, 0, null)
                            var ctxRef: StableRef<ScanWaitContext>? = null
                            var registeredNotif = false
                            try {
                                if (eventHandle != null && regNotifyFn != null) {
                                    ctxRef = StableRef.create(ScanWaitContext(eventHandle))
                                    val rcReg = regNotifyFn(
                                        hClient,
                                        WLAN_NOTIFICATION_SOURCE_ACM,
                                        1,
                                        SCAN_NOTIFY_CALLBACK,
                                        ctxRef.asCPointer(),
                                        null,
                                        null
                                    )
                                    registeredNotif = (rcReg == ERROR_SUCCESS.toUInt())
                                }
                                val scanRc = scanFn(hClient, guidPtr, null, null, null)
                                if (scanRc == ERROR_ACCESS_DENIED.toUInt()) {
                                    throw WifiException(
                                        WifiException.SECURITY_ERROR,
                                        "Windows WLAN scan denied (location permission required)."
                                    )
                                }
                                if (scanRc == ERROR_SUCCESS.toUInt() && registeredNotif && eventHandle != null) {
                                    WaitForSingleObject(eventHandle, 2500u)
                                }
                            } finally {
                                if (registeredNotif && regNotifyFn != null) {
                                    regNotifyFn(hClient, WLAN_NOTIFICATION_SOURCE_NONE, 1, null, null, null, null)
                                }
                                ctxRef?.dispose()
                                if (eventHandle != null) {
                                    CloseHandle(eventHandle)
                                }
                            }
                        }

                        // Map SSID -> WifiSecurityType from WlanGetAvailableNetworkList.
                        val securityBySsid = LinkedHashMap<String, WifiSecurityType>()
                        if (availFn != null) {
                            val availPtrOut = alloc<COpaquePointerVar>()
                            availPtrOut.value = null
                            if (availFn(hClient, guidPtr, 0x00000003u, null, availPtrOut.ptr) == ERROR_SUCCESS.toUInt() &&
                                availPtrOut.value != null
                            ) {
                                val availPtr = availPtrOut.value!!.reinterpret<ByteVar>()
                                try {
                                    val netCount = readUInt32LE(availPtr, 0).toInt()
                                    for (n in 0 until netCount) {
                                        val nBase = 8 + n * SIZE_WLAN_AVAILABLE_NETWORK
                                        val ssid = readDot11Ssid(availPtr, nBase + 512)
                                        val secEnabled = readUInt32LE(availPtr, nBase + 608) != 0u
                                        val authAlgo = readUInt32LE(availPtr, nBase + 612).toInt()
                                        if (!securityBySsid.containsKey(ssid)) {
                                            securityBySsid[ssid] =
                                                WifiChannelFrequencyHelper.parseWindowsAuthAlgorithm(secEnabled, authAlgo)
                                        }
                                    }
                                } finally {
                                    freeFn(availPtr)
                                }
                            }
                        }

                        // Enumerate per-BSSID entries (BSSID, RSSI, center frequency).
                        val bssPtrOut = alloc<COpaquePointerVar>()
                        bssPtrOut.value = null
                        val bssRc = bssFn(hClient, guidPtr, null, DOT11_BSS_TYPE_ANY, 0, null, bssPtrOut.ptr)
                        if (bssRc == ERROR_ACCESS_DENIED.toUInt()) {
                            throw WifiException(
                                WifiException.SECURITY_ERROR,
                                "Windows WLAN BSS list denied (location permission required)."
                            )
                        }
                        if (bssRc == ERROR_SUCCESS.toUInt() && bssPtrOut.value != null) {
                            val bssListPtr = bssPtrOut.value!!.reinterpret<ByteVar>()
                            try {
                                val bssCount = readUInt32LE(bssListPtr, 4).toInt()
                                for (b in 0 until bssCount) {
                                    val eBase = 8 + b * SIZE_WLAN_BSS_ENTRY
                                    val ssid = readDot11Ssid(bssListPtr, eBase)
                                    val bssid = formatMac(bssListPtr, eBase + 40)
                                    if (!seenBssid.add(bssid)) continue
                                    val rssiDbm = readInt32LE(bssListPtr, eBase + 56)
                                    val freqKhz = readUInt32LE(bssListPtr, eBase + 92).toInt()
                                    val freqMhz = if (freqKhz > 100_000) freqKhz / 1000 else freqKhz
                                    val channel = WifiChannelFrequencyHelper.frequencyMhzToChannel(freqMhz)
                                    val capInfo = readUInt16LE(bssListPtr, eBase + 88)
                                    val sec = securityBySsid[ssid] ?: if ((capInfo and 0x0010) != 0) {
                                        WifiSecurityType.WPA2
                                    } else {
                                        WifiSecurityType.OPEN
                                    }
                                    results.add(
                                        WifiAccessPointInfo(
                                            ssid = ssid,
                                            bssid = bssid,
                                            rssiDbm = rssiDbm,
                                            channel = channel,
                                            frequencyMhz = freqMhz,
                                            security = sec
                                        )
                                    )
                                }
                            } finally {
                                freeFn(bssListPtr)
                            }
                        }
                    }
                    results
                } finally {
                    freeFn(ifListPtr)
                }
            } finally {
                closeFn(hClient, null)
            }
        }
    }

    override fun dispose() {
        val mod = lock.withLock {
            wlanOpenHandleFn = null
            wlanCloseHandleFn = null
            wlanEnumInterfacesFn = null
            wlanScanFn = null
            wlanGetAvailableNetworkListFn = null
            wlanGetNetworkBssListFn = null
            wlanRegisterNotificationFn = null
            wlanFreeMemoryFn = null
            loaded = false
            wlanModule.also { wlanModule = null }
        }
        if (mod != null) {
            FreeLibrary(mod)
        }
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

    private companion object {
        const val SIZE_WLAN_INTERFACE_INFO = 532
        const val SIZE_WLAN_AVAILABLE_NETWORK = 628
        const val SIZE_WLAN_BSS_ENTRY = 360
        const val DOT11_BSS_TYPE_ANY = 3
        const val WLAN_NOTIFICATION_SOURCE_NONE = 0x00000000u
        const val WLAN_NOTIFICATION_SOURCE_ACM = 0x00000008u
        const val WLAN_NOTIFICATION_ACM_SCAN_COMPLETE = 7u
        const val WLAN_NOTIFICATION_ACM_SCAN_FAIL = 8u

        val SCAN_NOTIFY_CALLBACK = staticCFunction { dataPtr: COpaquePointer?, context: COpaquePointer? ->
            if (dataPtr == null || context == null) return@staticCFunction
            val notifData = dataPtr.reinterpret<ByteVar>()
            val source = readUInt32LE(notifData, 0)
            val code = readUInt32LE(notifData, 4)
            if (source == WLAN_NOTIFICATION_SOURCE_ACM &&
                (code == WLAN_NOTIFICATION_ACM_SCAN_COMPLETE || code == WLAN_NOTIFICATION_ACM_SCAN_FAIL)
            ) {
                val ctx = context.asStableRef<ScanWaitContext>().get()
                SetEvent(ctx.eventHandle)
            }
        }

        private operator fun CPointer<ByteVar>.plus(offset: Int): CPointer<ByteVar>? =
            interpretCPointer(this.rawValue + offset.toLong())

        private fun readUInt16LE(buf: CPointer<ByteVar>, offset: Int): Int =
            (buf[offset].toInt() and 0xFF) or ((buf[offset + 1].toInt() and 0xFF) shl 8)

        private fun readInt32LE(buf: CPointer<ByteVar>, offset: Int): Int =
            (buf[offset].toInt() and 0xFF) or
                ((buf[offset + 1].toInt() and 0xFF) shl 8) or
                ((buf[offset + 2].toInt() and 0xFF) shl 16) or
                (buf[offset + 3].toInt() shl 24)

        private fun readUInt32LE(buf: CPointer<ByteVar>, offset: Int): UInt =
            readInt32LE(buf, offset).toUInt()

        private fun readDot11Ssid(buf: CPointer<ByteVar>, offset: Int): String {
            val len = readUInt32LE(buf, offset).toInt().coerceIn(0, 32)
            if (len == 0) return ""
            val bytes = ByteArray(len) { i -> buf[offset + 4 + i] }
            return bytes.decodeToString()
        }

        private fun formatMac(buf: CPointer<ByteVar>, offset: Int): String =
            (0 until 6).joinToString(":") { i ->
                (buf[offset + i].toInt() and 0xFF).toString(16).padStart(2, '0').uppercase()
            }
    }
}

internal actual fun createPlatformWifiProvider(): WifiProvider = WindowsWifiProvider()
