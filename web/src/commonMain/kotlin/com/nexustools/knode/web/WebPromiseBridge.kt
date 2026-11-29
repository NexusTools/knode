@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.web

import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 bridge converting native browser `Promise` values into [KNodePromise] microtask chains.
 */
object WebPromiseBridge {
    internal fun <T> fromJsPromise(
        rawPromise: JsAny,
        syscall: String = "web",
        path: String? = null,
        mapper: (JsAny?) -> T
    ): KNodePromise<T> = WebPlatformBridge.promiseToKNode(rawPromise, syscall, path, mapper)

    internal fun <T> fromJsPromiseFinally(
        rawPromise: JsAny,
        syscall: String = "web",
        path: String? = null,
        onFinally: () -> Unit,
        mapper: (JsAny?) -> T
    ): KNodePromise<T> = WebPlatformBridge.promiseToKNodeFinally(rawPromise, syscall, path, onFinally, mapper)

    internal fun toJsPromise(promise: KNodePromise<Unit>): JsAny =
        WebPlatformBridge.knodeToJsPromise(promise)

    fun <T> resolved(value: T): KNodePromise<T> = KNodePromise.resolve(value)

    fun <T> rejected(reason: Throwable): KNodePromise<T> = KNodePromise.reject(reason)

    fun queueMicrotask(block: () -> Unit) {
        WebPlatformBridge.queueMicrotask(block)
    }
}
