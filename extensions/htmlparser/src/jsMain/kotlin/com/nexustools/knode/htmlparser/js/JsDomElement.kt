@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.htmlparser.js

import com.nexustools.knode.htmlparser.DomElement
import com.nexustools.knode.htmlparser.DomNode
import com.nexustools.knode.htmlparser.DomUtils

/**
 * Element node (`type = TAG`, `SCRIPT`, or `STYLE`) carrying tag [name], plain JS object [attribs],
 * and child nodes [children].
 */
@JsExport
@JsName("DomElement")
class JsDomElement(
    name: String,
    attribs: dynamic = null,
    children: Array<JsDomNode> = emptyArray(),
    type: JsDomNodeType? = null
) : JsDomNode() {
    @JsExport.Ignore
    val rawElement: DomElement = run {
        val pending = consumePendingRawNode<DomElement>()
        if (pending != null) {
            pending
        } else {
            val elem = DomElement(
                name = name,
                attribs = jsDynamicToMutableStringMap(attribs),
                children = mutableListOf(),
                type = type?.toCommonNodeType() ?: DomElement.defaultTypeForName(name)
            )
            for (child in children) {
                runHtmlParserAction { DomUtils.appendChild(elem, child.raw) }
            }
            elem
        }
    }

    @JsExport.Ignore
    override val raw: DomNode
        get() = rawElement

    private var cachedAttribsTarget: dynamic = null
    private var cachedAttribsProxy: dynamic = null

    init {
        register(rawElement, this)
    }

    val name: String
        get() = rawElement.name

    val attribs: dynamic
        get() {
            var target = cachedAttribsTarget
            var proxy = cachedAttribsProxy
            if (proxy == null) {
                target = js("({})")
                proxy = createAttribsProxy(target, rawElement.attribs)
                cachedAttribsTarget = target
                cachedAttribsProxy = proxy
            }
            syncAttribsTargetFromMap(target, rawElement.attribs)
            return proxy
        }

    val children: Array<JsDomNode>
        get() {
            val list = rawElement.children
            return Array(list.size) { i -> wrap(list[i]) }
        }

    override val type: JsDomNodeType
        get() = rawElement.type.toJsNodeType()
}

internal fun jsDynamicToMutableStringMap(attribs: dynamic): MutableMap<String, String> {
    val map = linkedMapOf<String, String>()
    if (attribs == null || attribs === undefined) return map
    val keys = js("Object.keys(attribs)").unsafeCast<Array<String>>()
    for (key in keys) {
        val rawVal: dynamic = attribs[key]
        if (rawVal !== undefined && rawVal != null) {
            map[key] = rawVal.toString()
        }
    }
    return map
}

internal fun stringMapToJsObject(attribs: Map<String, String>): dynamic {
    val obj = js("({})")
    for ((k, v) in attribs) {
        obj[k] = v
    }
    return obj
}

private fun syncAttribsTargetFromMap(target: dynamic, map: MutableMap<String, String>) {
    val existingKeys = js("Object.keys(target)").unsafeCast<Array<String>>()
    for (key in existingKeys) {
        if (!map.containsKey(key)) {
            js("delete target[key]")
        }
    }
    for ((k, v) in map) {
        target[k] = v
    }
}

private fun createAttribsProxy(target: dynamic, map: MutableMap<String, String>): dynamic {
    val setTrap: (dynamic, dynamic, dynamic, dynamic) -> Boolean = { t, prop, value, _ ->
        if (js("typeof prop === 'string'") as Boolean) {
            val key = prop as String
            val strVal = if (value == null || value === undefined) "" else value.toString()
            map[key] = strVal
            t[key] = strVal
            true
        } else {
            js("Reflect.set(t, prop, value)") as Boolean
        }
    }
    val deleteTrap: (dynamic, dynamic) -> Boolean = { t, prop ->
        if (js("typeof prop === 'string'") as Boolean) {
            val key = prop as String
            map.remove(key)
        }
        js("Reflect.deleteProperty(t, prop)") as Boolean
    }
    val handler = js("({})")
    handler.set = setTrap
    handler.deleteProperty = deleteTrap
    return js("new Proxy(target, handler)")
}
