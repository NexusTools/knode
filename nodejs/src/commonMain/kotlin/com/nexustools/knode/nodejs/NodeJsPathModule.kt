@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.model.KNodeParsedPath

/**
 * 1:1 lazy wrapper over Node.js `node:path`.
 */
class NodeJsPathModule private constructor(
    private val overrideRaw: JsAny?
) : KNodePathModule {
    constructor() : this(overrideRaw = null)

    private val rawModule: JsAny by lazy {
        overrideRaw ?: NodeJsModuleBridge.requireBuiltin("node:path")
    }

    override val sep: String
        get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(rawModule, "sep")) ?: "/"

    override val delimiter: String
        get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(rawModule, "delimiter")) ?: ":"

    override val posix: KNodePathModule by lazy {
        NodeJsPathModule(NodeJsModuleBridge.getProp(rawModule, "posix"))
    }

    override val win32: KNodePathModule by lazy {
        NodeJsPathModule(NodeJsModuleBridge.getProp(rawModule, "win32"))
    }

    override fun resolve(vararg paths: String): String {
        val arr = NodeJsHelpers.toJsStringArray(*paths)
        return NodeJsModuleBridge.asString(NodeJsModuleBridge.callApply(rawModule, "resolve", arr)) ?: ""
    }

    override fun normalize(path: String): String =
        NodeJsModuleBridge.asString(
            NodeJsModuleBridge.call1(rawModule, "normalize", NodeJsModuleBridge.fromString(path))
        ) ?: ""

    override fun isAbsolute(path: String): Boolean =
        NodeJsModuleBridge.asBoolean(
            NodeJsModuleBridge.call1(rawModule, "isAbsolute", NodeJsModuleBridge.fromString(path))
        ) ?: false

    override fun join(vararg paths: String): String {
        val arr = NodeJsHelpers.toJsStringArray(*paths)
        return NodeJsModuleBridge.asString(NodeJsModuleBridge.callApply(rawModule, "join", arr)) ?: ""
    }

    override fun relative(from: String, to: String): String =
        NodeJsModuleBridge.asString(
            NodeJsModuleBridge.call2(
                rawModule,
                "relative",
                NodeJsModuleBridge.fromString(from),
                NodeJsModuleBridge.fromString(to)
            )
        ) ?: ""

    override fun toNamespacedPath(path: String): String =
        NodeJsModuleBridge.asString(
            NodeJsModuleBridge.call1(rawModule, "toNamespacedPath", NodeJsModuleBridge.fromString(path))
        ) ?: path

    override fun dirname(path: String): String =
        NodeJsModuleBridge.asString(
            NodeJsModuleBridge.call1(rawModule, "dirname", NodeJsModuleBridge.fromString(path))
        ) ?: ""

    override fun basename(path: String, suffix: String?): String {
        val res = if (suffix != null) {
            NodeJsModuleBridge.call2(
                rawModule,
                "basename",
                NodeJsModuleBridge.fromString(path),
                NodeJsModuleBridge.fromString(suffix)
            )
        } else {
            NodeJsModuleBridge.call1(rawModule, "basename", NodeJsModuleBridge.fromString(path))
        }
        return NodeJsModuleBridge.asString(res) ?: ""
    }

    override fun extname(path: String): String =
        NodeJsModuleBridge.asString(
            NodeJsModuleBridge.call1(rawModule, "extname", NodeJsModuleBridge.fromString(path))
        ) ?: ""

    override fun parse(path: String): KNodeParsedPath {
        val parsed = NodeJsModuleBridge.call1(rawModule, "parse", NodeJsModuleBridge.fromString(path))
            ?: return KNodeParsedPath()
        return KNodeParsedPath(
            root = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(parsed, "root")) ?: "",
            dir = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(parsed, "dir")) ?: "",
            base = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(parsed, "base")) ?: "",
            ext = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(parsed, "ext")) ?: "",
            name = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(parsed, "name")) ?: ""
        )
    }

    override fun format(pathObject: KNodeParsedPath): String {
        val obj = NodeJsModuleBridge.newObject()
        if (pathObject.root.isNotEmpty()) NodeJsModuleBridge.setProp(obj, "root", NodeJsModuleBridge.fromString(pathObject.root))
        if (pathObject.dir.isNotEmpty()) NodeJsModuleBridge.setProp(obj, "dir", NodeJsModuleBridge.fromString(pathObject.dir))
        if (pathObject.base.isNotEmpty()) NodeJsModuleBridge.setProp(obj, "base", NodeJsModuleBridge.fromString(pathObject.base))
        if (pathObject.ext.isNotEmpty()) NodeJsModuleBridge.setProp(obj, "ext", NodeJsModuleBridge.fromString(pathObject.ext))
        if (pathObject.name.isNotEmpty()) NodeJsModuleBridge.setProp(obj, "name", NodeJsModuleBridge.fromString(pathObject.name))
        return NodeJsModuleBridge.asString(NodeJsModuleBridge.call1(rawModule, "format", obj)) ?: ""
    }

    override fun matchesGlob(path: String, pattern: String): Boolean =
        NodeJsModuleBridge.asBoolean(
            NodeJsModuleBridge.call2(
                rawModule,
                "matchesGlob",
                NodeJsModuleBridge.fromString(path),
                NodeJsModuleBridge.fromString(pattern)
            )
        ) ?: false
}
