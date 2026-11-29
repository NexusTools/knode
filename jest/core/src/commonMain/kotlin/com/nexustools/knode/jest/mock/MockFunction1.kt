package com.nexustools.knode.jest.mock

import com.nexustools.knode.promise.KNodePromise

/**
 * Single-argument Jest mock function implementing `(A) -> R`.
 */
class MockFunction1<A, R> internal constructor(
    defaultImpl: ((A) -> R)? = null
) : HasMockState {
    override val mock: MockFunctionState = MockFunctionState(
        defaultImpl = defaultImpl?.let { fn ->
            { args ->
                @Suppress("UNCHECKED_CAST")
                fn(args[0] as A)
            }
        }
    )

    operator fun invoke(p1: A): R {
        @Suppress("UNCHECKED_CAST")
        return mock.invokeWithArgs(listOf(p1), instance = this) as R
    }

    fun asFunction(): (A) -> R = { p1 -> invoke(p1) }

    fun mockReturnValue(value: R): MockFunction1<A, R> {
        mock.setImplementation { value }
        return this
    }

    fun mockReturnValueOnce(value: R): MockFunction1<A, R> {
        mock.addImplementationOnce { value }
        return this
    }

    fun mockResolvedValue(value: Any?): MockFunction1<A, R> {
        mock.setImplementation { KNodePromise.resolve(value) }
        return this
    }

    fun mockResolvedValueOnce(value: Any?): MockFunction1<A, R> {
        mock.addImplementationOnce { KNodePromise.resolve(value) }
        return this
    }

    fun mockRejectedValue(reason: Throwable): MockFunction1<A, R> {
        mock.setImplementation { KNodePromise.reject<Any?>(reason) }
        return this
    }

    fun mockRejectedValueOnce(reason: Throwable): MockFunction1<A, R> {
        mock.addImplementationOnce { KNodePromise.reject<Any?>(reason) }
        return this
    }

    fun mockImplementation(impl: (A) -> R): MockFunction1<A, R> {
        mock.setImplementation { args ->
            @Suppress("UNCHECKED_CAST")
            impl(args[0] as A)
        }
        return this
    }

    fun mockImplementationOnce(impl: (A) -> R): MockFunction1<A, R> {
        mock.addImplementationOnce { args ->
            @Suppress("UNCHECKED_CAST")
            impl(args[0] as A)
        }
        return this
    }

    fun mockClear(): MockFunction1<A, R> {
        mock.clear()
        return this
    }

    fun mockReset(): MockFunction1<A, R> {
        mock.reset()
        return this
    }

    fun mockRestore(): MockFunction1<A, R> {
        mock.restore()
        return this
    }

    fun mockName(name: String): MockFunction1<A, R> {
        mock.setMockName(name)
        return this
    }

    fun getMockName(): String = mock.getMockName()
}
