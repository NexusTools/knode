package com.nexustools.knode.wifi

/**
 * Platform backend contract for Wi-Fi access point scanning.
 */
interface WifiProvider {
    val backendId: String
    val isSupported: Boolean

    suspend fun scanAccessPoints(): List<WifiAccessPointInfo>

    fun scanAccessPointsSync(): List<WifiAccessPointInfo>

    fun dispose() {}
}

internal expect fun createPlatformWifiProvider(): WifiProvider
