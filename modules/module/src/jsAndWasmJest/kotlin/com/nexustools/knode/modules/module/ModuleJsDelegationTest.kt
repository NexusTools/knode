package com.nexustools.knode.modules.module

import com.nexustools.knode.api.KNodeModuleModule
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeModuleHooks
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class FakeModuleModule : KNodeModuleModule {
    var hooksCalled = false
    var syncCalled = false
    override val builtinModules: List<String> = listOf("fake:mod")
    override fun isBuiltin(moduleName: String): Boolean = moduleName == "fake:mod"
    override fun createRequire(filename: String): (String) -> Any? = { id -> "req:$filename:$id" }
    override fun registerHooks(hooks: KNodeModuleHooks): KNodeDisposable {
        hooksCalled = true
        return object : KNodeDisposable { override fun dispose() {} }
    }
    override fun syncBuiltinESMExports() {
        syncCalled = true
    }
}

@JestSuite("ModuleJsDelegation")
val moduleJsDelegationSuite = jestSuite("ModuleJsDelegation") {
    afterEach {
        KNodeModuleSystem.clearLoader()
        KNodeModuleRegistry.clear()
    }

    describe("ModuleJsDelegation") {
        it("fallsBackWhenUnregisteredOrSelfAndDelegatesWhenRegistered") {
            expect(KNodeModuleSystem.isBuiltin("node:fs")).toBe(true)
            expect(KNodeModuleSystem.currentLoader()).toBeNull()
            expect { KNodeModuleSystem.syncBuiltinESMExports() }.toThrow(KNodeUnsupportedCapabilityException::class)

            KNodeModuleRegistry.registerProvider(KNodeModuleModuleProvider)
            expect(KNodeModuleSystem.builtinModules.contains("fs")).toBe(true)

            val fake = FakeModuleModule()
            KNodeModuleRegistry.registerInstance(KNodeModuleId.MODULE, fake)
            expect(KNodeModuleSystem.builtinModules).toEqual(listOf("fake:mod"))
            expect(KNodeModuleSystem.isBuiltin("fake:mod")).toBe(true)
            expect(KNodeModuleSystem.createRequire("/app.js")("dep")).toBe("req:/app.js:dep")
            KNodeModuleSystem.registerHooks(KNodeModuleHooks())
            KNodeModuleSystem.syncBuiltinESMExports()
            expect(fake.hooksCalled).toBe(true)
            expect(fake.syncCalled).toBe(true)
        }
    }
}
