package com.nexustools.knode.promise

/**
 * Fulfilled entry returned by [KNodePromise.allSettled].
 */
data class KNodeSettledFulfilled<out T>(
    val value: T
) : KNodeSettledResult<T> {
    override val status: String
        get() = "fulfilled"
}
