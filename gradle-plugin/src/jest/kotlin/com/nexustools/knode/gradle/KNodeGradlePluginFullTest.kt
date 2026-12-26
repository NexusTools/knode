package com.nexustools.knode.gradle

import com.nexustools.knode.gradle.settings.KNodeSettingsPlugin
import com.nexustools.knode.gradle.spi.KNodeExtensionBuildContext
import com.nexustools.knode.gradle.spi.KNodeExtensionContributor
import com.nexustools.knode.gradle.spi.KNodeExtensionContributorRegistry
import com.nexustools.knode.gradle.spi.KNodeNodeJsExtensionContribution
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jest.gradle.KJestExtension
import com.nexustools.knode.jest.gradle.KJestGradlePlugin
import com.nexustools.knode.jest.gradle.KJestSourceVerificationTask
import org.gradle.api.GradleException
import org.gradle.api.initialization.ProjectDescriptor
import org.gradle.api.initialization.Settings
import org.gradle.api.internal.project.ProjectInternal
import org.gradle.api.invocation.Gradle
import org.gradle.testfixtures.ProjectBuilder
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files

@JestSuite
val kNodeGradlePluginFullSuite = jestSuite("KNodeGradlePluginFull") {
    describe("KNodeGradlePlugin full multiplatform wiring and verification") {
        it("configures targets, dependencies, bootstrap generation, native shared lib tasks, and jest verification") {
            val tmpDir = Files.createTempDirectory("knode-gp-full-").toFile()
            try {
                val srcTestDir = File(tmpDir, "src/commonJest/kotlin/demo").apply { mkdirs() }
                File(srcTestDir, "GoodSpec.kt").writeText(
                    """
                    package demo
                    import com.nexustools.knode.jest.dsl.jestSuite
                    val goodSuite = jestSuite("good") { it("works") { val sum = 2 + 2; expect(sum).toBe(4) } }
                    """.trimIndent()
                )

                val project = ProjectBuilder.builder().withName("demoApp").withProjectDir(tmpDir).build()
                project.plugins.apply("org.jetbrains.kotlin.multiplatform")
                project.plugins.apply(KNodeGradlePlugin::class.java)

                val ext = project.extensions.getByType(KNodeExtension::class.java)
                ext.apply {
                    app {
                        appId = "com.example.demo"
                        appName = "DemoApp"
                        appVersion = "2.0.0"
                        baseName = "demo-app"
                        entryPoint = "demo.main"
                    }
                    backends {
                        jvm()
                        windows()
                        linux()
                        macos()
                        web()
                        nodejs()
                        ios()
                    }
                    modules {
                        fs()
                        http()
                    }
                    extensions {
                        ipc()
                        websocketsClient()
                    }
                    testing {
                        enabled = true
                        forbidLegacyJUnit = true
                        enforceAntiCheat = true
                        allowLegacyTestSourceSets = true
                    }
                    sourceSets {
                        named("commonMain") {
                            dependencies {
                                add("commonMainImplementation", "org.example:custom-extra:1.0")
                            }
                        }
                        commonJest {
                            dependencies {
                                add("commonJestImplementation", "org.example:jest-extra:1.0")
                            }
                        }
                    }
                    nativeLibrary {
                        name = "custom"
                        linkerOpts.add("-lcustom")
                        targetScopes.add("mingw")
                    }
                }

                (project as ProjectInternal).evaluate()
                expect(KNodeTestingConfig().allowLegacyTestSourceSets).toBe(false)

                val kmp = project.extensions.getByType(KotlinMultiplatformExtension::class.java)
                val targetNames = kmp.targets.names
                expect(targetNames).toContain("jvm")
                expect(targetNames).toContain("mingwX64")
                expect(targetNames).toContain("linuxX64")
                expect(targetNames).toContain("macosArm64")
                expect(targetNames).toContain("jsWeb")
                expect(targetNames).toContain("wasmJsWeb")
                expect(targetNames).toContain("jsNode")
                expect(targetNames).toContain("wasmJsNode")
                expect(targetNames).toContain("iosArm64")
                val commonMainDeps = project.configurations.getByName("commonMainImplementation").dependencies.map {
                    "${it.group}:${it.name}:${it.version}"
                }
                expect(commonMainDeps).toContain("org.example:custom-extra:1.0")
                val commonJestDeps = project.configurations.getByName("commonJestImplementation").dependencies.map {
                    "${it.group}:${it.name}:${it.version}"
                }
                expect(commonJestDeps).toContain("org.example:jest-extra:1.0")
                expect(kmp.sourceSets.findByName("nativeMain")).toBeNotNull()
                expect(kmp.sourceSets.findByName("appleMain")).toBeNotNull()
                expect(kmp.sourceSets.findByName("commonJest")).toBeNotNull()
                expect(kmp.sourceSets.findByName("nativeJest")).toBeNotNull()
                expect(kmp.sourceSets.findByName("appleJest")).toBeNotNull()
                for (target in kmp.targets) {
                    if (target.name == "metadata") continue
                    expect(target.compilations.findByName("jest")).toBeNotNull()
                    expect(target.compilations.findByName("kjestTest")).toBeNull()
                }
                val compileJestJvm = project.tasks.findByName("compileJestKotlinJvm")
                if (compileJestJvm != null) {
                    val hasBootstrapDep = compileJestJvm.taskDependencies.getDependencies(compileJestJvm)
                        .any { it.name == KNodeGradlePlugin.TASK_GENERATE_BOOTSTRAP }
                    expect(hasBootstrapDep).toBe(true)
                }

                val bootstrapTask = project.tasks.getByName(KNodeGradlePlugin.TASK_GENERATE_BOOTSTRAP) as KNodeGeneratedBootstrapTask
                bootstrapTask.generateBootstraps()

                val generatedRoot = bootstrapTask.outputDir.get().asFile
                val winBootstrap = File(generatedRoot, "windows/com/example/demo/generated/KNodeGeneratedBootstrap.kt")
                val jvmBootstrap = File(generatedRoot, "jvm/com/example/demo/generated/KNodeGeneratedBootstrap.kt")
                val webBootstrap = File(generatedRoot, "web/com/example/demo/generated/KNodeGeneratedBootstrap.kt")
                expect(winBootstrap.isFile).toBe(true)
                expect(jvmBootstrap.isFile).toBe(true)
                expect(webBootstrap.isFile).toBe(true)
                expect(winBootstrap.readText()).toContain("KNodeFsModuleProvider")
                expect(winBootstrap.readText()).toContain("KNodeHttpModuleProvider")

                expect(project.tasks.findByName("buildKNodeNativeSharedLibsMingwX64")).toBeNotNull()
                expect(project.tasks.findByName("buildKNodeNativeSharedLibsLinuxX64")).toBeNotNull()
                expect(project.tasks.findByName("buildKNodeNativeSharedLibsMacosArm64")).toBeNotNull()

                expect(project.plugins.findPlugin(KJestGradlePlugin::class.java)).toBeNotNull()
                expect(project.extensions.getByType(KJestExtension::class.java).taskPrefix.get()).toBe("jest")
                expect(project.tasks.findByName("jest")).toBeNotNull()
                expect(project.tasks.findByName("jestJvm")).toBeNotNull()
                expect(project.tasks.findByName("jestWindowsX64")).toBeNotNull()
                expect(project.tasks.findByName("jestLinuxX64")).toBeNotNull()
                expect(project.tasks.findByName("jestMacosArm64")).toBeNotNull()
                expect(project.tasks.findByName("jestIosArm64")).toBeNotNull()
                expect(project.tasks.findByName("jestNodeJs")).toBeNotNull()
                expect(project.tasks.findByName("jestWebJs")).toBeNotNull()
                expect(project.tasks.findByName("kjestTest")).toBeNull()
                expect(project.tasks.findByName("kjestJvmTest")).toBeNull()
                expect(project.tasks.getByName("jvmTest").enabled).toBe(false)
                expect(project.tasks.getByName("jvmTest").group).toBeNull()

                val verifyTask = project.tasks.getByName(KNodeGradlePlugin.TASK_CHECK_NO_JUNIT)
                expect(verifyTask is KJestSourceVerificationTask).toBe(true)
                verifyTask.actions.forEach { it.execute(verifyTask) }

                // Legacy JUnit import fails verifyKNodeJestOnlyTests
                File(srcTestDir, "BadJunitTest.kt").writeText("package demo\nimport org.junit.Test\nclass BadJunitTest")
                var junitErr: GradleException? = null
                try {
                    verifyTask.actions.forEach { it.execute(verifyTask) }
                } catch (e: GradleException) {
                    junitErr = e
                }
                expect(junitErr).toBeNotNull()
                expect(junitErr?.message).toContain("Legacy JUnit")

                // Anti-cheat catches tautology / skipped test inside commonJest
                File(srcTestDir, "BadJunitTest.kt").delete()
                val srcJestDir = File(tmpDir, "src/commonJest/kotlin/demo").apply { mkdirs() }
                File(srcJestDir, "CheatSpec.kt").writeText("package demo\nval c = jestSuite(\"c\") { it.skip(\"s\") {} }")
                var cheatErr: GradleException? = null
                try {
                    verifyTask.actions.forEach { it.execute(verifyTask) }
                } catch (e: GradleException) {
                    cheatErr = e
                }
                expect(cheatErr).toBeNotNull()
                expect(cheatErr?.message).toContain("Forbidden skipped test")
            } finally {
                tmpDir.deleteRecursively()
            }
        }

        it("resolves in-reactor subprojects and rejects invalid module paths") {
            val root = ProjectBuilder.builder().withName("knode").build()
            val commonChild = ProjectBuilder.builder().withName("common").withParent(root).build()
            val configurator = KNodeMultiplatformConfigurator()

            val resolvedCommon = configurator.resolveModuleDependency(root, ":common")
            expect(resolvedCommon is org.gradle.api.Project).toBe(true)
            expect((resolvedCommon as org.gradle.api.Project).path).toBe(":common")
            expect(configurator.resolveModuleDependency(root, "com.example:lib:1.0")).toBe("com.example:lib:1.0")

            val consumerRoot = ProjectBuilder.builder().withName("krelay").build()
            consumerRoot.group = "com.nexustools.krelay"
            val consumerCommon = ProjectBuilder.builder().withName("common").withParent(consumerRoot).build()
            consumerCommon.group = "com.nexustools.krelay"
            expect(configurator.resolveModuleDependency(consumerRoot, ":common"))
                .toBe("com.nexustools.knode:common:${KNodeExtension.DEFAULT_KNODE_VERSION}")
            expect(configurator.resolveModuleDependency(consumerCommon, ":common"))
                .toBe("com.nexustools.knode:common:${KNodeExtension.DEFAULT_KNODE_VERSION}")

            var badErr: GradleException? = null
            try {
                configurator.resolveModuleDependency(root, "::")
            } catch (e: GradleException) {
                badErr = e
            }
            expect(badErr).toBeNotNull()
        }
    }

    describe("KNodeSettingsPlugin composite guard and Android companion synthesis") {
        it("skips synthesis in composite child builds and synthesizes wrapper in root builds") {
            val tmpDir = Files.createTempDirectory("knode-settings-test-").toFile()
            try {
                File(tmpDir, "gradle.properties").writeText(
                    """
                    knode.android.companion.enabled=true
                    knode.android.companion.appId=com.example.companion
                    knode.android.companion.appName=CompanionDemo
                    knode.android.companion.minSdk=26
                    knode.android.companion.compileSdk=36
                    knode.android.companion.targetSdk=36
                    knode.android.companion.targetProject=:app
                    """.trimIndent()
                )

                val includedPaths = mutableListOf<String>()
                val descriptors = mutableMapOf<String, ProjectDescriptor>()

                fun createMockGradle(parent: Gradle?): Gradle =
                    Proxy.newProxyInstance(
                        Gradle::class.java.classLoader,
                        arrayOf(Gradle::class.java)
                    ) { _, method, _ ->
                        when (method.name) {
                            "getParent" -> parent
                            else -> null
                        }
                    } as Gradle

                fun createMockDescriptor(name: String): ProjectDescriptor {
                    var dir = tmpDir
                    return Proxy.newProxyInstance(
                        ProjectDescriptor::class.java.classLoader,
                        arrayOf(ProjectDescriptor::class.java)
                    ) { _, method, args ->
                        when (method.name) {
                            "getName" -> name
                            "getProjectDir" -> dir
                            "setProjectDir" -> {
                                dir = args[0] as File
                                null
                            }
                            else -> null
                        }
                    } as ProjectDescriptor
                }

                fun createMockSettings(gradleObj: Gradle): Settings {
                    val rootDesc = createMockDescriptor("demoRoot")
                    return Proxy.newProxyInstance(
                        Settings::class.java.classLoader,
                        arrayOf(Settings::class.java)
                    ) { _, method, args ->
                        when (method.name) {
                            "getGradle" -> gradleObj
                            "getRootDir" -> tmpDir
                            "getRootProject" -> rootDesc
                            "include" -> {
                                val paths = args[0] as Array<*>
                                paths.forEach { p ->
                                    val s = p.toString()
                                    includedPaths.add(s)
                                    descriptors[s] = createMockDescriptor(s.trimStart(':'))
                                }
                                null
                            }
                            "project" -> descriptors[args[0].toString()]
                            else -> null
                        }
                    } as Settings
                }

                val plugin = KNodeSettingsPlugin()

                // Composite child build must be skipped
                val parentGradle = createMockGradle(null)
                val childGradle = createMockGradle(parentGradle)
                expect(plugin.isCompositeChildBuild(childGradle)).toBe(true)
                plugin.apply(createMockSettings(childGradle))
                expect(includedPaths).toHaveLength(0)

                // Root build synthesizes companion module
                expect(plugin.isCompositeChildBuild(parentGradle)).toBe(false)
                plugin.apply(createMockSettings(parentGradle))
                expect(includedPaths).toEqual(listOf(":androidApp"))

                val companionDir = File(tmpDir, ".knode/androidApp")
                val buildKts = File(companionDir, "build.gradle.kts")
                val manifest = File(companionDir, "src/main/AndroidManifest.xml")
                expect(buildKts.isFile).toBe(true)
                expect(manifest.isFile).toBe(true)
                expect(buildKts.readText()).toContain("applicationId = \"com.example.companion\"")
                expect(buildKts.readText()).toContain("implementation(project(\":app\"))")
                expect(manifest.readText()).toContain("android:label=\"CompanionDemo\"")
            } finally {
                tmpDir.deleteRecursively()
            }
        }
    }

    describe("KNodeExtension.npmPackage and NodeJS SPI contributions") {
        it("configures npmPackage DSL and delegates to KNodeNpmPackageConfigurator with SPI contributions") {
            val tmpDir = Files.createTempDirectory("knode-gp-npm-").toFile()
            val customContribId = "test-nodejs-npm-contrib"
            try {
                val testContributor = object : KNodeExtensionContributor {
                    override val id: String = customContribId
                    override val triggerModulePaths: Set<String> = setOf(":extensions:opc")
                    override fun contributeNodeJs(context: KNodeExtensionBuildContext): KNodeNodeJsExtensionContribution =
                        KNodeNodeJsExtensionContribution(
                            npmDependencies = mapOf("@nexustools/binarycodecs" to "0.1.0"),
                            bootstrapPreloadModules = listOf("zlib", "com.example.preloadOpc()")
                        )
                }
                KNodeExtensionContributorRegistry.register(testContributor)

                val project = ProjectBuilder.builder().withName("opcPkg").withProjectDir(tmpDir).build()
                project.plugins.apply("org.jetbrains.kotlin.multiplatform")
                project.plugins.apply(KNodeGradlePlugin::class.java)

                val ext = project.extensions.getByType(KNodeExtension::class.java)
                ext.apply {
                    backends {
                        nodejs()
                    }
                    extensions {
                        opc()
                    }
                    npmPackage {
                        packageName = "@nexustools/opc"
                        packageVersion = "0.1.0"
                        moduleFormat = ESM
                    }
                }

                (project as ProjectInternal).evaluate()

                expect(ext.npmPackage.packageName).toBe("@nexustools/opc")
                expect(ext.npmPackage.dependencies["@nexustools/binarycodecs"]).toBe("0.1.0")
                expect(ext.npmPackage.requiredNodeBuiltins).toContain("zlib")
                expect(ext.npmPackage.bootstrapPreloadCalls).toContain("com.example.preloadOpc()")
                expect(project.tasks.findByName("generateKNodeNpmBootstrap")).toBeNotNull()
                expect(project.tasks.findByName("generateNpmDtsEntry")).toBeNotNull()
                expect(project.tasks.findByName("packageNpmModule")).toBeNotNull()
                expect(project.tasks.findByName("verifyNpmPackage")).toBeNotNull()
                expect(project.tasks.findByName("packNpmModule")).toBeNotNull()
                expect(project.tasks.findByName("publishNpmModule")).toBeNotNull()
            } finally {
                KNodeExtensionContributorRegistry.unregister(customContribId)
                tmpDir.deleteRecursively()
            }
        }
    }
}
