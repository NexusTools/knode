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
                    bootstrapMainClass.set("")
                }
                assertEquals(
                    KJestExecTask.DEFAULT_BOOTSTRAP_MAIN_CLASS,
                    project.tasks.register("jvmDefaultMain", KJestExecTask::class.java).get().bootstrapMainClass.get()
                )
                val exJvm = assertFailsWith<GradleException> { jvmNoMain.executeTests() }
                assertContains(exJvm.message.orEmpty(), "bootstrapMainClass is required")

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

                val outerAgentArchive = File(dir, "org.jacoco.agent-0.8.16.jar")
                ZipOutputStream(outerAgentArchive.outputStream().buffered()).use { zos ->
                    zos.putNextEntry(ZipEntry("jacocoagent.jar"))
                    zos.write(agentJarBytes.readBytes())
                    zos.closeEntry()
                }

                val agentLog = File(dir, "agent.log")
                val mainLog = File(dir, "main.log")
                val jacocoExec = File(dir, "build/jacoco/jestJvm.exec")
                val junitOutDir = File(dir, "build/test-results/jestJvm").apply { mkdirs() }
                val staleXml = File(junitOutDir, "TEST-stale.xml").apply { writeText("<stale/>") }

                val project = ProjectBuilder.builder().withProjectDir(dir).build()
                val task = project.tasks.register("jestJvm", KJestExecTask::class.java).get().apply {
                    executionMode.set(KJestExecTask.MODE_JVM)
                    mainClassName.set("FakeTestMain")
                    jvmClasspath.from(classesDir)
                    jacocoAgentFiles.from(outerAgentArchive)
                    jacocoExecFile.set(jacocoExec)
                    junitXmlOutputDir.set(junitOutDir)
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

                assertTrue(!staleXml.exists(), "Stale TEST-*.xml files should be deleted before execution")
                val extractedAgent = File(task.temporaryDir, "jacocoagent.jar")
                assertTrue(extractedAgent.isFile, "jacocoagent.jar should be extracted into task temporaryDir")
                assertTrue(agentLog.isFile, "FakeJacocoAgent premain should have executed")
                assertEquals(
                    "destfile=${jacocoExec.absolutePath},append=false",
                    agentLog.readText()
                )
                assertTrue(mainLog.isFile, "FakeTestMain should have executed")
                assertEquals(
                    "--verbose|-t|smoke|--junitXml|${File(junitOutDir, "TEST-results.xml").absolutePath}|--junitXmlDir|${junitOutDir.absolutePath}",
                    mainLog.readText()
                )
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
                val task = project.tasks.register("jestLinuxX64", KJestExecTask::class.java).get().apply {
                    executionMode.set(KJestExecTask.MODE_NATIVE)
                    executableFile.set(scriptFile)
                    workingDirPath.set(dir.absolutePath)
                    junitXmlEnabled.set(false)
                    cliArgs.set(listOf("--json", "--bail=1"))
                }

                task.executeTests()

                assertTrue(outFile.isFile, "Native script output file should exist")
                val content = outFile.readText().trim()
                assertContains(content, "--json")
                assertContains(content, "--bail=1")
            }
        }

        test("resolveBrowserScriptOrder orders transitive UMD deps, skips cycles, and preserves webpack or mjs entries") {
            withTempDir { dir ->
                val distDir = File(dir, "dist").apply { mkdirs() }

                val stdlib = File(distDir, "kotlin-kotlin-stdlib.js").apply {
                    writeText("(function () { globalThis['kotlin-kotlin-stdlib'] = {}; })();\n")
                }
                val core = File(distDir, "knode-jest-core.js").apply {
                    writeText(
                        """
                        (function (factory) {
                          if (typeof define === 'function' && define.amd)
                            define(['exports', './kotlin-kotlin-stdlib.js'], factory);
                          else if (typeof exports === 'object')
                            factory(module.exports, require('./kotlin-kotlin-stdlib.js'));
                        })(function () {});
                        """.trimIndent()
                    )
                }
                val app = File(distDir, "app.js").apply {
                    writeText(
                        """
                        (function (factory) {
                          if (typeof define === 'function' && define.amd)
                            define(['exports', './kotlin-kotlin-stdlib.js'], factory);
                          else if (typeof exports === 'object')
                            factory(module.exports, require('./kotlin-kotlin-stdlib.js'));
                        })(function () {});
                        """.trimIndent()
                    )
                }
                val entry = File(distDir, "app-jest.js").apply {
                    writeText(
                        """
                        (function (factory) {
                          if (typeof define === 'function' && define.amd)
                            define(['exports', './knode-jest-core.js', './kotlin-kotlin-stdlib.js', './app.js'], factory);
                          else if (typeof exports === 'object')
                            factory(module.exports, require('./knode-jest-core.js'), require('./kotlin-kotlin-stdlib.js'), require('./app.js'));
                        })(function () {});
                        """.trimIndent()
                    )
                }

                assertEquals(
                    listOf(stdlib.name, core.name, app.name, entry.name),
                    KJestExecTask.resolveBrowserScriptOrder(distDir, entry)
                )

                val bundled = File(distDir, "bundle.js").apply {
                    writeText("/* webpack bundle */ (function(){ console.log('ok'); })();")
                }
                assertEquals(
                    listOf("bundle.js"),
                    KJestExecTask.resolveBrowserScriptOrder(distDir, bundled)
                )

                val esmEntry = File(distDir, "entry.mjs").apply {
                    writeText("import './other.mjs';\n")
                }
                assertEquals(
                    listOf("entry.mjs"),
                    KJestExecTask.resolveBrowserScriptOrder(distDir, esmEntry)
                )

                val cycleA = File(distDir, "cycle-a.js")
                val cycleB = File(distDir, "cycle-b.js")
                cycleA.writeText(
                    """
                    (function (factory) {
                      if (typeof exports === 'object') factory(module.exports, require('./cycle-b.js'));
                    })(function () {});
                    """.trimIndent()
                )
                cycleB.writeText(
                    """
                    (function (factory) {
                      if (typeof exports === 'object') factory(module.exports, require('./cycle-a.js'));
                    })(function () {});
                    """.trimIndent()
                )
                assertEquals(
                    listOf("cycle-b.js", "cycle-a.js"),
                    KJestExecTask.resolveBrowserScriptOrder(distDir, cycleA)
                )
            }
        }

        test("parses iOS simulator UDIDs and CDP JSON arrays via shared KJestJsonParser") {
            val simJson = """
                {
                  "devices": {
                    "com.apple.CoreSimulator.SimRuntime.tvOS-18-0": [
                      {"name": "Apple TV", "udid": "TV-1", "isAvailable": true, "state": "Booted"}
                    ],
                    "com.apple.CoreSimulator.SimRuntime.iOS-18-2": [
                      {"name": "iPad Air", "udid": "IPAD-1", "isAvailable": true, "state": "Booted"},
                      {"name": "iPhone 17", "udid": "IPHONE-17", "isAvailable": true, "state": "Shutdown"},
                      {"name": "iPhone 18 Pro", "udid": "IPHONE-18-BOOTED", "isAvailable": true, "state": "Booted"}
                    ]
                  }
                }
            """.trimIndent()
            assertEquals("IPHONE-18-BOOTED", KJestExecTask.findIosSimulatorUdid(simJson, requireBooted = true))
            assertEquals("IPHONE-17", KJestExecTask.findIosSimulatorUdid(simJson, requireBooted = false))

            val parsed = KJestJsonParser.parse("""{"id":3,"result":{"result":[{"scriptId":"1","url":"file:///a.js"}]}}""") as Map<*, *>
            val res = (parsed["result"] as Map<*, *>)["result"] as List<*>
            assertContains(KJestJsonParser.stringify(res), "\"scriptId\":\"1\"")
        }

        test("deleteTempProfileWithRetry retries transient IOException and absorbs persistent IOException") {
            withTempDir { dir ->
                val project = ProjectBuilder.builder().withProjectDir(dir).build()
                val task = project.tasks.register("browserCleanup", KJestExecTask::class.java).get()

                val profileDir = File(dir, "profile").apply { mkdirs() }
                File(profileDir, "Cache_Data").apply { mkdirs() }.let { File(it, "entry").writeText("x") }

                var attempts = 0
                task.deleteTempProfileWithRetry(profileDir.toPath()) { path ->
                    attempts++
                    if (attempts == 1) {
                        throw java.nio.file.DirectoryNotEmptyException(path.toString())
                    }
                    KJestExecTask.deletePathNoFollow(path)
                }
                assertEquals(2, attempts)
                assertTrue(!profileDir.exists(), "Temp profile directory should be deleted on retry")

                var failAttempts = 0
                task.deleteTempProfileWithRetry(profileDir.toPath()) { path ->
                    failAttempts++
                    throw java.nio.file.DirectoryNotEmptyException(path.toString())
                }
                assertEquals(2, failAttempts)
            }
        }
    }
}
