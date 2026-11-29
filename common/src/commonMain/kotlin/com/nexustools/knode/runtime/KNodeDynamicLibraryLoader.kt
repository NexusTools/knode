package com.nexustools.knode.runtime

/**
 * Cross-platform dynamic module/provider loader used by [KNodeModuleRegistry]
 * when dynamic lazy module resolution is enabled.
 */
expect object KNodeDynamicLibraryLoader {
    fun loadModuleSymbol(sharedLibStem: String, symbolName: String): Boolean
    fun isLibraryLoaded(sharedLibStem: String): Boolean
    fun loadProviderClass(providerClassName: String): Boolean
}
