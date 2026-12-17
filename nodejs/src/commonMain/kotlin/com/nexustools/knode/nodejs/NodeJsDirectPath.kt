@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.model.KNodeParsedPath
import kotlin.js.ExperimentalWasmJsInterop

/**
 * Direct facade over Node.js `node:path`.
 */
object NodeJsDirectPath {
    val sep: String
        get() = nodePathRaw().sep ?: "/"

    val delimiter: String
        get() = nodePathRaw().delimiter ?: ":"

    fun join(p0: String): String = nodePathRaw().join(p0)

    fun join(p0: String, p1: String): String = nodePathRaw().join(p0, p1)

    fun join(p0: String, p1: String, p2: String): String = nodePathRaw().join(p0, p1, p2)

    fun join(p0: String, p1: String, p2: String, p3: String): String = nodePathRaw().join(p0, p1, p2, p3)

    fun join(vararg paths: String): String = pathJoinVararg(nodePathRaw(), paths)

    fun resolve(p0: String): String = nodePathRaw().resolve(p0)

    fun resolve(p0: String, p1: String): String = nodePathRaw().resolve(p0, p1)

    fun resolve(vararg paths: String): String = pathResolveVararg(nodePathRaw(), paths)

    fun normalize(path: String): String = nodePathRaw().normalize(path)

    fun isAbsolute(path: String): Boolean = nodePathRaw().isAbsolute(path)

    fun relative(from: String, to: String): String = nodePathRaw().relative(from, to)

    fun dirname(path: String): String = nodePathRaw().dirname(path)

    fun basename(path: String, suffix: String? = null): String =
        if (suffix != null) nodePathRaw().basename(path, suffix) else nodePathRaw().basename(path)

    fun extname(path: String): String = nodePathRaw().extname(path)

    fun parse(path: String): KNodeParsedPath = nodePathParse(nodePathRaw(), path)

    fun format(pathObject: KNodeParsedPath): String = nodePathFormat(nodePathRaw(), pathObject)

    fun matchesGlob(path: String, pattern: String): Boolean = nodePathRaw().matchesGlob(path, pattern)
}
