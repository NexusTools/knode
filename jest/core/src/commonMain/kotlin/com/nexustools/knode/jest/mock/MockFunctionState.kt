package com.nexustools.knode.jest.mock

import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Shared invocation state and implementation queue backing all Jest mock functions and spies.
 */
class MockFunctionState(
    initialName: String = "jest.fn()",
    private val defaultImpl: ((List<Any?>) -> Any?)? = null,
    private val restoreCallback: (() -> Unit)? = null
) {
    private val lock = KNodePlatformLock()
    private val recordedCalls = mutableListOf<List<Any?>>()
    private val recordedResults = mutableListOf<MockCallResult>()
    private val recordedInstances = mutableListOf<Any?>()
    private val recordedContexts = mutableListOf<Any?>()
    private val callOrders = mutableListOf<Int>()

    private var customName: String = initialName
    private var persistentImpl: ((List<Any?>) -> Any?)? = defaultImpl
    private val onceImplQueue = ArrayDeque<(List<Any?>) -> Any?>()

    val calls: List<List<Any?>>
        get() = lock.withLock { recordedCalls.toList() }

    val results: List<MockCallResult>
        get() = lock.withLock { recordedResults.toList() }

    val instances: List<Any?>
        get() = lock.withLock { recordedInstances.toList() }

    val contexts: List<Any?>
        get() = lock.withLock { recordedContexts.toList() }

    val lastCall: List<Any?>?
        get() = lock.withLock { recordedCalls.lastOrNull() }

    val invocationCallOrder: List<Int>
        get() = lock.withLock { callOrders.toList() }

    fun getMockName(): String = lock.withLock { customName }

    fun setMockName(name: String) {
        lock.withLock {
            customName = name
        }
    }

    fun setImplementation(impl: (List<Any?>) -> Any?) {
        lock.withLock {
            persistentImpl = impl
        }
    }

    fun addImplementationOnce(impl: (List<Any?>) -> Any?) {
        lock.withLock {
            onceImplQueue.addLast(impl)
        }
    }

    fun clear() {
        lock.withLock {
            recordedCalls.clear()
            recordedResults.clear()
            recordedInstances.clear()
            recordedContexts.clear()
            callOrders.clear()
        }
    }

    fun reset() {
        lock.withLock {
            recordedCalls.clear()
            recordedResults.clear()
            recordedInstances.clear()
            recordedContexts.clear()
            callOrders.clear()
            onceImplQueue.clear()
            persistentImpl = null
        }
    }

    fun restore() {
        reset()
        lock.withLock {
            persistentImpl = defaultImpl
        }
        restoreCallback?.invoke()
    }

    internal fun invokeWithArgs(
        args: List<Any?>,
        instance: Any? = null,
        context: Any? = null
    ): Any? {
        val (resultIndex, implToRun) = lock.withLock {
            val idx = recordedResults.size
            recordedCalls.add(args.toList())
            recordedInstances.add(instance)
            recordedContexts.add(context)
            callOrders.add(nextGlobalCallOrder())
            recordedResults.add(MockCallResult.incomplete())
            val nextImpl = if (onceImplQueue.isNotEmpty()) {
                onceImplQueue.removeFirst()
            } else {
                persistentImpl
            }
            idx to nextImpl
        }
        return try {
            val output = implToRun?.invoke(args)
            lock.withLock {
                if (resultIndex < recordedResults.size) {
                    recordedResults[resultIndex] = MockCallResult.returned(output)
                }
            }
            output
        } catch (t: Throwable) {
            lock.withLock {
                if (resultIndex < recordedResults.size) {
                    recordedResults[resultIndex] = MockCallResult.thrown(t)
                }
            }
            throw t
        }
    }

    companion object {
        private val orderLock = KNodePlatformLock()
        private var globalOrderCounter: Int = 1

        private fun nextGlobalCallOrder(): Int = orderLock.withLock {
            globalOrderCounter++
        }
    }
}
