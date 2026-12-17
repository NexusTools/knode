@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeVmContext
import com.nexustools.knode.api.KNodeVmModule
import com.nexustools.knode.api.KNodeVmScript
import com.nexustools.knode.model.KNodeVmScriptOptions
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:vm`.
 */
class NodeJsVmModule : KNodeVmModule {
    private var cached: NodeVmExternal? = null

    private inline fun raw(): NodeVmExternal =
        cached ?: loadNodeBuiltin<NodeVmExternal>("node:vm").also { cached = it }

    override fun createContext(sandbox: Map<String, Any?>): KNodeVmContext {
        val ctx = mapAnyNodeError { raw().createContext(mapToJsObject(sandbox)) }
        return NativeVmContext(ctx)
    }

    override fun isContext(value: Any?): Boolean {
        val target = when (value) {
            is NativeVmContext -> value.raw
            is NodeJsOpaqueHandle -> value.raw
            else -> return false
        }
        return raw().isContext(target)
    }

    override fun runInNewContext(
        code: String,
        sandbox: Map<String, Any?>,
        options: KNodeVmScriptOptions
    ): Any? = NodeJsHelpers.fromJsValue(
        mapAnyNodeError { raw().runInNewContext(code, mapToJsObject(sandbox), buildScriptOptions(options)) }
    )

    override fun runInThisContext(code: String, options: KNodeVmScriptOptions): Any? =
        NodeJsHelpers.fromJsValue(
            mapAnyNodeError { raw().runInThisContext(code, buildScriptOptions(options)) }
        )

    override fun compileScript(code: String, options: KNodeVmScriptOptions): KNodeVmScript {
        val rawScript = mapAnyNodeError {
            castJsAny<NodeVmScriptExternal>(
                jsConstruct2(raw().Script, jsFromString(code), buildScriptOptions(options))
            )
        }
        return NativeVmScript(rawScript)
    }

    private fun buildScriptOptions(options: KNodeVmScriptOptions): NodeVmScriptOptionsExternal =
        newJsObjectAs<NodeVmScriptOptionsExternal>().apply {
            filename = options.filename
            lineOffset = options.lineOffset
            columnOffset = options.columnOffset
            options.timeoutMs?.let { timeout = it.toDouble() }
            breakOnSigint = options.breakOnSigint
        }

    private fun mapToJsObject(map: Map<String, Any?>): JsAny {
        val obj = newJsObject()
        for ((k, v) in map) {
            jsSetProp(obj, k, NodeJsHelpers.toJsValue(v))
        }
        return obj
    }

    private class NativeVmContext(val raw: JsAny) : KNodeVmContext {
        override fun get(key: String): Any? =
            NodeJsHelpers.fromJsValue(jsGetProp(raw, key))

        override fun set(key: String, value: Any?) {
            jsSetProp(raw, key, NodeJsHelpers.toJsValue(value))
        }

        override fun snapshot(): Map<String, Any?> {
            val out = linkedMapOf<String, Any?>()
            for (k in jsObjectKeys(raw)) {
                out[k] = NodeJsHelpers.fromJsValue(jsGetProp(raw, k))
            }
            return out
        }
    }

    private inner class NativeVmScript(private val raw: NodeVmScriptExternal) : KNodeVmScript {
        override fun runInContext(context: KNodeVmContext, options: KNodeVmScriptOptions): Any? {
            val targetCtx = (context as? NativeVmContext)?.raw ?: mapToJsObject(context.snapshot())
            return NodeJsHelpers.fromJsValue(
                mapAnyNodeError { raw.runInContext(targetCtx, buildScriptOptions(options)) }
            )
        }

        override fun runInThisContext(options: KNodeVmScriptOptions): Any? =
            NodeJsHelpers.fromJsValue(
                mapAnyNodeError { raw.runInThisContext(buildScriptOptions(options)) }
            )
    }
}
