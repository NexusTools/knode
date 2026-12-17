@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.web

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

internal expect object WebPlatformBridge {
    fun globalThisObject(): JsAny
    fun navigatorObject(): JsAny?
    fun performanceObject(): JsAny?
    fun consoleObject(): JsAny?
    fun cryptoObject(): JsAny?
    fun locationHostname(): String?
    fun isMainBrowserThread(): Boolean

    fun isNullOrUndefined(value: JsAny?): Boolean
    fun typeOf(value: JsAny?): String
    fun isArray(value: JsAny?): Boolean
    fun isUint8Array(value: JsAny?): Boolean

    fun newObject(): JsAny
    fun newArray(): JsAny
    fun arrayPush(array: JsAny, item: JsAny?)
    fun arrayLength(array: JsAny): Int
    fun arrayGet(array: JsAny, index: Int): JsAny?

    fun getProp(target: JsAny, name: String): JsAny?
    fun setProp(target: JsAny, name: String, value: JsAny?)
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
    fun arrayBufferToKNodeBuffer(rawArrayBuffer: JsAny): KNodeBuffer
    fun copyUint8ArrayInto(raw: JsAny, target: KNodeBuffer, targetOffset: Int): Int

    fun call0(target: JsAny, method: String): JsAny?
    fun call1(target: JsAny, method: String, arg0: JsAny?): JsAny?
    fun call2(target: JsAny, method: String, arg0: JsAny?, arg1: JsAny?): JsAny?
    fun call3(target: JsAny, method: String, arg0: JsAny?, arg1: JsAny?, arg2: JsAny?): JsAny?
    fun callApply(target: JsAny, method: String, argsArray: JsAny): JsAny?

    fun construct0(owner: JsAny, ctorName: String): JsAny
    fun construct1(owner: JsAny, ctorName: String, arg0: JsAny?): JsAny
    fun construct2(owner: JsAny, ctorName: String, arg0: JsAny?, arg1: JsAny?): JsAny

    fun fn0(block: () -> Unit): JsAny
    fun fn1(block: (JsAny?) -> Unit): JsAny
    fun fn2(block: (JsAny?, JsAny?) -> Unit): JsAny
    fun fn1Ret(block: (JsAny?) -> JsAny?): JsAny
    fun fn2Ret(block: (JsAny?, JsAny?) -> JsAny?): JsAny

    fun <T> promiseToKNode(
        rawPromise: JsAny,
        syscall: String = "web",
        path: String? = null,
        mapper: (JsAny?) -> T
    ): KNodePromise<T>

    fun <T> promiseToKNodeFinally(
        rawPromise: JsAny,
        syscall: String = "web",
        path: String? = null,
        onFinally: () -> Unit,
        mapper: (JsAny?) -> T
    ): KNodePromise<T>

    fun knodeToJsPromise(promise: KNodePromise<Unit>): JsAny

    fun mapWebFailure(
        rawError: JsAny?,
        fallbackMessage: String = "Web API error",
        syscall: String = "web",
        path: String? = null
    ): Throwable

    fun toJsError(throwable: Throwable): JsAny

    fun currentTimeMillis(): Double
    fun performanceNow(): Double
    fun performanceTimeOrigin(): Double
    fun detectEndiannessBig(): Boolean
    fun deviceMemoryGb(): Double?
    fun hardwareConcurrency(): Int
    fun userAgent(): String
    fun navigatorPlatform(): String
    fun currentArch(): String
    fun performanceMemoryInfo(): Pair<Long, Long>?

    fun queueMicrotask(block: () -> Unit)
    fun setTimeout(delayMs: Long, block: () -> Unit): JsAny
    fun clearTimeout(handle: JsAny)
    fun setInterval(intervalMs: Long, block: () -> Unit): JsAny
    fun clearInterval(handle: JsAny)
    fun scheduleImmediate(block: () -> Unit): () -> Unit

    fun cryptoGetRandomValues(size: Int): ByteArray
    fun cryptoRandomUuid(): String
    fun cryptoSubtleAvailable(): Boolean
    fun cryptoSubtlePbkdf2(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        iterations: Int,
        keylen: Int,
        hashName: String
    ): KNodePromise<KNodeBuffer>

    fun cryptoSubtleHkdf(
        hashName: String,
        ikm: KNodeBuffer,
        salt: KNodeBuffer,
        info: KNodeBuffer,
        keylen: Int
    ): KNodePromise<KNodeBuffer>

    fun cryptoSubtleGenerateKeyPair(
        type: String,
        modulusLength: Int,
        publicExponent: Int,
        namedCurve: String?
    ): KNodePromise<KNodeCryptoKeyPair>

    fun opfsGetRootDirectory(): KNodePromise<JsAny>
    fun collectAsyncIterable(iterable: JsAny): KNodePromise<List<JsAny>>
    fun showOpenFilePicker(multiple: Boolean): KNodePromise<List<JsAny>>
    fun showSaveFilePicker(suggestedName: String?): KNodePromise<JsAny>
    fun showDirectoryPicker(): KNodePromise<JsAny>

    fun zlibCompressionSupported(): Boolean
    fun zlibTransformAll(compress: Boolean, format: String, input: KNodeBuffer): KNodePromise<KNodeBuffer>
    fun createCompressionStream(format: String): JsAny
    fun createDecompressionStream(format: String): JsAny

    fun webFetch(
        url: String,
        method: String,
        headers: Map<String, String>,
        body: KNodeBuffer?,
        redirect: String,
        signal: KNodeAbortSignal?,
        cache: String = "default"
    ): KNodePromise<JsAny>

    fun createHeaders(init: Map<String, String>): JsAny
    fun createUrl(input: String, base: String?): JsAny
    fun createUrlSearchParams(init: String): JsAny
    fun createTextEncoder(): JsAny
    fun createTextDecoder(label: String, fatal: Boolean, ignoreBOM: Boolean): JsAny
    fun createWebWorker(scriptUrl: String, name: String?): JsAny
    fun createMessageChannel(): JsAny
    fun createPerformanceObserver(callback: (List<JsAny>) -> Unit): JsAny
    fun encodeIntoBuffer(encoder: JsAny, source: String, destination: KNodeBuffer): Pair<Int, Int>
}
