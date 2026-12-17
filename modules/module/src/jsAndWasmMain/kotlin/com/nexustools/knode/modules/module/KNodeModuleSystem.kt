package com.nexustools.knode.modules.module

import com.nexustools.knode.api.KNodeFsModule
import com.nexustools.knode.api.KNodeModuleModule
import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeModuleHooks
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * JS/Wasm `node:module` entry point delegating to the registered Node.js or Web
 * implementation when installed, falling back to [DefaultModuleSystem].
 */
actual object KNodeModuleSystem : KNodeModuleModule {
    private fun target(): KNodeModuleModule {
        val loaded = KNodeModuleRegistry.getFastOrNull(KNodeModuleId.MODULE)
            ?: KNodeModuleRegistry.getOrNull(KNodeModuleId.MODULE)
        return if (loaded != null && loaded !== this) {
            loaded as KNodeModuleModule
        } else {
            DefaultModuleSystem
        }
    }

    override val builtinModules: List<String>
        get() = target().builtinModules

    override fun isBuiltin(moduleName: String): Boolean =
        target().isBuiltin(moduleName)

    override fun createRequire(filename: String): (String) -> Any? =
        target().createRequire(filename)

    override fun registerHooks(hooks: KNodeModuleHooks): KNodeDisposable =
        target().registerHooks(hooks)

    override fun syncBuiltinESMExports() =
        target().syncBuiltinESMExports()

    actual fun findPackageJSON(
        specifier: String,
        base: String?,
        fsProvider: () -> KNodeFsModule,
        pathProvider: () -> KNodePathModule
    ): String? = DefaultModuleSystem.findPackageJSON(specifier, base, fsProvider, pathProvider)

    actual fun createRequireFunction(
        filename: String,
        fsProvider: () -> KNodeFsModule,
        pathProvider: () -> KNodePathModule
    ): RequireFunction = DefaultModuleSystem.createRequireFunction(filename, fsProvider, pathProvider)

    actual fun resolve(
        specifier: String,
        parentPath: String,
        isEsm: Boolean,
        fsProvider: () -> KNodeFsModule,
        pathProvider: () -> KNodePathModule
    ): String = DefaultModuleSystem.resolve(specifier, parentPath, isEsm, fsProvider, pathProvider)

    actual fun registerLoader(loader: KNodeModuleLoader) = DefaultModuleSystem.registerLoader(loader)
    actual fun clearLoader() = DefaultModuleSystem.clearLoader()
    actual fun currentLoader(): KNodeModuleLoader? = DefaultModuleSystem.currentLoader()

    internal actual fun applyResolveHooks(specifier: String, parentUrl: String?): String? =
        DefaultModuleSystem.applyResolveHooks(specifier, parentUrl)

    internal actual fun applyLoadHooks(url: String): String? =
        DefaultModuleSystem.applyLoadHooks(url)
}
