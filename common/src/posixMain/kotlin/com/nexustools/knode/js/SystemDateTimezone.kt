@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.js

import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.posix.localtime_r
import platform.posix.time_tVar
import platform.posix.tm
import platform.posix.tzset

private const val GREGORIAN_400Y_SEC = 12_622_780_800L

internal actual fun nativeLocalTimezoneOffsetMillis(epochMillis: Long): Int = memScoped {
    tzset()
    var epochSec = epochMillis / 1000L
    if (epochMillis < 0L && epochMillis % 1000L != 0L) {
        epochSec--
    }
    // Keep within safe 32/64-bit POSIX time_t range [1970..2370) if outside [1900..2100]
    val mappedSec = if (epochSec < -2_208_988_800L || epochSec > 4_102_444_800L) {
        var m = epochSec % GREGORIAN_400Y_SEC
        if (m < 0L) m += GREGORIAN_400Y_SEC
        m
    } else {
        epochSec
    }
    val t = alloc<time_tVar>()
    t.value = mappedSec.convert()
    val localTm = alloc<tm>()
    val result = localtime_r(t.ptr, localTm.ptr) ?: return@memScoped 0
    val localDays = EcmaDateMath.daysFromCivil(
        (localTm.tm_year + 1900).toLong(),
        localTm.tm_mon + 1,
        localTm.tm_mday
    )
    val localSec = localDays * 86_400L +
        localTm.tm_hour * 3_600L +
        localTm.tm_min * 60L +
        localTm.tm_sec
    ((localSec - mappedSec) * 1_000L).toInt()
}
