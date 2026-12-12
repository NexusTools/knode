package com.nexustools.knode.location

/**
 * W3C Geolocation API error codes (`GeolocationPositionError.code`).
 */
enum class GeolocationErrorCode(val code: Int) {
    PERMISSION_DENIED(1),
    POSITION_UNAVAILABLE(2),
    TIMEOUT(3)
}
