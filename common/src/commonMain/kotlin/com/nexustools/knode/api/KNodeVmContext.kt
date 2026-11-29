package com.nexustools.knode.api

/**
 * Isolated script evaluation context created by `vm.createContext`.
 */
interface KNodeVmContext {
    fun get(key: String): Any?
    fun set(key: String, value: Any?)
    fun snapshot(): Map<String, Any?>
}
