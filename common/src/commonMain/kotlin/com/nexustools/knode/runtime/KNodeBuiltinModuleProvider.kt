package com.nexustools.knode.runtime

/**
 * Factory provider for a built-in `knode` module, instantiated lazily on demand.
 */
interface KNodeBuiltinModuleProvider<T : KNodeBuiltinModule> {
    val moduleId: KNodeModuleId
    fun create(): T
}
