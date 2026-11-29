package com.nexustools.knode.jest.mock

import com.nexustools.knode.promise.KNodePromise

/**
 * Variadic Jest mock function accepting arbitrary argument counts.
 */
class MockFunctionN<R> internal constructor(
    defaultImpl: ((Array<out Any?>) -> R)? = null
) : HasMockState {
    override val mock: MockFunctionState = MockFunctionState(
        defaultImpl = defaultImpl?.let { fn ->
            { args -> fn(args.toTypedArray()) }
        }
    )

    operator fun invoke(vararg args: Any?): R {
        @Suppress("UNCHECKED_CAST")
        return mock.invokeWithArgs(args.toList(), instance = this) as R
    }

    fun mockReturnValue(value: R): MockFunctionN<R> {
        mock.setImplementation { value }
        return this
    }

    fun mockReturnValueOnce(value: R): MockFunctionN<R> {
        mock.addImplementationOnce { value }
        return this
    }

    fun mockResolvedValue(value: Any?): MockFunctionN<R> {
        mock.setImplementation { KNodePromise.resolve(value) }
        return this
    }

    fun mockResolvedValueOnce(value: Any?): MockFunctionN<R> {
        mock.addImplementationOnce { KNodePromise.resolve(value) }
        return this
    }

    fun mockRejectedValue(reason: Throwable): MockFunctionN<R> {
        mock.setImplementation { KNodePromise.reject<Any?>(reason) }
        return this
    }

    fun mockRejectedValueOnce(reason: Throwable): MockFunctionN<R> {
        mock.addImplementationOnce { KNodePromise.reject<Any?>(reason) }
        return this
    }

    fun mockImplementation(impl: (Array<out Any?>) -> R): MockFunctionN<R> {
        mock.setImplementation { args -> impl(args.toTypedArray()) }
        return this
    }

    fun mockImplementationOnce(impl: (Array<out Any?>) -> R): MockFunctionN<R> {
        mock.addImplementationOnce { args -> impl(args.toTypedArray()) }
        return this
    }

    fun mockClear(): MockFunctionN<R> {
        mock.clear()
        return this
    }

    fun mockReset(): MockFunctionN<R> {
        mock.reset()
        return this
    }

    fun mockRestore(): MockFunctionN<R> {
        mock.restore()
        return this
    }

    fun mockName(name: String): MockFunctionN<R> {
        mock.setMockName(name)
        return this
    }

    fun getMockName(): String = mock.getMockName()
}
