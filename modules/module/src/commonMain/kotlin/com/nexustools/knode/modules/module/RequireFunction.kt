package com.nexustools.knode.modules.module

import com.nexustools.knode.KNode
import com.nexustools.knode.api.KNodeFsModule
import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * CommonJS `require` function returned by `module.createRequire(filename)` with `resolve`
 * and module caching.
 */
class RequireFunction internal constructor(
    val filename: String,
    private val resolver: ModuleResolver,
    private val fsProvider: () -> KNodeFsModule = { KNode.fs },
    private val pathProvider: () -> KNodePathModule = { KNode.path }
) {
    private val lock = KNodePlatformLock()
    val cache: MutableMap<String, Any?> = linkedMapOf()

    operator fun invoke(id: String): Any? {
        val builtin = KNodeModuleId.fromSpecifier(id.trim())
        if (builtin != null) {
            return KNode.require(builtin.specifier)
        }

        val resolved = resolve(id)
        val cached = lock.withLock {
            if (cache.containsKey(resolved)) true to cache[resolved] else false to null
        }
        if (cached.first) {
            return cached.second
        }

        val hookOverride = KNodeModuleSystem.applyLoadHooks(resolved)
        val loadedValue: Any? = if (resolved.endsWith(".json", ignoreCase = true)) {
            val content = hookOverride ?: fsProvider().readTextFileSync(resolved)
            ModuleJsonParser.parse(content)
        } else {
            val loader = KNodeModuleSystem.currentLoader()
                ?: throw KNodeUnsupportedCapabilityException(
                    capability = "require('$resolved')",
                    message = "Evaluating script module '$resolved' requires a registered KNodeModuleLoader SPI"
                )
            loader.loadModule(resolvedPath = resolved, sourceOverride = hookOverride, requireFn = { subId -> this(subId) })
        }

        lock.withLock {
            cache[resolved] = loadedValue
        }
        return loadedValue
    }

    fun resolve(id: String): String {
        val clean = id.trim()
        val builtin = KNodeModuleId.fromSpecifier(clean)
        if (builtin != null) return builtin.specifier

        val hookResolved = KNodeModuleSystem.applyResolveHooks(clean, filename)
        if (hookResolved != null) return hookResolved

        return resolver.resolve(clean, filename, isEsm = false)
    }

    fun findPackageJSON(specifier: String = filename): String? =
        resolver.findPackageJSON(specifier, base = pathProvider().dirname(filename))
}
