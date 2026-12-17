package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.api.KNodeVmContext
import com.nexustools.knode.api.KNodeVmScript
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeVmScriptOptions
import com.nexustools.knode.modules.vm.Context
import com.nexustools.knode.modules.vm.KNodeVm
import com.nexustools.knode.modules.vm.KNodeVmEngine
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess

@JestSuite("VmConformance")
val vmConformanceSpec = jestSuite("VmConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeVm.clearEngine()
        KNodeModuleRegistry.clear()
    }

    describe("node:vm context creation, script SPI, and sandbox isolation") {
        it("creates contexts, distinguishes non-contexts, and delegates to installed VM engine or fails explicitly") {
            val vm = KNode.vm
            expect(KNode.require(KNodeModuleId.VM.specifier)).toBe(vm)

            val ctx = vm.createContext(mapOf("answer" to 42))
            expect(vm.isContext(ctx)).toBe(true)
            expect(vm.isContext(mapOf("answer" to 42))).toBe(false)

            if (ConformancePlatformSupport.isNodeJs || KNodeProcess.platform == "js") {
                val res = vm.runInNewContext("answer + 8", mapOf("answer" to 42))
                expect((res as? Number)?.toInt()).toBe(50)
                val script = vm.compileScript("21 * 2")
                expect((script.runInThisContext() as? Number)?.toInt()).toBe(42)
                return@it
            }

            // Without a JS engine SPI installed (e.g. NJS), VM evaluation throws KNodeUnsupportedCapabilityException
            expect { vm.runInNewContext("1 + 1") }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { vm.runInThisContext("1 + 1") }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { vm.compileScript("1 + 1") }.toThrow(KNodeUnsupportedCapabilityException::class)

            if (!ConformancePlatformSupport.isBrowserSandbox) {
                val fakeEngine = object : KNodeVmEngine {
                    override fun createContext(sandbox: Map<String, Any?>): KNodeVmContext = Context(sandbox)
                    override fun compileScript(code: String, options: KNodeVmScriptOptions): KNodeVmScript =
                        object : KNodeVmScript {
                            override fun runInContext(context: KNodeVmContext, options: KNodeVmScriptOptions): Any? =
                                "${code}@${context.get("k")}"
                            override fun runInThisContext(options: KNodeVmScriptOptions): Any? = code
                        }
                    override fun runInContext(code: String, context: KNodeVmContext, options: KNodeVmScriptOptions): Any? =
                        compileScript(code, options).runInContext(context, options)
                    override fun runInThisContext(code: String, options: KNodeVmScriptOptions): Any? = code
                }
                KNodeVm.registerEngine(fakeEngine)
                expect(vm.runInNewContext("eval", mapOf("k" to "v1"))).toBe("eval@v1")
                expect(vm.runInThisContext("thisCode")).toBe("thisCode")
                expect(vm.compileScript("compiled").runInContext(vm.createContext(mapOf("k" to "v2"))))
                    .toBe("compiled@v2")
            }
        }
    }
}
