package com.nexustools.knode.jest.mock

import com.nexustools.knode.promise.KNodePromise

/**
 * Spy handle created by `jest.spyOn(...)`, recording calls while delegating to the original
 * implementation until overridden and restoring the target cleanly on `mockRestore()`.
 */
class SpyHandle<T : Any> internal constructor(
    val target: T,
    val propertyName: String,
    defaultImpl: ((List<Any?>) -> Any?)? = null,
    onRestore: (() -> Unit)? = null
) : HasMockState {
    override val mock: MockFunctionState = MockFunctionState(
        initialName = "spyOn($propertyName)",
        defaultImpl = defaultImpl,
        restoreCallback = onRestore
    )

    var isRestored: Boolean = false
        private set

    operator fun invoke(vararg args: Any?): Any? =
        mock.invokeWithArgs(args.toList(), instance = target, context = target)

    fun mockReturnValue(value: Any?): SpyHandle<T> {
        mock.setImplementation { value }
        return this
    }

    fun mockReturnValueOnce(value: Any?): SpyHandle<T> {
        mock.addImplementationOnce { value }
        return this
    }

    fun mockResolvedValue(value: Any?): SpyHandle<T> {
        mock.setImplementation { KNodePromise.resolve(value) }
        return this
    }

    fun mockResolvedValueOnce(value: Any?): SpyHandle<T> {
        mock.addImplementationOnce { KNodePromise.resolve(value) }
        return this
    }

    fun mockRejectedValue(reason: Throwable): SpyHandle<T> {
        mock.setImplementation { KNodePromise.reject<Any?>(reason) }
        return this
    }

    fun mockRejectedValueOnce(reason: Throwable): SpyHandle<T> {
        mock.addImplementationOnce { KNodePromise.reject<Any?>(reason) }
        return this
    }

    fun mockImplementation(impl: (Array<out Any?>) -> Any?): SpyHandle<T> {
        mock.setImplementation { args -> impl(args.toTypedArray()) }
        return this
    }

    fun mockImplementationOnce(impl: (Array<out Any?>) -> Any?): SpyHandle<T> {
        mock.addImplementationOnce { args -> impl(args.toTypedArray()) }
        return this
    }

    fun mockClear(): SpyHandle<T> {
        mock.clear()
        return this
    }

    fun mockReset(): SpyHandle<T> {
        mock.reset()
        return this
    }

    fun mockRestore(): SpyHandle<T> {
        if (!isRestored) {
            isRestored = true
            mock.restore()
        }
        return this
    }

    fun mockName(name: String): SpyHandle<T> {
        mock.setMockName(name)
        return this
    }

    fun getMockName(): String = mock.getMockName()
}
