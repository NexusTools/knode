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
import org.khronos.webgl.ArrayBuffer
import org.khronos.webgl.Int8Array
import org.khronos.webgl.Uint8Array
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.Promise
import kotlin.js.unsafeCast

internal actual fun loadNodeBuiltinRaw(id: String): JsAny =
    loadNodeBuiltinOrNullRaw(id)
        ?: throw KNodeUnsupportedCapabilityException(
            capability = id,
            message = "Node.js built-in module '$id' is not available in this runtime"
        )

internal actual fun loadNodeBuiltinOrNullRaw(id: String): JsAny? {
    val raw = jsRequireBuiltinRaw(id)
    if (raw == null || raw === undefined) return null
    return (raw as Any).unsafeCast<JsAny>()
}

internal actual fun <T : JsAny> castJsAny(raw: JsAny): T = raw.unsafeCast<T>()

internal actual fun jsGlobalProcess(): NodeProcessExternal =
    js("globalThis.process").unsafeCast<NodeProcessExternal>()

internal actual fun jsGlobalConsole(): NodeConsoleExternal =
    js("globalThis.console").unsafeCast<NodeConsoleExternal>()

internal actual fun jsGlobalPerformance(): NodePerformanceExternal =
    js("globalThis.performance").unsafeCast<NodePerformanceExternal>()

internal actual fun jsGlobalFetchNamespace(): NodeFetchModuleExternal =
    js("({ fetch: globalThis.fetch, Headers: globalThis.Headers, Request: globalThis.Request, Response: globalThis.Response })")
        .unsafeCast<NodeFetchModuleExternal>()

internal actual fun jsDateNow(): Double = js("Date.now()") as Double

internal actual fun jsHrtimeNanos(): Double = js("Number(globalThis.process.hrtime.bigint())") as Double

internal actual fun jsCurrentPlatform(): String = js("globalThis.process.platform") as String

internal actual fun jsCurrentArch(): String = js("globalThis.process.arch") as String

internal actual fun normalizeNodeThrowable(t: Throwable): Throwable {
    if (t is KNodeException) return t
    val d: dynamic = t.asDynamic()
    if (d != null && d !== undefined &&
        ((d.code != null && d.code !== undefined) ||
            (d.status != null && d.status !== undefined) ||
            (d.signal != null && d.signal !== undefined) ||
            d.name == "AssertionError" ||
            d.name == "AbortError" ||
            d.name == "TypeError" ||
            d.name == "RangeError" ||
            d.name == "SyntaxError" ||
            d.name == "ReferenceError" ||
            d.name == "URIError")
    ) {
        return mapJsFailure((d as Any).unsafeCast<JsAny>(), t.message ?: t.toString())
    }
    return t
}

@Suppress("UNCHECKED_CAST")
internal actual fun <R> mapAnyNodeError(block: () -> R): R = jsTryInvokeRaw(
    block = { block() },
    onThrown = { raw ->
        if (raw is Throwable) {
            throw normalizeNodeThrowable(raw)
        } else {
            val mapped = mapJsFailure((raw as Any?).unsafeCast<JsAny?>())
            throw mapped
        }
    }
) as R

internal actual fun mapJsFailure(rawError: JsAny?, fallbackMessage: String): Throwable {
    if (jsIsNullOrUndefined(rawError)) return KNodeException(fallbackMessage)
    val e: dynamic = rawError
    val name = if (e.name != null && e.name !== undefined) e.name.toString() as String else ""
    val rawCodeVal: dynamic = e.code
    val isNumericCode = rawCodeVal is Number
    val rawCode = if (!isNumericCode && rawCodeVal != null && rawCodeVal !== undefined) rawCodeVal.toString() as String else null
    val hasSignal = e.signal != null && e.signal !== undefined
    val hasStatusOrSignal = (e.status != null && e.status !== undefined) || hasSignal || isNumericCode
    val code = when {
        rawCode == "ERR_CHILD_PROCESS_MAXBUFFER" -> "ERR_CHILD_PROCESS_STDIO_MAXBUFFER"
        rawCode != null -> rawCode
        hasSignal -> "ERR_CHILD_PROCESS_SIGNAL"
        hasStatusOrSignal -> "ERR_CHILD_PROCESS_EXIT"
        else -> null
    }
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
    val isZlibSysError = code != null && (
        code.startsWith("ZSTD_") || code.startsWith("Z_") || code.startsWith("ERR_ZLIB_")
    )
    if (code != null && !hasStatusOrSignal && e.errno is Number && (e.syscall is String || isZlibSysError)) {
        return KNodeSystemException(
            code = code,
            errno = (e.errno as Number).toInt(),
            syscall = (e.syscall as? String) ?: "zlib",
            path = e.path as? String,
            dest = e.dest as? String,
            message = message
        )
    }
    return KNodeException(message = message, code = code)
}

internal actual fun toJsError(throwable: Throwable): JsAny {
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

internal actual fun jsIsNullOrUndefined(value: JsAny?): Boolean {
    val d: dynamic = value
    return d == null || d === undefined
}

internal actual fun jsStrictEquals(a: JsAny, b: JsAny): Boolean = jsStrictEqualsRaw(a, b)

internal actual fun jsTypeOf(value: JsAny?): String {
    val d: dynamic = value
    return jsTypeOfRaw(d)
}

internal actual fun jsIsArray(value: JsAny?): Boolean {
    val d: dynamic = value
    return js("Array.isArray")(d) as Boolean
}

internal actual fun jsIsUint8Array(value: JsAny?): Boolean {
    val d: dynamic = value
    return d != null && d !== undefined && jsIsUint8Raw(d)
}

internal actual fun jsHasFunction(target: JsAny, name: String): Boolean {
    val d: dynamic = target
    return jsTypeOfRaw(d[name]) == "function"
}

internal actual fun newJsObject(): JsAny = js("({})").unsafeCast<JsAny>()

internal actual fun newJsArray(): JsAny = js("([])").unsafeCast<JsAny>()

internal actual fun jsArrayPush(array: JsAny, item: JsAny?) {
    array.asDynamic().push(item)
}

internal actual fun jsArrayLength(array: JsAny): Int =
    (array.asDynamic().length as Number).toInt()

internal actual fun jsArrayGet(array: JsAny, index: Int): JsAny? {
    val v: dynamic = array.asDynamic()[index]
    if (v == null || v === undefined) return null
    return (v as Any).unsafeCast<JsAny>()
}

internal actual fun jsArrayFromIterable(iterable: JsAny?): JsAny? {
    if (jsIsNullOrUndefined(iterable)) return null
    val arr: dynamic = jsArrayFrom(iterable)
    return (arr as Any).unsafeCast<JsAny>()
}

internal actual fun jsGetProp(target: JsAny, name: String): JsAny? {
    val v: dynamic = target.asDynamic()[name]
    if (v == null || v === undefined) return null
    return (v as Any).unsafeCast<JsAny>()
}

internal actual fun jsSetProp(target: JsAny, name: String, value: JsAny?) {
    target.asDynamic()[name] = value
}

internal actual fun jsDeleteProp(target: JsAny, name: String) {
    jsDeletePropRaw(target, name)
}

internal actual fun jsObjectKeys(target: JsAny): List<String> {
    val keys: dynamic = jsObjectKeysRaw(target)
    val len = (keys.length as Number).toInt()
    return List(len) { i -> keys[i] as String }
}

internal actual fun jsFromString(value: String): JsAny = (value as Any).unsafeCast<JsAny>()

internal actual fun jsFromInt(value: Int): JsAny = (value as Any).unsafeCast<JsAny>()

internal actual fun jsFromDouble(value: Double): JsAny = (value as Any).unsafeCast<JsAny>()

internal actual fun jsFromBoolean(value: Boolean): JsAny = (value as Any).unsafeCast<JsAny>()

internal actual fun jsBigInt(decimalString: String): JsAny =
    (jsBigIntRaw(decimalString) as Any).unsafeCast<JsAny>()

internal actual fun rawThrowableOrNull(raw: JsAny?): Throwable? =
    raw as? Throwable

internal actual fun jsAsString(value: JsAny?): String? = jsSafeAsStringRaw(value)

internal actual fun jsAsInt(value: JsAny?): Int? {
    if (jsIsNullOrUndefined(value)) return null
    val d: dynamic = value
    return when (d) {
        is Number -> d.toInt()
        is Boolean -> if (d) 1 else 0
        else -> d.toString().toIntOrNull()
    }
}

internal actual fun jsAsDouble(value: JsAny?): Double? {
    if (jsIsNullOrUndefined(value)) return null
    val d: dynamic = value
    return when (d) {
        is Number -> d.toDouble()
        else -> d.toString().toDoubleOrNull()
    }
}

internal actual fun jsAsBoolean(value: JsAny?): Boolean? {
    if (jsIsNullOrUndefined(value)) return null
    val d: dynamic = value
    return when (d) {
        is Boolean -> d
        else -> js("Boolean")(d) as Boolean
    }
}

internal actual fun jsJsonParse(text: String): JsAny? {
    val v: dynamic = jsJsonParseRaw(text)
    if (v == null || v === undefined) return null
    return (v as Any).unsafeCast<JsAny>()
}

internal actual fun jsJsonStringify(value: JsAny?): String? {
    val v: dynamic = jsJsonStringifyRaw(value)
    if (v == null || v === undefined) return null
    return v as String
}

internal actual fun jsConstruct0(ctor: JsAny): JsAny =
    (jsConstruct0Raw(ctor) as Any).unsafeCast<JsAny>()

internal actual fun jsConstruct1(ctor: JsAny, arg0: JsAny?): JsAny =
    (jsConstruct1Raw(ctor, arg0) as Any).unsafeCast<JsAny>()

internal actual fun jsConstruct2(ctor: JsAny, arg0: JsAny?, arg1: JsAny?): JsAny =
    (jsConstruct2Raw(ctor, arg0, arg1) as Any).unsafeCast<JsAny>()

internal actual fun jsNewRegExp(pattern: String): JsAny =
    (jsNewRegExpRaw(pattern) as Any).unsafeCast<JsAny>()

internal actual fun jsNewAbortController(): NodeAbortControllerExternal =
    js("new AbortController()").unsafeCast<NodeAbortControllerExternal>()

internal actual fun jsNewUint8ArrayView(arrayBuffer: JsAny): JsAny =
    jsWrapUint8Array(arrayBuffer).unsafeCast<JsAny>()

internal actual fun jsNewPromise(executor: JsAny): JsAny =
    (jsNewPromiseRaw(executor) as Any).unsafeCast<JsAny>()

internal actual fun jsCallFn0(fn: JsAny): JsAny? {
    val r: dynamic = fn.asDynamic()()
    return if (r == null || r === undefined) null else (r as Any).unsafeCast<JsAny>()
}

internal actual fun jsCallFn1(fn: JsAny, arg0: JsAny?): JsAny? {
    val r: dynamic = fn.asDynamic()(arg0)
    return if (r == null || r === undefined) null else (r as Any).unsafeCast<JsAny>()
}

internal actual fun jsCallFn2(fn: JsAny, arg0: JsAny?, arg1: JsAny?): JsAny? {
    val r: dynamic = fn.asDynamic()(arg0, arg1)
    return if (r == null || r === undefined) null else (r as Any).unsafeCast<JsAny>()
}

internal actual fun jsCallMethodApply(target: JsAny, method: String, argsArray: JsAny): JsAny? {
    val t: dynamic = target
    val r: dynamic = t[method].apply(t, argsArray)
    return if (r == null || r === undefined) null else (r as Any).unsafeCast<JsAny>()
}

internal actual fun jsFn0(block: () -> Unit): JsAny =
    (block as Any).unsafeCast<JsAny>()

internal actual fun jsFn0Ret(block: () -> JsAny?): JsAny =
    (block as Any).unsafeCast<JsAny>()

internal actual fun jsFn1(block: (JsAny?) -> Unit): JsAny {
    val f: (dynamic) -> Unit = { a ->
        block(if (a == null || a === undefined) null else (a as Any).unsafeCast<JsAny>())
    }
    return (f as Any).unsafeCast<JsAny>()
}

internal actual fun jsFn2(block: (JsAny?, JsAny?) -> Unit): JsAny {
    val f: (dynamic, dynamic) -> Unit = { a, b ->
        block(
            if (a == null || a === undefined) null else (a as Any).unsafeCast<JsAny>(),
            if (b == null || b === undefined) null else (b as Any).unsafeCast<JsAny>()
        )
    }
    return (f as Any).unsafeCast<JsAny>()
}

internal actual fun jsFn3(block: (JsAny?, JsAny?, JsAny?) -> Unit): JsAny {
    val f: (dynamic, dynamic, dynamic) -> Unit = { a, b, c ->
        block(
            if (a == null || a === undefined) null else (a as Any).unsafeCast<JsAny>(),
            if (b == null || b === undefined) null else (b as Any).unsafeCast<JsAny>(),
            if (c == null || c === undefined) null else (c as Any).unsafeCast<JsAny>()
        )
    }
    return (f as Any).unsafeCast<JsAny>()
}

internal actual fun jsFn4(block: (JsAny?, JsAny?, JsAny?, JsAny?) -> Unit): JsAny {
    val f: (dynamic, dynamic, dynamic, dynamic) -> Unit = { a, b, c, d ->
        block(
            if (a == null || a === undefined) null else (a as Any).unsafeCast<JsAny>(),
            if (b == null || b === undefined) null else (b as Any).unsafeCast<JsAny>(),
            if (c == null || c === undefined) null else (c as Any).unsafeCast<JsAny>(),
            if (d == null || d === undefined) null else (d as Any).unsafeCast<JsAny>()
        )
    }
    return (f as Any).unsafeCast<JsAny>()
}

internal actual fun jsFn1Ret(block: (JsAny?) -> JsAny?): JsAny {
    val f: (dynamic) -> dynamic = { a ->
        block(if (a == null || a === undefined) null else (a as Any).unsafeCast<JsAny>())
    }
    return (f as Any).unsafeCast<JsAny>()
}

internal actual fun jsFn2Ret(block: (JsAny?, JsAny?) -> JsAny?): JsAny {
    val f: (dynamic, dynamic) -> dynamic = { a, b ->
        block(
            if (a == null || a === undefined) null else (a as Any).unsafeCast<JsAny>(),
            if (b == null || b === undefined) null else (b as Any).unsafeCast<JsAny>()
        )
    }
    return (f as Any).unsafeCast<JsAny>()
}

internal actual fun jsFn3Ret(block: (JsAny?, JsAny?, JsAny?) -> JsAny?): JsAny {
    val f: (dynamic, dynamic, dynamic) -> dynamic = { a, b, c ->
        block(
            if (a == null || a === undefined) null else (a as Any).unsafeCast<JsAny>(),
            if (b == null || b === undefined) null else (b as Any).unsafeCast<JsAny>(),
            if (c == null || c === undefined) null else (c as Any).unsafeCast<JsAny>()
        )
    }
    return (f as Any).unsafeCast<JsAny>()
}

internal actual fun kBufferToJsView(buffer: KNodeBuffer): JsAny {
    val handle = buffer.rawJsHandleOrNull()
    if (handle != null) {
        return handle.unsafeCast<JsAny>()
    }
    return bytesToJsView(buffer.backing, buffer.byteOffset, buffer.length)
}

internal actual fun bytesToJsView(bytes: ByteArray, offset: Int, length: Int): JsAny {
    val i8 = bytes.unsafeCast<Int8Array>()
    return Uint8Array(i8.buffer, i8.byteOffset + offset, length).unsafeCast<JsAny>()
}

internal actual fun jsViewToKBuffer(raw: JsAny): KNodeBuffer {
    val d: dynamic = raw
    val u8: Uint8Array = if (d is Uint8Array) d else Uint8Array(d.unsafeCast<ArrayBuffer>())
    if (u8.byteLength == 0) return KNodeBuffer.EMPTY
    return KNodeBuffer.wrapJsHandle(u8, u8.byteLength) { handle ->
        val view = handle.unsafeCast<Uint8Array>()
        Int8Array(view.buffer, view.byteOffset, view.byteLength).unsafeCast<ByteArray>().copyOf()
    }
}

internal actual fun copyJsViewInto(
    raw: JsAny,
    target: KNodeBuffer,
    targetOffset: Int,
    maxCount: Int
): Int {
    val d: dynamic = raw
    val u8: Uint8Array = if (d is Uint8Array) d else Uint8Array(d.unsafeCast<ArrayBuffer>())
    val src = Int8Array(u8.buffer, u8.byteOffset, u8.byteLength).unsafeCast<ByteArray>()
    val count = minOf(src.size, target.length - targetOffset, maxCount)
    if (count > 0) {
        src.copyInto(
            destination = target.backing,
            destinationOffset = target.byteOffset + targetOffset,
            startIndex = 0,
            endIndex = count
        )
    }
    return count
}

internal actual fun allocReadTargetView(buffer: KNodeBuffer, offset: Int, length: Int): JsAny {
    val i8 = buffer.backing.unsafeCast<Int8Array>()
    return Uint8Array(i8.buffer, i8.byteOffset + buffer.byteOffset + offset, length).unsafeCast<JsAny>()
}

internal actual fun commitReadTargetView(view: JsAny, bytesRead: Int, buffer: KNodeBuffer, offset: Int) {
    // jsMain reads directly into buffer.backing via zero-copy Uint8Array view.
}

internal actual fun <T> jsPromiseToKNode(rawPromise: JsAny, mapper: (JsAny?) -> T): KNodePromise<T> =
    jsPromiseToKNodeFinally(rawPromise, {}, mapper)

internal actual fun <T> jsPromiseToKNodeFinally(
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
                resolvers.reject(normalizeNodeThrowable(t))
            }
        },
        onRejected = { err ->
            val raw: dynamic = err
            val mapped = if (raw is Throwable) {
                normalizeNodeThrowable(raw)
            } else {
                mapJsFailure((raw as Any?).unsafeCast<JsAny?>())
            }
            try {
                onFinally()
            } finally {
                resolvers.reject(mapped)
            }
        }
    )
    return resolvers.promise
}

internal actual fun <T> jsCallbackPromise(invoke: (cb: JsAny) -> Unit, mapper: (JsAny?) -> T): KNodePromise<T> {
    val resolvers = KNodePromise.withResolvers<T>(NodeJsHelpers.activeEventLoop())
    val cb = jsFn2 { err, result ->
        if (!jsIsNullOrUndefined(err)) {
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

internal actual fun toOpaqueKotlinRef(value: Any): JsAny = value.unsafeCast<JsAny>()

internal actual fun fromOpaqueKotlinRef(ref: JsAny?): Any? =
    if (jsIsNullOrUndefined(ref)) null else ref as Any

internal actual fun pathJoinVararg(pathMod: NodePathExternal, paths: Array<out String>): String {
    val d: dynamic = pathMod
    return d.join.apply(d, paths) as String
}

internal actual fun pathResolveVararg(pathMod: NodePathExternal, paths: Array<out String>): String {
    val d: dynamic = pathMod
    return d.resolve.apply(d, paths) as String
}

internal actual fun osCpusFast(osMod: NodeOsExternal): List<KNodeCpuInfo> {
    val arr: dynamic = osMod.cpus()
    if (arr == null || arr === undefined) return emptyList()
    val len = (arr.length as Number).toInt()
    return List(len) { i ->
        val entry = arr[i]
        val t = entry.times
        KNodeCpuInfo(
            model = (entry.model as? String) ?: "",
            speed = (entry.speed as? Number)?.toInt() ?: 0,
            times = KNodeCpuTimes(
                user = (t?.user as? Number)?.toLong() ?: 0L,
                nice = (t?.nice as? Number)?.toLong() ?: 0L,
                sys = (t?.sys as? Number)?.toLong() ?: 0L,
                idle = (t?.idle as? Number)?.toLong() ?: 0L,
                irq = (t?.irq as? Number)?.toLong() ?: 0L
            )
        )
    }
}

internal actual fun fsStatSyncFast(fsMod: NodeFsExternal, path: String): KNodeFsStats =
    mapNodeError { mapStatsFast(fsMod.statSync(path)) }

internal actual fun fsLstatSyncFast(fsMod: NodeFsExternal, path: String): KNodeFsStats =
    mapNodeError { mapStatsFast(fsMod.lstatSync(path)) }

internal actual fun mapStatsFast(raw: JsAny): KNodeFsStats {
    val s = raw.unsafeCast<NodeFsStatsExternal>()
    return KNodeFsStats(
        isFile = s.isFile(),
        isDirectory = s.isDirectory(),
        isSymbolicLink = s.isSymbolicLink(),
        isBlockDevice = s.isBlockDevice(),
        isCharacterDevice = s.isCharacterDevice(),
        isFifo = s.isFIFO(),
        isSocket = s.isSocket(),
        dev = jsAsDouble(s.dev)?.toLong() ?: 0L,
        mode = jsAsInt(s.mode) ?: 0,
        nlink = jsAsDouble(s.nlink)?.toLong() ?: 1L,
        uid = jsAsInt(s.uid) ?: 0,
        gid = jsAsInt(s.gid) ?: 0,
        rdev = jsAsDouble(s.rdev)?.toLong() ?: 0L,
        size = jsAsDouble(s.size)?.toLong() ?: 0L,
        blksize = jsAsDouble(s.blksize)?.toLong() ?: 4096L,
        blocks = jsAsDouble(s.blocks)?.toLong() ?: 0L,
        atimeMs = jsAsDouble(s.atimeMs) ?: 0.0,
        mtimeMs = jsAsDouble(s.mtimeMs) ?: 0.0,
        ctimeMs = jsAsDouble(s.ctimeMs) ?: 0.0,
        birthtimeMs = jsAsDouble(s.birthtimeMs) ?: 0.0
    )
}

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
    val opts = NodeJsNetSocketAdapter.buildConnectOptions(options)
    if (callback != null) {
        netMod.connect(opts, jsFn0(callback))
    } else {
        netMod.connect(opts)
    }
}

internal actual fun httpRequestFast(
    httpMod: NodeHttpExternal,
    isGet: Boolean,
    url: String,
    options: KNodeHttpRequestOptions,
    callback: JsAny?
): NodeHttpClientRequestExternal = mapNodeError {
    val opts = NodeJsHttpServerAdapter.buildHttpRequestOptions(options)
    if (isGet) {
        if (callback != null) httpMod.get(url, opts, callback) else httpMod.get(url, opts)
    } else {
        if (callback != null) httpMod.request(url, opts, callback) else httpMod.request(url, opts)
    }
}

internal actual fun consoleCallVariadic(target: NodeConsoleExternal, method: String, args: Array<out Any?>) {
    val arr = newJsArray()
    for (a in args) {
        jsArrayPush(arr, NodeJsHelpers.toJsValue(a))
    }
    jsCallMethodApply(target, method, arr)
}

internal actual fun utilFormatVariadic(utilMod: NodeUtilExternal, format: String, args: Array<out Any?>): String {
    val arr = newJsArray()
    jsArrayPush(arr, jsFromString(format))
    for (a in args) {
        jsArrayPush(arr, NodeJsHelpers.toJsValue(a))
    }
    return jsAsString(jsCallMethodApply(utilMod, "format", arr)) ?: ""
}

private fun jsRequireBuiltinRaw(id: String): dynamic =
    js("(globalThis.process && typeof globalThis.process.getBuiltinModule === 'function') ? globalThis.process.getBuiltinModule(id) : (typeof require === 'function' ? (() => { try { return require(id); } catch (e) { if (e && e.code === 'ERR_UNKNOWN_BUILTIN_MODULE') return null; throw e; } })() : null)")

private fun jsTypeOfRaw(v: dynamic): String = js("typeof v") as String
private fun jsIsUint8Raw(v: dynamic): Boolean = js("v instanceof Uint8Array") as Boolean
private fun jsDeletePropRaw(o: dynamic, k: String) { js("delete o[k]") }
private fun jsObjectKeysRaw(o: dynamic): dynamic = js("Object.keys(o)")
private fun jsArrayFrom(it: dynamic): dynamic = js("Array.from(it)")
private fun jsJsonParseRaw(s: String): dynamic = js("JSON.parse(s)")
private fun jsJsonStringifyRaw(v: dynamic): dynamic = js("JSON.stringify(v)")
private fun jsConstruct0Raw(ctor: dynamic): dynamic = js("new ctor()")
private fun jsConstruct1Raw(ctor: dynamic, a0: dynamic): dynamic = js("new ctor(a0)")
private fun jsConstruct2Raw(ctor: dynamic, a0: dynamic, a1: dynamic): dynamic = js("new ctor(a0, a1)")
private fun jsNewRegExpRaw(pattern: String): dynamic = js("new RegExp(pattern)")
private fun jsNewPromiseRaw(executor: dynamic): dynamic = js("new Promise(executor)")
private fun jsNewError(msg: String): dynamic = js("new Error(msg)")
private fun jsWrapUint8Array(buf: dynamic): dynamic = js("new Uint8Array(buf)")
private fun jsBigIntRaw(s: String): dynamic = js("BigInt(s)")
private fun jsSafeAsStringRaw(v: dynamic): String? =
    js("(v === null || v === undefined) ? null : (typeof v === 'string' ? v : (Array.isArray(v) ? v.join(', ') : (typeof v === 'symbol' ? v.toString() : ((typeof v === 'object' && typeof v.toString !== 'function') ? Object.prototype.toString.call(v) : String(v)))))")
        as String?
private val jsTryInvokeHelper: dynamic =
    js("((block, onThrown) => { try { return block(); } catch (e) { return onThrown(e); } })")

private fun jsTryInvokeRaw(block: () -> dynamic, onThrown: (dynamic) -> dynamic): dynamic =
    jsTryInvokeHelper(block, onThrown)
private fun jsStrictEqualsRaw(a: dynamic, b: dynamic): Boolean = js("a === b") as Boolean
