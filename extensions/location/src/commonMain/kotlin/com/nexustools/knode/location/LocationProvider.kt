package com.nexustools.knode.location

/**
 * Platform backend contract for geographic location, device orientation/motion, and
 * W3C Generic Sensor hardware probing.
 */
interface LocationProvider {
    val backendId: String

    fun queryPermissionStatus(): LocationPermissionStatus

    fun requestPermission(onComplete: (LocationPermissionStatus) -> Unit)

    fun queryCurrentPosition(
        options: GeolocationWatchOptions,
        onSuccess: (GeolocationPositionData) -> Unit,
        onError: (GeolocationError) -> Unit
    )

    fun startWatch(
        watchId: Int,
        options: GeolocationWatchOptions,
        onSuccess: (GeolocationPositionData) -> Unit,
        onError: (GeolocationError) -> Unit
    )

    fun stopWatch(watchId: Int)

    fun isSensorSupported(kind: SensorKind): Boolean

    fun isSensorPermitted(kind: SensorKind): Boolean = true

    fun startSensor(kind: SensorKind, frequencyHz: Double = 60.0): GeolocationError? {
        if (!isSensorPermitted(kind)) {
            return GeolocationError(
                code = GeolocationErrorCode.PERMISSION_DENIED,
                message = "Permission denied for sensor $kind on $backendId."
            )
        }
        if (!isSensorSupported(kind)) {
            return GeolocationError(
                code = GeolocationErrorCode.POSITION_UNAVAILABLE,
                message = "Sensor $kind is not available on $backendId."
            )
        }
        return null
    }

    fun stopSensor(kind: SensorKind) {}

    fun readSensor(kind: SensorKind): SensorSample?

    fun readDeviceOrientation(absolute: Boolean = false): DeviceOrientationData?

    fun readDeviceMotion(): DeviceMotionData?
}

internal expect fun createPlatformLocationProvider(): LocationProvider
