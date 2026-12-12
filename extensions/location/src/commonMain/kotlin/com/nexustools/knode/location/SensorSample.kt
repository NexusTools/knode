package com.nexustools.knode.location

/**
 * Single reading from a [SensorKind] sensor (`values`: `[x, y, z]` for 3-axis sensors,
 * `[x, y, z, w]` quaternion for orientation sensors, or `[illuminanceLux]` for ambient light).
 */
data class SensorSample(
    val kind: SensorKind,
    val timestampMs: Double,
    val values: DoubleArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SensorSample) return false
        return kind == other.kind &&
            timestampMs == other.timestampMs &&
            values.contentEquals(other.values)
    }

    override fun hashCode(): Int {
        var result = kind.hashCode()
        result = 31 * result + timestampMs.hashCode()
        result = 31 * result + values.contentHashCode()
        return result
    }
}
