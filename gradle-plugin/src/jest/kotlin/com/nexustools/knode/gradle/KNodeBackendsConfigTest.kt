package com.nexustools.knode.gradle

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import org.gradle.testfixtures.ProjectBuilder

@JestSuite
val kNodeBackendsConfigSuite = jestSuite("KNodeBackendsConfig") {
    describe("target presets and dual web/nodejs disambiguation") {
        it("enables allServer targets without mobile or browser web") {
            val backends = KNodeBackendsConfig().apply {
                allServer()
            }
            expect(backends.jvmEnabled).toBe(true)
            expect(backends.windowsEnabled).toBe(true)
            expect(backends.macosEnabled).toBe(true)
            expect(backends.linuxEnabled).toBe(true)
            expect(backends.nodejsEnabled).toBe(true)
            expect(backends.androidEnabled).toBe(false)
            expect(backends.iosEnabled).toBe(false)
            expect(backends.webEnabled).toBe(false)
        }

        it("disambiguates JS and WasmJs target names only when both web and nodejs are enabled") {
            val configurator = KNodeMultiplatformConfigurator()

            val webOnly = KNodeBackendsConfig().apply { web() }
            expect(webOnly.requiresDualWebAndNodeDisambiguation()).toBe(false)
            expect(configurator.resolveKotlinTargetNames(webOnly)).toEqual(listOf("js", "wasmJs"))

            val nodeOnly = KNodeBackendsConfig().apply { nodejs() }
            expect(nodeOnly.requiresDualWebAndNodeDisambiguation()).toBe(false)
            expect(configurator.resolveKotlinTargetNames(nodeOnly)).toEqual(listOf("js", "wasmJs"))

            val both = KNodeBackendsConfig().apply {
                web()
                nodejs()
            }
            expect(both.requiresDualWebAndNodeDisambiguation()).toBe(true)
            expect(configurator.resolveKotlinTargetNames(both)).toEqual(
                listOf("jsWeb", "wasmJsWeb", "jsNode", "wasmJsNode")
            )
        }

        it("resolves Maven coordinates outside composite reactor builds and in-reactor projects locally") {
            val root = ProjectBuilder.builder().withName("consumer").build()
            val configurator = KNodeMultiplatformConfigurator()
            expect(configurator.resolveModuleDependency(root, ":common", "1.2.3"))
                .toBe("com.nexustools.knode:common:1.2.3")
            expect(configurator.resolveModuleDependency(root, ":modules:fs", "1.2.3"))
                .toBe("com.nexustools.knode.modules:fs:1.2.3")
            expect(configurator.resolveModuleDependency(root, ":extensions:websockets:client", "1.2.3"))
                .toBe("com.nexustools.knode.extensions.websockets:client:1.2.3")
        }

        it("registers knode extension and generateKNodeBootstrap task when KNodeGradlePlugin is applied") {
            val project = ProjectBuilder.builder().withName("knode-consumer").build()
            project.plugins.apply(KNodeGradlePlugin::class.java)

            val ext = project.extensions.findByType(KNodeExtension::class.java)
            expect(ext).toBeNotNull()
            expect(project.tasks.findByName(KNodeGradlePlugin.TASK_GENERATE_BOOTSTRAP)).toBeNotNull()
        }

        it("recognizes variant-prefixed Kotlin compile tasks for bootstrap dependencies") {
            val project = ProjectBuilder.builder().withName("knode-variant-compile").build()
            val gtkTask = project.tasks.register("compileGtkKotlinLinuxX64").get()
            val kdeTask = project.tasks.register("compileKdeKotlinLinuxArm64").get()
            val sassTask = project.tasks.register("compileGenericUiSass").get()

            expect(KNodeGradlePlugin.isKotlinCompileTask(gtkTask)).toBe(true)
            expect(KNodeGradlePlugin.isKotlinCompileTask(kdeTask)).toBe(true)
            expect(KNodeGradlePlugin.isKotlinCompileTask(sassTask)).toBe(false)
        }
    }
}
