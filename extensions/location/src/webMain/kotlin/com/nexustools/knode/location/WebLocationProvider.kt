package com.nexustools.knode.location

import com.nexustools.knode.location.web.WebLocationBridge

import com.nexustools.knode.location.DeviceMotionData
import com.nexustools.knode.location.DeviceOrientationData
import com.nexustools.knode.location.GeolocationError
import com.nexustools.knode.location.GeolocationPositionData
import com.nexustools.knode.location.GeolocationWatchOptions
import com.nexustools.knode.location.LocationPermissionStatus
import com.nexustools.knode.location.LocationProvider
import com.nexustools.knode.location.SensorKind
import com.nexustools.knode.location.SensorSample

/**
 * Web (`jsMain` & `wasmJsMain`) [LocationProvider] delegating to browser DOM APIs via [WebLocationBridge].
 */
internal class WebLocationProvider : LocationProvider {
    override val backendId: String = "web-browser-location"

    override fun queryPermissionStatus(): LocationPermissionStatus =
        WebLocationBridge.queryPermissionStatus()

    override fun requestPermission(onComplete: (LocationPermissionStatus) -> Unit) =
        WebLocationBridge.requestPermission(onComplete)

    override fun queryCurrentPosition(
        options: GeolocationWatchOptions,
        onSuccess: (GeolocationPositionData) -> Unit,
        onError: (GeolocationError) -> Unit
    ) = WebLocationBridge.queryCurrentPosition(options, onSuccess, onError)

    override fun startWatch(
        watchId: Int,
        options: GeolocationWatchOptions,
        onSuccess: (GeolocationPositionData) -> Unit,
        onError: (GeolocationError) -> Unit
    ) = WebLocationBridge.startWatch(watchId, options, onSuccess, onError)

    override fun stopWatch(watchId: Int) = WebLocationBridge.stopWatch(watchId)

    override fun isSensorSupported(kind: SensorKind): Boolean =
        WebLocationBridge.isSensorSupported(kind)

    override fun startSensor(kind: SensorKind, frequencyHz: Double): GeolocationError? =
        WebLocationBridge.startSensor(kind, frequencyHz)

    override fun stopSensor(kind: SensorKind) = WebLocationBridge.stopSensor(kind)

    override fun readSensor(kind: SensorKind): SensorSample? =
        WebLocationBridge.readSensor(kind)

    override fun readDeviceOrientation(absolute: Boolean): DeviceOrientationData? =
        WebLocationBridge.readDeviceOrientation(absolute)

    override fun readDeviceMotion(): DeviceMotionData? =
        WebLocationBridge.readDeviceMotion()
}

internal actual fun createPlatformLocationProvider(): LocationProvider = WebLocationProvider()
