package com.nexustools.knode.modules.vm

import com.nexustools.knode.api.KNodeVmContext
import com.nexustools.knode.api.KNodeVmScript
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeVmScriptOptions
import com.nexustools.knode.runtime.KNodeModuleId

@JestSuite("VmEdge")
val vmEdgeSuite = jestSuite("VmEdge") {
    describe("DefaultVmModule, Context, Script, and KNodeVmModuleProvider") {
        it("exercises Context state, Script wrapper, registered engine delegation, and unsupported fallbacks") {
            expect(KNodeVmModuleProvider.moduleId).toBe(KNodeModuleId.VM)
            expect(KNodeVmModuleProvider.create()).toBe(KNodeVm)

            DefaultVmModule.clearEngine()
            expect(DefaultVmModule.currentEngine()).toBeNull()

            val ctx = Context(mapOf("x" to 10))
            expect(DefaultVmModule.isContext(ctx)).toBe(true)
            expect(DefaultVmModule.isContext("plain")).toBe(false)
            ctx.set("y", 20)
            expect(ctx.get("x")).toBe(10)
            expect(ctx.keys()).toEqual(setOf("x", "y"))
            expect(ctx.remove("y")).toBe(20)
            expect(ctx.snapshot()["x"]).toBe(10)

            expect { DefaultVmModule.runInContext("1", ctx) }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { DefaultVmModule.runInNewContext("1") }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { DefaultVmModule.runInThisContext("1") }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { DefaultVmModule.compileScript("1") }.toThrow(KNodeUnsupportedCapabilityException::class)

            // Register custom KNodeVmEngine SPI and verify all delegation methods + Script wrapper
            val fakeEngine = object : KNodeVmEngine {
                override fun createContext(sandbox: Map<String, Any?>): KNodeVmContext = Context(sandbox)
                override fun runInContext(code: String, context: KNodeVmContext, options: KNodeVmScriptOptions): Any? =
                    "ctx:${options.filename}:$code:${context.get("k")}"
                override fun runInThisContext(code: String, options: KNodeVmScriptOptions): Any? =
                    "this:$code"
                override fun compileScript(code: String, options: KNodeVmScriptOptions): KNodeVmScript =
                    object : KNodeVmScript {
                        override fun runInContext(context: KNodeVmContext, options: KNodeVmScriptOptions): Any? =
                            "ctx:${options.filename}:$code:${context.get("k")}"
                        override fun runInThisContext(options: KNodeVmScriptOptions): Any? =
                            "this:$code"
                    }
            }
            KNodeVm.registerEngine(fakeEngine)
            try {
                val c2 = DefaultVmModule.createContext(mapOf("k" to "v"))
                expect(DefaultVmModule.runInContext("a", c2, KNodeVmScriptOptions(filename = "t.js")))
                    .toBe("ctx:t.js:a:v")
                expect(DefaultVmModule.runInNewContext("b", mapOf("k" to "nv")))
                    .toBe("ctx:evalmachine.<anonymous>:b:nv")
                expect(DefaultVmModule.runInThisContext("c")).toBe("this:c")

                val compiled = DefaultVmModule.compileScript("code", KNodeVmScriptOptions(filename = "s.js"))
                expect(compiled.runInContext(c2)).toBe("ctx:evalmachine.<anonymous>:code:v")
                expect(compiled.runInThisContext()).toBe("this:code")

                val script = Script("code", KNodeVmScriptOptions(filename = "s.js"))
                expect(script.code).toBe("code")
                expect(script.runInContext(c2, script.options)).toBe("ctx:s.js:code:v")
                expect(script.runInNewContext(mapOf("k" to "new"))).toBe("ctx:s.js:code:new")
                expect(script.runInThisContext()).toBe("this:code")
            } finally {
                KNodeVm.clearEngine()
            }
        }
    }
}
