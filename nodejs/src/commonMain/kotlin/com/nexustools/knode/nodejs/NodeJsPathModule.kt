@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.model.KNodeParsedPath
import kotlin.js.ExperimentalWasmJsInterop

internal var cachedNodePath: NodePathExternal? = null

internal inline fun nodePathRaw(): NodePathExternal =
    cachedNodePath ?: loadNodeBuiltin<NodePathExternal>("node:path").also { cachedNodePath = it }

internal fun nodePathParse(raw: NodePathExternal, path: String): KNodeParsedPath {
    val parsed = raw.parse(path) ?: return KNodeParsedPath()
    return KNodeParsedPath(
        root = parsed.root,
        dir = parsed.dir,
        base = parsed.base,
        ext = parsed.ext,
        name = parsed.name
    )
}

internal fun nodePathFormat(raw: NodePathExternal, pathObject: KNodeParsedPath): String {
    val obj = newJsObjectAs<NodeParsedPathExternal>()
    if (pathObject.root.isNotEmpty()) obj.root = pathObject.root
    if (pathObject.dir.isNotEmpty()) obj.dir = pathObject.dir
    if (pathObject.base.isNotEmpty()) obj.base = pathObject.base
    if (pathObject.ext.isNotEmpty()) obj.ext = pathObject.ext
    if (pathObject.name.isNotEmpty()) obj.name = pathObject.name
    return raw.format(obj)
}

/**
 * 1:1 lazy wrapper over Node.js `node:path`.
 */
class NodeJsPathModule private constructor(
    private val overrideRaw: NodePathExternal?
) : KNodePathModule {
    constructor() : this(overrideRaw = null)

    private var cached: NodePathExternal? = overrideRaw
    private var cachedPosix: KNodePathModule? = null
    private var cachedWin32: KNodePathModule? = null

    private inline fun raw(): NodePathExternal =
        cached ?: nodePathRaw().also { cached = it }

    override val sep: String
        get() = raw().sep ?: "/"

    override val delimiter: String
        get() = raw().delimiter ?: ":"

    override val posix: KNodePathModule
        get() = cachedPosix ?: NodeJsPathModule(raw().posix).also { cachedPosix = it }

    override val win32: KNodePathModule
        get() = cachedWin32 ?: NodeJsPathModule(raw().win32).also { cachedWin32 = it }

    override fun resolve(vararg paths: String): String =
        pathResolveVararg(raw(), paths)

    override fun normalize(path: String): String =
        raw().normalize(path)

    override fun isAbsolute(path: String): Boolean =
        raw().isAbsolute(path)

    override fun join(vararg paths: String): String =
        pathJoinVararg(raw(), paths)

    override fun relative(from: String, to: String): String =
        raw().relative(from, to)

    override fun toNamespacedPath(path: String): String =
        raw().toNamespacedPath(path)

    override fun dirname(path: String): String =
        raw().dirname(path)

    override fun basename(path: String, suffix: String?): String =
        if (suffix != null) raw().basename(path, suffix) else raw().basename(path)

    override fun extname(path: String): String =
        raw().extname(path)

    override fun parse(path: String): KNodeParsedPath =
        nodePathParse(raw(), path)

    override fun format(pathObject: KNodeParsedPath): String =
        nodePathFormat(raw(), pathObject)

    override fun matchesGlob(path: String, pattern: String): Boolean =
        raw().matchesGlob(path, pattern)
}
