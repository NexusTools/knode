package com.nexustools.knode.jest.mock

import com.nexustools.knode.jest.dsl.JestSuiteRegistry
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlin.reflect.KMutableProperty0

/**
 * Primary `jest` controller exposing mock factories (`fn`, `spyOn`), module mocking,
 * global mock lifecycle management, virtual fake timers, timeout, and retry settings.
 */
class JestController(
    val fakeTimers: FakeTimersController = FakeTimersController(),
    val modules: ModuleMockRegistry = ModuleMockRegistry()
) {
    private val lock = KNodePlatformLock()
    private val trackedMocks = mutableListOf<MockFunctionState>()
    private val trackedSpies = mutableListOf<SpyHandle<*>>()

    internal var configuredTimeoutMs: Long? = null
        private set
    internal var configuredRetryCount: Int = 0
        private set
    internal var logErrorsBeforeRetry: Boolean = false
        private set

    fun <R> fn(): MockFunction0<R> = registerMock(MockFunction0())

    fun <R> fn(impl: () -> R): MockFunction0<R> = registerMock(MockFunction0(defaultImpl = impl))

    fun <A, R> fn1(): MockFunction1<A, R> = registerMock(MockFunction1())

    fun <A, R> fn1(impl: (A) -> R): MockFunction1<A, R> = registerMock(MockFunction1(defaultImpl = impl))

    fun <A, B, R> fn2(): MockFunction2<A, B, R> = registerMock(MockFunction2())

    fun <A, B, R> fn2(impl: (A, B) -> R): MockFunction2<A, B, R> = registerMock(MockFunction2(defaultImpl = impl))

    fun <R> fnN(): MockFunctionN<R> = registerMock(MockFunctionN())

    fun <R> fnN(impl: (Array<out Any?>) -> R): MockFunctionN<R> =
        registerMock(MockFunctionN(defaultImpl = impl))

    fun spyOn(target: MutableMap<String, Any?>, propertyName: String): SpyHandle<MutableMap<String, Any?>> {
        val hadKey = target.containsKey(propertyName)
        val original = target[propertyName]
        val defaultImpl: (List<Any?>) -> Any? = { args ->
            when (original) {
                is MockFunction0<*> -> original.invoke()
                is MockFunction1<*, *> -> {
                    @Suppress("UNCHECKED_CAST")
                    (original as MockFunction1<Any?, Any?>).invoke(args.getOrNull(0))
                }
                is MockFunction2<*, *, *> -> {
                    @Suppress("UNCHECKED_CAST")
                    (original as MockFunction2<Any?, Any?, Any?>).invoke(args.getOrNull(0), args.getOrNull(1))
                }
                is MockFunctionN<*> -> original.invoke(*args.toTypedArray())
                is Function<*> -> invokeKotlinFunction(original, args)
                else -> original
            }
        }
        val spy = SpyHandle(
            target = target,
            propertyName = propertyName,
            defaultImpl = defaultImpl,
            onRestore = {
                if (hadKey) {
                    target[propertyName] = original
                } else {
                    target.remove(propertyName)
                }
            }
        )
        target[propertyName] = spy
        return registerSpy(spy)
    }

    fun <T : Any, R> spyOn(
        target: T,
        methodName: String,
        original: () -> R
    ): SpyHandle<T> = registerSpy(
        SpyHandle(
            target = target,
            propertyName = methodName,
            defaultImpl = { original() }
        )
    )

    fun <T : Any, R> spyOn(
        target: T,
        methodName: String,
        original: (Array<out Any?>) -> R
    ): SpyHandle<T> = registerSpy(
        SpyHandle(
            target = target,
            propertyName = methodName,
            defaultImpl = { args -> original(args.toTypedArray()) }
        )
    )

    fun <R> spyOn(
        property: KMutableProperty0<() -> R>
    ): SpyHandle<KMutableProperty0<() -> R>> {
        val original = property.get()
        lateinit var spy: SpyHandle<KMutableProperty0<() -> R>>
        spy = SpyHandle(
            target = property,
            propertyName = property.name,
            defaultImpl = { original() },
            onRestore = { property.set(original) }
        )
        property.set {
            @Suppress("UNCHECKED_CAST")
            spy.invoke() as R
        }
        return registerSpy(spy)
    }

    fun <A, R> spyOn1(
        property: KMutableProperty0<(A) -> R>
    ): SpyHandle<KMutableProperty0<(A) -> R>> {
        val original = property.get()
        lateinit var spy: SpyHandle<KMutableProperty0<(A) -> R>>
        spy = SpyHandle(
            target = property,
            propertyName = property.name,
            defaultImpl = { args ->
                @Suppress("UNCHECKED_CAST")
                original(args[0] as A)
            },
            onRestore = { property.set(original) }
        )
        property.set { arg ->
            @Suppress("UNCHECKED_CAST")
            spy.invoke(arg) as R
        }
        return registerSpy(spy)
    }

    fun mock(moduleId: String, factory: (() -> Any?)? = null): JestController {
        modules.mock(moduleId, factory)
        return this
    }

    fun doMock(moduleId: String, factory: (() -> Any?)? = null): JestController {
        modules.mock(moduleId, factory)
        return this
    }

    fun unmock(moduleId: String): JestController {
        modules.unmock(moduleId)
        return this
    }

    fun dontMock(moduleId: String): JestController {
        modules.unmock(moduleId)
        return this
    }

    fun resetModules(): JestController {
        modules.resetModules()
        return this
    }

    fun isolateModules(block: () -> Unit): JestController {
        modules.isolateModules(block)
        return this
    }

    fun requireActual(moduleId: String): Any? = modules.requireActual(moduleId)

    fun requireMock(moduleId: String): Any? = modules.requireMock(moduleId)

    fun clearAllMocks(): JestController {
        val (mocks, spies) = lock.withLock {
            trackedMocks.toList() to trackedSpies.toList()
        }
        for (m in mocks) m.clear()
        for (s in spies) s.mockClear()
        return this
    }

    fun resetAllMocks(): JestController {
        val (mocks, spies) = lock.withLock {
            trackedMocks.toList() to trackedSpies.toList()
        }
        for (m in mocks) m.reset()
        for (s in spies) s.mockReset()
        return this
    }

    fun restoreAllMocks(): JestController {
        val (mocks, spies) = lock.withLock {
            trackedMocks.toList() to trackedSpies.toList()
        }
        for (m in mocks) m.restore()
        for (s in spies) s.mockRestore()
        return this
    }

    fun useFakeTimers(nowMs: Long? = null): JestController {
        fakeTimers.useFakeTimers(nowMs)
        return this
    }

    fun useRealTimers(): JestController {
        fakeTimers.useRealTimers()
        return this
    }

    fun advanceTimersByTime(msToRun: Long): JestController {
        fakeTimers.advanceTimersByTime(msToRun)
        return this
    }

    suspend fun advanceTimersByTimeAsync(msToRun: Long): JestController {
        fakeTimers.advanceTimersByTimeAsync(msToRun)
        return this
    }

    fun runAllTimers(): JestController {
        fakeTimers.runAllTimers()
        return this
    }

    suspend fun runAllTimersAsync(): JestController {
        fakeTimers.runAllTimersAsync()
        return this
    }

    fun runOnlyPendingTimers(): JestController {
        fakeTimers.runOnlyPendingTimers()
        return this
    }

    suspend fun runOnlyPendingTimersAsync(): JestController {
        fakeTimers.runOnlyPendingTimersAsync()
        return this
    }

    fun advanceTimersToNextTimer(steps: Int = 1): JestController {
        fakeTimers.advanceTimersToNextTimer(steps)
        return this
    }

    suspend fun advanceTimersToNextTimerAsync(steps: Int = 1): JestController {
        fakeTimers.advanceTimersToNextTimerAsync(steps)
        return this
    }

    fun clearAllTimers(): JestController {
        fakeTimers.clearAllTimers()
        return this
    }

    fun setSystemTime(nowMs: Long): JestController {
        fakeTimers.setSystemTime(nowMs)
        return this
    }

    fun getRealSystemTime(): Long = fakeTimers.getRealSystemTime()

    fun getTimerCount(): Int = fakeTimers.getTimerCount()

    fun now(): Long = fakeTimers.now()

    fun setTimeout(timeoutMs: Long): JestController {
        require(timeoutMs > 0L) { "jest.setTimeout requires a positive duration, got $timeoutMs" }
        val activeScope = JestSuiteRegistry.currentNodeOrNull()
        if (activeScope != null) {
            activeScope.defaultTimeoutMs = timeoutMs
        } else {
            lock.withLock {
                configuredTimeoutMs = timeoutMs
            }
        }
        return this
    }

    fun retryTimes(numRetries: Int, logErrorsBeforeRetry: Boolean = false): JestController {
        require(numRetries >= 0) { "jest.retryTimes requires non-negative retries, got $numRetries" }
        val activeScope = JestSuiteRegistry.currentNodeOrNull()
        if (activeScope != null) {
            activeScope.retryTimes = numRetries
        } else {
            lock.withLock {
                configuredRetryCount = numRetries
                this.logErrorsBeforeRetry = logErrorsBeforeRetry
            }
        }
        return this
    }

    internal fun resetRunnerOverrides() {
        lock.withLock {
            configuredTimeoutMs = null
            configuredRetryCount = 0
            logErrorsBeforeRetry = false
        }
        fakeTimers.useRealTimers()
    }

    private fun <M : HasMockState> registerMock(mock: M): M {
        lock.withLock {
            trackedMocks.add(mock.mock)
        }
        return mock
    }

    private fun <T : Any> registerSpy(spy: SpyHandle<T>): SpyHandle<T> {
        lock.withLock {
            trackedSpies.add(spy)
        }
        return spy
    }

    @Suppress("UNCHECKED_CAST")
    private fun invokeKotlinFunction(fn: Function<*>, args: List<Any?>): Any? = when (args.size) {
        0 -> (fn as? Function0<Any?>)?.invoke()
        1 -> (fn as? Function1<Any?, Any?>)?.invoke(args[0])
            ?: (fn as? Function0<Any?>)?.invoke()
        2 -> (fn as? Function2<Any?, Any?, Any?>)?.invoke(args[0], args[1])
            ?: (fn as? Function1<Any?, Any?>)?.invoke(args[0])
            ?: (fn as? Function0<Any?>)?.invoke()
        3 -> (fn as? Function3<Any?, Any?, Any?, Any?>)?.invoke(args[0], args[1], args[2])
            ?: (fn as? Function2<Any?, Any?, Any?>)?.invoke(args[0], args[1])
            ?: (fn as? Function1<Any?, Any?>)?.invoke(args[0])
        4 -> (fn as? Function4<Any?, Any?, Any?, Any?, Any?>)?.invoke(args[0], args[1], args[2], args[3])
            ?: (fn as? Function3<Any?, Any?, Any?, Any?>)?.invoke(args[0], args[1], args[2])
        else -> (fn as? Function4<Any?, Any?, Any?, Any?, Any?>)?.invoke(args[0], args[1], args[2], args[3])
    }
}
