package com.nexustools.knode.location

/**
 * Error returned when querying or watching geographic position.
 */
data class GeolocationError(
    val code: GeolocationErrorCode,
    val message: String
)
