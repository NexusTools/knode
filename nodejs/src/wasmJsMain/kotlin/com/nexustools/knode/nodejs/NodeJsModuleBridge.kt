@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.exception.KNodeAssertionError
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.JsException
import kotlin.js.Promise


@JsFun("(id) => (globalThis.process && typeof globalThis.process.getBuiltinModule === 'function') ? globalThis.process.getBuiltinModule(id) : (() => { try { return require(id); } catch (e) { if (e && e.code === 'ERR_UNKNOWN_BUILTIN_MODULE') return null; throw e; } })()")
private external fun wasmRequireBuiltin(id: String): JsAny?

@JsFun("() => globalThis")
private external fun wasmGlobalThis(): JsAny

@JsFun("() => globalThis.process")
private external fun wasmGlobalProcess(): JsAny

@JsFun("() => globalThis.console")
private external fun wasmGlobalConsole(): JsAny

@JsFun("() => globalThis.performance")
private external fun wasmGlobalPerformance(): JsAny

@JsFun("() => ({ fetch: globalThis.fetch, Headers: globalThis.Headers, Request: globalThis.Request, Response: globalThis.Response })")
private external fun wasmGlobalFetchNamespace(): JsAny

@JsFun("(v) => v === null || v === undefined")
private external fun wasmIsNullOrUndefined(v: JsAny?): Boolean

@JsFun("(v) => typeof v")
private external fun wasmTypeOf(v: JsAny?): String

@JsFun("(v) => Array.isArray(v)")
private external fun wasmIsArray(v: JsAny?): Boolean

@JsFun("(v) => v instanceof Uint8Array")
private external fun wasmIsUint8Array(v: JsAny?): Boolean

@JsFun("() => ({})")
private external fun wasmNewObject(): JsAny

@JsFun("() => []")
private external fun wasmNewArray(): JsAny

@JsFun("(arr, item) => { arr.push(item); }")
private external fun wasmArrayPush(arr: JsAny, item: JsAny?)

@JsFun("(arr) => arr.length | 0")
private external fun wasmArrayLength(arr: JsAny): Int

@JsFun("(arr, i) => arr[i]")
private external fun wasmArrayGet(arr: JsAny, i: Int): JsAny?

@JsFun("(obj, k) => obj[k]")
private external fun wasmGetProp(obj: JsAny, k: String): JsAny?

@JsFun("(obj, k, v) => { obj[k] = v; }")
private external fun wasmSetProp(obj: JsAny, k: String, v: JsAny?)

@JsFun("(obj, k) => { delete obj[k]; }")
private external fun wasmDeleteProp(obj: JsAny, k: String)

@JsFun("(obj, k) => Object.prototype.hasOwnProperty.call(obj, k)")
private external fun wasmHasProp(obj: JsAny, k: String): Boolean

@JsFun("(obj) => Object.keys(obj)")
private external fun wasmObjectKeys(obj: JsAny): JsAny

@JsFun("(s) => s")
private external fun wasmFromString(s: String): JsAny

@JsFun("(n) => n")
private external fun wasmFromInt(n: Int): JsAny

@JsFun("(n) => n")
private external fun wasmFromDouble(n: Double): JsAny

@JsFun("(b) => b")
private external fun wasmFromBoolean(b: Boolean): JsAny

@JsFun("(v) => v === null || v === undefined ? null : String(v)")
private external fun wasmAsString(v: JsAny?): String?

@JsFun("(v) => (typeof v === 'number' || typeof v === 'boolean') ? (v | 0) : Number.parseInt(String(v), 10)")
private external fun wasmAsIntRaw(v: JsAny): Int

@JsFun("(v) => typeof v === 'number' ? v : Number(v)")
private external fun wasmAsDoubleRaw(v: JsAny): Double

@JsFun("(v) => Boolean(v)")
private external fun wasmAsBooleanRaw(v: JsAny): Boolean

@JsFun("(v) => typeof v === 'number' && !Number.isNaN(v)")
private external fun wasmIsFiniteOrIntCheck(v: JsAny): Boolean

@JsFun("(len) => new Uint8Array(len)")
private external fun wasmNewUint8Array(len: Int): JsAny

@JsFun("(u8, i, b) => { u8[i] = b; }")
private external fun wasmSetByte(u8: JsAny, i: Int, b: Int)

@JsFun("(u8) => u8.length | 0")
private external fun wasmUint8Length(u8: JsAny): Int

@JsFun("(u8, i) => u8[i] | 0")
private external fun wasmGetByte(u8: JsAny, i: Int): Int

@JsFun("(t, m) => t[m]()")
private external fun wasmCall0(t: JsAny, m: String): JsAny?

@JsFun("(t, m, a0) => t[m](a0)")
private external fun wasmCall1(t: JsAny, m: String, a0: JsAny?): JsAny?

@JsFun("(t, m, a0, a1) => t[m](a0, a1)")
private external fun wasmCall2(t: JsAny, m: String, a0: JsAny?, a1: JsAny?): JsAny?

@JsFun("(t, m, a0, a1, a2) => t[m](a0, a1, a2)")
private external fun wasmCall3(t: JsAny, m: String, a0: JsAny?, a1: JsAny?, a2: JsAny?): JsAny?

@JsFun("(t, m, a0, a1, a2, a3) => t[m](a0, a1, a2, a3)")
private external fun wasmCall4(t: JsAny, m: String, a0: JsAny?, a1: JsAny?, a2: JsAny?, a3: JsAny?): JsAny?

@JsFun("(t, m, a0, a1, a2, a3, a4) => t[m](a0, a1, a2, a3, a4)")
private external fun wasmCall5(t: JsAny, m: String, a0: JsAny?, a1: JsAny?, a2: JsAny?, a3: JsAny?, a4: JsAny?): JsAny?

@JsFun("(t, m, args) => t[m](...args)")
private external fun wasmCallApply(t: JsAny, m: String, args: JsAny): JsAny?

@JsFun("(owner, ctor) => new owner[ctor]()")
private external fun wasmConstruct0(owner: JsAny, ctor: String): JsAny

@JsFun("(owner, ctor, a0) => new owner[ctor](a0)")
private external fun wasmConstruct1(owner: JsAny, ctor: String, a0: JsAny?): JsAny

@JsFun("(owner, ctor, a0, a1) => new owner[ctor](a0, a1)")
private external fun wasmConstruct2(owner: JsAny, ctor: String, a0: JsAny?, a1: JsAny?): JsAny

@JsFun("(owner, ctor, a0, a1, a2) => new owner[ctor](a0, a1, a2)")
private external fun wasmConstruct3(owner: JsAny, ctor: String, a0: JsAny?, a1: JsAny?, a2: JsAny?): JsAny

@JsFun("(cb) => () => cb()")
private external fun wasmFn0(cb: () -> Unit): JsAny

@JsFun("(cb) => (a) => cb(a)")
private external fun wasmFn1(cb: (JsAny?) -> Unit): JsAny

@JsFun("(cb) => (a, b) => cb(a, b)")
private external fun wasmFn2(cb: (JsAny?, JsAny?) -> Unit): JsAny

@JsFun("(cb) => (a, b, c) => cb(a, b, c)")
private external fun wasmFn3(cb: (JsAny?, JsAny?, JsAny?) -> Unit): JsAny

@JsFun("(cb) => (a, b, c, d) => cb(a, b, c, d)")
private external fun wasmFn4(cb: (JsAny?, JsAny?, JsAny?, JsAny?) -> Unit): JsAny

@JsFun("(cb) => (a) => cb(a)")
private external fun wasmFn1Ret(cb: (JsAny?) -> JsAny?): JsAny

@JsFun("(cb) => (a, b) => cb(a, b)")
private external fun wasmFn2Ret(cb: (JsAny?, JsAny?) -> JsAny?): JsAny

@JsFun("(cb) => (a, b, c) => cb(a, b, c)")
private external fun wasmFn3Ret(cb: (JsAny?, JsAny?, JsAny?) -> JsAny?): JsAny

@JsFun("(p, ok, err) => p.then((v) => ok(v), (e) => err(e))")
private external fun wasmPromiseThen(p: JsAny, ok: (JsAny?) -> Unit, err: (JsAny?) -> Unit)

@JsFun("(msg) => new Error(msg)")
private external fun wasmNewError(msg: String): JsAny

@JsFun("() => Date.now()")
private external fun wasmDateNow(): Double

@JsFun("() => Number(globalThis.process.hrtime.bigint())")
private external fun wasmHrtimeNanos(): Double

@JsFun("(fn) => { globalThis.queueMicrotask(fn); }")
private external fun wasmQueueMicrotask(fn: () -> Unit)

@JsFun("() => globalThis.process.platform")
private external fun wasmProcessPlatform(): String

@JsFun("() => globalThis.process.arch")
private external fun wasmProcessArch(): String

@JsFun("(v) => typeof v === 'number' && Number.isInteger(v)")
private external fun wasmIsIntNumber(v: JsAny): Boolean

internal actual object NodeJsModuleBridge {
    actual fun requireBuiltin(id: String): JsAny {
        return requireBuiltinOrNull(id)
            ?: throw KNodeUnsupportedCapabilityException(
                capability = id,
                message = "Node.js built-in module '$id' is not available in this runtime"
            )
    }

    actual fun requireBuiltinOrNull(id: String): JsAny? =
        wrapWasmInvoke { wasmRequireBuiltin(id) }

    actual fun globalThisObject(): JsAny = wasmGlobalThis()

    actual fun globalProcessObject(): JsAny = wasmGlobalProcess()

    actual fun globalConsoleObject(): JsAny = wasmGlobalConsole()

    actual fun globalPerformanceObject(): JsAny = wasmGlobalPerformance()

    actual fun globalFetchNamespace(): JsAny = wasmGlobalFetchNamespace()

    actual fun isNullOrUndefined(value: JsAny?): Boolean = wasmIsNullOrUndefined(value)

    actual fun typeOf(value: JsAny?): String = wasmTypeOf(value)

    actual fun isArray(value: JsAny?): Boolean = wasmIsArray(value)

    actual fun isBufferOrUint8Array(value: JsAny?): Boolean =
        !wasmIsNullOrUndefined(value) && wasmIsUint8Array(value)

    actual fun newObject(): JsAny = wasmNewObject()

    actual fun newArray(): JsAny = wasmNewArray()

    actual fun arrayPush(array: JsAny, item: JsAny?) = wasmArrayPush(array, item)

    actual fun arrayLength(array: JsAny): Int = wasmArrayLength(array)

    actual fun arrayGet(array: JsAny, index: Int): JsAny? = wasmArrayGet(array, index)

    actual fun getProp(target: JsAny, name: String): JsAny? = wasmGetProp(target, name)

    actual fun setProp(target: JsAny, name: String, value: JsAny?) = wasmSetProp(target, name, value)

    actual fun deleteProp(target: JsAny, name: String) = wasmDeleteProp(target, name)

    actual fun hasProp(target: JsAny, name: String): Boolean = wasmHasProp(target, name)

    actual fun objectKeys(target: JsAny): List<String> {
        val arr = wasmObjectKeys(target)
        val len = wasmArrayLength(arr)
        return List(len) { idx -> wasmAsString(wasmArrayGet(arr, idx)) ?: "" }
    }

    actual fun fromString(value: String): JsAny = wasmFromString(value)

    actual fun fromInt(value: Int): JsAny = wasmFromInt(value)

    actual fun fromDouble(value: Double): JsAny = wasmFromDouble(value)

    actual fun fromBoolean(value: Boolean): JsAny = wasmFromBoolean(value)

    actual fun asString(value: JsAny?): String? = wasmAsString(value)

    actual fun asInt(value: JsAny?): Int? {
        if (value == null || wasmIsNullOrUndefined(value)) return null
        val t = wasmTypeOf(value)
        return when (t) {
            "number", "boolean" -> wasmAsIntRaw(value)
            else -> wasmAsString(value)?.toIntOrNull()
        }
    }

    actual fun asDouble(value: JsAny?): Double? {
        if (value == null || wasmIsNullOrUndefined(value)) return null
        val t = wasmTypeOf(value)
        return if (t == "number") wasmAsDoubleRaw(value) else wasmAsString(value)?.toDoubleOrNull()
    }

    actual fun asBoolean(value: JsAny?): Boolean? {
        if (value == null || wasmIsNullOrUndefined(value)) return null
        return wasmAsBooleanRaw(value)
    }

    actual fun toUint8Array(buffer: KNodeBuffer): JsAny =
        bytesToUint8Array(buffer.backing, buffer.byteOffset, buffer.length)

    actual fun bytesToUint8Array(bytes: ByteArray, offset: Int, length: Int): JsAny {
        val u8 = wasmNewUint8Array(length)
        for (i in 0 until length) {
            wasmSetByte(u8, i, bytes[offset + i].toInt() and 0xFF)
        }
        return u8
    }

    actual fun fromUint8Array(raw: JsAny): KNodeBuffer {
        val len = wasmUint8Length(raw)
        if (len == 0) return KNodeBuffer.EMPTY
        val out = ByteArray(len)
        for (i in 0 until len) {
            out[i] = wasmGetByte(raw, i).toByte()
        }
        return KNodeBuffer.wrap(out)
    }

    actual fun copyUint8ArrayInto(raw: JsAny, target: KNodeBuffer, targetOffset: Int): Int {
        val len = wasmUint8Length(raw)
        val count = minOf(len, target.length - targetOffset)
        for (i in 0 until count) {
            target.backing[target.byteOffset + targetOffset + i] = wasmGetByte(raw, i).toByte()
        }
        return count
    }

    actual fun call0(target: JsAny, method: String): JsAny? = wrapWasmInvoke {
        wasmCall0(target, method)
    }

    actual fun call1(target: JsAny, method: String, arg0: JsAny?): JsAny? = wrapWasmInvoke {
        wasmCall1(target, method, arg0)
    }

    actual fun call2(target: JsAny, method: String, arg0: JsAny?, arg1: JsAny?): JsAny? = wrapWasmInvoke {
        wasmCall2(target, method, arg0, arg1)
    }

    actual fun call3(target: JsAny, method: String, arg0: JsAny?, arg1: JsAny?, arg2: JsAny?): JsAny? = wrapWasmInvoke {
        wasmCall3(target, method, arg0, arg1, arg2)
    }

    actual fun call4(target: JsAny, method: String, arg0: JsAny?, arg1: JsAny?, arg2: JsAny?, arg3: JsAny?): JsAny? = wrapWasmInvoke {
        wasmCall4(target, method, arg0, arg1, arg2, arg3)
    }

    actual fun call5(target: JsAny, method: String, arg0: JsAny?, arg1: JsAny?, arg2: JsAny?, arg3: JsAny?, arg4: JsAny?): JsAny? = wrapWasmInvoke {
        wasmCall5(target, method, arg0, arg1, arg2, arg3, arg4)
    }

    actual fun callApply(target: JsAny, method: String, argsArray: JsAny): JsAny? = wrapWasmInvoke {
        wasmCallApply(target, method, argsArray)
    }

    actual fun construct0(owner: JsAny, ctorName: String): JsAny = wrapWasmInvoke {
        wasmConstruct0(owner, ctorName)
    }

    actual fun construct1(owner: JsAny, ctorName: String, arg0: JsAny?): JsAny = wrapWasmInvoke {
        wasmConstruct1(owner, ctorName, arg0)
    }

    actual fun construct2(owner: JsAny, ctorName: String, arg0: JsAny?, arg1: JsAny?): JsAny = wrapWasmInvoke {
        wasmConstruct2(owner, ctorName, arg0, arg1)
    }

    actual fun construct3(owner: JsAny, ctorName: String, arg0: JsAny?, arg1: JsAny?, arg2: JsAny?): JsAny = wrapWasmInvoke {
        wasmConstruct3(owner, ctorName, arg0, arg1, arg2)
    }

    actual fun fn0(block: () -> Unit): JsAny = wasmFn0(block)

    actual fun fn1(block: (JsAny?) -> Unit): JsAny = wasmFn1(block)

    actual fun fn2(block: (JsAny?, JsAny?) -> Unit): JsAny = wasmFn2(block)

    actual fun fn3(block: (JsAny?, JsAny?, JsAny?) -> Unit): JsAny = wasmFn3(block)

    actual fun fn4(block: (JsAny?, JsAny?, JsAny?, JsAny?) -> Unit): JsAny = wasmFn4(block)

    actual fun fn1Ret(block: (JsAny?) -> JsAny?): JsAny = wasmFn1Ret(block)

    actual fun fn2Ret(block: (JsAny?, JsAny?) -> JsAny?): JsAny = wasmFn2Ret(block)

    actual fun fn3Ret(block: (JsAny?, JsAny?, JsAny?) -> JsAny?): JsAny = wasmFn3Ret(block)

    actual fun <T> promiseToKNode(rawPromise: JsAny, mapper: (JsAny?) -> T): KNodePromise<T> =
        promiseToKNodeFinally(rawPromise, {}, mapper)

    actual fun <T> promiseToKNodeFinally(
        rawPromise: JsAny,
        onFinally: () -> Unit,
        mapper: (JsAny?) -> T
    ): KNodePromise<T> {
        val resolvers = KNodePromise.withResolvers<T>(NodeJsHelpers.activeEventLoop())
        wasmPromiseThen(
            p = rawPromise,
            ok = { value ->
                try {
                    onFinally()
                    resolvers.resolve(mapper(value))
                } catch (t: Throwable) {
                    resolvers.reject(t)
                }
            },
            err = { err ->
                try {
                    onFinally()
                } finally {
                    resolvers.reject(mapJsFailure(err))
                }
            }
        )
        return resolvers.promise
    }

    actual fun <T> callbackPromise(invoke: (cb: JsAny) -> Unit, mapper: (JsAny?) -> T): KNodePromise<T> {
        val resolvers = KNodePromise.withResolvers<T>(NodeJsHelpers.activeEventLoop())
        val cb = fn2 { err, result ->
            if (!isNullOrUndefined(err)) {
                resolvers.reject(mapJsFailure(err))
            } else {
                try {
                    resolvers.resolve(mapper(result))
                } catch (t: Throwable) {
                    resolvers.reject(t)
                }
            }
        }
        try {
            invoke(cb)
        } catch (t: Throwable) {
            resolvers.reject(t)
        }
        return resolvers.promise
    }

    actual fun runThrowing(block: () -> JsAny?): JsAny? = wrapWasmInvoke(block)

    actual fun mapJsFailure(rawError: JsAny?, fallbackMessage: String): Throwable {
        if (rawError == null || wasmIsNullOrUndefined(rawError)) return KNodeException(fallbackMessage)
        val name = wasmAsString(wasmGetProp(rawError, "name")) ?: ""
        val code = wasmAsString(wasmGetProp(rawError, "code"))
        val message = wasmAsString(wasmGetProp(rawError, "message")) ?: wasmAsString(rawError) ?: fallbackMessage
        if (name == "AssertionError" || code == "ERR_ASSERTION") {
            val op = wasmAsString(wasmGetProp(rawError, "operator"))
            val genMsg = asBoolean(wasmGetProp(rawError, "generatedMessage")) ?: false
            return KNodeAssertionError(
                message = message,
                operator = op,
                actual = wasmAsString(wasmGetProp(rawError, "actual")),
                expected = wasmAsString(wasmGetProp(rawError, "expected")),
                generatedMessage = genMsg
            )
        }
        if (name == "AbortError" || code == "ABORT_ERR") {
            return KNodeAbortError(reason = message, message = message)
        }
        val errno = asInt(wasmGetProp(rawError, "errno"))
        val syscall = wasmAsString(wasmGetProp(rawError, "syscall"))
        if (code != null && errno != null && syscall != null) {
            return KNodeSystemException(
                code = code,
                errno = errno,
                syscall = syscall,
                path = wasmAsString(wasmGetProp(rawError, "path")),
                dest = wasmAsString(wasmGetProp(rawError, "dest")),
                message = message
            )
        }
        return KNodeException(message = message, code = code)
    }

    actual fun toJsError(throwable: Throwable): JsAny {
        val err = wasmNewError(throwable.message ?: throwable.toString())
        if (throwable is KNodeException && throwable.code != null) {
            wasmSetProp(err, "code", wasmFromString(throwable.code!!))
        }
        if (throwable is KNodeSystemException) {
            wasmSetProp(err, "errno", wasmFromInt(throwable.errno))
            wasmSetProp(err, "syscall", wasmFromString(throwable.syscall))
            throwable.path?.let { wasmSetProp(err, "path", wasmFromString(it)) }
            throwable.dest?.let { wasmSetProp(err, "dest", wasmFromString(it)) }
        }
        return err
    }

    actual fun currentTimeMillis(): Double = wasmDateNow()

    actual fun hrtimeNanos(): Double = wasmHrtimeNanos()

    actual fun queueMicrotask(block: () -> Unit) = wasmQueueMicrotask(block)

    actual fun currentPlatform(): String = wasmProcessPlatform()

    actual fun currentArch(): String = wasmProcessArch()

    private inline fun <R> wrapWasmInvoke(block: () -> R): R {
        try {
            return block()
        } catch (ex: JsException) {
            throw mapJsFailure(ex.thrownValue, ex.message ?: "Node.js JS error")
        }
    }
}
