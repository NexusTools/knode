package com.nexustools.knode.webrtc.internal

internal actual fun webRtcCurrentEpochMs(): Long =
    (js("Date.now()") as Double).toLong()
