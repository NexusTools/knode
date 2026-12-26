@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

internal class JsObjectMapView(
    val raw: JsAny
) : AbstractMutableMap<String, Any?>() {
    override val size: Int
        get() = KNodeJsInterop.objectKeysCount(raw)

    override fun containsKey(key: String): Boolean =
        KNodeJsInterop.hasOwnProperty(raw, key)

    override operator fun get(key: String): Any? {
        if (!KNodeJsInterop.hasOwnProperty(raw, key)) return null
        return JsValueInteropSupport.fromJsLazy(KNodeJsInterop.getProp(raw, key))
    }

    override fun put(key: String, value: Any?): Any? {
        val prev = if (KNodeJsInterop.hasOwnProperty(raw, key)) {
            JsValueInteropSupport.fromJsLazy(KNodeJsInterop.getProp(raw, key))
        } else {
            null
        }
        if (value === Unit) {
            KNodeJsInterop.setPropUndefined(raw, key)
        } else {
            KNodeJsInterop.setProp(raw, key, JsValueInteropSupport.toJsForJson(value))
        }
        return prev
    }

    override fun remove(key: String): Any? {
        if (!KNodeJsInterop.hasOwnProperty(raw, key)) return null
        val prev = JsValueInteropSupport.fromJsLazy(KNodeJsInterop.getProp(raw, key))
        KNodeJsInterop.deleteProp(raw, key)
        return prev
    }

    override val entries: MutableSet<MutableMap.MutableEntry<String, Any?>>
        get() = EntrySet()

    private inner class EntrySet : AbstractMutableSet<MutableMap.MutableEntry<String, Any?>>() {
        override val size: Int
            get() = KNodeJsInterop.objectKeysCount(raw)

        override fun add(element: MutableMap.MutableEntry<String, Any?>): Boolean {
            put(element.key, element.value)
            return true
        }

        override fun iterator(): MutableIterator<MutableMap.MutableEntry<String, Any?>> {
            val keys = KNodeJsInterop.objectKeys(raw)
            return object : MutableIterator<MutableMap.MutableEntry<String, Any?>> {
                private var idx = 0
                private var lastKey: String? = null

                override fun hasNext(): Boolean = idx < keys.size

                override fun next(): MutableMap.MutableEntry<String, Any?> {
                    val key = keys[idx++]
                    lastKey = key
                    return object : MutableMap.MutableEntry<String, Any?> {
                        override val key: String = key
                        override val value: Any?
                            get() = get(key)

                        override fun setValue(newValue: Any?): Any? = put(key, newValue)
                    }
                }

                override fun remove() {
                    val k = lastKey ?: throw IllegalStateException("next() must be called before remove()")
                    this@JsObjectMapView.remove(k)
                    lastKey = null
                }
            }
        }
    }
}
