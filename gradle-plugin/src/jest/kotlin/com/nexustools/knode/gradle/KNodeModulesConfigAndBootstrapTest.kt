package com.nexustools.knode.gradle

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val kNodeModulesConfigAndBootstrapSuite = jestSuite("KNodeModulesConfigAndBootstrap") {
    describe("KNodeModulesConfig consumer mode vs NJS lazy-load mode") {
        it("defaults lazyLoadModules to false and resolves transitive deps for opted-in consumer modules") {
            val config = KNodeModulesConfig()
            expect(config.lazyLoadModules).toBe(false)

            config.fs()
            config.http()

            val effectiveNames = config.resolveEffectiveModules().map { it.canonicalName }
            expect(effectiveNames).toContain("fs")
            expect(effectiveNames).toContain("stream")
            expect(effectiveNames).not.toContain("os")
            expect(effectiveNames).not.toContain("path")
            expect(effectiveNames).toContain("http")
            expect(effectiveNames).toContain("net")
            expect(effectiveNames).toContain("dns")
            expect(effectiveNames).not.toContain("vm")
            expect(effectiveNames).not.toContain("inspector")

            val directPaths = config.directCompileGradlePaths()
            expect(directPaths).toContain(":modules:fs")
            expect(directPaths).toContain(":modules:http")
            expect(directPaths).not.toContain(":modules:vm")
            expect(config.lazyStagedSharedModules()).toHaveLength(0)
        }

        it("generates eager registration bootstrap for consumer apps excluding unselected modules") {
            val config = KNodeModulesConfig().apply {
                fs()
                path()
            }
            val effective = config.resolveEffectiveModules()
            val bootstrap = KNodeGeneratedBootstrapTask.renderBootstrapSource(
                targetScope = KNodeTargetScope.WINDOWS,
                generatedPackageName = "com.example.app.generated",
                lazyLoadModules = config.lazyLoadModules,
                effectiveModules = effective
            )

            expect(bootstrap).toContain("KNodeModuleRegistry.lazyDynamicLoadingEnabled = false")
            expect(bootstrap).toContain("Win32DesktopRuntime.install(eventLoop, lazyDynamicLoading = false)")
            expect(bootstrap).toContain("KNodeModuleRegistry.registerProvider(com.nexustools.knode.modules.fs.KNodeFsModuleProvider)")
            expect(bootstrap).toContain("KNodeModuleRegistry.registerProvider(com.nexustools.knode.modules.path.KNodePathModuleProvider)")
            expect(bootstrap).not.toContain("KNodeInspectorModuleProvider")
            expect(bootstrap).not.toContain("KNodeHttp2ModuleProvider")
        }

        it("supports NJS lazyLoadModules = true with all() omitting direct mod links and static registrations") {
            val config = KNodeModulesConfig().apply {
                lazyLoadModules = true
                all()
            }
            expect(config.directCompileGradlePaths()).toHaveLength(0)
            expect(config.lazyStagedSharedModules()).toHaveLength(35)

            val bootstrap = KNodeGeneratedBootstrapTask.renderBootstrapSource(
                targetScope = KNodeTargetScope.LINUX,
                generatedPackageName = "com.nexustools.njs.generated",
                lazyLoadModules = config.lazyLoadModules,
                effectiveModules = config.resolveEffectiveModules()
            )

            expect(bootstrap).toContain("const val LAZY_DYNAMIC_LOADING: Boolean = true")
            expect(bootstrap).toContain("KNodeModuleRegistry.lazyDynamicLoadingEnabled = true")
            expect(bootstrap).toContain("LinuxDesktopRuntime.install(eventLoop, lazyDynamicLoading = true)")
            expect(bootstrap).not.toContain("KNodeModuleRegistry.registerProvider(")
        }

        it("canonicalizes module specifiers and fails fast on unknown module names") {
            val config = KNodeModulesConfig()
            config.modules("node:fs", "stringDecoder", "child_process", "node:stream/web", "webSocket", "buffer", "events", "process")

            val names = config.resolveEffectiveModules().map { it.canonicalName }
            expect(names).toContain("fs")
            expect(names).toContain("string_decoder")
            expect(names).toContain("child_process")
            expect(names).toContain("webstreams")
            expect(config.webSocketEnabled).toBe(true)
            expect(config.bufferEnabled).toBe(true)
            expect(config.eventsEnabled).toBe(true)
            expect(config.processEnabled).toBe(true)

            var error: IllegalArgumentException? = null
            try {
                config.modules("not_a_real_node_module")
            } catch (e: IllegalArgumentException) {
                error = e
            }
            expect(error).toBeNotNull()
        }
    }
}
