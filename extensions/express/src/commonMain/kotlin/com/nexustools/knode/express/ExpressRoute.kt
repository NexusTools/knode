package com.nexustools.knode.express

/**
 * Per-path Express route holding ordered HTTP method handlers dispatched sequentially.
 */
class ExpressRoute(val path: String) {
    private data class MethodEntry(
        val method: String?,
        val handler: ExpressMiddleware
    )

    private val entries = ArrayList<MethodEntry>()

    fun get(handler: ExpressMiddleware): ExpressRoute = addSingleMethod("GET", handler)
    fun get(vararg handlers: ExpressMiddleware): ExpressRoute = addMethod("GET", handlers)
    fun post(handler: ExpressMiddleware): ExpressRoute = addSingleMethod("POST", handler)
    fun post(vararg handlers: ExpressMiddleware): ExpressRoute = addMethod("POST", handlers)
    fun put(handler: ExpressMiddleware): ExpressRoute = addSingleMethod("PUT", handler)
    fun put(vararg handlers: ExpressMiddleware): ExpressRoute = addMethod("PUT", handlers)
    fun delete(handler: ExpressMiddleware): ExpressRoute = addSingleMethod("DELETE", handler)
    fun delete(vararg handlers: ExpressMiddleware): ExpressRoute = addMethod("DELETE", handlers)
    fun patch(handler: ExpressMiddleware): ExpressRoute = addSingleMethod("PATCH", handler)
    fun patch(vararg handlers: ExpressMiddleware): ExpressRoute = addMethod("PATCH", handlers)
    fun options(handler: ExpressMiddleware): ExpressRoute = addSingleMethod("OPTIONS", handler)
    fun options(vararg handlers: ExpressMiddleware): ExpressRoute = addMethod("OPTIONS", handlers)
    fun head(handler: ExpressMiddleware): ExpressRoute = addSingleMethod("HEAD", handler)
    fun head(vararg handlers: ExpressMiddleware): ExpressRoute = addMethod("HEAD", handlers)
    fun all(handler: ExpressMiddleware): ExpressRoute = addSingleMethod(null, handler)
    fun all(vararg handlers: ExpressMiddleware): ExpressRoute = addMethod(null, handlers)

    fun handlesMethod(method: String): Boolean {
        val upper = method.uppercase()
        return entries.any { it.method == null || it.method == upper || (upper == "HEAD" && it.method == "GET") }
    }

    suspend fun dispatch(req: ExpressRequest, res: ExpressResponse, out: ExpressNext) {
        val upper = req.method.uppercase()
        val matching = entries.filter {
            it.method == null || it.method == upper || (upper == "HEAD" && it.method == "GET")
        }
        if (matching.isEmpty()) {
            out(null)
            return
        }
        var idx = 0
        suspend fun nextStep(err: Throwable?) {
            if (err != null) {
                out(err)
                return
            }
            if (idx >= matching.size) {
                out(null)
                return
            }
            val entry = matching[idx++]
            try {
                entry.handler.handle(req, res, ExpressNext { nextErr -> nextStep(nextErr) })
            } catch (t: Throwable) {
                out(t)
            }
        }
        nextStep(null)
    }

    private fun addSingleMethod(method: String?, handler: ExpressMiddleware): ExpressRoute {
        entries.add(MethodEntry(method, handler))
        return this
    }

    private fun addMethod(method: String?, handlers: Array<out ExpressMiddleware>): ExpressRoute {
        for (handler in handlers) {
            entries.add(MethodEntry(method, handler))
        }
        return this
    }
}
