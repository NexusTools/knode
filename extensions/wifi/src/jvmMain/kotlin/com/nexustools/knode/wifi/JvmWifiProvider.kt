package com.nexustools.knode.wifi

import com.nexustools.knode.system.io.KNodeIoDispatcher

/**
 * JVM desktop (`jvmMain`) [WifiProvider] delegating via JDK 22+ `java.lang.foreign` FFM to:
 * - Windows `wlanapi.dll` (`WlanOpenHandle`/`WlanScan`/`WlanGetNetworkBssList`)
 * - Linux `libdbus-1.so.3` (`org.freedesktop.NetworkManager`)
 * - macOS `CoreWLAN.framework` (`CWWiFiClient`)
 */
internal class JvmWifiProvider : WifiProvider {
    override val backendId: String = "jvm-ffm-wifi"

    private val osName: String = System.getProperty("os.name").orEmpty().lowercase()
    private val windowsBridge by lazy { if ("win" in osName) JvmWindowsWlanFfmBridge() else null }
    private val linuxBridge by lazy { if ("linux" in osName) JvmLinuxWifiDBusFfmBridge() else null }
    private val macosBridge by lazy { if ("mac" in osName || "darwin" in osName) JvmMacosCoreWlanFfmBridge() else null }

    override val isSupported: Boolean
        get() = when {
            "win" in osName -> windowsBridge?.isAvailable == true
            "linux" in osName -> linuxBridge?.isAvailable == true
            "mac" in osName || "darwin" in osName -> macosBridge?.isAvailable == true
            else -> false
        }

    override suspend fun scanAccessPoints(): List<WifiAccessPointInfo> =
        KNodeIoDispatcher.shared.run { scanAccessPointsSync() }

    override fun scanAccessPointsSync(): List<WifiAccessPointInfo> = when {
        "win" in osName -> {
            val b = windowsBridge
            if (b == null || !b.isAvailable) {
                throw WifiUnsupportedException("Windows wlanapi.dll FFM Wi-Fi scanning is unavailable.")
            }
            b.scanAccessPoints()
        }
        "linux" in osName -> {
            val b = linuxBridge
            if (b == null || !b.isAvailable) {
                throw WifiUnsupportedException("Linux libdbus-1.so.3 FFM Wi-Fi scanning is unavailable.")
            }
            b.scanAccessPoints()
        }
        "mac" in osName || "darwin" in osName -> {
            val b = macosBridge
            if (b == null || !b.isAvailable) {
                throw WifiUnsupportedException("macOS CoreWLAN FFM Wi-Fi scanning is unavailable.")
            }
            b.scanAccessPoints()
        }
        else -> throw WifiUnsupportedException("Wi-Fi scanning is unsupported on JVM OS '$osName'.")
    }
}

internal actual fun createPlatformWifiProvider(): WifiProvider = JvmWifiProvider()
