package com.nexustools.knode.location.internal

import platform.Foundation.NSDate
import platform.Foundation.timeIntervalSince1970

internal actual fun platformCurrentEpochMs(): Long =
    (NSDate().timeIntervalSince1970 * 1000.0).toLong()
