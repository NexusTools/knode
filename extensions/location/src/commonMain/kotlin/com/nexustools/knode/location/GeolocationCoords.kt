package com.nexustools.knode.location

/**
 * Geographic coordinates modeled after W3C `GeolocationCoordinates`.
 */
data class GeolocationCoords(
    val latitude: Double,
    val longitude: Double,
    val altitude: Double? = null,
    val accuracy: Double = 10.0,
    val altitudeAccuracy: Double? = null,
    val heading: Double? = null,
    val speed: Double? = null
)
