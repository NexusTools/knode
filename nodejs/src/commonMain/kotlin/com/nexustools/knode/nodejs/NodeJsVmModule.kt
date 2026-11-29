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
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:vm")
    }

    override fun createContext(sandbox: Map<String, Any?>): KNodeVmContext {
        val obj = mapToJsObject(sandbox)
        val ctx = NodeJsModuleBridge.call1(rawModule, "createContext", obj)!!
        return NativeVmContext(ctx)
    }

    override fun isContext(value: Any?): Boolean {
        val target = when (value) {
            is NativeVmContext -> value.raw
            is NodeJsOpaqueHandle -> value.raw
            else -> return false
        }
        return NodeJsModuleBridge.asBoolean(
            NodeJsModuleBridge.call1(rawModule, "isContext", target)
        ) ?: false
    }

    override fun runInNewContext(
        code: String,
        sandbox: Map<String, Any?>,
        options: KNodeVmScriptOptions
    ): Any? {
        val obj = mapToJsObject(sandbox)
        val res = NodeJsModuleBridge.call3(
            rawModule,
            "runInNewContext",
            NodeJsModuleBridge.fromString(code),
            obj,
            buildScriptOptions(options)
        )
        return unwrapValue(res)
    }

    override fun runInThisContext(code: String, options: KNodeVmScriptOptions): Any? {
        val res = NodeJsModuleBridge.call2(
            rawModule,
            "runInThisContext",
            NodeJsModuleBridge.fromString(code),
            buildScriptOptions(options)
        )
        return unwrapValue(res)
    }

    override fun compileScript(code: String, options: KNodeVmScriptOptions): KNodeVmScript {
        val rawScript = NodeJsModuleBridge.construct2(
            rawModule,
            "Script",
            NodeJsModuleBridge.fromString(code),
            buildScriptOptions(options)
        )
        return NativeVmScript(rawScript)
    }

    private fun buildScriptOptions(options: KNodeVmScriptOptions): JsAny {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "filename", NodeJsModuleBridge.fromString(options.filename))
        NodeJsModuleBridge.setProp(opts, "lineOffset", NodeJsModuleBridge.fromInt(options.lineOffset))
        NodeJsModuleBridge.setProp(opts, "columnOffset", NodeJsModuleBridge.fromInt(options.columnOffset))
        options.timeoutMs?.let { NodeJsModuleBridge.setProp(opts, "timeout", NodeJsModuleBridge.fromDouble(it.toDouble())) }
        NodeJsModuleBridge.setProp(opts, "breakOnSigint", NodeJsModuleBridge.fromBoolean(options.breakOnSigint))
        return opts
    }

    private fun mapToJsObject(map: Map<String, Any?>): JsAny {
        val obj = NodeJsModuleBridge.newObject()
        for ((k, v) in map) {
            NodeJsModuleBridge.setProp(obj, k, wrapValue(v))
        }
        return obj
    }

    private fun wrapValue(v: Any?): JsAny? = NodeJsHelpers.toJsValue(v)

    private fun unwrapValue(raw: JsAny?): Any? = NodeJsHelpers.fromJsValue(raw)

    private inner class NativeVmContext(val raw: JsAny) : KNodeVmContext {
        override fun get(key: String): Any? =
            unwrapValue(NodeJsModuleBridge.getProp(raw, key))

        override fun set(key: String, value: Any?) {
            NodeJsModuleBridge.setProp(raw, key, wrapValue(value))
        }

        override fun snapshot(): Map<String, Any?> {
            val out = linkedMapOf<String, Any?>()
            for (k in NodeJsModuleBridge.objectKeys(raw)) {
                out[k] = unwrapValue(NodeJsModuleBridge.getProp(raw, k))
            }
            return out
        }
    }

    private inner class NativeVmScript(private val raw: JsAny) : KNodeVmScript {
        override fun runInContext(context: KNodeVmContext, options: KNodeVmScriptOptions): Any? {
            val targetCtx = (context as? NativeVmContext)?.raw ?: mapToJsObject(context.snapshot())
            val res = NodeJsModuleBridge.call2(raw, "runInContext", targetCtx, buildScriptOptions(options))
            return unwrapValue(res)
        }

        override fun runInThisContext(options: KNodeVmScriptOptions): Any? {
            val res = NodeJsModuleBridge.call1(raw, "runInThisContext", buildScriptOptions(options))
            return unwrapValue(res)
        }
    }
}
