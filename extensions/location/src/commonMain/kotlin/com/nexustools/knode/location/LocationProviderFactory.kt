package com.nexustools.knode.location

/**
 * Resolves the native [LocationProvider] implementation for the active platform target.
 */
expect object LocationProviderFactory {
    fun createDefaultProvider(): LocationProvider
}
