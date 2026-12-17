package com.nexustools.knode.location

import com.nexustools.knode.location.internal.GeoClue2OutputParser
import com.nexustools.knode.location.internal.LinuxIioSysfsParser
import com.nexustools.knode.location.internal.platformCurrentEpochMs
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite

private class UnavailableTestLocationProvider : LocationProvider {
    override val backendId: String = "test-unavailable"
    var permission: LocationPermissionStatus = LocationPermissionStatus.PROMPT
    var activeWatchIds: MutableSet<Int> = LinkedHashSet()
    var startedSensors: MutableSet<SensorKind> = LinkedHashSet()

    override fun queryPermissionStatus(): LocationPermissionStatus = permission

    override fun requestPermission(onComplete: (LocationPermissionStatus) -> Unit) {
        onComplete(permission)
    }

    override fun queryCurrentPosition(
        options: GeolocationWatchOptions,
        onSuccess: (GeolocationPositionData) -> Unit,
        onError: (GeolocationError) -> Unit
    ) {
        if (permission == LocationPermissionStatus.DENIED) {
            onError(GeolocationError(GeolocationErrorCode.PERMISSION_DENIED, "Permission denied in test provider."))
        } else {
            onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "No GPS hardware present."))
        }
    }

    override fun startWatch(
        watchId: Int,
        options: GeolocationWatchOptions,
        onSuccess: (GeolocationPositionData) -> Unit,
        onError: (GeolocationError) -> Unit
    ) {
        activeWatchIds.add(watchId)
    }

    override fun stopWatch(watchId: Int) {
        activeWatchIds.remove(watchId)
    }

    override fun isSensorSupported(kind: SensorKind): Boolean = false

    override fun startSensor(kind: SensorKind, frequencyHz: Double): GeolocationError? {
        val err = super.startSensor(kind, frequencyHz)
        if (err == null) startedSensors.add(kind)
        return err
    }

    override fun stopSensor(kind: SensorKind) {
        startedSensors.remove(kind)
    }

    override fun readSensor(kind: SensorKind): SensorSample? = null

    override fun readDeviceOrientation(absolute: Boolean): DeviceOrientationData? = null

    override fun readDeviceMotion(): DeviceMotionData? = null
}

@JestSuite
val locationExtensionSuite: JestSuiteNode = jestSuite("LocationExtensionTest") {

    beforeEach {
        LocationManager.shared.clearSyntheticOverrides()
        LocationManager.shared.resetProvider()
    }

    afterEach {
        LocationManager.shared.clearSyntheticOverrides()
        LocationManager.shared.resetProvider()
    }

    it("supports geolocation getCurrentPosition, maximumAge cache, timeout=0, and error codes", timeoutMs = 15_000L) {
        val provider = UnavailableTestLocationProvider()
        val manager = LocationManager(provider)

        // Initially hardware is unavailable -> honest POSITION_UNAVAILABLE
        var initialErr: GeolocationError? = null
        manager.getCurrentPosition(
            onSuccess = { throw AssertionError("Unexpected success: $it") },
            onError = { initialErr = it }
        )
        expect(initialErr?.code).toEqual(GeolocationErrorCode.POSITION_UNAVAILABLE)

        // Synthetic position fix succeeds
        val now = platformCurrentEpochMs()
        val fix = GeolocationPositionData(
            coords = GeolocationCoords(
                latitude = 37.7749,
                longitude = -122.4194,
                altitude = 15.5,
                accuracy = 5.0,
                altitudeAccuracy = 2.0,
                heading = 90.0,
                speed = 1.25
            ),
            timestampEpochMs = now
        )
        manager.setSyntheticPosition(fix)

        var receivedFix: GeolocationPositionData? = null
        manager.getCurrentPosition(
            onSuccess = { receivedFix = it },
            onError = { throw AssertionError("Unexpected error: $it") }
        )
        expect(receivedFix).toEqual(fix)

        // Clear synthetic position and verify maximumAgeMs returns cached fix
        manager.setSyntheticPosition(null)
        var cachedFix: GeolocationPositionData? = null
        manager.getCurrentPosition(
            options = GeolocationWatchOptions(maximumAgeMs = 60_000L),
            onSuccess = { cachedFix = it },
            onError = { throw AssertionError("Expected cached fix, got $it") }
        )
        expect(cachedFix).toEqual(fix)

        // timeoutMs = 0 with maximumAgeMs = 0 returns TIMEOUT
        var timeoutErr: GeolocationError? = null
        manager.getCurrentPosition(
            options = GeolocationWatchOptions(timeoutMs = 0L, maximumAgeMs = 0L),
            onSuccess = { throw AssertionError("Expected timeout") },
            onError = { timeoutErr = it }
        )
        expect(timeoutErr?.code).toEqual(GeolocationErrorCode.TIMEOUT)

        // PERMISSION_DENIED overrides
        manager.setSyntheticPermission(LocationPermissionStatus.DENIED)
        expect(manager.permissionStatus()).toEqual(LocationPermissionStatus.DENIED)
        var permErr: GeolocationError? = null
        manager.getCurrentPosition(
            onSuccess = { throw AssertionError("Expected permission denied") },
            onError = { permErr = it }
        )
        expect(permErr?.code).toEqual(GeolocationErrorCode.PERMISSION_DENIED)
    }

    it("supports watchPosition updates, error callbacks, and clearWatch cleanup", timeoutMs = 15_000L) {
        val provider = UnavailableTestLocationProvider()
        val manager = LocationManager(provider)
        val now = platformCurrentEpochMs()

        val initialFix = GeolocationPositionData(GeolocationCoords(40.7128, -74.0060, accuracy = 8.0), now)
        manager.setSyntheticPosition(initialFix)

        val fixes = ArrayList<GeolocationPositionData>()
        val errors = ArrayList<GeolocationError>()
        val watchId = manager.watchPosition(
            options = GeolocationWatchOptions(enableHighAccuracy = true),
            onSuccess = { fixes.add(it) },
            onError = { errors.add(it) }
        )
        expect(watchId > 0).toBe(true)
        expect(manager.activeWatchCount()).toEqual(1)
        expect(fixes.size).toEqual(1)
        expect(fixes[0].coords.latitude).toEqual(40.7128)

        val secondFix = GeolocationPositionData(GeolocationCoords(40.7580, -73.9855, accuracy = 4.0), now + 100L)
        manager.setSyntheticPosition(secondFix)
        expect(fixes.size).toEqual(2)
        expect(fixes[1].coords.longitude).toEqual(-73.9855)

        manager.setSyntheticPositionError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "Lost GPS signal"))
        expect(errors.size).toEqual(1)
        expect(errors[0].code).toEqual(GeolocationErrorCode.POSITION_UNAVAILABLE)

        expect(manager.clearWatch(watchId)).toBe(true)
        expect(manager.clearWatch(watchId)).toBe(false)
        expect(manager.activeWatchCount()).toEqual(0)

        manager.setSyntheticPosition(GeolocationPositionData(GeolocationCoords(51.5074, -0.1278), now + 200L))
        expect(fixes.size).toEqual(2)
    }

    it("covers all 8 W3C Generic Sensor kinds and unavailable/denied sensor error handling", timeoutMs = 15_000L) {
        val provider = UnavailableTestLocationProvider()
        val manager = LocationManager(provider)

        // All 8 sensors report unavailable when hardware is absent
        for (kind in SensorKind.entries) {
            expect(manager.isSensorAvailable(kind)).toBe(false)
            expect(manager.readSensorSample(kind)).toBeNull()
            val startErr = manager.startSensor(kind)
            expect(startErr?.code).toEqual(GeolocationErrorCode.POSITION_UNAVAILABLE)
        }

        // Inject synthetic samples for all 8 sensor kinds
        val expectedSamples = mapOf(
            SensorKind.ACCELEROMETER to doubleArrayOf(0.1, 0.2, 9.81),
            SensorKind.LINEAR_ACCELERATION to doubleArrayOf(0.5, -0.25, 0.1),
            SensorKind.GRAVITY to doubleArrayOf(0.0, 0.0, 9.80665),
            SensorKind.GYROSCOPE to doubleArrayOf(0.01, -0.02, 0.03),
            SensorKind.MAGNETOMETER to doubleArrayOf(22.0, -5.0, -41.0),
            SensorKind.ABSOLUTE_ORIENTATION to doubleArrayOf(0.0, 0.0, 0.70710678, 0.70710678),
            SensorKind.RELATIVE_ORIENTATION to doubleArrayOf(0.1, 0.2, 0.3, 0.92736185),
            SensorKind.AMBIENT_LIGHT to doubleArrayOf(420.5)
        )
        for ((kind, vals) in expectedSamples) {
            manager.setSyntheticSensorSample(kind, SensorSample(kind, 1234.5, vals))
            expect(manager.isSensorAvailable(kind)).toBe(true)
            expect(manager.isSensorPermitted(kind)).toBe(true)
            expect(manager.startSensor(kind)).toBeNull()
            val read = manager.readSensorSample(kind)
            expect(read).toBeNotNull()
            expect(read!!.values.toList()).toEqual(vals.toList())
            manager.stopSensor(kind)
        }

        // Denied sensor error blocks access cleanly
        manager.setSyntheticSensorError(
            SensorKind.GYROSCOPE,
            GeolocationError(GeolocationErrorCode.PERMISSION_DENIED, "Gyroscope access denied")
        )
        expect(manager.isSensorAvailable(SensorKind.GYROSCOPE)).toBe(false)
        expect(manager.isSensorPermitted(SensorKind.GYROSCOPE)).toBe(false)
        expect(manager.startSensor(SensorKind.GYROSCOPE)?.code).toEqual(GeolocationErrorCode.PERMISSION_DENIED)
        expect(manager.readSensorSample(SensorKind.GYROSCOPE)).toBeNull()
    }

    it("tracks deviceorientation, deviceorientationabsolute, devicemotion, and LocationExtension facade", timeoutMs = 15_000L) {
        val ori = DeviceOrientationData(alpha = 180.0, beta = 15.0, gamma = -5.0, absolute = false)
        val absOri = DeviceOrientationData(alpha = 270.0, beta = 10.0, gamma = 2.0, absolute = true)
        val motion = DeviceMotionData(
            accelX = 0.2,
            accelY = -0.1,
            accelZ = 0.05,
            accelWithGravityX = 0.2,
            accelWithGravityY = -0.1,
            accelWithGravityZ = 9.85,
            rotAlpha = 1.5,
            rotBeta = -2.0,
            rotGamma = 0.5,
            intervalMs = 16.0
        )

        val seenOrientations = ArrayList<DeviceOrientationData>()
        val seenMotions = ArrayList<DeviceMotionData>()
        LocationExtension.manager.addOrientationListener { seenOrientations.add(it) }
        LocationExtension.manager.addMotionListener { seenMotions.add(it) }

        LocationExtension.manager.setSyntheticDeviceOrientation(ori, absolute = false)
        LocationExtension.manager.setSyntheticDeviceOrientation(absOri, absolute = true)
        LocationExtension.manager.setSyntheticDeviceMotion(motion)

        expect(LocationExtension.readDeviceOrientation(absolute = false)).toEqual(ori)
        expect(LocationExtension.readDeviceOrientation(absolute = true)).toEqual(absOri)
        expect(LocationExtension.readDeviceMotion()).toEqual(motion)
        expect(seenOrientations).toEqual(listOf(ori, absOri))
        expect(seenMotions).toEqual(listOf(motion))

        // Permission denial blocks orientation/motion reads
        LocationExtension.manager.setSyntheticPermission(LocationPermissionStatus.DENIED)
        expect(LocationExtension.readDeviceOrientation(absolute = false)).toBeNull()
        expect(LocationExtension.readDeviceMotion()).toBeNull()
    }

    it("parses Linux IIO sysfs sensor channels and GeoClue2 D-Bus outputs accurately", timeoutMs = 15_000L) {
        val iioDevices = listOf(
            LinuxIioSysfsParser.IioDeviceFiles(
                deviceName = "accel_3d",
                attributes = mapOf(
                    "in_accel_x_raw" to "0",
                    "in_accel_y_raw" to "0",
                    "in_accel_z_raw" to "1000",
                    "in_accel_scale" to "0.00980665"
                )
            ),
            LinuxIioSysfsParser.IioDeviceFiles(
                deviceName = "gyro_3d",
                attributes = mapOf(
                    "in_anglvel_x_raw" to "100",
                    "in_anglvel_y_raw" to "-50",
                    "in_anglvel_z_raw" to "25",
                    "in_anglvel_scale" to "0.001"
                )
            ),
            LinuxIioSysfsParser.IioDeviceFiles(
                deviceName = "magn_3d",
                attributes = mapOf(
                    "in_magn_x_raw" to "300",
                    "in_magn_y_raw" to "0",
                    "in_magn_z_raw" to "-400",
                    "in_magn_scale" to "0.001"
                )
            ),
            LinuxIioSysfsParser.IioDeviceFiles(
                deviceName = "acpi-als",
                attributes = mapOf(
                    "in_illuminance_input" to "315.25"
                )
            )
        )
        val parsed = LinuxIioSysfsParser.extractAllSensors(iioDevices, 42.0)
        expect(parsed.containsKey(SensorKind.ACCELEROMETER)).toBe(true)
        expect(parsed[SensorKind.ACCELEROMETER]!!.values[2]).toEqual(9.80665)
        expect(parsed[SensorKind.GYROSCOPE]!!.values[0]).toEqual(0.1)
        expect(parsed[SensorKind.MAGNETOMETER]!!.values[0]).toEqual(30.0)
        expect(parsed[SensorKind.AMBIENT_LIGHT]!!.values[0]).toEqual(315.25)
        expect(parsed.containsKey(SensorKind.GRAVITY)).toBe(true)
        expect(parsed.containsKey(SensorKind.LINEAR_ACCELERATION)).toBe(true)
        expect(parsed.containsKey(SensorKind.RELATIVE_ORIENTATION)).toBe(true)
        expect(parsed.containsKey(SensorKind.ABSOLUTE_ORIENTATION)).toBe(true)

        val derivedOri = LinuxIioSysfsParser.deriveDeviceOrientation(parsed, absolute = true)
        expect(derivedOri).toBeNotNull()
        val derivedMotion = LinuxIioSysfsParser.deriveDeviceMotion(parsed, intervalMs = 20.0)
        expect(derivedMotion).toBeNotNull()
        expect(derivedMotion!!.intervalMs).toEqual(20.0)

        // GeoClue2 D-Bus parser
        val clientOut = "(objectpath '/org/freedesktop/GeoClue2/Client/12',)"
        expect(GeoClue2OutputParser.extractObjectPath(clientOut)).toEqual("/org/freedesktop/GeoClue2/Client/12")

        val gdbusProps = """
            ({'Latitude': <47.6062>, 'Longitude': <-122.3321>, 'Accuracy': <25.0>, 'Altitude': <56.0>, 'Speed': <0.5>, 'Heading': <180.0>},)
        """.trimIndent()
        val geoPos = GeoClue2OutputParser.parseLocationProperties(gdbusProps, 1700000000000L)
        expect(geoPos).toBeNotNull()
        expect(geoPos!!.coords.latitude).toEqual(47.6062)
        expect(geoPos.coords.longitude).toEqual(-122.3321)
        expect(geoPos.coords.accuracy).toEqual(25.0)
        expect(geoPos.coords.altitude).toEqual(56.0)

        expect(
            GeoClue2OutputParser.classifyDBusError("Error: org.freedesktop.DBus.Error.AccessDenied: Geolocation disabled").code
        ).toEqual(GeolocationErrorCode.PERMISSION_DENIED)
        expect(
            GeoClue2OutputParser.classifyDBusError("Error: org.freedesktop.DBus.Error.ServiceUnknown").code
        ).toEqual(GeolocationErrorCode.POSITION_UNAVAILABLE)
    }

    it("exercises default platform LocationProvider without crashing on host", timeoutMs = 15_000L) {
        val defaultProv = createPlatformLocationProvider()
        expect(defaultProv.backendId.isNotBlank()).toBe(true)
        val perm = defaultProv.queryPermissionStatus()
        expect(perm in LocationPermissionStatus.entries).toBe(true)
        var finished = false
        defaultProv.queryCurrentPosition(
            options = GeolocationWatchOptions(timeoutMs = 500L),
            onSuccess = { finished = true },
            onError = { finished = true }
        )
        // Synchronous or async on host; verify probing sensors and continuous watch callbacks is safe
        var watchResultSeen = false
        defaultProv.startWatch(
            watchId = 999,
            options = GeolocationWatchOptions(timeoutMs = 500L),
            onSuccess = { watchResultSeen = true },
            onError = { watchResultSeen = true }
        )
        defaultProv.stopWatch(999)
        for (kind in SensorKind.entries) {
            val supported = defaultProv.isSensorSupported(kind)
            if (!supported) {
                expect(defaultProv.readSensor(kind)).toBeNull()
            }
        }
        @Suppress("UNUSED_VARIABLE")
        val ignore = finished || watchResultSeen
    }

    it("covers LocationManager watches, caching, ref-counted sensors, LocationExtension facade, SensorSample, and parser edge branches") {
        val sampleA = SensorSample(SensorKind.ACCELEROMETER, 10.0, doubleArrayOf(1.0, 2.0, 3.0))
        val sampleB = SensorSample(SensorKind.ACCELEROMETER, 10.0, doubleArrayOf(1.0, 2.0, 3.0))
        val sampleC = SensorSample(SensorKind.GYROSCOPE, 10.0, doubleArrayOf(1.0, 2.0, 3.0))
        expect(sampleA == sampleA).toBe(true)
        expect(sampleA.equals("bad")).toBe(false)
        expect(sampleA == sampleB).toBe(true)
        expect(sampleA == sampleC).toBe(false)
        expect(sampleA.hashCode()).toBe(sampleB.hashCode())

        val mockProv = object : LocationProvider {
            override val backendId: String = "mock-rich"
            var perm = LocationPermissionStatus.GRANTED
            var sensorPermitted = true
            var sensorSupported = true
            var watchPosCallback: ((GeolocationPositionData) -> Unit)? = null
            var watchErrCallback: ((GeolocationError) -> Unit)? = null
            override fun queryPermissionStatus(): LocationPermissionStatus = perm
            override fun requestPermission(onComplete: (LocationPermissionStatus) -> Unit) = onComplete(perm)
            override fun queryCurrentPosition(
                options: GeolocationWatchOptions,
                onSuccess: (GeolocationPositionData) -> Unit,
                onError: (GeolocationError) -> Unit
            ) {
                onSuccess(GeolocationPositionData(GeolocationCoords(1.0, 2.0, accuracy = 5.0), platformCurrentEpochMs()))
            }
            override fun startWatch(
                watchId: Int,
                options: GeolocationWatchOptions,
                onSuccess: (GeolocationPositionData) -> Unit,
                onError: (GeolocationError) -> Unit
            ) {
                watchPosCallback = onSuccess
                watchErrCallback = onError
            }
            override fun stopWatch(watchId: Int) {
                watchPosCallback = null
                watchErrCallback = null
            }
            override fun isSensorSupported(kind: SensorKind): Boolean = sensorSupported
            override fun isSensorPermitted(kind: SensorKind): Boolean = sensorPermitted
            override fun readSensor(kind: SensorKind): SensorSample? = sampleA
            override fun readDeviceOrientation(absolute: Boolean): DeviceOrientationData? =
                DeviceOrientationData(10.0, 20.0, 30.0, absolute)
            override fun readDeviceMotion(): DeviceMotionData? = DeviceMotionData(
                accelX = null,
                accelY = null,
                accelZ = null,
                accelWithGravityX = null,
                accelWithGravityY = null,
                accelWithGravityZ = null,
                rotAlpha = null,
                rotBeta = null,
                rotGamma = null,
                intervalMs = 16.0
            )
        }

        // Test default LocationProvider startSensor branches
        mockProv.sensorPermitted = false
        expect(mockProv.startSensor(SensorKind.ACCELEROMETER)?.code).toBe(GeolocationErrorCode.PERMISSION_DENIED)
        mockProv.sensorPermitted = true
        mockProv.sensorSupported = false
        expect(mockProv.startSensor(SensorKind.ACCELEROMETER)?.code).toBe(GeolocationErrorCode.POSITION_UNAVAILABLE)
        mockProv.sensorSupported = true
        expect(mockProv.startSensor(SensorKind.ACCELEROMETER)).toBeNull()
        mockProv.stopSensor(SensorKind.ACCELEROMETER)

        // LocationExtension + LocationManager watches, caching, timeout, listeners, and ref-counted sensors
        LocationExtension.manager.setProvider(mockProv)
        expect(LocationExtension.permissionStatus()).toBe(LocationPermissionStatus.GRANTED)
        var reqPerm: LocationPermissionStatus? = null
        LocationExtension.requestPermission { reqPerm = it }
        expect(reqPerm).toBe(LocationPermissionStatus.GRANTED)

        val listenedPositions = mutableListOf<GeolocationPositionData>()
        val posListener: (GeolocationPositionData) -> Unit = { listenedPositions.add(it) }
        LocationExtension.manager.addPositionListener(posListener)

        var immediateTimeoutErr: GeolocationError? = null
        LocationExtension.getCurrentPosition(
            options = GeolocationWatchOptions(timeoutMs = 0L),
            onSuccess = {},
            onError = { immediateTimeoutErr = it }
        )
        expect(immediateTimeoutErr?.code).toBe(GeolocationErrorCode.TIMEOUT)

        // Warm cached position via watchPosition and verify maximumAgeMs hits cache
        val watchResults = mutableListOf<GeolocationPositionData>()
        val watchErrors = mutableListOf<GeolocationError>()
        val wId = LocationExtension.watchPosition(
            options = GeolocationWatchOptions(),
            onSuccess = { watchResults.add(it) },
            onError = { watchErrors.add(it) }
        )
        expect(LocationExtension.manager.activeWatchCount()).toBe(1)
        mockProv.watchPosCallback?.invoke(
            GeolocationPositionData(GeolocationCoords(3.0, 4.0, accuracy = 2.0), platformCurrentEpochMs())
        )
        mockProv.watchErrCallback?.invoke(GeolocationError(GeolocationErrorCode.TIMEOUT, "w-timeout"))
        expect(watchErrors.size).toBe(1)
        expect(listenedPositions.size).toBe(1)

        var cachedHit: GeolocationPositionData? = null
        LocationExtension.getCurrentPosition(
            options = GeolocationWatchOptions(maximumAgeMs = 60_000L),
            onSuccess = { cachedHit = it },
            onError = {}
        )
        expect(cachedHit?.coords?.latitude).toBe(3.0)

        // setProvider transfers active watches cleanly
        LocationExtension.manager.setProvider(mockProv)
        LocationExtension.manager.setSyntheticPosition(
            GeolocationPositionData(GeolocationCoords(5.0, 6.0, accuracy = 1.0), 100L),
            notifyWatches = false
        )
        LocationExtension.manager.setSyntheticPosition(null, notifyWatches = false)
        LocationExtension.manager.setSyntheticPositionError(
            GeolocationError(GeolocationErrorCode.TIMEOUT, "syn-err"),
            notifyWatches = true
        )
        LocationExtension.manager.setSyntheticPositionError(null, notifyWatches = false)
        expect(LocationExtension.clearWatch(wId)).toBe(true)
        expect(LocationExtension.clearWatch(wId)).toBe(false)
        LocationExtension.manager.removePositionListener(posListener)

        // Sensor start/stop refcounting + sensorError + clear single synthetic override
        expect(LocationExtension.startSensor(SensorKind.ACCELEROMETER)).toBeNull()
        expect(LocationExtension.startSensor(SensorKind.ACCELEROMETER)).toBeNull()
        LocationExtension.stopSensor(SensorKind.ACCELEROMETER)
        LocationExtension.stopSensor(SensorKind.ACCELEROMETER)
        LocationExtension.manager.setSyntheticSensorSample(SensorKind.GYROSCOPE, sampleC)
        expect(LocationExtension.manager.isSensorPermitted(SensorKind.GYROSCOPE)).toBe(true)
        expect(LocationExtension.manager.sensorError(SensorKind.GYROSCOPE)).toBeNull()
        LocationExtension.manager.setSyntheticSensorSample(SensorKind.GYROSCOPE, null)
        LocationExtension.manager.setSyntheticSensorError(
            SensorKind.GYROSCOPE,
            GeolocationError(GeolocationErrorCode.PERMISSION_DENIED, "denied")
        )
        expect(LocationExtension.manager.isSensorPermitted(SensorKind.GYROSCOPE)).toBe(false)
        expect(LocationExtension.manager.sensorError(SensorKind.GYROSCOPE)?.code)
            .toBe(GeolocationErrorCode.PERMISSION_DENIED)
        LocationExtension.manager.setSyntheticSensorError(SensorKind.GYROSCOPE, null)
        LocationExtension.manager.resetProvider()

        // LinuxIioSysfsParser extra branches: gravity, linear_accel, input, offset, quaternion, relative fallback, degenerate
        val richIio = LinuxIioSysfsParser.extractAllSensors(
            listOf(
                LinuxIioSysfsParser.IioDeviceFiles(
                    deviceName = "dev_rotation",
                    attributes = mapOf(
                        "in_rot_quaternion_raw" to "0 0 0 1",
                        "in_gravity_x_input" to "0.0",
                        "in_gravity_y_input" to "0.0",
                        "in_gravity_z_input" to "9.8",
                        "in_linear_accel_x_raw" to "10",
                        "in_linear_accel_x_offset" to "-10",
                        "in_linear_accel_y_input" to "0.1",
                        "in_linear_accel_z_input" to "0.2",
                        "in_illuminance0_input" to "120.5"
                    )
                ),
                LinuxIioSysfsParser.IioDeviceFiles(
                    deviceName = "abs_rot_raw_zero",
                    attributes = mapOf(
                        "in_rot_from_north_magnetic_tilt_comp_raw" to "0 0 0 0",
                        "in_illuminance0_raw" to "50",
                        "in_illuminance0_scale" to "2.0"
                    )
                )
            ),
            timestampMs = 500.0
        )
        expect(richIio[SensorKind.GRAVITY]?.values?.get(2)).toBe(9.8)
        expect(richIio[SensorKind.RELATIVE_ORIENTATION] != null).toBe(true)
        expect(richIio[SensorKind.AMBIENT_LIGHT]?.values?.get(0)).toBe(120.5)
        expect(LinuxIioSysfsParser.deriveDeviceOrientation(richIio, absolute = false)).toBeNotNull()
        expect(LinuxIioSysfsParser.deriveDeviceOrientation(richIio, absolute = true)).toBeNull()
        expect(LinuxIioSysfsParser.deriveDeviceMotion(emptyMap())).toBeNull()

        // GeoClue2 flat format, missing Latitude, timeout, and empty errors
        val flatPos = GeoClue2OutputParser.parseLocationProperties(
            "Latitude = 12.34 Longitude = 56.78 Accuracy = 0.0 Altitude = -2e10 Speed = -1.0 Heading = -1.0",
            999L
        )!!
        expect(flatPos.coords.latitude).toBe(12.34)
        expect(flatPos.coords.accuracy).toBe(100.0)
        expect(flatPos.coords.altitude).toBeNull()
        expect(flatPos.coords.speed).toBeNull()
        expect(GeoClue2OutputParser.parseLocationProperties("Latitude = 10.0", 0L)).toBeNull()
        expect(GeoClue2OutputParser.classifyDBusError("Operation timed out").code)
            .toBe(GeolocationErrorCode.TIMEOUT)
        expect(GeoClue2OutputParser.classifyDBusError("").code)
            .toBe(GeolocationErrorCode.POSITION_UNAVAILABLE)
    }
}
