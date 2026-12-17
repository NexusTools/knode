package com.nexustools.knode.modules.path

import com.nexustools.knode.api.KNodePathModule

/**
 * Built-in `node:path` module implementation adapting POSIX or Win32 semantics to the host platform.
 */
expect object KNodePath : KNodePathModule {
    internal fun selectEngine(platform: String): KNodePathModule

    fun join(a: String, b: String): String
    fun join(a: String, b: String, c: String): String
}
