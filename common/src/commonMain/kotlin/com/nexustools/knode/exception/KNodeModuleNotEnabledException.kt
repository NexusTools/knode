package com.nexustools.knode.exception

import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Raised when a built-in module is requested before being enabled or registered in [com.nexustools.knode.runtime.KNodeModuleRegistry].
 */
open class KNodeModuleNotEnabledException(
    val moduleId: KNodeModuleId,
    message: String = "Built-in module '${moduleId.specifier}' (${moduleId.sharedLibStem}) is not enabled or registered.",
    cause: Throwable? = null
) : KNodeException(message, cause, "ERR_MODULE_NOT_ENABLED")
