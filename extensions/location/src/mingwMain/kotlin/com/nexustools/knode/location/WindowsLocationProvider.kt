package com.nexustools.knode.location

import com.nexustools.knode.location.mingw.WindowsLocationComBindings

import com.nexustools.knode.location.DeviceMotionData
import com.nexustools.knode.location.DeviceOrientationData
import com.nexustools.knode.location.GeolocationError
import com.nexustools.knode.location.GeolocationErrorCode
import com.nexustools.knode.location.GeolocationPositionData
import com.nexustools.knode.location.GeolocationWatchOptions
import com.nexustools.knode.location.LocationPermissionStatus
import com.nexustools.knode.location.LocationProvider
import com.nexustools.knode.location.SensorKind
import com.nexustools.knode.location.SensorSample
import com.nexustools.knode.location.internal.LinuxIioSysfsParser
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlin.time.TimeSource

/**
 * Windows (`mingwX64`) [LocationProvider] backed by Win32 COM `ILocation` + `ISensorManager`.
 */
internal class WindowsLocationProvider : LocationProvider {
    private val clockMark = TimeSource.Monotonic.markNow()
    private val lock = KNodePlatformLock()
    private var lastMotionReadMs: Double? = null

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
        onError(
            GeolocationError(
                GeolocationErrorCode.POSITION_UNAVAILABLE,
                "Continuous COM ILocationEvents watch is not supported on $backendId."
            )
        )
    }

    override fun stopWatch(watchId: Int) {}

    override fun isSensorSupported(kind: SensorKind): Boolean = when (kind) {
        SensorKind.GRAVITY,
        SensorKind.LINEAR_ACCELERATION,
        SensorKind.RELATIVE_ORIENTATION -> WindowsLocationComBindings.isSensorAvailable(SensorKind.ACCELEROMETER)
        SensorKind.ABSOLUTE_ORIENTATION ->
            WindowsLocationComBindings.isSensorAvailable(SensorKind.ACCELEROMETER) &&
                WindowsLocationComBindings.isSensorAvailable(SensorKind.MAGNETOMETER)
        else -> WindowsLocationComBindings.isSensorAvailable(kind)
    }

    override fun isSensorPermitted(kind: SensorKind): Boolean = when (kind) {
        SensorKind.GRAVITY,
        SensorKind.LINEAR_ACCELERATION,
        SensorKind.RELATIVE_ORIENTATION -> WindowsLocationComBindings.isSensorPermitted(SensorKind.ACCELEROMETER)
        SensorKind.ABSOLUTE_ORIENTATION ->
            WindowsLocationComBindings.isSensorPermitted(SensorKind.ACCELEROMETER) &&
                WindowsLocationComBindings.isSensorPermitted(SensorKind.MAGNETOMETER)
        else -> WindowsLocationComBindings.isSensorPermitted(kind)
    }

    override fun readSensor(kind: SensorKind): SensorSample? {
        val tsMs = monotonicMs()
        if (kind == SensorKind.ACCELEROMETER ||
            kind == SensorKind.GYROSCOPE ||
            kind == SensorKind.MAGNETOMETER ||
            kind == SensorKind.AMBIENT_LIGHT
        ) {
            return WindowsLocationComBindings.readSensor(kind, tsMs)
        }
        return readEnrichedSensors(tsMs)[kind]
    }

    override fun readDeviceOrientation(absolute: Boolean): DeviceOrientationData? =
        LinuxIioSysfsParser.deriveDeviceOrientation(readEnrichedSensors(monotonicMs()), absolute)

    override fun readDeviceMotion(): DeviceMotionData? {
        val nowMs = monotonicMs()
        val sensors = readEnrichedSensors(nowMs)
        val intervalMs = lock.withLock {
            val prev = lastMotionReadMs
            lastMotionReadMs = nowMs
            if (prev != null && nowMs > prev) nowMs - prev else 0.0
        }
        return LinuxIioSysfsParser.deriveDeviceMotion(sensors, intervalMs = intervalMs)
    }

    private fun readEnrichedSensors(tsMs: Double): MutableMap<SensorKind, SensorSample> {
        val sensors = LinkedHashMap<SensorKind, SensorSample>()
        sensors.putAll(WindowsLocationComBindings.readCoreSensors(tsMs))
        LinuxIioSysfsParser.enrichDerivedSensors(sensors, tsMs)
        return sensors
    }

    private fun monotonicMs(): Double = clockMark.elapsedNow().inWholeMicroseconds / 1000.0
}

internal actual fun createPlatformLocationProvider(): LocationProvider = WindowsLocationProvider()
