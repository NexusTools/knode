@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

internal expect object NodeJsModuleBridge {
    fun requireBuiltin(id: String): JsAny
    fun requireBuiltinOrNull(id: String): JsAny?
    fun globalThisObject(): JsAny
    fun globalProcessObject(): JsAny
    fun globalConsoleObject(): JsAny
    fun globalPerformanceObject(): JsAny
    fun globalFetchNamespace(): JsAny

    fun isNullOrUndefined(value: JsAny?): Boolean
    fun typeOf(value: JsAny?): String
    fun isArray(value: JsAny?): Boolean
    fun isBufferOrUint8Array(value: JsAny?): Boolean

    fun newObject(): JsAny
    fun newArray(): JsAny
    fun arrayPush(array: JsAny, item: JsAny?)
    fun arrayLength(array: JsAny): Int
    fun arrayGet(array: JsAny, index: Int): JsAny?

    fun getProp(target: JsAny, name: String): JsAny?
    fun setProp(target: JsAny, name: String, value: JsAny?)
    fun deleteProp(target: JsAny, name: String)
    fun hasProp(target: JsAny, name: String): Boolean
    fun objectKeys(target: JsAny): List<String>

    fun fromString(value: String): JsAny
    fun fromInt(value: Int): JsAny
    fun fromDouble(value: Double): JsAny
    fun fromBoolean(value: Boolean): JsAny

    fun asString(value: JsAny?): String?
    fun asInt(value: JsAny?): Int?
    fun asDouble(value: JsAny?): Double?
    fun asBoolean(value: JsAny?): Boolean?

    fun toUint8Array(buffer: KNodeBuffer): JsAny
    fun bytesToUint8Array(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): JsAny
    fun fromUint8Array(raw: JsAny): KNodeBuffer
    fun copyUint8ArrayInto(raw: JsAny, target: KNodeBuffer, targetOffset: Int): Int

    fun call0(target: JsAny, method: String): JsAny?
    fun call1(target: JsAny, method: String, arg0: JsAny?): JsAny?
    fun call2(target: JsAny, method: String, arg0: JsAny?, arg1: JsAny?): JsAny?
    fun call3(target: JsAny, method: String, arg0: JsAny?, arg1: JsAny?, arg2: JsAny?): JsAny?
    fun call4(target: JsAny, method: String, arg0: JsAny?, arg1: JsAny?, arg2: JsAny?, arg3: JsAny?): JsAny?
    fun call5(target: JsAny, method: String, arg0: JsAny?, arg1: JsAny?, arg2: JsAny?, arg3: JsAny?, arg4: JsAny?): JsAny?
    fun callApply(target: JsAny, method: String, argsArray: JsAny): JsAny?

    fun construct0(owner: JsAny, ctorName: String): JsAny
    fun construct1(owner: JsAny, ctorName: String, arg0: JsAny?): JsAny
    fun construct2(owner: JsAny, ctorName: String, arg0: JsAny?, arg1: JsAny?): JsAny
    fun construct3(owner: JsAny, ctorName: String, arg0: JsAny?, arg1: JsAny?, arg2: JsAny?): JsAny

    fun fn0(block: () -> Unit): JsAny
    fun fn1(block: (JsAny?) -> Unit): JsAny
    fun fn2(block: (JsAny?, JsAny?) -> Unit): JsAny
    fun fn3(block: (JsAny?, JsAny?, JsAny?) -> Unit): JsAny
    fun fn4(block: (JsAny?, JsAny?, JsAny?, JsAny?) -> Unit): JsAny
    fun fn1Ret(block: (JsAny?) -> JsAny?): JsAny
    fun fn2Ret(block: (JsAny?, JsAny?) -> JsAny?): JsAny
    fun fn3Ret(block: (JsAny?, JsAny?, JsAny?) -> JsAny?): JsAny

    fun <T> promiseToKNode(rawPromise: JsAny, mapper: (JsAny?) -> T): KNodePromise<T>
    fun <T> promiseToKNodeFinally(rawPromise: JsAny, onFinally: () -> Unit, mapper: (JsAny?) -> T): KNodePromise<T>
    fun <T> callbackPromise(invoke: (cb: JsAny) -> Unit, mapper: (JsAny?) -> T): KNodePromise<T>
    fun runThrowing(block: () -> JsAny?): JsAny?
    fun mapJsFailure(rawError: JsAny?, fallbackMessage: String = "Node.js error"): Throwable
    fun toJsError(throwable: Throwable): JsAny

    fun currentTimeMillis(): Double
    fun hrtimeNanos(): Double
    fun queueMicrotask(block: () -> Unit)
    fun currentPlatform(): String
    fun currentArch(): String
}
