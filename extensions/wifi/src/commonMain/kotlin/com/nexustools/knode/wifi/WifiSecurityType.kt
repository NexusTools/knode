package com.nexustools.knode.wifi

/**
 * IEEE 802.11 security classification for discovered Wi-Fi access points.
 */
enum class WifiSecurityType {
    OPEN,
    WEP,
    WPA,
    WPA2,
    WPA3,
    WPA2_ENTERPRISE,
    WPA3_ENTERPRISE,
    UNKNOWN
}
