package com.nexustools.knode.jest.mock

import com.nexustools.knode.promise.KNodePromise

/**
 * Zero-argument Jest mock function implementing `() -> R`.
 */
class MockFunction0<R> internal constructor(
    defaultImpl: (() -> R)? = null,
    private val onClear: ((MockFunction0<R>) -> Unit)? = null
) : HasMockState {
    override val mock: MockFunctionState = MockFunctionState(
        defaultImpl = defaultImpl?.let { fn -> { _ -> fn() } }
    )

    operator fun invoke(): R {
        @Suppress("UNCHECKED_CAST")
        return mock.invokeWithArgs(emptyList(), instance = this) as R
    }

    fun asFunction(): () -> R = { invoke() }

    fun mockReturnValue(value: R): MockFunction0<R> {
        mock.setImplementation { value }
        return this
    }

    fun mockReturnValueOnce(value: R): MockFunction0<R> {
        mock.addImplementationOnce { value }
        return this
    }

    fun mockResolvedValue(value: Any?): MockFunction0<R> {
        mock.setImplementation { KNodePromise.resolve(value) }
        return this
    }

    fun mockResolvedValueOnce(value: Any?): MockFunction0<R> {
        mock.addImplementationOnce { KNodePromise.resolve(value) }
        return this
    }

    fun mockRejectedValue(reason: Throwable): MockFunction0<R> {
        mock.setImplementation { KNodePromise.reject<Any?>(reason) }
        return this
    }

    fun mockRejectedValueOnce(reason: Throwable): MockFunction0<R> {
        mock.addImplementationOnce { KNodePromise.reject<Any?>(reason) }
        return this
    }

    fun mockImplementation(impl: () -> R): MockFunction0<R> {
        mock.setImplementation { impl() }
        return this
    }

    fun mockImplementationOnce(impl: () -> R): MockFunction0<R> {
        mock.addImplementationOnce { impl() }
        return this
    }

    fun mockClear(): MockFunction0<R> {
        mock.clear()
        return this
    }

    fun mockReset(): MockFunction0<R> {
        mock.reset()
        return this
    }

    fun mockRestore(): MockFunction0<R> {
        mock.restore()
        return this
    }

    fun mockName(name: String): MockFunction0<R> {
        mock.setMockName(name)
        return this
    }

    fun getMockName(): String = mock.getMockName()
}
