package com.nexustools.knode.gradle

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val kNodeDslConfigsDeepSuite = jestSuite("KNodeDslConfigsDeep") {
    describe("KNodeBackendsConfig presets, architectures, descriptors, and copyFrom") {
        it("toggles every backend preset, architecture flag, and copies full configuration") {
            val empty = KNodeBackendsConfig()
            expect(empty.hasAnyEnabled()).toBe(false)
            expect(empty.enabledTargetScopes()).toHaveLength(0)
            expect(empty.describeEnabledTargets()).toHaveLength(0)

            val desktopCfg = KNodeBackendsConfig().apply {
                desktop()
                desktopJvm()
                windowsArm64 = true
                windowsX32 = true
                macosX64 = true
                linuxArm64 = true
            }
            expect(desktopCfg.hasAnyEnabled()).toBe(true)
            expect(desktopCfg.jvmEnabled).toBe(true)
            expect(desktopCfg.desktopJvmEnabled).toBe(true)
            expect(desktopCfg.windowsEnabled).toBe(true)
            expect(desktopCfg.macosEnabled).toBe(true)
            expect(desktopCfg.linuxEnabled).toBe(true)

            val desktopDescriptors = desktopCfg.describeEnabledTargets().associateBy { it.id }
            expect(desktopDescriptors.getValue("jvm").displayName).toBe("JVM (Desktop + Standard)")
            expect(desktopDescriptors.getValue("windows").konanTargets)
                .toEqual(listOf("mingwX64", "mingwArm64", "mingwX86"))
            expect(desktopDescriptors.getValue("windows").supportsDynamicSharedLibraries).toBe(true)
            expect(desktopDescriptors.getValue("macos").konanTargets)
                .toEqual(listOf("macosArm64", "macosX64"))
            expect(desktopDescriptors.getValue("linux").konanTargets)
                .toEqual(listOf("linuxX64", "linuxArm64"))

            val mobileCfg = KNodeBackendsConfig().apply {
                mobile()
                iosArm64 = false
                iosSimulatorArm64 = false
                iosX64 = true
                androidMinSdk = 26
                androidCompileSdk = 36
                androidTargetSdk = 36
            }
            expect(mobileCfg.androidEnabled).toBe(true)
            expect(mobileCfg.iosEnabled).toBe(true)
            expect(mobileCfg.ipadosEnabled).toBe(true)
            val mobileDescriptors = mobileCfg.describeEnabledTargets().associateBy { it.id }
            expect(mobileDescriptors.getValue("android").kotlinTargetNames).toEqual(listOf("android"))
            expect(mobileDescriptors.getValue("ios").konanTargets).toEqual(listOf("iosX64"))
            expect(mobileDescriptors.getValue("ipados").konanTargets).toEqual(listOf("iosX64"))

            val appleOnly = KNodeBackendsConfig().apply {
                apple()
                jvm(true)
                jvm(false)
                windows(true)
                windows(false)
                macos(true)
                linux(true)
                android(true)
                ios(true)
                ipados(true)
                web(true)
                nodejs(true)
            }
            expect(appleOnly.enabledTargetScopes()).toEqual(
                listOf(
                    KNodeTargetScope.MACOS,
                    KNodeTargetScope.LINUX,
                    KNodeTargetScope.ANDROID,
                    KNodeTargetScope.IOS,
                    KNodeTargetScope.IPADOS,
                    KNodeTargetScope.WEB,
                    KNodeTargetScope.NODEJS
                )
            )

            val allCfg = KNodeBackendsConfig().apply {
                all()
                desktopJvmEnabled = false
                jsWebEnabled = false
                wasmJsNodeEnabled = false
            }
            val allDescriptors = allCfg.describeEnabledTargets().associateBy { it.id }
            expect(allDescriptors.getValue("jvm").displayName).toBe("JVM")
            expect(allDescriptors.getValue("web").kotlinTargetNames).toEqual(listOf("wasmJsWeb"))
            expect(allDescriptors.getValue("nodejs").kotlinTargetNames).toEqual(listOf("jsNode"))

            val copyTarget = KNodeBackendsConfig()
            copyTarget.copyFrom(allCfg)
            copyTarget.copyFrom(desktopCfg)
            expect(copyTarget.desktopJvmEnabled).toBe(true)
            expect(copyTarget.windowsArm64).toBe(true)
            expect(copyTarget.windowsX32).toBe(true)
            expect(copyTarget.macosX64).toBe(true)
            expect(copyTarget.linuxArm64).toBe(true)
            expect(copyTarget.androidMinSdk).toBe(24)
        }
    }

    describe("KNodeExtensionsConfig DSL helpers, normalization, options, and validation") {
        it("covers all shorthand setters, requireExtension mappings, options, and error guards") {
            val cfg = KNodeExtensionsConfig()
            cfg.ipc()
            cfg.binaryCodecs()
            cfg.htmlparser()
            cfg.websockets(includeServer = false)
            cfg.websocketsClient(false)
            cfg.websocketsServer(true)
            cfg.socketIo(includeServer = false)
            cfg.socketIoClient(false)
            cfg.socketIoServer(true)
            cfg.ftp(includeServer = false)
            cfg.ftpClient(false)
            cfg.ftpServer(true)
            cfg.mail(smtp = false, imap = true, pop3 = false)
            cfg.smtp(true)
            cfg.imap(false)
            cfg.pop3(true)
            cfg.mysql()
            cfg.custom(" com.example:custom-ext:1.0 ")

            val paths = cfg.enabledExtensionModulePaths()
            expect(paths).toContain(KNodeExtensionsConfig.MODULE_IPC)
            expect(paths).toContain(KNodeExtensionsConfig.MODULE_BINARY_CODECS)
            expect(paths).toContain(KNodeExtensionsConfig.MODULE_HTMLPARSER)
            expect(paths).toContain(KNodeExtensionsConfig.MODULE_WEBSOCKETS_SERVER)
            expect(paths).toContain(KNodeExtensionsConfig.MODULE_SOCKETIO_SERVER)
            expect(paths).toContain(KNodeExtensionsConfig.MODULE_FTP_SERVER)
            expect(paths).toContain(KNodeExtensionsConfig.MODULE_MAIL_SMTP)
            expect(paths).toContain(KNodeExtensionsConfig.MODULE_MAIL_POP3)
            expect(paths).toContain(KNodeExtensionsConfig.MODULE_MYSQL)
            expect(paths).toContain("com.example:custom-ext:1.0")
            expect(cfg.customModulePaths).toEqual(setOf("com.example:custom-ext:1.0"))

            expect { cfg.custom("   ") }.toThrow(IllegalArgumentException::class)
            expect { KNodeExtensionsConfig.normalizeExtensionPath("  ") }.toThrow(IllegalArgumentException::class)

            // Require every canonical/alias key
            val reqCfg = KNodeExtensionsConfig()
            val aliases = listOf(
                "binarycodecs", "htmlparser", "websockets", "websockets:common", "websockets:server",
                "socket.io", "socket.io:common", "ftp", "ftp:common", "ftp:server",
                "mail", "mail:smtp", "mail:imap", "mail:pop3", "mysql", ":extensions:thirdparty"
            )
            aliases.forEachIndexed { idx, alias ->
                reqCfg.requireExtension(alias, requiredBy = if (idx == 0) "" else "caller-$idx")
            }
            // Calling mail:common when imap is already enabled keeps existing flags
            val mailOnlyCfg = KNodeExtensionsConfig().apply { imap() }
            mailOnlyCfg.requireExtension("mail:common", "test")
            expect(mailOnlyCfg.mailSmtpEnabled).toBe(false)
            expect(mailOnlyCfg.mailImapEnabled).toBe(true)

            expect(reqCfg.requiredBy("binarycodecs")).toEqual(setOf("external"))
            expect(reqCfg.trackedRequirements().containsKey(":extensions:thirdparty")).toBe(true)
            expect(reqCfg.providerInstallerCallsForBackend(KNodeTargetScope.JVM)).toHaveLength(0)

            // Option mutations and blank key error
            reqCfg.options(mapOf("timeout" to 5000, "mode" to "fast", "removeMe" to "x"))
            reqCfg.option("removeMe", null)
            expect(reqCfg.extensionOptions).toEqual(mapOf("timeout" to "5000", "mode" to "fast"))
            expect { reqCfg.option("   ", "v") }.toThrow(IllegalArgumentException::class)

            // Disabled dependency propagation
            val noPropModules = KNodeModulesConfig()
            reqCfg.propagateModuleDependencies = false
            reqCfg.applyModuleRequirements(noPropModules)
            expect(noPropModules.resolveEffectiveModules()).toHaveLength(0)

            reqCfg.propagateModuleDependencies = true
            reqCfg.applyModuleRequirements(noPropModules)
            expect(noPropModules.resolveEffectiveModules().map { it.canonicalName }).toContain("net")
        }
    }

    describe("KNodeModulesConfig complete DSL surface and transitive resolution") {
        it("exercises every module DSL helper, requireModule, clear, and non-transitive mode") {
            val cfg = KNodeModulesConfig()
            cfg.fs()
            cfg.path()
            cfg.os()
            cfg.http()
            cfg.https()
            cfg.http2()
            cfg.crypto()
            cfg.zlib()
            cfg.net()
            cfg.tls()
            cfg.dgram()
            cfg.dns()
            cfg.stream()
            cfg.buffer()
            cfg.events()
            cfg.url()
            cfg.querystring()
            cfg.punycode()
            cfg.util()
            cfg.stringDecoder()
            cfg.assert()
            cfg.timers()
            cfg.process()
            cfg.console()
            cfg.tty()
            cfg.childProcess()
            cfg.workerThreads()
            cfg.cluster()
            cfg.readline()
            cfg.perfHooks()
            cfg.asyncHooks()
            cfg.diagnosticsChannel()
            cfg.webstreams()
            cfg.vm()
            cfg.v8()
            cfg.inspector()
            cfg.module()
            cfg.fetch()
            cfg.webSocket()

            expect(cfg.explicitlySelectedModules()).toHaveLength(KNodeBuiltinModuleDescriptor.values().size)
            expect(cfg.bufferEnabled).toBe(true)
            expect(cfg.eventsEnabled).toBe(true)
            expect(cfg.processEnabled).toBe(true)
            expect(cfg.webSocketEnabled).toBe(true)

            cfg.clear()
            expect(cfg.explicitlySelectedModules()).toHaveLength(0)
            expect(cfg.bufferEnabled).toBe(false)
            expect(cfg.eventsEnabled).toBe(false)
            expect(cfg.processEnabled).toBe(false)
            expect(cfg.webSocketEnabled).toBe(false)

            cfg.requireModule("node:buffer", "core")
            cfg.requireModule("events", "core")
            cfg.requireModule("process", "core")
            cfg.requireModule("ws", "ext")
            cfg.requireModule("http", "app")
            expect(cfg.bufferEnabled).toBe(true)
            expect(cfg.eventsEnabled).toBe(true)
            expect(cfg.processEnabled).toBe(true)
            expect(cfg.webSocketEnabled).toBe(true)

            cfg.includeTransitiveModuleDependencies = false
            val nonTransitive = cfg.resolveEffectiveModules().map { it.canonicalName }
            expect(nonTransitive).toEqual(listOf("http"))

            cfg.includeTransitiveModuleDependencies = true
            val transitive = cfg.resolveEffectiveModules().map { it.canonicalName }
            expect(transitive).toContain("net")
            expect(transitive).toContain("dns")
            expect(transitive).toContain("http")
        }
    }
}
