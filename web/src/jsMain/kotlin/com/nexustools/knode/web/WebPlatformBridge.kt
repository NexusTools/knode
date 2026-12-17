@file:OptIn(ExperimentalWasmJsInterop::class, ExperimentalWebApi::class)

package com.nexustools.knode.web

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.promise.KNodePromise
import js.buffer.ArrayBufferLike
import js.typedarrays.Uint8Array as JsWrapperUint8Array
import org.khronos.webgl.ArrayBuffer
import org.khronos.webgl.Int8Array
import org.khronos.webgl.Uint8Array
import web.compression.CompressionFormat
import web.compression.CompressionStream
import web.compression.DecompressionStream
import web.console.console
import web.crypto.crypto
import web.encoding.TextDecoder
import web.encoding.TextDecoderOptions
import web.encoding.TextEncoder
import web.experimental.ExperimentalWebApi
import web.fs.OpenFilePickerOptions
import web.fs.SaveFilePickerOptions
import web.fs.showDirectoryPickerAsync as browserShowDirectoryPickerAsync
import web.fs.showOpenFilePickerAsync as browserShowOpenFilePickerAsync
import web.fs.showSaveFilePickerAsync as browserShowSaveFilePickerAsync
import web.http.Headers
import web.messaging.MessageChannel
import web.navigator.navigator
import web.performance.PerformanceObserver
import web.performance.performance
import web.timers.Interval
import web.timers.Timeout
import web.timers.clearInterval as browserClearInterval
import web.timers.clearTimeout as browserClearTimeout
import web.timers.setInterval as browserSetInterval
import web.timers.setTimeout as browserSetTimeout
import web.url.URL
import web.url.URLSearchParams
import web.workers.Worker
import web.workers.WorkerOptions
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.Promise
import kotlin.js.unsafeCast

internal actual object WebPlatformBridge {
    actual fun globalThisObject(): JsAny = js("globalThis").unsafeCast<JsAny>()

    actual fun navigatorObject(): JsAny? = wrapNullable(
        if (js("typeof globalThis.navigator !== 'undefined'") as Boolean) navigator else null
    )

    actual fun performanceObject(): JsAny? = wrapNullable(
        if (js("typeof globalThis.performance !== 'undefined'") as Boolean) performance else null
    )

    actual fun consoleObject(): JsAny? = wrapNullable(
        if (js("typeof globalThis.console !== 'undefined'") as Boolean) console else null
    )

    actual fun cryptoObject(): JsAny? = wrapNullable(
        if (js("typeof globalThis.crypto !== 'undefined'") as Boolean) crypto else null
    )

    actual fun locationHostname(): String? =
        js("(typeof globalThis.location !== 'undefined' && globalThis.location.hostname) ? String(globalThis.location.hostname) : null") as? String

    actual fun isMainBrowserThread(): Boolean =
        js("typeof globalThis.WorkerGlobalScope === 'undefined'") as Boolean

    actual fun isNullOrUndefined(value: JsAny?): Boolean {
        val d: dynamic = value
        return d == null || d === undefined
    }

    actual fun typeOf(value: JsAny?): String {
        val d: dynamic = value
        return jsTypeOf(d)
    }

    actual fun isArray(value: JsAny?): Boolean {
        val d: dynamic = value
        return js("Array.isArray")(d) as Boolean
    }

    actual fun isUint8Array(value: JsAny?): Boolean {
        val d: dynamic = value
        return d != null && d !== undefined && (js("d instanceof Uint8Array") as Boolean)
    }

    actual fun newObject(): JsAny = js("({})").unsafeCast<JsAny>()

    actual fun newArray(): JsAny = js("([])").unsafeCast<JsAny>()

    actual fun arrayPush(array: JsAny, item: JsAny?) {
        val a: dynamic = array
        val v: dynamic = item
        a.push(v)
    }

    actual fun arrayLength(array: JsAny): Int {
        val a: dynamic = array
        return (a.length as Number).toInt()
    }

    actual fun arrayGet(array: JsAny, index: Int): JsAny? {
        val a: dynamic = array
        return wrapNullable(a[index])
    }

    actual fun getProp(target: JsAny, name: String): JsAny? {
        val t: dynamic = target
        return wrapNullable(t[name])
    }

    actual fun setProp(target: JsAny, name: String, value: JsAny?) {
        val t: dynamic = target
        val v: dynamic = value
        t[name] = v
    }

    actual fun hasProp(target: JsAny, name: String): Boolean {
        val t: dynamic = target
        return jsHasProp(t, name)
    }

    actual fun objectKeys(target: JsAny): List<String> {
        val t: dynamic = target
        val keys: dynamic = js("Object.keys")(t)
        val len = (keys.length as Number).toInt()
        return List(len) { i -> keys[i] as String }
    }

    actual fun fromString(value: String): JsAny = (value as Any).unsafeCast<JsAny>()
    actual fun fromInt(value: Int): JsAny = (value as Any).unsafeCast<JsAny>()
    actual fun fromDouble(value: Double): JsAny = (value as Any).unsafeCast<JsAny>()
    actual fun fromBoolean(value: Boolean): JsAny = (value as Any).unsafeCast<JsAny>()

    actual fun asString(value: JsAny?): String? {
        if (isNullOrUndefined(value)) return null
        val d: dynamic = value
        return d.toString() as String
    }

    actual fun asInt(value: JsAny?): Int? {
        if (isNullOrUndefined(value)) return null
        val d: dynamic = value
        return when (d) {
            is Number -> d.toInt()
            is Boolean -> if (d) 1 else 0
            else -> d.toString().toIntOrNull()
        }
    }

    actual fun asDouble(value: JsAny?): Double? {
        if (isNullOrUndefined(value)) return null
        val d: dynamic = value
        return when (d) {
            is Number -> d.toDouble()
            else -> d.toString().toDoubleOrNull()
        }
    }

    actual fun asBoolean(value: JsAny?): Boolean? {
        if (isNullOrUndefined(value)) return null
        val d: dynamic = value
        return if (d is Boolean) d else js("Boolean")(d) as Boolean
    }

    actual fun toUint8Array(buffer: KNodeBuffer): JsAny =
        bytesToUint8Array(buffer.backing, buffer.byteOffset, buffer.length)

    actual fun bytesToUint8Array(bytes: ByteArray, offset: Int, length: Int): JsAny {
        val i8 = bytes.unsafeCast<Int8Array>()
        val u8 = Uint8Array(i8.buffer, i8.byteOffset + offset, length)
        return (u8 as Any).unsafeCast<JsAny>()
    }

    actual fun fromUint8Array(raw: JsAny): KNodeBuffer {
        val d: dynamic = raw
        val u8: Uint8Array = if (d is Uint8Array) d else jsWrapUint8Array(d).unsafeCast<Uint8Array>()
        val i8 = Int8Array(u8.buffer, u8.byteOffset, u8.byteLength)
        return KNodeBuffer.wrap(i8.unsafeCast<ByteArray>())
    }

    actual fun arrayBufferToKNodeBuffer(rawArrayBuffer: JsAny): KNodeBuffer {
        val u8 = Uint8Array(rawArrayBuffer.unsafeCast<ArrayBuffer>())
        val i8 = Int8Array(u8.buffer, u8.byteOffset, u8.byteLength)
        return KNodeBuffer.wrap(i8.unsafeCast<ByteArray>())
    }

    actual fun copyUint8ArrayInto(raw: JsAny, target: KNodeBuffer, targetOffset: Int): Int {
        val d: dynamic = raw
        val u8: Uint8Array = if (d is Uint8Array) d else jsWrapUint8Array(d).unsafeCast<Uint8Array>()
        val i8 = Int8Array(u8.buffer, u8.byteOffset, u8.byteLength).unsafeCast<ByteArray>()
        val count = minOf(i8.size, target.length - targetOffset)
        if (count > 0) {
            i8.copyInto(
                destination = target.backing,
                destinationOffset = target.byteOffset + targetOffset,
                startIndex = 0,
                endIndex = count
            )
        }
        return count
    }

    actual fun call0(target: JsAny, method: String): JsAny? = wrapInvoke {
        val t: dynamic = target
        wrapNullable(t[method].apply(t, emptyArray<Any?>()))
    }

    actual fun call1(target: JsAny, method: String, arg0: JsAny?): JsAny? = wrapInvoke {
        val t: dynamic = target
        val a0: dynamic = arg0
        wrapNullable(t[method].call(t, a0))
    }

    actual fun call2(target: JsAny, method: String, arg0: JsAny?, arg1: JsAny?): JsAny? = wrapInvoke {
        val t: dynamic = target
        val a0: dynamic = arg0
        val a1: dynamic = arg1
        wrapNullable(t[method].call(t, a0, a1))
    }

    actual fun call3(target: JsAny, method: String, arg0: JsAny?, arg1: JsAny?, arg2: JsAny?): JsAny? = wrapInvoke {
        val t: dynamic = target
        val a0: dynamic = arg0
        val a1: dynamic = arg1
        val a2: dynamic = arg2
        wrapNullable(t[method].call(t, a0, a1, a2))
    }

    actual fun callApply(target: JsAny, method: String, argsArray: JsAny): JsAny? = wrapInvoke {
        val t: dynamic = target
        val arr: dynamic = argsArray
        wrapNullable(t[method].apply(t, arr))
    }

    actual fun construct0(owner: JsAny, ctorName: String): JsAny = wrapInvoke {
        val o: dynamic = owner
        val ctor: dynamic = o[ctorName]
        (jsConstruct0(ctor) as Any).unsafeCast<JsAny>()
    }

    actual fun construct1(owner: JsAny, ctorName: String, arg0: JsAny?): JsAny = wrapInvoke {
        val o: dynamic = owner
        val ctor: dynamic = o[ctorName]
        val a0: dynamic = arg0
        (jsConstruct1(ctor, a0) as Any).unsafeCast<JsAny>()
    }

    actual fun construct2(owner: JsAny, ctorName: String, arg0: JsAny?, arg1: JsAny?): JsAny = wrapInvoke {
        val o: dynamic = owner
        val ctor: dynamic = o[ctorName]
        val a0: dynamic = arg0
        val a1: dynamic = arg1
        (jsConstruct2(ctor, a0, a1) as Any).unsafeCast<JsAny>()
    }

    actual fun fn0(block: () -> Unit): JsAny = (block as Any).unsafeCast<JsAny>()

    actual fun fn1(block: (JsAny?) -> Unit): JsAny {
        val f: (dynamic) -> Unit = { a -> block(wrapNullable(a)) }
        return (f as Any).unsafeCast<JsAny>()
    }

    actual fun fn2(block: (JsAny?, JsAny?) -> Unit): JsAny {
        val f: (dynamic, dynamic) -> Unit = { a, b -> block(wrapNullable(a), wrapNullable(b)) }
        return (f as Any).unsafeCast<JsAny>()
    }

    actual fun fn1Ret(block: (JsAny?) -> JsAny?): JsAny {
        val f: (dynamic) -> dynamic = { a -> block(wrapNullable(a)) }
        return (f as Any).unsafeCast<JsAny>()
    }

    actual fun fn2Ret(block: (JsAny?, JsAny?) -> JsAny?): JsAny {
        val f: (dynamic, dynamic) -> dynamic = { a, b -> block(wrapNullable(a), wrapNullable(b)) }
        return (f as Any).unsafeCast<JsAny>()
    }

    actual fun <T> promiseToKNode(
        rawPromise: JsAny,
        syscall: String,
        path: String?,
        mapper: (JsAny?) -> T
    ): KNodePromise<T> = promiseToKNodeFinally(rawPromise, syscall, path, {}, mapper)

    actual fun <T> promiseToKNodeFinally(
        rawPromise: JsAny,
        syscall: String,
        path: String?,
        onFinally: () -> Unit,
        mapper: (JsAny?) -> T
    ): KNodePromise<T> {
        val resolvers = KNodePromise.withResolvers<T>(WebHelpers.activeEventLoop())
        val p = rawPromise.unsafeCast<Promise<JsAny?>>()
        p.then(
            onFulfilled = { value ->
                try {
                    onFinally()
                    resolvers.resolve(mapper(value))
                } catch (t: Throwable) {
                    resolvers.reject(t)
                }
            },
            onRejected = { err ->
                try {
                    onFinally()
                } finally {
                    resolvers.reject(mapThrowable(err, syscall, path))
                }
            }
        )
        return resolvers.promise
    }

    actual fun knodeToJsPromise(promise: KNodePromise<Unit>): JsAny {
        val p = Promise<JsAny?> { resolve, reject ->
            promise.then(
                onFulfilled = { resolve(undefined.unsafeCast<JsAny?>()) },
                onRejected = { err -> reject((toJsError(err) as Any).unsafeCast<Throwable>()) }
            )
        }
        return (p as Any).unsafeCast<JsAny>()
    }

    actual fun mapWebFailure(
        rawError: JsAny?,
        fallbackMessage: String,
        syscall: String,
        path: String?
    ): Throwable {
        if (isNullOrUndefined(rawError)) return KNodeException(fallbackMessage)
        val e: dynamic = rawError
        val name = if (e.name != null && e.name !== undefined) e.name.toString() as String else ""
        val message = if (e.message != null && e.message !== undefined) e.message.toString() as String else e.toString() as String
        return when (name) {
            "NotFoundError" -> KNodeSystemException("ENOENT", -2, syscall, path = path, message = message)
            "TypeMismatchError" -> KNodeSystemException("EISDIR", -21, syscall, path = path, message = message)
            "NotAllowedError", "SecurityError" -> KNodeSystemException("EACCES", -13, syscall, path = path, message = message)
            "NoModificationAllowedError" -> KNodeSystemException("EBUSY", -16, syscall, path = path, message = message)
            "AbortError" -> KNodeAbortError(reason = e.cause ?: message, message = message)
            "NotSupportedError" -> KNodeUnsupportedCapabilityException(syscall, message = message)
            else -> KNodeException(message = message, code = name.ifEmpty { null })
        }
    }

    actual fun toJsError(throwable: Throwable): JsAny {
        val msg = throwable.message ?: throwable.toString()
        val err = jsNewError(msg)
        if (throwable is KNodeException && throwable.code != null) {
            err.code = throwable.code
        }
        return (err as Any).unsafeCast<JsAny>()
    }

    actual fun currentTimeMillis(): Double = js("Date.now()") as Double

    actual fun performanceNow(): Double =
        if (js("typeof globalThis.performance !== 'undefined'") as Boolean) performance.now() else currentTimeMillis()

    actual fun performanceTimeOrigin(): Double =
        if (js("typeof globalThis.performance !== 'undefined'") as Boolean) performance.timeOrigin else 0.0

    actual fun detectEndiannessBig(): Boolean =
        js("(() => { const b = new ArrayBuffer(2); new Uint16Array(b)[0] = 0x1234; return new Uint8Array(b)[0] === 0x12; })()") as Boolean

    actual fun deviceMemoryGb(): Double? =
        js("(typeof globalThis.navigator !== 'undefined' && typeof globalThis.navigator.deviceMemory === 'number') ? globalThis.navigator.deviceMemory : null") as? Double

    actual fun hardwareConcurrency(): Int =
        if (js("typeof globalThis.navigator !== 'undefined' && typeof globalThis.navigator.hardwareConcurrency === 'number'") as Boolean) {
            navigator.hardwareConcurrency.toInt()
        } else {
            1
        }

    actual fun userAgent(): String =
        if (js("typeof globalThis.navigator !== 'undefined' && typeof globalThis.navigator.userAgent === 'string'") as Boolean) {
            navigator.userAgent
        } else {
            "Browser"
        }

    actual fun navigatorPlatform(): String =
        js("(typeof globalThis.navigator !== 'undefined' && typeof globalThis.navigator.platform === 'string') ? globalThis.navigator.platform : 'web'") as String

    actual fun currentArch(): String = "js"

    actual fun performanceMemoryInfo(): Pair<Long, Long>? {
        val hasMem = js("typeof globalThis.performance !== 'undefined' && globalThis.performance.memory != null") as Boolean
        if (!hasMem) return null
        val total = (js("globalThis.performance.memory.totalJSHeapSize") as Number).toLong()
        val used = (js("globalThis.performance.memory.usedJSHeapSize") as Number).toLong()
        return total to used
    }

    actual fun queueMicrotask(block: () -> Unit) {
        js("globalThis.queueMicrotask")(block)
    }

    actual fun setTimeout(delayMs: Long, block: () -> Unit): JsAny {
        val t = browserSetTimeout(block, delayMs.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt())
        return (t as Any).unsafeCast<JsAny>()
    }

    actual fun clearTimeout(handle: JsAny) {
        browserClearTimeout(handle.unsafeCast<Timeout>())
    }

    actual fun setInterval(intervalMs: Long, block: () -> Unit): JsAny {
        val t = browserSetInterval(block, intervalMs.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt())
        return (t as Any).unsafeCast<JsAny>()
    }

    actual fun clearInterval(handle: JsAny) {
        browserClearInterval(handle.unsafeCast<Interval>())
    }

    actual fun scheduleImmediate(block: () -> Unit): () -> Unit {
        var cancelled = false
        val hasChannel = js("typeof globalThis.MessageChannel === 'function'") as Boolean
        if (hasChannel) {
            val channel = MessageChannel()
            val p1: dynamic = channel.port1
            p1.onmessage = {
                channel.port1.close()
                channel.port2.close()
                if (!cancelled) block()
            }
            channel.port2.postMessage(null)
            return {
                cancelled = true
                channel.port1.close()
                channel.port2.close()
            }
        }
        val handle = setTimeout(0L) {
            if (!cancelled) block()
        }
        return {
            cancelled = true
            clearTimeout(handle)
        }
    }

    actual fun cryptoGetRandomValues(size: Int): ByteArray {
        val c = cryptoObject()
            ?: throw KNodeUnsupportedCapabilityException("crypto.getRandomValues is unavailable in this environment")
        val out = ByteArray(size)
        var offset = 0
        while (offset < size) {
            val chunk = minOf(65536, size - offset)
            val view = bytesToUint8Array(out, offset, chunk)
            call1(c, "getRandomValues", view)
            offset += chunk
        }
        return out
    }

    actual fun cryptoRandomUuid(): String {
        val c = cryptoObject()
            ?: throw KNodeUnsupportedCapabilityException("crypto.randomUUID is unavailable in this environment")
        if (hasProp(c, "randomUUID") || typeOf(getProp(c, "randomUUID")) == "function") {
            return asString(call0(c, "randomUUID")) ?: ""
        }
        val bytes = cryptoGetRandomValues(16)
        bytes[6] = ((bytes[6].toInt() and 0x0F) or 0x40).toByte()
        bytes[8] = ((bytes[8].toInt() and 0x3F) or 0x80).toByte()
        val hex = KNodeBuffer.wrap(bytes).toString(com.nexustools.knode.buffer.KNodeBufferEncoding.HEX)
        return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20, 32)}"
    }

    actual fun cryptoSubtleAvailable(): Boolean =
        js("typeof globalThis.crypto !== 'undefined' && globalThis.crypto.subtle != null") as Boolean

    actual fun cryptoSubtlePbkdf2(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        iterations: Int,
        keylen: Int,
        hashName: String
    ): KNodePromise<KNodeBuffer> {
        if (!cryptoSubtleAvailable()) {
            return KNodePromise.reject(KNodeUnsupportedCapabilityException("crypto.subtle is unavailable (requires secure context)"))
        }
        val subtle: dynamic = crypto.subtle
        val usages: dynamic = arrayOf("deriveBits")
        val importPromise = subtle.importKey(
            "raw",
            toUint8Array(password),
            js("({ name: 'PBKDF2' })"),
            false,
            usages
        ) as Promise<JsAny?>
        val derivedPromise = importPromise.then { baseKey ->
            val params: dynamic = newObject()
            params.name = "PBKDF2"
            params.hash = hashName
            params.salt = toUint8Array(salt)
            params.iterations = iterations
            subtle.deriveBits(params, baseKey, keylen * 8) as Promise<JsAny?>
        }
        return promiseToKNode((derivedPromise as Any).unsafeCast<JsAny>(), syscall = "pbkdf2") { ab ->
            arrayBufferToKNodeBuffer(ab!!)
        }
    }

    actual fun cryptoSubtleHkdf(
        hashName: String,
        ikm: KNodeBuffer,
        salt: KNodeBuffer,
        info: KNodeBuffer,
        keylen: Int
    ): KNodePromise<KNodeBuffer> {
        if (!cryptoSubtleAvailable()) {
            return KNodePromise.reject(KNodeUnsupportedCapabilityException("crypto.subtle is unavailable (requires secure context)"))
        }
        val subtle: dynamic = crypto.subtle
        val usages: dynamic = arrayOf("deriveBits")
        val importPromise = subtle.importKey(
            "raw",
            toUint8Array(ikm),
            js("({ name: 'HKDF' })"),
            false,
            usages
        ) as Promise<JsAny?>
        val derivedPromise = importPromise.then { baseKey ->
            val params: dynamic = newObject()
            params.name = "HKDF"
            params.hash = hashName
            params.salt = toUint8Array(salt)
            params.info = toUint8Array(info)
            subtle.deriveBits(params, baseKey, keylen * 8) as Promise<JsAny?>
        }
        return promiseToKNode((derivedPromise as Any).unsafeCast<JsAny>(), syscall = "hkdf") { ab ->
            arrayBufferToKNodeBuffer(ab!!)
        }
    }

    actual fun cryptoSubtleGenerateKeyPair(
        type: String,
        modulusLength: Int,
        publicExponent: Int,
        namedCurve: String?
    ): KNodePromise<KNodeCryptoKeyPair> {
        if (!cryptoSubtleAvailable()) {
            return KNodePromise.reject(KNodeUnsupportedCapabilityException("crypto.subtle is unavailable (requires secure context)"))
        }
        val subtle: dynamic = crypto.subtle
        val algo: dynamic = newObject()
        val usages: dynamic
        when (type.lowercase()) {
            "rsa", "rsa-pss" -> {
                algo.name = "RSASSA-PKCS1-v1_5"
                algo.modulusLength = modulusLength
                val exp = Uint8Array(arrayOf(1.toByte(), 0.toByte(), 1.toByte()))
                algo.publicExponent = exp
                algo.hash = "SHA-256"
                usages = arrayOf("sign", "verify")
            }
            "ec" -> {
                algo.name = "ECDSA"
                algo.namedCurve = when (namedCurve?.lowercase()) {
                    "secp384r1", "p-384" -> "P-384"
                    "secp521r1", "p-521" -> "P-521"
                    else -> "P-256"
                }
                usages = arrayOf("sign", "verify")
            }
            "ed25519" -> {
                algo.name = "Ed25519"
                usages = arrayOf("sign", "verify")
            }
            else -> {
                return KNodePromise.reject(KNodeUnsupportedCapabilityException("crypto.generateKeyPair($type) in WebCrypto"))
            }
        }
        val genPromise = subtle.generateKey(algo, true, usages) as Promise<JsAny?>
        val exportPromise = genPromise.then { pair ->
            val p: dynamic = pair
            val spki = subtle.exportKey("spki", p.publicKey) as Promise<JsAny?>
            val pkcs8 = subtle.exportKey("pkcs8", p.privateKey) as Promise<JsAny?>
            Promise.all(arrayOf(spki, pkcs8))
        }
        return promiseToKNode((exportPromise as Any).unsafeCast<JsAny>(), syscall = "generateKeyPair") { arr ->
            val a: dynamic = arr
            val pubBuf = arrayBufferToKNodeBuffer((a[0] as Any).unsafeCast<JsAny>())
            val privBuf = arrayBufferToKNodeBuffer((a[1] as Any).unsafeCast<JsAny>())
            KNodeCryptoKeyPair(
                publicKeyPem = wrapPem("PUBLIC KEY", pubBuf),
                privateKeyPem = wrapPem("PRIVATE KEY", privBuf)
            )
        }
    }

    actual fun opfsGetRootDirectory(): KNodePromise<JsAny> {
        val supported = js("typeof globalThis.navigator !== 'undefined' && globalThis.navigator.storage && typeof globalThis.navigator.storage.getDirectory === 'function'") as Boolean
        if (!supported) {
            return KNodePromise.reject(
                KNodeUnsupportedCapabilityException("fs (OPFS navigator.storage.getDirectory() is unavailable in this environment)")
            )
        }
        val nav: dynamic = navigator
        val p = nav.storage.getDirectory() as Promise<JsAny?>
        return promiseToKNode((p as Any).unsafeCast<JsAny>(), syscall = "opfs_root") { it!! }
    }

    actual fun collectAsyncIterable(iterable: JsAny): KNodePromise<List<JsAny>> {
        val resolvers = KNodePromise.withResolvers<List<JsAny>>(WebHelpers.activeEventLoop())
        val items = mutableListOf<JsAny>()
        val iter: dynamic = iterable
        fun step() {
            val nextPromise = iter.next() as Promise<JsAny?>
            nextPromise.then(
                onFulfilled = { res ->
                    val r: dynamic = res
                    if (r.done == true) {
                        resolvers.resolve(items)
                    } else {
                        val v = r.value
                        if (v != null && v !== undefined) {
                            items.add((v as Any).unsafeCast<JsAny>())
                        }
                        step()
                    }
                },
                onRejected = { err ->
                    resolvers.reject(mapThrowable(err, "readdir", null))
                }
            )
        }
        step()
        return resolvers.promise
    }

    actual fun showOpenFilePicker(multiple: Boolean): KNodePromise<List<JsAny>> {
        val supported = js("typeof globalThis.showOpenFilePicker === 'function'") as Boolean
        if (!supported) {
            return KNodePromise.reject(KNodeUnsupportedCapabilityException("fs.showOpenFilePicker is unavailable"))
        }
        val opts: dynamic = newObject()
        opts.multiple = multiple
        val p = browserShowOpenFilePickerAsync(opts.unsafeCast<OpenFilePickerOptions>())
        return promiseToKNode((p as Any).unsafeCast<JsAny>(), syscall = "showOpenFilePicker") { raw ->
            val len = arrayLength(raw!!)
            List(len) { i -> arrayGet(raw, i)!! }
        }
    }

    actual fun showSaveFilePicker(suggestedName: String?): KNodePromise<JsAny> {
        val supported = js("typeof globalThis.showSaveFilePicker === 'function'") as Boolean
        if (!supported) {
            return KNodePromise.reject(KNodeUnsupportedCapabilityException("fs.showSaveFilePicker is unavailable"))
        }
        val opts: dynamic = newObject()
        if (suggestedName != null) opts.suggestedName = suggestedName
        val p = browserShowSaveFilePickerAsync(opts.unsafeCast<SaveFilePickerOptions>())
        return promiseToKNode((p as Any).unsafeCast<JsAny>(), syscall = "showSaveFilePicker") { it!! }
    }

    actual fun showDirectoryPicker(): KNodePromise<JsAny> {
        val supported = js("typeof globalThis.showDirectoryPicker === 'function'") as Boolean
        if (!supported) {
            return KNodePromise.reject(KNodeUnsupportedCapabilityException("fs.showDirectoryPicker is unavailable"))
        }
        val p = browserShowDirectoryPickerAsync()
        return promiseToKNode((p as Any).unsafeCast<JsAny>(), syscall = "showDirectoryPicker") { it!! }
    }

    actual fun zlibCompressionSupported(): Boolean =
        js("typeof globalThis.CompressionStream === 'function' && typeof globalThis.DecompressionStream === 'function'") as Boolean

    actual fun zlibTransformAll(compress: Boolean, format: String, input: KNodeBuffer): KNodePromise<KNodeBuffer> {
        if (!zlibCompressionSupported()) {
            return KNodePromise.reject(KNodeUnsupportedCapabilityException("zlib ($format) requires CompressionStream/DecompressionStream"))
        }
        val stream: dynamic = if (compress) createCompressionStream(format) else createDecompressionStream(format)
        val writer: dynamic = stream.writable.getWriter()
        val reader: dynamic = stream.readable.getReader()
        val writePromise = writer.write(toUint8Array(input)) as Promise<JsAny?>
        val closePromise = writePromise.then { writer.close() as Promise<JsAny?> }
        val chunks = mutableListOf<KNodeBuffer>()
        val resolvers = KNodePromise.withResolvers<KNodeBuffer>(WebHelpers.activeEventLoop())

        fun readLoop() {
            val rp = reader.read() as Promise<JsAny?>
            rp.then(
                onFulfilled = { res ->
                    val r: dynamic = res
                    if (r.done == true) {
                        resolvers.resolve(KNodeBuffer.concat(chunks))
                    } else {
                        if (r.value != null && r.value !== undefined) {
                            chunks.add(fromUint8Array((r.value as Any).unsafeCast<JsAny>()))
                        }
                        readLoop()
                    }
                },
                onRejected = { err ->
                    resolvers.reject(mapThrowable(err, if (compress) "compress" else "decompress", null))
                }
            )
        }
        closePromise.catch { err ->
            resolvers.reject(mapThrowable(err, if (compress) "compress" else "decompress", null))
            undefined
        }
        readLoop()
        return resolvers.promise
    }

    actual fun createCompressionStream(format: String): JsAny {
        if (!zlibCompressionSupported()) {
            throw KNodeUnsupportedCapabilityException("CompressionStream is unavailable in this environment")
        }
        return (CompressionStream(format.unsafeCast<CompressionFormat>()) as Any).unsafeCast<JsAny>()
    }

    actual fun createDecompressionStream(format: String): JsAny {
        if (!zlibCompressionSupported()) {
            throw KNodeUnsupportedCapabilityException("DecompressionStream is unavailable in this environment")
        }
        return (DecompressionStream(format.unsafeCast<CompressionFormat>()) as Any).unsafeCast<JsAny>()
    }

    actual fun webFetch(
        url: String,
        method: String,
        headers: Map<String, String>,
        body: KNodeBuffer?,
        redirect: String,
        signal: KNodeAbortSignal?,
        cache: String
    ): KNodePromise<JsAny> {
        val supported = js("typeof globalThis.fetch === 'function'") as Boolean
        if (!supported) {
            return KNodePromise.reject(KNodeUnsupportedCapabilityException("fetch is unavailable in this environment"))
        }
        val init: dynamic = newObject()
        init.method = method
        if (headers.isNotEmpty()) {
            val h = Headers()
            for ((k, v) in headers) h.append(k, v)
            init.headers = h
        }
        if (body != null) {
            init.body = toUint8Array(body)
        }
        init.redirect = redirect
        init.cache = cache
        val disp = attachAbort(signal) { ac -> init.signal = ac.signal }
        val p = js("globalThis.fetch")(url, init) as Promise<JsAny?>
        return promiseToKNodeFinally((p as Any).unsafeCast<JsAny>(), syscall = "fetch", path = url, onFinally = { disp?.dispose() }) { resp ->
            resp!!
        }
    }

    actual fun createHeaders(init: Map<String, String>): JsAny {
        val h = Headers()
        for ((k, v) in init) h.append(k, v)
        return (h as Any).unsafeCast<JsAny>()
    }

    actual fun createUrl(input: String, base: String?): JsAny = wrapInvoke {
        val u = if (base != null) URL(input, base) else URL(input)
        (u as Any).unsafeCast<JsAny>()
    }

    actual fun createUrlSearchParams(init: String): JsAny = wrapInvoke {
        (URLSearchParams(init) as Any).unsafeCast<JsAny>()
    }

    actual fun createTextEncoder(): JsAny = (TextEncoder() as Any).unsafeCast<JsAny>()

    actual fun createTextDecoder(label: String, fatal: Boolean, ignoreBOM: Boolean): JsAny = wrapInvoke {
        val opts: dynamic = newObject()
        opts.fatal = fatal
        opts.ignoreBOM = ignoreBOM
        (TextDecoder(label, opts as TextDecoderOptions) as Any).unsafeCast<JsAny>()
    }

    actual fun createWebWorker(scriptUrl: String, name: String?): JsAny = wrapInvoke {
        val opts: dynamic = newObject()
        if (name != null) opts.name = name
        (Worker(scriptUrl, opts as WorkerOptions) as Any).unsafeCast<JsAny>()
    }

    actual fun createMessageChannel(): JsAny = (MessageChannel() as Any).unsafeCast<JsAny>()

    actual fun createPerformanceObserver(callback: (List<JsAny>) -> Unit): JsAny {
        val obs = PerformanceObserver { list, _ ->
            val entries: dynamic = list.getEntries()
            val len = (entries.length as Number).toInt()
            val out = List(len) { i -> (entries[i] as Any).unsafeCast<JsAny>() }
            callback(out)
        }
        return (obs as Any).unsafeCast<JsAny>()
    }

    actual fun encodeIntoBuffer(encoder: JsAny, source: String, destination: KNodeBuffer): Pair<Int, Int> {
        val enc = encoder.unsafeCast<TextEncoder>()
        val u8 = bytesToUint8Array(ByteArray(destination.length), 0, destination.length).unsafeCast<Uint8Array>()
        val res: dynamic = enc.encodeInto(source, u8.unsafeCast<JsWrapperUint8Array<ArrayBufferLike>>())
        val read = (res.read as Number).toInt()
        val written = (res.written as Number).toInt()
        if (written > 0) {
            copyUint8ArrayInto((u8 as Any).unsafeCast<JsAny>(), destination, 0)
        }
        return read to written
    }

    private fun attachAbort(signal: KNodeAbortSignal?, applySignal: (dynamic) -> Unit): KNodeDisposable? {
        if (signal == null) return null
        val ac: dynamic = js("new AbortController()")
        applySignal(ac)
        if (signal.aborted) {
            ac.abort(signal.reason?.let { toJsError(it) })
            return null
        }
        return signal.addAbortListener { err ->
            ac.abort(toJsError(err))
        }
    }

    private fun wrapPem(label: String, der: KNodeBuffer): String {
        val b64 = der.toString(com.nexustools.knode.buffer.KNodeBufferEncoding.BASE64)
        val lines = b64.chunked(64).joinToString("\n")
        return "-----BEGIN $label-----\n$lines\n-----END $label-----\n"
    }

    private fun wrapNullable(value: dynamic): JsAny? {
        if (value == null || value === undefined) return null
        return (value as Any).unsafeCast<JsAny>()
    }

    private inline fun <R> wrapInvoke(block: () -> R): R {
        try {
            return block()
        } catch (t: Throwable) {
            if (t is KNodeException) throw t
            throw mapThrowable(t, "web", null)
        }
    }

    private fun mapThrowable(t: Any?, syscall: String, path: String?): Throwable {
        if (t is KNodeException) return t
        if (t is Throwable) {
            val d: dynamic = t.asDynamic()
            if (d.name != null && d.name !== undefined) {
                return mapWebFailure((d as Any).unsafeCast<JsAny>(), t.message ?: t.toString(), syscall, path)
            }
            return t
        }
        return mapWebFailure(wrapNullable(t), "Web API error", syscall, path)
    }
}

private fun jsTypeOf(v: dynamic): String = js("typeof v") as String
private fun jsHasProp(o: dynamic, k: String): Boolean = js("Object.prototype.hasOwnProperty.call(o, k)") as Boolean
private fun jsConstruct0(ctor: dynamic): dynamic = js("new ctor()")
private fun jsConstruct1(ctor: dynamic, a0: dynamic): dynamic = js("new ctor(a0)")
private fun jsConstruct2(ctor: dynamic, a0: dynamic, a1: dynamic): dynamic = js("new ctor(a0, a1)")
private fun jsNewError(msg: String): dynamic = js("new Error(msg)")
private fun jsWrapUint8Array(buf: dynamic): dynamic = js("new Uint8Array(buf)")
