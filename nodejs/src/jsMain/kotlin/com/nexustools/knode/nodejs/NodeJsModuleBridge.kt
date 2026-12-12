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
import org.khronos.webgl.Int8Array
import org.khronos.webgl.Uint8Array
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.Promise
import kotlin.js.unsafeCast


internal actual object NodeJsModuleBridge {
    actual fun requireBuiltin(id: String): JsAny {
        return requireBuiltinOrNull(id)
            ?: throw KNodeUnsupportedCapabilityException(
                capability = id,
                message = "Node.js built-in module '$id' is not available in this runtime"
            )
    }

    actual fun requireBuiltinOrNull(id: String): JsAny? {
        val raw = jsRequireBuiltinRaw(id)
        if (raw == null || raw === undefined) return null
        return (raw as Any).unsafeCast<JsAny>()
    }

    actual fun globalThisObject(): JsAny =
        js("globalThis").unsafeCast<JsAny>()

    actual fun globalProcessObject(): JsAny =
        js("globalThis.process").unsafeCast<JsAny>()

    actual fun globalConsoleObject(): JsAny =
        js("globalThis.console").unsafeCast<JsAny>()

    actual fun globalPerformanceObject(): JsAny =
        js("globalThis.performance").unsafeCast<JsAny>()

    actual fun globalFetchNamespace(): JsAny =
        js("({ fetch: globalThis.fetch, Headers: globalThis.Headers, Request: globalThis.Request, Response: globalThis.Response })")
            .unsafeCast<JsAny>()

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

    actual fun isBufferOrUint8Array(value: JsAny?): Boolean {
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
        val v: dynamic = a[index]
        if (v == null || v === undefined) return null
        return (v as Any).unsafeCast<JsAny>()
    }

    actual fun getProp(target: JsAny, name: String): JsAny? {
        val t: dynamic = target
        val v: dynamic = t[name]
        if (v == null || v === undefined) return null
        return (v as Any).unsafeCast<JsAny>()
    }

    actual fun setProp(target: JsAny, name: String, value: JsAny?) {
        val t: dynamic = target
        val v: dynamic = value
        t[name] = v
    }

    actual fun deleteProp(target: JsAny, name: String) {
        val t: dynamic = target
        jsDeleteProp(t, name)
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

    actual fun fromString(value: String): JsAny =
        (value as Any).unsafeCast<JsAny>()

    actual fun fromInt(value: Int): JsAny =
        (value as Any).unsafeCast<JsAny>()

    actual fun fromDouble(value: Double): JsAny =
        (value as Any).unsafeCast<JsAny>()

    actual fun fromBoolean(value: Boolean): JsAny =
        (value as Any).unsafeCast<JsAny>()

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
        return when (d) {
            is Boolean -> d
            else -> js("Boolean")(d) as Boolean
        }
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

    actual fun call4(target: JsAny, method: String, arg0: JsAny?, arg1: JsAny?, arg2: JsAny?, arg3: JsAny?): JsAny? = wrapInvoke {
        val t: dynamic = target
        val a0: dynamic = arg0
        val a1: dynamic = arg1
        val a2: dynamic = arg2
        val a3: dynamic = arg3
        wrapNullable(t[method].call(t, a0, a1, a2, a3))
    }

    actual fun call5(target: JsAny, method: String, arg0: JsAny?, arg1: JsAny?, arg2: JsAny?, arg3: JsAny?, arg4: JsAny?): JsAny? = wrapInvoke {
        val t: dynamic = target
        val a0: dynamic = arg0
        val a1: dynamic = arg1
        val a2: dynamic = arg2
        val a3: dynamic = arg3
        val a4: dynamic = arg4
        wrapNullable(t[method].call(t, a0, a1, a2, a3, a4))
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
    }!!

    actual fun construct1(owner: JsAny, ctorName: String, arg0: JsAny?): JsAny = wrapInvoke {
        val o: dynamic = owner
        val ctor: dynamic = o[ctorName]
        val a0: dynamic = arg0
        (jsConstruct1(ctor, a0) as Any).unsafeCast<JsAny>()
    }!!

    actual fun construct2(owner: JsAny, ctorName: String, arg0: JsAny?, arg1: JsAny?): JsAny = wrapInvoke {
        val o: dynamic = owner
        val ctor: dynamic = o[ctorName]
        val a0: dynamic = arg0
        val a1: dynamic = arg1
        (jsConstruct2(ctor, a0, a1) as Any).unsafeCast<JsAny>()
    }!!

    actual fun construct3(owner: JsAny, ctorName: String, arg0: JsAny?, arg1: JsAny?, arg2: JsAny?): JsAny = wrapInvoke {
        val o: dynamic = owner
        val ctor: dynamic = o[ctorName]
        val a0: dynamic = arg0
        val a1: dynamic = arg1
        val a2: dynamic = arg2
        (jsConstruct3(ctor, a0, a1, a2) as Any).unsafeCast<JsAny>()
    }!!

    actual fun fn0(block: () -> Unit): JsAny {
        val f: () -> Unit = block
        return (f as Any).unsafeCast<JsAny>()
    }

    actual fun fn1(block: (JsAny?) -> Unit): JsAny {
        val f: (dynamic) -> Unit = { a -> block(wrapNullable(a)) }
        return (f as Any).unsafeCast<JsAny>()
    }

    actual fun fn2(block: (JsAny?, JsAny?) -> Unit): JsAny {
        val f: (dynamic, dynamic) -> Unit = { a, b -> block(wrapNullable(a), wrapNullable(b)) }
        return (f as Any).unsafeCast<JsAny>()
    }

    actual fun fn3(block: (JsAny?, JsAny?, JsAny?) -> Unit): JsAny {
        val f: (dynamic, dynamic, dynamic) -> Unit = { a, b, c -> block(wrapNullable(a), wrapNullable(b), wrapNullable(c)) }
        return (f as Any).unsafeCast<JsAny>()
    }

    actual fun fn4(block: (JsAny?, JsAny?, JsAny?, JsAny?) -> Unit): JsAny {
        val f: (dynamic, dynamic, dynamic, dynamic) -> Unit = { a, b, c, d -> block(wrapNullable(a), wrapNullable(b), wrapNullable(c), wrapNullable(d)) }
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

    actual fun fn3Ret(block: (JsAny?, JsAny?, JsAny?) -> JsAny?): JsAny {
        val f: (dynamic, dynamic, dynamic) -> dynamic = { a, b, c -> block(wrapNullable(a), wrapNullable(b), wrapNullable(c)) }
        return (f as Any).unsafeCast<JsAny>()
    }

    actual fun <T> promiseToKNode(rawPromise: JsAny, mapper: (JsAny?) -> T): KNodePromise<T> =
        promiseToKNodeFinally(rawPromise, {}, mapper)

    actual fun <T> promiseToKNodeFinally(
        rawPromise: JsAny,
        onFinally: () -> Unit,
        mapper: (JsAny?) -> T
    ): KNodePromise<T> {
        val resolvers = KNodePromise.withResolvers<T>(NodeJsHelpers.activeEventLoop())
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
                    resolvers.reject(mapThrowable(err))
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

    actual fun runThrowing(block: () -> JsAny?): JsAny? = wrapInvoke(block)

    actual fun mapJsFailure(rawError: JsAny?, fallbackMessage: String): Throwable {
        if (isNullOrUndefined(rawError)) return KNodeException(fallbackMessage)
        val e: dynamic = rawError
        val name = if (e.name != null && e.name !== undefined) e.name.toString() as String else ""
        val code = if (e.code != null && e.code !== undefined) e.code.toString() as String else null
        val message = if (e.message != null && e.message !== undefined) e.message.toString() as String else e.toString() as String
        if (name == "AssertionError" || code == "ERR_ASSERTION") {
            val op = if (e.operator != null && e.operator !== undefined) e.operator.toString() as String else null
            val genMsg = if (e.generatedMessage is Boolean) e.generatedMessage as Boolean else false
            return KNodeAssertionError(
                message = message,
                operator = op,
                actual = e.actual as Any?,
                expected = e.expected as Any?,
                generatedMessage = genMsg
            )
        }
        if (name == "AbortError" || code == "ABORT_ERR") {
            return KNodeAbortError(reason = e.cause ?: message, message = message)
        }
        if (code != null && e.errno is Number && e.syscall is String) {
            return KNodeSystemException(
                code = code,
                errno = (e.errno as Number).toInt(),
                syscall = e.syscall as String,
                path = e.path as? String,
                dest = e.dest as? String,
                message = message
            )
        }
        return KNodeException(message = message, code = code)
    }

    actual fun toJsError(throwable: Throwable): JsAny {
        val msg = throwable.message ?: throwable.toString()
        val err = jsNewError(msg)
        if (throwable is KNodeException && throwable.code != null) {
            err.code = throwable.code
        }
        if (throwable is KNodeSystemException) {
            err.errno = throwable.errno
            err.syscall = throwable.syscall
            if (throwable.path != null) err.path = throwable.path
            if (throwable.dest != null) err.dest = throwable.dest
        }
        return (err as Any).unsafeCast<JsAny>()
    }

    actual fun currentTimeMillis(): Double = js("Date.now()") as Double

    actual fun hrtimeNanos(): Double = js("Number(globalThis.process.hrtime.bigint())") as Double

    actual fun queueMicrotask(block: () -> Unit) {
        js("globalThis.queueMicrotask")(block)
    }

    actual fun currentPlatform(): String = js("globalThis.process.platform") as String

    actual fun currentArch(): String = js("globalThis.process.arch") as String

    private fun wrapNullable(value: dynamic): JsAny? {
        if (value == null || value === undefined) return null
        return (value as Any).unsafeCast<JsAny>()
    }

    private inline fun <R> wrapInvoke(block: () -> R): R {
        try {
            return block()
        } catch (t: Throwable) {
            if (t is KNodeException) throw t
            throw mapThrowable(t)
        }
    }

    private fun mapThrowable(t: Any?): Throwable {
        if (t is KNodeException) return t
        if (t is Throwable) {
            val d: dynamic = t.asDynamic()
            if (d.code != null && d.code !== undefined) {
                return mapJsFailure((d as Any).unsafeCast<JsAny>(), t.message ?: t.toString())
            }
            return t
        }
        return mapJsFailure(wrapNullable(t))
    }
}

private fun jsRequireBuiltinRaw(id: String): dynamic =
    js("(globalThis.process && typeof globalThis.process.getBuiltinModule === 'function') ? globalThis.process.getBuiltinModule(id) : (() => { try { return require(id); } catch (e) { if (e && e.code === 'ERR_UNKNOWN_BUILTIN_MODULE') return null; throw e; } })()")

private fun jsTypeOf(v: dynamic): String = js("typeof v") as String
private fun jsDeleteProp(o: dynamic, k: String) { js("delete o[k]") }
private fun jsHasProp(o: dynamic, k: String): Boolean = js("Object.prototype.hasOwnProperty.call(o, k)") as Boolean
private fun jsConstruct0(ctor: dynamic): dynamic = js("new ctor()")
private fun jsConstruct1(ctor: dynamic, a0: dynamic): dynamic = js("new ctor(a0)")
private fun jsConstruct2(ctor: dynamic, a0: dynamic, a1: dynamic): dynamic = js("new ctor(a0, a1)")
private fun jsConstruct3(ctor: dynamic, a0: dynamic, a1: dynamic, a2: dynamic): dynamic = js("new ctor(a0, a1, a2)")
private fun jsNewError(msg: String): dynamic = js("new Error(msg)")
private fun jsWrapUint8Array(buf: dynamic): dynamic = js("new Uint8Array(buf)")
