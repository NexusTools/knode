package com.nexustools.knode.modules.inspector

import com.nexustools.knode.api.KNodeInspectorModule
import com.nexustools.knode.api.KNodeInspectorSession
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class FakeInspectorModule : KNodeInspectorModule {
    var openArgs: Triple<Int, String, Boolean>? = null
    var closed = false
    var waited = false
    var sessionCreated = false

    override fun open(port: Int, host: String, wait: Boolean) {
        openArgs = Triple(port, host, wait)
    }

    override fun close() { closed = true }
    override fun url(): String? = "ws://127.0.0.1:9999/fake"
    override fun waitForDebugger() { waited = true }
    override fun createSession(): KNodeInspectorSession {
        sessionCreated = true
        return Session()
    }
}

@JestSuite("InspectorJsDelegation")
val inspectorJsDelegationSuite = jestSuite("InspectorJsDelegation") {
    afterEach {
        KNodeInspector.clearBackend()
        KNodeModuleRegistry.clear()
    }

    describe("InspectorJsDelegation") {
        it("fallsBackWhenUnregisteredOrSelfAndDelegatesWhenRegistered") {
            expect(KNodeInspector.currentBackend()).toBeNull()
            expect { KNodeInspector.open() }.toThrow(KNodeUnsupportedCapabilityException::class)

            KNodeModuleRegistry.registerProvider(KNodeInspectorModuleProvider)
            expect(KNodeInspector.url()).toBeNull()

            val fake = FakeInspectorModule()
            KNodeModuleRegistry.registerInstance(KNodeModuleId.INSPECTOR, fake)
            KNodeInspector.open(9229, "127.0.0.1", true)
            expect(fake.openArgs).toBe(Triple(9229, "127.0.0.1", true))
            expect(KNodeInspector.url()).toBe("ws://127.0.0.1:9999/fake")
            KNodeInspector.waitForDebugger()
            expect(fake.waited).toBe(true)
            KNodeInspector.createSession()
            expect(fake.sessionCreated).toBe(true)
            KNodeInspector.close()
            expect(fake.closed).toBe(true)
        }
    }
}
