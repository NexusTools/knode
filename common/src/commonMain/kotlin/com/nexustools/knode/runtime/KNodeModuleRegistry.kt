@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package com.nexustools.knode.runtime

import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicReference

/**
 * Central registry managing lazy built-in module factories, instances, and optional dynamic resolution.
 */
object KNodeModuleRegistry {
    private val registryLock = KNodePlatformLock()
    private val factories = arrayOfNulls<(() -> KNodeBuiltinModule)?>(KNodeModuleId.entries.size)
    private val cachedInstances = Array(KNodeModuleId.entries.size) {
        AtomicReference<KNodeBuiltinModule?>(null)
    }

    @Volatile
    private var dynamicLazyFlag: Boolean = false

    var lazyDynamicLoadingEnabled: Boolean
        get() = dynamicLazyFlag
        set(value) {
            registryLock.withLock {
                dynamicLazyFlag = value
            }
        }

    fun registerFactory(moduleId: KNodeModuleId, factory: () -> KNodeBuiltinModule) {
        registryLock.withLock {
            factories[moduleId.ordinal] = factory
            cachedInstances[moduleId.ordinal].store(null)
        }
    }

    fun <T : KNodeBuiltinModule> registerProvider(provider: KNodeBuiltinModuleProvider<T>) {
        registerFactory(provider.moduleId) { provider.create() }
    }

    fun <T : KNodeBuiltinModule> registerInstance(moduleId: KNodeModuleId, instance: T) {
        registryLock.withLock {
            cachedInstances[moduleId.ordinal].store(instance)
            factories[moduleId.ordinal] = null
        }
    }

    fun getFastOrNull(moduleId: KNodeModuleId): KNodeBuiltinModule? =
        cachedInstances[moduleId.ordinal].load()

    fun getFastOrLoad(moduleId: KNodeModuleId): KNodeBuiltinModule =
        cachedInstances[moduleId.ordinal].load() ?: getOrLoad(moduleId)

    fun getOrLoad(moduleId: KNodeModuleId): KNodeBuiltinModule =
        getOrNull(moduleId) ?: throw KNodeModuleNotEnabledException(moduleId)

    fun getOrNull(moduleId: KNodeModuleId): KNodeBuiltinModule? {
        cachedInstances[moduleId.ordinal].load()?.let { return it }

        return registryLock.withLock {
            val idx = moduleId.ordinal
            cachedInstances[idx].load()?.let { return@withLock it }

            var factory = factories[idx]
            if (factory == null && dynamicLazyFlag) {
                val loadedSymbol = KNodeDynamicLibraryLoader.loadModuleSymbol(
                    sharedLibStem = moduleId.sharedLibStem,
                    symbolName = moduleId.nativeRegisterSymbol
                )
                if (loadedSymbol) {
                    cachedInstances[idx].load()?.let { return@withLock it }
                    factory = factories[idx]
                }
                if (factory == null) {
                    val loadedProvider = KNodeDynamicLibraryLoader.loadProviderClass(moduleId.providerClassName)
                    if (loadedProvider) {
                        cachedInstances[idx].load()?.let { return@withLock it }
                        factory = factories[idx]
                    }
                }
            }

            val resolvedFactory = factory ?: return@withLock null
            val created = resolvedFactory()
            cachedInstances[idx].store(created)
            created
        }
    }

    fun isLoaded(moduleId: KNodeModuleId): Boolean =
        cachedInstances[moduleId.ordinal].load() != null

    fun isRegistered(moduleId: KNodeModuleId): Boolean = registryLock.withLock {
        val idx = moduleId.ordinal
        cachedInstances[idx].load() != null || factories[idx] != null
    }

    fun loadedModules(): Set<KNodeModuleId> = registryLock.withLock {
        buildSet {
            for (id in KNodeModuleId.entries) {
                if (cachedInstances[id.ordinal].load() != null) {
                    add(id)
                }
            }
        }
    }

    fun registeredModules(): Set<KNodeModuleId> = registryLock.withLock {
        buildSet {
            for (id in KNodeModuleId.entries) {
                val idx = id.ordinal
                if (cachedInstances[idx].load() != null || factories[idx] != null) {
                    add(id)
                }
            }
        }
    }

    fun clear() {
        registryLock.withLock {
            for (i in KNodeModuleId.entries.indices) {
                cachedInstances[i].store(null)
                factories[i] = null
            }
            dynamicLazyFlag = false
        }
    }
}
