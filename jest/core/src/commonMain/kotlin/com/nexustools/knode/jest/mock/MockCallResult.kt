package com.nexustools.knode.jest.mock

/**
 * Recorded outcome of a single invocation on a Jest mock or spy function.
 */
data class MockCallResult(
    val type: Type,
    val value: Any? = null,
    val error: Throwable? = null
) {
    enum class Type {
        RETURN,
        THROW,
        INCOMPLETE
    }

    companion object {
        fun returned(value: Any?): MockCallResult = MockCallResult(Type.RETURN, value = value)
        fun thrown(error: Throwable): MockCallResult = MockCallResult(Type.THROW, error = error)
        fun incomplete(): MockCallResult = MockCallResult(Type.INCOMPLETE)
    }
}
