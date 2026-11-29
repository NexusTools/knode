package com.nexustools.knode.idea

import com.nexustools.knode.idea.generator.KNodeBuildFileInspector
import com.nexustools.knode.idea.generator.KNodeGradleScriptGenerator
import com.nexustools.knode.idea.generator.KNodeStarterSourceGenerator
import com.nexustools.knode.idea.model.KNodeExtensionModule
import com.nexustools.knode.idea.model.KNodeProjectConfig
import com.nexustools.knode.idea.model.KNodeProjectTemplateType
import com.nexustools.knode.idea.model.KNodeTargetBackend
import com.nexustools.knode.jest.dsl.jestSuite

val kNodeIdeaModelAndGeneratorSuite = jestSuite("KNodeIdeaModelAndGenerator") {
    describe("KNodeProjectConfig and KNodeExtensionModule") {
        it("normalizes names and expands transitive extension dependencies") {
            val raw = KNodeProjectConfig(
                projectName = "  My Server  ",
                appId = "com.example.Server",
                packageName = "",
                baseName = "99server",
                selectedBackends = linkedSetOf(KNodeTargetBackend.JVM, KNodeTargetBackend.LINUX),
                selectedModules = linkedSetOf("http", "fs"),
                selectedExtensions = linkedSetOf(KNodeExtensionModule.SOCKETIO_SERVER)
            )
            val norm = raw.normalized()

            expect(norm.projectName).toBe("My Server")
            expect(norm.packageName).toBe("com.example.server")
            expect(norm.baseName).toBe("app99server")
            expect(norm.selectedExtensions).toContain(KNodeExtensionModule.WEBSOCKETS)
            expect(norm.selectedExtensions).toContain(KNodeExtensionModule.WEBSOCKETS_SERVER)
            expect(norm.selectedExtensions).toContain(KNodeExtensionModule.SOCKETIO)
            expect(norm.selectedExtensions).toContain(KNodeExtensionModule.SOCKETIO_SERVER)
        }

        it("identifies browser Web incompatibilities on server/protocol extensions") {
            val webOnly = setOf(KNodeTargetBackend.WEB)
            expect(KNodeExtensionModule.HTMLPARSER.supportsAny(webOnly)).toBe(true)
            expect(KNodeExtensionModule.WEBSOCKETS.supportsAny(webOnly)).toBe(true)
            expect(KNodeExtensionModule.IPC.supportsAny(webOnly)).toBe(false)
            expect(KNodeExtensionModule.MYSQL.supportsAny(webOnly)).toBe(false)
            expect(KNodeExtensionModule.FTP.supportsAny(webOnly)).toBe(false)
        }
    }

    describe("KNodeGradleScriptGenerator, KNodeBuildFileInspector, and KNodeStarterSourceGenerator") {
        val generator = KNodeGradleScriptGenerator()
        val inspector = KNodeBuildFileInspector(generator)
        val starter = KNodeStarterSourceGenerator()

        it("generates Gradle scripts and parses/updates KNode build blocks round-trip") {
            val config = KNodeProjectConfig(
                projectName = "ApiGateway",
                appId = "com.example.apigateway",
                appName = "API Gateway",
                appVersion = "2.1.0",
                baseName = "apiGateway",
                selectedBackends = linkedSetOf(
                    KNodeTargetBackend.JVM,
                    KNodeTargetBackend.WINDOWS,
                    KNodeTargetBackend.ANDROID
                ),
                selectedModules = linkedSetOf("fs", "http", "crypto"),
                selectedExtensions = linkedSetOf(KNodeExtensionModule.BINARY_CODECS, KNodeExtensionModule.WEBSOCKETS),
                lazyLoadModules = false,
                useLocalCompositeKNode = true,
                localKNodePath = "third_party/knode"
            )

            val settings = generator.generateSettingsGradleKts(config)
            expect(settings).toContain("id(\"com.nexustools.knode.settings\")")
            expect(settings).toContain("includeBuild(\"third_party/knode\")")

            val props = generator.generateGradleProperties(config)
            expect(props).toContain("knode.android.companion.enabled=true")
            expect(props).toContain("knode.android.companion.appId=com.example.apigateway")

            val buildScript = generator.generateRootBuildGradleKts(config)
            val parsed = inspector.inspect(buildScript)
            expect(parsed.isKNodeProject).toBe(true)
            expect(parsed.backends).toEqual(setOf(KNodeTargetBackend.JVM, KNodeTargetBackend.WINDOWS, KNodeTargetBackend.ANDROID))
            expect(parsed.modules).toContain("fs")
            expect(parsed.modules).toContain("http")
            expect(parsed.lazyLoadModules).toBe(false)
            expect(parsed.extensions).toContain(KNodeExtensionModule.BINARY_CODECS)
            expect(parsed.extensions).toContain(KNodeExtensionModule.WEBSOCKETS)
            expect(parsed.appId).toBe("com.example.apigateway")

            val customFooter = "\nval customProperty = \"preserve-me\"\n"
            val updatedScript = inspector.updateConfiguration(
                buildScriptContent = buildScript + customFooter,
                backends = setOf(KNodeTargetBackend.LINUX, KNodeTargetBackend.NODEJS),
                modules = setOf("fs", "path"),
                extensions = setOf(KNodeExtensionModule.MYSQL),
                lazyLoadModules = true
            )
            expect(updatedScript).toContain("preserve-me")
            val reParsed = inspector.inspect(updatedScript)
            expect(reParsed.backends).toEqual(setOf(KNodeTargetBackend.LINUX, KNodeTargetBackend.NODEJS))
            expect(reParsed.lazyLoadModules).toBe(true)
            expect(reParsed.extensions).toEqual(setOf(KNodeExtensionModule.MYSQL))
            expect(reParsed.modules).toEqual(setOf("fs", "path"))
        }

        it("generates Jest starter tests with zero JUnit and dual web/nodejs source sets when both active") {
            val config = KNodeProjectConfig(
                projectName = "FullStack",
                appId = "com.example.fullstack",
                appName = "Full Stack",
                appVersion = "1.0.0",
                baseName = "fullStack",
                templateType = KNodeProjectTemplateType.FULLSTACK_WEB_NODE,
                selectedBackends = linkedSetOf(
                    KNodeTargetBackend.JVM,
                    KNodeTargetBackend.WEB,
                    KNodeTargetBackend.NODEJS
                )
            )
            val sources = starter.generateStarterSources(config)
            expect(sources.keys).toContain("src/jsWebMain/kotlin/com/example/fullstack/WebMain.kt")
            expect(sources.keys).toContain("src/jsNodeMain/kotlin/com/example/fullstack/NodeMain.kt")

            val jestTest = sources["src/commonTest/kotlin/com/example/fullstack/KNodeAppJestSuite.kt"]
            expect(jestTest).toBeNotNull()
            expect(jestTest ?: "").toContain("jestSuite(\"FullStack\")")
            expect(jestTest ?: "").toContain("expect(")
            expect(jestTest ?: "").not.toContain("org.junit")
            expect(jestTest ?: "").not.toContain("kotlin.test")
        }
    }
}
