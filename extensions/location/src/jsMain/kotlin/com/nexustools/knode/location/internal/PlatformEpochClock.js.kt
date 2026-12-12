package com.nexustools.knode.location.internal

internal actual fun platformCurrentEpochMs(): Long =
    (js("Date.now()") as Double).toLong()
