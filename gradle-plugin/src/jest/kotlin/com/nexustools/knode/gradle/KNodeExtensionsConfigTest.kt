package com.nexustools.knode.gradle

import com.nexustools.knode.gradle.spi.KNodeExtensionBuildContext
import com.nexustools.knode.gradle.spi.KNodeExtensionContributorRegistry
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import java.io.File

@JestSuite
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
            expect(modNames).toContain("stream")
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

        it("configures webrtc, gamepad, nulllogger, fetchcache, aitooling, and daemon extensions, normalizes aliases, and propagates built-in modules") {
            expect(KNodeExtensionsConfig.normalizeExtensionPath("webrtc")).toBe(KNodeExtensionsConfig.MODULE_WEBRTC)
            expect(KNodeExtensionsConfig.normalizeExtensionPath("gamepad")).toBe(KNodeExtensionsConfig.MODULE_GAMEPAD)
            expect(KNodeExtensionsConfig.normalizeExtensionPath("nulllogger")).toBe(KNodeExtensionsConfig.MODULE_NULLLOGGER)
            expect(KNodeExtensionsConfig.normalizeExtensionPath("fetchcache")).toBe(KNodeExtensionsConfig.MODULE_FETCHCACHE)
            expect(KNodeExtensionsConfig.normalizeExtensionPath("aitooling")).toBe(KNodeExtensionsConfig.MODULE_AITOOLING_COMMON)
            expect(KNodeExtensionsConfig.normalizeExtensionPath("aitooling:openai")).toBe(KNodeExtensionsConfig.MODULE_AITOOLING_OPENAI)
            expect(KNodeExtensionsConfig.normalizeExtensionPath("copilot")).toBe(KNodeExtensionsConfig.MODULE_AITOOLING_COPILOT)
            expect(KNodeExtensionsConfig.normalizeExtensionPath("antigravity")).toBe(KNodeExtensionsConfig.MODULE_AITOOLING_ANTIGRAVITY)
            expect(KNodeExtensionsConfig.normalizeExtensionPath("ai")).toBe("ai")
            expect(KNodeExtensionsConfig.normalizeExtensionPath("aichat")).toBe("aichat")
            expect(KNodeExtensionsConfig.normalizeExtensionPath("daemon")).toBe(KNodeExtensionsConfig.MODULE_DAEMON)
            expect(KNodeExtensionsConfig.normalizeExtensionPath("websockets-client"))
                .toBe(KNodeExtensionsConfig.MODULE_WEBSOCKETS_CLIENT)
            expect(KNodeExtensionsConfig.normalizeExtensionPath("binary-codecs"))
                .toBe(KNodeExtensionsConfig.MODULE_BINARY_CODECS)

            val allCfg = KNodeExtensionsConfig().apply { all() }
            expect(allCfg.webrtcEnabled).toBe(true)
            expect(allCfg.gamepadEnabled).toBe(true)
            expect(allCfg.nullloggerEnabled).toBe(true)
            expect(allCfg.fetchcacheEnabled).toBe(true)
            expect(allCfg.aitoolingEnabled).toBe(true)
            expect(allCfg.aitoolingCommonEnabled).toBe(true)
            expect(allCfg.aitoolingOpenAiEnabled).toBe(true)
            expect(allCfg.aitoolingClaudeEnabled).toBe(true)
            expect(allCfg.aitoolingGeminiEnabled).toBe(true)
            expect(allCfg.aitoolingGrokEnabled).toBe(true)
            expect(allCfg.aitoolingLmStudioEnabled).toBe(true)
            expect(allCfg.aitoolingAntigravityEnabled).toBe(true)
            expect(allCfg.aitoolingCopilotEnabled).toBe(true)
            expect(allCfg.daemonEnabled).toBe(true)

            val webPaths = allCfg.enabledExtensionModulePathsForTarget(KNodeTargetScope.WEB)
            expect(webPaths).toContain(KNodeExtensionsConfig.MODULE_WEBRTC)
            expect(webPaths).toContain(KNodeExtensionsConfig.MODULE_GAMEPAD)
            expect(webPaths).toContain(KNodeExtensionsConfig.MODULE_NULLLOGGER)
            expect(webPaths).toContain(KNodeExtensionsConfig.MODULE_FETCHCACHE)
            expect(webPaths).toContain(KNodeExtensionsConfig.MODULE_AITOOLING_COMMON)
            expect(webPaths).toContain(KNodeExtensionsConfig.MODULE_AITOOLING_OPENAI)
            expect(webPaths).toContain(KNodeExtensionsConfig.MODULE_AITOOLING_CLAUDE)
            expect(webPaths).toContain(KNodeExtensionsConfig.MODULE_AITOOLING_GEMINI)
            expect(webPaths).toContain(KNodeExtensionsConfig.MODULE_AITOOLING_GROK)
            expect(webPaths).toContain(KNodeExtensionsConfig.MODULE_AITOOLING_LMSTUDIO)
            expect(webPaths).toContain(KNodeExtensionsConfig.MODULE_AITOOLING_ANTIGRAVITY)
            expect(webPaths).toContain(KNodeExtensionsConfig.MODULE_AITOOLING_COPILOT)
            expect(webPaths).toContain(KNodeExtensionsConfig.MODULE_DAEMON)
            expect(webPaths).toContain(KNodeExtensionsConfig.MODULE_BINARY_CODECS)
            expect(webPaths).not.toContain(KNodeExtensionsConfig.MODULE_IPC)

            val fetchCacheCfg = KNodeExtensionsConfig().apply { fetchcache() }
            val fetchCachePaths = fetchCacheCfg.enabledExtensionModulePaths()
            expect(fetchCachePaths).toContain(KNodeExtensionsConfig.MODULE_NULLLOGGER)
            expect(fetchCachePaths).toContain(KNodeExtensionsConfig.MODULE_FETCHCACHE)

            val aiToolingCfg = KNodeExtensionsConfig().apply {
                aitooling()
                aitoolingCopilot()
            }
            val aiToolingPaths = aiToolingCfg.enabledExtensionModulePaths()
            expect(aiToolingPaths).toContain(KNodeExtensionsConfig.MODULE_NULLLOGGER)
            expect(aiToolingPaths).toContain(KNodeExtensionsConfig.MODULE_BINARY_CODECS)
            expect(aiToolingPaths).toContain(KNodeExtensionsConfig.MODULE_SCHEMA)
            expect(aiToolingPaths).toContain(KNodeExtensionsConfig.MODULE_AITOOLING_COMMON)
            expect(aiToolingPaths).toContain(KNodeExtensionsConfig.MODULE_AITOOLING_COPILOT)

            val antigravityExt = KNodeExtension().apply {
                extensions.aitoolingAntigravity()
            }
            antigravityExt.finalizeConfiguration()
            expect(antigravityExt.extensions.enabledExtensionModulePaths()).toContain(KNodeExtensionsConfig.MODULE_AITOOLING_COMMON)
            expect(antigravityExt.extensions.enabledExtensionModulePaths()).toContain(KNodeExtensionsConfig.MODULE_AITOOLING_ANTIGRAVITY)
            expect(antigravityExt.modules.resolveEffectiveModules().map { it.canonicalName }).toContain("child_process")

            val daemonOnlyExt = KNodeExtension().apply {
                extensions.daemon()
            }
            daemonOnlyExt.finalizeConfiguration()
            val daemonOnlyPaths = daemonOnlyExt.extensions.enabledExtensionModulePaths()
            expect(daemonOnlyPaths).toContain(KNodeExtensionsConfig.MODULE_NULLLOGGER)
            expect(daemonOnlyPaths).toContain(KNodeExtensionsConfig.MODULE_BINARY_CODECS)
            expect(daemonOnlyPaths).toContain(KNodeExtensionsConfig.MODULE_IPC)
            expect(daemonOnlyPaths).toContain(KNodeExtensionsConfig.MODULE_DAEMON)
            val daemonModNames = daemonOnlyExt.modules.resolveEffectiveModules().map { it.canonicalName }
            expect(daemonModNames).toContain("tty")
            expect(daemonModNames).toContain("util")
            expect(daemonModNames).toContain("fs")
            expect(daemonModNames).toContain("path")
            expect(daemonModNames).toContain("os")
            expect(daemonModNames).not.toContain("child_process")

            val fetchCacheExt = KNodeExtension().apply {
                extensions.fetchcache()
            }
            fetchCacheExt.finalizeConfiguration()
            val fetchCacheModNames = fetchCacheExt.modules.resolveEffectiveModules().map { it.canonicalName }
            expect(fetchCacheModNames).toContain("tty")
            expect(fetchCacheModNames).toContain("util")
            expect(fetchCacheModNames).toContain("fetch")
            expect(fetchCacheModNames).toContain("fs")
            expect(fetchCacheModNames).toContain("path")
            expect(fetchCacheModNames).toContain("crypto")
            expect(fetchCacheModNames).toContain("url")
            expect(fetchCacheModNames).toContain("stream")

            val rootExt = KNodeExtension()
            rootExt.extensions.apply {
                webrtc()
                gamepad()
                requireExtension("aitooling", requiredBy = "assistant")
                daemon()
            }
            rootExt.finalizeConfiguration()
            expect(rootExt.extensions.aitoolingEnabled).toBe(true)
            expect(rootExt.extensions.requiredBy("aitooling")).toEqual(setOf("assistant"))
            val rootExtPaths = rootExt.extensions.enabledExtensionModulePaths()
            expect(rootExtPaths).toContain(KNodeExtensionsConfig.MODULE_NULLLOGGER)
            expect(rootExtPaths).toContain(KNodeExtensionsConfig.MODULE_BINARY_CODECS)
            expect(rootExtPaths).toContain(KNodeExtensionsConfig.MODULE_SCHEMA)
            expect(rootExtPaths).toContain(KNodeExtensionsConfig.MODULE_AITOOLING)

            val modNames = rootExt.modules.resolveEffectiveModules().map { it.canonicalName }
            expect(modNames).toContain("dgram")
            expect(modNames).toContain("tls")
            expect(modNames).toContain("crypto")
            expect(modNames).toContain("http")
            expect(modNames).toContain("https")
            expect(modNames).toContain("fetch")
            expect(modNames).toContain("url")
            expect(modNames).toContain("tty")
            expect(modNames).toContain("util")
            expect(modNames).toContain("fs")
            expect(modNames).toContain("path")
            expect(modNames).toContain("os")
            expect(modNames).not.toContain("child_process")
        }

        it("configures location, usb, bluetooth, webauthn, and schema extensions, normalizes aliases, and propagates dependencies") {
            expect(KNodeExtensionsConfig.normalizeExtensionPath("location")).toBe(KNodeExtensionsConfig.MODULE_LOCATION)
            expect(KNodeExtensionsConfig.normalizeExtensionPath("geolocation")).toBe(KNodeExtensionsConfig.MODULE_LOCATION)
            expect(KNodeExtensionsConfig.normalizeExtensionPath("usb")).toBe(KNodeExtensionsConfig.MODULE_USB)
            expect(KNodeExtensionsConfig.normalizeExtensionPath("webusb")).toBe(KNodeExtensionsConfig.MODULE_USB)
            expect(KNodeExtensionsConfig.normalizeExtensionPath("bluetooth")).toBe(KNodeExtensionsConfig.MODULE_BLUETOOTH)
            expect(KNodeExtensionsConfig.normalizeExtensionPath("ble")).toBe(KNodeExtensionsConfig.MODULE_BLUETOOTH)
            expect(KNodeExtensionsConfig.normalizeExtensionPath("webauthn")).toBe(KNodeExtensionsConfig.MODULE_WEBAUTHN)
            expect(KNodeExtensionsConfig.normalizeExtensionPath("passkey")).toBe(KNodeExtensionsConfig.MODULE_WEBAUTHN)
            expect(KNodeExtensionsConfig.normalizeExtensionPath("fido2")).toBe(KNodeExtensionsConfig.MODULE_WEBAUTHN)
            expect(KNodeExtensionsConfig.normalizeExtensionPath("schema")).toBe(KNodeExtensionsConfig.MODULE_SCHEMA)

            val allCfg = KNodeExtensionsConfig().apply { all() }
            expect(allCfg.locationEnabled).toBe(true)
            expect(allCfg.usbEnabled).toBe(true)
            expect(allCfg.bluetoothEnabled).toBe(true)
            expect(allCfg.webAuthnEnabled).toBe(true)
            expect(allCfg.schemaEnabled).toBe(true)

            val webPaths = allCfg.enabledExtensionModulePathsForTarget(KNodeTargetScope.WEB)
            expect(webPaths).toContain(KNodeExtensionsConfig.MODULE_LOCATION)
            expect(webPaths).toContain(KNodeExtensionsConfig.MODULE_USB)
            expect(webPaths).toContain(KNodeExtensionsConfig.MODULE_BLUETOOTH)
            expect(webPaths).toContain(KNodeExtensionsConfig.MODULE_WEBAUTHN)
            expect(webPaths).toContain(KNodeExtensionsConfig.MODULE_SCHEMA)

            val rootExt = KNodeExtension()
            rootExt.extensions.apply {
                location()
                usb()
                bluetooth()
                webAuthn()
                schema()
            }
            rootExt.finalizeConfiguration()
            val extPaths = rootExt.extensions.enabledExtensionModulePaths()
            expect(extPaths).toContain(KNodeExtensionsConfig.MODULE_LOCATION)
            expect(extPaths).toContain(KNodeExtensionsConfig.MODULE_USB)
            expect(extPaths).toContain(KNodeExtensionsConfig.MODULE_BLUETOOTH)
            expect(extPaths).toContain(KNodeExtensionsConfig.MODULE_WEBAUTHN)
            expect(extPaths).toContain(KNodeExtensionsConfig.MODULE_SCHEMA)
            expect(extPaths).toContain(KNodeExtensionsConfig.MODULE_BINARY_CODECS)

            val modNames = rootExt.modules.resolveEffectiveModules().map { it.canonicalName }
            expect(modNames).toContain("crypto")
        }

        it("configures opc extension, normalizes alias, and propagates dependencies and built-in modules") {
            expect(KNodeExtensionsConfig.normalizeExtensionPath("opc")).toBe(KNodeExtensionsConfig.MODULE_OPC)
            expect(KNodeBuiltinExtensionCatalog.PATH_TO_UNIQUE_NAME[KNodeExtensionsConfig.MODULE_OPC])
                .toBe("com.nexustools.knode.extensions:opc")
            expect(KNodeBuiltinExtensionCatalog.UNIQUE_NAME_TO_STEM["com.nexustools.knode.extensions:opc"])
                .toBe("knode-ext-opc")

            val allCfg = KNodeExtensionsConfig().apply { all() }
            expect(allCfg.opcEnabled).toBe(true)
            val webPaths = allCfg.enabledExtensionModulePathsForTarget(KNodeTargetScope.WEB)
            expect(webPaths).toContain(KNodeExtensionsConfig.MODULE_OPC)

            val rootExt = KNodeExtension()
            rootExt.extensions.opc()
            rootExt.finalizeConfiguration()
            val extPaths = rootExt.extensions.enabledExtensionModulePaths()
            expect(extPaths).toContain(KNodeExtensionsConfig.MODULE_OPC)
            expect(extPaths).toContain(KNodeExtensionsConfig.MODULE_HTMLPARSER)
            expect(extPaths).toContain(KNodeExtensionsConfig.MODULE_BINARY_CODECS)
            expect(extPaths).toContain(KNodeExtensionsConfig.MODULE_NULLLOGGER)

            val modNames = rootExt.modules.resolveEffectiveModules().map { it.canonicalName }
            expect(modNames).toContain("zlib")
            expect(modNames).toContain("fs")
            expect(modNames).toContain("path")
            expect(modNames).toContain("stream")
        }

        it("configures ast languages and codeanalysis, expands dependencies, and emits AstLanguagePlugin registrars") {
            expect(KNodeExtensionsConfig.normalizeExtensionPath("ast")).toBe(KNodeExtensionsConfig.MODULE_AST_COMMON)
            expect(KNodeExtensionsConfig.normalizeExtensionPath("ast:common")).toBe(KNodeExtensionsConfig.MODULE_AST_COMMON)
            expect(KNodeExtensionsConfig.normalizeExtensionPath("ast-kotlin")).toBe(KNodeExtensionsConfig.MODULE_AST_KOTLIN)
            expect(KNodeExtensionsConfig.normalizeExtensionPath("ast:typescript")).toBe(KNodeExtensionsConfig.MODULE_AST_TYPESCRIPT)
            expect(KNodeExtensionsConfig.normalizeExtensionPath("code-analysis")).toBe(KNodeExtensionsConfig.MODULE_CODEANALYSIS)

            val tsCfg = KNodeExtensionsConfig().apply { astTypeScript() }
            val tsPaths = tsCfg.enabledExtensionModulePaths()
            expect(tsPaths).toContain(KNodeExtensionsConfig.MODULE_AST_COMMON)
            expect(tsPaths).toContain(KNodeExtensionsConfig.MODULE_AST_JAVASCRIPT)
            expect(tsPaths).toContain(KNodeExtensionsConfig.MODULE_AST_TYPESCRIPT)

            val objcCfg = KNodeExtensionsConfig().apply { astObjC() }
            val objcPaths = objcCfg.enabledExtensionModulePaths()
            expect(objcPaths).toContain(KNodeExtensionsConfig.MODULE_AST_COMMON)
            expect(objcPaths).toContain(KNodeExtensionsConfig.MODULE_AST_C)
            expect(objcPaths).toContain(KNodeExtensionsConfig.MODULE_AST_CPP)
            expect(objcPaths).toContain(KNodeExtensionsConfig.MODULE_AST_OBJC)

            val codeAnalysisExt = KNodeExtension().apply {
                extensions.codeAnalysis()
            }
            codeAnalysisExt.finalizeConfiguration()
            val caPaths = codeAnalysisExt.extensions.enabledExtensionModulePaths()
            expect(caPaths).toContain(KNodeExtensionsConfig.MODULE_AST_COMMON)
            expect(caPaths).toContain(KNodeExtensionsConfig.MODULE_NULLLOGGER)
            expect(caPaths).toContain(KNodeExtensionsConfig.MODULE_BINARY_CODECS)
            expect(caPaths).toContain(KNodeExtensionsConfig.MODULE_CODEANALYSIS)
            val caMods = codeAnalysisExt.modules.resolveEffectiveModules().map { it.canonicalName }
            expect(caMods).toContain("fs")
            expect(caMods).toContain("path")
            expect(caMods).toContain("crypto")

            val allCfg = KNodeExtensionsConfig().apply { all() }
            expect(allCfg.astCommonEnabled).toBe(true)
            expect(allCfg.astKotlinEnabled).toBe(true)
            expect(allCfg.astGlslEnabled).toBe(true)
            expect(allCfg.codeAnalysisEnabled).toBe(true)
            val webPaths = allCfg.enabledExtensionModulePathsForTarget(KNodeTargetScope.WEB)
            expect(webPaths).toContain(KNodeExtensionsConfig.MODULE_AST_COMMON)
            expect(webPaths).toContain(KNodeExtensionsConfig.MODULE_AST_KOTLIN)
            expect(webPaths).toContain(KNodeExtensionsConfig.MODULE_CODEANALYSIS)

            val ctx = KNodeExtensionBuildContext(
                projectRootDir = File("."),
                projectName = "ast-demo",
                appId = "com.example.ast",
                appName = "AST Demo",
                appVersion = "1.0.0",
                baseName = "astdemo",
                generatedPackageName = "com.example.ast.generated",
                enabledExtensionModulePaths = tsPaths + KNodeExtensionsConfig.MODULE_AST_KOTLIN
            )
            val discovered = KNodeExtensionContributorRegistry.discoverContributors()
            expect(discovered.any { it.id == "ast" }).toBe(true)
            val installerCalls = KNodeExtensionContributorRegistry.collectProviderInstallerCalls(
                KNodeTargetScope.JVM,
                ctx
            )
            expect(installerCalls).toContain("com.nexustools.knode.ast.kotlin.KotlinAstLanguagePlugin.register()")
            expect(installerCalls).toContain("com.nexustools.knode.ast.javascript.JavaScriptAstLanguagePlugin.register()")
            expect(installerCalls).toContain("com.nexustools.knode.ast.typescript.TypeScriptAstLanguagePlugin.register()")
        }

        it("configures express extension, excludes on WEB, normalizes alias, and propagates dependencies and built-in modules") {
            expect(KNodeExtensionsConfig.normalizeExtensionPath("express")).toBe(KNodeExtensionsConfig.MODULE_EXPRESS)
            expect(KNodeBuiltinExtensionCatalog.PATH_TO_UNIQUE_NAME[KNodeExtensionsConfig.MODULE_EXPRESS])
                .toBe("com.nexustools.knode.extensions:express")
            expect(KNodeBuiltinExtensionCatalog.UNIQUE_NAME_TO_STEM["com.nexustools.knode.extensions:express"])
                .toBe("knode-ext-express")

            val allCfg = KNodeExtensionsConfig().apply { all() }
            expect(allCfg.expressEnabled).toBe(true)
            val webPaths = allCfg.enabledExtensionModulePathsForTarget(KNodeTargetScope.WEB)
            expect(webPaths).not.toContain(KNodeExtensionsConfig.MODULE_EXPRESS)
            val jvmPaths = allCfg.enabledExtensionModulePathsForTarget(KNodeTargetScope.JVM)
            expect(jvmPaths).toContain(KNodeExtensionsConfig.MODULE_EXPRESS)

            val rootExt = KNodeExtension()
            rootExt.extensions.express()
            rootExt.finalizeConfiguration()
            val extPaths = rootExt.extensions.enabledExtensionModulePaths()
            expect(extPaths).toContain(KNodeExtensionsConfig.MODULE_EXPRESS)
            expect(extPaths).toContain(KNodeExtensionsConfig.MODULE_NULLLOGGER)

            val modNames = rootExt.modules.resolveEffectiveModules().map { it.canonicalName }
            expect(modNames).toContain("http")
            expect(modNames).toContain("https")
            expect(modNames).toContain("net")
            expect(modNames).toContain("tls")
            expect(modNames).toContain("fs")
            expect(modNames).toContain("path")
            expect(modNames).toContain("url")
            expect(modNames).toContain("querystring")
            expect(modNames).toContain("crypto")
            expect(modNames).toContain("zlib")
            expect(modNames).toContain("stream")
        }
    }
}
