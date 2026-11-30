package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.modules.inspector.KNodeInspector
import com.nexustools.knode.modules.inspector.Session
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess

@JestSuite("InspectorConformance")
val inspectorConformanceSpec = jestSuite("InspectorConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeInspector.clearBackend()
        KNodeModuleRegistry.clear()
    }

    describe("node:inspector Session lifecycle, CDP dispatch, and backend SPI") {
        it("validates session connect/disconnect state transitions and CDP method/notification handling") {
            val inspector = KNode.inspector
            expect(KNode.require(KNodeModuleId.INSPECTOR.specifier)).toBe(inspector)

            val session = inspector.createSession()
            try {
                // Posting before connect() must reject
                expect.suspending {
                    ConformanceLoopHelper.awaitPromise {
                        session.post("Runtime.evaluate", """{"expression":"1+1"}""")
                    }
                }.rejects.toThrow()

                session.connect()
                expect { session.connect() }.toThrow(KNodeException::class)
                session.disconnect()
            } finally {
                session.dispose()
                expect(session.isDisposed).toBe(true)
            }

            if (KNodeProcess.platform != "js") {
                expect { inspector.open() }.toThrow(KNodeUnsupportedCapabilityException::class)
                expect { inspector.waitForDebugger() }.toThrow(KNodeUnsupportedCapabilityException::class)
                expect(inspector.url()).toBeNull()
            }

            if (!ConformancePlatformSupport.isBrowserSandbox && KNodeProcess.platform != "js") {
                val localSession = Session()
                val notifications = mutableListOf<Pair<String, String?>>()
                localSession.registerMethodHandler("Custom.ping") { params ->
                    KNodePromise.resolve("""{"pong":${params ?: "null"}}""")
                }
                val disp = localSession.onNotification { method, params ->
                    notifications.add(method to params)
                }
                try {
                    localSession.connect()
                    localSession.emitNotification("Debugger.paused", """{"reason":"other"}""")
                    val reply = ConformanceLoopHelper.awaitPromise {
                        localSession.post("Custom.ping", "\"ok\"")
                    }
                    expect(reply).toBe("""{"pong":"ok"}""")
                    expect(notifications).toEqual(listOf("Debugger.paused" to """{"reason":"other"}"""))
                } finally {
                    disp.dispose()
                    localSession.dispose()
                }
            }
        }
    }
}
