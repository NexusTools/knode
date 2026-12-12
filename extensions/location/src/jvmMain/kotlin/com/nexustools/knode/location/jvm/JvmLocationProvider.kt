package com.nexustools.knode.location.jvm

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
import com.nexustools.knode.location.internal.GeoClue2OutputParser
import com.nexustools.knode.location.internal.LinuxIioSysfsParser
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * JVM desktop [LocationProvider]:
 * - On Linux hosts: reads `/sys/bus/iio/devices/iio:device*` sensors and probes GeoClue2 via `gdbus`.
 * - On Windows hosts: probes Windows Location ConsentStore registry status.
 * - On macOS / unsupported hosts: honestly reports unavailable hardware/services.
 */
internal class JvmLocationProvider : LocationProvider {
    private val osName = System.getProperty("os.name").orEmpty().lowercase()
    private val isLinux = "linux" in osName
    private val isWindows = "windows" in osName

    override val backendId: String = when {
        isLinux -> "jvm-linux"
        isWindows -> "jvm-windows"
        "mac" in osName || "darwin" in osName -> "jvm-macos"
        else -> "jvm-generic"
    }

    override fun queryPermissionStatus(): LocationPermissionStatus {
        if (isWindows) {
            return queryWindowsLocationConsent()
        }
        if (isLinux) {
            return if (findOnPath("gdbus") != null) LocationPermissionStatus.PROMPT else LocationPermissionStatus.DENIED
        }
        return LocationPermissionStatus.PROMPT
    }

    override fun requestPermission(onComplete: (LocationPermissionStatus) -> Unit) {
        onComplete(queryPermissionStatus())
    }

    override fun queryCurrentPosition(
        options: GeolocationWatchOptions,
        onSuccess: (GeolocationPositionData) -> Unit,
        onError: (GeolocationError) -> Unit
    ) {
        if (isLinux) {
            probeLinuxGeoClue2(options, onSuccess, onError)
            return
        }
        if (isWindows) {
            val status = queryWindowsLocationConsent()
            if (status == LocationPermissionStatus.DENIED) {
                onError(GeolocationError(GeolocationErrorCode.PERMISSION_DENIED, "Windows location consent is denied."))
            } else {
                onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "Windows Win32/WinRT geolocation requires native mingw target or host bridge on JVM."))
            }
            return
        }
        onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "No OS geolocation provider available on $backendId."))
    }

    override fun startWatch(
        watchId: Int,
        options: GeolocationWatchOptions,
        onSuccess: (GeolocationPositionData) -> Unit,
        onError: (GeolocationError) -> Unit
    ) {
        // Desktop JVM has no asynchronous push location daemon; initial query runs via LocationManager.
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
        return LinuxIioSysfsParser.deriveDeviceMotion(readLinuxIioSensors())
    }

    private fun readLinuxIioSensors(): Map<SensorKind, SensorSample> {
        val root = File("/sys/bus/iio/devices")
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
                    } catch (_: Throwable) {
                        null
                    } ?: continue
                    if (key == "name") devName = content else attrs[key] = content
                }
            }
            deviceSpecs.add(LinuxIioSysfsParser.IioDeviceFiles(devName, attrs))
        }
        return LinuxIioSysfsParser.extractAllSensors(deviceSpecs, System.nanoTime() / 1_000_000.0)
    }

    private fun probeLinuxGeoClue2(
        options: GeolocationWatchOptions,
        onSuccess: (GeolocationPositionData) -> Unit,
        onError: (GeolocationError) -> Unit
    ) {
        val gdbus = findOnPath("gdbus")
        if (gdbus == null) {
            onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "GeoClue2 D-Bus CLI (gdbus) is not installed."))
            return
        }
        val clientOut = runBoundedProcess(
            listOf(
                gdbus, "call", "--system",
                "--dest", "org.freedesktop.GeoClue2",
                "--object-path", "/org/freedesktop/GeoClue2/Manager",
                "--method", "org.freedesktop.GeoClue2.Manager.GetClient"
            ),
            timeoutMs = minOf(options.timeoutMs, 1500L).coerceAtLeast(300L)
        )
        val clientPath = clientOut?.let { GeoClue2OutputParser.extractObjectPath(it) }
        if (clientPath == null) {
            onError(GeoClue2OutputParser.classifyDBusError(clientOut.orEmpty()))
            return
        }
        try {
            val accuracy = if (options.enableHighAccuracy) "uint32 8" else "uint32 4"
            runBoundedProcess(
                listOf(
                    gdbus, "call", "--system",
                    "--dest", "org.freedesktop.GeoClue2",
                    "--object-path", clientPath,
                    "--method", "org.freedesktop.DBus.Properties.Set",
                    "org.freedesktop.GeoClue2.Client", "RequestedAccuracyLevel", "<$accuracy>"
                ),
                timeoutMs = 1000L
            )
            val startOut = runBoundedProcess(
                listOf(
                    gdbus, "call", "--system",
                    "--dest", "org.freedesktop.GeoClue2",
                    "--object-path", clientPath,
                    "--method", "org.freedesktop.GeoClue2.Client.Start"
                ),
                timeoutMs = 1500L
            )
            if (startOut == null || "Error:" in startOut) {
                onError(GeoClue2OutputParser.classifyDBusError(startOut.orEmpty()))
                return
            }
            val locProp = runBoundedProcess(
                listOf(
                    gdbus, "call", "--system",
                    "--dest", "org.freedesktop.GeoClue2",
                    "--object-path", clientPath,
                    "--method", "org.freedesktop.DBus.Properties.Get",
                    "org.freedesktop.GeoClue2.Client", "Location"
                ),
                timeoutMs = 1500L
            )
            val locPath = locProp?.let { GeoClue2OutputParser.extractObjectPath(it) }
            if (locPath == null || locPath == "/") {
                onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "GeoClue2 returned no active location fix."))
                return
            }
            val propsOut = runBoundedProcess(
                listOf(
                    gdbus, "call", "--system",
                    "--dest", "org.freedesktop.GeoClue2",
                    "--object-path", locPath,
                    "--method", "org.freedesktop.DBus.Properties.GetAll",
                    "org.freedesktop.GeoClue2.Location"
                ),
                timeoutMs = 1500L
            )
            val parsed = propsOut?.let { GeoClue2OutputParser.parseLocationProperties(it, System.currentTimeMillis()) }
            if (parsed != null) {
                onSuccess(parsed)
            } else {
                onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "GeoClue2 location properties were empty."))
            }
        } finally {
            runBoundedProcess(
                listOf(
                    gdbus, "call", "--system",
                    "--dest", "org.freedesktop.GeoClue2",
                    "--object-path", clientPath,
                    "--method", "org.freedesktop.GeoClue2.Client.Stop"
                ),
                timeoutMs = 500L
            )
        }
    }

    private fun queryWindowsLocationConsent(): LocationPermissionStatus {
        val out = runBoundedProcess(
            listOf(
                "reg", "query",
                "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\CapabilityAccessManager\\ConsentStore\\location",
                "/v", "Value"
            ),
            timeoutMs = 1000L
        ) ?: return LocationPermissionStatus.PROMPT
        val lower = out.lowercase()
        return when {
            "deny" in lower -> LocationPermissionStatus.DENIED
            "allow" in lower -> LocationPermissionStatus.GRANTED
            else -> LocationPermissionStatus.PROMPT
        }
    }

    private fun findOnPath(name: String): String? {
        val path = System.getenv("PATH").orEmpty()
        for (dir in path.split(File.pathSeparatorChar)) {
            if (dir.isBlank()) continue
            val f = File(dir, name)
            if (f.isFile && f.canExecute()) return f.absolutePath
        }
        return null
    }

    private fun runBoundedProcess(cmd: List<String>, timeoutMs: Long): String? {
        return try {
            val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
            val finished = proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return null
            }
            proc.inputStream.bufferedReader().use { it.readText() }
        } catch (_: Throwable) {
            null
        }
    }
}
