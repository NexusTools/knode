package com.nexustools.knode.modules.inspector

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId

@JestSuite("InspectorEdge")
val inspectorEdgeSuite = jestSuite("InspectorEdge") {
    describe("Session backend delegation, connection guards, and provider") {
        it("exercises factory failure, notification disposal, and post-connect disconnect errors") {
            expect(KNodeInspectorModuleProvider.moduleId).toBe(KNodeModuleId.INSPECTOR)
            expect(KNodeInspectorModuleProvider.create()).toBe(KNodeInspector)

            // 1. Factory throws resets connecting flag so retry succeeds
            var shouldThrow = true
            val retrySession = Session(backendSessionFactory = {
                if (shouldThrow) throw IllegalStateException("factory-fail") else null
            })
            expect { retrySession.connect() }.toThrow(IllegalStateException::class)
            shouldThrow = false
            retrySession.connect()
            retrySession.registerMethodHandler("Echo.ping") { p -> KNodePromise.resolve(p ?: "\"pong\"") }
            expect(retrySession.post("Echo.ping").await()).toBe("\"pong\"")
            expect.suspending { retrySession.post("Unknown.method").await() }.rejects.toThrow()
            retrySession.disconnect()
            retrySession.disconnect() // idempotent disconnect
            retrySession.dispose()
            expect(retrySession.isDisposed).toBe(true)
            expect { retrySession.connect() }.toThrow(KNodeException::class)

            // 2. Backend session delegates connect, notifications, post, disconnect, dispose
            var delegateConnected = false
            var delegateDisconnected = false
            var delegateDisposed = false
            var notifTrigger: ((String, String?) -> Unit)? = null
            val fakeDelegate = object : com.nexustools.knode.api.KNodeInspectorSession {
                override val isDisposed: Boolean get() = delegateDisposed
                override fun connect() {
                    delegateConnected = true
                }
                override fun disconnect() {
                    delegateDisconnected = true
                }
                override fun post(method: String, paramsJson: String?): KNodePromise<String?> =
                    KNodePromise.resolve("""{"method":"$method"}""")
                override fun onNotification(listener: (String, String?) -> Unit): KNodeDisposable {
                    notifTrigger = listener
                    return object : KNodeDisposable {
                        override var isDisposed = false
                        override fun dispose() {
                            isDisposed = true
                        }
                    }
                }
                override fun dispose() {
                    delegateDisposed = true
                }
            }
            val delegating = Session(backendSessionFactory = { fakeDelegate })
            val receivedNotifs = mutableListOf<Pair<String, String?>>()
            val nDisp = delegating.onNotification { m, p -> receivedNotifs.add(m to p) }
            delegating.connect()
            expect(delegateConnected).toBe(true)
            notifTrigger?.invoke("Runtime.consoleAPICalled", "{}")
            expect(receivedNotifs).toEqual(listOf("Runtime.consoleAPICalled" to "{}"))
            expect(delegating.post("Runtime.enable").await()).toBe("""{"method":"Runtime.enable"}""")
            delegating.disconnect()
            expect(delegateDisconnected).toBe(true)
            nDisp.dispose()
            delegating.dispose()

            // 3. No backend throws KNodeUnsupportedCapabilityException on open/waitForDebugger
            KNodeInspector.clearBackend()
            expect { KNodeInspector.open(9229) }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { KNodeInspector.waitForDebugger() }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect(KNodeInspector.url()).toBeNull()
        }
    }
}
