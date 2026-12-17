package com.nexustools.knode.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import com.nexustools.knode.mobile.android.KNodeAndroidRuntime
import com.nexustools.knode.location.DeviceMotionData
import com.nexustools.knode.location.DeviceOrientationData
import com.nexustools.knode.location.GeolocationCoords
import com.nexustools.knode.location.GeolocationError
import com.nexustools.knode.location.GeolocationErrorCode
import com.nexustools.knode.location.GeolocationPositionData
import com.nexustools.knode.location.GeolocationWatchOptions
import com.nexustools.knode.location.LocationPermissionStatus
import com.nexustools.knode.location.LocationProvider
import com.nexustools.knode.location.SensorKind
import com.nexustools.knode.location.SensorSample
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.asin

/**
 * Android (`androidMain`) [LocationProvider] backed by `android.location.LocationManager` and
 * `android.hardware.SensorManager`.
 */
internal class AndroidLocationProvider(
    private val contextProvider: () -> Context? = {
        KNodeAndroidRuntime.applicationContextOrNull()
    }
) : LocationProvider {
    override val backendId: String = "android-location-sensor"

    private val lock = Any()
    private val latestSamples = ConcurrentHashMap<SensorKind, SensorSample>()
    private val lastSensorTimestampsMs = LinkedHashMap<SensorKind, Double>()
    private val sensorIntervalsMs = LinkedHashMap<SensorKind, Double>()
    private val configuredIntervalsMs = LinkedHashMap<SensorKind, Double>()
    private val activeListeners = LinkedHashMap<SensorKind, SensorEventListener>()
    private val activeWatches = LinkedHashMap<Int, LocationListener>()

    private fun resolveContext(): Context? =
        contextProvider()?.let { it.applicationContext ?: it }

    override fun queryPermissionStatus(): LocationPermissionStatus {
        val ctx = resolveContext() ?: return LocationPermissionStatus.DENIED
        val fine = ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return if (fine || coarse) LocationPermissionStatus.GRANTED else LocationPermissionStatus.DENIED
    }

    override fun requestPermission(onComplete: (LocationPermissionStatus) -> Unit) {
        onComplete(queryPermissionStatus())
    }

    @SuppressLint("MissingPermission")
    override fun queryCurrentPosition(
        options: GeolocationWatchOptions,
        onSuccess: (GeolocationPositionData) -> Unit,
        onError: (GeolocationError) -> Unit
    ) {
        val ctx = resolveContext()
        if (ctx == null) {
            onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "Android Context is unavailable."))
            return
        }
        if (queryPermissionStatus() != LocationPermissionStatus.GRANTED) {
            onError(GeolocationError(GeolocationErrorCode.PERMISSION_DENIED, "Android location permission not granted."))
            return
        }
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        if (lm == null) {
            onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "Android LocationManager service is unavailable."))
            return
        }
        val providerName = selectBestProvider(lm, options.enableHighAccuracy)
        if (providerName == null) {
            onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "No enabled Android location provider is available."))
            return
        }

        val last = try {
            lm.getLastKnownLocation(providerName)
        } catch (_: SecurityException) {
            null
        }
        if (last != null && options.maximumAgeMs > 0L) {
            val age = System.currentTimeMillis() - last.time
            if (age in 0L..options.maximumAgeMs) {
                onSuccess(toPositionData(last))
                return
            }
        }

        var currentLocationHandled = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                lm.getCurrentLocation(providerName, null, ctx.mainExecutor) { loc ->
                    if (loc != null) {
                        onSuccess(toPositionData(loc))
                    } else if (last != null) {
                        onSuccess(toPositionData(last))
                    } else {
                        onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "Android getCurrentLocation returned null."))
                    }
                }
                currentLocationHandled = true
            } catch (e: SecurityException) {
                onError(GeolocationError(GeolocationErrorCode.PERMISSION_DENIED, e.message ?: "Android location permission denied."))
                return
            } catch (_: IllegalArgumentException) {
                currentLocationHandled = false
            }
        }
        if (currentLocationHandled) return

        if (last != null) {
            onSuccess(toPositionData(last))
            return
        }

        @Suppress("DEPRECATION")
        try {
            val singleListener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    removeUpdatesSafely(lm, this)
                    onSuccess(toPositionData(location))
                }
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                override fun onProviderEnabled(provider: String) {}
                override fun onProviderDisabled(provider: String) {}
            }
            lm.requestSingleUpdate(providerName, singleListener, Looper.getMainLooper())
        } catch (e: SecurityException) {
            onError(GeolocationError(GeolocationErrorCode.PERMISSION_DENIED, e.message ?: "Android location permission denied."))
        } catch (e: RuntimeException) {
            onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, e.message ?: "Failed requesting Android location."))
        }
    }

    @SuppressLint("MissingPermission")
    override fun startWatch(
        watchId: Int,
        options: GeolocationWatchOptions,
        onSuccess: (GeolocationPositionData) -> Unit,
        onError: (GeolocationError) -> Unit
    ) {
        val ctx = resolveContext()
        if (ctx == null) {
            onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "Android Context is unavailable."))
            return
        }
        if (queryPermissionStatus() != LocationPermissionStatus.GRANTED) {
            onError(GeolocationError(GeolocationErrorCode.PERMISSION_DENIED, "Android location permission not granted."))
            return
        }
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        if (lm == null) {
            onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "Android LocationManager service is unavailable."))
            return
        }
        val providerName = selectBestProvider(lm, options.enableHighAccuracy)
        if (providerName == null) {
            onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "No enabled Android location provider is available."))
            return
        }
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                onSuccess(toPositionData(location))
            }
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {
                onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "Location provider '$provider' disabled."))
            }
        }
        val previous = synchronized(lock) {
            activeWatches.put(watchId, listener)
        }
        if (previous != null) {
            removeUpdatesSafely(lm, previous)
        }
        try {
            lm.requestLocationUpdates(providerName, 1000L, 0f, listener, Looper.getMainLooper())
        } catch (e: SecurityException) {
            synchronized(lock) {
                if (activeWatches[watchId] === listener) activeWatches.remove(watchId)
            }
            onError(GeolocationError(GeolocationErrorCode.PERMISSION_DENIED, e.message ?: "Android location watch permission denied."))
        } catch (e: RuntimeException) {
            synchronized(lock) {
                if (activeWatches[watchId] === listener) activeWatches.remove(watchId)
            }
            onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, e.message ?: "Failed starting Android location watch."))
        }
    }

    @SuppressLint("MissingPermission")
    override fun stopWatch(watchId: Int) {
        val listener = synchronized(lock) { activeWatches.remove(watchId) } ?: return
        val ctx = resolveContext() ?: return
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        removeUpdatesSafely(lm, listener)
    }

    @SuppressLint("MissingPermission")
    private fun removeUpdatesSafely(lm: LocationManager, listener: LocationListener): Boolean = try {
        lm.removeUpdates(listener)
        true
    } catch (_: SecurityException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    }

    override fun isSensorSupported(kind: SensorKind): Boolean {
        val ctx = resolveContext() ?: return false
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return false
        return sm.getDefaultSensor(mapAndroidSensorType(kind)) != null
    }

    override fun startSensor(kind: SensorKind, frequencyHz: Double): GeolocationError? {
        val ctx = resolveContext()
            ?: return GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "Android Context is unavailable.")
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            ?: return GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "Android SensorManager is unavailable.")
        val sensor = sm.getDefaultSensor(mapAndroidSensorType(kind))
            ?: return GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "Sensor $kind is unavailable on this Android device.")

        val clampedHz = frequencyHz.coerceIn(1.0, 200.0)
        val periodUs = (1_000_000.0 / clampedHz).toInt()
        val listener = synchronized(lock) {
            if (kind in activeListeners) return null
            val created = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    val tsMs = event.timestamp / 1_000_000.0
                    synchronized(lock) {
                        val prevTs = lastSensorTimestampsMs[kind]
                        if (prevTs != null && tsMs > prevTs) {
                            sensorIntervalsMs[kind] = tsMs - prevTs
                        }
                        lastSensorTimestampsMs[kind] = tsMs
                    }
                    val values = when (kind) {
                        SensorKind.ABSOLUTE_ORIENTATION, SensorKind.RELATIVE_ORIENTATION -> {
                            val quat = FloatArray(4)
                            SensorManager.getQuaternionFromVector(quat, event.values)
                            // Android returns [w, x, y, z]; W3C OrientationSensor uses [x, y, z, w].
                            doubleArrayOf(
                                quat[1].toDouble(),
                                quat[2].toDouble(),
                                quat[3].toDouble(),
                                quat[0].toDouble()
                            )
                        }
                        SensorKind.AMBIENT_LIGHT -> doubleArrayOf(event.values.getOrElse(0) { 0f }.toDouble())
                        else -> doubleArrayOf(
                            event.values.getOrElse(0) { 0f }.toDouble(),
                            event.values.getOrElse(1) { 0f }.toDouble(),
                            event.values.getOrElse(2) { 0f }.toDouble()
                        )
                    }
                    latestSamples[kind] = SensorSample(kind, tsMs, values)
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
            }
            activeListeners[kind] = created
            configuredIntervalsMs[kind] = 1000.0 / clampedHz
            created
        }
        val registered = sm.registerListener(listener, sensor, periodUs)
        if (!registered) {
            synchronized(lock) {
                if (activeListeners[kind] === listener) {
                    activeListeners.remove(kind)
                    configuredIntervalsMs.remove(kind)
                }
            }
            return GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "Failed registering Android sensor $kind.")
        }
        return null
    }

    override fun stopSensor(kind: SensorKind) {
        val listener = synchronized(lock) {
            lastSensorTimestampsMs.remove(kind)
            sensorIntervalsMs.remove(kind)
            configuredIntervalsMs.remove(kind)
            activeListeners.remove(kind)
        } ?: return
        val ctx = resolveContext() ?: return
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        sm.unregisterListener(listener)
    }

    override fun readSensor(kind: SensorKind): SensorSample? = latestSamples[kind]

    override fun readDeviceOrientation(absolute: Boolean): DeviceOrientationData? {
        val sample = if (absolute) {
            latestSamples[SensorKind.ABSOLUTE_ORIENTATION]
        } else {
            latestSamples[SensorKind.RELATIVE_ORIENTATION] ?: latestSamples[SensorKind.ABSOLUTE_ORIENTATION]
        } ?: return null
        val q = sample.values
        if (q.size < 4) return null
        val x = q[0]
        val y = q[1]
        val z = q[2]
        val w = q[3]
        val radToDeg = 180.0 / PI
        val beta = atan2(2.0 * (w * x + y * z), 1.0 - 2.0 * (x * x + y * y)) * radToDeg
        val gamma = asin((2.0 * (w * y - z * x)).coerceIn(-1.0, 1.0)) * radToDeg
        val alpha = ((atan2(2.0 * (w * z + x * y), 1.0 - 2.0 * (y * y + z * z)) * radToDeg) + 360.0) % 360.0
        return DeviceOrientationData(alpha = alpha, beta = beta, gamma = gamma, absolute = absolute)
    }

    override fun readDeviceMotion(): DeviceMotionData? {
        val accelG = latestSamples[SensorKind.ACCELEROMETER]?.values
        val lin = latestSamples[SensorKind.LINEAR_ACCELERATION]?.values
        val gyro = latestSamples[SensorKind.GYROSCOPE]?.values
        if (accelG == null && lin == null && gyro == null) return null
        val intervalMs = synchronized(lock) {
            sensorIntervalsMs[SensorKind.ACCELEROMETER]
                ?: sensorIntervalsMs[SensorKind.LINEAR_ACCELERATION]
                ?: sensorIntervalsMs[SensorKind.GYROSCOPE]
                ?: configuredIntervalsMs[SensorKind.ACCELEROMETER]
                ?: configuredIntervalsMs[SensorKind.LINEAR_ACCELERATION]
                ?: configuredIntervalsMs[SensorKind.GYROSCOPE]
                ?: 0.0
        }
        val radToDeg = 180.0 / PI
        return DeviceMotionData(
            accelX = lin?.getOrNull(0),
            accelY = lin?.getOrNull(1),
            accelZ = lin?.getOrNull(2),
            accelWithGravityX = accelG?.getOrNull(0),
            accelWithGravityY = accelG?.getOrNull(1),
            accelWithGravityZ = accelG?.getOrNull(2),
            rotAlpha = gyro?.getOrNull(2)?.let { it * radToDeg },
            rotBeta = gyro?.getOrNull(0)?.let { it * radToDeg },
            rotGamma = gyro?.getOrNull(1)?.let { it * radToDeg },
            intervalMs = intervalMs
        )
    }

    private fun selectBestProvider(lm: LocationManager, highAccuracy: Boolean): String? {
        val order = if (highAccuracy) {
            listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        } else {
            listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        }
        for (p in order) {
            val enabled = try {
                lm.isProviderEnabled(p)
            } catch (_: SecurityException) {
                false
            } catch (_: IllegalArgumentException) {
                false
            }
            if (enabled) return p
        }
        return null
    }

    private fun mapAndroidSensorType(kind: SensorKind): Int = when (kind) {
        SensorKind.ACCELEROMETER -> Sensor.TYPE_ACCELEROMETER
        SensorKind.LINEAR_ACCELERATION -> Sensor.TYPE_LINEAR_ACCELERATION
        SensorKind.GRAVITY -> Sensor.TYPE_GRAVITY
        SensorKind.GYROSCOPE -> Sensor.TYPE_GYROSCOPE
        SensorKind.MAGNETOMETER -> Sensor.TYPE_MAGNETIC_FIELD
        SensorKind.ABSOLUTE_ORIENTATION -> Sensor.TYPE_ROTATION_VECTOR
        SensorKind.RELATIVE_ORIENTATION -> Sensor.TYPE_GAME_ROTATION_VECTOR
        SensorKind.AMBIENT_LIGHT -> Sensor.TYPE_LIGHT
    }

    private fun toPositionData(loc: Location): GeolocationPositionData = GeolocationPositionData(
        coords = GeolocationCoords(
            latitude = loc.latitude,
            longitude = loc.longitude,
            altitude = if (loc.hasAltitude()) loc.altitude else null,
            accuracy = if (loc.hasAccuracy()) loc.accuracy.toDouble() else 100.0,
            altitudeAccuracy = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && loc.hasVerticalAccuracy()) {
                loc.verticalAccuracyMeters.toDouble()
            } else null,
            heading = if (loc.hasBearing()) loc.bearing.toDouble() else null,
            speed = if (loc.hasSpeed()) loc.speed.toDouble() else null
        ),
        timestampEpochMs = loc.time
    )
}

internal actual fun createPlatformLocationProvider(): LocationProvider = AndroidLocationProvider()
