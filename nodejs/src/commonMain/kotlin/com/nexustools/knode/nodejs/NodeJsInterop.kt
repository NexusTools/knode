@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.model.KNodeCpuInfo
import com.nexustools.knode.model.KNodeFsStats
import com.nexustools.knode.model.KNodeHttpRequestOptions
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

// ── Module loading & globals ──

internal expect fun loadNodeBuiltinRaw(id: String): JsAny

internal expect fun loadNodeBuiltinOrNullRaw(id: String): JsAny?

internal expect fun <T : JsAny> castJsAny(raw: JsAny): T

internal inline fun <T : JsAny> loadNodeBuiltin(id: String): T =
    castJsAny(loadNodeBuiltinRaw(id))

internal expect fun jsGlobalProcess(): NodeProcessExternal

internal expect fun jsGlobalConsole(): NodeConsoleExternal

internal expect fun jsGlobalPerformance(): NodePerformanceExternal

internal expect fun jsGlobalFetchNamespace(): NodeFetchModuleExternal

internal expect fun jsDateNow(): Double

internal expect fun jsHrtimeNanos(): Double

internal expect fun jsCurrentPlatform(): String

internal expect fun jsCurrentArch(): String

// ── Error normalization ──

internal expect fun normalizeNodeThrowable(t: Throwable): Throwable

internal inline fun <R> mapNodeError(block: () -> R): R {
    try {
        return block()
    } catch (t: Throwable) {
        throw normalizeNodeThrowable(t)
    }
}

internal expect fun <R> mapAnyNodeError(block: () -> R): R

internal expect fun mapJsFailure(rawError: JsAny?, fallbackMessage: String = "Node.js error"): Throwable

internal expect fun toJsError(throwable: Throwable): JsAny

// ── JS primitives, collections & dynamic dictionary helpers ──

internal expect fun jsIsNullOrUndefined(value: JsAny?): Boolean

internal expect fun jsStrictEquals(a: JsAny, b: JsAny): Boolean

internal expect fun jsTypeOf(value: JsAny?): String

internal expect fun jsIsArray(value: JsAny?): Boolean

internal expect fun jsIsUint8Array(value: JsAny?): Boolean

internal expect fun jsHasFunction(target: JsAny, name: String): Boolean

internal expect fun newJsObject(): JsAny

internal inline fun <T : JsAny> newJsObjectAs(): T = castJsAny(newJsObject())

internal expect fun newJsArray(): JsAny

internal expect fun jsArrayPush(array: JsAny, item: JsAny?)

internal expect fun jsArrayLength(array: JsAny): Int

internal expect fun jsArrayGet(array: JsAny, index: Int): JsAny?

internal expect fun jsArrayFromIterable(iterable: JsAny?): JsAny?

internal expect fun jsGetProp(target: JsAny, name: String): JsAny?

internal expect fun jsSetProp(target: JsAny, name: String, value: JsAny?)

internal expect fun jsDeleteProp(target: JsAny, name: String)

internal expect fun jsObjectKeys(target: JsAny): List<String>

internal expect fun jsFromString(value: String): JsAny

internal expect fun jsFromInt(value: Int): JsAny

internal expect fun jsFromDouble(value: Double): JsAny

internal expect fun jsFromBoolean(value: Boolean): JsAny

internal expect fun jsBigInt(decimalString: String): JsAny

internal expect fun rawThrowableOrNull(raw: JsAny?): Throwable?

internal expect fun jsAsString(value: JsAny?): String?

internal fun nodeToKotlinStringList(raw: JsAny?): List<String> {
    if (raw == null || jsIsNullOrUndefined(raw)) return emptyList()
    val len = jsArrayLength(raw)
    return List(len) { i -> jsAsString(jsArrayGet(raw, i)) ?: "" }
}

internal expect fun jsAsInt(value: JsAny?): Int?

internal expect fun jsAsDouble(value: JsAny?): Double?

internal expect fun jsAsBoolean(value: JsAny?): Boolean?

internal expect fun jsJsonParse(text: String): JsAny?

internal expect fun jsJsonStringify(value: JsAny?): String?

// ── Typed constructor & function invocation ──

internal expect fun jsConstruct0(ctor: JsAny): JsAny

internal expect fun jsConstruct1(ctor: JsAny, arg0: JsAny?): JsAny

internal expect fun jsConstruct2(ctor: JsAny, arg0: JsAny?, arg1: JsAny?): JsAny

internal expect fun jsNewRegExp(pattern: String): JsAny

internal expect fun jsNewAbortController(): NodeAbortControllerExternal

internal expect fun jsNewUint8ArrayView(arrayBuffer: JsAny): JsAny

internal expect fun jsNewPromise(executor: JsAny): JsAny

internal expect fun jsCallFn0(fn: JsAny): JsAny?

internal expect fun jsCallFn1(fn: JsAny, arg0: JsAny?): JsAny?

internal expect fun jsCallFn2(fn: JsAny, arg0: JsAny?, arg1: JsAny?): JsAny?

internal expect fun jsCallMethodApply(target: JsAny, method: String, argsArray: JsAny): JsAny?

// ── Callbacks ──

internal expect fun jsFn0(block: () -> Unit): JsAny

internal expect fun jsFn0Ret(block: () -> JsAny?): JsAny

internal expect fun jsFn1(block: (JsAny?) -> Unit): JsAny

internal expect fun jsFn2(block: (JsAny?, JsAny?) -> Unit): JsAny

internal expect fun jsFn3(block: (JsAny?, JsAny?, JsAny?) -> Unit): JsAny

internal expect fun jsFn4(block: (JsAny?, JsAny?, JsAny?, JsAny?) -> Unit): JsAny

internal expect fun jsFn1Ret(block: (JsAny?) -> JsAny?): JsAny

internal expect fun jsFn2Ret(block: (JsAny?, JsAny?) -> JsAny?): JsAny

internal expect fun jsFn3Ret(block: (JsAny?, JsAny?, JsAny?) -> JsAny?): JsAny

// ── Zero-copy / 1-hop buffer bridges ──

internal expect fun kBufferToJsView(buffer: KNodeBuffer): JsAny

internal expect fun bytesToJsView(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): JsAny

internal expect fun jsViewToKBuffer(raw: JsAny): KNodeBuffer

internal expect fun copyJsViewInto(
    raw: JsAny,
    target: KNodeBuffer,
    targetOffset: Int,
    maxCount: Int = Int.MAX_VALUE
): Int

internal expect fun allocReadTargetView(buffer: KNodeBuffer, offset: Int, length: Int): JsAny

internal expect fun commitReadTargetView(view: JsAny, bytesRead: Int, buffer: KNodeBuffer, offset: Int)

// ── Promises & opaque Kotlin refs ──

internal expect fun <T> jsPromiseToKNode(rawPromise: JsAny, mapper: (JsAny?) -> T): KNodePromise<T>

internal expect fun <T> jsPromiseToKNodeFinally(
    rawPromise: JsAny,
    onFinally: () -> Unit,
    mapper: (JsAny?) -> T
): KNodePromise<T>

internal expect fun <T> jsCallbackPromise(invoke: (cb: JsAny) -> Unit, mapper: (JsAny?) -> T): KNodePromise<T>

internal expect fun toOpaqueKotlinRef(value: Any): JsAny

internal expect fun fromOpaqueKotlinRef(ref: JsAny?): Any?

// ── Targeted 1-hop compound platform helpers ──

internal expect fun pathJoinVararg(pathMod: NodePathExternal, paths: Array<out String>): String

internal expect fun pathResolveVararg(pathMod: NodePathExternal, paths: Array<out String>): String

internal expect fun osCpusFast(osMod: NodeOsExternal): List<KNodeCpuInfo>

internal expect fun fsStatSyncFast(fsMod: NodeFsExternal, path: String): KNodeFsStats

internal expect fun fsLstatSyncFast(fsMod: NodeFsExternal, path: String): KNodeFsStats

internal expect fun mapStatsFast(raw: JsAny): KNodeFsStats

internal expect fun netConnectPortHostFast(
    netMod: NodeNetExternal,
    port: Int,
    host: String,
    callback: (() -> Unit)?
): NodeNetSocketExternal

internal expect fun netConnectOptionsFast(
    netMod: NodeNetExternal,
    options: KNodeNetConnectOptions,
    callback: (() -> Unit)?
): NodeNetSocketExternal

internal expect fun httpRequestFast(
    httpMod: NodeHttpExternal,
    isGet: Boolean,
    url: String,
    options: KNodeHttpRequestOptions,
    callback: JsAny?
): NodeHttpClientRequestExternal

internal expect fun consoleCallVariadic(target: NodeConsoleExternal, method: String, args: Array<out Any?>)

internal expect fun utilFormatVariadic(utilMod: NodeUtilExternal, format: String, args: Array<out Any?>): String
