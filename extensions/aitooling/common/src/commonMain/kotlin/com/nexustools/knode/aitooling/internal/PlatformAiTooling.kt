package com.nexustools.knode.aitooling.internal

/**
 * Platform environment inspection helpers for `:extensions:aitooling:*`.
 */
expect object PlatformAiTooling {
    fun isBrowserEnvironment(): Boolean
}
