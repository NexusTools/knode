@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.location.mingw

import com.nexustools.knode.location.GeolocationCoords
import com.nexustools.knode.location.GeolocationError
import com.nexustools.knode.location.GeolocationErrorCode
import com.nexustools.knode.location.GeolocationPositionData
import com.nexustools.knode.location.LocationPermissionStatus
import com.nexustools.knode.location.SensorKind
import com.nexustools.knode.location.SensorSample
import com.nexustools.knode.location.internal.platformCurrentEpochMs
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaque
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.DoubleVar
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.MemScope
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.value
import platform.windows.GetProcAddress
import platform.windows.HKEY
import platform.windows.HKEYVar
import platform.windows.HKEY_CURRENT_USER
import platform.windows.HRESULT
import platform.windows.LoadLibraryW
import platform.windows.ULONG

/**
 * Dynamic Win32 COM & Registry bindings for Windows Location API (`ILocation` / `ILatLongReport`),
 * Windows Sensor API (`ISensorManager` / `ISensorCollection` / `ISensor` / `ISensorDataReport`),
 * and CapabilityAccessManager location consent (`ConsentStore\location`).
 */
internal object WindowsLocationComBindings {
    private const val COINIT_MULTITHREADED: UInt = 0x0u
    private const val CLSCTX_ALL: UInt = 0x5u
    private const val KEY_READ: UInt = 0x20019u

    // LOCATION_REPORT_STATUS
    private const val REPORT_NOT_SUPPORTED = 0
    private const val REPORT_ERROR = 1
    private const val REPORT_ACCESS_DENIED = 2
    private const val REPORT_INITIALIZING = 3
    private const val REPORT_RUNNING = 4

    // SensorState
    private const val SENSOR_STATE_READY = 0
    private const val SENSOR_STATE_ACCESS_DENIED = 4

    private val lock = KNodePlatformLock()

    private var ole32Loaded = false
    private var fnCoInitializeEx: CPointer<CFunction<(COpaquePointer?, UInt) -> HRESULT>>? = null
    private var fnCoUninitialize: CPointer<CFunction<() -> Unit>>? = null
    private var fnCoCreateInstance: CPointer<
        CFunction<(COpaquePointer?, COpaquePointer?, UInt, COpaquePointer?, CPointer<COpaquePointerVar>?) -> HRESULT>
        >? = null

    private var advapiLoaded = false
    private var fnRegOpenKeyExW: CPointer<
        CFunction<(HKEY?, CPointer<UShortVar>?, UInt, UInt, CPointer<HKEYVar>?) -> Int>
        >? = null
    private var fnRegQueryValueExW: CPointer<
        CFunction<(HKEY?, CPointer<UShortVar>?, CPointer<UIntVar>?, CPointer<UIntVar>?, CPointer<ByteVar>?, CPointer<UIntVar>?) -> Int>
        >? = null
    private var fnRegCloseKey: CPointer<CFunction<(HKEY?) -> Int>>? = null

    private fun ensureOle32(): Boolean = lock.withLock {
        if (ole32Loaded) return@withLock fnCoInitializeEx != null && fnCoUninitialize != null && fnCoCreateInstance != null
        ole32Loaded = true
        val ole32 = LoadLibraryW("ole32.dll") ?: return@withLock false
        fnCoInitializeEx = GetProcAddress(ole32, "CoInitializeEx")?.reinterpret()
        fnCoUninitialize = GetProcAddress(ole32, "CoUninitialize")?.reinterpret()
        fnCoCreateInstance = GetProcAddress(ole32, "CoCreateInstance")?.reinterpret()
        fnCoInitializeEx != null && fnCoUninitialize != null && fnCoCreateInstance != null
    }

    private fun ensureAdvapi32(): Boolean = lock.withLock {
        if (advapiLoaded) return@withLock fnRegOpenKeyExW != null && fnRegQueryValueExW != null && fnRegCloseKey != null
        advapiLoaded = true
        val advapi = LoadLibraryW("advapi32.dll") ?: return@withLock false
        fnRegOpenKeyExW = GetProcAddress(advapi, "RegOpenKeyExW")?.reinterpret()
        fnRegQueryValueExW = GetProcAddress(advapi, "RegQueryValueExW")?.reinterpret()
        fnRegCloseKey = GetProcAddress(advapi, "RegCloseKey")?.reinterpret()
        fnRegOpenKeyExW != null && fnRegQueryValueExW != null && fnRegCloseKey != null
    }

    private inline fun <T> withComInitialized(block: () -> T): T? {
        if (!ensureOle32()) return null
        val (coInit, coUninit) = lock.withLock { fnCoInitializeEx to fnCoUninitialize }
        val initFn = coInit ?: return null
        val hr = initFn.invoke(null, COINIT_MULTITHREADED)
        // S_OK (0) or S_FALSE (1) incremented COM init count; RPC_E_CHANGED_MODE means existing apartment is active.
        val needsUninit = hr == 0 || hr == 1
        if (hr < 0 && hr != 0x80010106.toInt()) {
            return null
        }
        return try {
            block()
        } finally {
            if (needsUninit) {
                coUninit?.invoke()
            }
        }
    }

    fun queryLocationPermission(): LocationPermissionStatus {
        val consent = readLocationConsentRegistry()
        if (consent == LocationPermissionStatus.DENIED) return LocationPermissionStatus.DENIED
        return withComInitialized {
            memScoped {
                val locPtr = createLocationInstance() ?: return@memScoped consent ?: LocationPermissionStatus.PROMPT
                try {
                    val latLonIid = allocLatLongReportIid()
                    val statusVar = alloc<IntVar>()
                    val getStatusFn = vtableSlot(locPtr, 6)
                        ?.reinterpret<CFunction<(COpaquePointer?, COpaquePointer?, CPointer<IntVar>?) -> HRESULT>>()
                        ?: return@memScoped consent ?: LocationPermissionStatus.PROMPT
                    val hr = getStatusFn.invoke(locPtr, latLonIid, statusVar.ptr)
                    if (hr < 0) return@memScoped consent ?: LocationPermissionStatus.PROMPT
                    when (statusVar.value) {
                        REPORT_ACCESS_DENIED -> LocationPermissionStatus.DENIED
                        REPORT_RUNNING, REPORT_INITIALIZING -> LocationPermissionStatus.GRANTED
                        else -> consent ?: LocationPermissionStatus.PROMPT
                    }
                } finally {
                    release(locPtr)
                }
            }
        } ?: (consent ?: LocationPermissionStatus.PROMPT)
    }

    fun queryCurrentPosition(
        onSuccess: (GeolocationPositionData) -> Unit,
        onError: (GeolocationError) -> Unit
    ) {
        if (readLocationConsentRegistry() == LocationPermissionStatus.DENIED) {
            onError(GeolocationError(GeolocationErrorCode.PERMISSION_DENIED, "Windows location permission is denied."))
            return
        }
        var ran = false
        withComInitialized {
            ran = true
            memScoped {
                val locPtr = createLocationInstance()
                if (locPtr == null) {
                    onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "Windows ILocation COM service is unavailable."))
                    return@memScoped
                }
                try {
                    val latLonIid = allocLatLongReportIid()
                    val statusVar = alloc<IntVar>()
                    val getStatusFn = vtableSlot(locPtr, 6)
                        ?.reinterpret<CFunction<(COpaquePointer?, COpaquePointer?, CPointer<IntVar>?) -> HRESULT>>()
                    if (getStatusFn != null && getStatusFn.invoke(locPtr, latLonIid, statusVar.ptr) >= 0) {
                        when (statusVar.value) {
                            REPORT_ACCESS_DENIED -> {
                                onError(GeolocationError(GeolocationErrorCode.PERMISSION_DENIED, "Windows location access denied."))
                                return@memScoped
                            }
                            REPORT_NOT_SUPPORTED, REPORT_ERROR -> {
                                onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "Windows location hardware/service is unavailable."))
                                return@memScoped
                            }
                        }
                    }
                    val getReportFn = vtableSlot(locPtr, 5)
                        ?.reinterpret<CFunction<(COpaquePointer?, COpaquePointer?, CPointer<COpaquePointerVar>?) -> HRESULT>>()
                    if (getReportFn == null) {
                        onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "ILocation::GetReport vtable slot unavailable."))
                        return@memScoped
                    }
                    val outReport = alloc<COpaquePointerVar>()
                    outReport.value = null
                    val hr = getReportFn.invoke(locPtr, latLonIid, outReport.ptr)
                    val reportPtr = outReport.value
                    if (hr < 0 || reportPtr == null) {
                        onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "Windows ILocation::GetReport returned no position fix."))
                        return@memScoped
                    }
                    try {
                        val latVar = alloc<DoubleVar>()
                        val lonVar = alloc<DoubleVar>()
                        val errRadVar = alloc<DoubleVar>()
                        val altVar = alloc<DoubleVar>()
                        val altErrVar = alloc<DoubleVar>()

                        val getLat = vtableSlot(reportPtr, 6)?.reinterpret<CFunction<(COpaquePointer?, CPointer<DoubleVar>?) -> HRESULT>>()
                        val getLon = vtableSlot(reportPtr, 7)?.reinterpret<CFunction<(COpaquePointer?, CPointer<DoubleVar>?) -> HRESULT>>()
                        if (getLat == null || getLon == null || getLat.invoke(reportPtr, latVar.ptr) < 0 || getLon.invoke(reportPtr, lonVar.ptr) < 0) {
                            onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "Windows ILatLongReport coordinates unavailable."))
                            return@memScoped
                        }
                        val getErr = vtableSlot(reportPtr, 8)?.reinterpret<CFunction<(COpaquePointer?, CPointer<DoubleVar>?) -> HRESULT>>()
                        val getAlt = vtableSlot(reportPtr, 9)?.reinterpret<CFunction<(COpaquePointer?, CPointer<DoubleVar>?) -> HRESULT>>()
                        val getAltErr = vtableSlot(reportPtr, 10)?.reinterpret<CFunction<(COpaquePointer?, CPointer<DoubleVar>?) -> HRESULT>>()

                        val accuracy = if (getErr != null && getErr.invoke(reportPtr, errRadVar.ptr) >= 0 && errRadVar.value > 0.0) {
                            errRadVar.value
                        } else {
                            100.0
                        }
                        val altitude = if (getAlt != null && getAlt.invoke(reportPtr, altVar.ptr) >= 0 && !altVar.value.isNaN()) {
                            altVar.value
                        } else {
                            null
                        }
                        val altAcc = if (getAltErr != null && getAltErr.invoke(reportPtr, altErrVar.ptr) >= 0 && !altErrVar.value.isNaN()) {
                            altErrVar.value
                        } else {
                            null
                        }
                        onSuccess(
                            GeolocationPositionData(
                                coords = GeolocationCoords(
                                    latitude = latVar.value,
                                    longitude = lonVar.value,
                                    altitude = altitude,
                                    accuracy = accuracy,
                                    altitudeAccuracy = altAcc
                                ),
                                timestampEpochMs = platformCurrentEpochMs()
                            )
                        )
                    } finally {
                        release(reportPtr)
                    }
                } finally {
                    release(locPtr)
                }
            }
        }
        if (!ran) {
            onError(GeolocationError(GeolocationErrorCode.POSITION_UNAVAILABLE, "COM ole32.dll initialization failed."))
        }
    }

    fun isSensorAvailable(kind: SensorKind): Boolean {
        return withComInitialized {
            memScoped {
                val mgr = createSensorManagerInstance() ?: return@memScoped false
                try {
                    val typeGuid = allocSensorTypeGuid(kind) ?: return@memScoped false
                    val sensor = findFirstSensorByType(mgr, typeGuid) ?: return@memScoped false
                    try {
                        val stateVar = alloc<IntVar>()
                        val getState = vtableSlot(sensor, 7)?.reinterpret<CFunction<(COpaquePointer?, CPointer<IntVar>?) -> HRESULT>>()
                        if (getState != null && getState.invoke(sensor, stateVar.ptr) >= 0) {
                            stateVar.value == SENSOR_STATE_READY
                        } else {
                            true
                        }
                    } finally {
                        release(sensor)
                    }
                } finally {
                    release(mgr)
                }
            }
        } ?: false
    }

    fun isSensorPermitted(kind: SensorKind): Boolean {
        return withComInitialized {
            memScoped {
                val mgr = createSensorManagerInstance() ?: return@memScoped true
                try {
                    val typeGuid = allocSensorTypeGuid(kind) ?: return@memScoped true
                    val sensor = findFirstSensorByType(mgr, typeGuid) ?: return@memScoped true
                    try {
                        val stateVar = alloc<IntVar>()
                        val getState = vtableSlot(sensor, 7)?.reinterpret<CFunction<(COpaquePointer?, CPointer<IntVar>?) -> HRESULT>>()
                        if (getState != null && getState.invoke(sensor, stateVar.ptr) >= 0) {
                            stateVar.value != SENSOR_STATE_ACCESS_DENIED
                        } else {
                            true
                        }
                    } finally {
                        release(sensor)
                    }
                } finally {
                    release(mgr)
                }
            }
        } ?: true
    }

    fun readSensor(kind: SensorKind, timestampMs: Double): SensorSample? {
        return withComInitialized {
            memScoped {
                val mgr = createSensorManagerInstance() ?: return@memScoped null
                try {
                    val typeGuid = allocSensorTypeGuid(kind) ?: return@memScoped null
                    val sensor = findFirstSensorByType(mgr, typeGuid) ?: return@memScoped null
                    try {
                        val getData = vtableSlot(sensor, 8)
                            ?.reinterpret<CFunction<(COpaquePointer?, CPointer<COpaquePointerVar>?) -> HRESULT>>()
                            ?: return@memScoped null
                        val outReport = alloc<COpaquePointerVar>()
                        outReport.value = null
                        if (getData.invoke(sensor, outReport.ptr) < 0) return@memScoped null
                        val report = outReport.value ?: return@memScoped null
                        try {
                            extractSensorReport(report, kind, timestampMs)
                        } finally {
                            release(report)
                        }
                    } finally {
                        release(sensor)
                    }
                } finally {
                    release(mgr)
                }
            }
        }
    }

    fun readCoreSensors(timestampMs: Double): Map<SensorKind, SensorSample> {
        val kinds = listOf(
            SensorKind.ACCELEROMETER,
            SensorKind.GYROSCOPE,
            SensorKind.MAGNETOMETER,
            SensorKind.AMBIENT_LIGHT
        )
        return withComInitialized {
            memScoped {
                val mgr = createSensorManagerInstance() ?: return@memScoped emptyMap()
                val out = LinkedHashMap<SensorKind, SensorSample>()
                try {
                    for (kind in kinds) {
                        val typeGuid = allocSensorTypeGuid(kind) ?: continue
                        val sensor = findFirstSensorByType(mgr, typeGuid) ?: continue
                        try {
                            val getData = vtableSlot(sensor, 8)
                                ?.reinterpret<CFunction<(COpaquePointer?, CPointer<COpaquePointerVar>?) -> HRESULT>>()
                                ?: continue
                            val outReport = alloc<COpaquePointerVar>()
                            outReport.value = null
                            if (getData.invoke(sensor, outReport.ptr) < 0) continue
                            val report = outReport.value ?: continue
                            try {
                                extractSensorReport(report, kind, timestampMs)?.let { out[kind] = it }
                            } finally {
                                release(report)
                            }
                        } finally {
                            release(sensor)
                        }
                    }
                } finally {
                    release(mgr)
                }
                out
            }
        } ?: emptyMap()
    }

    private fun MemScope.extractSensorReport(
        report: COpaquePointer,
        kind: SensorKind,
        timestampMs: Double
    ): SensorSample? {
        val getValue = vtableSlot(report, 4)
            ?.reinterpret<CFunction<(COpaquePointer?, COpaquePointer?, COpaquePointer?) -> HRESULT>>()
            ?: return null
        return when (kind) {
            SensorKind.ACCELEROMETER -> {
                // SENSOR_DATA_TYPE_ACCELERATION_X_G / Y / Z: {3F8A69A2-07C5-4E48-A965-3CD797849A29}, pid 2,3,4
                val fmt = allocGuid(0x3F8A69A2u, 0x07C5u, 0x4E48u, 0xA9, 0x65, 0x3C, 0xD7, 0x97, 0x84, 0x9A, 0x29)
                val x = readPropDouble(report, getValue, fmt, 2u) ?: return null
                val y = readPropDouble(report, getValue, fmt, 3u) ?: return null
                val z = readPropDouble(report, getValue, fmt, 4u) ?: return null
                SensorSample(kind, timestampMs, doubleArrayOf(x * 9.80665, y * 9.80665, z * 9.80665))
            }
            SensorKind.GYROSCOPE -> {
                // SENSOR_DATA_TYPE_ANGULAR_VELOCITY_X_DEGREES_PER_SECOND: {3F8A69A2-07C5-4E48-A965-3CD797849A29}, pid 10,11,12
                val fmt = allocGuid(0x3F8A69A2u, 0x07C5u, 0x4E48u, 0xA9, 0x65, 0x3C, 0xD7, 0x97, 0x84, 0x9A, 0x29)
                val x = readPropDouble(report, getValue, fmt, 10u) ?: return null
                val y = readPropDouble(report, getValue, fmt, 11u) ?: return null
                val z = readPropDouble(report, getValue, fmt, 12u) ?: return null
                val degToRad = kotlin.math.PI / 180.0
                SensorSample(kind, timestampMs, doubleArrayOf(x * degToRad, y * degToRad, z * degToRad))
            }
            SensorKind.MAGNETOMETER -> {
                // SENSOR_DATA_TYPE_MAGNETIC_FIELD_STRENGTH_X_MILLIGAUSS: {1637D8A2-4248-4275-865D-558DE84AEDFD}, pid 19,20,21 (1 mG = 0.1 uT)
                val fmt = allocGuid(0x1637D8A2u, 0x4248u, 0x4275u, 0x86, 0x5D, 0x55, 0x8D, 0xE8, 0x4A, 0xED, 0xFD)
                val x = readPropDouble(report, getValue, fmt, 19u) ?: return null
                val y = readPropDouble(report, getValue, fmt, 20u) ?: return null
                val z = readPropDouble(report, getValue, fmt, 21u) ?: return null
                SensorSample(kind, timestampMs, doubleArrayOf(x * 0.1, y * 0.1, z * 0.1))
            }
            SensorKind.AMBIENT_LIGHT -> {
                // SENSOR_DATA_TYPE_LIGHT_LEVEL_LUX: {E4C77CE2-DCB7-46E9-8439-4FEC548833A6}, pid 2
                val fmt = allocGuid(0xE4C77CE2u, 0xDCB7u, 0x46E9u, 0x84, 0x39, 0x4F, 0xEC, 0x54, 0x88, 0x33, 0xA6)
                val lux = readPropDouble(report, getValue, fmt, 2u) ?: return null
                SensorSample(kind, timestampMs, doubleArrayOf(lux))
            }
            else -> null
        }
    }

    private fun MemScope.readPropDouble(
        report: COpaquePointer,
        getValue: CPointer<CFunction<(COpaquePointer?, COpaquePointer?, COpaquePointer?) -> HRESULT>>,
        fmtGuid: CPointer<ByteVar>,
        pid: UInt
    ): Double? {
        val pkey = allocArray<ByteVar>(20)
        for (i in 0 until 16) pkey[i] = fmtGuid[i]
        (pkey + 16)!!.reinterpret<UIntVar>().pointed.value = pid
        val pv = allocArray<ByteVar>(24)
        for (i in 0 until 24) pv[i] = 0
        if (getValue.invoke(report, pkey, pv) < 0) return null
        val vt = pv.reinterpret<UShortVar>().pointed.value.toInt()
        return when (vt) {
            4 -> (pv + 8)!!.reinterpret<FloatVar>().pointed.value.toDouble()
            5 -> (pv + 8)!!.reinterpret<DoubleVar>().pointed.value
            3 -> (pv + 8)!!.reinterpret<IntVar>().pointed.value.toDouble()
            19 -> (pv + 8)!!.reinterpret<UIntVar>().pointed.value.toDouble()
            else -> null
        }
    }

    private fun MemScope.findFirstSensorByType(mgr: COpaquePointer, typeGuid: CPointer<ByteVar>): COpaquePointer? {
        val getByType = vtableSlot(mgr, 4)
            ?.reinterpret<CFunction<(COpaquePointer?, COpaquePointer?, CPointer<COpaquePointerVar>?) -> HRESULT>>()
            ?: return null
        val outCol = alloc<COpaquePointerVar>()
        outCol.value = null
        if (getByType.invoke(mgr, typeGuid, outCol.ptr) < 0) return null
        val col = outCol.value ?: return null
        try {
            val getCount = vtableSlot(col, 4)
                ?.reinterpret<CFunction<(COpaquePointer?, CPointer<UIntVar>?) -> HRESULT>>()
                ?: return null
            val countVar = alloc<UIntVar>()
            countVar.value = 0u
            if (getCount.invoke(col, countVar.ptr) < 0 || countVar.value == 0u) return null
            val getAt = vtableSlot(col, 3)
                ?.reinterpret<CFunction<(COpaquePointer?, UInt, CPointer<COpaquePointerVar>?) -> HRESULT>>()
                ?: return null
            val outSensor = alloc<COpaquePointerVar>()
            outSensor.value = null
            if (getAt.invoke(col, 0u, outSensor.ptr) < 0) return null
            return outSensor.value
        } finally {
            release(col)
        }
    }

    private fun readLocationConsentRegistry(): LocationPermissionStatus? {
        if (!ensureAdvapi32()) return null
        return memScoped {
            val subKey = allocWideString("Software\\Microsoft\\Windows\\CurrentVersion\\CapabilityAccessManager\\ConsentStore\\location")
            val valName = allocWideString("Value")
            val hKeyVar = alloc<HKEYVar>()
            if (fnRegOpenKeyExW?.invoke(HKEY_CURRENT_USER, subKey, 0u, KEY_READ, hKeyVar.ptr) != 0) {
                return@memScoped null
            }
            val hKey = hKeyVar.value
            try {
                val buf = allocArray<ByteVar>(128)
                val sizeVar = alloc<UIntVar>()
                sizeVar.value = 128u
                val rc = fnRegQueryValueExW?.invoke(hKey, valName, null, null, buf, sizeVar.ptr) ?: -1
                if (rc != 0) return@memScoped null
                val str = readWideString(buf.reinterpret())
                when {
                    str.equals("Deny", ignoreCase = true) -> LocationPermissionStatus.DENIED
                    str.equals("Allow", ignoreCase = true) -> LocationPermissionStatus.GRANTED
                    else -> LocationPermissionStatus.PROMPT
                }
            } finally {
                fnRegCloseKey?.invoke(hKey)
            }
        }
    }

    private fun MemScope.createLocationInstance(): COpaquePointer? {
        val coCreate = fnCoCreateInstance ?: return null
        val clsid = allocGuid(0xE5B8E079u, 0xEE6Du, 0x4E33u, 0xA4, 0x38, 0xC8, 0x7F, 0x2E, 0x95, 0x92, 0x54)
        val iid = allocGuid(0xAB2ECE69u, 0x56D9u, 0x4F28u, 0xB5, 0x25, 0xDE, 0x1B, 0x0E, 0xE4, 0x42, 0x37)
        val out = alloc<COpaquePointerVar>()
        out.value = null
        val hr = coCreate(clsid, null, CLSCTX_ALL, iid, out.ptr)
        return if (hr >= 0) out.value else null
    }

    private fun MemScope.createSensorManagerInstance(): COpaquePointer? {
        val coCreate = fnCoCreateInstance ?: return null
        val clsid = allocGuid(0x77A1C827u, 0xFCD2u, 0x4689u, 0x89, 0x15, 0x9D, 0x61, 0x3C, 0xC5, 0xFA, 0x3E)
        val iid = allocGuid(0xBD77DB67u, 0x45A8u, 0x42DCu, 0x8D, 0x00, 0x6D, 0xCF, 0x15, 0xF8, 0x37, 0x7A)
        val out = alloc<COpaquePointerVar>()
        out.value = null
        val hr = coCreate(clsid, null, CLSCTX_ALL, iid, out.ptr)
        return if (hr >= 0) out.value else null
    }

    private fun MemScope.allocLatLongReportIid(): CPointer<ByteVar> =
        allocGuid(0x7FED806Du, 0x0EF8u, 0x4F07u, 0x80, 0xAC, 0x36, 0xA0, 0xBE, 0xAE, 0x31, 0x34)

    private fun MemScope.allocSensorTypeGuid(kind: SensorKind): CPointer<ByteVar>? = when (kind) {
        SensorKind.ACCELEROMETER ->
            allocGuid(0xC2FB0F5Fu, 0xE2D2u, 0x4C78u, 0xBC, 0xD0, 0x35, 0x2A, 0x95, 0x82, 0x81, 0x9D)
        SensorKind.GYROSCOPE ->
            allocGuid(0x09485F5Au, 0x759Eu, 0x42C2u, 0xBD, 0x4B, 0xA3, 0x49, 0xB7, 0x5C, 0x86, 0x43)
        SensorKind.MAGNETOMETER ->
            allocGuid(0x5DB0F470u, 0xD352u, 0x4251u, 0xBE, 0xF4, 0xF1, 0x23, 0x2F, 0xA6, 0x0E, 0xC5)
        SensorKind.AMBIENT_LIGHT ->
            allocGuid(0x97F115C8u, 0x599Au, 0x4153u, 0x88, 0x94, 0xDC, 0xA8, 0x26, 0x0C, 0xE1, 0x80)
        else -> null
    }

    private fun release(comPtr: COpaquePointer?) {
        if (comPtr == null) return
        val fn = vtableSlot(comPtr, 2)?.reinterpret<CFunction<(COpaquePointer?) -> ULONG>>() ?: return
        fn.invoke(comPtr)
    }

    private fun vtableSlot(comPtr: COpaquePointer, slotIndex: Int): COpaquePointer? {
        val vtable = comPtr.reinterpret<CPointerVar<CPointerVar<COpaque>>>().pointed.value ?: return null
        return (vtable + slotIndex)?.pointed?.value
    }

    private fun MemScope.allocWideString(value: String): CPointer<UShortVar> {
        val buf = allocArray<UShortVar>(value.length + 1)
        for (i in value.indices) {
            buf[i] = value[i].code.toUShort()
        }
        buf[value.length] = 0u
        return buf
    }

    private fun readWideString(ptr: CPointer<UShortVar>): String {
        val sb = StringBuilder()
        var i = 0
        while (i < 64) {
            val ch = ptr[i].toInt()
            if (ch == 0) break
            sb.append(Char(ch))
            i++
        }
        return sb.toString()
    }

    private fun MemScope.allocGuid(
        data1: UInt,
        data2: UShort,
        data3: UShort,
        b0: Int,
        b1: Int,
        b2: Int,
        b3: Int,
        b4: Int,
        b5: Int,
        b6: Int,
        b7: Int
    ): CPointer<ByteVar> {
        val dst = allocArray<ByteVar>(16)
        dst.reinterpret<UIntVar>().pointed.value = data1
        (dst + 4)!!.reinterpret<UShortVar>().pointed.value = data2
        (dst + 6)!!.reinterpret<UShortVar>().pointed.value = data3
        dst[8] = b0.toByte()
        dst[9] = b1.toByte()
        dst[10] = b2.toByte()
        dst[11] = b3.toByte()
        dst[12] = b4.toByte()
        dst[13] = b5.toByte()
        dst[14] = b6.toByte()
        dst[15] = b7.toByte()
        return dst
    }
}
