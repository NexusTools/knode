package com.nexustools.knode.loop

import platform.posix._CLOCK_UPTIME_RAW
import platform.posix.clock_gettime_nsec_np

internal actual fun knodeMonotonicNanos(): Long =
    clock_gettime_nsec_np(_CLOCK_UPTIME_RAW).toLong()
