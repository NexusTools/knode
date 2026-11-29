@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeModuleModule
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeModuleHooks
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:module`.
 */
class NodeJsModuleLoaderModule : KNodeModuleModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:module")
    }

    override val builtinModules: List<String>
        get() = NodeJsHelpers.toKotlinStringList(NodeJsModuleBridge.getProp(rawModule, "builtinModules"))

    override fun isBuiltin(moduleName: String): Boolean =
        NodeJsModuleBridge.asBoolean(
            NodeJsModuleBridge.call1(rawModule, "isBuiltin", NodeJsModuleBridge.fromString(moduleName))
        ) ?: false

    override fun createRequire(filename: String): (String) -> Any? {
        val reqFn = NodeJsModuleBridge.call1(rawModule, "createRequire", NodeJsModuleBridge.fromString(filename))!!
        val holder = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(holder, "require", reqFn)
        return { specifier ->
            NodeJsModuleBridge.call1(holder, "require", NodeJsModuleBridge.fromString(specifier))
        }
    }

    override fun registerHooks(hooks: KNodeModuleHooks): KNodeDisposable {
        val opts = NodeJsModuleBridge.newObject()
        hooks.resolve?.let { resolveFn ->
            NodeJsModuleBridge.setProp(
                opts,
                "resolve",
                NodeJsModuleBridge.fn3Ret { spec, ctx, nextResolve ->
                    val specStr = NodeJsModuleBridge.asString(spec) ?: ""
                    val parentUrl = ctx?.let { NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(it, "parentURL")) }
                    val custom = resolveFn(specStr, parentUrl)
                    if (custom != null) {
                        val out = NodeJsModuleBridge.newObject()
                        NodeJsModuleBridge.setProp(out, "url", NodeJsModuleBridge.fromString(custom))
                        NodeJsModuleBridge.setProp(out, "shortCircuit", NodeJsModuleBridge.fromBoolean(true))
                        out
                    } else {
                        val w = NodeJsModuleBridge.newObject()
                        NodeJsModuleBridge.setProp(w, "next", nextResolve)
                        NodeJsModuleBridge.call2(w, "next", spec, ctx)
                    }
                }
            )
        }
        hooks.load?.let { loadFn ->
            NodeJsModuleBridge.setProp(
                opts,
                "load",
                NodeJsModuleBridge.fn3Ret { url, ctx, nextLoad ->
                    val urlStr = NodeJsModuleBridge.asString(url) ?: ""
                    val customSource = loadFn(urlStr)
                    if (customSource != null) {
                        val out = NodeJsModuleBridge.newObject()
                        NodeJsModuleBridge.setProp(out, "source", NodeJsModuleBridge.fromString(customSource))
                        NodeJsModuleBridge.setProp(out, "format", NodeJsModuleBridge.fromString("module"))
                        NodeJsModuleBridge.setProp(out, "shortCircuit", NodeJsModuleBridge.fromBoolean(true))
                        out
                    } else {
                        val w = NodeJsModuleBridge.newObject()
                        NodeJsModuleBridge.setProp(w, "next", nextLoad)
                        NodeJsModuleBridge.call2(w, "next", url, ctx)
                    }
                }
            )
        }
        val handle = NodeJsModuleBridge.call1(rawModule, "registerHooks", opts)
        return object : KNodeDisposable {
            override var isDisposed: Boolean = false
            override fun dispose() {
                if (!isDisposed) {
                    isDisposed = true
                    if (handle != null && NodeJsModuleBridge.hasProp(handle, "deregister")) {
                        NodeJsModuleBridge.call0(handle, "deregister")
                    }
                }
            }
        }
    }

    override fun syncBuiltinESMExports() {
        NodeJsModuleBridge.call0(rawModule, "syncBuiltinESMExports")
    }
}
