package com.nexustools.knode.promise

/**
 * Result tuple returned by [KNodePromise.withResolvers].
 */
class KNodePromiseResolvers<T>(
    val promise: KNodePromise<T>,
    val resolve: (T) -> Unit,
    val reject: (Throwable) -> Unit
)
