package com.nexustools.knode.model

/**
 * Resolution and loading customization hooks for `module.registerHooks`.
 */
data class KNodeModuleHooks(
    val resolve: ((specifier: String, parentUrl: String?) -> String?)? = null,
    val load: ((url: String) -> String?)? = null
)
