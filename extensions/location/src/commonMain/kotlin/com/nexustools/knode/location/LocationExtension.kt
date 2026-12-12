package com.nexustools.knode.location

/**
 * Top-level facade for `:extensions:location`, delegating to [LocationManager.shared].
 */
object LocationExtension {
    val manager: LocationManager
        get() = LocationManager.shared

    fun permissionStatus(): LocationPermissionStatus = manager.permissionStatus()

    fun requestPermission(onComplete: (LocationPermissionStatus) -> Unit) =
        manager.requestPermission(onComplete)

    fun getCurrentPosition(
        options: GeolocationWatchOptions = GeolocationWatchOptions(),
        onSuccess: (GeolocationPositionData) -> Unit,
        onError: (GeolocationError) -> Unit
    ) = manager.getCurrentPosition(options, onSuccess, onError)

    fun watchPosition(
        options: GeolocationWatchOptions = GeolocationWatchOptions(),
        onSuccess: (GeolocationPositionData) -> Unit,
        onError: (GeolocationError) -> Unit
    ): Int = manager.watchPosition(options, onSuccess, onError)

    fun clearWatch(watchId: Int): Boolean = manager.clearWatch(watchId)

    fun isSensorAvailable(kind: SensorKind): Boolean = manager.isSensorAvailable(kind)

    fun startSensor(kind: SensorKind, frequencyHz: Double = 60.0): GeolocationError? =
        manager.startSensor(kind, frequencyHz)

    fun stopSensor(kind: SensorKind) = manager.stopSensor(kind)

    fun readSensorSample(kind: SensorKind): SensorSample? = manager.readSensorSample(kind)

    fun readDeviceOrientation(absolute: Boolean = false): DeviceOrientationData? =
        manager.readDeviceOrientation(absolute)

    fun readDeviceMotion(): DeviceMotionData? = manager.readDeviceMotion()
}
