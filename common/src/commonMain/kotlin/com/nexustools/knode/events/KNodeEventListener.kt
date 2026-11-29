package com.nexustools.knode.events

/**
 * Listener callback contract for [KNodeEventEmitter].
 */
fun interface KNodeEventListener {
    fun onEvent(vararg args: Any?)
}
