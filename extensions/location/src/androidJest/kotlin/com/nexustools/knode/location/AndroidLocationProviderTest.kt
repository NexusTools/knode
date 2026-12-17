package com.nexustools.knode.location

import android.content.ContextWrapper
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val androidLocationProviderSuite = jestSuite("AndroidLocationProvider") {
    it("exercises AndroidLocationProvider null-context, default-stub-context, permission, watch, and sensor fallbacks") {
        val noContextProvider = AndroidLocationProvider(contextProvider = { null })
        expect(noContextProvider.backendId).toBe("android-location-sensor")
        expect(noContextProvider.queryPermissionStatus()).toBe(LocationPermissionStatus.DENIED)

        var permCallback: LocationPermissionStatus? = null
        noContextProvider.requestPermission { permCallback = it }
        expect(permCallback).toBe(LocationPermissionStatus.DENIED)

        var posErr: GeolocationError? = null
        noContextProvider.queryCurrentPosition(
            options = GeolocationWatchOptions(),
            onSuccess = {},
            onError = { posErr = it }
        )
        expect(posErr?.code).toBe(GeolocationErrorCode.POSITION_UNAVAILABLE)

        var watchErr: GeolocationError? = null
        noContextProvider.startWatch(
            watchId = 42,
            options = GeolocationWatchOptions(),
            onSuccess = {},
            onError = { watchErr = it }
        )
        expect(watchErr?.code).toBe(GeolocationErrorCode.POSITION_UNAVAILABLE)
        noContextProvider.stopWatch(42)

        expect(noContextProvider.isSensorSupported(SensorKind.ACCELEROMETER)).toBe(false)
        expect(noContextProvider.startSensor(SensorKind.ACCELEROMETER)?.code)
            .toBe(GeolocationErrorCode.POSITION_UNAVAILABLE)
        noContextProvider.stopSensor(SensorKind.ACCELEROMETER)
        expect(noContextProvider.readSensor(SensorKind.ACCELEROMETER)).toBeNull()
        expect(noContextProvider.readDeviceOrientation(absolute = false)).toBeNull()
        expect(noContextProvider.readDeviceMotion()).toBeNull()

        // Stub Android Context (checkSelfPermission default-returns 0 == PERMISSION_GRANTED; getSystemService returns null)
        val stubContextProvider = AndroidLocationProvider(contextProvider = { ContextWrapper(null) })
        expect(stubContextProvider.queryPermissionStatus()).toBe(LocationPermissionStatus.GRANTED)
        expect(stubContextProvider.isSensorSupported(SensorKind.GYROSCOPE)).toBe(false)
        expect(stubContextProvider.startSensor(SensorKind.GYROSCOPE)?.code)
            .toBe(GeolocationErrorCode.POSITION_UNAVAILABLE)

        var stubPosErr: GeolocationError? = null
        stubContextProvider.queryCurrentPosition(
            options = GeolocationWatchOptions(enableHighAccuracy = true),
            onSuccess = {},
            onError = { stubPosErr = it }
        )
        expect(stubPosErr?.code).toBe(GeolocationErrorCode.POSITION_UNAVAILABLE)

        val defaultProv = createPlatformLocationProvider()
        expect(defaultProv.backendId).toBe("android-location-sensor")
    }
}
