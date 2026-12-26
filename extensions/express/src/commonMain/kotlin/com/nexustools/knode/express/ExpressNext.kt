package com.nexustools.knode.express

/**
 * Callback passed to Express middleware and route handlers to advance the dispatch chain
 * or propagate an error to the next [ExpressErrorMiddleware].
 */
fun interface ExpressNext {
    suspend operator fun invoke(error: Throwable?)
}

suspend operator fun ExpressNext.invoke() = invoke(null)
