package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeModuleHooks
import com.nexustools.knode.modules.module.KNodeModuleLoader
import com.nexustools.knode.modules.module.KNodeModuleSystem
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess

@JestSuite("ModuleConformance")
val moduleConformanceSpec = jestSuite("ModuleConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        KNodeModuleSystem.clearLoader()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleSystem.clearLoader()
        KNodeModuleRegistry.clear()
    }

    describe("node:module builtin introspection, createRequire, and registerHooks") {
        it("lists built-in modules and validates isBuiltin across node: specifiers") {
            val mod = KNode.module
            expect(KNode.require(KNodeModuleId.MODULE.specifier)).toBe(mod)

            expect(mod.builtinModules).toContain("fs")
            expect(mod.builtinModules).toContain("path")
            expect(mod.builtinModules).toContain("stream/web")
            expect(mod.isBuiltin("fs")).toBe(true)
            expect(mod.isBuiltin("node:fs")).toBe(true)
            expect(mod.isBuiltin("node:stream/web")).toBe(true)
            expect(mod.isBuiltin("./local-file.js")).toBe(false)

            if (ConformancePlatformSupport.isBrowserSandbox) {
                expect { mod.syncBuiltinESMExports() }.toThrow(KNodeUnsupportedCapabilityException::class)
            } else if (mod === KNodeModuleSystem) {
                var unsupportedCapability: String? = null
                try {
                    mod.syncBuiltinESMExports()
                } catch (err: KNodeUnsupportedCapabilityException) {
                    unsupportedCapability = err.capability
                }
                expect(unsupportedCapability).toBe("module.syncBuiltinESMExports")

                var synced = false
                KNodeModuleSystem.registerLoader(object : KNodeModuleLoader {
                    override fun loadModule(
                        resolvedPath: String,
                        sourceOverride: String?,
                        requireFn: (String) -> Any?
                    ): Any? = null

                    override fun syncBuiltinESMExports() {
                        synced = true
                    }
                })
                try {
                    mod.syncBuiltinESMExports()
                    expect(synced).toBe(true)
                } finally {
                    KNodeModuleSystem.clearLoader()
                }
            } else {
                mod.syncBuiltinESMExports()
            }
        }

        it("creates a working require() for built-in modules and supports hook registration/disposal") {
            val mod = KNode.module
            val req = mod.createRequire("${KNodeProcess.cwd()}/index.js")
            val pathMod = req("node:path")
            expect(pathMod).toBe(KNode.path)

            if (ConformancePlatformSupport.isBrowserSandbox || ConformancePlatformSupport.isNodeJs) {
                return@it
            }

            // On JVM/Native, verify registerHooks resolve/load override for .json and clean disposal
            val disposable = mod.registerHooks(
                KNodeModuleHooks(
                    resolve = { specifier, _ ->
                        if (specifier == "virtual:config") "/virtual/config.json" else null
                    },
                    load = { url ->
                        if (url == "/virtual/config.json") """{"name":"knode-hooked","version":2}""" else null
                    }
                )
            )
            try {
                val loaded = req("virtual:config") as? Map<*, *>
                expect(loaded).toBeNotNull()
                expect(loaded?.get("name")).toBe("knode-hooked")
                expect(loaded?.get("version")).toBe(2)
            } finally {
                disposable.dispose()
                expect(disposable.isDisposed).toBe(true)
            }
        }
    }
}
