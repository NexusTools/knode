package com.nexustools.knode.location

import com.nexustools.knode.location.internal.platformCurrentEpochMs
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Thread-safe coordinator for geolocation fixes, watches, W3C Generic Sensor streams, and
 * device orientation/motion telemetry, supporting injectable providers and deterministic synthetic
 * overrides for tests.
 */
class LocationManager(
    initialProvider: LocationProvider = LocationProviderFactory.createDefaultProvider()
) {
    private data class WatchRegistration(
        val id: Int,
        val options: GeolocationWatchOptions,
        val onSuccess: (GeolocationPositionData) -> Unit,
        val onError: (GeolocationError) -> Unit
    )

    private val lock = KNodePlatformLock()
    private var provider: LocationProvider = initialProvider

    private var syntheticPermission: LocationPermissionStatus? = null
    private var syntheticPosition: GeolocationPositionData? = null
    private var syntheticPositionError: GeolocationError? = null
    private val syntheticSensors = LinkedHashMap<SensorKind, SensorSample>()
    private val syntheticSensorErrors = LinkedHashMap<SensorKind, GeolocationError>()
    private var syntheticOrientation: DeviceOrientationData? = null
    private var syntheticAbsoluteOrientation: DeviceOrientationData? = null
    private var syntheticMotion: DeviceMotionData? = null

    private var cachedLastPosition: GeolocationPositionData? = null
    private var nextWatchId: Int = 1
    private val watches = LinkedHashMap<Int, WatchRegistration>()
    private val activeSensorCounts = LinkedHashMap<SensorKind, Int>()

    private val positionListeners = ArrayList<(GeolocationPositionData) -> Unit>()
    private val orientationListeners = ArrayList<(DeviceOrientationData) -> Unit>()
    private val motionListeners = ArrayList<(DeviceMotionData) -> Unit>()

    fun activeProvider(): LocationProvider = lock.withLock { provider }

    fun setProvider(newProvider: LocationProvider) {
        val watchIds = lock.withLock {
            val ids = watches.keys.toList()
            provider = newProvider
            cachedLastPosition = null
            ids
        }
        for (id in watchIds) {
            // Re-register active watches onto the newly injected provider when no synthetic override is active.
            val reg = lock.withLock { watches[id] } ?: continue
            val hasSynthetic = lock.withLock { syntheticPosition != null || syntheticPositionError != null }
            if (!hasSynthetic) {
                newProvider.startWatch(id, reg.options, { pos ->
                    recordLastPosition(pos)
                    reg.onSuccess(pos)
                    notifyPositionListeners(pos)
                }, reg.onError)
            }
        }
    }

    fun resetProvider() {
        setProvider(LocationProviderFactory.createDefaultProvider())
    }

    fun setSyntheticPermission(status: LocationPermissionStatus?) {
        lock.withLock {
            syntheticPermission = status
        }
    }

    fun setSyntheticPosition(
        position: GeolocationPositionData?,
        notifyWatches: Boolean = true
    ) {
        val (activeWatches, listeners) = lock.withLock {
            syntheticPosition = position
            if (position != null) {
                syntheticPositionError = null
                cachedLastPosition = position
            }
            val watchesSnapshot = if (notifyWatches && position != null) watches.values.toList() else emptyList()
            val listenersSnapshot = if (notifyWatches && position != null) positionListeners.toList() else emptyList()
            watchesSnapshot to listenersSnapshot
        }
        if (position != null && notifyWatches) {
            for (w in activeWatches) {
                w.onSuccess(position)
            }
            for (l in listeners) {
                l(position)
            }
        }
    }

    fun setSyntheticPositionError(
        error: GeolocationError?,
        notifyWatches: Boolean = true
    ) {
        val activeWatches = lock.withLock {
            syntheticPositionError = error
            if (error != null) {
                syntheticPosition = null
            }
            if (notifyWatches && error != null) watches.values.toList() else emptyList()
        }
        if (error != null && notifyWatches) {
            for (w in activeWatches) {
                w.onError(error)
            }
        }
    }

    fun setSyntheticSensorSample(kind: SensorKind, sample: SensorSample?) {
        lock.withLock {
            if (sample == null) {
                syntheticSensors.remove(kind)
            } else {
                syntheticSensors[kind] = sample
                syntheticSensorErrors.remove(kind)
            }
        }
    }

    fun setSyntheticSensorError(kind: SensorKind, error: GeolocationError?) {
        lock.withLock {
            if (error == null) {
                syntheticSensorErrors.remove(kind)
            } else {
                syntheticSensorErrors[kind] = error
                syntheticSensors.remove(kind)
            }
        }
    }

    fun setSyntheticDeviceOrientation(
        orientation: DeviceOrientationData?,
        absolute: Boolean = orientation?.absolute ?: false
    ) {
        val normalized = orientation?.copy(absolute = absolute)
        val listeners = lock.withLock {
            if (absolute) {
                syntheticAbsoluteOrientation = normalized
            } else {
                syntheticOrientation = normalized
            }
            if (normalized != null) orientationListeners.toList() else emptyList()
        }
        if (normalized != null) {
            for (listener in listeners) {
                listener(normalized)
            }
        }
    }

    fun setSyntheticDeviceMotion(motion: DeviceMotionData?) {
        val listeners = lock.withLock {
            syntheticMotion = motion
            if (motion != null) motionListeners.toList() else emptyList()
        }
        if (motion != null) {
            for (listener in listeners) {
                listener(motion)
            }
        }
    }

    fun clearSyntheticOverrides() {
        lock.withLock {
            syntheticPermission = null
            syntheticPosition = null
            syntheticPositionError = null
            syntheticSensors.clear()
            syntheticSensorErrors.clear()
            syntheticOrientation = null
            syntheticAbsoluteOrientation = null
            syntheticMotion = null
            cachedLastPosition = null
        }
    }

    fun permissionStatus(): LocationPermissionStatus {
        val (syn, prov) = lock.withLock { syntheticPermission to provider }
        return syn ?: prov.queryPermissionStatus()
    }

    fun requestPermission(onComplete: (LocationPermissionStatus) -> Unit) {
        val (syn, prov) = lock.withLock { syntheticPermission to provider }
        if (syn != null) {
            onComplete(syn)
            return
        }
        prov.requestPermission(onComplete)
    }

    fun getCurrentPosition(
        options: GeolocationWatchOptions = GeolocationWatchOptions(),
        onSuccess: (GeolocationPositionData) -> Unit,
        onError: (GeolocationError) -> Unit
    ) {
        val (perm, synPos, synErr, cached, prov) = lock.withLock {
            PositionSnapshot(
                permission = syntheticPermission,
                syntheticPosition = syntheticPosition,
                syntheticError = syntheticPositionError,
                cachedPosition = cachedLastPosition,
                provider = provider
            )
        }
        if (perm == LocationPermissionStatus.DENIED) {
            onError(GeolocationError(GeolocationErrorCode.PERMISSION_DENIED, "Geolocation permission denied."))
            return
        }
        if (synErr != null) {
            onError(synErr)
            return
        }
        if (synPos != null) {
            recordLastPosition(synPos)
            onSuccess(synPos)
            return
        }
        if (options.maximumAgeMs > 0L && cached != null) {
            val ageMs = platformCurrentEpochMs() - cached.timestampEpochMs
            if (ageMs in 0L..options.maximumAgeMs) {
                onSuccess(cached)
                return
            }
        }
        if (options.timeoutMs <= 0L) {
            onError(GeolocationError(GeolocationErrorCode.TIMEOUT, "Geolocation request timed out immediately (timeout=0)."))
            return
        }
        prov.queryCurrentPosition(
            options = options,
            onSuccess = { pos ->
                recordLastPosition(pos)
                onSuccess(pos)
            },
            onError = onError
        )
    }

    fun watchPosition(
        options: GeolocationWatchOptions = GeolocationWatchOptions(),
        onSuccess: (GeolocationPositionData) -> Unit,
        onError: (GeolocationError) -> Unit
    ): Int {
        val (id, prov, hasSynthetic) = lock.withLock {
            val allocated = nextWatchId++
            watches[allocated] = WatchRegistration(allocated, options, onSuccess, onError)
            val syn = syntheticPosition != null || syntheticPositionError != null || syntheticPermission == LocationPermissionStatus.DENIED
            Triple(allocated, provider, syn)
        }
        getCurrentPosition(options, onSuccess, onError)
        if (!hasSynthetic) {
            prov.startWatch(
                watchId = id,
                options = options,
                onSuccess = { pos ->
                    val active = lock.withLock { id in watches }
                    if (active) {
                        recordLastPosition(pos)
                        onSuccess(pos)
                        notifyPositionListeners(pos)
                    }
                },
                onError = { err ->
                    val active = lock.withLock { id in watches }
                    if (active) {
                        onError(err)
                    }
                }
            )
        }
        return id
    }

    fun clearWatch(watchId: Int): Boolean {
        val (removed, prov) = lock.withLock {
            (watches.remove(watchId) != null) to provider
        }
        if (removed) {
            prov.stopWatch(watchId)
        }
        return removed
    }

    fun activeWatchCount(): Int = lock.withLock { watches.size }

    fun isSensorAvailable(kind: SensorKind): Boolean {
        val (hasSynSample, synErr, prov) = lock.withLock {
            Triple(kind in syntheticSensors, syntheticSensorErrors[kind], provider)
        }
        if (synErr != null) return false
        if (hasSynSample) return true
        return prov.isSensorSupported(kind)
    }

    fun isSensorPermitted(kind: SensorKind): Boolean {
        val (synPerm, synErr, hasSynSample, prov) = lock.withLock {
            Quad(syntheticPermission, syntheticSensorErrors[kind], kind in syntheticSensors, provider)
        }
        if (synErr?.code == GeolocationErrorCode.PERMISSION_DENIED) return false
        if (synPerm == LocationPermissionStatus.DENIED) return false
        if (hasSynSample) return true
        return prov.isSensorPermitted(kind)
    }

    fun startSensor(kind: SensorKind, frequencyHz: Double = 60.0): GeolocationError? {
        val (synPerm, synErr, synSample, prov) = lock.withLock {
            Quad(syntheticPermission, syntheticSensorErrors[kind], syntheticSensors[kind], provider)
        }
        if (synPerm == LocationPermissionStatus.DENIED) {
            return GeolocationError(GeolocationErrorCode.PERMISSION_DENIED, "Sensor permission denied for $kind.")
        }
        if (synErr != null) {
            return synErr
        }
        if (synSample != null) {
            lock.withLock {
                activeSensorCounts[kind] = (activeSensorCounts[kind] ?: 0) + 1
            }
            return null
        }
        val err = prov.startSensor(kind, frequencyHz)
        if (err == null) {
            lock.withLock {
                activeSensorCounts[kind] = (activeSensorCounts[kind] ?: 0) + 1
            }
        }
        return err
    }

    fun stopSensor(kind: SensorKind) {
        val (shouldStopProv, prov) = lock.withLock {
            val cur = activeSensorCounts[kind] ?: 0
            if (cur <= 1) {
                activeSensorCounts.remove(kind)
                true to provider
            } else {
                activeSensorCounts[kind] = cur - 1
                false to provider
            }
        }
        if (shouldStopProv) {
            prov.stopSensor(kind)
        }
    }

    fun sensorError(kind: SensorKind): GeolocationError? {
        val (synPerm, synErr, synSample, prov) = lock.withLock {
            Quad(syntheticPermission, syntheticSensorErrors[kind], syntheticSensors[kind], provider)
        }
        if (synPerm == LocationPermissionStatus.DENIED) {
            return GeolocationError(GeolocationErrorCode.PERMISSION_DENIED, "Sensor permission denied for $kind.")
        }
        if (synErr != null) return synErr
        if (synSample != null) return null
        if (!prov.isSensorPermitted(kind)) {
            return GeolocationError(GeolocationErrorCode.PERMISSION_DENIED, "Sensor permission denied for $kind on ${prov.backendId}.")
        }
        if (!prov.isSensorSupported(kind)) {
            return GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "Sensor $kind is unavailable on ${prov.backendId}.")
        }
        return null
    }

    fun readSensorSample(kind: SensorKind): SensorSample? {
        val (synPerm, synErr, synSample, prov) = lock.withLock {
            Quad(syntheticPermission, syntheticSensorErrors[kind], syntheticSensors[kind], provider)
        }
        if (synPerm == LocationPermissionStatus.DENIED || synErr != null) return null
        if (synSample != null) return synSample
        return prov.readSensor(kind)
    }

    fun readDeviceOrientation(absolute: Boolean = false): DeviceOrientationData? {
        val (synPerm, synOri, synAbsOri, prov) = lock.withLock {
            Quad(syntheticPermission, syntheticOrientation, syntheticAbsoluteOrientation, provider)
        }
        if (synPerm == LocationPermissionStatus.DENIED) return null
        if (absolute) {
            if (synAbsOri != null) return synAbsOri
        } else {
            if (synOri != null) return synOri
        }
        return prov.readDeviceOrientation(absolute)
    }

    fun readDeviceMotion(): DeviceMotionData? {
        val (synPerm, synMotion, prov) = lock.withLock {
            Triple(syntheticPermission, syntheticMotion, provider)
        }
        if (synPerm == LocationPermissionStatus.DENIED) return null
        if (synMotion != null) return synMotion
        return prov.readDeviceMotion()
    }

    fun addPositionListener(listener: (GeolocationPositionData) -> Unit) {
        lock.withLock {
            if (listener !in positionListeners) positionListeners.add(listener)
        }
    }

    fun removePositionListener(listener: (GeolocationPositionData) -> Unit) {
        lock.withLock { positionListeners.remove(listener) }
    }

    fun addOrientationListener(listener: (DeviceOrientationData) -> Unit) {
        lock.withLock {
            if (listener !in orientationListeners) orientationListeners.add(listener)
        }
    }

    fun removeOrientationListener(listener: (DeviceOrientationData) -> Unit) {
        lock.withLock { orientationListeners.remove(listener) }
    }

    fun addMotionListener(listener: (DeviceMotionData) -> Unit) {
        lock.withLock {
            if (listener !in motionListeners) motionListeners.add(listener)
        }
    }

    fun removeMotionListener(listener: (DeviceMotionData) -> Unit) {
        lock.withLock { motionListeners.remove(listener) }
    }

    private fun recordLastPosition(pos: GeolocationPositionData) {
        lock.withLock {
            cachedLastPosition = pos
        }
    }

    private fun notifyPositionListeners(pos: GeolocationPositionData) {
        val copy = lock.withLock { positionListeners.toList() }
        for (l in copy) {
            l(pos)
        }
    }

    private data class PositionSnapshot(
        val permission: LocationPermissionStatus?,
        val syntheticPosition: GeolocationPositionData?,
        val syntheticError: GeolocationError?,
        val cachedPosition: GeolocationPositionData?,
        val provider: LocationProvider
    )

    private data class Quad<A, B, C, D>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D
    )

    companion object {
        val shared: LocationManager by lazy { LocationManager() }
    }
}
