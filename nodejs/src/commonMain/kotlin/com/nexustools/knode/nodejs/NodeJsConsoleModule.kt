@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeConsoleModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeWritable
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:console`.
 */
class NodeJsConsoleModule private constructor(
    private val consoleInstanceOverride: JsAny?
) : KNodeConsoleModule {
    constructor() : this(consoleInstanceOverride = null)

    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:console")
    }

    private val targetConsole: JsAny by lazy {
        consoleInstanceOverride ?: rawModule
    }

    override fun log(vararg args: Any?) {
        callVariadic("log", args)
    }

    override fun info(vararg args: Any?) {
        callVariadic("info", args)
    }

    override fun warn(vararg args: Any?) {
        callVariadic("warn", args)
    }

    override fun error(vararg args: Any?) {
        callVariadic("error", args)
    }

    override fun debug(vararg args: Any?) {
        callVariadic("debug", args)
    }

    override fun trace(vararg args: Any?) {
        callVariadic("trace", args)
    }

    override fun assert(condition: Boolean, vararg args: Any?) {
        val arr = NodeJsModuleBridge.newArray()
        NodeJsModuleBridge.arrayPush(arr, NodeJsModuleBridge.fromBoolean(condition))
        for (a in args) {
            NodeJsModuleBridge.arrayPush(arr, NodeJsHelpers.toJsValue(a))
        }
        NodeJsModuleBridge.callApply(targetConsole, "assert", arr)
    }

    override fun time(label: String) {
        NodeJsModuleBridge.call1(targetConsole, "time", NodeJsModuleBridge.fromString(label))
    }

    override fun timeLog(label: String, vararg args: Any?) {
        val arr = NodeJsModuleBridge.newArray()
        NodeJsModuleBridge.arrayPush(arr, NodeJsModuleBridge.fromString(label))
        for (a in args) {
            NodeJsModuleBridge.arrayPush(arr, NodeJsHelpers.toJsValue(a))
        }
        NodeJsModuleBridge.callApply(targetConsole, "timeLog", arr)
    }

    override fun timeEnd(label: String) {
        NodeJsModuleBridge.call1(targetConsole, "timeEnd", NodeJsModuleBridge.fromString(label))
    }

    override fun count(label: String) {
        NodeJsModuleBridge.call1(targetConsole, "count", NodeJsModuleBridge.fromString(label))
    }

    override fun countReset(label: String) {
        NodeJsModuleBridge.call1(targetConsole, "countReset", NodeJsModuleBridge.fromString(label))
    }

    override fun group(vararg labels: Any?) {
        callVariadic("group", labels)
    }

    override fun groupEnd() {
        NodeJsModuleBridge.call0(targetConsole, "groupEnd")
    }

    override fun clear() {
        NodeJsModuleBridge.call0(targetConsole, "clear")
    }

    override fun createConsole(stdout: KNodeWritable, stderr: KNodeWritable): KNodeConsoleModule {
        val rawOut = wrapWritableAsNodeStream(stdout)
        val rawErr = if (stderr === stdout) rawOut else wrapWritableAsNodeStream(stderr)
        val instance = NodeJsModuleBridge.construct2(rawModule, "Console", rawOut, rawErr)
        return NodeJsConsoleModule(instance)
    }

    private fun wrapWritableAsNodeStream(writable: KNodeWritable): JsAny {
        if (writable is NodeJsNativeStreamOwner) return writable.rawStream
        val streamMod = NodeJsModuleBridge.requireBuiltin("node:stream")
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(
            opts,
            "write",
            NodeJsModuleBridge.fn3 { chunk, _, cb ->
                try {
                    writable.write(NodeJsHelpers.toKNodeBufferAny(chunk))
                    invokeCb(cb, null)
                } catch (t: Throwable) {
                    invokeCb(cb, NodeJsModuleBridge.toJsError(t))
                }
            }
        )
        return NodeJsModuleBridge.construct1(streamMod, "Writable", opts)
    }

    private fun invokeCb(cb: JsAny?, arg: JsAny?) {
        if (cb == null) return
        val w = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(w, "fn", cb)
        if (arg == null) NodeJsModuleBridge.call0(w, "fn") else NodeJsModuleBridge.call1(w, "fn", arg)
    }

    private fun callVariadic(method: String, args: Array<out Any?>) {
        val arr = NodeJsModuleBridge.newArray()
        for (a in args) {
            NodeJsModuleBridge.arrayPush(arr, NodeJsHelpers.toJsValue(a))
        }
        NodeJsModuleBridge.callApply(targetConsole, method, arr)
    }
}
