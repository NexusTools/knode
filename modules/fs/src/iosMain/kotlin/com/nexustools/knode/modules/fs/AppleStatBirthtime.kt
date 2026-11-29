@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.fs

import platform.posix.stat

internal actual object AppleStatBirthtime {
    actual fun birthtimeMs(st: stat): Double =
        st.st_birthtimespec.tv_sec * 1000.0 + st.st_birthtimespec.tv_nsec / 1_000_000.0
}
