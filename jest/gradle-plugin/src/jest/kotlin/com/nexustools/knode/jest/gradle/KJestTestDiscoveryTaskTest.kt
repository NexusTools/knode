package com.nexustools.knode.jest.gradle

import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.assertContains
import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.assertNotContains
import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.assertTrue
import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.test
import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.withTempDir
import org.gradle.testfixtures.ProjectBuilder
import java.io.File

object KJestTestDiscoveryTaskTest {
    fun runAll() {
        println("[KJestTestDiscoveryTaskTest]")

        test("discovers top-level jestSuite properties and @JestSuite annotated symbols across packages") {
            withTempDir { dir ->
                val project = ProjectBuilder.builder().withProjectDir(dir).build()
                val task = project.tasks.register("discover", KJestTestDiscoveryTask::class.java).get()

                val srcDir = File(dir, "src/commonJest/kotlin/demo").apply { mkdirs() }
                val fileA = File(srcDir, "AlphaSuites.kt").apply {
                    writeText(
                        """
                        package com.example.alpha

                        import com.nexustools.knode.jest.dsl.JestSuite
                        import com.nexustools.knode.jest.dsl.jestSuite

                        val topSuite = jestSuite("alpha") {}

                        val multilineSuite =
                            jestSuite { }

                        @JestSuite
                        val annotatedVal = buildCustomSuite()

                        @JestSuite
                        fun annotatedFun() = buildCustomSuite()

                        @com.nexustools.knode.jest.dsl.JestSuite
                        object AnnotatedObject

                        @JestSuite
                        class AnnotatedClass
                        """.trimIndent()
                    )
                }
                val rootPkgFile = File(dir, "src/commonJest/kotlin/RootSuite.kt").apply {
                    parentFile.mkdirs()
                    writeText(
                        """
                        val rootLevelSuite = jestSuite("root") {}
                        """.trimIndent()
                    )
                }

                val outDir = File(dir, "build/generated/kjest/jvm/kotlin")
                task.targetName.set("jvm")
                task.autoDiscoverSuites.set(true)
                task.outputDir.set(outDir)
                task.sourceFiles.from(fileA, rootPkgFile)
                task.generate()

                val generated = File(outDir, "com/nexustools/knode/jest/generated/GeneratedKJestMain.kt")
                assertTrue(generated.isFile, "GeneratedKJestMain.kt should be created")
                val text = generated.readText(Charsets.UTF_8)

                assertContains(text, "import rootLevelSuite")
                assertContains(text, "registerCandidate(com.example.alpha.AnnotatedClass(), discovered)")
                assertContains(text, "registerCandidate(com.example.alpha.AnnotatedObject, discovered)")
                assertContains(text, "registerCandidate(com.example.alpha.annotatedFun(), discovered)")
                assertContains(text, "registerCandidate(com.example.alpha.annotatedVal, discovered)")
                assertContains(text, "registerCandidate(com.example.alpha.multilineSuite, discovered)")
                assertContains(text, "registerCandidate(com.example.alpha.topSuite, discovered)")
                assertContains(text, "registerCandidate(rootLevelSuite, discovered)")
                assertContains(text, "JestRunnerEngine.runMain(args, merged)")
            }
        }

        test("skips comments, nested block comments, strings, char literals, private and nested declarations, and GeneratedKJestMain.kt") {
            withTempDir { dir ->
                val project = ProjectBuilder.builder().withProjectDir(dir).build()
                val task = project.tasks.register("discoverSkip", KJestTestDiscoveryTask::class.java).get()

                val srcFile = File(dir, "Tricky.kt").apply {
                    writeText(
                        """
                        package com.example.tricky

                        // val lineCommentSuite = jestSuite("nope") {}
                        /*
                           /* nested block comment */
                           val blockCommentSuite = jestSuite("nope2") {}
                        */
                        private val privateSuite = jestSuite("private") {}
                        @JestSuite
                        private fun privateAnnotatedFun() {}

                        val quoteChar = '"'
                        val strWithCode = "val stringSuite = jestSuite(\"escaped\") {}"
                        val rawStrWithCode = ${"\"\"\""}
                            val rawStringSuite = jestSuite("raw") {}
                            @JestSuite
                            object RawObject
                        ${"\"\"\""}

                        class Holder {
                            val nestedSuite = jestSuite("nested") {}
                            @JestSuite
                            fun nestedAnnotated() {}
                        }

                        val realSuite = jestSuite("real") {}
                        """.trimIndent()
                    )
                }
                val generatedCopy = File(dir, "GeneratedKJestMain.kt").apply {
                    writeText("package fake\nval fakeMainSuite = jestSuite(\"fake\") {}")
                }

                val outDir = File(dir, "out")
                task.targetName.set("linuxX64")
                task.autoDiscoverSuites.set(true)
                task.outputDir.set(outDir)
                task.sourceFiles.from(srcFile, generatedCopy)
                task.generate()

                val text = File(outDir, "com/nexustools/knode/jest/generated/GeneratedKJestMain.kt").readText()
                assertContains(text, "registerCandidate(com.example.tricky.realSuite, discovered)")
                assertNotContains(text, "lineCommentSuite")
                assertNotContains(text, "blockCommentSuite")
                assertNotContains(text, "privateSuite")
                assertNotContains(text, "privateAnnotatedFun")
                assertNotContains(text, "stringSuite")
                assertNotContains(text, "rawStringSuite")
                assertNotContains(text, "RawObject")
                assertNotContains(text, "nestedSuite")
                assertNotContains(text, "nestedAnnotated")
                assertNotContains(text, "fakeMainSuite")
            }
        }

        test("respects autoDiscoverSuites = false, deduplicates symbols, and cleans stale output files") {
            withTempDir { dir ->
                val project = ProjectBuilder.builder().withProjectDir(dir).build()
                val task = project.tasks.register("discoverDisabled", KJestTestDiscoveryTask::class.java).get()

                val f1 = File(dir, "First.kt").apply {
                    writeText("package dup\nval sharedSuite = jestSuite(\"a\") {}")
                }
                val f2 = File(dir, "Second.kt").apply {
                    writeText("package dup\nval sharedSuite = jestSuite(\"a\") {}")
                }
                val outDir = File(dir, "out").apply { mkdirs() }
                val staleFile = File(outDir, "stale.kt").apply { writeText("// stale") }

                task.targetName.set("js")
                task.autoDiscoverSuites.set(true)
                task.outputDir.set(outDir)
                task.sourceFiles.from(f1, f2)
                task.generate()

                assertTrue(!staleFile.exists(), "Stale files in outputDir should be deleted")
                val generated = File(outDir, "com/nexustools/knode/jest/generated/GeneratedKJestMain.kt")
                val dedupText = generated.readText()
                val occurrences = Regex("registerCandidate\\(dup\\.sharedSuite, discovered\\)").findAll(dedupText).count()
                assertTrue(occurrences == 1, "Duplicate qualified symbols should be deduplicated, got $occurrences")

                task.autoDiscoverSuites.set(false)
                task.generate()
                val disabledText = generated.readText()
                assertNotContains(disabledText, "dup.sharedSuite")
                assertContains(disabledText, "JestSuiteRegistry.all()")
                assertContains(disabledText, "JestRunnerEngine.runMain(args, merged)")
            }
        }

        test("supports custom generatedPackage and extraSuiteFactoryPatterns across 1-4 lines") {
            withTempDir { dir ->
                val project = ProjectBuilder.builder().withProjectDir(dir).build()
                val task = project.tasks.register("discoverElectric", KJestTestDiscoveryTask::class.java).get()

                val srcFile = File(dir, "ElectricSuites.kt").apply {
                    writeText(
                        """
                        package com.example.electric

                        val singleLineElectric = CustomElectricRunner.suite("single") {}

                        val multilineElectric =
                            CustomElectricRunner
                                .suite("multi") {
                                }

                        val helperVal = 123
                        val unrelatedAfter = jestSuite("unrelated") {}
                        """.trimIndent()
                    )
                }

                val outDir = File(dir, "out")
                task.targetName.set("jvm")
                task.autoDiscoverSuites.set(true)
                task.extraSuiteFactoryPatterns.set(listOf("""CustomElectricRunner\s*\.\s*suite"""))
                task.generatedPackage.set("com.example.custom.generated")
                task.outputDir.set(outDir)
                task.sourceFiles.from(srcFile)
                task.generate()

                val generated = File(outDir, "com/example/custom/generated/GeneratedKJestMain.kt")
                assertTrue(generated.isFile, "GeneratedKJestMain.kt should be written under custom generatedPackage")
                val text = generated.readText(Charsets.UTF_8)
                assertContains(text, "package com.example.custom.generated")
                assertContains(text, "registerCandidate(com.example.electric.singleLineElectric, discovered)")
                assertContains(text, "registerCandidate(com.example.electric.multilineElectric, discovered)")
                assertContains(text, "registerCandidate(com.example.electric.unrelatedAfter, discovered)")
                assertNotContains(text, "helperVal")
            }
        }
    }
}
