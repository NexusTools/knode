package com.nexustools.knode.location.internal

import com.nexustools.knode.location.DeviceMotionData
import com.nexustools.knode.location.DeviceOrientationData
import com.nexustools.knode.location.SensorKind
import com.nexustools.knode.location.SensorSample
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure parser and sensor-fusion helper for Linux Industrial I/O (`/sys/bus/iio/devices/iio:device*`)
 * sysfs channel attributes (`*_raw`, `*_scale`, `*_offset`, `*_input`).
 */
internal object LinuxIioSysfsParser {
    private const val GRAVITY_EARTH = 9.80665

    data class IioDeviceFiles(
        val deviceName: String,
        val attributes: Map<String, String>
    )

    fun extractAllSensors(
        devices: List<IioDeviceFiles>,
        timestampMs: Double
    ): Map<SensorKind, SensorSample> {
        val result = LinkedHashMap<SensorKind, SensorSample>()

        for (dev in devices) {
            val attrs = dev.attributes
            readTriplet(attrs, "in_accel")?.let { (x, y, z) ->
                if (SensorKind.ACCELEROMETER !in result) {
                    result[SensorKind.ACCELEROMETER] = SensorSample(
                        SensorKind.ACCELEROMETER,
                        timestampMs,
                        doubleArrayOf(x, y, z)
                    )
                }
            }
            readTriplet(attrs, "in_gravity")?.let { (x, y, z) ->
                if (SensorKind.GRAVITY !in result) {
                    result[SensorKind.GRAVITY] = SensorSample(
                        SensorKind.GRAVITY,
                        timestampMs,
                        doubleArrayOf(x, y, z)
                    )
                }
            }
            readTriplet(attrs, "in_linear_accel")?.let { (x, y, z) ->
                if (SensorKind.LINEAR_ACCELERATION !in result) {
                    result[SensorKind.LINEAR_ACCELERATION] = SensorSample(
                        SensorKind.LINEAR_ACCELERATION,
                        timestampMs,
                        doubleArrayOf(x, y, z)
                    )
                }
            }
            readTriplet(attrs, "in_anglvel")?.let { (x, y, z) ->
                if (SensorKind.GYROSCOPE !in result) {
                    result[SensorKind.GYROSCOPE] = SensorSample(
                        SensorKind.GYROSCOPE,
                        timestampMs,
                        doubleArrayOf(x, y, z)
                    )
                }
            }
            readTriplet(attrs, "in_magn")?.let { (x, y, z) ->
                if (SensorKind.MAGNETOMETER !in result) {
                    // Linux IIO magnetometer standard unit is Gauss; 1 Gauss = 100 microtesla (W3C uT).
                    result[SensorKind.MAGNETOMETER] = SensorSample(
                        SensorKind.MAGNETOMETER,
                        timestampMs,
                        doubleArrayOf(x * 100.0, y * 100.0, z * 100.0)
                    )
                }
            }
            readQuaternion(attrs)?.let { q ->
                val isRel = dev.deviceName.contains("relative", ignoreCase = true) ||
                    dev.deviceName.contains("dev_rotation", ignoreCase = true)
                val targetKind = if (isRel) SensorKind.RELATIVE_ORIENTATION else SensorKind.ABSOLUTE_ORIENTATION
                if (targetKind !in result) {
                    result[targetKind] = SensorSample(targetKind, timestampMs, q)
                }
            }
            readIlluminance(attrs)?.let { lux ->
                if (SensorKind.AMBIENT_LIGHT !in result) {
                    result[SensorKind.AMBIENT_LIGHT] = SensorSample(
                        SensorKind.AMBIENT_LIGHT,
                        timestampMs,
                        doubleArrayOf(lux)
                    )
                }
            }
        }

        enrichDerivedSensors(result, timestampMs)
        return result
    }

    internal fun enrichDerivedSensors(
        result: MutableMap<SensorKind, SensorSample>,
        timestampMs: Double
    ) {
        val accel = result[SensorKind.ACCELEROMETER]?.values
        val mag = result[SensorKind.MAGNETOMETER]?.values
        if (accel != null) {
            val magNorm = sqrt(accel[0] * accel[0] + accel[1] * accel[1] + accel[2] * accel[2])
            if (magNorm > 1e-6) {
                val gx = (accel[0] / magNorm) * GRAVITY_EARTH
                val gy = (accel[1] / magNorm) * GRAVITY_EARTH
                val gz = (accel[2] / magNorm) * GRAVITY_EARTH
                if (SensorKind.GRAVITY !in result) {
                    result[SensorKind.GRAVITY] = SensorSample(
                        SensorKind.GRAVITY,
                        timestampMs,
                        doubleArrayOf(gx, gy, gz)
                    )
                }
                if (SensorKind.LINEAR_ACCELERATION !in result) {
                    result[SensorKind.LINEAR_ACCELERATION] = SensorSample(
                        SensorKind.LINEAR_ACCELERATION,
                        timestampMs,
                        doubleArrayOf(accel[0] - gx, accel[1] - gy, accel[2] - gz)
                    )
                }
                if (SensorKind.RELATIVE_ORIENTATION !in result) {
                    val roll = atan2(accel[1], accel[2])
                    val pitch = atan2(-accel[0], sqrt(accel[1] * accel[1] + accel[2] * accel[2]))
                    result[SensorKind.RELATIVE_ORIENTATION] = SensorSample(
                        SensorKind.RELATIVE_ORIENTATION,
                        timestampMs,
                        eulerToQuaternion(roll, pitch, 0.0)
                    )
                }
                if (mag != null && SensorKind.ABSOLUTE_ORIENTATION !in result) {
                    val roll = atan2(accel[1], accel[2])
                    val pitch = atan2(-accel[0], sqrt(accel[1] * accel[1] + accel[2] * accel[2]))
                    val mx = mag[0] * cos(pitch) + mag[2] * sin(pitch)
                    val my = mag[0] * sin(roll) * sin(pitch) + mag[1] * cos(roll) - mag[2] * sin(roll) * cos(pitch)
                    val yaw = atan2(-my, mx)
                    result[SensorKind.ABSOLUTE_ORIENTATION] = SensorSample(
                        SensorKind.ABSOLUTE_ORIENTATION,
                        timestampMs,
                        eulerToQuaternion(roll, pitch, yaw)
                    )
                }
            }
        }
    }

    fun deriveDeviceOrientation(
        samples: Map<SensorKind, SensorSample>,
        absolute: Boolean
    ): DeviceOrientationData? {
        val sample = if (absolute) {
            samples[SensorKind.ABSOLUTE_ORIENTATION] ?: return null
        } else {
            samples[SensorKind.RELATIVE_ORIENTATION] ?: samples[SensorKind.ABSOLUTE_ORIENTATION] ?: return null
        }
        val q = sample.values
        if (q.size < 4) return null
        val x = q[0]
        val y = q[1]
        val z = q[2]
        val w = q[3]
        val radToDeg = 180.0 / PI
        val sinr = 2.0 * (w * x + y * z)
        val cosr = 1.0 - 2.0 * (x * x + y * y)
        val beta = atan2(sinr, cosr) * radToDeg
        val sinp = (2.0 * (w * y - z * x)).coerceIn(-1.0, 1.0)
        val gamma = kotlin.math.asin(sinp) * radToDeg
        val siny = 2.0 * (w * z + x * y)
        val cosy = 1.0 - 2.0 * (y * y + z * z)
        val alpha = ((atan2(siny, cosy) * radToDeg) + 360.0) % 360.0
        return DeviceOrientationData(alpha = alpha, beta = beta, gamma = gamma, absolute = absolute)
    }

    fun deriveDeviceMotion(
        samples: Map<SensorKind, SensorSample>,
        intervalMs: Double = 0.0
    ): DeviceMotionData? {
        val accelG = samples[SensorKind.ACCELEROMETER]?.values
        val linAccel = samples[SensorKind.LINEAR_ACCELERATION]?.values
        val gyro = samples[SensorKind.GYROSCOPE]?.values
        if (accelG == null && linAccel == null && gyro == null) return null
        val radToDeg = 180.0 / PI
        return DeviceMotionData(
            accelX = linAccel?.getOrNull(0),
            accelY = linAccel?.getOrNull(1),
            accelZ = linAccel?.getOrNull(2),
            accelWithGravityX = accelG?.getOrNull(0),
            accelWithGravityY = accelG?.getOrNull(1),
            accelWithGravityZ = accelG?.getOrNull(2),
            rotAlpha = gyro?.getOrNull(2)?.let { it * radToDeg },
            rotBeta = gyro?.getOrNull(0)?.let { it * radToDeg },
            rotGamma = gyro?.getOrNull(1)?.let { it * radToDeg },
            intervalMs = intervalMs
        )
    }

    private fun readTriplet(attrs: Map<String, String>, prefix: String): Triple<Double, Double, Double>? {
        val x = readChannel(attrs, "${prefix}_x", "${prefix}_scale") ?: return null
        val y = readChannel(attrs, "${prefix}_y", "${prefix}_scale") ?: return null
        val z = readChannel(attrs, "${prefix}_z", "${prefix}_scale") ?: return null
        return Triple(x, y, z)
    }

    private fun readChannel(attrs: Map<String, String>, channel: String, sharedScaleKey: String): Double? {
        attrs["${channel}_input"]?.trim()?.toDoubleOrNull()?.let { return it }
        val raw = attrs["${channel}_raw"]?.trim()?.toDoubleOrNull() ?: return null
        val offset = attrs["${channel}_offset"]?.trim()?.toDoubleOrNull() ?: 0.0
        val scale = (attrs["${channel}_scale"] ?: attrs[sharedScaleKey])?.trim()?.toDoubleOrNull() ?: 1.0
        return (raw + offset) * scale
    }

    private fun readIlluminance(attrs: Map<String, String>): Double? {
        attrs["in_illuminance_input"]?.trim()?.toDoubleOrNull()?.let { return it }
        attrs["in_illuminance0_input"]?.trim()?.toDoubleOrNull()?.let { return it }
        val raw = (attrs["in_illuminance_raw"] ?: attrs["in_illuminance0_raw"])?.trim()?.toDoubleOrNull() ?: return null
        val scale = (attrs["in_illuminance_scale"] ?: attrs["in_illuminance0_scale"])?.trim()?.toDoubleOrNull() ?: 1.0
        return raw * scale
    }

    private fun readQuaternion(attrs: Map<String, String>): DoubleArray? {
        val raw = (attrs["in_rot_quaternion_raw"] ?: attrs["in_rot_from_north_magnetic_tilt_comp_raw"])
            ?.trim()
            ?.split(Regex("[\\s,]+"))
            ?.mapNotNull { it.toDoubleOrNull() }
            ?: return null
        if (raw.size < 4) return null
        val scale = (attrs["in_rot_quaternion_scale"] ?: attrs["in_rot_scale"])?.trim()?.toDoubleOrNull() ?: 1.0
        val q = doubleArrayOf(raw[0] * scale, raw[1] * scale, raw[2] * scale, raw[3] * scale)
        val norm = sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3])
        if (norm < 1e-6) return null
        return doubleArrayOf(q[0] / norm, q[1] / norm, q[2] / norm, q[3] / norm)
    }

    private fun eulerToQuaternion(roll: Double, pitch: Double, yaw: Double): DoubleArray {
        val cr = cos(roll * 0.5)
        val sr = sin(roll * 0.5)
        val cp = cos(pitch * 0.5)
        val sp = sin(pitch * 0.5)
        val cy = cos(yaw * 0.5)
        val sy = sin(yaw * 0.5)
        return doubleArrayOf(
            sr * cp * cy - cr * sp * sy,
            cr * sp * cy + sr * cp * sy,
            cr * cp * sy - sr * sp * cy,
            cr * cp * cy + sr * sp * sy
        )
    }
}
