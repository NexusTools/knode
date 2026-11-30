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

        test("configures default KJestExtension conventions and registers kjestTest") {
            withTempDir { dir ->
                val project = ProjectBuilder.builder().withProjectDir(dir).build()
                project.plugins.apply(KJestGradlePlugin::class.java)

                val ext = project.extensions.getByType(KJestExtension::class.java)
                assertEquals(true, ext.autoDiscoverSuites.get())
                assertEquals(false, ext.updateSnapshots.get())
                assertEquals(0, ext.bail.get())
                assertEquals(false, ext.verbose.get())
                assertEquals(false, ext.teamcity.get())
                assertEquals(false, ext.jsonReport.get())
                assertEquals(false, ext.htmlReport.get())
                assertEquals(false, ext.runInBand.get())
                assertEquals(4, ext.maxWorkers.get())
                assertEquals(5000L, ext.timeoutMs.get())
                assertEquals(false, ext.coverage.get())

                val agg = project.tasks.findByName("kjestTest")
                assertNotNull(agg)
                assertEquals("verification", agg?.group)
            }
        }

        test("wires JVM-only Kotlin project with discovery, exec task, CLI args, and JaCoCo coverage") {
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
                ext.snapshotDir.set("src/test/__snapshots__")
                ext.teamcity.set(true)
                ext.coverage.set(true)

                (project as ProjectInternal).evaluate()

                val discoverTask = project.tasks.findByName("kjestDiscoverJvmTest") as? KJestTestDiscoveryTask
                assertNotNull(discoverTask, "kjestDiscoverJvmTest should be registered")

                val jvmExec = project.tasks.findByName("kjestJvmTest") as? KJestExecTask
                assertNotNull(jvmExec, "kjestJvmTest should be registered")
                assertEquals(KJestExecTask.MODE_JVM, jvmExec?.executionMode?.get())
                assertEquals(
                    "com.nexustools.knode.jest.generated.GeneratedKJestMainKt",
                    jvmExec?.mainClassName?.get()
                )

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
                        "--snapshotDir", "src/test/__snapshots__",
                        "--teamcity"
                    ),
                    args
                )

                assertTrue(project.plugins.hasPlugin(JacocoPlugin::class.java), "JacocoPlugin should be applied")
                assertEquals("0.8.14", project.extensions.getByType(JacocoPluginExtension::class.java).toolVersion)
                assertTrue(jvmExec.jacocoExecFile.isPresent, "jacocoExecFile should be configured")
                assertTrue(
                    jvmExec.jacocoAgentFiles.from.any { (it as? Configuration)?.name == "jacocoAgent" },
                    "jacocoAgentFiles should be wired to the jacocoAgent configuration"
                )
                val reportTask = project.tasks.findByName("kjestCoverageReport") as? JacocoReport
                assertNotNull(reportTask, "kjestCoverageReport should be registered when coverage is enabled")
                assertTrue(reportTask!!.reports.xml.required.get(), "XML report should be enabled")
                assertTrue(reportTask.reports.csv.required.get(), "CSV report should be enabled")
                assertFalse(reportTask.reports.html.required.get(), "HTML report should be disabled")
                assertTrue(
                    reportTask.executionData.files.contains(jvmExec.jacocoExecFile.get().asFile),
                    "kjestCoverageReport executionData should include kjestJvmTest.exec"
                )
            }
        }

        test("wires multiplatform JVM, Native, JS, and WasmJs targets and respects gradle.properties overrides") {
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
                    "kjestDiscoverJvmTest", "kjestJvmTest",
                    "kjestDiscoverMingwX64Test", "kjestMingwX64Test",
                    "kjestDiscoverLinuxX64Test", "kjestLinuxX64Test",
                    "kjestDiscoverMacosArm64Test", "kjestMacosArm64Test",
                    "kjestDiscoverJsTest", "kjestJsNodeTest", "kjestJsBrowserTest",
                    "kjestDiscoverWasmJsTest", "kjestWasmJsNodeTest", "kjestWasmJsBrowserTest",
                    "kjestCoverageReport"
                )
                for (taskName in expectedTasks) {
                    assertNotNull(project.tasks.findByName(taskName), "Expected task $taskName to exist")
                }

                val jsNodeExec = project.tasks.getByName("kjestJsNodeTest") as KJestExecTask
                assertEquals(KJestExecTask.MODE_NODE, jsNodeExec.executionMode.get())
                val jsBrowserExec = project.tasks.getByName("kjestJsBrowserTest") as KJestExecTask
                assertEquals(KJestExecTask.MODE_BROWSER, jsBrowserExec.executionMode.get())
                val linuxExec = project.tasks.getByName("kjestLinuxX64Test") as KJestExecTask
                assertEquals(KJestExecTask.MODE_NATIVE, linuxExec.executionMode.get())

                val args = jsNodeExec.cliArgs.get()
                assertContains(args.joinToString(" "), "-t propFilter")
                assertContains(args.joinToString(" "), "--testPathPattern PropPath")
                assertContains(args.joinToString(" "), "-u")
                assertContains(args.joinToString(" "), "--bail=3")
                assertContains(args.joinToString(" "), "--maxWorkers 8")
                assertContains(args.joinToString(" "), "--teamcity")
            }
        }

        test("does not register kjestCoverageReport when coverage is disabled") {
            withTempDir { dir ->
                val project = ProjectBuilder.builder().withProjectDir(dir).build()
                project.plugins.apply("org.jetbrains.kotlin.jvm")
                project.plugins.apply(KJestGradlePlugin::class.java)
                (project as ProjectInternal).evaluate()

                assertNull(project.tasks.findByName("kjestCoverageReport"))
                val jvmExec = project.tasks.getByName("kjestJvmTest") as KJestExecTask
                assertFalse(jvmExec.jacocoExecFile.isPresent)
            }
        }
    }
}
