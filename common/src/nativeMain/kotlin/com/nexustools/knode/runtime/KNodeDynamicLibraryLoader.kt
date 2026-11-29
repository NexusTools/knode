package com.nexustools.knode.runtime

actual object KNodeDynamicLibraryLoader {
    private val hookLock = KNodePlatformLock()
    private var nativeLoaderHook: KNodeNativeLibraryLoaderHook? = null

    internal fun registerNativeLoader(hook: KNodeNativeLibraryLoaderHook) {
        hookLock.withLock {
            nativeLoaderHook = hook
        }
    }

    internal fun clearNativeLoader() {
        hookLock.withLock {
            nativeLoaderHook = null
        }
    }

    actual fun loadModuleSymbol(sharedLibStem: String, symbolName: String): Boolean =
        hookLock.withLock { nativeLoaderHook }?.loadModuleSymbol(sharedLibStem, symbolName) ?: false

    actual fun isLibraryLoaded(sharedLibStem: String): Boolean =
        hookLock.withLock { nativeLoaderHook }?.isLibraryLoaded(sharedLibStem) ?: false

    actual fun loadProviderClass(providerClassName: String): Boolean = false
}
