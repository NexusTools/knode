package com.nexustools.knode.location.internal

/**
 * Returns the current UTC wall-clock timestamp in milliseconds since Unix epoch.
 */
internal expect fun platformCurrentEpochMs(): Long
