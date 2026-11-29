package com.nexustools.knode.runtime

/**
 * Native shared-library module loader hook registered by `:desktop` or `:apple`.
 */
interface KNodeNativeLibraryLoaderHook {
    fun loadModuleSymbol(sharedLibStem: String, symbolName: String): Boolean
    fun isLibraryLoaded(sharedLibStem: String): Boolean
}
