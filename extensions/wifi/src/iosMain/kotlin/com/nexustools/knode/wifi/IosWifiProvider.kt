package com.nexustools.knode.wifi

/**
 * Honest iOS (`iosArm64` & `iosSimulatorArm64`) [WifiProvider] reporting `isSupported = false`
 * because iOS does not expose public general-purpose Wi-Fi access point scanning APIs.
 */
internal class IosWifiProvider : WifiProvider {
    override val backendId: String = "ios-unsupported-wifi"
    override val isSupported: Boolean = false

    override suspend fun scanAccessPoints(): List<WifiAccessPointInfo> =
        throw WifiUnsupportedException("General Wi-Fi access point scanning is not supported on iOS.")

    override fun scanAccessPointsSync(): List<WifiAccessPointInfo> =
        throw WifiUnsupportedException("General Wi-Fi access point scanning is not supported on iOS.")
}

internal actual fun createPlatformWifiProvider(): WifiProvider = IosWifiProvider()
