package com.nexustools.knode.modules.module

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException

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

    fun syncBuiltinESMExports() {
        throw KNodeUnsupportedCapabilityException(
            capability = "module.syncBuiltinESMExports",
            message = "module.syncBuiltinESMExports() is not supported by the registered KNodeModuleLoader"
        )
    }
}
