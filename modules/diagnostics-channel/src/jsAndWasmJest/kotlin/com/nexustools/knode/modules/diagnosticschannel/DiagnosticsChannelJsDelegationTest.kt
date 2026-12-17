package com.nexustools.knode.modules.diagnosticschannel

import com.nexustools.knode.api.KNodeDiagnosticsChannel
import com.nexustools.knode.api.KNodeDiagnosticsChannelModule
import com.nexustools.knode.api.KNodeTracingChannel
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class FakeDiagnosticsChannelModule : KNodeDiagnosticsChannelModule {
    var channelCalls = 0
    var hasSubCalls = 0
    var subCalls = 0
    var tracingCalls = 0

    override fun channel(name: String): KNodeDiagnosticsChannel {
        channelCalls++
        return Channel("fake:$name")
    }

    override fun hasSubscribers(name: String): Boolean {
        hasSubCalls++
        return true
    }

    override fun subscribe(name: String, onMessage: (Any?, String) -> Unit): KNodeDisposable {
        subCalls++
        return object : KNodeDisposable { override fun dispose() {} }
    }

    override fun tracingChannel(name: String): KNodeTracingChannel {
        tracingCalls++
        return TracingChannel("fake:$name")
    }
}

@JestSuite("DiagnosticsChannelJsDelegation")
val diagnosticsChannelJsDelegationSuite = jestSuite("DiagnosticsChannelJsDelegation") {
    afterEach { KNodeModuleRegistry.clear() }

    describe("DiagnosticsChannelJsDelegation") {
        it("fallsBackWhenUnregisteredOrSelfAndDelegatesWhenRegistered") {
            expect(KNodeDiagnosticsChannelApi.hasSubscribers("missing")).toBe(false)
            expect(KNodeDiagnosticsChannelApi.unsubscribe("missing") { _, _ -> }).toBe(false)

            KNodeModuleRegistry.registerProvider(KNodeDiagnosticsChannelModuleProvider)
            expect(KNodeDiagnosticsChannelApi.hasSubscribers("missing")).toBe(false)

            val fake = FakeDiagnosticsChannelModule()
            KNodeModuleRegistry.registerInstance(KNodeModuleId.DIAGNOSTICS_CHANNEL, fake)
            expect(KNodeDiagnosticsChannelApi.channel("ch").name).toBe("fake:ch")
            expect(KNodeDiagnosticsChannelApi.hasSubscribers("ch")).toBe(true)
            KNodeDiagnosticsChannelApi.subscribe("ch") { _, _ -> }
            expect(KNodeDiagnosticsChannelApi.tracingChannel("tr").hasSubscribers).toBe(false)
            expect(fake.channelCalls).toBe(1)
            expect(fake.hasSubCalls).toBe(1)
            expect(fake.subCalls).toBe(1)
            expect(fake.tracingCalls).toBe(1)
        }
    }
}
