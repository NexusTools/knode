package com.nexustools.knode.mobile.ios

/**
 * Immutable snapshot of iOS `NWPathMonitor` connectivity and active interface flags.
 */
data class KNodeIosNetworkStatus(
    val isSatisfied: Boolean,
    val usesWifi: Boolean,
    val usesCellular: Boolean,
    val usesWiredEthernet: Boolean,
    val usesLoopback: Boolean
)
