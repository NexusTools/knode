package com.nexustools.knode.express

/**
 * Template view engine registered on [ExpressApplication.engine] to render views via
 * [ExpressResponse.render].
 */
fun interface ExpressViewEngine {
    suspend fun render(filePath: String, options: Map<String, Any?>): String
}
