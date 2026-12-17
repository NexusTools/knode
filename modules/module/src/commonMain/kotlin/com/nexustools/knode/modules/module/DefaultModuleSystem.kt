package com.nexustools.knode.modules.module

import com.nexustools.knode.KNode
import com.nexustools.knode.api.KNodeFsModule
import com.nexustools.knode.api.KNodeModuleModule
import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeModuleHooks
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

internal object DefaultModuleSystem : KNodeModuleModule {
    private val lock = KNodePlatformLock()
    private val registeredHooks = mutableListOf<KNodeModuleHooks>()
    private var activeLoader: KNodeModuleLoader? = null

    fun findPackageJSON(
        specifier: String,
        base: String? = null,
        fsProvider: () -> KNodeFsModule = { KNode.fs },
        pathProvider: () -> KNodePathModule = { KNode.path }
    ): String? = ModuleResolver(fsProvider, pathProvider).findPackageJSON(specifier, base)

    override val builtinModules: List<String> by lazy {
        val names = KNodeModuleId.entries.map { it.moduleName }.toMutableSet()
        names.add("stream/web")
        names.sorted()
    }

    override fun isBuiltin(moduleName: String): Boolean =
        KNodeModuleId.fromSpecifier(moduleName) != null

    override fun createRequire(filename: String): (String) -> Any? {
        val fn = createRequireFunction(filename)
        return { id -> fn(id) }
    }

    fun createRequireFunction(
        filename: String,
        fsProvider: () -> KNodeFsModule = { KNode.fs },
        pathProvider: () -> KNodePathModule = { KNode.path }
    ): RequireFunction {
        val resolver = ModuleResolver(fsProvider, pathProvider)
        return RequireFunction(
            filename = filename,
            resolver = resolver,
            fsProvider = fsProvider,
            pathProvider = pathProvider
        )
    }

    fun resolve(
        specifier: String,
        parentPath: String,
        isEsm: Boolean = false,
        fsProvider: () -> KNodeFsModule = { KNode.fs },
        pathProvider: () -> KNodePathModule = { KNode.path }
    ): String {
        val hookResolved = applyResolveHooks(specifier, parentPath)
        if (hookResolved != null) return hookResolved
        return ModuleResolver(fsProvider, pathProvider).resolve(specifier, parentPath, isEsm)
    }

    @OptIn(ExperimentalAtomicApi::class)
    override fun registerHooks(hooks: KNodeModuleHooks): KNodeDisposable {
        lock.withLock {
            registeredHooks.add(hooks)
        }
        val disposed = AtomicBoolean(false)
        return object : KNodeDisposable {
            override val isDisposed: Boolean
                get() = disposed.load()

            override fun dispose() {
                if (disposed.compareAndSet(expectedValue = false, newValue = true)) {
                    lock.withLock {
                        registeredHooks.remove(hooks)
                    }
                }
            }
        }
    }

    override fun syncBuiltinESMExports() {
        val loader = currentLoader()
            ?: throw KNodeUnsupportedCapabilityException(
                capability = "module.syncBuiltinESMExports",
                message = "module.syncBuiltinESMExports() requires a registered KNodeModuleLoader SPI"
            )
        loader.syncBuiltinESMExports()
    }

    fun registerLoader(loader: KNodeModuleLoader) {
        lock.withLock {
            activeLoader = loader
        }
    }

    fun clearLoader() {
        lock.withLock {
            activeLoader = null
        }
    }

    fun currentLoader(): KNodeModuleLoader? = lock.withLock { activeLoader }

    fun applyResolveHooks(specifier: String, parentUrl: String?): String? {
        val hooks = lock.withLock { registeredHooks.toList() }
        for (h in hooks) {
            val resolved = h.resolve?.invoke(specifier, parentUrl)
            if (resolved != null) return resolved
        }
        return null
    }

    fun applyLoadHooks(url: String): String? {
        val hooks = lock.withLock { registeredHooks.toList() }
        for (h in hooks) {
            val loaded = h.load?.invoke(url)
            if (loaded != null) return loaded
        }
        return null
    }
}
