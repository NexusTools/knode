package com.nexustools.knode.location.internal

import com.nexustools.knode.location.GeolocationCoords
import com.nexustools.knode.location.GeolocationError
import com.nexustools.knode.location.GeolocationErrorCode
import com.nexustools.knode.location.GeolocationPositionData

/**
 * Pure parser for GeoClue2 D-Bus (`gdbus introspect` / `gdbus call`) text outputs and errors.
 */
internal object GeoClue2OutputParser {
    private val OBJECT_PATH_REGEX = Regex("""(/org/freedesktop/GeoClue2/[^\s"',)]+)""")
    private val PROP_DOUBLE_REGEX = Regex("""'([A-Za-z]+)'\s*:\s*<(?:double\s+)?([-+]?\d+(?:\.\d+)?(?:[eE][-+]?\d+)?)>""")
    private val FLAT_DOUBLE_REGEX = Regex("""\b(Latitude|Longitude|Accuracy|Altitude|Speed|Heading)\s*=\s*([-+]?\d+(?:\.\d+)?(?:[eE][-+]?\d+)?)""")

    fun extractObjectPath(output: String): String? =
        OBJECT_PATH_REGEX.find(output)?.groupValues?.getOrNull(1)

    fun parseLocationProperties(
        output: String,
        timestampEpochMs: Long
    ): GeolocationPositionData? {
        val props = LinkedHashMap<String, Double>()
        for (m in PROP_DOUBLE_REGEX.findAll(output)) {
            val k = m.groupValues[1]
            val v = m.groupValues[2].toDoubleOrNull() ?: continue
            props[k] = v
        }
        if (props.isEmpty()) {
            for (m in FLAT_DOUBLE_REGEX.findAll(output)) {
                val k = m.groupValues[1]
                val v = m.groupValues[2].toDoubleOrNull() ?: continue
                props[k] = v
            }
        }
        val lat = props["Latitude"] ?: return null
        val lon = props["Longitude"] ?: return null
        val accuracy = props["Accuracy"]?.takeIf { it > 0.0 } ?: 100.0
        val altitude = props["Altitude"]?.takeIf { it > -1.0e10 }
        val speed = props["Speed"]?.takeIf { it >= 0.0 }
        val heading = props["Heading"]?.takeIf { it >= 0.0 }
        return GeolocationPositionData(
            coords = GeolocationCoords(
                latitude = lat,
                longitude = lon,
                altitude = altitude,
                accuracy = accuracy,
                altitudeAccuracy = null,
                heading = heading,
                speed = speed
            ),
            timestampEpochMs = timestampEpochMs
        )
    }

    fun classifyDBusError(output: String): GeolocationError {
        val lower = output.lowercase()
        return when {
            "accessdenied" in lower || "permission" in lower || "not authorized" in lower || "disabled" in lower ->
                GeolocationError(
                    code = GeolocationErrorCode.PERMISSION_DENIED,
                    message = output.trim().ifEmpty { "GeoClue2 location permission denied." }
                )
            "timeout" in lower || "timed out" in lower ->
                GeolocationError(
                    code = GeolocationErrorCode.TIMEOUT,
                    message = output.trim().ifEmpty { "GeoClue2 location request timed out." }
                )
            else ->
                GeolocationError(
                    code = GeolocationErrorCode.POSITION_UNAVAILABLE,
                    message = output.trim().ifEmpty { "GeoClue2 location service is unavailable." }
                )
        }
    }
}
