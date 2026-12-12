@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.location.linux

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
import com.nexustools.knode.location.internal.platformCurrentEpochMs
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
import platform.posix.X_OK
import platform.posix.access
import platform.posix.clock_gettime
import platform.posix.close
import platform.posix.closedir
import platform.posix.fgets
import platform.posix.getenv
import platform.posix.open
import platform.posix.opendir
import platform.posix.pclose
import platform.posix.popen
import platform.posix.read
import platform.posix.readdir
import platform.posix.timespec

/**
 * Native Linux (`linuxX64` / `linuxArm64`) [LocationProvider]:
 * - Parses `/sys/bus/iio/devices/iio:device*` sysfs channels for hardware IMU & ambient light sensors.
 * - Probes GeoClue2 over system D-Bus (`gdbus`) for geolocation fixes and authorization state.
 */
internal class LinuxLocationProvider : LocationProvider {
    override val backendId: String = "linux-iio-geoclue2"

    override fun queryPermissionStatus(): LocationPermissionStatus {
        val gdbus = resolveBinary("gdbus") ?: return LocationPermissionStatus.DENIED
        val probe = runCommand("$gdbus introspect --system --dest org.freedesktop.GeoClue2 --object-path /org/freedesktop/GeoClue2/Manager 2>&1")
            ?: return LocationPermissionStatus.DENIED
        val lower = probe.lowercase()
        return when {
            "accessdenied" in lower || "not authorized" in lower -> LocationPermissionStatus.DENIED
            "org.freedesktop.geoclue2.manager" in lower -> LocationPermissionStatus.GRANTED
            else -> LocationPermissionStatus.PROMPT
        }
    }

    override fun requestPermission(onComplete: (LocationPermissionStatus) -> Unit) {
        onComplete(queryPermissionStatus())
    }

    override fun queryCurrentPosition(
        options: GeolocationWatchOptions,
        onSuccess: (GeolocationPositionData) -> Unit,
        onError: (GeolocationError) -> Unit
    ) {
        val gdbus = resolveBinary("gdbus")
        if (gdbus == null) {
            onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "GeoClue2 D-Bus CLI (gdbus) is unavailable."))
            return
        }
        val clientOut = runCommand(
            "$gdbus call --system --dest org.freedesktop.GeoClue2 --object-path /org/freedesktop/GeoClue2/Manager --method org.freedesktop.GeoClue2.Manager.GetClient 2>&1"
        )
        val clientPath = clientOut?.let { GeoClue2OutputParser.extractObjectPath(it) }
        if (clientPath == null) {
            onError(GeoClue2OutputParser.classifyDBusError(clientOut.orEmpty()))
            return
        }
        try {
            val acc = if (options.enableHighAccuracy) "uint32 8" else "uint32 4"
            runCommand(
                "$gdbus call --system --dest org.freedesktop.GeoClue2 --object-path $clientPath --method org.freedesktop.DBus.Properties.Set org.freedesktop.GeoClue2.Client RequestedAccuracyLevel '<$acc>' 2>&1"
            )
            val startOut = runCommand(
                "$gdbus call --system --dest org.freedesktop.GeoClue2 --object-path $clientPath --method org.freedesktop.GeoClue2.Client.Start 2>&1"
            )
            if (startOut == null || "Error:" in startOut) {
                onError(GeoClue2OutputParser.classifyDBusError(startOut.orEmpty()))
                return
            }
            val locProp = runCommand(
                "$gdbus call --system --dest org.freedesktop.GeoClue2 --object-path $clientPath --method org.freedesktop.DBus.Properties.Get org.freedesktop.GeoClue2.Client Location 2>&1"
            )
            val locPath = locProp?.let { GeoClue2OutputParser.extractObjectPath(it) }
            if (locPath == null || locPath == "/") {
                onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "GeoClue2 returned no active location fix."))
                return
            }
            val propsOut = runCommand(
                "$gdbus call --system --dest org.freedesktop.GeoClue2 --object-path $locPath --method org.freedesktop.DBus.Properties.GetAll org.freedesktop.GeoClue2.Location 2>&1"
            )
            val pos = propsOut?.let { GeoClue2OutputParser.parseLocationProperties(it, platformCurrentEpochMs()) }
            if (pos != null) {
                onSuccess(pos)
            } else {
                onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "GeoClue2 location properties were empty."))
            }
        } finally {
            runCommand(
                "$gdbus call --system --dest org.freedesktop.GeoClue2 --object-path $clientPath --method org.freedesktop.GeoClue2.Client.Stop 2>&1"
            )
        }
    }

    override fun startWatch(
        watchId: Int,
        options: GeolocationWatchOptions,
        onSuccess: (GeolocationPositionData) -> Unit,
        onError: (GeolocationError) -> Unit
    ) {
        // Initial watch delivery runs via LocationManager.getCurrentPosition.
    }

    override fun stopWatch(watchId: Int) {}

    override fun isSensorSupported(kind: SensorKind): Boolean =
        readIioSensors().containsKey(kind)

    override fun readSensor(kind: SensorKind): SensorSample? =
        readIioSensors()[kind]

    override fun readDeviceOrientation(absolute: Boolean): DeviceOrientationData? =
        LinuxIioSysfsParser.deriveDeviceOrientation(readIioSensors(), absolute)

    override fun readDeviceMotion(): DeviceMotionData? =
        LinuxIioSysfsParser.deriveDeviceMotion(readIioSensors())

    private fun readIioSensors(): Map<SensorKind, SensorSample> {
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
        return LinuxIioSysfsParser.extractAllSensors(specs, monotonicMs())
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

    private fun resolveBinary(name: String): String? {
        val pathEnv = getenv("PATH")?.toKString().orEmpty()
        for (dir in pathEnv.split(':')) {
            if (dir.isBlank()) continue
            val candidate = "$dir/$name"
            if (access(candidate, X_OK) == 0) return candidate
        }
        return null
    }

    private fun runCommand(cmd: String): String? {
        val fp = popen(cmd, "r") ?: return null
        val sb = StringBuilder()
        try {
            memScoped {
                val buf = allocArray<ByteVar>(1024)
                while (fgets(buf, 1024, fp) != null) {
                    sb.append(buf.toKString())
                }
            }
        } finally {
            pclose(fp)
        }
        return sb.toString()
    }

    private fun monotonicMs(): Double = memScoped {
        val ts = alloc<timespec>()
        clock_gettime(CLOCK_MONOTONIC, ts.ptr)
        ts.tv_sec * 1000.0 + ts.tv_nsec / 1_000_000.0
    }
}
