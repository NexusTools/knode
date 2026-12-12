package com.nexustools.knode.location

/**
 * Options controlling `getCurrentPosition` and `watchPosition` requests (`PositionOptions`).
 */
data class GeolocationWatchOptions(
    val enableHighAccuracy: Boolean = false,
    val timeoutMs: Long = Long.MAX_VALUE,
    val maximumAgeMs: Long = 0L
)
