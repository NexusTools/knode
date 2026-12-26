package com.nexustools.knode.wifi

/**
 * Snapshot of a discovered IEEE 802.11 Wi-Fi access point from an active scan.
 */
data class WifiAccessPointInfo(
    val ssid: String,
    val bssid: String,
    val rssiDbm: Int,
    val channel: Int,
    val frequencyMhz: Int,
    val security: WifiSecurityType = WifiSecurityType.UNKNOWN
)
