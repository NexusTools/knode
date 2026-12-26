package com.nexustools.knode.wifi.internal

import com.nexustools.knode.wifi.WifiSecurityType

/**
 * Pure-Kotlin IEEE 802.11 frequency MHz <-> channel number conversions and security capability parsers.
 */
internal object WifiChannelFrequencyHelper {
    fun frequencyMhzToChannel(frequencyMhz: Int): Int = when {
        frequencyMhz == 2484 -> 14
        frequencyMhz in 2412..2472 -> ((frequencyMhz - 2412) / 5) + 1
        frequencyMhz in 5160..5885 -> (frequencyMhz - 5000) / 5
        frequencyMhz in 5955..7115 -> (frequencyMhz - 5950) / 5
        else -> 0
    }

    fun channelToFrequencyMhz(channel: Int, is5GhzOr6GhzHint: Boolean = false): Int = when {
        channel == 14 -> 2484
        channel in 1..13 && !is5GhzOr6GhzHint -> 2407 + channel * 5
        channel in 32..177 -> 5000 + channel * 5
        channel in 1..233 && is5GhzOr6GhzHint -> 5950 + channel * 5
        else -> 0
    }

    fun parseAndroidCapabilities(capabilities: String?): WifiSecurityType {
        val upper = capabilities.orEmpty().uppercase()
        if (upper.isBlank()) return WifiSecurityType.OPEN
        val hasEap = "EAP" in upper || "802.1X" in upper
        return when {
            "WPA3" in upper || "SAE" in upper -> if (hasEap) WifiSecurityType.WPA3_ENTERPRISE else WifiSecurityType.WPA3
            "RSN" in upper || "WPA2" in upper -> if (hasEap) WifiSecurityType.WPA2_ENTERPRISE else WifiSecurityType.WPA2
            "WPA" in upper -> WifiSecurityType.WPA
            "WEP" in upper -> WifiSecurityType.WEP
            "ESS" in upper || "IBSS" in upper -> WifiSecurityType.OPEN
            else -> WifiSecurityType.OPEN
        }
    }

    fun parseWindowsAuthAlgorithm(securityEnabled: Boolean, authAlgo: Int): WifiSecurityType {
        if (!securityEnabled) return WifiSecurityType.OPEN
        return when (authAlgo) {
            1 -> WifiSecurityType.OPEN // DOT11_AUTH_ALGO_80211_OPEN
            2 -> WifiSecurityType.WEP  // DOT11_AUTH_ALGO_80211_SHARED_KEY
            3 -> WifiSecurityType.WPA2_ENTERPRISE // DOT11_AUTH_ALGO_WPA (enterprise)
            4 -> WifiSecurityType.WPA  // DOT11_AUTH_ALGO_WPA_PSK
            5 -> WifiSecurityType.OPEN // DOT11_AUTH_ALGO_WPA_NONE
            6 -> WifiSecurityType.WPA2_ENTERPRISE // DOT11_AUTH_ALGO_RSNA
            7 -> WifiSecurityType.WPA2 // DOT11_AUTH_ALGO_RSNA_PSK
            8 -> WifiSecurityType.WPA3_ENTERPRISE // DOT11_AUTH_ALGO_WPA3
            9 -> WifiSecurityType.WPA3 // DOT11_AUTH_ALGO_WPA3_SAE
            10 -> WifiSecurityType.OPEN // DOT11_AUTH_ALGO_OWE
            else -> WifiSecurityType.UNKNOWN
        }
    }

    fun parseNetworkManagerSecurity(flags: UInt, wpaFlags: UInt, rsnFlags: UInt): WifiSecurityType {
        val sec8021x = 0x00000200u // NM_802_11_AP_SEC_KEY_MGMT_802_1X
        val secSae = 0x00000400u   // NM_802_11_AP_SEC_KEY_MGMT_SAE
        val secSuiteB = 0x00000800u
        val secPsk = 0x00000100u   // NM_802_11_AP_SEC_KEY_MGMT_PSK
        val privacy = 0x00000001u  // NM_802_11_AP_FLAGS_PRIVACY

        return when {
            (rsnFlags and secSae) != 0u -> WifiSecurityType.WPA3
            (rsnFlags and secSuiteB) != 0u -> WifiSecurityType.WPA3_ENTERPRISE
            rsnFlags != 0u -> if ((rsnFlags and sec8021x) != 0u) WifiSecurityType.WPA2_ENTERPRISE else WifiSecurityType.WPA2
            wpaFlags != 0u -> if ((wpaFlags and secPsk) != 0u || (wpaFlags and sec8021x) == 0u) WifiSecurityType.WPA else WifiSecurityType.WPA2_ENTERPRISE
            (flags and privacy) != 0u -> WifiSecurityType.WEP
            else -> WifiSecurityType.OPEN
        }
    }
}
