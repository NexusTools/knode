@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.fs

import platform.posix.stat

internal expect object AppleStatBirthtime {
    fun birthtimeMs(st: stat): Double
}
