package com.nexustools.knode.wifi

/**
 * Honest Web / Node.js (`jsMain` & `wasmJsMain`) [WifiProvider] reporting `isSupported = false`
 * because browsers and standard Web APIs do not expose raw 802.11 Wi-Fi scanning.
 */
internal class WebWifiProvider : WifiProvider {
    override val backendId: String = "web-unsupported-wifi"
    override val isSupported: Boolean = false

    override suspend fun scanAccessPoints(): List<WifiAccessPointInfo> =
        throw WifiUnsupportedException("Wi-Fi access point scanning is not supported in Web/NodeJS environments.")

    override fun scanAccessPointsSync(): List<WifiAccessPointInfo> =
        throw WifiUnsupportedException("Wi-Fi access point scanning is not supported in Web/NodeJS environments.")
}

internal actual fun createPlatformWifiProvider(): WifiProvider = WebWifiProvider()
