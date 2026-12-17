@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeConsoleModule
import com.nexustools.knode.io.KNodeWritable
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:console`.
 */
class NodeJsConsoleModule private constructor(
    private val consoleInstanceOverride: NodeConsoleExternal?
) : KNodeConsoleModule {
    constructor() : this(consoleInstanceOverride = null)

    private var cachedModule: NodeConsoleExternal? = null

    private inline fun rawModule(): NodeConsoleExternal =
        cachedModule ?: loadNodeBuiltin<NodeConsoleExternal>("node:console").also { cachedModule = it }

    private inline fun target(): NodeConsoleExternal =
        consoleInstanceOverride ?: rawModule()

    override fun log(vararg args: Any?) {
        consoleCallVariadic(target(), "log", args)
    }

    override fun info(vararg args: Any?) {
        consoleCallVariadic(target(), "info", args)
    }

    override fun warn(vararg args: Any?) {
        consoleCallVariadic(target(), "warn", args)
    }

    override fun error(vararg args: Any?) {
        consoleCallVariadic(target(), "error", args)
    }

    override fun debug(vararg args: Any?) {
        consoleCallVariadic(target(), "debug", args)
    }

    override fun trace(vararg args: Any?) {
        consoleCallVariadic(target(), "trace", args)
    }

    override fun assert(condition: Boolean, vararg args: Any?) {
        val arr = newJsArray()
        jsArrayPush(arr, jsFromBoolean(condition))
        for (a in args) {
            jsArrayPush(arr, NodeJsHelpers.toJsValue(a))
        }
        jsCallMethodApply(target(), "assert", arr)
    }

    override fun time(label: String) {
        target().time(label)
    }

    override fun timeLog(label: String, vararg args: Any?) {
        val arr = newJsArray()
        jsArrayPush(arr, jsFromString(label))
        for (a in args) {
            jsArrayPush(arr, NodeJsHelpers.toJsValue(a))
        }
        jsCallMethodApply(target(), "timeLog", arr)
    }

    override fun timeEnd(label: String) {
        target().timeEnd(label)
    }

    override fun count(label: String) {
        target().count(label)
    }

    override fun countReset(label: String) {
        target().countReset(label)
    }

    override fun group(vararg labels: Any?) {
        consoleCallVariadic(target(), "group", labels)
    }

    override fun groupEnd() {
        target().groupEnd()
    }

    override fun clear() {
        target().clear()
    }

    override fun createConsole(stdout: KNodeWritable, stderr: KNodeWritable): KNodeConsoleModule {
        val rawOut = wrapWritableAsNodeStream(stdout)
        val rawErr = if (stderr === stdout) rawOut else wrapWritableAsNodeStream(stderr)
        val instance = castJsAny<NodeConsoleExternal>(jsConstruct2(rawModule().Console, rawOut, rawErr))
        return NodeJsConsoleModule(instance)
    }

    private fun wrapWritableAsNodeStream(writable: KNodeWritable): JsAny {
        if (writable is NodeJsNativeStreamOwner) return writable.rawStream
        val streamMod = loadNodeBuiltin<NodeStreamModuleExternal>("node:stream")
        val opts = newJsObjectAs<NodeStreamOptionsExternal>()
        opts.write = jsFn3 { chunk, _, cb ->
            try {
                writable.write(NodeJsHelpers.toKNodeBufferAny(chunk))
                cb?.let { jsCallFn0(it) }
            } catch (t: Throwable) {
                cb?.let { jsCallFn1(it, toJsError(t)) }
            }
        }
        return jsConstruct1(streamMod.Writable, opts)
    }
}
