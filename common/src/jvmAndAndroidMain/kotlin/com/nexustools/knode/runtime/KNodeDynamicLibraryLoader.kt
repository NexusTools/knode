package com.nexustools.knode.runtime

import java.util.Collections

actual object KNodeDynamicLibraryLoader {
    private val loadedLibraries: MutableSet<String> = Collections.synchronizedSet(linkedSetOf())
    private val loadedProviders: MutableMap<String, KNodeBuiltinModuleProvider<*>> = Collections.synchronizedMap(linkedMapOf())

    actual fun loadModuleSymbol(sharedLibStem: String, symbolName: String): Boolean {
        if (loadedLibraries.contains(sharedLibStem)) return true
        return try {
            System.loadLibrary(sharedLibStem)
            loadedLibraries.add(sharedLibStem)
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }

    actual fun isLibraryLoaded(sharedLibStem: String): Boolean =
        loadedLibraries.contains(sharedLibStem)

    actual fun loadProviderClass(providerClassName: String): Boolean {
        val cached = loadedProviders[providerClassName]
        if (cached != null) {
            if (!KNodeModuleRegistry.isRegistered(cached.moduleId)) {
                KNodeModuleRegistry.registerProvider(cached)
            }
            return true
        }
        val clazz = try {
            Class.forName(providerClassName)
        } catch (_: ClassNotFoundException) {
            return false
        }
        val instanceField = clazz.fields.firstOrNull { it.name == "INSTANCE" }
        val instance = if (instanceField != null) {
            instanceField.get(null)
        } else {
            clazz.getDeclaredConstructor().newInstance()
        }
        if (instance is KNodeBuiltinModuleProvider<*>) {
            loadedProviders[providerClassName] = instance
            KNodeModuleRegistry.registerProvider(instance)
            return true
        }
        return false
    }
}
