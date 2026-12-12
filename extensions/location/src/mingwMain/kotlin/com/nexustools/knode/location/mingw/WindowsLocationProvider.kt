package com.nexustools.knode.location.mingw

import com.nexustools.knode.location.DeviceMotionData
import com.nexustools.knode.location.DeviceOrientationData
import com.nexustools.knode.location.GeolocationError
import com.nexustools.knode.location.GeolocationPositionData
import com.nexustools.knode.location.GeolocationWatchOptions
import com.nexustools.knode.location.LocationPermissionStatus
import com.nexustools.knode.location.LocationProvider
import com.nexustools.knode.location.SensorKind
import com.nexustools.knode.location.SensorSample
import kotlin.time.TimeSource

/**
 * Windows (`mingwX64`) [LocationProvider] backed by Win32 COM `ILocation` + `ISensorManager`.
 */
internal class WindowsLocationProvider : LocationProvider {
    private val clockMark = TimeSource.Monotonic.markNow()

    override val backendId: String = "windows-com-location"

    override fun queryPermissionStatus(): LocationPermissionStatus =
        WindowsLocationComBindings.queryLocationPermission()

    override fun requestPermission(onComplete: (LocationPermissionStatus) -> Unit) {
        onComplete(WindowsLocationComBindings.queryLocationPermission())
    }

    override fun queryCurrentPosition(
        options: GeolocationWatchOptions,
        onSuccess: (GeolocationPositionData) -> Unit,
        onError: (GeolocationError) -> Unit
    ) {
        WindowsLocationComBindings.queryCurrentPosition(onSuccess, onError)
    }

    override fun startWatch(
        watchId: Int,
        options: GeolocationWatchOptions,
        onSuccess: (GeolocationPositionData) -> Unit,
        onError: (GeolocationError) -> Unit
    ) {
        // Initial report is dispatched synchronously via LocationManager.getCurrentPosition.
    }

    override fun stopWatch(watchId: Int) {}

    override fun isSensorSupported(kind: SensorKind): Boolean =
        WindowsLocationComBindings.isSensorAvailable(kind)

    override fun isSensorPermitted(kind: SensorKind): Boolean =
        WindowsLocationComBindings.isSensorPermitted(kind)

    override fun readSensor(kind: SensorKind): SensorSample? =
        WindowsLocationComBindings.readSensor(kind, clockMark.elapsedNow().inWholeMicroseconds / 1000.0)

    override fun readDeviceOrientation(absolute: Boolean): DeviceOrientationData? = null

    override fun readDeviceMotion(): DeviceMotionData? = null
}
