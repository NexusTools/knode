package com.nexustools.knode.jest.gradle

import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.assertContains
import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.assertEquals
import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.assertFailsWith
import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.assertTrue
import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.test
import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.withTempDir
import org.gradle.api.GradleException
import org.gradle.testfixtures.ProjectBuilder
import java.io.File
import java.util.jar.Attributes
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.jar.Manifest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.tools.ToolProvider

object KJestExecTaskTest {
    fun runAll() {
        println("[KJestExecTaskTest]")

        test("rejects unsupported executionMode and missing required properties with GradleException") {
            withTempDir { dir ->
                val project = ProjectBuilder.builder().withProjectDir(dir).build()

                val badMode = project.tasks.register("badMode", KJestExecTask::class.java).get().apply {
                    executionMode.set("UNKNOWN")
                }
                val exBadMode = assertFailsWith<GradleException> { badMode.executeTests() }
                assertContains(exBadMode.message.orEmpty(), "Unsupported kjest executionMode: UNKNOWN")

                val jvmNoMain = project.tasks.register("jvmNoMain", KJestExecTask::class.java).get().apply {
                    executionMode.set(KJestExecTask.MODE_JVM)
                }
                val exJvm = assertFailsWith<GradleException> { jvmNoMain.executeTests() }
                assertContains(exJvm.message.orEmpty(), "mainClassName is required")

                val nativeNoFile = project.tasks.register("nativeNoFile", KJestExecTask::class.java).get().apply {
                    executionMode.set(KJestExecTask.MODE_NATIVE)
                }
                val exNative1 = assertFailsWith<GradleException> { nativeNoFile.executeTests() }
                assertContains(exNative1.message.orEmpty(), "executableFile is required")

                val nativeMissing = project.tasks.register("nativeMissing", KJestExecTask::class.java).get().apply {
                    executionMode.set(KJestExecTask.MODE_NATIVE)
                    executableFile.set(File(dir, "missing.exe"))
                }
                val exNative2 = assertFailsWith<GradleException> { nativeMissing.executeTests() }
                assertContains(exNative2.message.orEmpty(), "Built kjest native executable not found")

                val nodeNoFile = project.tasks.register("nodeNoFile", KJestExecTask::class.java).get().apply {
                    executionMode.set(KJestExecTask.MODE_NODE)
                }
                val exNode1 = assertFailsWith<GradleException> { nodeNoFile.executeTests() }
                assertContains(exNode1.message.orEmpty(), "executableFile is required")

                val nodeMissing = project.tasks.register("nodeMissing", KJestExecTask::class.java).get().apply {
                    executionMode.set(KJestExecTask.MODE_NODE)
                    executableFile.set(File(dir, "missing.js"))
                }
                val exNode2 = assertFailsWith<GradleException> { nodeMissing.executeTests() }
                assertContains(exNode2.message.orEmpty(), "Compiled kjest Node entrypoint not found")

                val browserNoDist = project.tasks.register("browserNoDist", KJestExecTask::class.java).get().apply {
                    executionMode.set(KJestExecTask.MODE_BROWSER)
                }
                val exBrowser1 = assertFailsWith<GradleException> { browserNoDist.executeTests() }
                assertContains(exBrowser1.message.orEmpty(), "browserDistDir is required")

                val distDir = File(dir, "dist").apply { mkdirs() }
                val browserNoEntry = project.tasks.register("browserNoEntry", KJestExecTask::class.java).get().apply {
                    executionMode.set(KJestExecTask.MODE_BROWSER)
                    browserDistDir.set(distDir)
                }
                val exBrowser2 = assertFailsWith<GradleException> { browserNoEntry.executeTests() }
                assertContains(exBrowser2.message.orEmpty(), "executableFile is required")
            }
        }

        test("executes JVM mode, extracts jacocoagent.jar, and forwards CLI args and JaCoCo -javaagent") {
            withTempDir { dir ->
                val compiler = ToolProvider.getSystemJavaCompiler()
                assertTrue(compiler != null, "System Java compiler must be available")

                val srcDir = File(dir, "java-src").apply { mkdirs() }
                val classesDir = File(dir, "java-classes").apply { mkdirs() }

                val agentJava = File(srcDir, "FakeJacocoAgent.java").apply {
                    writeText(
                        """
                        import java.io.FileWriter;
                        import java.lang.instrument.Instrumentation;
                        public class FakeJacocoAgent {
                            public static void premain(String args, Instrumentation inst) throws Exception {
                                String out = System.getProperty("fake.agent.log");
                                if (out != null) {
                                    try (FileWriter fw = new FileWriter(out, false)) {
                                        fw.write(args == null ? "" : args);
                                    }
                                }
                            }
                        }
                        """.trimIndent()
                    )
                }
                val mainJava = File(srcDir, "FakeTestMain.java").apply {
                    writeText(
                        """
                        import java.io.FileWriter;
                        public class FakeTestMain {
                            public static void main(String[] args) throws Exception {
                                String out = System.getProperty("fake.main.log");
                                if (out != null) {
                                    try (FileWriter fw = new FileWriter(out, false)) {
                                        fw.write(String.join("|", args));
                                    }
                                }
                            }
                        }
                        """.trimIndent()
                    )
                }

                val compileCode = compiler!!.run(
                    null,
                    null,
                    null,
                    "-d",
                    classesDir.absolutePath,
                    agentJava.absolutePath,
                    mainJava.absolutePath
                )
                assertEquals(0, compileCode, "javac should compile synthetic agent and main cleanly")

                val agentJarBytes = File(dir, "inner-jacocoagent.jar")
                val manifest = Manifest().apply {
                    mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
                    mainAttributes.putValue("Premain-Class", "FakeJacocoAgent")
                }
                JarOutputStream(agentJarBytes.outputStream().buffered(), manifest).use { jos ->
                    jos.putNextEntry(JarEntry("FakeJacocoAgent.class"))
                    jos.write(File(classesDir, "FakeJacocoAgent.class").readBytes())
                    jos.closeEntry()
                }

                val outerAgentArchive = File(dir, "org.jacoco.agent-0.8.14.jar")
                ZipOutputStream(outerAgentArchive.outputStream().buffered()).use { zos ->
                    zos.putNextEntry(ZipEntry("jacocoagent.jar"))
                    zos.write(agentJarBytes.readBytes())
                    zos.closeEntry()
                }

                val agentLog = File(dir, "agent.log")
                val mainLog = File(dir, "main.log")
                val jacocoExec = File(dir, "build/jacoco/kjestJvmTest.exec")

                val project = ProjectBuilder.builder().withProjectDir(dir).build()
                val task = project.tasks.register("kjestJvmTest", KJestExecTask::class.java).get().apply {
                    executionMode.set(KJestExecTask.MODE_JVM)
                    mainClassName.set("FakeTestMain")
                    jvmClasspath.from(classesDir)
                    jacocoAgentFiles.from(outerAgentArchive)
                    jacocoExecFile.set(jacocoExec)
                    workingDirPath.set(dir.absolutePath)
                    extraJvmArgs.set(
                        listOf(
                            "-Dfake.agent.log=${agentLog.absolutePath}",
                            "-Dfake.main.log=${mainLog.absolutePath}"
                        )
                    )
                    cliArgs.set(listOf("--verbose", "-t", "smoke"))
                }

                task.executeTests()

                val extractedAgent = File(task.temporaryDir, "jacocoagent.jar")
                assertTrue(extractedAgent.isFile, "jacocoagent.jar should be extracted into task temporaryDir")
                assertTrue(agentLog.isFile, "FakeJacocoAgent premain should have executed")
                assertEquals(
                    "destfile=${jacocoExec.absolutePath},append=false",
                    agentLog.readText()
                )
                assertTrue(mainLog.isFile, "FakeTestMain should have executed")
                assertEquals("--verbose|-t|smoke", mainLog.readText())
            }
        }

        test("executes NATIVE mode script and forwards CLI arguments") {
            withTempDir { dir ->
                val outFile = File(dir, "native-args.txt")
                val isWindows = System.getProperty("os.name").lowercase().contains("win")
                val scriptFile = if (isWindows) {
                    File(dir, "runner.bat").apply {
                        writeText("@echo off\r\necho %* > \"${outFile.absolutePath}\"\r\n")
                    }
                } else {
                    File(dir, "runner.sh").apply {
                        writeText("#!/bin/sh\necho \"$@\" > \"${outFile.absolutePath}\"\n")
                        setExecutable(true)
                    }
                }

                val project = ProjectBuilder.builder().withProjectDir(dir).build()
                val task = project.tasks.register("kjestNativeTest", KJestExecTask::class.java).get().apply {
                    executionMode.set(KJestExecTask.MODE_NATIVE)
                    executableFile.set(scriptFile)
                    workingDirPath.set(dir.absolutePath)
                    cliArgs.set(listOf("--json", "--bail=1"))
                }

                task.executeTests()

                assertTrue(outFile.isFile, "Native script output file should exist")
                val content = outFile.readText().trim()
                assertContains(content, "--json")
                assertContains(content, "--bail=1")
            }
        }
    }
}
