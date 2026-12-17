package com.nexustools.knode.modules.module

import com.nexustools.knode.api.KNodeFsModule
import com.nexustools.knode.api.KNodeModuleModule
import com.nexustools.knode.api.KNodePathModule

/**
 * Native/JVM `node:module` implementation backed by [DefaultModuleSystem].
 */
actual object KNodeModuleSystem : KNodeModuleModule by DefaultModuleSystem {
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
