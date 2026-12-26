package com.nexustools.knode.js

import java.util.TimeZone

internal fun jvmLocalTimezoneOffsetMillis(epochMillis: Long): Int =
    TimeZone.getDefault().getOffset(epochMillis)
