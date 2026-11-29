package com.nexustools.knode.promise

/**
 * Promises/A+ lifecycle state for [KNodePromise].
 */
enum class KNodePromiseState {
    PENDING,
    FULFILLED,
    REJECTED
}
