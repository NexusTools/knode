package com.nexustools.knode.promise

/**
 * Outcome entry produced by [KNodePromise.allSettled].
 */
sealed interface KNodeSettledResult<out T> {
    val status: String
}
