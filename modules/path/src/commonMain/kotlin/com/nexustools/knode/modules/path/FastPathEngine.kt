package com.nexustools.knode.modules.path

import com.nexustools.knode.api.KNodePathModule

/**
 * Internal extension of [KNodePathModule] providing non-vararg fast-path `join` overloads.
 */
internal interface FastPathEngine : KNodePathModule {
    fun join(a: String, b: String): String
    fun join(a: String, b: String, c: String): String
}
