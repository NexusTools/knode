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
import java.io.File
import java.io.IOException

/**
 * JVM desktop [LocationProvider]:
 * - On Linux hosts: reads `/sys/bus/iio/devices/iio:device*` hardware sensors directly.
 * - OS geolocation services require native platform bindings rather than JVM CLI shell-outs, so
 *   geolocation queries honestly fail with [GeolocationErrorCode.POSITION_UNAVAILABLE].
 */
internal class JvmLocationProvider : LocationProvider {
    private val osName = System.getProperty("os.name").orEmpty().lowercase()
    private val isLinux = "linux" in osName
    private val isWindows = "windows" in osName

    private val lock = KNodePlatformLock()
    private var lastMotionReadMs: Double? = null

    override val backendId: String = when {
        isLinux -> "jvm-linux"
        isWindows -> "jvm-windows"
        "mac" in osName || "darwin" in osName -> "jvm-macos"
        else -> "jvm-generic"
    }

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
                "OS geolocation requires a native platform target and is unavailable on $backendId."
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
                "Continuous geolocation watch is not supported on $backendId."
            )
        )
    }

    override fun stopWatch(watchId: Int) {}

    override fun isSensorSupported(kind: SensorKind): Boolean {
        if (!isLinux) return false
        return readLinuxIioSensors().containsKey(kind)
    }

    override fun readSensor(kind: SensorKind): SensorSample? {
        if (!isLinux) return null
        return readLinuxIioSensors()[kind]
    }

    override fun readDeviceOrientation(absolute: Boolean): DeviceOrientationData? {
        if (!isLinux) return null
        return LinuxIioSysfsParser.deriveDeviceOrientation(readLinuxIioSensors(), absolute)
    }

    override fun readDeviceMotion(): DeviceMotionData? {
        if (!isLinux) return null
        val nowMs = System.nanoTime() / 1_000_000.0
        val sensors = readLinuxIioSensors(nowMs)
        val intervalMs = lock.withLock {
            val prev = lastMotionReadMs
            lastMotionReadMs = nowMs
            if (prev != null && nowMs > prev) nowMs - prev else 0.0
        }
        return LinuxIioSysfsParser.deriveDeviceMotion(sensors, intervalMs = intervalMs)
    }

    internal fun readLinuxIioSensors(
        nowMs: Double = System.nanoTime() / 1_000_000.0,
        root: File = File("/sys/bus/iio/devices")
    ): Map<SensorKind, SensorSample> {
        val dirs = root.listFiles { f -> f.isDirectory && f.name.startsWith("iio:device") } ?: return emptyMap()
        val deviceSpecs = ArrayList<LinuxIioSysfsParser.IioDeviceFiles>(dirs.size)
        for (dir in dirs) {
            val files = dir.listFiles() ?: continue
            val attrs = LinkedHashMap<String, String>()
            var devName = ""
            for (file in files) {
                if (!file.isFile || !file.canRead()) continue
                val key = file.name
                if (key == "name" || key.startsWith("in_")) {
                    val content = try {
                        file.readText().trim()
                    } catch (_: IOException) {
                        null
                    } catch (_: SecurityException) {
                        null
                    } ?: continue
                    if (key == "name") devName = content else attrs[key] = content
                }
            }
            deviceSpecs.add(LinuxIioSysfsParser.IioDeviceFiles(devName, attrs))
        }
        return LinuxIioSysfsParser.extractAllSensors(deviceSpecs, nowMs)
    }
}

internal actual fun createPlatformLocationProvider(): LocationProvider = JvmLocationProvider()
