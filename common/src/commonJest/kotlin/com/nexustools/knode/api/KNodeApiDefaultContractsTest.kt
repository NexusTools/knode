package com.nexustools.knode.api

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.exception.KNodeAssertionError
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeImmediateHandle
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId

@JestSuite("KNodeApiDefaultContracts")
val knodeApiDefaultContractsSuite: JestSuiteNode = jestSuite("KNodeApiDefaultContracts") {
    describe("common API interface default properties and parameter bridges") {
        it("exercises assert, timers, stringDecoder, textEncoder/Decoder, searchParams, and tracingChannel defaults") {
            val assertMod = object : KNodeAssertModule {
                override fun ok(value: Any?, message: String?) {
                    if (value == null || value == false) throw KNodeAssertionError(message, "ok", value, true)
                }
                override fun equal(actual: Any?, expected: Any?, message: String?) {
                    if (actual != expected) throw KNodeAssertionError(message, "==", actual, expected)
                }
                override fun notEqual(actual: Any?, expected: Any?, message: String?) {
                    if (actual == expected) throw KNodeAssertionError(message, "!=", actual, expected)
                }
                override fun strictEqual(actual: Any?, expected: Any?, message: String?) {
                    if (actual != expected) throw KNodeAssertionError(message, "===", actual, expected)
                }
                override fun notStrictEqual(actual: Any?, expected: Any?, message: String?) {
                    if (actual == expected) throw KNodeAssertionError(message, "!==", actual, expected)
                }
                override fun deepStrictEqual(actual: Any?, expected: Any?, message: String?) {
                    if (actual != expected) throw KNodeAssertionError(message, "deepStrictEqual", actual, expected)
                }
                override fun notDeepStrictEqual(actual: Any?, expected: Any?, message: String?) {
                    if (actual == expected) throw KNodeAssertionError(message, "notDeepStrictEqual", actual, expected)
                }
                override fun throws(block: () -> Unit, message: String?): Throwable {
                    try {
                        block()
                    } catch (err: Throwable) {
                        return err
                    }
                    throw KNodeAssertionError(message, "throws", "<no throw>", "<Throwable>")
                }
                override fun doesNotThrow(block: () -> Unit, message: String?) {
                    block()
                }
                override fun rejects(promise: KNodePromise<*>, message: String?): KNodePromise<Throwable> =
                    promise.then<Throwable>(
                        onFulfilled = { throw KNodeAssertionError(message, "rejects", it, "<rejected>") },
                        onRejected = { it }
                    )
                override fun doesNotReject(promise: KNodePromise<*>, message: String?): KNodePromise<Unit> =
                    promise.then { }
                override fun match(value: String, regex: Regex, message: String?) {
                    if (!regex.containsMatchIn(value)) throw KNodeAssertionError(message, "match", value, regex)
                }
                override fun doesNotMatch(value: String, regex: Regex, message: String?) {
                    if (regex.containsMatchIn(value)) throw KNodeAssertionError(message, "doesNotMatch", value, regex)
                }
                override fun fail(message: String?): Nothing =
                    throw KNodeAssertionError(message ?: "Failed", "fail", null, null)
            }
            expect(assertMod.moduleId).toBe(KNodeModuleId.ASSERT)
            assertMod.ok(true)
            assertMod.equal(1, 1)
            assertMod.notEqual(1, 2)
            assertMod.strictEqual("a", "a")
            assertMod.notStrictEqual("a", "b")
            assertMod.deepStrictEqual(listOf(1), listOf(1))
            assertMod.notDeepStrictEqual(listOf(1), listOf(2))
            expect(assertMod.throws({ throw IllegalStateException("t") }).message).toBe("t")
            assertMod.doesNotThrow(block = {})
            assertMod.match("abc", Regex("b"))
            assertMod.doesNotMatch("abc", Regex("z"))
            val rejLoop = KNodeEventLoop()
            rejLoop.withCurrent {
                assertMod.rejects(KNodePromise.reject<Unit>(IllegalStateException("r"), rejLoop))
                assertMod.doesNotReject(KNodePromise.resolve("ok", rejLoop))
            }
            rejLoop.run()
            expect { assertMod.fail() }.toThrow(KNodeAssertionError::class)

            val timersLoop = KNodeEventLoop()
            val timersMod = object : KNodeTimersModule {
                override fun setTimeout(delayMs: Long, callback: () -> Unit): KNodeTimerHandle =
                    timersLoop.setTimeout(delayMs, callback)
                override fun clearTimeout(handle: KNodeTimerHandle) = handle.cancel()
                override fun setInterval(intervalMs: Long, callback: () -> Unit): KNodeTimerHandle =
                    timersLoop.setInterval(intervalMs, callback)
                override fun clearInterval(handle: KNodeTimerHandle) = handle.cancel()
                override fun setImmediate(callback: () -> Unit): KNodeImmediateHandle =
                    timersLoop.setImmediate(callback)
                override fun clearImmediate(handle: KNodeImmediateHandle) = handle.cancel()
                override fun setTimeoutPromise(delayMs: Long, signal: KNodeAbortSignal?): KNodePromise<Unit> {
                    val res = KNodePromise.withResolvers<Unit>(timersLoop)
                    timersLoop.setTimeout(delayMs) { res.resolve(Unit) }
                    return res.promise
                }
                override fun setImmediatePromise(signal: KNodeAbortSignal?): KNodePromise<Unit> {
                    val res = KNodePromise.withResolvers<Unit>(timersLoop)
                    timersLoop.setImmediate { res.resolve(Unit) }
                    return res.promise
                }
            }
            expect(timersMod.moduleId).toBe(KNodeModuleId.TIMERS)
            var tFired = false
            timersMod.setTimeout { tFired = true }
            timersMod.setTimeoutPromise()
            timersMod.setImmediatePromise()
            timersLoop.run()
            expect(tFired).toBe(true)

            val decMod = object : KNodeStringDecoderModule {
                override fun createDecoder(encoding: KNodeBufferEncoding): KNodeStringDecoder =
                    object : KNodeStringDecoder {
                        override val encoding: KNodeBufferEncoding = encoding
                        override fun write(buffer: KNodeBuffer): String = buffer.toString(encoding)
                        override fun end(buffer: KNodeBuffer?): String = buffer?.toString(encoding) ?: ""
                    }
            }
            expect(decMod.moduleId).toBe(KNodeModuleId.STRING_DECODER)
            val dec = decMod.createDecoder()
            expect(dec.end()).toBe("")

            val enc = object : KNodeTextEncoder {
                override val encoding: String = "utf-8"
                override fun encode(input: String): KNodeBuffer = KNodeBuffer.from(input)
                override fun encodeInto(source: String, destination: KNodeBuffer): Pair<Int, Int> = 0 to 0
            }
            expect(enc.encode().length).toBe(0)

            val tDec = object : KNodeTextDecoder {
                override val encoding: String = "utf-8"
                override val fatal: Boolean = false
                override val ignoreBOM: Boolean = false
                override fun decode(input: KNodeBuffer, stream: Boolean): String = input.toString()
            }
            expect(tDec.decode()).toBe("")

            val params = object : KNodeUrlSearchParams {
                private val items = mutableListOf<Pair<String, String>>()
                override val size: Int get() = items.size
                override fun append(name: String, value: String) { items.add(name to value) }
                override fun delete(name: String, value: String?) {
                    items.removeAll { it.first == name && (value == null || it.second == value) }
                }
                override fun get(name: String): String? = items.firstOrNull { it.first == name }?.second
                override fun getAll(name: String): List<String> = items.filter { it.first == name }.map { it.second }
                override fun has(name: String, value: String?): Boolean =
                    items.any { it.first == name && (value == null || it.second == value) }
                override fun set(name: String, value: String) {
                    delete(name)
                    append(name, value)
                }
                override fun sort() { items.sortBy { it.first } }
                override fun entries(): List<Pair<String, String>> = items.toList()
                override fun keys(): List<String> = items.map { it.first }
                override fun values(): List<String> = items.map { it.second }
            }
            params.append("k", "v")
            expect(params.has("k")).toBe(true)
            params.delete("k")
            expect(params.has("k")).toBe(false)

            val channel = object : KNodeTracingChannel {
                override val hasSubscribers: Boolean = false
                override fun <R> traceSync(fn: () -> R, context: MutableMap<String, Any?>): R = fn()
                override fun <R> tracePromise(fn: () -> KNodePromise<R>, context: MutableMap<String, Any?>): KNodePromise<R> = fn()
                override fun subscribe(
                    onStart: ((Map<String, Any?>) -> Unit)?,
                    onEnd: ((Map<String, Any?>) -> Unit)?,
                    onAsyncStart: ((Map<String, Any?>) -> Unit)?,
                    onAsyncEnd: ((Map<String, Any?>) -> Unit)?,
                    onError: ((Map<String, Any?>) -> Unit)?
                ): KNodeDisposable = object : KNodeDisposable {
                    override fun dispose() {}
                }
            }
            expect(channel.traceSync({ 42 })).toBe(42)
            expect(channel.tracePromise({ KNodePromise.resolve("ok") }).await()).toBe("ok")
            channel.subscribe().dispose()
        }
    }
}
