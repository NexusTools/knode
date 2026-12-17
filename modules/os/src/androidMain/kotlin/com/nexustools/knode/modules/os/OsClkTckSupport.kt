package com.nexustools.knode.modules.os

import android.system.Os
import android.system.OsConstants

internal actual object OsClkTckSupport {
    private val cachedHz: Long by lazy {
        val hz = Os.sysconf(OsConstants._SC_CLK_TCK)
        if (hz > 0L) hz else 100L
    }

    actual fun clkTckHz(): Long = cachedHz
}
