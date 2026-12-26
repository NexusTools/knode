package com.nexustools.knode.express

/**
 * Express middleware and route dispatcher supporting path prefix mounting, param callbacks,
 * error-handling middleware, and nested sub-routers.
 */
open class ExpressRouter(
    val caseSensitive: Boolean = false,
    val strict: Boolean = false
) {
    private sealed class Layer(val matcher: ExpressPathMatcher) {
        class MiddlewareLayer(
            matcher: ExpressPathMatcher,
            val handler: ExpressMiddleware
        ) : Layer(matcher)

        class ErrorLayer(
            matcher: ExpressPathMatcher,
            val handler: ExpressErrorMiddleware
        ) : Layer(matcher)

        class RouteLayer(
            matcher: ExpressPathMatcher,
            val route: ExpressRoute
        ) : Layer(matcher)
    }

    private val stack = ArrayList<Layer>()
    private val paramHandlers = LinkedHashMap<String, MutableList<ExpressParamHandler>>()

    open fun use(handler: ExpressMiddleware): ExpressRouter = use("/", handler)

    open fun use(vararg handlers: ExpressMiddleware): ExpressRouter = use("/", *handlers)

    open fun use(path: String, handler: ExpressMiddleware): ExpressRouter {
        val matcher = ExpressPathMatcher(path, end = false, caseSensitive = caseSensitive, strict = strict)
        stack.add(Layer.MiddlewareLayer(matcher, handler))
        return this
    }

    open fun use(path: String, vararg handlers: ExpressMiddleware): ExpressRouter {
        val matcher = ExpressPathMatcher(path, end = false, caseSensitive = caseSensitive, strict = strict)
        for (handler in handlers) {
            stack.add(Layer.MiddlewareLayer(matcher, handler))
        }
        return this
    }

    open fun use(path: String, subRouter: ExpressRouter): ExpressRouter {
        if (subRouter is ExpressApplication) {
            subRouter.mountpath = path
        }
        return use(path, ExpressMiddleware { req, res, next ->
            subRouter.handle(req, res, next)
        })
    }

    open fun use(subRouter: ExpressRouter): ExpressRouter = use("/", subRouter)

    open fun useError(handler: ExpressErrorMiddleware): ExpressRouter = useError("/", handler)

    open fun useError(path: String, handler: ExpressErrorMiddleware): ExpressRouter {
        val matcher = ExpressPathMatcher(path, end = false, caseSensitive = caseSensitive, strict = strict)
        stack.add(Layer.ErrorLayer(matcher, handler))
        return this
    }

    open fun param(name: String, handler: ExpressParamHandler): ExpressRouter {
        paramHandlers.getOrPut(name) { ArrayList() }.add(handler)
        return this
    }

    open fun route(path: String): ExpressRoute {
        val route = ExpressRoute(path)
        val matcher = ExpressPathMatcher(path, end = true, caseSensitive = caseSensitive, strict = strict)
        stack.add(Layer.RouteLayer(matcher, route))
        return route
    }

    open fun get(path: String, handler: ExpressMiddleware): ExpressRouter {
        route(path).get(handler)
        return this
    }

    open fun get(path: String, vararg handlers: ExpressMiddleware): ExpressRouter {
        route(path).get(*handlers)
        return this
    }

    open fun post(path: String, handler: ExpressMiddleware): ExpressRouter {
        route(path).post(handler)
        return this
    }

    open fun post(path: String, vararg handlers: ExpressMiddleware): ExpressRouter {
        route(path).post(*handlers)
        return this
    }

    open fun put(path: String, handler: ExpressMiddleware): ExpressRouter {
        route(path).put(handler)
        return this
    }

    open fun put(path: String, vararg handlers: ExpressMiddleware): ExpressRouter {
        route(path).put(*handlers)
        return this
    }

    open fun delete(path: String, handler: ExpressMiddleware): ExpressRouter {
        route(path).delete(handler)
        return this
    }

    open fun delete(path: String, vararg handlers: ExpressMiddleware): ExpressRouter {
        route(path).delete(*handlers)
        return this
    }

    open fun patch(path: String, handler: ExpressMiddleware): ExpressRouter {
        route(path).patch(handler)
        return this
    }

    open fun patch(path: String, vararg handlers: ExpressMiddleware): ExpressRouter {
        route(path).patch(*handlers)
        return this
    }

    open fun options(path: String, handler: ExpressMiddleware): ExpressRouter {
        route(path).options(handler)
        return this
    }

    open fun options(path: String, vararg handlers: ExpressMiddleware): ExpressRouter {
        route(path).options(*handlers)
        return this
    }

    open fun head(path: String, handler: ExpressMiddleware): ExpressRouter {
        route(path).head(handler)
        return this
    }

    open fun head(path: String, vararg handlers: ExpressMiddleware): ExpressRouter {
        route(path).head(*handlers)
        return this
    }

    open fun all(path: String, handler: ExpressMiddleware): ExpressRouter {
        route(path).all(handler)
        return this
    }

    open fun all(path: String, vararg handlers: ExpressMiddleware): ExpressRouter {
        route(path).all(*handlers)
        return this
    }

    open suspend fun handle(req: ExpressRequest, res: ExpressResponse, out: ExpressNext) {
        val origUrl = req.url
        val origBaseUrl = req.baseUrl
        var idx = 0

        suspend fun nextStep(err: Throwable?) {
            req.url = origUrl
            req.baseUrl = origBaseUrl
            if (idx >= stack.size) {
                out(err)
                return
            }
            val layer = stack[idx++]
            val currentPath = req.path
            val match = layer.matcher.match(currentPath)
            if (match == null) {
                nextStep(err)
                return
            }

            val savedParams = HashMap(req.params)
            req.params.putAll(match.params)

            try {
                when (layer) {
                    is Layer.ErrorLayer -> {
                        if (err == null) {
                            req.params.clear()
                            req.params.putAll(savedParams)
                            nextStep(null)
                            return
                        }
                        layer.handler.handle(err, req, res, ExpressNext { nextErr ->
                            req.params.clear()
                            req.params.putAll(savedParams)
                            nextStep(nextErr)
                        })
                    }
                    is Layer.MiddlewareLayer -> {
                        if (err != null) {
                            req.params.clear()
                            req.params.putAll(savedParams)
                            nextStep(err)
                            return
                        }
                        val matchedPrefix = match.matchedPath.trimEnd('/')
                        if (matchedPrefix.isNotEmpty() && matchedPrefix != "/") {
                            val remainder = origUrl.substring(matchedPrefix.length.coerceAtMost(origUrl.length))
                            req.baseUrl = origBaseUrl + matchedPrefix
                            req.url = if (remainder.isEmpty()) "/" else if (remainder.startsWith('/')) remainder else "/$remainder"
                        }
                        runParams(req, res, match.params) { paramErr ->
                            if (paramErr != null) {
                                req.params.clear()
                                req.params.putAll(savedParams)
                                nextStep(paramErr)
                            } else {
                                layer.handler.handle(req, res, ExpressNext { nextErr ->
                                    req.params.clear()
                                    req.params.putAll(savedParams)
                                    nextStep(nextErr)
                                })
                            }
                        }
                    }
                    is Layer.RouteLayer -> {
                        if (err != null || !layer.route.handlesMethod(req.method)) {
                            req.params.clear()
                            req.params.putAll(savedParams)
                            nextStep(err)
                            return
                        }
                        runParams(req, res, match.params) { paramErr ->
                            if (paramErr != null) {
                                req.params.clear()
                                req.params.putAll(savedParams)
                                nextStep(paramErr)
                            } else {
                                layer.route.dispatch(req, res, ExpressNext { nextErr ->
                                    req.params.clear()
                                    req.params.putAll(savedParams)
                                    nextStep(nextErr)
                                })
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                req.params.clear()
                req.params.putAll(savedParams)
                nextStep(t)
            }
        }

        nextStep(null)
    }

    private suspend fun runParams(
        req: ExpressRequest,
        res: ExpressResponse,
        matchedParams: Map<String, String>,
        done: suspend (Throwable?) -> Unit
    ) {
        val tasks = ArrayList<Triple<String, String, ExpressParamHandler>>()
        for ((name, value) in matchedParams) {
            val handlers = paramHandlers[name] ?: continue
            for (h in handlers) {
                tasks.add(Triple(name, value, h))
            }
        }
        if (tasks.isEmpty()) {
            done(null)
            return
        }
        var i = 0
        suspend fun nextParam(err: Throwable?) {
            if (err != null) {
                done(err)
                return
            }
            if (i >= tasks.size) {
                done(null)
                return
            }
            val (name, value, handler) = tasks[i++]
            try {
                handler.handle(req, res, ExpressNext { nextErr -> nextParam(nextErr) }, value, name)
            } catch (t: Throwable) {
                done(t)
            }
        }
        nextParam(null)
    }
}
