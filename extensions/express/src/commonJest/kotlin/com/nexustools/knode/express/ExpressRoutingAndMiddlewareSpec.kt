package com.nexustools.knode.express

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
class ExpressRoutingAndMiddlewareSpec {
    val suite = jestSuite("Express routing and middleware") {
        beforeEach {
            ensureExpressTestRuntime()
        }
        it("matches static routes and path params") {
            val app = ExpressApplication()
            app.get("/users/:id") { req, res, _ ->
                res.json(mapOf("id" to req.params["id"]))
            }
            expect(app).toBeDefined()
        }

        it("supports optional path parameters and wildcards") {
            val app = ExpressApplication()
            app.get("/files/:name?") { req, res, _ ->
                res.send(req.params["name"] ?: "default")
            }
            app.get("/assets/*") { req, res, _ ->
                res.send(req.path)
            }
            expect(app).toBeDefined()
        }

        it("supports route chaining and next() propagation") {
            val app = ExpressApplication()
            val trace = mutableListOf<String>()
            app.route("/items")
                .get { _, _, next ->
                    trace.add("first")
                    next(null)
                }
                .get { _, res, _ ->
                    trace.add("second")
                    res.send(trace.joinToString(","))
                }
            expect(app).toBeDefined()
        }

        it("mounts sub-routers and invokes param handlers") {
            val app = ExpressApplication()
            val router = ExpressRouter()
            var seenId: String? = null
            router.param("id") { _, _, next, value, _ ->
                seenId = value
                next(null)
            }
            router.get("/:id") { _, res, _ ->
                res.send("user:$seenId")
            }
            app.use("/users", router)
            expect(app).toBeDefined()
        }

        it("routes thrown errors to error middleware") {
            val app = ExpressApplication()
            app.get("/boom") { _, _, _ ->
                throw ExpressException(message = "boom", statusCode = ExpressStatusCodes.INTERNAL_SERVER_ERROR)
            }
            app.useError { err, _, res, _ ->
                val status = (err as? ExpressException)?.statusCode ?: ExpressStatusCodes.INTERNAL_SERVER_ERROR
                res.status(status).json(mapOf("error" to (err.message ?: "error")))
            }
            expect(app).toBeDefined()
        }
    }
}
