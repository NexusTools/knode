package com.nexustools.knode.runtime

actual object KNodeDynamicLibraryLoader {
    private var loaderHook: KNodeNativeLibraryLoaderHook? = null

    internal fun registerNativeLoader(hook: KNodeNativeLibraryLoaderHook) {
        loaderHook = hook
    }

    internal fun clearNativeLoader() {
        loaderHook = null
    }

    actual fun loadModuleSymbol(sharedLibStem: String, symbolName: String): Boolean =
        loaderHook?.loadModuleSymbol(sharedLibStem, symbolName) ?: false

    actual fun isLibraryLoaded(sharedLibStem: String): Boolean =
        loaderHook?.isLibraryLoaded(sharedLibStem) ?: false

    actual fun loadProviderClass(providerClassName: String): Boolean = false
}
