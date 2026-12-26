@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.parser.ToolCallChunk
import com.nexustools.knode.aitooling.parser.ToolCallEnd
import com.nexustools.knode.aitooling.parser.ToolCallStart
import com.nexustools.knode.aitooling.parser.ToolParser
import com.nexustools.knode.events.KNodeEventListener
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("ToolParser")
class JsToolParser(
    registeredTools: Array<String> = emptyArray()
) {
    private val delegate = ToolParser(registeredTools.toList())
    private val listenerWrappers = LinkedHashMap<String, MutableList<Pair<(dynamic) -> Unit, KNodeEventListener>>>()

    fun setRegisteredTools(registeredTools: Array<String>) {
        delegate.setRegisteredTools(registeredTools.toList())
    }

    fun on(event: String, listener: (dynamic) -> Unit): JsToolParser {
        val wrapped = wrapListener(listener)
        listenerWrappers.getOrPut(event) { mutableListOf() }.add(listener to wrapped)
        delegate.on(event, wrapped)
        return this
    }

    fun addListener(event: String, listener: (dynamic) -> Unit): JsToolParser = on(event, listener)

    fun once(event: String, listener: (dynamic) -> Unit): JsToolParser {
        lateinit var wrapped: KNodeEventListener
        wrapped = KNodeEventListener { args ->
            removeWrapperEntry(event, listener)
            listener(mapEventArg(args.firstOrNull()))
        }
        listenerWrappers.getOrPut(event) { mutableListOf() }.add(listener to wrapped)
        delegate.once(event, wrapped)
        return this
    }

    fun off(event: String, listener: (dynamic) -> Unit): JsToolParser = removeListener(event, listener)

    fun removeListener(event: String, listener: (dynamic) -> Unit): JsToolParser {
        val entries = listenerWrappers[event] ?: return this
        val idx = entries.indexOfLast { it.first === listener }
        if (idx >= 0) {
            val (_, wrapped) = entries.removeAt(idx)
            delegate.removeListener(event, wrapped)
        }
        return this
    }

    fun removeAllListeners(event: String? = null): JsToolParser {
        if (event == null) {
            listenerWrappers.clear()
            delegate.removeAllListeners()
        } else {
            listenerWrappers.remove(event)
            delegate.removeAllListeners(event)
        }
        return this
    }

    fun listenerCount(event: String): Int = delegate.listenerCount(event)

    fun feed(chunk: String) {
        delegate.feed(chunk)
    }

    fun end() {
        delegate.end()
    }

    private fun wrapListener(listener: (dynamic) -> Unit): KNodeEventListener = KNodeEventListener { args ->
        listener(mapEventArg(args.firstOrNull()))
    }

    private fun removeWrapperEntry(event: String, listener: (dynamic) -> Unit) {
        val entries = listenerWrappers[event] ?: return
        val idx = entries.indexOfLast { it.first === listener }
        if (idx >= 0) {
            entries.removeAt(idx)
        }
    }

    private fun mapEventArg(arg: Any?): dynamic = when (arg) {
        is ToolCallStart -> JsToolCallStart(arg.id, arg.name)
        is ToolCallChunk -> JsToolCallChunk(arg.id, arg.chunk)
        is ToolCallEnd -> JsToolCallEnd(arg.id, arg.name, arg.args)
        else -> arg.asDynamic()
    }
}
