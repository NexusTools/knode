@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

internal class JsArrayListView(
    val raw: JsAny
) : AbstractMutableList<Any?>(), RandomAccess {
    override val size: Int
        get() = KNodeJsInterop.arrayLength(raw)

    override operator fun get(index: Int): Any? {
        val len = size
        if (index !in 0 until len) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $len")
        }
        return JsValueInteropSupport.fromJsLazy(KNodeJsInterop.arrayGet(raw, index))
    }

    override operator fun set(index: Int, element: Any?): Any? {
        val len = size
        if (index !in 0 until len) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $len")
        }
        val prev = JsValueInteropSupport.fromJsLazy(KNodeJsInterop.arrayGet(raw, index))
        KNodeJsInterop.arraySet(raw, index, JsValueInteropSupport.toJsForJson(element))
        return prev
    }

    override fun add(index: Int, element: Any?) {
        val len = size
        if (index !in 0..len) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $len")
        }
        val jsVal = JsValueInteropSupport.toJsForJson(element)
        if (index == len) {
            KNodeJsInterop.arrayPushSentinel(raw, jsVal)
        } else {
            KNodeJsInterop.arrayInsertAt(raw, index, jsVal)
        }
    }

    override fun removeAt(index: Int): Any? {
        val len = size
        if (index !in 0 until len) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $len")
        }
        return JsValueInteropSupport.fromJsLazy(KNodeJsInterop.arrayRemoveAt(raw, index))
    }
}
