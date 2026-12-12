package com.nexustools.knode.location

/**
 * Device orientation Euler angles in degrees modeled after W3C `DeviceOrientationEvent`.
 */
data class DeviceOrientationData(
    val alpha: Double?,
    val beta: Double?,
    val gamma: Double?,
    val absolute: Boolean = false
)
