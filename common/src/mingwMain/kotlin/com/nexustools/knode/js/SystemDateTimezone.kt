@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.js

import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import platform.windows.FILETIME
import platform.windows.FileTimeToSystemTime
import platform.windows.GetTimeZoneInformation
import platform.windows.SYSTEMTIME
import platform.windows.SystemTimeToFileTime
import platform.windows.SystemTimeToTzSpecificLocalTime
import platform.windows.TIME_ZONE_INFORMATION
import platform.windows.TIME_ZONE_ID_INVALID

private const val WIN32_EPOCH_OFFSET_MS = 11_644_473_600_000L
private const val GREGORIAN_400Y_MS = 12_622_780_800_000L

internal actual fun nativeLocalTimezoneOffsetMillis(epochMillis: Long): Int = memScoped {
    // Map dates outside Win32 FILETIME range [1601..9999] into [1970..2370) via exact 400-year cycle.
    val mappedMs = if (epochMillis < -11_644_473_600_000L || epochMillis > 253_402_300_799_999L) {
        var m = epochMillis % GREGORIAN_400Y_MS
        if (m < 0L) m += GREGORIAN_400Y_MS
        m
    } else {
        epochMillis
    }
    val winTicks = (mappedMs + WIN32_EPOCH_OFFSET_MS) * 10_000L
    val utcFt = alloc<FILETIME>()
    utcFt.dwLowDateTime = (winTicks and 0xFFFF_FFFFL).toUInt()
    utcFt.dwHighDateTime = (winTicks ushr 32).toUInt()

    val utcSt = alloc<SYSTEMTIME>()
    val localSt = alloc<SYSTEMTIME>()
    val localFt = alloc<FILETIME>()
    if (FileTimeToSystemTime(utcFt.ptr, utcSt.ptr) != 0 &&
        SystemTimeToTzSpecificLocalTime(null, utcSt.ptr, localSt.ptr) != 0 &&
        SystemTimeToFileTime(localSt.ptr, localFt.ptr) != 0
    ) {
        val localTicks = (localFt.dwHighDateTime.toLong() shl 32) or (localFt.dwLowDateTime.toLong() and 0xFFFF_FFFFL)
        return@memScoped ((localTicks - winTicks) / 10_000L).toInt()
    }

    val tzi = alloc<TIME_ZONE_INFORMATION>()
    val id = GetTimeZoneInformation(tzi.ptr)
    if (id != TIME_ZONE_ID_INVALID) {
        return@memScoped -(tzi.Bias * 60_000)
    }
    0
}
