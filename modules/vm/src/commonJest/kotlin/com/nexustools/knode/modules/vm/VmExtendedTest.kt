package com.nexustools.knode.modules.vm

import com.nexustools.knode.api.KNodeVmContext
import com.nexustools.knode.api.KNodeVmScript
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeVmScriptOptions
import com.nexustools.knode.runtime.KNodeModuleId

private class StubFreeEngine : KNodeVmEngine {
    override fun createContext(sandbox: Map<String, Any?>): KNodeVmContext = Context(sandbox)

    override fun compileScript(code: String, options: KNodeVmScriptOptions): KNodeVmScript =
        object : KNodeVmScript {
            override fun runInContext(context: KNodeVmContext, options: KNodeVmScriptOptions): Any? =
                evaluate(code, context, options.filename)

            override fun runInThisContext(options: KNodeVmScriptOptions): Any? =
                evaluate(code, null, options.filename)
        }

    override fun runInContext(code: String, context: KNodeVmContext, options: KNodeVmScriptOptions): Any? =
        evaluate(code, context, options.filename)

    override fun runInThisContext(code: String, options: KNodeVmScriptOptions): Any? =
        evaluate(code, null, options.filename)

    private fun evaluate(code: String, context: KNodeVmContext?, filename: String): Any? {
        if (context != null) {
            val cur = (context.get("count") as? Int) ?: 0
            val next = cur + 1
            context.set("count", next)
            context.set("lastFile", filename)
            return "$code:$next"
        }
        return "this:$filename:$code"
    }
}

@JestSuite("VmExtended")
val vmExtendedSuite = jestSuite("VmExtended") {
    afterEach {
        KNodeVm.clearEngine()
    }

    describe("VmExtended") {
        it("contextIsolatesBindingsSupportsSnapshotKeysAndRemove") {
            val backing = mutableMapOf<String, Any?>("a" to 1, "b" to "two")
            val ctx = Context(backing)
            backing["c"] = 3 // mutating original map must not affect isolated Context
            expect(ctx.get("c")).toBeNull()
            expect(ctx.keys()).toEqual(setOf("a", "b"))

            ctx.set("d", true)
            expect(ctx.get("d")).toBe(true)
            expect(ctx.remove("b")).toBe("two")
            expect(ctx.get("b")).toBeNull()

            val snap = ctx.snapshot()
            expect(snap).toEqual(mapOf<String, Any?>("a" to 1, "d" to true))
        }

        it("vmOperationsFailFastWithoutEngineAndDelegateWhenRegistered") {
            val standaloneCtx = KNodeVm.createContext(mapOf("count" to 5))
            expect { KNodeVm.runInContext("op", standaloneCtx) }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { KNodeVm.runInNewContext("op") }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { KNodeVm.runInThisContext("op") }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { KNodeVm.compileScript("op") }.toThrow(KNodeUnsupportedCapabilityException::class)

            val engine = StubFreeEngine()
            KNodeVm.registerEngine(engine)
            expect(KNodeVm.currentEngine()).toBe(engine)

            val ctx = KNodeVm.createContext(mapOf("count" to 10))
            expect(KNodeVm.runInContext("inc", ctx, KNodeVmScriptOptions(filename = "a.js"))).toBe("inc:11")
            expect(ctx.get("lastFile")).toBe("a.js")
            expect(KNodeVm.runInThisContext("expr")).toBe("this:evalmachine.<anonymous>:expr")
            expect(KNodeVm.runInNewContext("step")).toBe("step:1")

            val compiled = KNodeVm.compileScript("comp", KNodeVmScriptOptions(filename = "comp.js"))
            expect(compiled.runInContext(ctx)).toBe("comp:12")
            expect(compiled.runInThisContext()).toBe("this:evalmachine.<anonymous>:comp")

            val script = Script("scr", KNodeVmScriptOptions(filename = "scr.js"))
            expect(script.runInNewContext()).toBe("scr:1")

            KNodeVm.clearEngine()
            expect(KNodeVm.currentEngine()).toBeNull()
            expect { KNodeVm.runInThisContext("after-clear") }.toThrow(KNodeUnsupportedCapabilityException::class)
        }

        it("defaultArgumentsContextEdgeCasesAndProviderAreCovered") {
            val emptyCtx = Context()
            expect(emptyCtx.keys()).toEqual(emptySet<String>())
            expect(emptyCtx.remove("nonexistent")).toBeNull()

            expect(KNodeVm.isContext(null)).toBe(false)
            expect(KNodeVm.isContext("not-a-context")).toBe(false)

            val defaultStandalone = KNodeVm.createContext()
            expect(defaultStandalone.snapshot()).toEqual(emptyMap<String, Any?>())

            val engine = StubFreeEngine()
            KNodeVm.registerEngine(engine)

            val ctx = KNodeVm.createContext()
            expect(KNodeVm.runInContext("op", ctx)).toBe("op:1")
            expect(ctx.get("lastFile")).toBe("evalmachine.<anonymous>")
            expect(KNodeVm.runInThisContext("expr")).toBe("this:evalmachine.<anonymous>:expr")
            expect(KNodeVm.runInNewContext("new")).toBe("new:1")

            val defaultCompiled = KNodeVm.compileScript("c")
            expect(defaultCompiled.runInContext(ctx)).toBe("c:2")
            expect(defaultCompiled.runInThisContext()).toBe("this:evalmachine.<anonymous>:c")

            val defaultScript = Script("s")
            expect(defaultScript.code).toBe("s")
            expect(defaultScript.options.filename).toBe("evalmachine.<anonymous>")
            expect(defaultScript.runInNewContext()).toBe("s:1")
            expect(defaultScript.runInContext(ctx)).toBe("s:3")
            expect(defaultScript.runInThisContext()).toBe("this:evalmachine.<anonymous>:s")

            expect(KNodeVmModuleProvider.moduleId).toBe(KNodeModuleId.VM)
            expect(KNodeVmModuleProvider.create()).toBe(KNodeVm)
        }
    }
}
