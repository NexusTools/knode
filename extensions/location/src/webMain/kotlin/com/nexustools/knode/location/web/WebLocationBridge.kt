package com.nexustools.knode.location.web

import com.nexustools.knode.location.DeviceMotionData
import com.nexustools.knode.location.DeviceOrientationData
import com.nexustools.knode.location.GeolocationError
import com.nexustools.knode.location.GeolocationPositionData
import com.nexustools.knode.location.GeolocationWatchOptions
import com.nexustools.knode.location.LocationPermissionStatus
import com.nexustools.knode.location.SensorKind
import com.nexustools.knode.location.SensorSample

internal expect object WebLocationBridge {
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

    fun startSensor(kind: SensorKind, frequencyHz: Double): GeolocationError?

    fun stopSensor(kind: SensorKind)

    fun readSensor(kind: SensorKind): SensorSample?

    fun readDeviceOrientation(absolute: Boolean): DeviceOrientationData?

    fun readDeviceMotion(): DeviceMotionData?
}
