@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.fs

import platform.posix.stat

internal actual object AppleStatBirthtime {
    actual fun birthtimeMs(st: stat): Double =
        st.st_ctimespec.tv_sec * 1000.0 + st.st_ctimespec.tv_nsec / 1_000_000.0
}
