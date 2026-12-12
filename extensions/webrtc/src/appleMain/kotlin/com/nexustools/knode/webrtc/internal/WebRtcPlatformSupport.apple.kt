package com.nexustools.knode.webrtc.internal

import platform.Foundation.NSDate
import platform.Foundation.timeIntervalSince1970

internal actual fun webRtcCurrentEpochMs(): Long =
    (NSDate().timeIntervalSince1970 * 1000.0).toLong()
