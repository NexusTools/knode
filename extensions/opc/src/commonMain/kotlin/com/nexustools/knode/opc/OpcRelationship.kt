package com.nexustools.knode.opc

/**
 * Single ECMA-376 OPC relationship record inside a `.rels` part.
 */
data class OpcRelationship(
    val id: String,
    val type: String,
    val target: String,
    val targetMode: String? = null
) {
    companion object {
        const val TARGET_MODE_INTERNAL: String = "Internal"
        const val TARGET_MODE_EXTERNAL: String = "External"
    }
}
