package com.nexustools.knode.express

/**
 * Four-argument Express error-handling middleware invoked when a prior middleware or handler
 * throws or passes a non-null error to [ExpressNext].
 */
fun interface ExpressErrorMiddleware {
    suspend fun handle(err: Throwable, req: ExpressRequest, res: ExpressResponse, next: ExpressNext)
}
