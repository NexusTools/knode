@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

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

@JsFun("() => typeof navigator !== 'undefined' && navigator !== null && typeof navigator.geolocation !== 'undefined' && navigator.geolocation !== null")
private external fun wasmHasGeolocation(): Boolean

@JsFun("(onState) => { " +
    "if (typeof navigator === 'undefined' || !navigator || !navigator.permissions || typeof navigator.permissions.query !== 'function') return false; " +
    "navigator.permissions.query({ name: 'geolocation' }).then(s => { onState(String(s.state || 'prompt')); s.onchange = () => onState(String(s.state || 'prompt')); }, () => {}); " +
    "return true; }")
private external fun wasmProbeGeoPermission(onState: (String) -> Unit): Boolean

@JsFun("(highAcc, timeoutMs, maxAgeMs, onOk, onErr) => { " +
    "if (typeof navigator === 'undefined' || !navigator || !navigator.geolocation) { onErr(2, 'Browser navigator.geolocation is unavailable.'); return; } " +
    "const opts = { enableHighAccuracy: highAcc, maximumAge: maxAgeMs }; " +
    "if (timeoutMs >= 0) opts.timeout = timeoutMs; " +
    "navigator.geolocation.getCurrentPosition(" +
    "  p => { const c = p.coords; onOk(c.latitude, c.longitude, c.altitude == null ? NaN : c.altitude, c.accuracy || 10.0, c.altitudeAccuracy == null ? NaN : c.altitudeAccuracy, c.heading == null ? NaN : c.heading, c.speed == null ? NaN : c.speed, p.timestamp || Date.now()); }, " +
    "  e => onErr(e && typeof e.code === 'number' ? e.code : 2, (e && e.message) ? String(e.message) : 'Geolocation error'), " +
    "  opts); " +
    "}")
private external fun wasmGetCurrentPosition(
    highAcc: Boolean,
    timeoutMs: Double,
    maxAgeMs: Double,
    onOk: (Double, Double, Double, Double, Double, Double, Double, Double) -> Unit,
    onErr: (Int, String) -> Unit
)

@JsFun("(highAcc, timeoutMs, maxAgeMs, onOk, onErr) => { " +
    "if (typeof navigator === 'undefined' || !navigator || !navigator.geolocation) return -1; " +
    "const opts = { enableHighAccuracy: highAcc, maximumAge: maxAgeMs }; " +
    "if (timeoutMs >= 0) opts.timeout = timeoutMs; " +
    "return navigator.geolocation.watchPosition(" +
    "  p => { const c = p.coords; onOk(c.latitude, c.longitude, c.altitude == null ? NaN : c.altitude, c.accuracy || 10.0, c.altitudeAccuracy == null ? NaN : c.altitudeAccuracy, c.heading == null ? NaN : c.heading, c.speed == null ? NaN : c.speed, p.timestamp || Date.now()); }, " +
    "  e => onErr(e && typeof e.code === 'number' ? e.code : 2, (e && e.message) ? String(e.message) : 'Geolocation error'), " +
    "  opts); " +
    "}")
private external fun wasmWatchPosition(
    highAcc: Boolean,
    timeoutMs: Double,
    maxAgeMs: Double,
    onOk: (Double, Double, Double, Double, Double, Double, Double, Double) -> Unit,
    onErr: (Int, String) -> Unit
): Int

@JsFun("(nativeId) => { if (typeof navigator !== 'undefined' && navigator && navigator.geolocation) navigator.geolocation.clearWatch(nativeId); }")
private external fun wasmClearWatch(nativeId: Int)

@JsFun("(className) => typeof globalThis !== 'undefined' && typeof globalThis[className] === 'function'")
private external fun wasmHasSensorClass(className: String): Boolean

@JsFun("(kindKey, className, freqHz, onErr) => { " +
    "if (typeof globalThis === 'undefined' || typeof globalThis[className] !== 'function') return false; " +
    "try { " +
    "  if (!globalThis.__knodeLocationSensors) globalThis.__knodeLocationSensors = {}; " +
    "  const s = new globalThis[className]({ frequency: freqHz }); " +
    "  s.onerror = (ev) => { const n = (ev && ev.error && ev.error.name) ? String(ev.error.name) : 'NotReadableError'; const m = (ev && ev.error && ev.error.message) ? String(ev.error.message) : n; onErr(n, m); }; " +
    "  s.start(); " +
    "  globalThis.__knodeLocationSensors[kindKey] = s; " +
    "  return true; " +
    "} catch (e) { onErr('NotReadableError', String(e)); return false; } " +
    "}")
private external fun wasmStartSensor(kindKey: String, className: String, freqHz: Double, onErr: (String, String) -> Unit): Boolean

@JsFun("(kindKey) => { " +
    "const map = typeof globalThis !== 'undefined' && globalThis.__knodeLocationSensors; " +
    "const s = map && map[kindKey]; " +
    "if (s) { try { s.stop(); } catch (_) {} delete map[kindKey]; } " +
    "}")
private external fun wasmStopSensor(kindKey: String)

@JsFun("(kindKey) => { " +
    "const map = typeof globalThis !== 'undefined' && globalThis.__knodeLocationSensors; " +
    "const s = map && map[kindKey]; " +
    "if (!s || !s.hasReading) return ''; " +
    "const ts = typeof s.timestamp === 'number' ? s.timestamp : 0; " +
    "if (s.quaternion) { const q = s.quaternion; return ts + '|' + q[0] + '|' + q[1] + '|' + q[2] + '|' + q[3]; } " +
    "if (typeof s.illuminance === 'number') { return ts + '|' + s.illuminance; } " +
    "return ts + '|' + (s.x || 0) + '|' + (s.y || 0) + '|' + (s.z || 0); " +
    "}")
private external fun wasmReadSensorEncoded(kindKey: String): String

@JsFun("(onOri, onAbsOri, onMot) => { " +
    "if (typeof window === 'undefined' || !window || typeof window.addEventListener !== 'function') return; " +
    "if (window.__knodeLocationOrientationHooked) return; " +
    "window.__knodeLocationOrientationHooked = true; " +
    "window.addEventListener('deviceorientation', e => { " +
    "  const fn = e.absolute ? onAbsOri : onOri; " +
    "  fn(e.alpha == null ? NaN : e.alpha, e.beta == null ? NaN : e.beta, e.gamma == null ? NaN : e.gamma, !!e.absolute); " +
    "}); " +
    "window.addEventListener('deviceorientationabsolute', e => { " +
    "  onAbsOri(e.alpha == null ? NaN : e.alpha, e.beta == null ? NaN : e.beta, e.gamma == null ? NaN : e.gamma, true); " +
    "}); " +
    "window.addEventListener('devicemotion', e => { " +
    "  const a = e.acceleration || {}; const ag = e.accelerationIncludingGravity || {}; const r = e.rotationRate || {}; " +
    "  onMot(a.x == null ? NaN : a.x, a.y == null ? NaN : a.y, a.z == null ? NaN : a.z, ag.x == null ? NaN : ag.x, ag.y == null ? NaN : ag.y, ag.z == null ? NaN : ag.z, r.alpha == null ? NaN : r.alpha, r.beta == null ? NaN : r.beta, r.gamma == null ? NaN : r.gamma, typeof e.interval === 'number' ? e.interval : 16.0); " +
    "}); " +
    "}")
private external fun wasmAttachOrientationListeners(
    onOri: (Double, Double, Double, Boolean) -> Unit,
    onAbsOri: (Double, Double, Double, Boolean) -> Unit,
    onMot: (Double, Double, Double, Double, Double, Double, Double, Double, Double, Double) -> Unit
)

internal actual object WebLocationBridge {
    private var cachedPermission: LocationPermissionStatus? = null
    private var permissionProbed = false
    private var listenersAttached = false
    private val browserWatchIds = LinkedHashMap<Int, Int>()
    private val sensorErrors = LinkedHashMap<SensorKind, GeolocationError>()
    private var latestOrientation: DeviceOrientationData? = null
    private var latestAbsoluteOrientation: DeviceOrientationData? = null
    private var latestMotion: DeviceMotionData? = null

    init {
        probePermission()
        ensureListeners()
    }

    private fun probePermission() {
        if (permissionProbed) return
        permissionProbed = true
        wasmProbeGeoPermission { state ->
            cachedPermission = when (state) {
                "granted" -> LocationPermissionStatus.GRANTED
                "denied" -> LocationPermissionStatus.DENIED
                else -> LocationPermissionStatus.PROMPT
            }
        }
    }

    private fun ensureListeners() {
        if (listenersAttached) return
        listenersAttached = true
        wasmAttachOrientationListeners(
            onOri = { a, b, g, abs ->
                latestOrientation = DeviceOrientationData(
                    alpha = a.takeIf { !it.isNaN() },
                    beta = b.takeIf { !it.isNaN() },
                    gamma = g.takeIf { !it.isNaN() },
                    absolute = abs
                )
            },
            onAbsOri = { a, b, g, _ ->
                latestAbsoluteOrientation = DeviceOrientationData(
                    alpha = a.takeIf { !it.isNaN() },
                    beta = b.takeIf { !it.isNaN() },
                    gamma = g.takeIf { !it.isNaN() },
                    absolute = true
                )
            },
            onMot = { ax, ay, az, agx, agy, agz, ra, rb, rg, interval ->
                latestMotion = DeviceMotionData(
                    accelX = ax.takeIf { !it.isNaN() },
                    accelY = ay.takeIf { !it.isNaN() },
                    accelZ = az.takeIf { !it.isNaN() },
                    accelWithGravityX = agx.takeIf { !it.isNaN() },
                    accelWithGravityY = agy.takeIf { !it.isNaN() },
                    accelWithGravityZ = agz.takeIf { !it.isNaN() },
                    rotAlpha = ra.takeIf { !it.isNaN() },
                    rotBeta = rb.takeIf { !it.isNaN() },
                    rotGamma = rg.takeIf { !it.isNaN() },
                    intervalMs = interval
                )
            }
        )
    }

    actual fun queryPermissionStatus(): LocationPermissionStatus {
        probePermission()
        if (!wasmHasGeolocation()) return LocationPermissionStatus.DENIED
        return cachedPermission ?: LocationPermissionStatus.PROMPT
    }

    actual fun requestPermission(onComplete: (LocationPermissionStatus) -> Unit) {
        val started = wasmProbeGeoPermission { state ->
            val mapped = when (state) {
                "granted" -> LocationPermissionStatus.GRANTED
                "denied" -> LocationPermissionStatus.DENIED
                else -> LocationPermissionStatus.PROMPT
            }
            cachedPermission = mapped
            onComplete(mapped)
        }
        if (!started) {
            onComplete(queryPermissionStatus())
        }
    }

    actual fun queryCurrentPosition(
        options: GeolocationWatchOptions,
        onSuccess: (GeolocationPositionData) -> Unit,
        onError: (GeolocationError) -> Unit
    ) {
        val timeout = if (options.timeoutMs == Long.MAX_VALUE) -1.0 else options.timeoutMs.toDouble()
        wasmGetCurrentPosition(
            options.enableHighAccuracy,
            timeout,
            options.maximumAgeMs.toDouble(),
            onOk = { lat, lon, alt, acc, altAcc, head, spd, ts ->
                onSuccess(
                    GeolocationPositionData(
                        coords = GeolocationCoords(
                            latitude = lat,
                            longitude = lon,
                            altitude = alt.takeIf { !it.isNaN() },
                            accuracy = acc,
                            altitudeAccuracy = altAcc.takeIf { !it.isNaN() },
                            heading = head.takeIf { !it.isNaN() },
                            speed = spd.takeIf { !it.isNaN() }
                        ),
                        timestampEpochMs = ts.toLong()
                    )
                )
            },
            onErr = { code, msg ->
                onError(GeolocationError(mapCode(code), msg))
            }
        )
    }

    actual fun startWatch(
        watchId: Int,
        options: GeolocationWatchOptions,
        onSuccess: (GeolocationPositionData) -> Unit,
        onError: (GeolocationError) -> Unit
    ) {
        val timeout = if (options.timeoutMs == Long.MAX_VALUE) -1.0 else options.timeoutMs.toDouble()
        val nativeId = wasmWatchPosition(
            options.enableHighAccuracy,
            timeout,
            options.maximumAgeMs.toDouble(),
            onOk = { lat, lon, alt, acc, altAcc, head, spd, ts ->
                onSuccess(
                    GeolocationPositionData(
                        coords = GeolocationCoords(
                            latitude = lat,
                            longitude = lon,
                            altitude = alt.takeIf { !it.isNaN() },
                            accuracy = acc,
                            altitudeAccuracy = altAcc.takeIf { !it.isNaN() },
                            heading = head.takeIf { !it.isNaN() },
                            speed = spd.takeIf { !it.isNaN() }
                        ),
                        timestampEpochMs = ts.toLong()
                    )
                )
            },
            onErr = { code, msg ->
                onError(GeolocationError(mapCode(code), msg))
            }
        )
        if (nativeId >= 0) {
            browserWatchIds[watchId] = nativeId
        }
    }

    actual fun stopWatch(watchId: Int) {
        val nativeId = browserWatchIds.remove(watchId) ?: return
        wasmClearWatch(nativeId)
    }

    actual fun isSensorSupported(kind: SensorKind): Boolean =
        wasmHasSensorClass(sensorClassName(kind))

    actual fun startSensor(kind: SensorKind, frequencyHz: Double): GeolocationError? {
        if (!isSensorSupported(kind)) {
            return GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "Web Sensor '${sensorClassName(kind)}' is unavailable.")
        }
        sensorErrors.remove(kind)
        val ok = wasmStartSensor(kind.name, sensorClassName(kind), frequencyHz) { errName, msg ->
            val code = if (errName == "NotAllowedError" || errName == "SecurityError") {
                GeolocationErrorCode.PERMISSION_DENIED
            } else {
                GeolocationErrorCode.POSITION_UNAVAILABLE
            }
            sensorErrors[kind] = GeolocationError(code, msg)
        }
        return if (ok) sensorErrors[kind] else (sensorErrors[kind] ?: GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "Failed starting ${sensorClassName(kind)}."))
    }

    actual fun stopSensor(kind: SensorKind) = wasmStopSensor(kind.name)

    actual fun readSensor(kind: SensorKind): SensorSample? {
        val encoded = wasmReadSensorEncoded(kind.name)
        if (encoded.isEmpty()) return null
        val parts = encoded.split('|')
        if (parts.size < 2) return null
        val ts = parts[0].toDoubleOrNull() ?: 0.0
        val vals = DoubleArray(parts.size - 1) { idx -> parts[idx + 1].toDoubleOrNull() ?: 0.0 }
        return SensorSample(kind, ts, vals)
    }

    actual fun readDeviceOrientation(absolute: Boolean): DeviceOrientationData? {
        ensureListeners()
        return if (absolute) latestAbsoluteOrientation else (latestOrientation ?: latestAbsoluteOrientation)
    }

    actual fun readDeviceMotion(): DeviceMotionData? {
        ensureListeners()
        return latestMotion
    }

    private fun mapCode(code: Int): GeolocationErrorCode = when (code) {
        1 -> GeolocationErrorCode.PERMISSION_DENIED
        3 -> GeolocationErrorCode.TIMEOUT
        else -> GeolocationErrorCode.POSITION_UNAVAILABLE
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
