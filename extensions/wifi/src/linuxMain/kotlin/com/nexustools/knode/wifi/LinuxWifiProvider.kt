package com.nexustools.knode.wifi

import com.nexustools.knode.system.io.KNodeIoDispatcher

/**
 * Linux (`linuxX64` & `linuxArm64`) [WifiProvider] backed by `libdbus-1.so.3`
 * (`org.freedesktop.NetworkManager` / `fi.w1.wpa_supplicant1`).
 */
internal class LinuxWifiProvider : WifiProvider {
    override val backendId: String = "linux-dbus-wifi"
    private val client = LinuxWifiDBusClient()

    override val isSupported: Boolean
        get() = client.isAvailable()

    override suspend fun scanAccessPoints(): List<WifiAccessPointInfo> =
        KNodeIoDispatcher.shared.run { scanAccessPointsSync() }

    override fun scanAccessPointsSync(): List<WifiAccessPointInfo> {
        if (!client.isAvailable()) {
            throw WifiUnsupportedException("libdbus-1.so.3 is unavailable on Linux.")
        }
        return client.scanAllAccessPoints()
    }

    override fun dispose() {
        client.dispose()
    }
}

internal actual fun createPlatformWifiProvider(): WifiProvider = LinuxWifiProvider()
