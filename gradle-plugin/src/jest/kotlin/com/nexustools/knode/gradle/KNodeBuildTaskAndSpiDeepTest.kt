package com.nexustools.knode.gradle

import com.nexustools.knode.gradle.spi.KNodeBuiltinExtensionsContributor
import com.nexustools.knode.gradle.spi.KNodeExtensionBuildContext
import com.nexustools.knode.gradle.spi.KNodeExtensionContributor
import com.nexustools.knode.gradle.spi.KNodeExtensionContributorRegistry
import com.nexustools.knode.gradle.spi.KNodeGeneratedSource
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import org.gradle.api.GradleException
import org.gradle.testfixtures.ProjectBuilder
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@JestSuite
val kNodeBuildTaskAndSpiDeepSuite = jestSuite("KNodeBuildTaskAndSpiDeep") {
    describe("KNodeBuildNativeSharedLibsTask and KNodeSymlinkPreservingCopy") {
        it("resolves plans, consumer link libraries, stages shared libs, and rejects non-desktop targets") {
            val tmpDir = Files.createTempDirectory("knode-build-task-").toFile()
            try {
                val klibCommon = File(tmpDir, "common").apply {
                    File(this, "default").mkdirs()
                    File(this, "default/manifest").writeText("unique_name=com.nexustools.knode:common\n")
                }
                val klibFs = File(tmpDir, "fs").apply {
                    File(this, "default").mkdirs()
                    File(this, "default/manifest").writeText(
                        "unique_name=com.nexustools.knode.modules:fs\ndepends=com.nexustools.knode:common\n"
                    )
                }

                val project = ProjectBuilder.builder().withProjectDir(tmpDir).build()
                val outShared = File(tmpDir, "shared-out").apply { mkdirs() }
                val stageA = File(tmpDir, "stage-a").apply { mkdirs() }

                val task = project.tasks.register("buildShared", KNodeBuildNativeSharedLibsTask::class.java).get().apply {
                    konanTarget.set("mingwX64")
                    lazyLoadModules.set(false)
                    optimized.set(false)
                    inputKlibs.from(klibCommon, klibFs)
                    outputSharedLibsDir.set(outShared)
                    stagingDirectories.set(listOf(stageA.absolutePath))
                }

                val plans = task.resolveBuildPlans()
                expect(plans.any { it.stem == "klib" }).toBe(true)
                expect(plans.any { it.stem == "knode" }).toBe(true)
                expect(plans.any { it.stem == "knode-mod-fs" }).toBe(true)

                val directLibs = task.resolveConsumerDirectLinkLibraries(plans)
                expect(directLibs.map { it.name }).toContain("klib.dll.a")
                expect(directLibs.map { it.name }).toContain("knode.dll.a")
                expect(directLibs.map { it.name }).toContain("knode-mod-fs.dll.a")

                // Populate outShared and stale artifacts in stageA, then sync
                File(outShared, "klib.dll").writeText("new-klib")
                File(outShared, "knode.dll").writeText("new-core")
                File(outShared, "knode-mod-fs.dll").writeText("new-fs")
                File(stageA, "knode-mod-vm.dll").writeText("stale-vm")
                File(stageA, "knode.dll.a").writeText("stale-implib")
                File(stageA, "user-asset.txt").writeText("keep-me")

                task.syncStagedSharedLibraries(
                    plans = plans,
                    sourceDir = outShared,
                    destPaths = listOf(stageA.absolutePath),
                    isWin = true,
                    isMac = false
                )

                expect(File(stageA, "klib.dll").readText()).toBe("new-klib")
                expect(File(stageA, "knode.dll").readText()).toBe("new-core")
                expect(File(stageA, "knode-mod-fs.dll").readText()).toBe("new-fs")
                expect(File(stageA, "knode-mod-vm.dll").exists()).toBe(false)
                expect(File(stageA, "knode.dll.a").exists()).toBe(false)
                expect(File(stageA, "user-asset.txt").readText()).toBe("keep-me")

                expect(KNodeBuildNativeSharedLibsTask.isManagedSharedLibraryFileName("libklib.so")).toBe(true)
                expect(KNodeBuildNativeSharedLibsTask.isManagedSharedLibraryFileName("libklib.dylib")).toBe(true)
                expect(KNodeBuildNativeSharedLibsTask.isManagedSharedLibraryFileName("klib.dll")).toBe(true)
                expect(KNodeBuildNativeSharedLibsTask.isManagedSharedLibraryFileName("libknode-mod-fs.so")).toBe(true)
                expect(KNodeBuildNativeSharedLibsTask.isManagedSharedLibraryFileName("libknode.dylib")).toBe(true)
                expect(KNodeBuildNativeSharedLibsTask.isManagedSharedLibraryFileName("knode.dll")).toBe(true)
                expect(KNodeBuildNativeSharedLibsTask.isManagedSharedLibraryFileName("other.dll")).toBe(false)

                val badTargetTask = project.tasks.register("badShared", KNodeBuildNativeSharedLibsTask::class.java).get().apply {
                    konanTarget.set("iosArm64")
                    lazyLoadModules.set(false)
                    optimized.set(false)
                    outputSharedLibsDir.set(outShared)
                }
                expect { badTargetTask.buildSharedLibraries() }.toThrow(GradleException::class)
            } finally {
                tmpDir.deleteRecursively()
            }
        }

        it("copies directories cleanly and deletes target paths via KNodeSymlinkPreservingCopy") {
            val tmpDir = Files.createTempDirectory("knode-copy-test-").toFile()
            try {
                val srcDir = File(tmpDir, "src").apply {
                    File(this, "sub").mkdirs()
                    File(this, "sub/bin.so").writeText("so-data")
                }
                val dstDir = File(tmpDir, "dst")
                KNodeSymlinkPreservingCopy.copyEntryPreservingSymlinks(
                    src = srcDir,
                    dst = dstDir,
                    sourceRoot = srcDir,
                    setExecutableOnBinaries = true
                )
                expect(File(dstDir, "sub/bin.so").readText()).toBe("so-data")
                KNodeSymlinkPreservingCopy.deletePathNoFollow(dstDir.toPath())
                expect(dstDir.exists()).toBe(false)
                // Deleting an absent path is safe no-op
                KNodeSymlinkPreservingCopy.deletePathNoFollow(dstDir.toPath())
            } finally {
                tmpDir.deleteRecursively()
            }
        }
    }

    describe("KNodeBuiltinExtensionsContributor and KNodeExtensionContributorRegistry") {
        it("resolves built-in module dependencies across all extension families and custom contributors") {
            val contrib = KNodeBuiltinExtensionsContributor()
            val ctx = KNodeExtensionBuildContext(
                projectRootDir = File("."),
                projectName = "app",
                appId = "com.example.app",
                appName = "App",
                appVersion = "1.0.0",
                baseName = "app",
                generatedPackageName = "com.example.app.generated",
                enabledExtensionModulePaths = setOf(
                    KNodeExtensionsConfig.MODULE_WEBSOCKETS_CLIENT,
                    KNodeExtensionsConfig.MODULE_SOCKETIO_CLIENT,
                    KNodeExtensionsConfig.MODULE_SOCKETIO_SERVER,
                    KNodeExtensionsConfig.MODULE_FTP_CLIENT,
                    KNodeExtensionsConfig.MODULE_MAIL_SMTP,
                    KNodeExtensionsConfig.MODULE_MYSQL
                ),
                enabledTargetScopes = setOf(KNodeTargetScope.JVM, KNodeTargetScope.LINUX)
            )

            expect(contrib.isEnabled(ctx)).toBe(true)
            val required = contrib.requiredBuiltinModules(ctx)
            expect(required).toContain("net")
            expect(required).toContain("tls")
            expect(required).toContain("http")
            expect(required).toContain("https")
            expect(required).toContain("url")
            expect(required).toContain("fs")
            expect(required).toContain("crypto")
            expect(required).toContain("zlib")

            val extraDeps = contrib.additionalGradleDependencies(KNodeTargetScope.JVM, ctx)
            expect(extraDeps).toContain(KNodeExtensionsConfig.MODULE_WEBSOCKETS_CLIENT)
            expect(extraDeps).toContain(KNodeExtensionsConfig.MODULE_WEBSOCKETS_SERVER)

            val customId = "test-custom-spi-contrib"
            val custom = object : KNodeExtensionContributor {
                override val id: String = customId
                override val triggerModulePaths: Set<String> = setOf(":extensions:custom")
                override fun requiredBuiltinModules(context: KNodeExtensionBuildContext) = listOf("timers")
                override fun providerInstallerCalls(scope: KNodeTargetScope, context: KNodeExtensionBuildContext) =
                    listOf("CustomExt.register()")
                override fun generateSources(scope: KNodeTargetScope, context: KNodeExtensionBuildContext) =
                    listOf(KNodeGeneratedSource("com/example/CustomGen.kt", "package com.example\nobject CustomGen"))
            }
            KNodeExtensionContributorRegistry.register(custom)
            try {
                val customCtx = KNodeExtensionBuildContext(
                    projectRootDir = ctx.projectRootDir,
                    projectName = ctx.projectName,
                    appId = ctx.appId,
                    appName = ctx.appName,
                    appVersion = ctx.appVersion,
                    baseName = ctx.baseName,
                    generatedPackageName = ctx.generatedPackageName,
                    enabledExtensionModulePaths = ctx.enabledExtensionModulePaths,
                    customExtensionModulePaths = setOf(":extensions:custom"),
                    enabledTargetScopes = ctx.enabledTargetScopes
                )
                expect(KNodeExtensionContributorRegistry.collectRequiredBuiltinModules(customCtx)).toContain("timers")
                expect(KNodeExtensionContributorRegistry.collectProviderInstallerCalls(KNodeTargetScope.JVM, customCtx))
                    .toContain("CustomExt.register()")
                val genSources = KNodeExtensionContributorRegistry.collectGeneratedSources(KNodeTargetScope.JVM, customCtx)
                expect(genSources.any { it.relativePath == "com/example/CustomGen.kt" }).toBe(true)

                // Verify daemon/aitooling/fetchcache/nulllogger/webrtc builtin contributor rules
                val phase0Ctx = KNodeExtensionBuildContext(
                    projectRootDir = ctx.projectRootDir,
                    projectName = ctx.projectName,
                    appId = ctx.appId,
                    appName = ctx.appName,
                    appVersion = ctx.appVersion,
                    baseName = ctx.baseName,
                    generatedPackageName = ctx.generatedPackageName,
                    enabledExtensionModulePaths = setOf(
                        KNodeExtensionsConfig.MODULE_WEBRTC,
                        KNodeExtensionsConfig.MODULE_GAMEPAD,
                        KNodeExtensionsConfig.MODULE_NULLLOGGER,
                        KNodeExtensionsConfig.MODULE_FETCHCACHE,
                        KNodeExtensionsConfig.MODULE_AITOOLING_COMMON,
                        KNodeExtensionsConfig.MODULE_AITOOLING_COPILOT,
                        KNodeExtensionsConfig.MODULE_DAEMON
                    ),
                    enabledTargetScopes = setOf(KNodeTargetScope.JVM, KNodeTargetScope.WEB)
                )
                val aiContrib = com.nexustools.knode.gradle.spi.KNodeAiToolingExtensionContributor()
                val aiCalls = aiContrib.providerInstallerCalls(KNodeTargetScope.JVM, phase0Ctx)
                expect(aiCalls).toContain("com.nexustools.knode.aitooling.copilot.CopilotAiProviderPlugin.register()")
                expect(aiCalls).not.toContain("com.nexustools.knode.aitooling.openai.OpenAiProviderPlugin.register()")
                val phase0Mods = contrib.requiredBuiltinModules(phase0Ctx)
                expect(phase0Mods).toContain("dgram")
                expect(phase0Mods).toContain("fetch")
                expect(phase0Mods).toContain("tty")
                expect(phase0Mods).toContain("util")
                expect(phase0Mods).toContain("stream")
                expect(phase0Mods).toContain("fs")
                expect(phase0Mods).toContain("path")
                expect(phase0Mods).toContain("os")
                expect(phase0Mods).toContain("crypto")
                expect(phase0Mods).toContain("http")
                expect(phase0Mods).toContain("https")
                expect(phase0Mods).toContain("url")
                expect(phase0Mods).not.toContain("child-process")
                val daemonWebDeps = contrib.additionalGradleDependencies(KNodeTargetScope.WEB, phase0Ctx)
                expect(daemonWebDeps).toContain(KNodeExtensionsConfig.MODULE_BINARY_CODECS)
                expect(daemonWebDeps).toContain(KNodeExtensionsConfig.MODULE_NULLLOGGER)
                expect(daemonWebDeps).toContain(KNodeExtensionsConfig.MODULE_SCHEMA)
                expect(daemonWebDeps).not.toContain(KNodeExtensionsConfig.MODULE_IPC)
                val daemonJvmDeps = contrib.additionalGradleDependencies(KNodeTargetScope.JVM, phase0Ctx)
                expect(daemonJvmDeps).toContain(KNodeExtensionsConfig.MODULE_BINARY_CODECS)
                expect(daemonJvmDeps).toContain(KNodeExtensionsConfig.MODULE_NULLLOGGER)
                expect(daemonJvmDeps).toContain(KNodeExtensionsConfig.MODULE_SCHEMA)
                expect(daemonJvmDeps).toContain(KNodeExtensionsConfig.MODULE_IPC)

                // Verify KNodeGradlePlugin + KNodeGeneratedBootstrapTask + KNodeMultiplatformConfigurator SPI wiring
                val spiDir = Files.createTempDirectory("knode-spi-wire-").toFile()
                try {
                    val proj = ProjectBuilder.builder().withName("spiWire").withProjectDir(spiDir).build()
                    proj.plugins.apply("org.jetbrains.kotlin.multiplatform")
                    proj.plugins.apply(KNodeGradlePlugin::class.java)
                    val knodeExt = proj.extensions.getByType(KNodeExtension::class.java)
                    knodeExt.apply {
                        app {
                            appId = "com.example.spi"
                            appName = "SpiWire"
                            baseName = "spiwire"
                        }
                        backends {
                            jvm()
                            web()
                        }
                        extensions {
                            custom(":extensions:custom")
                        }
                    }
                    val depContributor = object : KNodeExtensionContributor {
                        override val id: String = "test-spi-wiring"
                        override val triggerModulePaths: Set<String> = setOf(":extensions:custom")
                        override fun additionalGradleDependencies(
                            scope: KNodeTargetScope,
                            context: KNodeExtensionBuildContext
                        ): List<String> = when (scope) {
                            KNodeTargetScope.WEB -> listOf("com.example:spi-common:1.0.0")
                            KNodeTargetScope.SYSTEM_COMMON -> listOf("com.example:spi-system:1.0.0")
                            else -> emptyList()
                        }
                        override fun generateSources(
                            scope: KNodeTargetScope,
                            context: KNodeExtensionBuildContext
                        ): List<KNodeGeneratedSource> = listOf(
                            KNodeGeneratedSource("com/example/spi/Generated_${scope.id}.kt", "package com.example.spi\nval tag_${scope.id} = \"ok\"\n")
                        )
                    }
                    KNodeExtensionContributorRegistry.register(depContributor)
                    try {
                        (proj as org.gradle.api.internal.project.ProjectInternal).evaluate()
                        val commonDeps = proj.configurations.getByName("commonMainImplementation").dependencies.map {
                            "${it.group}:${it.name}:${it.version}"
                        }
                        val jvmDeps = proj.configurations.getByName("jvmMainImplementation").dependencies.map {
                            "${it.group}:${it.name}:${it.version}"
                        }
                        expect(commonDeps).toContain("com.example:spi-common:1.0.0")
                        expect(jvmDeps).toContain("com.example:spi-system:1.0.0")
                        expect(jvmDeps).not.toContain("com.example:spi-common:1.0.0")

                        val bootstrapTask = proj.tasks.getByName(KNodeGradlePlugin.TASK_GENERATE_BOOTSTRAP) as KNodeGeneratedBootstrapTask
                        bootstrapTask.generateBootstraps()
                        val outDir = bootstrapTask.outputDir.get().asFile
                        val jvmGen = File(outDir, "jvm/com/example/spi/Generated_jvm.kt")
                        val webGen = File(outDir, "web/com/example/spi/Generated_web.kt")
                        expect(jvmGen.isFile).toBe(true)
                        expect(webGen.isFile).toBe(true)
                        expect(jvmGen.readText()).toContain("val tag_jvm = \"ok\"")
                    } finally {
                        KNodeExtensionContributorRegistry.unregister("test-spi-wiring")
                    }
                } finally {
                    spiDir.deleteRecursively()
                }
            } finally {
                KNodeExtensionContributorRegistry.unregister(customId)
            }
        }
    }

    describe("KNodeTargetScope, KNodeBuiltinModuleDescriptor, and KNodeKlibManifestInfo") {
        it("encompasses scopes accurately and reads klib manifests from directories and archives") {
            expect(KNodeTargetScope.COMMON.encompasses(KNodeTargetScope.ANDROID)).toBe(true)
            expect(KNodeTargetScope.SYSTEM_COMMON.encompasses(KNodeTargetScope.WEB)).toBe(false)
            expect(KNodeTargetScope.SYSTEM_COMMON.encompasses(KNodeTargetScope.NODEJS)).toBe(true)
            expect(KNodeTargetScope.NATIVE_DESKTOP_COMMON.encompasses(KNodeTargetScope.WINDOWS)).toBe(true)
            expect(KNodeTargetScope.APPLE_COMMON.encompasses(KNodeTargetScope.IOS)).toBe(true)
            expect(KNodeTargetScope.parse("windows")).toBe(KNodeTargetScope.WINDOWS)
            expect { KNodeTargetScope.parse("nonexistent") }.toThrow(IllegalArgumentException::class)

            expect(KNodeBuiltinModuleDescriptor.requireByName("node:stream/web"))
                .toBe(KNodeBuiltinModuleDescriptor.WEBSTREAMS)
            expect { KNodeBuiltinModuleDescriptor.requireByName("bad_mod") }.toThrow(IllegalArgumentException::class)

            val tmpDir = Files.createTempDirectory("knode-klib-info-").toFile()
            try {
                val klibZip = File(tmpDir, "mod.klib")
                ZipOutputStream(klibZip.outputStream().buffered()).use { zos ->
                    zos.putNextEntry(ZipEntry("default/manifest"))
                    zos.write("unique_name=com.example:zipmod\nshort_name=zipmod\n".toByteArray())
                    zos.closeEntry()
                }
                val info = KNodeKlibManifestInfo.readFrom(klibZip)
                expect(info.uniqueName).toBe("com.example:zipmod")
                expect(info.libraryShortName).toBe("zipmod")

                expect { KNodeKlibManifestInfo.readFrom(File(tmpDir, "missing.klib")) }.toThrow(GradleException::class)
                expect(KNodeKlibManifestInfo.readOrNull(File(tmpDir, "plain.txt"))).toBeNull()
            } finally {
                tmpDir.deleteRecursively()
            }
        }
    }
}
