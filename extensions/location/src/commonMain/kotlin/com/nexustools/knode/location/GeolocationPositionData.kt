package com.nexustools.knode.location

/**
 * Geographic position fix modeled after W3C `GeolocationPosition`.
 */
data class GeolocationPositionData(
    val coords: GeolocationCoords,
    val timestampEpochMs: Long
)
