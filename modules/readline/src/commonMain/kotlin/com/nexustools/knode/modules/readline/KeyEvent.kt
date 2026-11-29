package com.nexustools.knode.modules.readline

/**
 * Decoded terminal keypress metadata emitted by [KNodeReadline.emitKeypressEvents].
 */
data class KeyEvent(
    val sequence: String,
    val name: String,
    val ctrl: Boolean = false,
    val meta: Boolean = false,
    val shift: Boolean = false
)
