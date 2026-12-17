package com.nexustools.knode.jest.gradle

import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.assertContains
import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.assertEquals
import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.assertFalse
import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.assertNotNull
import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.assertNull
import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.assertTrue
import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.test
import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.withTempDir
import org.gradle.api.artifacts.Configuration
import org.gradle.api.internal.project.ProjectInternal
import org.gradle.testfixtures.ProjectBuilder
import org.gradle.testing.jacoco.plugins.JacocoPlugin
import org.gradle.testing.jacoco.plugins.JacocoPluginExtension
import org.gradle.testing.jacoco.tasks.JacocoReport
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import java.io.File

object KJestGradlePluginTest {
    fun runAll() {
        println("[KJestGradlePluginTest]")

        test("configures default KJestExtension conventions and registers canonical jest aggregate") {
            withTempDir { dir ->
                val project = ProjectBuilder.builder().withProjectDir(dir).build()
                project.plugins.apply(KJestGradlePlugin::class.java)

                val ext = project.extensions.getByType(KJestExtension::class.java)
                assertEquals(true, ext.enabled.get())
                assertEquals("jest", ext.taskPrefix.get())
                assertEquals(true, ext.autoDiscoverSuites.get())
                assertEquals(false, ext.updateSnapshots.get())
                assertEquals(0, ext.bail.get())
                assertEquals(false, ext.verbose.get())
                assertEquals(false, ext.teamcity.get())
                assertEquals(false, ext.jsonReport.get())
                assertEquals(false, ext.htmlReport.get())
                assertEquals(true, ext.junitXmlEnabled.get())
                assertEquals(true, ext.forbidLegacyJUnit.get())
                assertEquals(false, ext.runInBand.get())
                assertEquals(4, ext.maxWorkers.get())
                assertEquals(5000L, ext.timeoutMs.get())
                assertEquals(120L, ext.taskTimeoutSeconds.get())
                assertEquals(false, ext.coverage.get())
                assertEquals("jest", ext.sourceSetTreeName.get())
                assertEquals(false, ext.allowLegacyTestSourceSets.get())
                assertEquals(true, ext.autoCreateCompilationTree.get())
                assertEquals(false, ext.allowSkipModifierSelfTests.get())
                assertEquals(emptyList<String>(), ext.allowedSourceSetTreeSuffixes.get())
                assertEquals(emptyList<String>(), ext.extraSuiteFactoryPatterns.get())
                assertEquals(true, ext.enforceAntiCheat.get())
                assertEquals(true, ext.autoAddJestCoreDependency.get())
                assertEquals(false, ext.nativeCoverage.get())
                assertEquals(false, ext.jsCoverage.get())

                (project as ProjectInternal).evaluate()

                val agg = project.tasks.findByName("jest")
                assertNotNull(agg)
                assertEquals("verification", agg?.group)
                val verifyTask = project.tasks.findByName(KJestGradlePlugin.TASK_VERIFY_JEST_ONLY_TESTS)
                assertNotNull(verifyTask)
                assertEquals("verification", verifyTask?.group)
                assertNull(project.tasks.findByName("kjestTest"))
            }
        }

        test("wires JVM-only Kotlin project with jestJvm, junitXmlOutputDir, disables legacy test, and configures JaCoCo") {
            withTempDir { dir ->
                val project = ProjectBuilder.builder().withProjectDir(dir).build()
                project.plugins.apply("org.jetbrains.kotlin.jvm")
                project.plugins.apply(KJestGradlePlugin::class.java)

                val ext = project.extensions.getByType(KJestExtension::class.java)
                ext.testNamePattern.set("my suite")
                ext.testPathPattern.set("MySpec")
                ext.updateSnapshots.set(true)
                ext.bail.set(2)
                ext.verbose.set(true)
                ext.jsonReport.set(true)
                ext.htmlReport.set(true)
                ext.runInBand.set(true)
                ext.maxWorkers.set(2)
                ext.timeoutMs.set(12_000L)
                ext.outputFile.set("build/reports/kjest.json")
                ext.snapshotDir.set("src/jest/__snapshots__")
                ext.teamcity.set(true)
                ext.coverage.set(true)

                (project as ProjectInternal).evaluate()

                val discoverTask = project.tasks.findByName("jestDiscoverJvm") as? KJestTestDiscoveryTask
                assertNotNull(discoverTask, "jestDiscoverJvm should be registered")

                val jvmExec = project.tasks.findByName("jestJvm") as? KJestExecTask
                assertNotNull(jvmExec, "jestJvm should be registered")
                assertEquals(KJestExecTask.MODE_JVM, jvmExec?.executionMode?.get())
                assertEquals(
                    "com.nexustools.knode.jest.generated.GeneratedKJestMainKt",
                    jvmExec?.bootstrapMainClass?.get()
                )
                assertEquals(true, jvmExec?.junitXmlEnabled?.get())
                assertEquals(
                    File(dir, "build/test-results/jestJvm").canonicalPath,
                    jvmExec?.junitXmlOutputDir?.get()?.asFile?.canonicalPath
                )

                val legacyTest = project.tasks.findByName("test")
                assertNotNull(legacyTest)
                assertFalse(legacyTest!!.enabled, "Legacy test task must be disabled")
                assertNull(legacyTest.group, "Legacy test task group must be hidden (null)")

                val args = jvmExec!!.cliArgs.get()
                assertEquals(
                    listOf(
                        "-t", "my suite",
                        "--testPathPattern", "MySpec",
                        "-u",
                        "--bail=2",
                        "--verbose",
                        "--json",
                        "--html",
                        "--runInBand",
                        "--maxWorkers", "2",
                        "--testTimeout", "12000",
                        "--outputFile", "build/reports/kjest.json",
                        "--snapshotDir", "src/jest/__snapshots__",
                        "--teamcity"
                    ),
                    args
                )

                assertTrue(project.plugins.hasPlugin(JacocoPlugin::class.java), "JacocoPlugin should be applied")
                assertEquals("0.8.16", project.extensions.getByType(JacocoPluginExtension::class.java).toolVersion)
                assertTrue(jvmExec.jacocoExecFile.isPresent, "jacocoExecFile should be configured")
                assertTrue(
                    jvmExec.jacocoAgentFiles.from.any { (it as? Configuration)?.name == "jacocoAgent" },
                    "jacocoAgentFiles should be wired to the jacocoAgent configuration"
                )
                val reportTask = project.tasks.findByName("jestCoverageReport") as? JacocoReport
                assertNotNull(reportTask, "jestCoverageReport should be registered when coverage is enabled")
                assertTrue(reportTask!!.reports.xml.required.get(), "XML report should be enabled")
                assertTrue(reportTask.reports.csv.required.get(), "CSV report should be enabled")
                assertFalse(reportTask.reports.html.required.get(), "HTML report should be disabled")
                assertTrue(
                    reportTask.executionData.files.contains(jvmExec.jacocoExecFile.get().asFile),
                    "jestCoverageReport executionData should include jestJvm.exec"
                )
            }
        }

        test("wires multiplatform canonical jest(Platform)(Arch)? tasks, disables legacy tasks, and respects gradle.properties") {
            withTempDir { dir ->
                File(dir, "gradle.properties").writeText(
                    """
                    kjest.filter=propFilter
                    kjest.testPathPattern=PropPath
                    kjest.updateSnapshots=true
                    kjest.bail=3
                    kjest.verbose=true
                    kjest.json=true
                    kjest.html=true
                    kjest.runInBand=true
                    kjest.maxWorkers=8
                    kjest.teamcity=true
                    kjestCoverage=true
                    """.trimIndent()
                )
                val project = ProjectBuilder.builder().withProjectDir(dir).build()
                project.plugins.apply("org.jetbrains.kotlin.multiplatform")
                project.plugins.apply(KJestGradlePlugin::class.java)

                val kmp = project.extensions.getByType(KotlinMultiplatformExtension::class.java)
                kmp.jvm()
                kmp.mingwX64()
                kmp.linuxX64()
                kmp.macosArm64()
                kmp.js {
                    nodejs()
                    browser()
                }
                @Suppress("OPT_IN_USAGE")
                kmp.wasmJs {
                    nodejs()
                    browser()
                }

                (project as ProjectInternal).evaluate()

                val expectedTasks = listOf(
                    "jest",
                    "jestDiscoverJvm", "jestJvm",
                    "jestDiscoverWindowsX64", "jestWindowsX64", "jestWindows",
                    "jestDiscoverLinuxX64", "jestLinuxX64", "jestLinux",
                    "jestDiscoverMacosArm64", "jestMacosArm64", "jestMacos",
                    "jestDiscoverJs", "jestNodeJs", "jestWebJs",
                    "jestDiscoverWasmJs", "jestNodeWasmJs", "jestWebWasmJs",
                    "jestNode", "jestWeb",
                    "jestCoverageReport",
                    "verifyKNodeJestOnlyTests",
                    "linkJestRunnerDebugExecutableMingwX64"
                )
                for (taskName in expectedTasks) {
                    assertNotNull(project.tasks.findByName(taskName), "Expected task $taskName to exist")
                }
                assertNull(project.tasks.findByName("linkKjestRunnerDebugExecutableMingwX64"))

                // Unused targets must NOT be registered
                assertNull(project.tasks.findByName("jestAndroid"))
                assertNull(project.tasks.findByName("jestIos"))
                assertNull(project.tasks.findByName("kjestJvmTest"))
                assertNull(project.tasks.findByName("kjestTest"))

                // Custom jest compilations must exist; kjestTest must NEVER be created
                for (target in kmp.targets) {
                    if (target.name == "metadata") continue
                    assertNotNull(target.compilations.findByName("jest"), "Target ${target.name} should have 'jest' compilation")
                    assertNull(target.compilations.findByName("kjestTest"), "Target ${target.name} must NOT have 'kjestTest' compilation")
                }

                // KotlinSourceSetTree("jest") hierarchy + nativeMain/appleMain preservation
                assertNotNull(kmp.sourceSets.findByName("commonJest"), "commonJest sourceSet should exist")
                assertNotNull(kmp.sourceSets.findByName("nativeJest"), "nativeJest sourceSet should exist")
                assertNotNull(kmp.sourceSets.findByName("nativeMain"), "nativeMain must be preserved")
                assertNotNull(kmp.sourceSets.findByName("macosArm64Main"), "macosArm64Main must be preserved")

                val commonJestDeps = project.configurations.getByName("commonJestImplementation").dependencies.map {
                    "${it.group}:${it.name}"
                }
                assertTrue(
                    commonJestDeps.contains("com.nexustools.knode.jest:core"),
                    "commonJestImplementation should include com.nexustools.knode.jest:core, got $commonJestDeps"
                )

                // Legacy KMP test tasks must be disabled and hidden
                for (legacyName in listOf("jvmTest", "mingwX64Test", "linuxX64Test", "macosArm64Test", "jsNodeTest", "jsBrowserTest", "wasmJsNodeTest", "wasmJsBrowserTest", "allTests")) {
                    val legacy = project.tasks.findByName(legacyName)
                    if (legacy != null) {
                        assertFalse(legacy.enabled, "$legacyName should be disabled")
                        assertNull(legacy.group, "$legacyName group should be null")
                    }
                }

                val jsNodeExec = project.tasks.getByName("jestNodeJs") as KJestExecTask
                assertEquals(KJestExecTask.MODE_NODE, jsNodeExec.executionMode.get())
                assertTrue(jsNodeExec.jsCoverageOutputDir.isPresent, "jsCoverageOutputDir should be set when coverage=true")
                val jsWebExec = project.tasks.getByName("jestWebJs") as KJestExecTask
                assertEquals(KJestExecTask.MODE_BROWSER, jsWebExec.executionMode.get())
                assertTrue(jsWebExec.jsCoverageOutputDir.isPresent, "jsCoverageOutputDir should be set on browser task when coverage=true")
                val linuxExec = project.tasks.getByName("jestLinuxX64") as KJestExecTask
                assertEquals(KJestExecTask.MODE_NATIVE, linuxExec.executionMode.get())
                assertTrue(linuxExec.nativeCoverageOutputDir.isPresent, "nativeCoverageOutputDir should be set when coverage=true")

                val args = jsNodeExec.cliArgs.get()
                assertContains(args.joinToString(" "), "-t propFilter")
                assertContains(args.joinToString(" "), "--testPathPattern PropPath")
                assertContains(args.joinToString(" "), "-u")
                assertContains(args.joinToString(" "), "--bail=3")
                assertContains(args.joinToString(" "), "--maxWorkers 8")
                assertContains(args.joinToString(" "), "--teamcity")
            }
        }

        test("supports taskPrefix override and enabled=false suppression") {
            withTempDir { dir ->
                val prefixedProject = ProjectBuilder.builder().withProjectDir(File(dir, "prefixed").apply { mkdirs() }).build()
                prefixedProject.plugins.apply("org.jetbrains.kotlin.jvm")
                prefixedProject.plugins.apply(KJestGradlePlugin::class.java)
                prefixedProject.extensions.getByType(KJestExtension::class.java).taskPrefix.set("jestElectricRunner")
                (prefixedProject as ProjectInternal).evaluate()

                assertNotNull(prefixedProject.tasks.findByName("jestElectricRunner"))
                assertNotNull(prefixedProject.tasks.findByName("jestElectricRunnerJvm"))
                assertNotNull(prefixedProject.tasks.findByName("jestElectricRunnerDiscoverJvm"))
                assertNull(prefixedProject.tasks.findByName("jest"))
                assertNull(prefixedProject.tasks.findByName("jestJvm"))

                val suppressedProject = ProjectBuilder.builder().withProjectDir(File(dir, "suppressed").apply { mkdirs() }).build()
                suppressedProject.plugins.apply("org.jetbrains.kotlin.jvm")
                suppressedProject.plugins.apply(KJestGradlePlugin::class.java)
                suppressedProject.extensions.getByType(KJestExtension::class.java).enabled.set(false)
                (suppressedProject as ProjectInternal).evaluate()

                assertNull(suppressedProject.tasks.findByName("jest"))
                assertNull(suppressedProject.tasks.findByName("jestJvm"))
                assertNotNull(suppressedProject.tasks.findByName("verifyKNodeJestOnlyTests"))
                assertFalse(suppressedProject.tasks.getByName("test").enabled)

                val noVerifyProject = ProjectBuilder.builder().withProjectDir(File(dir, "noVerify").apply { mkdirs() }).build()
                noVerifyProject.plugins.apply("org.jetbrains.kotlin.jvm")
                noVerifyProject.plugins.apply(KJestGradlePlugin::class.java)
                noVerifyProject.extensions.getByType(KJestExtension::class.java).forbidLegacyJUnit.set(false)
                (noVerifyProject as ProjectInternal).evaluate()
                assertNull(noVerifyProject.tasks.findByName("verifyKNodeJestOnlyTests"))
            }
        }

        test("preserves appleMain when macosArm64 + iosArm64 are enabled alongside jest hierarchy") {
            withTempDir { dir ->
                val project = ProjectBuilder.builder().withProjectDir(dir).build()
                project.plugins.apply("org.jetbrains.kotlin.multiplatform")
                project.plugins.apply(KJestGradlePlugin::class.java)

                val kmp = project.extensions.getByType(KotlinMultiplatformExtension::class.java)
                kmp.macosArm64()
                kmp.iosArm64()

                (project as ProjectInternal).evaluate()

                assertNotNull(kmp.sourceSets.findByName("appleMain"), "appleMain must be preserved")
                assertNotNull(kmp.sourceSets.findByName("nativeMain"), "nativeMain must be preserved")
                assertNotNull(kmp.sourceSets.findByName("appleJest"), "appleJest should be created")
                assertNotNull(kmp.sourceSets.findByName("nativeJest"), "nativeJest should be created")
                assertNotNull(kmp.sourceSets.findByName("commonJest"), "commonJest should be created")
                assertNull(kmp.targets.getByName("macosArm64").compilations.findByName("kjestTest"))
            }
        }

        test("does not register jestCoverageReport when coverage is disabled") {
            withTempDir { dir ->
                val project = ProjectBuilder.builder().withProjectDir(dir).build()
                project.plugins.apply("org.jetbrains.kotlin.jvm")
                project.plugins.apply(KJestGradlePlugin::class.java)
                (project as ProjectInternal).evaluate()

                assertNull(project.tasks.findByName("jestCoverageReport"))
                val jvmExec = project.tasks.getByName("jestJvm") as KJestExecTask
                assertFalse(jvmExec.jacocoExecFile.isPresent)
            }
        }

        test("allows sourceSets.maybeCreate for leaf jest source sets before evaluate in KGP 2.5") {
            withTempDir { dir ->
                val project = ProjectBuilder.builder().withProjectDir(dir).build()
                project.plugins.apply("org.jetbrains.kotlin.multiplatform")
                project.plugins.apply(KJestGradlePlugin::class.java)

                val kmp = project.extensions.getByType(KotlinMultiplatformExtension::class.java)
                val jvmTarget = kmp.jvm()
                val mingwTarget = kmp.mingwX64()

                val commonJest = kmp.sourceSets.maybeCreate("commonJest")
                val jvmJest = kmp.sourceSets.maybeCreate("jvmJest").apply {
                    dependsOn(commonJest)
                }
                val mingwX64Jest = kmp.sourceSets.maybeCreate("mingwX64Jest").apply {
                    dependsOn(commonJest)
                }

                (project as ProjectInternal).evaluate()

                assertTrue(
                    jvmTarget.compilations.getByName("jest").defaultSourceSet === jvmJest,
                    "jvmJest should resolve directly to jvm's jest compilation defaultSourceSet"
                )
                assertTrue(
                    mingwTarget.compilations.getByName("jest").defaultSourceSet === mingwX64Jest,
                    "mingwX64Jest should resolve directly to mingwX64's jest compilation defaultSourceSet"
                )
            }
        }
    }
}
