package com.nexustools.knode.conformance

/**
 * Target-aware runtime installer and sandbox capability descriptors for Layer B conformance specs.
 */
expect object ConformancePlatformSupport {
    val isNodeJs: Boolean
    val isBrowserSandbox: Boolean
    val isIosSandbox: Boolean
    val isAndroidHost: Boolean

    fun installRuntime()
}
