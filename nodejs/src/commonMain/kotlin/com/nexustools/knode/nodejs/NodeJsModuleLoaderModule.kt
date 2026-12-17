@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.KNode
import com.nexustools.knode.api.KNodeModuleModule
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeModuleHooks
import com.nexustools.knode.runtime.KNodeModuleId
import kotlin.js.ExperimentalWasmJsInterop

/**
 * 1:1 lazy wrapper over Node.js `node:module`.
 */
class NodeJsModuleLoaderModule : KNodeModuleModule {
    private var cached: NodeModuleLoaderExternal? = null

    private inline fun raw(): NodeModuleLoaderExternal =
        cached ?: loadNodeBuiltin<NodeModuleLoaderExternal>("node:module").also { cached = it }

    override val builtinModules: List<String>
        get() = NodeJsHelpers.toKotlinStringList(raw().builtinModules)

    override fun isBuiltin(moduleName: String): Boolean =
        raw().isBuiltin(moduleName)

    override fun createRequire(filename: String): (String) -> Any? {
        val reqFn = mapNodeError { raw().createRequire(filename) }
        return { specifier ->
            if (KNodeModuleId.fromSpecifier(specifier) != null) {
                KNode.require(specifier)
            } else {
                jsCallFn1(reqFn, jsFromString(specifier))
            }
        }
    }

    override fun registerHooks(hooks: KNodeModuleHooks): KNodeDisposable {
        val opts = newJsObjectAs<NodeModuleHooksOptionsExternal>()
        hooks.resolve?.let { resolveFn ->
            opts.resolve = jsFn3Ret { spec, ctx, nextResolve ->
                val specStr = jsAsString(spec) ?: ""
                val parentUrl = ctx?.let { castJsAny<NodeModuleResolveContextExternal>(it).parentURL }
                val custom = resolveFn(specStr, parentUrl)
                if (custom != null) {
                    newJsObjectAs<NodeModuleResolveResultExternal>().apply {
                        url = custom
                        shortCircuit = true
                    }
                } else {
                    jsCallFn2(nextResolve!!, spec, ctx)
                }
            }
        }
        hooks.load?.let { loadFn ->
            opts.load = jsFn3Ret { url, ctx, nextLoad ->
                val urlStr = jsAsString(url) ?: ""
                val customSource = loadFn(urlStr)
                if (customSource != null) {
                    newJsObjectAs<NodeModuleLoadResultExternal>().apply {
                        source = customSource
                        format = "module"
                        shortCircuit = true
                    }
                } else {
                    jsCallFn2(nextLoad!!, url, ctx)
                }
            }
        }
        val handle = mapNodeError { raw().registerHooks(opts) }
        return object : KNodeDisposable {
            override var isDisposed: Boolean = false
            override fun dispose() {
                if (!isDisposed) {
                    isDisposed = true
                    if (handle != null && jsHasFunction(handle, "deregister")) {
                        handle.deregister()
                    }
                }
            }
        }
    }

    override fun syncBuiltinESMExports() {
        raw().syncBuiltinESMExports()
    }
}
