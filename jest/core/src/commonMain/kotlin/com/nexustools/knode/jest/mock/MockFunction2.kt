package com.nexustools.knode.jest.mock

import com.nexustools.knode.promise.KNodePromise

/**
 * Two-argument Jest mock function implementing `(A, B) -> R`.
 */
class MockFunction2<A, B, R> internal constructor(
    defaultImpl: ((A, B) -> R)? = null
) : HasMockState {
    override val mock: MockFunctionState = MockFunctionState(
        defaultImpl = defaultImpl?.let { fn ->
            { args ->
                @Suppress("UNCHECKED_CAST")
                fn(args[0] as A, args[1] as B)
            }
        }
    )

    operator fun invoke(p1: A, p2: B): R {
        @Suppress("UNCHECKED_CAST")
        return mock.invokeWithArgs(listOf(p1, p2), instance = this) as R
    }

    fun asFunction(): (A, B) -> R = { p1, p2 -> invoke(p1, p2) }

    fun mockReturnValue(value: R): MockFunction2<A, B, R> {
        mock.setImplementation { value }
        return this
    }

    fun mockReturnValueOnce(value: R): MockFunction2<A, B, R> {
        mock.addImplementationOnce { value }
        return this
    }

    fun mockResolvedValue(value: Any?): MockFunction2<A, B, R> {
        mock.setImplementation { KNodePromise.resolve(value) }
        return this
    }

    fun mockResolvedValueOnce(value: Any?): MockFunction2<A, B, R> {
        mock.addImplementationOnce { KNodePromise.resolve(value) }
        return this
    }

    fun mockRejectedValue(reason: Throwable): MockFunction2<A, B, R> {
        mock.setImplementation { KNodePromise.reject<Any?>(reason) }
        return this
    }

    fun mockRejectedValueOnce(reason: Throwable): MockFunction2<A, B, R> {
        mock.addImplementationOnce { KNodePromise.reject<Any?>(reason) }
        return this
    }

    fun mockImplementation(impl: (A, B) -> R): MockFunction2<A, B, R> {
        mock.setImplementation { args ->
            @Suppress("UNCHECKED_CAST")
            impl(args[0] as A, args[1] as B)
        }
        return this
    }

    fun mockImplementationOnce(impl: (A, B) -> R): MockFunction2<A, B, R> {
        mock.addImplementationOnce { args ->
            @Suppress("UNCHECKED_CAST")
            impl(args[0] as A, args[1] as B)
        }
        return this
    }

    fun mockClear(): MockFunction2<A, B, R> {
        mock.clear()
        return this
    }

    fun mockReset(): MockFunction2<A, B, R> {
        mock.reset()
        return this
    }

    fun mockRestore(): MockFunction2<A, B, R> {
        mock.restore()
        return this
    }

    fun mockName(name: String): MockFunction2<A, B, R> {
        mock.setMockName(name)
        return this
    }

    fun getMockName(): String = mock.getMockName()
}
