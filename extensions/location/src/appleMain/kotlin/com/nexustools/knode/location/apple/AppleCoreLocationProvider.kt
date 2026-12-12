@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.location.apple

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
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.useContents
import platform.CoreLocation.CLLocation
import platform.CoreLocation.CLLocationManager
import platform.CoreLocation.CLLocationManagerDelegateProtocol
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedAlways
import platform.CoreLocation.kCLAuthorizationStatusDenied
import platform.CoreLocation.kCLAuthorizationStatusNotDetermined
import platform.CoreLocation.kCLAuthorizationStatusRestricted
import platform.CoreLocation.kCLLocationAccuracyBest
import platform.CoreLocation.kCLLocationAccuracyHundredMeters
import platform.Foundation.NSError
import platform.Foundation.timeIntervalSince1970
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/**
 * Shared Apple (`macosMain` & `iosMain`) [LocationProvider] backed by `CoreLocation.CLLocationManager`.
 */
internal open class AppleCoreLocationProvider(
    override val backendId: String
) : LocationProvider {
    private data class PendingFix(
        val onSuccess: (GeolocationPositionData) -> Unit,
        val onError: (GeolocationError) -> Unit
    )

    private data class ActiveWatch(
        val id: Int,
        val onSuccess: (GeolocationPositionData) -> Unit,
        val onError: (GeolocationError) -> Unit
    )

    private val lock = KNodePlatformLock()
    private val pendingFixes = ArrayList<PendingFix>()
    private val pendingPermissionCallbacks = ArrayList<(LocationPermissionStatus) -> Unit>()
    private val activeWatches = LinkedHashMap<Int, ActiveWatch>()

    private var locationManager: CLLocationManager? = null
    private val delegate = LocationDelegate()

    override fun queryPermissionStatus(): LocationPermissionStatus {
        if (!CLLocationManager.locationServicesEnabled()) {
            return LocationPermissionStatus.DENIED
        }
        return mapAuthorizationStatus(CLLocationManager.authorizationStatus())
    }

    override fun requestPermission(onComplete: (LocationPermissionStatus) -> Unit) {
        val current = queryPermissionStatus()
        if (current != LocationPermissionStatus.PROMPT) {
            onComplete(current)
            return
        }
        lock.withLock {
            pendingPermissionCallbacks.add(onComplete)
        }
        dispatch_async(dispatch_get_main_queue()) {
            val mgr = ensureLocationManagerOnMain()
            requestPlatformAuthorization(mgr)
        }
    }

    override fun queryCurrentPosition(
        options: GeolocationWatchOptions,
        onSuccess: (GeolocationPositionData) -> Unit,
        onError: (GeolocationError) -> Unit
    ) {
        if (!CLLocationManager.locationServicesEnabled()) {
            onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "CoreLocation services are disabled on this Apple device."))
            return
        }
        val status = queryPermissionStatus()
        if (status == LocationPermissionStatus.DENIED) {
            onError(GeolocationError(GeolocationErrorCode.PERMISSION_DENIED, "CoreLocation authorization denied."))
            return
        }
        if (status == LocationPermissionStatus.PROMPT) {
            onError(GeolocationError(GeolocationErrorCode.PERMISSION_DENIED, "CoreLocation authorization has not been granted."))
            return
        }
        lock.withLock {
            pendingFixes.add(PendingFix(onSuccess, onError))
        }
        dispatch_async(dispatch_get_main_queue()) {
            val mgr = ensureLocationManagerOnMain()
            mgr.desiredAccuracy = if (options.enableHighAccuracy) {
                kCLLocationAccuracyBest
            } else {
                kCLLocationAccuracyHundredMeters
            }
            val cached = mgr.location
            if (cached != null && options.maximumAgeMs > 0L) {
                val data = toPositionData(cached)
                val ageMs = ((platform.Foundation.NSDate().timeIntervalSince1970 * 1000.0).toLong()) - data.timestampEpochMs
                if (ageMs in 0L..options.maximumAgeMs) {
                    val toNotify = lock.withLock {
                        val copy = pendingFixes.toList()
                        pendingFixes.clear()
                        copy
                    }
                    for (p in toNotify) p.onSuccess(data)
                    return@dispatch_async
                }
            }
            mgr.requestLocation()
        }
    }

    override fun startWatch(
        watchId: Int,
        options: GeolocationWatchOptions,
        onSuccess: (GeolocationPositionData) -> Unit,
        onError: (GeolocationError) -> Unit
    ) {
        if (!CLLocationManager.locationServicesEnabled()) {
            onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "CoreLocation services are disabled."))
            return
        }
        if (queryPermissionStatus() == LocationPermissionStatus.DENIED) {
            onError(GeolocationError(GeolocationErrorCode.PERMISSION_DENIED, "CoreLocation authorization denied."))
            return
        }
        lock.withLock {
            activeWatches[watchId] = ActiveWatch(watchId, onSuccess, onError)
        }
        dispatch_async(dispatch_get_main_queue()) {
            val mgr = ensureLocationManagerOnMain()
            mgr.desiredAccuracy = if (options.enableHighAccuracy) {
                kCLLocationAccuracyBest
            } else {
                kCLLocationAccuracyHundredMeters
            }
            mgr.startUpdatingLocation()
        }
    }

    override fun stopWatch(watchId: Int) {
        val emptyAfter = lock.withLock {
            activeWatches.remove(watchId)
            activeWatches.isEmpty()
        }
        if (emptyAfter) {
            dispatch_async(dispatch_get_main_queue()) {
                locationManager?.stopUpdatingLocation()
            }
        }
    }

    override fun isSensorSupported(kind: SensorKind): Boolean = false

    override fun readSensor(kind: SensorKind): SensorSample? = null

    override fun readDeviceOrientation(absolute: Boolean): DeviceOrientationData? = null

    override fun readDeviceMotion(): DeviceMotionData? = null

    protected open fun requestPlatformAuthorization(manager: CLLocationManager) {
        manager.requestAlwaysAuthorization()
    }

    private fun ensureLocationManagerOnMain(): CLLocationManager {
        locationManager?.let { return it }
        val mgr = CLLocationManager()
        mgr.delegate = delegate
        locationManager = mgr
        return mgr
    }

    private fun mapAuthorizationStatus(status: Int): LocationPermissionStatus = when (status) {
        kCLAuthorizationStatusAuthorizedAlways, 4 -> LocationPermissionStatus.GRANTED // 4 = AuthorizedWhenInUse
        kCLAuthorizationStatusDenied, kCLAuthorizationStatusRestricted -> LocationPermissionStatus.DENIED
        kCLAuthorizationStatusNotDetermined -> LocationPermissionStatus.PROMPT
        else -> LocationPermissionStatus.PROMPT
    }

    private fun toPositionData(loc: CLLocation): GeolocationPositionData {
        var lat = 0.0
        var lon = 0.0
        loc.coordinate.useContents {
            lat = latitude
            lon = longitude
        }
        val hAcc = loc.horizontalAccuracy.takeIf { it >= 0.0 } ?: 100.0
        val vAcc = loc.verticalAccuracy.takeIf { it >= 0.0 }
        val alt = if (vAcc != null) loc.altitude else null
        val heading = loc.course.takeIf { it >= 0.0 }
        val speed = loc.speed.takeIf { it >= 0.0 }
        val tsMs = (loc.timestamp.timeIntervalSince1970 * 1000.0).toLong()
        return GeolocationPositionData(
            coords = GeolocationCoords(
                latitude = lat,
                longitude = lon,
                altitude = alt,
                accuracy = hAcc,
                altitudeAccuracy = vAcc,
                heading = heading,
                speed = speed
            ),
            timestampEpochMs = tsMs
        )
    }

    private inner class LocationDelegate : NSObject(), CLLocationManagerDelegateProtocol {
        @ObjCSignatureOverride
        override fun locationManager(manager: CLLocationManager, didUpdateLocations: List<*>) {
            val latest = didUpdateLocations.lastOrNull() as? CLLocation ?: return
            val data = toPositionData(latest)
            val (fixes, watches) = lock.withLock {
                val f = pendingFixes.toList()
                pendingFixes.clear()
                f to activeWatches.values.toList()
            }
            for (p in fixes) p.onSuccess(data)
            for (w in watches) w.onSuccess(data)
        }

        @ObjCSignatureOverride
        override fun locationManager(manager: CLLocationManager, didFailWithError: NSError) {
            val code = when (didFailWithError.code) {
                1L -> GeolocationErrorCode.PERMISSION_DENIED // kCLErrorDenied
                else -> GeolocationErrorCode.POSITION_UNAVAILABLE
            }
            val err = GeolocationError(code, didFailWithError.localizedDescription)
            val (fixes, watches) = lock.withLock {
                val f = pendingFixes.toList()
                pendingFixes.clear()
                f to activeWatches.values.toList()
            }
            for (p in fixes) p.onError(err)
            for (w in watches) w.onError(err)
        }

        override fun locationManagerDidChangeAuthorization(manager: CLLocationManager) {
            val mapped = mapAuthorizationStatus(CLLocationManager.authorizationStatus())
            if (mapped == LocationPermissionStatus.PROMPT) return
            val cbs = lock.withLock {
                val copy = pendingPermissionCallbacks.toList()
                pendingPermissionCallbacks.clear()
                copy
            }
            for (cb in cbs) cb(mapped)
        }
    }
}
