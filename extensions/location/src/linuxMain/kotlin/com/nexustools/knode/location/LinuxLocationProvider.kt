@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.location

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
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.set
import kotlinx.cinterop.toKString
import platform.posix.CLOCK_MONOTONIC
import platform.posix.O_RDONLY
import platform.posix.clock_gettime
import platform.posix.close
import platform.posix.closedir
import platform.posix.open
import platform.posix.opendir
import platform.posix.read
import platform.posix.readdir
import platform.posix.timespec

/**
 * Native Linux (`linuxX64` / `linuxArm64`) [LocationProvider]:
 * - Parses `/sys/bus/iio/devices/iio:device*` sysfs channels for hardware IMU & ambient light sensors.
 * - Geolocation D-Bus transport (`GeoClue2` via `libdbus`/`libgio`) is not wired natively here,
 *   so geolocation fixes honestly fail with [GeolocationErrorCode.POSITION_UNAVAILABLE] without
 *   shelling out to external CLI tools.
 */
internal class LinuxLocationProvider : LocationProvider {
    override val backendId: String = "linux-iio-geoclue2"

    private val lock = KNodePlatformLock()
    private var lastMotionReadMs: Double? = null

    override fun queryPermissionStatus(): LocationPermissionStatus = LocationPermissionStatus.DENIED

    override fun requestPermission(onComplete: (LocationPermissionStatus) -> Unit) {
        onComplete(queryPermissionStatus())
    }

    override fun queryCurrentPosition(
        options: GeolocationWatchOptions,
        onSuccess: (GeolocationPositionData) -> Unit,
        onError: (GeolocationError) -> Unit
    ) {
        onError(
            GeolocationError(
                GeolocationErrorCode.POSITION_UNAVAILABLE,
                "Native Linux GeoClue2 D-Bus geolocation client is not wired on $backendId."
            )
        )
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
                "Continuous Linux geolocation watch is not supported on $backendId."
            )
        )
    }

    override fun stopWatch(watchId: Int) {}

    override fun isSensorSupported(kind: SensorKind): Boolean =
        readIioSensors().containsKey(kind)

    override fun readSensor(kind: SensorKind): SensorSample? =
        readIioSensors()[kind]

    override fun readDeviceOrientation(absolute: Boolean): DeviceOrientationData? =
        LinuxIioSysfsParser.deriveDeviceOrientation(readIioSensors(), absolute)

    override fun readDeviceMotion(): DeviceMotionData? {
        val nowMs = monotonicMs()
        val sensors = readIioSensors(nowMs)
        val intervalMs = lock.withLock {
            val prev = lastMotionReadMs
            lastMotionReadMs = nowMs
            if (prev != null && nowMs > prev) nowMs - prev else 0.0
        }
        return LinuxIioSysfsParser.deriveDeviceMotion(sensors, intervalMs = intervalMs)
    }

    private fun readIioSensors(nowMs: Double = monotonicMs()): Map<SensorKind, SensorSample> {
        val rootPath = "/sys/bus/iio/devices"
        val dir = opendir(rootPath) ?: return emptyMap()
        val specs = ArrayList<LinuxIioSysfsParser.IioDeviceFiles>()
        try {
            while (true) {
                val entry = readdir(dir) ?: break
                val dName = entry.pointed.d_name.toKString()
                if (!dName.startsWith("iio:device")) continue
                val devPath = "$rootPath/$dName"
                val devDir = opendir(devPath) ?: continue
                val attrs = LinkedHashMap<String, String>()
                var devLabel = ""
                try {
                    while (true) {
                        val sub = readdir(devDir) ?: break
                        val fName = sub.pointed.d_name.toKString()
                        if (fName == "name" || fName.startsWith("in_")) {
                            val txt = readSmallSysfsFile("$devPath/$fName") ?: continue
                            if (fName == "name") devLabel = txt else attrs[fName] = txt
                        }
                    }
                } finally {
                    closedir(devDir)
                }
                specs.add(LinuxIioSysfsParser.IioDeviceFiles(devLabel, attrs))
            }
        } finally {
            closedir(dir)
        }
        return LinuxIioSysfsParser.extractAllSensors(specs, nowMs)
    }

    private fun readSmallSysfsFile(path: String): String? {
        val fd = open(path, O_RDONLY)
        if (fd < 0) return null
        return try {
            memScoped {
                val buf = allocArray<ByteVar>(512)
                val n = read(fd, buf, 511uL).toInt()
                if (n <= 0) return null
                buf[n] = 0
                buf.toKString().trim()
            }
        } finally {
            close(fd)
        }
    }

    private fun monotonicMs(): Double = memScoped {
        val ts = alloc<timespec>()
        clock_gettime(CLOCK_MONOTONIC, ts.ptr)
        ts.tv_sec * 1000.0 + ts.tv_nsec / 1_000_000.0
    }
}

internal actual fun createPlatformLocationProvider(): LocationProvider = LinuxLocationProvider()
