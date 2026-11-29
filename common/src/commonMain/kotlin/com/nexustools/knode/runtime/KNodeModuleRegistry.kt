package com.nexustools.knode.runtime

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeModuleNotEnabledException

/**
 * Central registry managing lazy built-in module factories, instances, and optional dynamic resolution.
 */
object KNodeModuleRegistry {
    private val registryLock = KNodePlatformLock()
    private val moduleLocks = Array(KNodeModuleId.entries.size) { KNodePlatformLock() }
    private val factories = mutableMapOf<KNodeModuleId, () -> KNodeBuiltinModule>()
    private val instances = mutableMapOf<KNodeModuleId, KNodeBuiltinModule>()
    private var dynamicLazyFlag: Boolean = false

    var lazyDynamicLoadingEnabled: Boolean
        get() = registryLock.withLock { dynamicLazyFlag }
        set(value) {
            registryLock.withLock {
                dynamicLazyFlag = value
            }
        }

    fun registerFactory(moduleId: KNodeModuleId, factory: () -> KNodeBuiltinModule) {
        registryLock.withLock {
            factories[moduleId] = factory
            instances.remove(moduleId)
        }
        KNode.resetSlot(moduleId)
    }

    fun <T : KNodeBuiltinModule> registerProvider(provider: KNodeBuiltinModuleProvider<T>) {
        registerFactory(provider.moduleId) { provider.create() }
    }

    fun <T : KNodeBuiltinModule> registerInstance(moduleId: KNodeModuleId, instance: T) {
        registryLock.withLock {
            instances[moduleId] = instance
            factories.remove(moduleId)
        }
        KNode.resetSlot(moduleId)
    }

    fun getOrLoad(moduleId: KNodeModuleId): KNodeBuiltinModule =
        getOrNull(moduleId) ?: throw KNodeModuleNotEnabledException(moduleId)

    fun getOrNull(moduleId: KNodeModuleId): KNodeBuiltinModule? {
        val fast = registryLock.withLock { instances[moduleId] }
        if (fast != null) return fast

        return moduleLocks[moduleId.ordinal].withLock {
            val again = registryLock.withLock { instances[moduleId] }
            if (again != null) return@withLock again

            var factory = registryLock.withLock { factories[moduleId] }
            if (factory == null && lazyDynamicLoadingEnabled) {
                val loadedSymbol = KNodeDynamicLibraryLoader.loadModuleSymbol(
                    sharedLibStem = moduleId.sharedLibStem,
                    symbolName = moduleId.nativeRegisterSymbol
                )
                if (loadedSymbol) {
                    val registeredNow = registryLock.withLock { instances[moduleId] }
                    if (registeredNow != null) return@withLock registeredNow
                    factory = registryLock.withLock { factories[moduleId] }
                }
                if (factory == null) {
                    val loadedProvider = KNodeDynamicLibraryLoader.loadProviderClass(moduleId.providerClassName)
                    if (loadedProvider) {
                        val registeredNow = registryLock.withLock { instances[moduleId] }
                        if (registeredNow != null) return@withLock registeredNow
                        factory = registryLock.withLock { factories[moduleId] }
                    }
                }
            }

            val resolvedFactory = factory ?: return@withLock null
            val created = resolvedFactory()
            registryLock.withLock {
                instances[moduleId] = created
            }
            created
        }
    }

    fun isLoaded(moduleId: KNodeModuleId): Boolean =
        registryLock.withLock { instances.containsKey(moduleId) }

    fun isRegistered(moduleId: KNodeModuleId): Boolean =
        registryLock.withLock { instances.containsKey(moduleId) || factories.containsKey(moduleId) }

    fun loadedModules(): Set<KNodeModuleId> =
        registryLock.withLock { instances.keys.toSet() }

    fun registeredModules(): Set<KNodeModuleId> =
        registryLock.withLock { (instances.keys + factories.keys).toSet() }

    fun clear() {
        registryLock.withLock {
            instances.clear()
            factories.clear()
            dynamicLazyFlag = false
        }
        KNode.resetSlots()
    }
}
