package com.nexustools.knode.modules.vm

import com.nexustools.knode.api.KNodeVmContext
import com.nexustools.knode.api.KNodeVmModule
import com.nexustools.knode.api.KNodeVmScript
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeVmScriptOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class FakeVmModule : KNodeVmModule {
    override fun createContext(sandbox: Map<String, Any?>): KNodeVmContext =
        Context(sandbox + ("fromFake" to true))

    override fun isContext(value: Any?): Boolean =
        value is KNodeVmContext && value.get("fromFake") == true

    override fun runInNewContext(code: String, sandbox: Map<String, Any?>, options: KNodeVmScriptOptions): Any? =
        "fake-new:$code:${sandbox["k"]}:${options.filename}"

    override fun runInThisContext(code: String, options: KNodeVmScriptOptions): Any? =
        "fake-this:$code:${options.filename}"

    override fun compileScript(code: String, options: KNodeVmScriptOptions): KNodeVmScript =
        object : KNodeVmScript {
            override fun runInContext(context: KNodeVmContext, options: KNodeVmScriptOptions): Any? =
                "fake-ctx:$code:${context.get("k")}"

            override fun runInThisContext(options: KNodeVmScriptOptions): Any? =
                "fake-compiled-this:$code"
        }
}

@JestSuite("VmJsDelegation")
val vmJsDelegationSuite = jestSuite("VmJsDelegation") {
    afterEach {
        KNodeVm.clearEngine()
        KNodeModuleRegistry.clear()
    }

    describe("VmJsDelegation") {
        it("fallsBackToDefaultWhenUnregisteredOrSelfAndDelegatesWhenRegistered") {
            // Unregistered fallback
            val localCtx = KNodeVm.createContext(mapOf("x" to 1))
            expect(KNodeVm.isContext(localCtx)).toBe(true)
            expect { KNodeVm.runInThisContext("1+1") }.toThrow(KNodeUnsupportedCapabilityException::class)

            // Self-registered fallback
            KNodeModuleRegistry.registerProvider(KNodeVmModuleProvider)
            expect(KNodeVm.isContext(localCtx)).toBe(true)
            expect { KNodeVm.runInContext("1+1", localCtx) }.toThrow(KNodeUnsupportedCapabilityException::class)

            // Registered external runtime (e.g. NodeJsVmModule / WebUnsupportedCapabilityModules.vm)
            KNodeModuleRegistry.registerInstance(KNodeModuleId.VM, FakeVmModule())
            val fakeCtx = KNodeVm.createContext(mapOf("k" to "v"))
            expect(KNodeVm.isContext(fakeCtx)).toBe(true)
            expect(KNodeVm.isContext(localCtx)).toBe(false)
            expect(KNodeVm.runInContext("expr", fakeCtx)).toBe("fake-ctx:expr:v")
            expect(KNodeVm.runInNewContext("expr", mapOf("k" to "z"), KNodeVmScriptOptions(filename = "f.js")))
                .toBe("fake-new:expr:z:f.js")
            expect(KNodeVm.runInThisContext("expr", KNodeVmScriptOptions(filename = "t.js")))
                .toBe("fake-this:expr:t.js")
            expect(KNodeVm.compileScript("c").runInThisContext()).toBe("fake-compiled-this:c")
        }
    }
}
