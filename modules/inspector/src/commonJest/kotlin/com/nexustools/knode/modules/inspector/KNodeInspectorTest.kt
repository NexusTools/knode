package com.nexustools.knode.modules.inspector

import com.nexustools.knode.KNode
import com.nexustools.knode.api.KNodeInspectorSession
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class StubInspectorBackend : KNodeInspectorBackend {
    private var currentUrl: String? = null
    var waited: Boolean = false

    override fun open(port: Int, host: String, wait: Boolean): String {
        val u = "ws://$host:$port/session-1"
        currentUrl = u
        if (wait) waited = true
        return u
    }

    override fun close() {
        currentUrl = null
    }

    override fun url(): String? = currentUrl

    override fun waitForDebugger() {
        waited = true
    }

    override fun createSession(): KNodeInspectorSession = object : KNodeInspectorSession {
        private val listeners = mutableListOf<(String, String?) -> Unit>()
        override val isDisposed: Boolean = false

        override fun connect() {}
        override fun disconnect() {}
        override fun post(method: String, paramsJson: String?): KNodePromise<String?> {
            for (l in listeners.toList()) {
                l("Runtime.consoleAPICalled", "{\"method\":\"$method\"}")
            }
            return KNodePromise.resolve("{\"result\":{\"ok\":true}}")
        }

        override fun onNotification(listener: (String, String?) -> Unit): KNodeDisposable {
            listeners.add(listener)
            return object : KNodeDisposable { override fun dispose() { listeners.remove(listener) } }
        }

        override fun dispose() {
            listeners.clear()
        }
    }
}

@JestSuite("KNodeInspector")
val knodeInspectorSuite = jestSuite("KNodeInspector") {
    describe("KNodeInspector") {
        afterEach {
            KNodeInspector.clearBackend()
            KNodeModuleRegistry.clear()
        }

        it("inspectorFailsFastWithoutBackendAndRoutesSessionWithBackend") {
            expect(KNodeInspector.url()).toBeNull()
            KNodeInspector.close() // safe no-op without backend
            expect {
                KNodeInspector.open()
            }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect {
                KNodeInspector.waitForDebugger()
            }.toThrow(KNodeUnsupportedCapabilityException::class)

            val loop = KNodeEventLoop()
            var disconnectedErr: Throwable? = null
            var unsupportedPostErr: Throwable? = null
            var localHandlerErr: Throwable? = null
            var localHandlerRes: String? = null
            loop.withCurrent {
                val unconn = Session()
                unconn.post("Runtime.evaluate").catchError { err ->
                    disconnectedErr = err
                    null
                }
                unconn.connect()
                expect { unconn.connect() }.toThrow(KNodeException::class) // already connected
                unconn.post("Unknown.method").catchError { err ->
                    unsupportedPostErr = err
                    null
                }
                unconn.registerMethodHandler("Local.echo") { params ->
                    KNodePromise.resolve("echo:${params.orEmpty()}")
                }
                unconn.registerMethodHandler("Local.boom") { _ ->
                    throw IllegalStateException("handler-boom")
                }
                unconn.post("Local.echo", "ping").then { localHandlerRes = it }
                unconn.post("Local.boom").catchError { err ->
                    localHandlerErr = err
                    null
                }
                unconn.dispose()
                expect(unconn.isDisposed).toBe(true)
                expect { unconn.connect() }.toThrow(KNodeException::class) // disposed
            }
            loop.run()
            expect((disconnectedErr as? KNodeException)?.code).toBe("ERR_INSPECTOR_NOT_CONNECTED")
            expect(unsupportedPostErr is KNodeUnsupportedCapabilityException).toBe(true)
            expect(localHandlerRes).toBe("echo:ping")
            expect(localHandlerErr?.message).toBe("handler-boom")

            val backend = StubInspectorBackend()
            KNodeInspector.registerBackend(backend)
            KNodeInspector.open(9229, "127.0.0.1", wait = false)
            expect(backend.waited).toBe(false)
            KNodeInspector.waitForDebugger()
            expect(KNodeInspector.url()).toBe("ws://127.0.0.1:9229/session-1")
            expect(backend.waited).toBe(true)

            val session = KNodeInspector.createSession() as Session
            val notifications = mutableListOf<Pair<String, String?>>()
            val notifDisp = session.onNotification { method, params -> notifications.add(method to params) }
            session.emitNotification("Ignored.beforeConnect", null)
            expect(notifications.size).toBe(0)

            session.connect()
            session.emitNotification("Local.event", "{\"v\":1}")

            var response: String? = null
            loop.withCurrent {
                session.post("Runtime.evaluate", "{\"expression\":\"1+1\"}").then {
                    response = it
                }
            }
            loop.run()

            expect(response).toBe("{\"result\":{\"ok\":true}}")
            expect(notifications.toList()).toEqual(
                listOf("Local.event" to "{\"v\":1}", "Runtime.consoleAPICalled" to "{\"method\":\"Runtime.evaluate\"}")
            )

            notifDisp.dispose()
            notifDisp.dispose() // idempotent
            expect(notifDisp.isDisposed).toBe(true)
            session.disconnect()
            session.disconnect() // idempotent

            // Re-connect after disconnect, then dispose cleans up backend subscription and rolls back failed connect
            session.connect()
            session.dispose()
            session.dispose()
            expect(session.isDisposed).toBe(true)
            val lateNotifDisp = session.onNotification { _, _ -> }
            expect(lateNotifDisp.isDisposed).toBe(true)

            val failingBackendSession = Session {
                object : KNodeInspectorSession {
                    override var isDisposed: Boolean = false
                    override fun connect() {
                        throw IllegalStateException("connect-fail")
                    }
                    override fun disconnect() {}
                    override fun post(method: String, paramsJson: String?): KNodePromise<String?> =
                        KNodePromise.resolve(null)
                    override fun onNotification(listener: (String, String?) -> Unit): KNodeDisposable =
                        object : KNodeDisposable {
                            override var isDisposed: Boolean = false
                            override fun dispose() { isDisposed = true }
                        }
                    override fun dispose() { isDisposed = true }
                }
            }
            expect { failingBackendSession.connect() }.toThrow(IllegalStateException::class)
            // Session was rolled back to disconnected rather than stuck connected
            var rolledBackErr: Throwable? = null
            loop.withCurrent {
                failingBackendSession.post("Runtime.evaluate").catchError { rolledBackErr = it; null }
            }
            loop.run()
            expect((rolledBackErr as? KNodeException)?.code).toBe("ERR_INSPECTOR_NOT_CONNECTED")

            KNodeInspector.close()
            expect(KNodeInspector.url()).toBeNull()

            KNodeModuleRegistry.registerProvider(KNodeInspectorModuleProvider)
            expect(KNode.inspector).toBe(KNodeInspector)
            expect(KNode.require(KNodeModuleId.INSPECTOR.specifier)).toBe(KNodeInspector)
        }
    }
}
