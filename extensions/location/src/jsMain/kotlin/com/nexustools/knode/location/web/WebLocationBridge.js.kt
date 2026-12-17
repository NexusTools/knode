package com.nexustools.knode.location.web

import com.nexustools.knode.location.DeviceMotionData
import com.nexustools.knode.location.DeviceOrientationData
import com.nexustools.knode.location.GeolocationCoords
import com.nexustools.knode.location.GeolocationError
import com.nexustools.knode.location.GeolocationErrorCode
import com.nexustools.knode.location.GeolocationPositionData
import com.nexustools.knode.location.GeolocationWatchOptions
import com.nexustools.knode.location.LocationPermissionStatus
import com.nexustools.knode.location.SensorKind
import com.nexustools.knode.location.SensorSample

internal actual object WebLocationBridge {
    private var cachedPermission: LocationPermissionStatus? = null
    private var permissionProbeStarted: Boolean = false
    private val browserWatchIds = LinkedHashMap<Int, Int>()
    private val activeSensors = LinkedHashMap<SensorKind, dynamic>()
    private val sensorErrors = LinkedHashMap<SensorKind, GeolocationError>()
    private var orientationListenersAttached = false
    private var latestOrientation: DeviceOrientationData? = null
    private var latestAbsoluteOrientation: DeviceOrientationData? = null
    private var latestMotion: DeviceMotionData? = null

    init {
        probePermissionsIfAvailable()
        ensureOrientationListeners()
    }

    private fun hasGeolocation(): Boolean =
        js("typeof navigator !== 'undefined' && navigator !== null && typeof navigator.geolocation !== 'undefined' && navigator.geolocation !== null") as Boolean

    private fun probePermissionsIfAvailable() {
        if (permissionProbeStarted) return
        permissionProbeStarted = true
        val hasPerm = js("typeof navigator !== 'undefined' && navigator !== null && typeof navigator.permissions !== 'undefined' && navigator.permissions !== null && typeof navigator.permissions.query === 'function'") as Boolean
        if (!hasPerm) return
        try {
            val q: dynamic = js("navigator.permissions.query({ name: 'geolocation' })")
            q.then({ status: dynamic ->
                cachedPermission = mapPermString(status?.state as? String)
                status.onchange = {
                    cachedPermission = mapPermString(status?.state as? String)
                }
            }, { _: dynamic ->
                cachedPermission = LocationPermissionStatus.PROMPT
            })
        } catch (t: Throwable) {
            if (t is Error) throw t
            cachedPermission = LocationPermissionStatus.PROMPT
        }
    }

    private fun ensureOrientationListeners() {
        if (orientationListenersAttached) return
        val hasWin = js("typeof window !== 'undefined' && window !== null && typeof window.addEventListener === 'function'") as Boolean
        if (!hasWin) return
        orientationListenersAttached = true
        val win: dynamic = js("window")
        win.addEventListener("deviceorientation", { ev: dynamic ->
            val data = DeviceOrientationData(
                alpha = (ev?.alpha as? Number)?.toDouble(),
                beta = (ev?.beta as? Number)?.toDouble(),
                gamma = (ev?.gamma as? Number)?.toDouble(),
                absolute = (ev?.absolute as? Boolean) == true
            )
            if (data.absolute) latestAbsoluteOrientation = data else latestOrientation = data
        })
        win.addEventListener("deviceorientationabsolute", { ev: dynamic ->
            latestAbsoluteOrientation = DeviceOrientationData(
                alpha = (ev?.alpha as? Number)?.toDouble(),
                beta = (ev?.beta as? Number)?.toDouble(),
                gamma = (ev?.gamma as? Number)?.toDouble(),
                absolute = true
            )
        })
        win.addEventListener("devicemotion", { ev: dynamic ->
            val acc: dynamic = ev?.acceleration
            val accG: dynamic = ev?.accelerationIncludingGravity
            val rot: dynamic = ev?.rotationRate
            latestMotion = DeviceMotionData(
                accelX = (acc?.x as? Number)?.toDouble(),
                accelY = (acc?.y as? Number)?.toDouble(),
                accelZ = (acc?.z as? Number)?.toDouble(),
                accelWithGravityX = (accG?.x as? Number)?.toDouble(),
                accelWithGravityY = (accG?.y as? Number)?.toDouble(),
                accelWithGravityZ = (accG?.z as? Number)?.toDouble(),
                rotAlpha = (rot?.alpha as? Number)?.toDouble(),
                rotBeta = (rot?.beta as? Number)?.toDouble(),
                rotGamma = (rot?.gamma as? Number)?.toDouble(),
                intervalMs = (ev?.interval as? Number)?.toDouble() ?: 16.0
            )
        })
    }

    actual fun queryPermissionStatus(): LocationPermissionStatus {
        probePermissionsIfAvailable()
        if (!hasGeolocation()) return LocationPermissionStatus.DENIED
        return cachedPermission ?: LocationPermissionStatus.PROMPT
    }

    actual fun requestPermission(onComplete: (LocationPermissionStatus) -> Unit) {
        if (!hasGeolocation()) {
            onComplete(LocationPermissionStatus.DENIED)
            return
        }
        val hasPerm = js("typeof navigator !== 'undefined' && navigator !== null && typeof navigator.permissions !== 'undefined' && navigator.permissions !== null && typeof navigator.permissions.query === 'function'") as Boolean
        if (!hasPerm) {
            onComplete(queryPermissionStatus())
            return
        }
        try {
            val q: dynamic = js("navigator.permissions.query({ name: 'geolocation' })")
            q.then({ status: dynamic ->
                val mapped = mapPermString(status?.state as? String)
                cachedPermission = mapped
                onComplete(mapped)
            }, { _: dynamic ->
                onComplete(queryPermissionStatus())
            })
        } catch (t: Throwable) {
            if (t is Error) throw t
            onComplete(queryPermissionStatus())
        }
    }

    actual fun queryCurrentPosition(
        options: GeolocationWatchOptions,
        onSuccess: (GeolocationPositionData) -> Unit,
        onError: (GeolocationError) -> Unit
    ) {
        if (!hasGeolocation()) {
            onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "Browser navigator.geolocation is unavailable."))
            return
        }
        val geo: dynamic = js("navigator.geolocation")
        val opts = buildJsOptions(options)
        geo.getCurrentPosition(
            { pos: dynamic -> onSuccess(parseJsPosition(pos)) },
            { err: dynamic -> onError(parseJsError(err)) },
            opts
        )
    }

    actual fun startWatch(
        watchId: Int,
        options: GeolocationWatchOptions,
        onSuccess: (GeolocationPositionData) -> Unit,
        onError: (GeolocationError) -> Unit
    ) {
        if (!hasGeolocation()) return
        val geo: dynamic = js("navigator.geolocation")
        val opts = buildJsOptions(options)
        val nativeId = geo.watchPosition(
            { pos: dynamic -> onSuccess(parseJsPosition(pos)) },
            { err: dynamic -> onError(parseJsError(err)) },
            opts
        ) as Int
        browserWatchIds[watchId] = nativeId
    }

    actual fun stopWatch(watchId: Int) {
        val nativeId = browserWatchIds.remove(watchId) ?: return
        if (hasGeolocation()) {
            js("navigator.geolocation").clearWatch(nativeId)
        }
    }

    actual fun isSensorSupported(kind: SensorKind): Boolean {
        val ctorName = sensorClassName(kind)
        return js("typeof globalThis !== 'undefined' && typeof globalThis[ctorName] === 'function'") as Boolean
    }

    actual fun startSensor(kind: SensorKind, frequencyHz: Double): GeolocationError? {
        if (!isSensorSupported(kind)) {
            return GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "Web Sensor '${sensorClassName(kind)}' is unavailable.")
        }
        if (kind in activeSensors) return sensorErrors[kind]
        sensorErrors.remove(kind)
        return try {
            val ctorName = sensorClassName(kind)
            val ctor: dynamic = js("globalThis[ctorName]")
            val opts = js("({})")
            opts.frequency = frequencyHz
            val sensor: dynamic = js("new ctor(opts)")
            sensor.onerror = { ev: dynamic ->
                val name = (ev?.error?.name as? String) ?: "NotReadableError"
                val msg = (ev?.error?.message as? String) ?: "Web sensor error ($name)"
                val code = if (name == "NotAllowedError" || name == "SecurityError") {
                    GeolocationErrorCode.PERMISSION_DENIED
                } else {
                    GeolocationErrorCode.POSITION_UNAVAILABLE
                }
                sensorErrors[kind] = GeolocationError(code, msg)
            }
            sensor.start()
            activeSensors[kind] = sensor
            null
        } catch (t: Throwable) {
            if (t is Error) throw t
            GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, t.message ?: "Failed starting ${sensorClassName(kind)}")
        }
    }

    actual fun stopSensor(kind: SensorKind) {
        val sensor = activeSensors.remove(kind) ?: return
        try {
            sensor.stop()
        } catch (t: Throwable) {
            if (t is Error) throw t
            sensorErrors[kind] = GeolocationError(
                GeolocationErrorCode.POSITION_UNAVAILABLE,
                t.message ?: "Failed stopping ${sensorClassName(kind)}"
            )
        }
    }

    actual fun readSensor(kind: SensorKind): SensorSample? {
        val sensor = activeSensors[kind] ?: return null
        if ((sensor.hasReading as? Boolean) != true) return null
        val ts = (sensor.timestamp as? Number)?.toDouble() ?: 0.0
        val values = when (kind) {
            SensorKind.ACCELEROMETER,
            SensorKind.LINEAR_ACCELERATION,
            SensorKind.GRAVITY,
            SensorKind.GYROSCOPE,
            SensorKind.MAGNETOMETER -> doubleArrayOf(
                (sensor.x as? Number)?.toDouble() ?: 0.0,
                (sensor.y as? Number)?.toDouble() ?: 0.0,
                (sensor.z as? Number)?.toDouble() ?: 0.0
            )
            SensorKind.ABSOLUTE_ORIENTATION,
            SensorKind.RELATIVE_ORIENTATION -> {
                val q: dynamic = sensor.quaternion
                doubleArrayOf(
                    (q?.get(0) as? Number)?.toDouble() ?: (q[0] as? Number)?.toDouble() ?: 0.0,
                    (q?.get(1) as? Number)?.toDouble() ?: (q[1] as? Number)?.toDouble() ?: 0.0,
                    (q?.get(2) as? Number)?.toDouble() ?: (q[2] as? Number)?.toDouble() ?: 0.0,
                    (q?.get(3) as? Number)?.toDouble() ?: (q[3] as? Number)?.toDouble() ?: 1.0
                )
            }
            SensorKind.AMBIENT_LIGHT -> doubleArrayOf(
                (sensor.illuminance as? Number)?.toDouble() ?: 0.0
            )
        }
        return SensorSample(kind, ts, values)
    }

    actual fun readDeviceOrientation(absolute: Boolean): DeviceOrientationData? {
        ensureOrientationListeners()
        return if (absolute) latestAbsoluteOrientation else (latestOrientation ?: latestAbsoluteOrientation)
    }

    actual fun readDeviceMotion(): DeviceMotionData? {
        ensureOrientationListeners()
        return latestMotion
    }

    private fun buildJsOptions(options: GeolocationWatchOptions): dynamic {
        val obj = js("({})")
        obj.enableHighAccuracy = options.enableHighAccuracy
        if (options.timeoutMs != Long.MAX_VALUE) {
            obj.timeout = options.timeoutMs.toDouble()
        }
        obj.maximumAge = options.maximumAgeMs.toDouble()
        return obj
    }

    private fun parseJsPosition(pos: dynamic): GeolocationPositionData {
        val c: dynamic = pos.coords
        return GeolocationPositionData(
            coords = GeolocationCoords(
                latitude = (c.latitude as Number).toDouble(),
                longitude = (c.longitude as Number).toDouble(),
                altitude = (c.altitude as? Number)?.toDouble(),
                accuracy = (c.accuracy as? Number)?.toDouble() ?: 10.0,
                altitudeAccuracy = (c.altitudeAccuracy as? Number)?.toDouble(),
                heading = (c.heading as? Number)?.toDouble(),
                speed = (c.speed as? Number)?.toDouble()
            ),
            timestampEpochMs = (pos.timestamp as? Number)?.toLong() ?: (js("Date.now()") as Double).toLong()
        )
    }

    private fun parseJsError(err: dynamic): GeolocationError {
        val codeNum = (err?.code as? Number)?.toInt() ?: 2
        val code = when (codeNum) {
            1 -> GeolocationErrorCode.PERMISSION_DENIED
            3 -> GeolocationErrorCode.TIMEOUT
            else -> GeolocationErrorCode.POSITION_UNAVAILABLE
        }
        val msg = (err?.message as? String).orEmpty().ifEmpty { "Browser geolocation error ($codeNum)" }
        return GeolocationError(code, msg)
    }

    private fun mapPermString(state: String?): LocationPermissionStatus = when (state) {
        "granted" -> LocationPermissionStatus.GRANTED
        "denied" -> LocationPermissionStatus.DENIED
        else -> LocationPermissionStatus.PROMPT
    }

    private fun sensorClassName(kind: SensorKind): String = when (kind) {
        SensorKind.ACCELEROMETER -> "Accelerometer"
        SensorKind.LINEAR_ACCELERATION -> "LinearAccelerationSensor"
        SensorKind.GRAVITY -> "GravitySensor"
        SensorKind.GYROSCOPE -> "Gyroscope"
        SensorKind.MAGNETOMETER -> "Magnetometer"
        SensorKind.ABSOLUTE_ORIENTATION -> "AbsoluteOrientationSensor"
        SensorKind.RELATIVE_ORIENTATION -> "RelativeOrientationSensor"
        SensorKind.AMBIENT_LIGHT -> "AmbientLightSensor"
    }
}
