package com.nexustools.knode.express

/**
 * Callback invoked when a route path parameter with the registered name is matched.
 */
fun interface ExpressParamHandler {
    suspend fun handle(
        req: ExpressRequest,
        res: ExpressResponse,
        next: ExpressNext,
        value: String,
        name: String
    )
}
