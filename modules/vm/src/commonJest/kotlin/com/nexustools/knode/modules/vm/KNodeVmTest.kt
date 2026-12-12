package com.nexustools.knode.modules.vm

import com.nexustools.knode.KNode
import com.nexustools.knode.api.KNodeVmContext
import com.nexustools.knode.api.KNodeVmScript
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeVmScriptOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class TestVmEngine : KNodeVmEngine {
    override fun createContext(sandbox: Map<String, Any?>): KNodeVmContext = Context(sandbox)

    override fun compileScript(code: String, options: KNodeVmScriptOptions): KNodeVmScript =
        object : KNodeVmScript {
            private val compileFilename = options.filename
            override fun runInContext(context: KNodeVmContext, options: KNodeVmScriptOptions): Any? =
                evaluate(code, context, compileFilename)

            override fun runInThisContext(options: KNodeVmScriptOptions): Any? =
                evaluate(code, null, compileFilename)
        }

    override fun runInContext(code: String, context: KNodeVmContext, options: KNodeVmScriptOptions): Any? =
        evaluate(code, context, options.filename)

    override fun runInThisContext(code: String, options: KNodeVmScriptOptions): Any? =
        evaluate(code, null, options.filename)

    private fun evaluate(code: String, context: KNodeVmContext?, filename: String): Any? {
        if (code == "x + 1" && context != null) {
            val next = ((context.get("x") as? Int) ?: 0) + 1
            context.set("result", next)
            return next
        }
        return "$filename:$code"
    }
}

@JestSuite("KNodeVm")
val knodeVmSuite = jestSuite("KNodeVm") {
    afterEach {
        KNodeVm.clearEngine()
        KNodeModuleRegistry.clear()
    }

    describe("KNodeVm") {
        it("missingEngineFailsFastAndRegisteredEngineExecutesScripts") {
            val ctx = KNodeVm.createContext(mapOf("x" to 10))
            expect(KNodeVm.isContext(ctx)).toBe(true)
            expect(KNodeVm.isContext(mapOf("x" to 10))).toBe(false)

            expect {
                KNodeVm.runInThisContext("1 + 1")
            }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect {
                Script("x + 1")
            }.toThrow(KNodeUnsupportedCapabilityException::class)

            KNodeVm.registerEngine(TestVmEngine())
            val script = Script("x + 1", KNodeVmScriptOptions(filename = "calc.js"))
            expect(script.runInContext(ctx)).toBe(11)
            expect(ctx.get("result")).toBe(11)
            expect(script.runInNewContext(mapOf("x" to 41))).toBe(42)
            expect(script.runInThisContext()).toBe("calc.js:x + 1")
            expect(KNodeVm.runInNewContext("x + 1", mapOf("x" to 5))).toBe(6)

            KNodeModuleRegistry.registerProvider(KNodeVmModuleProvider)
            expect(KNode.vm).toBe(KNodeVm)
            expect(KNode.require(KNodeModuleId.VM.specifier)).toBe(KNodeVm)
        }
    }
}
