package com.nexustools.knode.express

/**
 * Standard Express request/response middleware or route handler.
 */
fun interface ExpressMiddleware {
    suspend fun handle(req: ExpressRequest, res: ExpressResponse, next: ExpressNext)
}
