package com.nexustools.knode.location

/**
 * Device motion linear acceleration, total acceleration, and rotation rates modeled after
 * W3C `DeviceMotionEvent`.
 */
data class DeviceMotionData(
    val accelX: Double?,
    val accelY: Double?,
    val accelZ: Double?,
    val accelWithGravityX: Double?,
    val accelWithGravityY: Double?,
    val accelWithGravityZ: Double?,
    val rotAlpha: Double?,
    val rotBeta: Double?,
    val rotGamma: Double?,
    val intervalMs: Double = 16.0
)
