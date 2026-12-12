package com.nexustools.knode.jest.gradle

import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.assertContains
import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.assertFailsWith
import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.test
import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.withTempDir
import org.gradle.api.GradleException
import org.gradle.testfixtures.ProjectBuilder
import java.io.File

object KJestSourceVerificationTaskTest {
    fun runAll() {
        println("[KJestSourceVerificationTaskTest]")

        test("enforces legacy test dir ban when allowLegacyTestSourceSets=false while ignoring production dirs") {
            withTempDir { dir ->
                val prodDirs = listOf(
                    "main",
                    "commonMain",
                    "systemCommon",
                    "desktopCommon",
                    "nativeDesktopCommon",
                    "appleCommon",
                    "ios",
                    "web",
                    "windows",
                    "mac",
                    "swing"
                )
                for (prodDir in prodDirs) {
                    val ktDir = File(dir, "src/$prodDir/kotlin").apply { mkdirs() }
                    File(ktDir, "Prod.kt").writeText("package demo\nfun ok() = TODO()\n")
                }

                val project = ProjectBuilder.builder().withProjectDir(dir).build()
                val task = project.tasks.register("verifyProdOnly", KJestSourceVerificationTask::class.java).get().apply {
                    srcRootDir.set(File(dir, "src"))
                    allowLegacyTestSourceSets.set(false)
                    enforceAntiCheat.set(true)
                }
                task.verify()

                val legacyDir = File(dir, "src/commonTest/kotlin").apply { mkdirs() }
                File(legacyDir, "OldSpec.kt").writeText("package demo\nval s = 1\n")

                val err = assertFailsWith<GradleException> { task.verify() }
                assertContains(err.message.orEmpty(), "Legacy test directory 'src/commonTest' forbidden")
            }
        }

        test("rejects JUnit, kotlin.test, @RunWith, and anti-cheat patterns when enabled") {
            withTempDir { dir ->
                val jestDir = File(dir, "src/commonJest/kotlin").apply { mkdirs() }
                val specFile = File(jestDir, "Spec.kt")

                val project = ProjectBuilder.builder().withProjectDir(dir).build()
                val task = project.tasks.register("verifyPolicy", KJestSourceVerificationTask::class.java).get().apply {
                    srcRootDir.set(File(dir, "src"))
                    allowLegacyTestSourceSets.set(true)
                    enforceAntiCheat.set(true)
                    skipAntiCheatForProject.set(false)
                }

                val badSamples = listOf(
                    "import org.junit.Test\nclass A" to "Forbidden JUnit",
                    "import kotlin.test.assertEquals\nclass A" to "Forbidden JUnit",
                    "@RunWith(Foo::class)\nclass A" to "Forbidden JUnit",
                    "val s = jestSuite(\"a\") { xit(\"skip\") {} }" to "Forbidden skipped test",
                    "val s = jestSuite(\"a\") { it.skip(\"skip\") {} }" to "Forbidden skipped test",
                    "val s = jestSuite(\"a\") { describe.skip(\"skip\") {} }" to "Forbidden skipped test",
                    "val s = jestSuite(\"a\") { it(\"todo\") { TODO(\"later\") } }" to "Forbidden TODO()",
                    "val s = jestSuite(\"a\") { it(\"taut\") { expect(true).toBe(true) } }" to "Forbidden tautological",
                    "val s = jestSuite(\"a\") { it(\"taut2\") { expect(0).toEqual(0) } }" to "Forbidden tautological"
                )
                for ((code, expectedFragment) in badSamples) {
                    specFile.writeText(code)
                    val err = assertFailsWith<GradleException> { task.verify() }
                    assertContains(err.message.orEmpty(), expectedFragment)
                }

                // Skipping anti-cheat or disabling it permits anti-cheat patterns (still blocks JUnit)
                specFile.writeText("val s = jestSuite(\"a\") { it.skip(\"ok\") {}; expect(true).toBe(true) }")
                task.skipAntiCheatForProject.set(true)
                task.verify()

                task.skipAntiCheatForProject.set(false)
                task.enforceAntiCheat.set(false)
                task.verify()
            }
        }

        test("does not trigger false positives in comments, strings, or legitimate assertions") {
            withTempDir { dir ->
                val jestDir = File(dir, "src/jvmJest/kotlin").apply { mkdirs() }
                File(jestDir, "ValidSpec.kt").writeText(
                    """
                    package demo

                    import com.nexustools.knode.jest.dsl.jestSuite

                    // import org.junit.Test
                    // TODO("not real")
                    /*
                       /* nested */
                       xit("commented out") {}
                       expect(true).toBe(true)
                    */
                    val validSuite = jestSuite("valid") {
                        it("checks strings and real results") {
                            val msg = "import kotlin.test.Test; it.skip(); TODO(); expect(1).toBe(1)"
                            val raw = ${"\"\"\""}
                                org.junit.Assert.assertTrue(true)
                                describe.skip("in string") {}
                            ${"\"\"\""}
                            val result = msg.isNotEmpty() && raw.isNotEmpty()
                            expect(result).toBe(true)
                            expect(msg).toContain("TODO()")
                        }
                    }
                    """.trimIndent()
                )

                val project = ProjectBuilder.builder().withProjectDir(dir).build()
                val task = project.tasks.register("verifyValid", KJestSourceVerificationTask::class.java).get().apply {
                    srcRootDir.set(File(dir, "src"))
                    allowLegacyTestSourceSets.set(false)
                    enforceAntiCheat.set(true)
                    skipAntiCheatForProject.set(false)
                }
                task.verify()
            }
        }
    }
}
