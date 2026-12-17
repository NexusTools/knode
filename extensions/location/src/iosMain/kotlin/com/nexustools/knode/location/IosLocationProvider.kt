@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.location

import com.nexustools.knode.location.DeviceMotionData
import com.nexustools.knode.location.DeviceOrientationData
import com.nexustools.knode.location.GeolocationError
import com.nexustools.knode.location.SensorKind
import com.nexustools.knode.location.SensorSample
import com.nexustools.knode.location.apple.AppleCoreLocationProvider
import kotlinx.cinterop.useContents
import platform.CoreLocation.CLLocationManager
import platform.CoreMotion.CMAttitudeReferenceFrameXArbitraryZVertical
import platform.CoreMotion.CMAttitudeReferenceFrameXMagneticNorthZVertical
import platform.CoreMotion.CMMotionManager
import kotlin.math.PI
import kotlin.time.TimeSource

/**
 * iOS (`iosArm64` / `iosSimulatorArm64`) [com.nexustools.knode.location.LocationProvider]
 * backed by `CoreLocation` and `CoreMotion.CMMotionManager`.
 */
internal class IosLocationProvider : AppleCoreLocationProvider(backendId = "ios-corelocation-coremotion") {
    private val motionManager = CMMotionManager()
    private val clockMark = TimeSource.Monotonic.markNow()

    override fun requestPlatformAuthorization(manager: CLLocationManager) {
        manager.requestWhenInUseAuthorization()
    }

    override fun isSensorSupported(kind: SensorKind): Boolean = when (kind) {
        SensorKind.ACCELEROMETER -> motionManager.accelerometerAvailable
        SensorKind.GYROSCOPE -> motionManager.gyroAvailable
        SensorKind.MAGNETOMETER -> motionManager.magnetometerAvailable
        SensorKind.LINEAR_ACCELERATION,
        SensorKind.GRAVITY,
        SensorKind.ABSOLUTE_ORIENTATION,
        SensorKind.RELATIVE_ORIENTATION -> motionManager.deviceMotionAvailable
        SensorKind.AMBIENT_LIGHT -> false
    }

    override fun startSensor(kind: SensorKind, frequencyHz: Double): GeolocationError? {
        super.startSensor(kind, frequencyHz)?.let { return it }
        val intervalSec = (1.0 / frequencyHz.coerceIn(1.0, 200.0))
        when (kind) {
            SensorKind.ACCELEROMETER -> {
                motionManager.accelerometerUpdateInterval = intervalSec
                if (!motionManager.accelerometerActive) motionManager.startAccelerometerUpdates()
            }
            SensorKind.GYROSCOPE -> {
                motionManager.gyroUpdateInterval = intervalSec
                if (!motionManager.gyroActive) motionManager.startGyroUpdates()
            }
            SensorKind.MAGNETOMETER -> {
                motionManager.magnetometerUpdateInterval = intervalSec
                if (!motionManager.magnetometerActive) motionManager.startMagnetometerUpdates()
            }
            SensorKind.LINEAR_ACCELERATION,
            SensorKind.GRAVITY,
            SensorKind.RELATIVE_ORIENTATION -> {
                motionManager.deviceMotionUpdateInterval = intervalSec
                if (!motionManager.deviceMotionActive) {
                    motionManager.startDeviceMotionUpdatesUsingReferenceFrame(
                        CMAttitudeReferenceFrameXArbitraryZVertical
                    )
                }
            }
            SensorKind.ABSOLUTE_ORIENTATION -> {
                motionManager.deviceMotionUpdateInterval = intervalSec
                if (!motionManager.deviceMotionActive) {
                    motionManager.startDeviceMotionUpdatesUsingReferenceFrame(
                        CMAttitudeReferenceFrameXMagneticNorthZVertical
                    )
                }
            }
            SensorKind.AMBIENT_LIGHT -> {}
        }
        return null
    }

    override fun stopSensor(kind: SensorKind) {
        when (kind) {
            SensorKind.ACCELEROMETER -> if (motionManager.accelerometerActive) motionManager.stopAccelerometerUpdates()
            SensorKind.GYROSCOPE -> if (motionManager.gyroActive) motionManager.stopGyroUpdates()
            SensorKind.MAGNETOMETER -> if (motionManager.magnetometerActive) motionManager.stopMagnetometerUpdates()
            SensorKind.LINEAR_ACCELERATION,
            SensorKind.GRAVITY,
            SensorKind.ABSOLUTE_ORIENTATION,
            SensorKind.RELATIVE_ORIENTATION -> if (motionManager.deviceMotionActive) motionManager.stopDeviceMotionUpdates()
            SensorKind.AMBIENT_LIGHT -> {}
        }
    }

    override fun readSensor(kind: SensorKind): SensorSample? {
        if (!isSensorSupported(kind)) return null
        val ts = nowMs()
        return when (kind) {
            SensorKind.ACCELEROMETER -> {
                val data = motionManager.accelerometerData ?: return null
                var x = 0.0
                var y = 0.0
                var z = 0.0
                data.acceleration.useContents {
                    x = this.x * GRAVITY_EARTH
                    y = this.y * GRAVITY_EARTH
                    z = this.z * GRAVITY_EARTH
                }
                SensorSample(kind, ts, doubleArrayOf(x, y, z))
            }
            SensorKind.GYROSCOPE -> {
                val data = motionManager.gyroData ?: return null
                var x = 0.0
                var y = 0.0
                var z = 0.0
                data.rotationRate.useContents {
                    x = this.x
                    y = this.y
                    z = this.z
                }
                SensorSample(kind, ts, doubleArrayOf(x, y, z))
            }
            SensorKind.MAGNETOMETER -> {
                val data = motionManager.magnetometerData ?: return null
                var x = 0.0
                var y = 0.0
                var z = 0.0
                data.magneticField.useContents {
                    x = this.x
                    y = this.y
                    z = this.z
                }
                SensorSample(kind, ts, doubleArrayOf(x, y, z))
            }
            SensorKind.LINEAR_ACCELERATION -> {
                val dm = motionManager.deviceMotion ?: return null
                var x = 0.0
                var y = 0.0
                var z = 0.0
                dm.userAcceleration.useContents {
                    x = this.x * GRAVITY_EARTH
                    y = this.y * GRAVITY_EARTH
                    z = this.z * GRAVITY_EARTH
                }
                SensorSample(kind, ts, doubleArrayOf(x, y, z))
            }
            SensorKind.GRAVITY -> {
                val dm = motionManager.deviceMotion ?: return null
                var x = 0.0
                var y = 0.0
                var z = 0.0
                dm.gravity.useContents {
                    x = this.x * GRAVITY_EARTH
                    y = this.y * GRAVITY_EARTH
                    z = this.z * GRAVITY_EARTH
                }
                SensorSample(kind, ts, doubleArrayOf(x, y, z))
            }
            SensorKind.ABSOLUTE_ORIENTATION,
            SensorKind.RELATIVE_ORIENTATION -> {
                val dm = motionManager.deviceMotion ?: return null
                var x = 0.0
                var y = 0.0
                var z = 0.0
                var w = 1.0
                dm.attitude.quaternion.useContents {
                    x = this.x
                    y = this.y
                    z = this.z
                    w = this.w
                }
                SensorSample(kind, ts, doubleArrayOf(x, y, z, w))
            }
            SensorKind.AMBIENT_LIGHT -> null
        }
    }

    override fun readDeviceOrientation(absolute: Boolean): DeviceOrientationData? {
        if (!motionManager.deviceMotionAvailable) return null
        val dm = motionManager.deviceMotion ?: return null
        val radToDeg = 180.0 / PI
        val att = dm.attitude
        val alpha = ((att.yaw * radToDeg) + 360.0) % 360.0
        val beta = att.pitch * radToDeg
        val gamma = att.roll * radToDeg
        return DeviceOrientationData(alpha = alpha, beta = beta, gamma = gamma, absolute = absolute)
    }

    override fun readDeviceMotion(): DeviceMotionData? {
        if (!motionManager.deviceMotionAvailable) return null
        val dm = motionManager.deviceMotion ?: return null
        var ux = 0.0
        var uy = 0.0
        var uz = 0.0
        var gx = 0.0
        var gy = 0.0
        var gz = 0.0
        var rx = 0.0
        var ry = 0.0
        var rz = 0.0
        dm.userAcceleration.useContents {
            ux = this.x * GRAVITY_EARTH
            uy = this.y * GRAVITY_EARTH
            uz = this.z * GRAVITY_EARTH
        }
        dm.gravity.useContents {
            gx = this.x * GRAVITY_EARTH
            gy = this.y * GRAVITY_EARTH
            gz = this.z * GRAVITY_EARTH
        }
        dm.rotationRate.useContents {
            val radToDeg = 180.0 / PI
            rx = this.x * radToDeg
            ry = this.y * radToDeg
            rz = this.z * radToDeg
        }
        return DeviceMotionData(
            accelX = ux,
            accelY = uy,
            accelZ = uz,
            accelWithGravityX = ux + gx,
            accelWithGravityY = uy + gy,
            accelWithGravityZ = uz + gz,
            rotAlpha = rz,
            rotBeta = rx,
            rotGamma = ry,
            intervalMs = (motionManager.deviceMotionUpdateInterval * 1000.0).takeIf { it > 0.0 } ?: 16.0
        )
    }

    private fun nowMs(): Double = clockMark.elapsedNow().inWholeMicroseconds / 1000.0

    private companion object {
        const val GRAVITY_EARTH = 9.80665
    }
}

internal actual fun createPlatformLocationProvider(): LocationProvider = IosLocationProvider()
