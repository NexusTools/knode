package com.nexustools.knode.npm.gradle

import java.io.Serializable

/**
 * Subpath export entry emitted into `package.json`'s `"exports"` map.
 */
data class KNodeNpmExportSpec(
    val subpath: String,
    val importPath: String,
    val typesPath: String? = null
) : Serializable {
    companion object {
        private const val serialVersionUID: Long = 1L
    }
}
