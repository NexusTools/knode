package com.nexustools.knode.modules.module

import com.nexustools.knode.KNode
import com.nexustools.knode.api.KNodeFsModule
import com.nexustools.knode.api.KNodeModuleModule
import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeModuleHooks
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Built-in `node:module` module implementation providing `createRequire`, `builtinModules`,
 * `isBuiltin`, `findPackageJSON`, CJS/ESM resolution helpers, and `registerHooks`.
 */
object KNodeModuleSystem : KNodeModuleModule {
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

    override fun registerHooks(hooks: KNodeModuleHooks): KNodeDisposable {
        lock.withLock {
            registeredHooks.add(hooks)
        }
        return object : KNodeDisposable {
            override var isDisposed: Boolean = false
            override fun dispose() {
                lock.withLock {
                    if (!isDisposed) {
                        isDisposed = true
                        registeredHooks.remove(hooks)
                    }
                }
            }
        }
    }

    override fun syncBuiltinESMExports() {
        // Trigger synchronization marker by touching registered builtin list; slots stay lazy.
        KNodeModuleRegistry.loadedModules()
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

    internal fun applyResolveHooks(specifier: String, parentUrl: String?): String? {
        val hooks = lock.withLock { registeredHooks.toList() }
        for (h in hooks) {
            val resolved = h.resolve?.invoke(specifier, parentUrl)
            if (resolved != null) return resolved
        }
        return null
    }

    internal fun applyLoadHooks(url: String): String? {
        val hooks = lock.withLock { registeredHooks.toList() }
        for (h in hooks) {
            val loaded = h.load?.invoke(url)
            if (loaded != null) return loaded
        }
        return null
    }
}
