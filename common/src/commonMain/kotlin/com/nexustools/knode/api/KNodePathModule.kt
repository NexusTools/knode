package com.nexustools.knode.api

import com.nexustools.knode.model.KNodeParsedPath
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:path` module contract supporting POSIX and Win32 path operations.
 */
interface KNodePathModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.PATH

    val sep: String
    val delimiter: String
    val posix: KNodePathModule
    val win32: KNodePathModule

    fun resolve(vararg paths: String): String
    fun normalize(path: String): String
    fun isAbsolute(path: String): Boolean
    fun join(vararg paths: String): String
    fun relative(from: String, to: String): String
    fun toNamespacedPath(path: String): String
    fun dirname(path: String): String
    fun basename(path: String, suffix: String? = null): String
    fun extname(path: String): String
    fun parse(path: String): KNodeParsedPath
    fun format(pathObject: KNodeParsedPath): String
    fun matchesGlob(path: String, pattern: String): Boolean
}
