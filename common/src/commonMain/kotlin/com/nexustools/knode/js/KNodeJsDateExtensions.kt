package com.nexustools.knode.js

/**
 * Creates a JS [Date] from an integral Unix epoch millisecond timestamp.
 */
inline fun Date.Companion.fromEpochMillis(millis: Long): Date = Date(millis.toDouble())
