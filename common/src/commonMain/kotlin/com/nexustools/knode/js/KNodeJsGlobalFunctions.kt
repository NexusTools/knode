package com.nexustools.knode.js

import com.nexustools.knode.loop.KNodeImmediateHandle
import com.nexustools.knode.loop.KNodeTimerHandle

expect fun encodeURI(uri: String): String

expect fun decodeURI(encodedURI: String): String

expect fun encodeURIComponent(uriComponent: String): String

expect fun decodeURIComponent(encodedURIComponent: String): String

expect fun atob(encodedData: String): String

expect fun btoa(stringToEncode: String): String

expect fun parseInt(string: String, radix: Int = 0): Double

expect fun parseFloat(string: String): Double

expect fun isNaN(number: Double): Boolean

expect fun isFinite(number: Double): Boolean

expect fun queueMicrotask(callback: () -> Unit)

expect fun structuredClone(value: Any?): Any?

expect fun setTimeout(callback: () -> Unit, delayMs: Long = 0L): KNodeTimerHandle

expect fun setTimeout(delayMs: Long, callback: () -> Unit): KNodeTimerHandle

expect fun clearTimeout(handle: KNodeTimerHandle)

expect fun setInterval(callback: () -> Unit, intervalMs: Long = 0L): KNodeTimerHandle

expect fun setInterval(intervalMs: Long, callback: () -> Unit): KNodeTimerHandle

expect fun clearInterval(handle: KNodeTimerHandle)

expect fun setImmediate(callback: () -> Unit): KNodeImmediateHandle

expect fun clearImmediate(handle: KNodeImmediateHandle)
