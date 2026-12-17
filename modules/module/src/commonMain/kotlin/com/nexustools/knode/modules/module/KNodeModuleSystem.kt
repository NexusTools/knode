package com.nexustools.knode.modules.module

import com.nexustools.knode.KNode
import com.nexustools.knode.api.KNodeFsModule
import com.nexustools.knode.api.KNodeModuleModule
import com.nexustools.knode.api.KNodePathModule

/**
 * Built-in `node:module` module implementation providing `createRequire`, `builtinModules`,
 * `isBuiltin`, `findPackageJSON`, CJS/ESM resolution helpers, and `registerHooks`.
 */
expect object KNodeModuleSystem : KNodeModuleModule {
    fun findPackageJSON(
        specifier: String,
        base: String? = null,
        fsProvider: () -> KNodeFsModule = { KNode.fs },
        pathProvider: () -> KNodePathModule = { KNode.path }
    ): String?

    fun createRequireFunction(
        filename: String,
        fsProvider: () -> KNodeFsModule = { KNode.fs },
        pathProvider: () -> KNodePathModule = { KNode.path }
    ): RequireFunction

    fun resolve(
        specifier: String,
        parentPath: String,
        isEsm: Boolean = false,
        fsProvider: () -> KNodeFsModule = { KNode.fs },
        pathProvider: () -> KNodePathModule = { KNode.path }
    ): String

    fun registerLoader(loader: KNodeModuleLoader)
    fun clearLoader()
    fun currentLoader(): KNodeModuleLoader?

    internal fun applyResolveHooks(specifier: String, parentUrl: String?): String?
    internal fun applyLoadHooks(url: String): String?
}
