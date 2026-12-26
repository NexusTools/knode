@file:OptIn(kotlin.time.ExperimentalTime::class)
@file:kotlin.jvm.JvmName("KNodeJsGlobalFunctionsJvmKt")

package com.nexustools.knode.js

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeImmediateHandle
import com.nexustools.knode.loop.KNodeTimerHandle

actual fun encodeURI(uri: String): String = DefaultSystemJsRuntime.encodeURI(uri)

actual fun decodeURI(encodedURI: String): String = DefaultSystemJsRuntime.decodeURI(encodedURI)

actual fun encodeURIComponent(uriComponent: String): String = DefaultSystemJsRuntime.encodeURIComponent(uriComponent)

actual fun decodeURIComponent(encodedURIComponent: String): String =
    DefaultSystemJsRuntime.decodeURIComponent(encodedURIComponent)

actual fun atob(encodedData: String): String = DefaultSystemJsRuntime.atob(encodedData)

actual fun btoa(stringToEncode: String): String = DefaultSystemJsRuntime.btoa(stringToEncode)

actual fun parseInt(string: String, radix: Int): Double = DefaultSystemJsRuntime.parseInt(string, radix)

actual fun parseFloat(string: String): Double = DefaultSystemJsRuntime.parseFloat(string)

actual fun isNaN(number: Double): Boolean = DefaultSystemJsRuntime.isNaN(number)

actual fun isFinite(number: Double): Boolean = DefaultSystemJsRuntime.isFinite(number)

actual fun queueMicrotask(callback: () -> Unit) {
    KNodeEventLoop.current().enqueueMicrotask(callback)
}

actual fun structuredClone(value: Any?): Any? = DefaultSystemJsRuntime.structuredClone(value)

actual fun setTimeout(callback: () -> Unit, delayMs: Long): KNodeTimerHandle =
    KNodeEventLoop.current().setTimeout(delayMs, callback)

actual fun setTimeout(delayMs: Long, callback: () -> Unit): KNodeTimerHandle =
    KNodeEventLoop.current().setTimeout(delayMs, callback)

actual fun clearTimeout(handle: KNodeTimerHandle) {
    handle.cancel()
}

actual fun setInterval(callback: () -> Unit, intervalMs: Long): KNodeTimerHandle =
    KNodeEventLoop.current().setInterval(intervalMs, callback)

actual fun setInterval(intervalMs: Long, callback: () -> Unit): KNodeTimerHandle =
    KNodeEventLoop.current().setInterval(intervalMs, callback)

actual fun clearInterval(handle: KNodeTimerHandle) {
    handle.cancel()
}

actual fun setImmediate(callback: () -> Unit): KNodeImmediateHandle =
    KNodeEventLoop.current().setImmediate(callback)

actual fun clearImmediate(handle: KNodeImmediateHandle) {
    handle.cancel()
}
