@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.web

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.promise.KNodePromise
import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.JsException

@JsFun("() => globalThis")
private external fun wGlobalThis(): JsAny

@JsFun("() => (typeof globalThis.navigator !== 'undefined') ? globalThis.navigator : null")
private external fun wNavigator(): JsAny?

@JsFun("() => (typeof globalThis.performance !== 'undefined') ? globalThis.performance : null")
private external fun wPerformance(): JsAny?

@JsFun("() => (typeof globalThis.console !== 'undefined') ? globalThis.console : null")
private external fun wConsole(): JsAny?

@JsFun("() => (typeof globalThis.crypto !== 'undefined') ? globalThis.crypto : null")
private external fun wCrypto(): JsAny?

@JsFun("() => (typeof globalThis.location !== 'undefined' && globalThis.location.hostname) ? String(globalThis.location.hostname) : null")
private external fun wLocationHostname(): String?

@JsFun("() => typeof globalThis.WorkerGlobalScope === 'undefined'")
private external fun wIsMainBrowserThread(): Boolean

@JsFun("(v) => v === null || v === undefined")
private external fun wIsNullOrUndefined(v: JsAny?): Boolean

@JsFun("(v) => typeof v")
private external fun wTypeOf(v: JsAny?): String

@JsFun("(v) => Array.isArray(v)")
private external fun wIsArray(v: JsAny?): Boolean

@JsFun("(v) => v instanceof Uint8Array")
private external fun wIsUint8Array(v: JsAny?): Boolean

@JsFun("() => ({})")
private external fun wNewObject(): JsAny

@JsFun("() => []")
private external fun wNewArray(): JsAny

@JsFun("(a, x) => { a.push(x); }")
private external fun wArrayPush(a: JsAny, x: JsAny?)

@JsFun("(a) => a.length | 0")
private external fun wArrayLength(a: JsAny): Int

@JsFun("(a, i) => a[i]")
private external fun wArrayGet(a: JsAny, i: Int): JsAny?

@JsFun("(o, k) => o[k]")
private external fun wGetProp(o: JsAny, k: String): JsAny?

@JsFun("(o, k, v) => { o[k] = v; }")
private external fun wSetProp(o: JsAny, k: String, v: JsAny?)

@JsFun("(o, k) => Object.prototype.hasOwnProperty.call(o, k)")
private external fun wHasProp(o: JsAny, k: String): Boolean

@JsFun("(o) => Object.keys(o)")
private external fun wObjectKeys(o: JsAny): JsAny

@JsFun("(s) => s")
private external fun wFromString(s: String): JsAny

@JsFun("(n) => n")
private external fun wFromInt(n: Int): JsAny

@JsFun("(n) => n")
private external fun wFromDouble(n: Double): JsAny

@JsFun("(b) => b")
private external fun wFromBoolean(b: Boolean): JsAny

@JsFun("(v) => (v === null || v === undefined) ? null : String(v)")
private external fun wAsString(v: JsAny?): String?

@JsFun("(v) => (typeof v === 'number' || typeof v === 'boolean') ? (v | 0) : Number.parseInt(String(v), 10)")
private external fun wAsIntRaw(v: JsAny): Int

@JsFun("(v) => typeof v === 'number' ? v : Number(v)")
private external fun wAsDoubleRaw(v: JsAny): Double

@JsFun("(v) => Boolean(v)")
private external fun wAsBooleanRaw(v: JsAny): Boolean

@JsFun("(len) => new Uint8Array(len)")
private external fun wNewUint8Array(len: Int): JsAny

@JsFun("(str) => { const len = str.length; const u8 = new Uint8Array(len); for (let i = 0; i < len; i++) { u8[i] = str.charCodeAt(i); } return u8; }")
private external fun wPackedStringToUint8Array(str: String): JsAny

@JsFun("(u8, off, str) => { const len = str.length; for (let i = 0; i < len; i++) { u8[off + i] = str.charCodeAt(i); } }")
private external fun wWritePackedStringToUint8Array(u8: JsAny, off: Int, str: String)

@JsFun("(u8) => u8.length | 0")
private external fun wUint8Length(u8: JsAny): Int

@JsFun("(u8, off, len) => { if (len <= 0) return ''; const end = off + len; if (len <= 8192) return String.fromCharCode.apply(null, u8.subarray(off, end)); const parts = []; for (let i = off; i < end; i += 8192) { const chunkEnd = i + 8192 < end ? i + 8192 : end; parts.push(String.fromCharCode.apply(null, u8.subarray(i, chunkEnd))); } return parts.join(''); }")
private external fun wUint8RangeToPackedString(u8: JsAny, off: Int, len: Int): String

@JsFun("(ab) => new Uint8Array(ab)")
private external fun wWrapArrayBuffer(ab: JsAny): JsAny

@JsFun("(t, m) => t[m]()")
private external fun wCall0(t: JsAny, m: String): JsAny?

@JsFun("(t, m, a0) => t[m](a0)")
private external fun wCall1(t: JsAny, m: String, a0: JsAny?): JsAny?

@JsFun("(t, m, a0, a1) => t[m](a0, a1)")
private external fun wCall2(t: JsAny, m: String, a0: JsAny?, a1: JsAny?): JsAny?

@JsFun("(t, m, a0, a1, a2) => t[m](a0, a1, a2)")
private external fun wCall3(t: JsAny, m: String, a0: JsAny?, a1: JsAny?, a2: JsAny?): JsAny?

@JsFun("(t, m, args) => t[m](...args)")
private external fun wCallApply(t: JsAny, m: String, args: JsAny): JsAny?

@JsFun("(o, ctor) => new o[ctor]()")
private external fun wConstruct0(o: JsAny, ctor: String): JsAny

@JsFun("(o, ctor, a0) => new o[ctor](a0)")
private external fun wConstruct1(o: JsAny, ctor: String, a0: JsAny?): JsAny

@JsFun("(o, ctor, a0, a1) => new o[ctor](a0, a1)")
private external fun wConstruct2(o: JsAny, ctor: String, a0: JsAny?, a1: JsAny?): JsAny

@JsFun("(cb) => () => cb()")
private external fun wFn0(cb: () -> Unit): JsAny

@JsFun("(cb) => (a) => cb(a)")
private external fun wFn1(cb: (JsAny?) -> Unit): JsAny

@JsFun("(cb) => (a, b) => cb(a, b)")
private external fun wFn2(cb: (JsAny?, JsAny?) -> Unit): JsAny

@JsFun("(cb) => (a) => cb(a)")
private external fun wFn1Ret(cb: (JsAny?) -> JsAny?): JsAny

@JsFun("(cb) => (a, b) => cb(a, b)")
private external fun wFn2Ret(cb: (JsAny?, JsAny?) -> JsAny?): JsAny

@JsFun("(p, ok, err) => p.then((v) => ok(v), (e) => err(e))")
private external fun wPromiseThen(p: JsAny, ok: (JsAny?) -> Unit, err: (JsAny?) -> Unit)

@JsFun("(executor) => new Promise(executor)")
private external fun wNewPromise(executor: JsAny): JsAny

@JsFun("(fn, arg) => fn(arg)")
private external fun wInvokeFn1(fn: JsAny, arg: JsAny?)

@JsFun("(msg) => new Error(msg)")
private external fun wNewError(msg: String): JsAny

@JsFun("() => Date.now()")
private external fun wDateNow(): Double

@JsFun("() => (typeof globalThis.performance !== 'undefined') ? globalThis.performance.now() : Date.now()")
private external fun wPerfNow(): Double

@JsFun("() => (typeof globalThis.performance !== 'undefined' && typeof globalThis.performance.timeOrigin === 'number') ? globalThis.performance.timeOrigin : 0")
private external fun wPerfTimeOrigin(): Double

@JsFun("() => { const b = new ArrayBuffer(2); new Uint16Array(b)[0] = 0x1234; return new Uint8Array(b)[0] === 0x12; }")
private external fun wIsBigEndian(): Boolean

@JsFun("() => (typeof globalThis.navigator !== 'undefined' && typeof globalThis.navigator.deviceMemory === 'number') ? globalThis.navigator.deviceMemory : -1")
private external fun wDeviceMemory(): Double

@JsFun("() => (typeof globalThis.navigator !== 'undefined' && typeof globalThis.navigator.hardwareConcurrency === 'number') ? (globalThis.navigator.hardwareConcurrency | 0) : 1")
private external fun wHardwareConcurrency(): Int

@JsFun("() => (typeof globalThis.navigator !== 'undefined' && typeof globalThis.navigator.userAgent === 'string') ? globalThis.navigator.userAgent : 'Browser'")
private external fun wUserAgent(): String

@JsFun("() => (typeof globalThis.navigator !== 'undefined' && typeof globalThis.navigator.platform === 'string') ? globalThis.navigator.platform : 'web'")
private external fun wNavPlatform(): String

@JsFun("() => (typeof globalThis.performance !== 'undefined' && globalThis.performance.memory != null) ? [globalThis.performance.memory.totalJSHeapSize, globalThis.performance.memory.usedJSHeapSize] : null")
private external fun wPerfMemory(): JsAny?

@JsFun("(cb) => { globalThis.queueMicrotask(cb); }")
private external fun wQueueMicrotask(cb: () -> Unit)

@JsFun("(cb, ms) => globalThis.setTimeout(cb, ms)")
private external fun wSetTimeout(cb: () -> Unit, ms: Double): JsAny

@JsFun("(h) => { globalThis.clearTimeout(h); }")
private external fun wClearTimeout(h: JsAny)

@JsFun("(cb, ms) => globalThis.setInterval(cb, ms)")
private external fun wSetInterval(cb: () -> Unit, ms: Double): JsAny

@JsFun("(h) => { globalThis.clearInterval(h); }")
private external fun wClearInterval(h: JsAny)

@JsFun("() => typeof globalThis.MessageChannel === 'function'")
private external fun wHasMessageChannel(): Boolean

@JsFun("(cb) => { const ch = new MessageChannel(); ch.port1.onmessage = () => { ch.port1.close(); ch.port2.close(); cb(); }; ch.port2.postMessage(null); return ch; }")
private external fun wScheduleMessageChannel(cb: () -> Unit): JsAny

@JsFun("(ch) => { ch.port1.close(); ch.port2.close(); }")
private external fun wCloseMessageChannel(ch: JsAny)

@JsFun("() => typeof globalThis.crypto !== 'undefined' && globalThis.crypto.subtle != null")
private external fun wHasSubtle(): Boolean

@JsFun("(pw, salt, iter, bits, hash) => globalThis.crypto.subtle.importKey('raw', pw, { name: 'PBKDF2' }, false, ['deriveBits']).then((k) => globalThis.crypto.subtle.deriveBits({ name: 'PBKDF2', hash, salt, iterations: iter }, k, bits))")
private external fun wSubtlePbkdf2(pw: JsAny, salt: JsAny, iter: Int, bits: Int, hash: String): JsAny

@JsFun("(ikm, salt, info, bits, hash) => globalThis.crypto.subtle.importKey('raw', ikm, { name: 'HKDF' }, false, ['deriveBits']).then((k) => globalThis.crypto.subtle.deriveBits({ name: 'HKDF', hash, salt, info }, k, bits))")
private external fun wSubtleHkdf(ikm: JsAny, salt: JsAny, info: JsAny, bits: Int, hash: String): JsAny

@JsFun("(type, modLen, curve) => { let algo; if (type === 'rsa' || type === 'rsa-pss') { algo = { name: 'RSASSA-PKCS1-v1_5', modulusLength: modLen, publicExponent: new Uint8Array([1,0,1]), hash: 'SHA-256' }; } else if (type === 'ec') { algo = { name: 'ECDSA', namedCurve: curve }; } else { algo = { name: 'Ed25519' }; } return globalThis.crypto.subtle.generateKey(algo, true, ['sign', 'verify']).then((kp) => Promise.all([globalThis.crypto.subtle.exportKey('spki', kp.publicKey), globalThis.crypto.subtle.exportKey('pkcs8', kp.privateKey)])); }")
private external fun wSubtleGenKeyPair(type: String, modLen: Int, curve: String): JsAny

@JsFun("() => typeof globalThis.navigator !== 'undefined' && globalThis.navigator.storage && typeof globalThis.navigator.storage.getDirectory === 'function'")
private external fun wHasOpfs(): Boolean

@JsFun("() => globalThis.navigator.storage.getDirectory()")
private external fun wOpfsGetDir(): JsAny

@JsFun("() => typeof globalThis.showOpenFilePicker === 'function'")
private external fun wHasShowOpen(): Boolean

@JsFun("(multiple) => globalThis.showOpenFilePicker({ multiple })")
private external fun wShowOpen(multiple: Boolean): JsAny

@JsFun("() => typeof globalThis.showSaveFilePicker === 'function'")
private external fun wHasShowSave(): Boolean

@JsFun("(name) => name != null ? globalThis.showSaveFilePicker({ suggestedName: name }) : globalThis.showSaveFilePicker()")
private external fun wShowSave(name: String?): JsAny

@JsFun("() => typeof globalThis.showDirectoryPicker === 'function'")
private external fun wHasShowDir(): Boolean

@JsFun("() => globalThis.showDirectoryPicker()")
private external fun wShowDir(): JsAny

@JsFun("() => typeof globalThis.CompressionStream === 'function' && typeof globalThis.DecompressionStream === 'function'")
private external fun wHasCompression(): Boolean

@JsFun("(compress, format, data) => { const s = compress ? new CompressionStream(format) : new DecompressionStream(format); const w = s.writable.getWriter(); const r = s.readable.getReader(); w.write(data).then(() => w.close()); const chunks = []; const pump = () => r.read().then((res) => { if (res.done) { let total = 0; for (const c of chunks) total += c.length; const out = new Uint8Array(total); let off = 0; for (const c of chunks) { out.set(c, off); off += c.length; } return out; } if (res.value) chunks.push(res.value); return pump(); }); return pump(); }")
private external fun wZlibTransformAll(compress: Boolean, format: String, data: JsAny): JsAny

@JsFun("(format) => new CompressionStream(format)")
private external fun wNewCompressionStream(format: String): JsAny

@JsFun("(format) => new DecompressionStream(format)")
private external fun wNewDecompressionStream(format: String): JsAny

@JsFun("() => typeof globalThis.fetch === 'function'")
private external fun wHasFetch(): Boolean

@JsFun("(url, init) => globalThis.fetch(url, init)")
private external fun wFetch(url: String, init: JsAny): JsAny

@JsFun("(initObj) => new Headers(initObj)")
private external fun wNewHeaders(initObj: JsAny): JsAny

@JsFun("(input, base) => base !== null ? new URL(input, base) : new URL(input)")
private external fun wNewUrl(input: String, base: String?): JsAny

@JsFun("(init) => new URLSearchParams(init)")
private external fun wNewUrlSearchParams(init: String): JsAny

@JsFun("() => new TextEncoder()")
private external fun wNewTextEncoder(): JsAny

@JsFun("(label, fatal, ignoreBOM) => new TextDecoder(label, { fatal, ignoreBOM })")
private external fun wNewTextDecoder(label: String, fatal: Boolean, ignoreBOM: Boolean): JsAny

@JsFun("(url, name) => name !== null ? new Worker(url, { name }) : new Worker(url)")
private external fun wNewWorker(url: String, name: String?): JsAny

@JsFun("() => new MessageChannel()")
private external fun wNewMessageChannel(): JsAny

@JsFun("(cb) => new PerformanceObserver((list) => cb(list.getEntries()))")
private external fun wNewPerfObserver(cb: (JsAny) -> Unit): JsAny

@JsFun("(enc, src, u8) => enc.encodeInto(src, u8)")
private external fun wEncodeInto(enc: JsAny, src: String, u8: JsAny): JsAny

internal actual object WebPlatformBridge {
    actual fun globalThisObject(): JsAny = wGlobalThis()
    actual fun navigatorObject(): JsAny? = wNavigator()
    actual fun performanceObject(): JsAny? = wPerformance()
    actual fun consoleObject(): JsAny? = wConsole()
    actual fun cryptoObject(): JsAny? = wCrypto()
    actual fun locationHostname(): String? = wLocationHostname()
    actual fun isMainBrowserThread(): Boolean = wIsMainBrowserThread()

    actual fun isNullOrUndefined(value: JsAny?): Boolean = wIsNullOrUndefined(value)
    actual fun typeOf(value: JsAny?): String = wTypeOf(value)
    actual fun isArray(value: JsAny?): Boolean = wIsArray(value)
    actual fun isUint8Array(value: JsAny?): Boolean = !wIsNullOrUndefined(value) && wIsUint8Array(value)

    actual fun newObject(): JsAny = wNewObject()
    actual fun newArray(): JsAny = wNewArray()
    actual fun arrayPush(array: JsAny, item: JsAny?) = wArrayPush(array, item)
    actual fun arrayLength(array: JsAny): Int = wArrayLength(array)
    actual fun arrayGet(array: JsAny, index: Int): JsAny? = wArrayGet(array, index)

    actual fun getProp(target: JsAny, name: String): JsAny? = wGetProp(target, name)
    actual fun setProp(target: JsAny, name: String, value: JsAny?) = wSetProp(target, name, value)
    actual fun hasProp(target: JsAny, name: String): Boolean = wHasProp(target, name)

    actual fun objectKeys(target: JsAny): List<String> {
        val arr = wObjectKeys(target)
        val len = wArrayLength(arr)
        return List(len) { i -> wAsString(wArrayGet(arr, i)) ?: "" }
    }

    actual fun fromString(value: String): JsAny = wFromString(value)
    actual fun fromInt(value: Int): JsAny = wFromInt(value)
    actual fun fromDouble(value: Double): JsAny = wFromDouble(value)
    actual fun fromBoolean(value: Boolean): JsAny = wFromBoolean(value)

    actual fun asString(value: JsAny?): String? = wAsString(value)

    actual fun asInt(value: JsAny?): Int? {
        if (value == null || wIsNullOrUndefined(value)) return null
        return when (wTypeOf(value)) {
            "number", "boolean" -> wAsIntRaw(value)
            else -> wAsString(value)?.toIntOrNull()
        }
    }

    actual fun asDouble(value: JsAny?): Double? {
        if (value == null || wIsNullOrUndefined(value)) return null
        return if (wTypeOf(value) == "number") wAsDoubleRaw(value) else wAsString(value)?.toDoubleOrNull()
    }

    actual fun asBoolean(value: JsAny?): Boolean? {
        if (value == null || wIsNullOrUndefined(value)) return null
        return wAsBooleanRaw(value)
    }

    private const val PACK_CHUNK_SIZE = 65536

    actual fun toUint8Array(buffer: KNodeBuffer): JsAny =
        bytesToUint8Array(buffer.backing, buffer.byteOffset, buffer.length)

    actual fun bytesToUint8Array(bytes: ByteArray, offset: Int, length: Int): JsAny {
        if (length <= 0) return wNewUint8Array(0)
        if (length <= PACK_CHUNK_SIZE) {
            return wPackedStringToUint8Array(packBytesToSingleByteString(bytes, offset, length))
        }
        val u8 = wNewUint8Array(length)
        val scratch = CharArray(PACK_CHUNK_SIZE)
        var pos = 0
        while (pos < length) {
            val chunk = minOf(PACK_CHUNK_SIZE, length - pos)
            for (i in 0 until chunk) {
                scratch[i] = Char(bytes[offset + pos + i].toInt() and 0xFF)
            }
            wWritePackedStringToUint8Array(u8, pos, scratch.concatToString(0, chunk))
            pos += chunk
        }
        return u8
    }

    actual fun fromUint8Array(raw: JsAny): KNodeBuffer {
        val len = wUint8Length(raw)
        if (len == 0) return KNodeBuffer.EMPTY
        val out = ByteArray(len)
        unpackUint8ArrayInto(raw, 0, out, 0, len)
        return KNodeBuffer.wrap(out)
    }

    actual fun arrayBufferToKNodeBuffer(rawArrayBuffer: JsAny): KNodeBuffer =
        fromUint8Array(wWrapArrayBuffer(rawArrayBuffer))

    actual fun copyUint8ArrayInto(raw: JsAny, target: KNodeBuffer, targetOffset: Int): Int {
        val len = wUint8Length(raw)
        val count = minOf(len, target.length - targetOffset)
        if (count <= 0) return 0
        unpackUint8ArrayInto(raw, 0, target.backing, target.byteOffset + targetOffset, count)
        return count
    }

    private fun packBytesToSingleByteString(bytes: ByteArray, offset: Int, length: Int): String {
        val chars = CharArray(length)
        for (i in 0 until length) {
            chars[i] = Char(bytes[offset + i].toInt() and 0xFF)
        }
        return chars.concatToString()
    }

    private fun unpackUint8ArrayInto(
        raw: JsAny,
        rawOffset: Int,
        dest: ByteArray,
        destOffset: Int,
        length: Int
    ) {
        var pos = 0
        while (pos < length) {
            val chunk = minOf(PACK_CHUNK_SIZE, length - pos)
            val packed = wUint8RangeToPackedString(raw, rawOffset + pos, chunk)
            for (i in 0 until chunk) {
                dest[destOffset + pos + i] = packed[i].code.toByte()
            }
            pos += chunk
        }
    }

    actual fun call0(target: JsAny, method: String): JsAny? = wrapWasmInvoke { wCall0(target, method) }
    actual fun call1(target: JsAny, method: String, arg0: JsAny?): JsAny? = wrapWasmInvoke { wCall1(target, method, arg0) }
    actual fun call2(target: JsAny, method: String, arg0: JsAny?, arg1: JsAny?): JsAny? = wrapWasmInvoke { wCall2(target, method, arg0, arg1) }
    actual fun call3(target: JsAny, method: String, arg0: JsAny?, arg1: JsAny?, arg2: JsAny?): JsAny? = wrapWasmInvoke { wCall3(target, method, arg0, arg1, arg2) }
    actual fun callApply(target: JsAny, method: String, argsArray: JsAny): JsAny? = wrapWasmInvoke { wCallApply(target, method, argsArray) }

    actual fun construct0(owner: JsAny, ctorName: String): JsAny = wrapWasmInvoke { wConstruct0(owner, ctorName) }
    actual fun construct1(owner: JsAny, ctorName: String, arg0: JsAny?): JsAny = wrapWasmInvoke { wConstruct1(owner, ctorName, arg0) }
    actual fun construct2(owner: JsAny, ctorName: String, arg0: JsAny?, arg1: JsAny?): JsAny = wrapWasmInvoke { wConstruct2(owner, ctorName, arg0, arg1) }

    actual fun fn0(block: () -> Unit): JsAny = wFn0(block)
    actual fun fn1(block: (JsAny?) -> Unit): JsAny = wFn1(block)
    actual fun fn2(block: (JsAny?, JsAny?) -> Unit): JsAny = wFn2(block)
    actual fun fn1Ret(block: (JsAny?) -> JsAny?): JsAny = wFn1Ret(block)
    actual fun fn2Ret(block: (JsAny?, JsAny?) -> JsAny?): JsAny = wFn2Ret(block)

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
        wPromiseThen(
            p = rawPromise,
            ok = { v ->
                try {
                    onFinally()
                    resolvers.resolve(mapper(v))
                } catch (t: Throwable) {
                    resolvers.reject(t)
                }
            },
            err = { e ->
                try {
                    onFinally()
                } finally {
                    resolvers.reject(mapWebFailure(e, "Web API error", syscall, path))
                }
            }
        )
        return resolvers.promise
    }

    actual fun knodeToJsPromise(promise: KNodePromise<Unit>): JsAny =
        wNewPromise(
            wFn2 { resolve, reject ->
                promise.then(
                    onFulfilled = { if (resolve != null) wInvokeFn1(resolve, null) },
                    onRejected = { err -> if (reject != null) wInvokeFn1(reject, toJsError(err)) }
                )
            }
        )

    actual fun mapWebFailure(
        rawError: JsAny?,
        fallbackMessage: String,
        syscall: String,
        path: String?
    ): Throwable {
        if (rawError == null || wIsNullOrUndefined(rawError)) return KNodeException(fallbackMessage)
        val name = wAsString(wGetProp(rawError, "name")) ?: ""
        val message = wAsString(wGetProp(rawError, "message")) ?: wAsString(rawError) ?: fallbackMessage
        return when (name) {
            "NotFoundError" -> KNodeSystemException("ENOENT", -2, syscall, path = path, message = message)
            "TypeMismatchError" -> KNodeSystemException("EISDIR", -21, syscall, path = path, message = message)
            "NotAllowedError", "SecurityError" -> KNodeSystemException("EACCES", -13, syscall, path = path, message = message)
            "NoModificationAllowedError" -> KNodeSystemException("EBUSY", -16, syscall, path = path, message = message)
            "AbortError" -> KNodeAbortError(reason = message, message = message)
            "NotSupportedError" -> KNodeUnsupportedCapabilityException(syscall, message = message)
            else -> KNodeException(message = message, code = name.ifEmpty { null })
        }
    }

    actual fun toJsError(throwable: Throwable): JsAny {
        val err = wNewError(throwable.message ?: throwable.toString())
        if (throwable is KNodeException && throwable.code != null) {
            wSetProp(err, "code", wFromString(throwable.code!!))
        }
        return err
    }

    actual fun currentTimeMillis(): Double = wDateNow()
    actual fun performanceNow(): Double = wPerfNow()
    actual fun performanceTimeOrigin(): Double = wPerfTimeOrigin()
    actual fun detectEndiannessBig(): Boolean = wIsBigEndian()
    actual fun deviceMemoryGb(): Double? = wDeviceMemory().let { if (it > 0.0) it else null }
    actual fun hardwareConcurrency(): Int = wHardwareConcurrency()
    actual fun userAgent(): String = wUserAgent()
    actual fun navigatorPlatform(): String = wNavPlatform()

    actual fun currentArch(): String = "wasm32"

    actual fun performanceMemoryInfo(): Pair<Long, Long>? {
        val arr = wPerfMemory() ?: return null
        val total = asDouble(wArrayGet(arr, 0))?.toLong() ?: return null
        val used = asDouble(wArrayGet(arr, 1))?.toLong() ?: return null
        return total to used
    }

    actual fun queueMicrotask(block: () -> Unit) = wQueueMicrotask(block)
    actual fun setTimeout(delayMs: Long, block: () -> Unit): JsAny = wSetTimeout(block, delayMs.coerceAtLeast(0L).toDouble())
    actual fun clearTimeout(handle: JsAny) = wClearTimeout(handle)
    actual fun setInterval(intervalMs: Long, block: () -> Unit): JsAny = wSetInterval(block, intervalMs.coerceAtLeast(1L).toDouble())
    actual fun clearInterval(handle: JsAny) = wClearInterval(handle)

    actual fun scheduleImmediate(block: () -> Unit): () -> Unit {
        var cancelled = false
        if (wHasMessageChannel()) {
            val ch = wScheduleMessageChannel {
                if (!cancelled) block()
            }
            return {
                cancelled = true
                wCloseMessageChannel(ch)
            }
        }
        val h = setTimeout(0L) {
            if (!cancelled) block()
        }
        return {
            cancelled = true
            clearTimeout(h)
        }
    }

    actual fun cryptoGetRandomValues(size: Int): ByteArray {
        val c = cryptoObject()
            ?: throw KNodeUnsupportedCapabilityException("crypto.getRandomValues is unavailable in this environment")
        val out = ByteArray(size)
        var offset = 0
        while (offset < size) {
            val chunk = minOf(65536, size - offset)
            val view = wNewUint8Array(chunk)
            call1(c, "getRandomValues", view)
            unpackUint8ArrayInto(view, 0, out, offset, chunk)
            offset += chunk
        }
        return out
    }

    actual fun cryptoRandomUuid(): String {
        val c = cryptoObject()
            ?: throw KNodeUnsupportedCapabilityException("crypto.randomUUID is unavailable in this environment")
        if (wTypeOf(wGetProp(c, "randomUUID")) == "function") {
            return wAsString(call0(c, "randomUUID")) ?: ""
        }
        val bytes = cryptoGetRandomValues(16)
        bytes[6] = ((bytes[6].toInt() and 0x0F) or 0x40).toByte()
        bytes[8] = ((bytes[8].toInt() and 0x3F) or 0x80).toByte()
        val hex = KNodeBuffer.wrap(bytes).toString(KNodeBufferEncoding.HEX)
        return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20, 32)}"
    }

    actual fun cryptoSubtleAvailable(): Boolean = wHasSubtle()

    actual fun cryptoSubtlePbkdf2(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        iterations: Int,
        keylen: Int,
        hashName: String
    ): KNodePromise<KNodeBuffer> {
        if (!wHasSubtle()) {
            return KNodePromise.reject(KNodeUnsupportedCapabilityException("crypto.subtle is unavailable (requires secure context)"))
        }
        val p = wSubtlePbkdf2(toUint8Array(password), toUint8Array(salt), iterations, keylen * 8, hashName)
        return promiseToKNode(p, syscall = "pbkdf2") { ab -> arrayBufferToKNodeBuffer(ab!!) }
    }

    actual fun cryptoSubtleHkdf(
        hashName: String,
        ikm: KNodeBuffer,
        salt: KNodeBuffer,
        info: KNodeBuffer,
        keylen: Int
    ): KNodePromise<KNodeBuffer> {
        if (!wHasSubtle()) {
            return KNodePromise.reject(KNodeUnsupportedCapabilityException("crypto.subtle is unavailable (requires secure context)"))
        }
        val p = wSubtleHkdf(toUint8Array(ikm), toUint8Array(salt), toUint8Array(info), keylen * 8, hashName)
        return promiseToKNode(p, syscall = "hkdf") { ab -> arrayBufferToKNodeBuffer(ab!!) }
    }

    actual fun cryptoSubtleGenerateKeyPair(
        type: String,
        modulusLength: Int,
        publicExponent: Int,
        namedCurve: String?
    ): KNodePromise<KNodeCryptoKeyPair> {
        if (!wHasSubtle()) {
            return KNodePromise.reject(KNodeUnsupportedCapabilityException("crypto.subtle is unavailable (requires secure context)"))
        }
        val normType = type.lowercase()
        if (normType != "rsa" && normType != "rsa-pss" && normType != "ec" && normType != "ed25519") {
            return KNodePromise.reject(KNodeUnsupportedCapabilityException("crypto.generateKeyPair($type) in WebCrypto"))
        }
        val curve = when (namedCurve?.lowercase()) {
            "secp384r1", "p-384" -> "P-384"
            "secp521r1", "p-521" -> "P-521"
            else -> "P-256"
        }
        val p = wSubtleGenKeyPair(normType, modulusLength, curve)
        return promiseToKNode(p, syscall = "generateKeyPair") { arr ->
            val pubBuf = arrayBufferToKNodeBuffer(wArrayGet(arr!!, 0)!!)
            val privBuf = arrayBufferToKNodeBuffer(wArrayGet(arr, 1)!!)
            KNodeCryptoKeyPair(
                publicKeyPem = wrapPem("PUBLIC KEY", pubBuf),
                privateKeyPem = wrapPem("PRIVATE KEY", privBuf)
            )
        }
    }

    actual fun opfsGetRootDirectory(): KNodePromise<JsAny> {
        if (!wHasOpfs()) {
            return KNodePromise.reject(
                KNodeUnsupportedCapabilityException("fs (OPFS navigator.storage.getDirectory() is unavailable in this environment)")
            )
        }
        return promiseToKNode(wOpfsGetDir(), syscall = "opfs_root") { it!! }
    }

    actual fun collectAsyncIterable(iterable: JsAny): KNodePromise<List<JsAny>> {
        val resolvers = KNodePromise.withResolvers<List<JsAny>>(WebHelpers.activeEventLoop())
        val items = mutableListOf<JsAny>()
        fun step() {
            val nextPromise = wCall0(iterable, "next")!!
            wPromiseThen(
                p = nextPromise,
                ok = { res ->
                    val done = asBoolean(wGetProp(res!!, "done")) ?: true
                    if (done) {
                        resolvers.resolve(items)
                    } else {
                        val v = wGetProp(res, "value")
                        if (v != null && !wIsNullOrUndefined(v)) {
                            items.add(v)
                        }
                        step()
                    }
                },
                err = { err ->
                    resolvers.reject(mapWebFailure(err, "Async iteration failed", "readdir"))
                }
            )
        }
        step()
        return resolvers.promise
    }

    actual fun showOpenFilePicker(multiple: Boolean): KNodePromise<List<JsAny>> {
        if (!wHasShowOpen()) {
            return KNodePromise.reject(KNodeUnsupportedCapabilityException("fs.showOpenFilePicker is unavailable"))
        }
        return promiseToKNode(wShowOpen(multiple), syscall = "showOpenFilePicker") { raw ->
            val len = wArrayLength(raw!!)
            List(len) { i -> wArrayGet(raw, i)!! }
        }
    }

    actual fun showSaveFilePicker(suggestedName: String?): KNodePromise<JsAny> {
        if (!wHasShowSave()) {
            return KNodePromise.reject(KNodeUnsupportedCapabilityException("fs.showSaveFilePicker is unavailable"))
        }
        return promiseToKNode(wShowSave(suggestedName), syscall = "showSaveFilePicker") { it!! }
    }

    actual fun showDirectoryPicker(): KNodePromise<JsAny> {
        if (!wHasShowDir()) {
            return KNodePromise.reject(KNodeUnsupportedCapabilityException("fs.showDirectoryPicker is unavailable"))
        }
        return promiseToKNode(wShowDir(), syscall = "showDirectoryPicker") { it!! }
    }

    actual fun zlibCompressionSupported(): Boolean = wHasCompression()

    actual fun zlibTransformAll(compress: Boolean, format: String, input: KNodeBuffer): KNodePromise<KNodeBuffer> {
        if (!wHasCompression()) {
            return KNodePromise.reject(KNodeUnsupportedCapabilityException("zlib ($format) requires CompressionStream/DecompressionStream"))
        }
        val p = wZlibTransformAll(compress, format, toUint8Array(input))
        return promiseToKNode(p, syscall = if (compress) "compress" else "decompress") { raw ->
            fromUint8Array(raw!!)
        }
    }

    actual fun createCompressionStream(format: String): JsAny {
        if (!wHasCompression()) {
            throw KNodeUnsupportedCapabilityException("CompressionStream is unavailable in this environment")
        }
        return wrapWasmInvoke { wNewCompressionStream(format) }
    }

    actual fun createDecompressionStream(format: String): JsAny {
        if (!wHasCompression()) {
            throw KNodeUnsupportedCapabilityException("DecompressionStream is unavailable in this environment")
        }
        return wrapWasmInvoke { wNewDecompressionStream(format) }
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
        if (!wHasFetch()) {
            return KNodePromise.reject(KNodeUnsupportedCapabilityException("fetch is unavailable in this environment"))
        }
        val init = wNewObject()
        wSetProp(init, "method", wFromString(method))
        if (headers.isNotEmpty()) {
            wSetProp(init, "headers", createHeaders(headers))
        }
        if (body != null) {
            wSetProp(init, "body", toUint8Array(body))
        }
        wSetProp(init, "redirect", wFromString(redirect))
        wSetProp(init, "cache", wFromString(cache))
        var abortDisp: KNodeDisposable? = null
        if (signal != null) {
            val ac = construct0(wGlobalThis(), "AbortController")
            wSetProp(init, "signal", wGetProp(ac, "signal"))
            if (signal.aborted) {
                call1(ac, "abort", signal.reason?.let { toJsError(it) })
            } else {
                abortDisp = signal.addAbortListener { err ->
                    call1(ac, "abort", toJsError(err))
                }
            }
        }
        return promiseToKNodeFinally(wFetch(url, init), syscall = "fetch", path = url, onFinally = { abortDisp?.dispose() }) { resp ->
            resp!!
        }
    }

    actual fun createHeaders(init: Map<String, String>): JsAny {
        val obj = wNewObject()
        for ((k, v) in init) {
            wSetProp(obj, k, wFromString(v))
        }
        return wNewHeaders(obj)
    }

    actual fun createUrl(input: String, base: String?): JsAny = wrapWasmInvoke { wNewUrl(input, base) }
    actual fun createUrlSearchParams(init: String): JsAny = wrapWasmInvoke { wNewUrlSearchParams(init) }
    actual fun createTextEncoder(): JsAny = wrapWasmInvoke { wNewTextEncoder() }
    actual fun createTextDecoder(label: String, fatal: Boolean, ignoreBOM: Boolean): JsAny =
        wrapWasmInvoke { wNewTextDecoder(label, fatal, ignoreBOM) }

    actual fun createWebWorker(scriptUrl: String, name: String?): JsAny =
        wrapWasmInvoke { wNewWorker(scriptUrl, name) }

    actual fun createMessageChannel(): JsAny = wrapWasmInvoke { wNewMessageChannel() }

    actual fun createPerformanceObserver(callback: (List<JsAny>) -> Unit): JsAny =
        wNewPerfObserver { list ->
            val len = wArrayLength(list)
            callback(List(len) { i -> wArrayGet(list, i)!! })
        }

    actual fun encodeIntoBuffer(encoder: JsAny, source: String, destination: KNodeBuffer): Pair<Int, Int> {
        val u8 = wNewUint8Array(destination.length)
        val res = wEncodeInto(encoder, source, u8)
        val read = asInt(wGetProp(res, "read")) ?: 0
        val written = asInt(wGetProp(res, "written")) ?: 0
        if (written > 0) {
            val copyCount = minOf(written, destination.length)
            unpackUint8ArrayInto(u8, 0, destination.backing, destination.byteOffset, copyCount)
        }
        return read to written
    }

    private fun wrapPem(label: String, der: KNodeBuffer): String {
        val b64 = der.toString(KNodeBufferEncoding.BASE64)
        val lines = b64.chunked(64).joinToString("\n")
        return "-----BEGIN $label-----\n$lines\n-----END $label-----\n"
    }

    private inline fun <R> wrapWasmInvoke(block: () -> R): R {
        try {
            return block()
        } catch (ex: JsException) {
            throw mapWebFailure(ex.thrownValue, ex.message ?: "Web API error")
        }
    }
}
