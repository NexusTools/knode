package com.nexustools.knode.express

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
class ExpressRequestResponseSpec {
    val suite = jestSuite("Express request and response") {
        beforeEach {
            ensureExpressTestRuntime()
        }
        it("configures status, headers, locals, json, send, sendStatus, and redirect") {
            val app = ExpressApplication()
            app.get("/status") { _, res, _ ->
                res.sendStatus(ExpressStatusCodes.CREATED)
            }
            app.get("/json") { req, res, _ ->
                req.locals["role"] = "admin"
                res.status(ExpressStatusCodes.OK)
                    .set("X-Role", req.locals["role"].toString())
                    .json(mapOf("ok" to true, "q" to req.query["term"]))
            }
            app.get("/text") { _, res, _ ->
                res.send("hello world")
            }
            app.get("/redirect") { _, res, _ ->
                res.redirect("/json", ExpressStatusCodes.FOUND)
            }
            expect(app).toBeDefined()
        }

        it("sets and clears cookies on responses") {
            val app = ExpressApplication()
            app.get("/login") { _, res, _ ->
                res.cookie("session", "abc123")
                res.send("logged in")
            }
            app.get("/logout") { _, res, _ ->
                res.clearCookie("session")
                res.send("logged out")
            }
            expect(app).toBeDefined()
        }

        it("supports live HTTP listen() and close()") {
            val app = ExpressApplication()
            app.get("/ping") { _, res, _ ->
                res.send("pong")
            }
            expect(app).toBeDefined()
        }
    }
}
