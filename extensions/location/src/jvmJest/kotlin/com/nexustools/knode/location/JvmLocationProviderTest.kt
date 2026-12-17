package com.nexustools.knode.location

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import java.io.File
import java.nio.file.Files

@JestSuite
val jvmLocationProviderSuite = jestSuite("JvmLocationProvider") {
    it("exercises JvmLocationProvider geolocation error reporting and host sensor probes") {
        val provider = createPlatformLocationProvider()
        expect(provider.backendId.startsWith("jvm-")).toBe(true)
        expect(provider.queryPermissionStatus()).toBe(LocationPermissionStatus.DENIED)

        var reqResult: LocationPermissionStatus? = null
        provider.requestPermission { reqResult = it }
        expect(reqResult).toBe(LocationPermissionStatus.DENIED)

        var posErr: GeolocationError? = null
        provider.queryCurrentPosition(
            options = GeolocationWatchOptions(),
            onSuccess = {},
            onError = { posErr = it }
        )
        expect(posErr?.code).toBe(GeolocationErrorCode.POSITION_UNAVAILABLE)

        var watchErr: GeolocationError? = null
        provider.startWatch(
            watchId = 1,
            options = GeolocationWatchOptions(),
            onSuccess = {},
            onError = { watchErr = it }
        )
        expect(watchErr?.code).toBe(GeolocationErrorCode.POSITION_UNAVAILABLE)
        provider.stopWatch(1)

        val motion = provider.readDeviceMotion()
        val ori = provider.readDeviceOrientation(absolute = false)
        expect(motion == null || motion.intervalMs >= 0.0).toBe(true)
        expect(ori == null || ori.alpha?.let { it >= 0.0 } != false).toBe(true)
    }

    it("reads Linux IIO sysfs sensor device directories cleanly") {
        val tempRoot = Files.createTempDirectory("jloc-iio").toFile()
        try {
            val jvmProvider = JvmLocationProvider()
            val dev0 = File(tempRoot, "iio:device0").apply { mkdirs() }
            File(dev0, "name").writeText("accel_3d")
            File(dev0, "in_accel_x_input").writeText("0.0")
            File(dev0, "in_accel_y_input").writeText("0.0")
            File(dev0, "in_accel_z_input").writeText("9.80665")
            File(dev0, "in_illuminance_input").writeText("250.0")
            File(dev0, "unrelated").writeText("ignored")

            val sensors = jvmProvider.readLinuxIioSensors(nowMs = 100.0, root = tempRoot)
            expect(sensors[SensorKind.ACCELEROMETER]?.values?.get(2)).toBe(9.80665)
            expect(sensors[SensorKind.AMBIENT_LIGHT]?.values?.get(0)).toBe(250.0)
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
