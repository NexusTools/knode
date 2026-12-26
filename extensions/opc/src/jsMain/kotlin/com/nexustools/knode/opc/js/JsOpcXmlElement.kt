@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.opc.js

import com.nexustools.knode.opc.js.internal.dynamicToStringMap
import com.nexustools.knode.opc.js.internal.stringMapToJsObject
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

/**
 * JS-exported XML element tree node.
 */
@JsExport
@JsName("OpcXmlElement")
class JsOpcXmlElement(
    val tagName: String,
    attributes: Any? = null,
    children: Array<JsOpcXmlElement> = emptyArray(),
    var textContent: String = ""
) {
    private val attributesMap: LinkedHashMap<String, String> =
        dynamicToStringMap(attributes.asDynamic())

    private val childrenList: MutableList<JsOpcXmlElement> = children.toMutableList()

    val attributes: Any
        get() = stringMapToJsObject(attributesMap)

    val children: Array<JsOpcXmlElement>
        get() = childrenList.toTypedArray()

    fun attr(name: String): String? = attributesMap[name]

    fun setAttr(name: String, value: String): JsOpcXmlElement {
        attributesMap[name] = value
        return this
    }

    fun removeAttr(name: String): String? = attributesMap.remove(name)

    fun attributeNames(): Array<String> = attributesMap.keys.toTypedArray()

    fun addChild(child: JsOpcXmlElement): JsOpcXmlElement {
        childrenList.add(child)
        return this
    }

    fun firstChild(tag: String): JsOpcXmlElement? =
        childrenList.firstOrNull { it.tagName == tag }

    fun childrenNamed(tag: String): Array<JsOpcXmlElement> =
        childrenList.filter { it.tagName == tag }.toTypedArray()
}
