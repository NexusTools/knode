package com.nexustools.knode.modules.module

/**
 * Pluggable SPI for evaluating resolved non-JSON module files (e.g. `.js`, `.mjs`, `.cjs`)
 * invoked by [RequireFunction].
 */
interface KNodeModuleLoader {
    fun loadModule(
        resolvedPath: String,
        sourceOverride: String? = null,
        requireFn: (String) -> Any?
    ): Any?
}
