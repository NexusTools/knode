package com.nexustools.knode.gradle

import com.nexustools.knode.gradle.spi.KNodeExtensionBuildContext
import com.nexustools.knode.gradle.spi.KNodeExtensionContributorRegistry
import com.nexustools.knode.jest.dsl.jestSuite
import java.io.File

val kNodeExtensionsConfigSuite = jestSuite("KNodeExtensionsConfig") {
    describe("requireExtension propagation and target scoping") {
        it("records extension provenance and expands dependent extension modules") {
            val extConfig = KNodeExtensionsConfig()
            extConfig.requireExtension(":extensions:ipc", requiredBy = "genericui.ipc")
            extConfig.requireExtension("socket.io:server", requiredBy = "realtime-gateway")

            val paths = extConfig.enabledExtensionModulePaths()
            expect(paths).toContain(":extensions:ipc")
            expect(paths).toContain(":extensions:websockets:common")
            expect(paths).toContain(":extensions:websockets:client")
            expect(paths).toContain(":extensions:websockets:server")
            expect(paths).toContain(":extensions:socket.io:common")
            expect(paths).toContain(":extensions:socket.io:client")
            expect(paths).toContain(":extensions:socket.io:server")

            expect(extConfig.requiredBy("ipc")).toEqual(setOf("genericui.ipc"))
            expect(extConfig.requiredBy(":extensions:socket.io:server")).toEqual(setOf("realtime-gateway"))
        }

        it("excludes raw server and IPC extensions from browser Web target while preserving client/parser modules") {
            val extConfig = KNodeExtensionsConfig().apply {
                all()
            }
            val webPaths = extConfig.enabledExtensionModulePathsForTarget(KNodeTargetScope.WEB)
            expect(webPaths).toContain(":extensions:binarycodecs")
            expect(webPaths).toContain(":extensions:htmlparser")
            expect(webPaths).toContain(":extensions:websockets:client")
            expect(webPaths).toContain(":extensions:socket.io:client")
            expect(webPaths).not.toContain(":extensions:ipc")
            expect(webPaths).not.toContain(":extensions:websockets:server")
            expect(webPaths).not.toContain(":extensions:ftp:client")
            expect(webPaths).not.toContain(":extensions:mail:smtp")
            expect(webPaths).not.toContain(":extensions:mysql")

            val jvmPaths = extConfig.enabledExtensionModulePathsForTarget(KNodeTargetScope.JVM)
            expect(jvmPaths).toContain(":extensions:ipc")
            expect(jvmPaths).toContain(":extensions:mysql")
            expect(jvmPaths).toContain(":extensions:mail:imap")
        }

        it("propagates modules.webSocket and extension built-in requirements on finalizeConfiguration") {
            val rootExt = KNodeExtension()
            rootExt.modules.webSocket()
            rootExt.extensions.ftp()
            rootExt.finalizeConfiguration()

            expect(rootExt.extensions.websocketsClientEnabled).toBe(true)
            expect(rootExt.extensions.requiredBy(":extensions:websockets:client")).toContain("knode.modules.webSocket")
            val modNames = rootExt.modules.resolveEffectiveModules().map { it.canonicalName }
            expect(modNames).toContain("net")
            expect(modNames).toContain("tls")
            expect(modNames).toContain("http")
            expect(modNames).toContain("fs")
        }

        it("discovers ServiceLoader contributors and collects required built-in modules") {
            val ctx = KNodeExtensionBuildContext(
                projectRootDir = File("."),
                projectName = "demo",
                appId = "com.example.demo",
                appName = "Demo",
                appVersion = "1.0.0",
                baseName = "demo",
                generatedPackageName = "com.example.demo.generated",
                enabledExtensionModulePaths = setOf(":extensions:mysql")
            )
            val discovered = KNodeExtensionContributorRegistry.discoverContributors()
            expect(discovered.any { it.id == "knode-builtin-extensions" }).toBe(true)
            val required = KNodeExtensionContributorRegistry.collectRequiredBuiltinModules(ctx)
            expect(required).toContain("net")
            expect(required).toContain("tls")
            expect(required).toContain("crypto")
            expect(required).toContain("zlib")
        }
    }
}
