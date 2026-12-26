@file:OptIn(ExperimentalWasmJsInterop::class, KNodeInternalNativeSpi::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.exception.KNodeAssertionError
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.model.KNodeCpuInfo
import com.nexustools.knode.model.KNodeCpuTimes
import com.nexustools.knode.model.KNodeFsStats
import com.nexustools.knode.model.KNodeHttpRequestOptions
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeInternalNativeSpi
import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.JsException
import kotlin.js.JsReference
import kotlin.js.toJsReference
import kotlin.js.unsafeCast

private class WasmJsBufferHandle(val raw: JsAny)

@JsFun("(id) => (globalThis.process && typeof globalThis.process.getBuiltinModule === 'function') ? globalThis.process.getBuiltinModule(id) : (typeof require === 'function' ? (() => { try { return require(id); } catch (e) { if (e && e.code === 'ERR_UNKNOWN_BUILTIN_MODULE') return null; throw e; } })() : null)")
private external fun wasmRequireBuiltin(id: String): JsAny?

@JsFun("() => globalThis.process")
private external fun wasmGlobalProcess(): NodeProcessExternal

@JsFun("() => globalThis.console")
private external fun wasmGlobalConsole(): NodeConsoleExternal

@JsFun("() => globalThis.performance")
private external fun wasmGlobalPerformance(): NodePerformanceExternal

@JsFun("() => ({ fetch: globalThis.fetch, Headers: globalThis.Headers, Request: globalThis.Request, Response: globalThis.Response })")
private external fun wasmGlobalFetchNamespace(): NodeFetchModuleExternal

@JsFun("() => Date.now()")
private external fun wasmDateNow(): Double

@JsFun("() => Number(globalThis.process.hrtime.bigint())")
private external fun wasmHrtimeNanos(): Double

@JsFun("() => globalThis.process.platform")
private external fun wasmProcessPlatform(): String

@JsFun("() => globalThis.process.arch")
private external fun wasmProcessArch(): String

@JsFun("(v) => v === null || v === undefined")
private external fun wasmIsNullOrUndefined(v: JsAny?): Boolean

@JsFun("(a, b) => a === b")
private external fun wasmStrictEquals(a: JsAny, b: JsAny): Boolean

@JsFun("(v) => typeof v")
private external fun wasmTypeOf(v: JsAny?): String

@JsFun("(v) => Array.isArray(v)")
private external fun wasmIsArray(v: JsAny?): Boolean

@JsFun("(v) => v instanceof Uint8Array")
private external fun wasmIsUint8Array(v: JsAny?): Boolean

@JsFun("(o, k) => typeof o[k] === 'function'")
private external fun wasmHasFunction(o: JsAny, k: String): Boolean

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

@JsFun("(it) => (it === null || it === undefined) ? null : Array.from(it)")
private external fun wasmArrayFromIterable(it: JsAny?): JsAny?

@JsFun("(obj, k) => obj[k]")
private external fun wasmGetProp(obj: JsAny, k: String): JsAny?

@JsFun("(obj, k, v) => { obj[k] = v; }")
private external fun wasmSetProp(obj: JsAny, k: String, v: JsAny?)

@JsFun("(obj, k) => { delete obj[k]; }")
private external fun wasmDeleteProp(obj: JsAny, k: String)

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

@JsFun("(s) => BigInt(s)")
private external fun wasmBigInt(s: String): JsAny

@JsFun("(v) => { if (v === null || v === undefined) return null; if (typeof v === 'string') return v; if (Array.isArray(v)) return v.join(', '); if (typeof v === 'symbol') return v.toString(); if (typeof v === 'object' && typeof v.toString !== 'function') return Object.prototype.toString.call(v); return String(v); }")
private external fun wasmAsString(v: JsAny?): String?

@JsFun("(v) => (typeof v === 'number' || typeof v === 'boolean') ? (v | 0) : Number.parseInt(String(v), 10)")
private external fun wasmAsIntRaw(v: JsAny): Int

@JsFun("(v) => typeof v === 'number' ? v : Number(v)")
private external fun wasmAsDoubleRaw(v: JsAny): Double

@JsFun("(v) => Boolean(v)")
private external fun wasmAsBooleanRaw(v: JsAny): Boolean

@JsFun("(s) => JSON.parse(s)")
private external fun wasmJsonParse(s: String): JsAny?

@JsFun("(v) => { const s = JSON.stringify(v); return s === undefined ? null : s; }")
private external fun wasmJsonStringify(v: JsAny?): String?

@JsFun("(ctor) => new ctor()")
private external fun wasmConstruct0(ctor: JsAny): JsAny

@JsFun("(ctor, a0) => new ctor(a0)")
private external fun wasmConstruct1(ctor: JsAny, a0: JsAny?): JsAny

@JsFun("(ctor, a0, a1) => new ctor(a0, a1)")
private external fun wasmConstruct2(ctor: JsAny, a0: JsAny?, a1: JsAny?): JsAny

@JsFun("(p) => new RegExp(p)")
private external fun wasmNewRegExp(p: String): JsAny

@JsFun("() => new AbortController()")
private external fun wasmNewAbortController(): NodeAbortControllerExternal

@JsFun("(ab) => new Uint8Array(ab)")
private external fun wasmNewUint8ArrayView(ab: JsAny): JsAny

@JsFun("(exec) => new Promise(exec)")
private external fun wasmNewPromise(exec: JsAny): JsAny

@JsFun("(fn) => fn()")
private external fun wasmCallFn0(fn: JsAny): JsAny?

@JsFun("(fn, a0) => fn(a0)")
private external fun wasmCallFn1(fn: JsAny, a0: JsAny?): JsAny?

@JsFun("(fn, a0, a1) => fn(a0, a1)")
private external fun wasmCallFn2(fn: JsAny, a0: JsAny?, a1: JsAny?): JsAny?

@JsFun("(t, m, args) => t[m](...args)")
private external fun wasmCallMethodApply(t: JsAny, m: String, args: JsAny): JsAny?

@JsFun("(cb) => () => cb()")
private external fun wasmFn0(cb: () -> Unit): JsAny

@JsFun("(cb) => () => cb()")
private external fun wasmFn0Ret(cb: () -> JsAny?): JsAny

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

@JsFun("(len) => new Uint8Array(len)")
private external fun wasmNewUint8Array(len: Int): JsAny

@JsFun("(s) => Buffer.from(s, 'latin1')")
private external fun wasmBufferFromLatin1(s: String): JsAny

@JsFun("(u8) => (ArrayBuffer.isView(u8) ? Buffer.from(u8.buffer, u8.byteOffset, u8.byteLength) : Buffer.from(u8)).toString('latin1')")
private external fun wasmBufferToLatin1(u8: JsAny): String

@JsFun("(u8) => u8.byteLength | 0")
private external fun wasmUint8ByteLength(u8: JsAny): Int

@JsFun("(u8, start, end) => u8.subarray(start, end)")
private external fun wasmUint8Subarray(u8: JsAny, start: Int, end: Int): JsAny

@JsFun("(p, ok, err) => p.then((v) => ok(v), (e) => err(e))")
private external fun wasmPromiseThen(p: JsAny, ok: (JsAny?) -> Unit, err: (JsAny?) -> Unit)

@JsFun("(msg) => new Error(msg)")
private external fun wasmNewError(msg: String): JsAny

@JsFun("(osMod) => { const list = osMod.cpus(); let out = ''; for (let i = 0; i < list.length; i++) { const c = list[i]; const m = String(c.model || ''); const t = c.times || {}; out += m.length + ':' + m + (c.speed | 0) + ',' + (t.user ?? 0) + ',' + (t.nice ?? 0) + ',' + (t.sys ?? 0) + ',' + (t.idle ?? 0) + ',' + (t.irq ?? 0) + ';'; } return out; }")
private external fun wasmOsCpusPacked(osMod: JsAny): String

@JsFun("(s) => ((s.isFile()?1:0)|(s.isDirectory()?2:0)|(s.isSymbolicLink()?4:0)|(s.isBlockDevice()?8:0)|(s.isCharacterDevice()?16:0)|(s.isFIFO()?32:0)|(s.isSocket()?64:0)) + ',' + (s.dev||0) + ',' + (s.mode||0) + ',' + (s.nlink??1) + ',' + (s.uid||0) + ',' + (s.gid||0) + ',' + (s.rdev||0) + ',' + (s.size||0) + ',' + (s.blksize??4096) + ',' + (s.blocks||0) + ',' + (s.atimeMs||0) + ',' + (s.mtimeMs||0) + ',' + (s.ctimeMs||0) + ',' + (s.birthtimeMs||0)")
private external fun wasmPackStats(s: JsAny): String

@JsFun("(fsMod, p) => { const s = fsMod.statSync(p); return ((s.isFile()?1:0)|(s.isDirectory()?2:0)|(s.isSymbolicLink()?4:0)|(s.isBlockDevice()?8:0)|(s.isCharacterDevice()?16:0)|(s.isFIFO()?32:0)|(s.isSocket()?64:0)) + ',' + (s.dev||0) + ',' + (s.mode||0) + ',' + (s.nlink??1) + ',' + (s.uid||0) + ',' + (s.gid||0) + ',' + (s.rdev||0) + ',' + (s.size||0) + ',' + (s.blksize??4096) + ',' + (s.blocks||0) + ',' + (s.atimeMs||0) + ',' + (s.mtimeMs||0) + ',' + (s.ctimeMs||0) + ',' + (s.birthtimeMs||0); }")
private external fun wasmFsStatSyncPacked(fsMod: JsAny, p: String): String

@JsFun("(fsMod, p) => { const s = fsMod.lstatSync(p); return ((s.isFile()?1:0)|(s.isDirectory()?2:0)|(s.isSymbolicLink()?4:0)|(s.isBlockDevice()?8:0)|(s.isCharacterDevice()?16:0)|(s.isFIFO()?32:0)|(s.isSocket()?64:0)) + ',' + (s.dev||0) + ',' + (s.mode||0) + ',' + (s.nlink??1) + ',' + (s.uid||0) + ',' + (s.gid||0) + ',' + (s.rdev||0) + ',' + (s.size||0) + ',' + (s.blksize??4096) + ',' + (s.blocks||0) + ',' + (s.atimeMs||0) + ',' + (s.mtimeMs||0) + ',' + (s.ctimeMs||0) + ',' + (s.birthtimeMs||0); }")
private external fun wasmFsLstatSyncPacked(fsMod: JsAny, p: String): String

@JsFun("(netMod, port, host, path, localAddress, localPort, hasLocalPort, family, noDelay, keepAlive, keepAliveInitialDelay, timeoutMs, allowHalfOpen, cb) => { const opts = path !== null ? { path } : { port, host }; if (localAddress !== null) opts.localAddress = localAddress; if (hasLocalPort) opts.localPort = localPort; if (family !== 0) opts.family = family; opts.noDelay = noDelay; opts.keepAlive = keepAlive; opts.keepAliveInitialDelay = keepAliveInitialDelay; if (timeoutMs > 0) opts.timeout = timeoutMs; opts.allowHalfOpen = allowHalfOpen; return cb !== null ? netMod.connect(opts, cb) : netMod.connect(opts); }")
private external fun wasmNetConnectOptions(
    netMod: JsAny,
    port: Int,
    host: String,
    path: String?,
    localAddress: String?,
    localPort: Int,
    hasLocalPort: Boolean,
    family: Int,
    noDelay: Boolean,
    keepAlive: Boolean,
    keepAliveInitialDelay: Double,
    timeoutMs: Double,
    allowHalfOpen: Boolean,
    cb: JsAny?
): NodeNetSocketExternal

@JsFun("(httpMod, isGet, url, method, host, hostname, port, hasPort, path, headers, timeoutMs, hasTimeout, signal, cb) => { const opts = { method }; if (host !== null) opts.host = host; if (hostname !== null) opts.hostname = hostname; if (hasPort) opts.port = port; if (path !== null) opts.path = path; if (headers !== null) opts.headers = headers; if (hasTimeout) opts.timeout = timeoutMs; if (signal !== null) opts.signal = signal; if (isGet) { return cb !== null ? httpMod.get(url, opts, cb) : httpMod.get(url, opts); } return cb !== null ? httpMod.request(url, opts, cb) : httpMod.request(url, opts); }")
private external fun wasmHttpRequest(
    httpMod: JsAny,
    isGet: Boolean,
    url: String,
    method: String,
    host: String?,
    hostname: String?,
    port: Int,
    hasPort: Boolean,
    path: String?,
    headers: JsAny?,
    timeoutMs: Double,
    hasTimeout: Boolean,
    signal: JsAny?,
    cb: JsAny?
): NodeHttpClientRequestExternal

internal actual fun loadNodeBuiltinRaw(id: String): JsAny =
    loadNodeBuiltinOrNullRaw(id)
        ?: throw KNodeUnsupportedCapabilityException(
            capability = id,
            message = "Node.js built-in module '$id' is not available in this runtime"
        )

internal actual fun loadNodeBuiltinOrNullRaw(id: String): JsAny? =
    mapNodeError { wasmRequireBuiltin(id) }

internal actual fun <T : JsAny> castJsAny(raw: JsAny): T = raw.unsafeCast<T>()

internal actual fun jsGlobalProcess(): NodeProcessExternal = wasmGlobalProcess()

internal actual fun jsGlobalConsole(): NodeConsoleExternal = wasmGlobalConsole()

internal actual fun jsGlobalPerformance(): NodePerformanceExternal = wasmGlobalPerformance()

internal actual fun jsGlobalFetchNamespace(): NodeFetchModuleExternal = wasmGlobalFetchNamespace()

internal actual fun jsDateNow(): Double = wasmDateNow()

internal actual fun jsHrtimeNanos(): Double = wasmHrtimeNanos()

internal actual fun jsCurrentPlatform(): String = wasmProcessPlatform()

internal actual fun jsCurrentArch(): String = wasmProcessArch()

internal actual fun normalizeNodeThrowable(t: Throwable): Throwable {
    if (t is KNodeException) return t
    if (t is JsException) return mapJsFailure(t.thrownValue, t.message ?: "Node.js JS error")
    return t
}

internal actual fun <R> mapAnyNodeError(block: () -> R): R = mapNodeError(block)

internal actual fun mapJsFailure(rawError: JsAny?, fallbackMessage: String): Throwable {
    if (rawError == null || wasmIsNullOrUndefined(rawError)) return KNodeException(fallbackMessage)
    val name = wasmAsString(wasmGetProp(rawError, "name")) ?: ""
    val rawCodeProp = wasmGetProp(rawError, "code")
    val isNumericCode = rawCodeProp != null && !wasmIsNullOrUndefined(rawCodeProp) && wasmTypeOf(rawCodeProp) == "number"
    val rawCode = if (!isNumericCode) wasmAsString(rawCodeProp) else null
    val statusProp = wasmGetProp(rawError, "status")
    val signalProp = wasmGetProp(rawError, "signal")
    val hasSignal = signalProp != null && !wasmIsNullOrUndefined(signalProp)
    val hasStatusOrSignal = (statusProp != null && !wasmIsNullOrUndefined(statusProp)) || hasSignal || isNumericCode
    val code = when {
        rawCode == "ERR_CHILD_PROCESS_MAXBUFFER" -> "ERR_CHILD_PROCESS_STDIO_MAXBUFFER"
        rawCode != null -> rawCode
        hasSignal -> "ERR_CHILD_PROCESS_SIGNAL"
        hasStatusOrSignal -> "ERR_CHILD_PROCESS_EXIT"
        else -> null
    }
    val message = wasmAsString(wasmGetProp(rawError, "message")) ?: wasmAsString(rawError) ?: fallbackMessage
    if (name == "AssertionError" || code == "ERR_ASSERTION") {
        val op = wasmAsString(wasmGetProp(rawError, "operator"))
        val genMsg = jsAsBoolean(wasmGetProp(rawError, "generatedMessage")) ?: false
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
    val errno = jsAsInt(wasmGetProp(rawError, "errno"))
    val syscall = wasmAsString(wasmGetProp(rawError, "syscall"))
    val isZlibSysError = code != null && (
        code.startsWith("ZSTD_") || code.startsWith("Z_") || code.startsWith("ERR_ZLIB_")
    )
    if (code != null && !hasStatusOrSignal && errno != null && (syscall != null || isZlibSysError)) {
        return KNodeSystemException(
            code = code,
            errno = errno,
            syscall = syscall ?: "zlib",
            path = wasmAsString(wasmGetProp(rawError, "path")),
            dest = wasmAsString(wasmGetProp(rawError, "dest")),
            message = message
        )
    }
    return KNodeException(message = message, code = code)
}

internal actual fun toJsError(throwable: Throwable): JsAny {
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

internal actual fun jsIsNullOrUndefined(value: JsAny?): Boolean = wasmIsNullOrUndefined(value)

internal actual fun jsStrictEquals(a: JsAny, b: JsAny): Boolean = wasmStrictEquals(a, b)

internal actual fun jsTypeOf(value: JsAny?): String = wasmTypeOf(value)

internal actual fun jsIsArray(value: JsAny?): Boolean = wasmIsArray(value)

internal actual fun jsIsUint8Array(value: JsAny?): Boolean =
    !wasmIsNullOrUndefined(value) && wasmIsUint8Array(value)

internal actual fun jsHasFunction(target: JsAny, name: String): Boolean =
    wasmHasFunction(target, name)

internal actual fun newJsObject(): JsAny = wasmNewObject()

internal actual fun newJsArray(): JsAny = wasmNewArray()

internal actual fun jsArrayPush(array: JsAny, item: JsAny?) = wasmArrayPush(array, item)

internal actual fun jsArrayLength(array: JsAny): Int = wasmArrayLength(array)

internal actual fun jsArrayGet(array: JsAny, index: Int): JsAny? = wasmArrayGet(array, index)

internal actual fun jsArrayFromIterable(iterable: JsAny?): JsAny? = wasmArrayFromIterable(iterable)

internal actual fun jsGetProp(target: JsAny, name: String): JsAny? = wasmGetProp(target, name)

internal actual fun jsSetProp(target: JsAny, name: String, value: JsAny?) = wasmSetProp(target, name, value)

internal actual fun jsDeleteProp(target: JsAny, name: String) = wasmDeleteProp(target, name)

internal actual fun jsObjectKeys(target: JsAny): List<String> {
    val arr = wasmObjectKeys(target)
    val len = wasmArrayLength(arr)
    return List(len) { idx -> wasmAsString(wasmArrayGet(arr, idx)) ?: "" }
}

internal actual fun jsFromString(value: String): JsAny = wasmFromString(value)

internal actual fun jsFromInt(value: Int): JsAny = wasmFromInt(value)

internal actual fun jsFromDouble(value: Double): JsAny = wasmFromDouble(value)

internal actual fun jsFromBoolean(value: Boolean): JsAny = wasmFromBoolean(value)

internal actual fun jsBigInt(decimalString: String): JsAny = wasmBigInt(decimalString)

internal actual fun rawThrowableOrNull(raw: JsAny?): Throwable? = null

internal actual fun jsAsString(value: JsAny?): String? = wasmAsString(value)

internal actual fun jsAsInt(value: JsAny?): Int? {
    if (value == null || wasmIsNullOrUndefined(value)) return null
    val t = wasmTypeOf(value)
    return when (t) {
        "number", "boolean" -> wasmAsIntRaw(value)
        else -> wasmAsString(value)?.toIntOrNull()
    }
}

internal actual fun jsAsDouble(value: JsAny?): Double? {
    if (value == null || wasmIsNullOrUndefined(value)) return null
    val t = wasmTypeOf(value)
    return if (t == "number") wasmAsDoubleRaw(value) else wasmAsString(value)?.toDoubleOrNull()
}

internal actual fun jsAsBoolean(value: JsAny?): Boolean? {
    if (value == null || wasmIsNullOrUndefined(value)) return null
    return wasmAsBooleanRaw(value)
}

internal actual fun jsJsonParse(text: String): JsAny? = mapNodeError { wasmJsonParse(text) }

internal actual fun jsJsonStringify(value: JsAny?): String? = wasmJsonStringify(value)

internal actual fun jsConstruct0(ctor: JsAny): JsAny = mapNodeError { wasmConstruct0(ctor) }

internal actual fun jsConstruct1(ctor: JsAny, arg0: JsAny?): JsAny = mapNodeError { wasmConstruct1(ctor, arg0) }

internal actual fun jsConstruct2(ctor: JsAny, arg0: JsAny?, arg1: JsAny?): JsAny =
    mapNodeError { wasmConstruct2(ctor, arg0, arg1) }

internal actual fun jsNewRegExp(pattern: String): JsAny = mapNodeError { wasmNewRegExp(pattern) }

internal actual fun jsNewAbortController(): NodeAbortControllerExternal = wasmNewAbortController()

internal actual fun jsNewUint8ArrayView(arrayBuffer: JsAny): JsAny = wasmNewUint8ArrayView(arrayBuffer)

internal actual fun jsNewPromise(executor: JsAny): JsAny = wasmNewPromise(executor)

internal actual fun jsCallFn0(fn: JsAny): JsAny? = mapNodeError { wasmCallFn0(fn) }

internal actual fun jsCallFn1(fn: JsAny, arg0: JsAny?): JsAny? = mapNodeError { wasmCallFn1(fn, arg0) }

internal actual fun jsCallFn2(fn: JsAny, arg0: JsAny?, arg1: JsAny?): JsAny? = mapNodeError { wasmCallFn2(fn, arg0, arg1) }

internal actual fun jsCallMethodApply(target: JsAny, method: String, argsArray: JsAny): JsAny? =
    mapNodeError { wasmCallMethodApply(target, method, argsArray) }

internal actual fun jsFn0(block: () -> Unit): JsAny = wasmFn0(block)

internal actual fun jsFn0Ret(block: () -> JsAny?): JsAny = wasmFn0Ret(block)

internal actual fun jsFn1(block: (JsAny?) -> Unit): JsAny = wasmFn1(block)

internal actual fun jsFn2(block: (JsAny?, JsAny?) -> Unit): JsAny = wasmFn2(block)

internal actual fun jsFn3(block: (JsAny?, JsAny?, JsAny?) -> Unit): JsAny = wasmFn3(block)

internal actual fun jsFn4(block: (JsAny?, JsAny?, JsAny?, JsAny?) -> Unit): JsAny = wasmFn4(block)

internal actual fun jsFn1Ret(block: (JsAny?) -> JsAny?): JsAny = wasmFn1Ret(block)

internal actual fun jsFn2Ret(block: (JsAny?, JsAny?) -> JsAny?): JsAny = wasmFn2Ret(block)

internal actual fun jsFn3Ret(block: (JsAny?, JsAny?, JsAny?) -> JsAny?): JsAny = wasmFn3Ret(block)

internal actual fun kBufferToJsView(buffer: KNodeBuffer): JsAny {
    if (buffer.length == 0) return wasmNewUint8Array(0)
    val handle = buffer.rawJsHandleOrNull() as? WasmJsBufferHandle
    if (handle != null) {
        return handle.raw
    }
    return bytesToJsView(buffer.backing, buffer.byteOffset, buffer.length)
}

internal actual fun bytesToJsView(bytes: ByteArray, offset: Int, length: Int): JsAny {
    if (length == 0) return wasmNewUint8Array(0)
    val chars = CharArray(length)
    for (i in 0 until length) {
        chars[i] = (bytes[offset + i].toInt() and 0xFF).toChar()
    }
    return wasmBufferFromLatin1(chars.concatToString())
}

internal actual fun jsViewToKBuffer(raw: JsAny): KNodeBuffer {
    val len = wasmUint8ByteLength(raw)
    if (len == 0) return KNodeBuffer.EMPTY
    return KNodeBuffer.wrapJsHandle(WasmJsBufferHandle(raw), len) { handle ->
        latin1ToByteArray(wasmBufferToLatin1((handle as WasmJsBufferHandle).raw))
    }
}

internal actual fun copyJsViewInto(
    raw: JsAny,
    target: KNodeBuffer,
    targetOffset: Int,
    maxCount: Int
): Int {
    val rawLen = wasmUint8ByteLength(raw)
    val count = minOf(rawLen, target.length - targetOffset, maxCount)
    if (count <= 0) return 0
    val slice = if (count < rawLen) wasmUint8Subarray(raw, 0, count) else raw
    val str = wasmBufferToLatin1(slice)
    val dst = target.backing
    val base = target.byteOffset + targetOffset
    for (i in 0 until count) {
        dst[base + i] = str[i].code.toByte()
    }
    return count
}

internal actual fun allocReadTargetView(buffer: KNodeBuffer, offset: Int, length: Int): JsAny =
    wasmNewUint8Array(length)

internal actual fun commitReadTargetView(view: JsAny, bytesRead: Int, buffer: KNodeBuffer, offset: Int) {
    if (bytesRead > 0) {
        copyJsViewInto(view, buffer, offset, bytesRead)
    }
}

internal actual fun <T> jsPromiseToKNode(rawPromise: JsAny, mapper: (JsAny?) -> T): KNodePromise<T> =
    jsPromiseToKNodeFinally(rawPromise, {}, mapper)

internal actual fun <T> jsPromiseToKNodeFinally(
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
                resolvers.reject(normalizeNodeThrowable(t))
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

internal actual fun <T> jsCallbackPromise(invoke: (cb: JsAny) -> Unit, mapper: (JsAny?) -> T): KNodePromise<T> {
    val resolvers = KNodePromise.withResolvers<T>(NodeJsHelpers.activeEventLoop())
    val cb = jsFn2 { err, result ->
        if (!wasmIsNullOrUndefined(err)) {
            resolvers.reject(mapJsFailure(err))
        } else {
            try {
                resolvers.resolve(mapper(result))
            } catch (t: Throwable) {
                resolvers.reject(normalizeNodeThrowable(t))
            }
        }
    }
    try {
        invoke(cb)
    } catch (t: Throwable) {
        resolvers.reject(normalizeNodeThrowable(t))
    }
    return resolvers.promise
}

internal actual fun toOpaqueKotlinRef(value: Any): JsAny = value.toJsReference()

internal actual fun fromOpaqueKotlinRef(ref: JsAny?): Any? {
    if (ref == null || wasmIsNullOrUndefined(ref)) return null
    return ref.unsafeCast<JsReference<Any>>().get()
}

internal actual fun pathJoinVararg(pathMod: NodePathExternal, paths: Array<out String>): String =
    when (paths.size) {
        0 -> pathMod.join()
        1 -> pathMod.join(paths[0])
        2 -> pathMod.join(paths[0], paths[1])
        3 -> pathMod.join(paths[0], paths[1], paths[2])
        4 -> pathMod.join(paths[0], paths[1], paths[2], paths[3])
        else -> {
            val arr = newJsArray()
            for (p in paths) jsArrayPush(arr, jsFromString(p))
            jsAsString(jsCallMethodApply(pathMod, "join", arr)) ?: ""
        }
    }

internal actual fun pathResolveVararg(pathMod: NodePathExternal, paths: Array<out String>): String =
    when (paths.size) {
        0 -> pathMod.resolve()
        1 -> pathMod.resolve(paths[0])
        2 -> pathMod.resolve(paths[0], paths[1])
        3 -> pathMod.resolve(paths[0], paths[1], paths[2])
        4 -> pathMod.resolve(paths[0], paths[1], paths[2], paths[3])
        else -> {
            val arr = newJsArray()
            for (p in paths) jsArrayPush(arr, jsFromString(p))
            jsAsString(jsCallMethodApply(pathMod, "resolve", arr)) ?: ""
        }
    }

internal actual fun osCpusFast(osMod: NodeOsExternal): List<KNodeCpuInfo> {
    val packed = wasmOsCpusPacked(osMod)
    if (packed.isEmpty()) return emptyList()
    val out = mutableListOf<KNodeCpuInfo>()
    var pos = 0
    val n = packed.length
    while (pos < n) {
        val colon = packed.indexOf(':', pos)
        val modelLen = packed.substring(pos, colon).toInt()
        val modelStart = colon + 1
        val model = packed.substring(modelStart, modelStart + modelLen)
        pos = modelStart + modelLen
        val c1 = packed.indexOf(',', pos)
        val speed = packed.substring(pos, c1).toInt()
        val c2 = packed.indexOf(',', c1 + 1)
        val user = packed.substring(c1 + 1, c2).toDouble().toLong()
        val c3 = packed.indexOf(',', c2 + 1)
        val nice = packed.substring(c2 + 1, c3).toDouble().toLong()
        val c4 = packed.indexOf(',', c3 + 1)
        val sys = packed.substring(c3 + 1, c4).toDouble().toLong()
        val c5 = packed.indexOf(',', c4 + 1)
        val idle = packed.substring(c4 + 1, c5).toDouble().toLong()
        val semi = packed.indexOf(';', c5 + 1)
        val irq = packed.substring(c5 + 1, semi).toDouble().toLong()
        pos = semi + 1
        out.add(
            KNodeCpuInfo(
                model = model,
                speed = speed,
                times = KNodeCpuTimes(user = user, nice = nice, sys = sys, idle = idle, irq = irq)
            )
        )
    }
    return out
}

internal actual fun fsStatSyncFast(fsMod: NodeFsExternal, path: String): KNodeFsStats =
    mapNodeError { parsePackedStats(wasmFsStatSyncPacked(fsMod, path)) }

internal actual fun fsLstatSyncFast(fsMod: NodeFsExternal, path: String): KNodeFsStats =
    mapNodeError { parsePackedStats(wasmFsLstatSyncPacked(fsMod, path)) }

internal actual fun mapStatsFast(raw: JsAny): KNodeFsStats =
    parsePackedStats(wasmPackStats(raw))

internal actual fun netConnectPortHostFast(
    netMod: NodeNetExternal,
    port: Int,
    host: String,
    callback: (() -> Unit)?
): NodeNetSocketExternal = mapNodeError {
    if (callback != null) {
        netMod.connect(port, host, jsFn0(callback))
    } else {
        netMod.connect(port, host)
    }
}

internal actual fun netConnectOptionsFast(
    netMod: NodeNetExternal,
    options: KNodeNetConnectOptions,
    callback: (() -> Unit)?
): NodeNetSocketExternal = mapNodeError {
    wasmNetConnectOptions(
        netMod = netMod,
        port = options.port,
        host = options.host,
        path = options.path,
        localAddress = options.localAddress,
        localPort = options.localPort ?: 0,
        hasLocalPort = options.localPort != null,
        family = options.family,
        noDelay = options.noDelay,
        keepAlive = options.keepAlive,
        keepAliveInitialDelay = options.keepAliveInitialDelayMs.toDouble(),
        timeoutMs = options.timeoutMs.toDouble(),
        allowHalfOpen = options.allowHalfOpen,
        cb = callback?.let { jsFn0(it) }
    )
}

internal actual fun httpRequestFast(
    httpMod: NodeHttpExternal,
    isGet: Boolean,
    url: String,
    options: KNodeHttpRequestOptions,
    callback: JsAny?
): NodeHttpClientRequestExternal = mapNodeError {
    val jsHeaders = if (options.headers.isNotEmpty()) NodeJsHelpers.toJsStringMap(options.headers) else null
    val (jsSig, _) = NodeJsHelpers.attachAbortSignal(options.signal) {}
    wasmHttpRequest(
        httpMod = httpMod,
        isGet = isGet,
        url = url,
        method = options.method,
        host = options.host,
        hostname = options.hostname,
        port = options.port ?: 0,
        hasPort = options.port != null,
        path = options.path,
        headers = jsHeaders,
        timeoutMs = (options.timeoutMs ?: 0L).toDouble(),
        hasTimeout = options.timeoutMs != null,
        signal = jsSig,
        cb = callback
    )
}

internal actual fun consoleCallVariadic(target: NodeConsoleExternal, method: String, args: Array<out Any?>) {
    val arr = wasmNewArray()
    for (a in args) {
        wasmArrayPush(arr, NodeJsHelpers.toJsValue(a))
    }
    jsCallMethodApply(target, method, arr)
}

internal actual fun utilFormatVariadic(utilMod: NodeUtilExternal, format: String, args: Array<out Any?>): String {
    val arr = wasmNewArray()
    wasmArrayPush(arr, wasmFromString(format))
    for (a in args) {
        wasmArrayPush(arr, NodeJsHelpers.toJsValue(a))
    }
    return wasmAsString(jsCallMethodApply(utilMod, "format", arr)) ?: ""
}

private fun latin1ToByteArray(str: String): ByteArray {
    val len = str.length
    val out = ByteArray(len)
    for (i in 0 until len) {
        out[i] = str[i].code.toByte()
    }
    return out
}

private fun parsePackedStats(packed: String): KNodeFsStats {
    val c0 = packed.indexOf(',')
    val flags = packed.substring(0, c0).toInt()
    val c1 = packed.indexOf(',', c0 + 1)
    val dev = packed.substring(c0 + 1, c1).toDouble().toLong()
    val c2 = packed.indexOf(',', c1 + 1)
    val mode = packed.substring(c1 + 1, c2).toInt()
    val c3 = packed.indexOf(',', c2 + 1)
    val nlink = packed.substring(c2 + 1, c3).toDouble().toLong()
    val c4 = packed.indexOf(',', c3 + 1)
    val uid = packed.substring(c3 + 1, c4).toInt()
    val c5 = packed.indexOf(',', c4 + 1)
    val gid = packed.substring(c4 + 1, c5).toInt()
    val c6 = packed.indexOf(',', c5 + 1)
    val rdev = packed.substring(c5 + 1, c6).toDouble().toLong()
    val c7 = packed.indexOf(',', c6 + 1)
    val size = packed.substring(c6 + 1, c7).toDouble().toLong()
    val c8 = packed.indexOf(',', c7 + 1)
    val blksize = packed.substring(c7 + 1, c8).toDouble().toLong()
    val c9 = packed.indexOf(',', c8 + 1)
    val blocks = packed.substring(c8 + 1, c9).toDouble().toLong()
    val c10 = packed.indexOf(',', c9 + 1)
    val atimeMs = packed.substring(c9 + 1, c10).toDouble()
    val c11 = packed.indexOf(',', c10 + 1)
    val mtimeMs = packed.substring(c10 + 1, c11).toDouble()
    val c12 = packed.indexOf(',', c11 + 1)
    val ctimeMs = packed.substring(c11 + 1, c12).toDouble()
    val birthtimeMs = packed.substring(c12 + 1).toDouble()
    return KNodeFsStats(
        isFile = (flags and 1) != 0,
        isDirectory = (flags and 2) != 0,
        isSymbolicLink = (flags and 4) != 0,
        isBlockDevice = (flags and 8) != 0,
        isCharacterDevice = (flags and 16) != 0,
        isFifo = (flags and 32) != 0,
        isSocket = (flags and 64) != 0,
        dev = dev,
        mode = mode,
        nlink = nlink,
        uid = uid,
        gid = gid,
        rdev = rdev,
        size = size,
        blksize = blksize,
        blocks = blocks,
        atimeMs = atimeMs,
        mtimeMs = mtimeMs,
        ctimeMs = ctimeMs,
        birthtimeMs = birthtimeMs
    )
}
