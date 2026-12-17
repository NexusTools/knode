package com.nexustools.knode.gradle

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import org.gradle.api.GradleException
import org.gradle.testfixtures.ProjectBuilder
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream

internal abstract class FakeShimBuildSharedLibsTask : KNodeBuildNativeSharedLibsTask() {
    var capturedArgsList: MutableList<List<String>> = mutableListOf()
    var failRunKonanc: Boolean = false

    override fun createCompilerShim(): KNodeKonanCompilerShim = object : KNodeKonanCompilerShim() {
        override fun runKonanc(
            konanHomeDir: File,
            shimJar: File?,
            konanDataDir: File?,
            args: List<String>,
            workingDir: File?
        ): String {
            capturedArgsList.add(args)
            if (failRunKonanc) {
                throw GradleException("Simulated konanc failure")
            }
            val addCache = args.first { it.startsWith("-Xadd-cache=") }.removePrefix("-Xadd-cache=")
            val cacheDir = File(args.first { it.startsWith("-Xcache-directory=") }.removePrefix("-Xcache-directory="))
            val tmpDir = File(args.first { it.startsWith("-Xtemporary-files-dir=") }.removePrefix("-Xtemporary-files-dir="))
            val klibFile = File(addCache)
            val target = args[args.indexOf("-target") + 1]
            val isStatic = args[args.indexOf("-produce") + 1] == "static_cache"
            val manifestInfo = KNodeKlibManifestInfo.readOrNull(klibFile, target)
            val unique = manifestInfo?.uniqueName ?: klibFile.nameWithoutExtension
            val stem = KNodeNativeSharedLibraryCatalog.cacheStem(unique)
            val outCache = File(cacheDir, "$stem-cache").apply {
                File(this, "bin").mkdirs()
                File(this, "ir").mkdirs()
                File(this, "metadata.properties").writeText("unique_name=$unique\n")
                File(this, "bin/bitcode_deps").writeText("")
                File(this, "ir/ir.bin").writeBytes(byteArrayOf(1, 2, 3))
            }
            val binName = if (isStatic) {
                "lib$stem-cache.a"
            } else {
                KNodeNativeSharedLibraryCatalog.cacheArtifactFileName(unique, target)
            }
            File(outCache, "bin/$binName").writeBytes(byteArrayOf(0x4D, 0x5A, 0, 0))
            tmpDir.mkdirs()
            File(tmpDir, "part.o").writeBytes(buildSmallStandardCoffWithWeakKotlin())
            return "simulated-ok"
        }
    }
}

@JestSuite
val kNodeKonanShimAndBuildTaskDeepSuite = jestSuite("KNodeKonanShimAndBuildTaskDeep") {
    describe("KNodeKonanCompilerShim real process execution, argfiles, env_blacklist, and per-file opt shim") {
        it("runs synthetic MainKt out-of-process with @argfile, env_blacklist, per-file opt shim, and failure reporting") {
            val tmpDir = Files.createTempDirectory("knode-shim-run-").toFile()
            try {
                val shim = KNodeKonanCompilerShim()
                val konanHome = File(tmpDir, "konan-home").apply {
                    File(this, "konan/lib").mkdirs()
                    File(this, "tools").mkdirs()
                    File(this, "tools/env_blacklist").writeText("# comment-style-ignored\nTEST_BLACKLISTED\n")
                }
                val embeddableJar = File(konanHome, "konan/lib/kotlin-native-compiler-embeddable.jar")
                writeEmbeddableWithMainKtJar(embeddableJar)

                val shimOutDir = File(tmpDir, "shims")
                val shimJar = shim.ensureShimJar(konanHome, shimOutDir)
                expect(shimJar.isFile).toBe(true)

                // Direct invocation with -Xmake-per-file-cache + -opt auto-creates per-file opt shim JAR
                val konanData = File(tmpDir, "konan-data").apply { mkdirs() }
                val workDir = File(tmpDir, "workdir").apply { mkdirs() }
                val out1 = shim.runKonanc(
                    konanHomeDir = konanHome,
                    shimJar = shimJar,
                    konanDataDir = konanData,
                    args = listOf("-Xmake-per-file-cache", "-opt", "hello-arg"),
                    workingDir = workDir
                )
                expect(out1).toContain(konanHome.absolutePath)
                expect(out1).toContain(konanData.absolutePath)
                expect(out1).toContain("hello-arg")
                expect(File(shimOutDir, "knode-konan-perfile-opt-shim.jar").isFile).toBe(true)

                // Short args (<24KB) with spaces/backslashes pass directly inline
                val outSpecialInline = shim.runKonanc(
                    konanHomeDir = konanHome,
                    shimJar = null,
                    konanDataDir = null,
                    args = listOf("with space and\\slash")
                )
                expect(outSpecialInline).toContain("with space and\\slash")

                // Large args (>24KB) pass via generated @argfile rather than inline CLI tokens
                val bigToken = "x".repeat(24_500)
                val outLarge = shim.runKonanc(
                    konanHomeDir = konanHome,
                    shimJar = null,
                    konanDataDir = null,
                    args = listOf(bigToken, "with space\"and\\slash\t\r\n@#", "")
                )
                expect(outLarge).toContain("knode-konanc-args-")

                // Non-zero exit via --fail throws detailed GradleException with @argfile expansion
                var failErr: GradleException? = null
                try {
                    shim.runKonanc(
                        konanHomeDir = konanHome,
                        shimJar = shimJar,
                        konanDataDir = konanData,
                        args = listOf(bigToken, "with space\"and\\slash", "--fail")
                    )
                } catch (e: GradleException) {
                    failErr = e
                }
                expect(failErr).toBeNotNull()
                expect(failErr?.message).toContain("konanc exited with code 7")
                expect(failErr?.message).toContain("Args (@file expanded):")
                expect(failErr?.message).toContain("with space\"and\\slash")

                // Validation error paths
                expect { shim.ensureShimJar(File(tmpDir, "missing-konan"), shimOutDir) }.toThrow(GradleException::class)
                expect { shim.ensurePerFileOptShimJar(File(tmpDir, "missing-konan"), shimOutDir) }.toThrow(GradleException::class)
                expect {
                    shim.runKonanc(File(tmpDir, "missing-konan"), null, null, emptyList())
                }.toThrow(GradleException::class)
                expect {
                    shim.runKonanc(konanHome, File(tmpDir, "missing-shim.jar"), null, emptyList())
                }.toThrow(GradleException::class)

                // Missing required class inside JAR raises clear GradleException
                val emptyJarKonan = File(tmpDir, "empty-konan").apply { File(this, "konan/lib").mkdirs() }
                JarOutputStream(File(emptyJarKonan, "konan/lib/kotlin-native-compiler-embeddable.jar").outputStream()).use { jos ->
                    jos.putNextEntry(JarEntry("dummy.txt"))
                    jos.write("x".toByteArray())
                    jos.closeEntry()
                }
                expect { shim.ensureShimJar(emptyJarKonan, File(tmpDir, "shims2")) }.toThrow(GradleException::class)
                expect { shim.ensurePerFileOptShimJar(emptyJarKonan, File(tmpDir, "shims2")) }.toThrow(GradleException::class)
            } finally {
                tmpDir.deleteRecursively()
            }
        }
    }

    describe("KNodeBuildNativeSharedLibsTask Stage A orchestration and KNodeNativeSharedLinkHook task realization") {
        it("handles empty plans cleanly and drives Stage A per-klib arg construction with simulated konanc") {
            val tmpDir = Files.createTempDirectory("knode-task-stagea-").toFile()
            try {
                val konanHome = File(tmpDir, "konan-home").apply {
                    File(this, "konan/lib").mkdirs()
                    File(this, "konan/konan.properties").writeText(
                        "llvmHome.${KNodeKonanCompilerShim.hostKonanTargetName()}=llvm\n"
                    )
                    File(this, "klib/common/stdlib/default").mkdirs()
                    File(this, "klib/common/stdlib/default/manifest").writeText("unique_name=stdlib\n")
                }
                writeEmbeddableWithMainKtJar(File(konanHome, "konan/lib/kotlin-native-compiler-embeddable.jar"))

                val konanData = File(tmpDir, "konan-data").apply {
                    File(this, "dependencies/llvm/bin").mkdirs()
                }
                val gradleHome = File(tmpDir, "gradle-home").apply { mkdirs() }
                val commonKlib = File(tmpDir, "common").apply {
                    File(this, "default").mkdirs()
                    File(this, "default/manifest").writeText("unique_name=com.nexustools.knode:common\ndepends=stdlib\n")
                }
                val fsKlib = File(tmpDir, "fs").apply {
                    File(this, "default").mkdirs()
                    File(this, "default/manifest").writeText(
                        "unique_name=com.nexustools.knode.modules:fs\ndepends=stdlib com.nexustools.knode:common\n"
                    )
                }

                val emptyKonanHome = File(tmpDir, "empty-konan-home").apply {
                    File(this, "konan/lib").mkdirs()
                    File(this, "konan/konan.properties").writeText(
                        "llvmHome.${KNodeKonanCompilerShim.hostKonanTargetName()}=llvm\n"
                    )
                }
                val project = ProjectBuilder.builder().withProjectDir(tmpDir).build()
                val emptyTask = project.tasks.register("emptyShared", FakeShimBuildSharedLibsTask::class.java).get().apply {
                    konanTarget.set("mingwX64")
                    lazyLoadModules.set(false)
                    optimized.set(false)
                    konanHomePath.set(emptyKonanHome.absolutePath)
                    konanDataDirPath.set(konanData.absolutePath)
                    gradleUserHomePath.set(gradleHome.absolutePath)
                    outputSharedLibsDir.set(File(tmpDir, "empty-shared"))
                    cachedLibrariesManifestFile.set(File(tmpDir, "empty-manifest.txt"))
                }
                emptyTask.buildSharedLibraries()
                expect(File(tmpDir, "empty-manifest.txt").readText()).toBe("")

                val stageATask = project.tasks.register("stageAShared", FakeShimBuildSharedLibsTask::class.java).get().apply {
                    konanTarget.set("mingwX64")
                    lazyLoadModules.set(true)
                    optimized.set(true)
                    debuggable.set(false)
                    konanHomePath.set(konanHome.absolutePath)
                    konanDataDirPath.set(konanData.absolutePath)
                    gradleUserHomePath.set(gradleHome.absolutePath)
                    inputKlibs.from(commonKlib, fsKlib)
                    outputSharedLibsDir.set(File(tmpDir, "stagea-shared"))
                    facadeCacheRootDir.set(File(tmpDir, "stagea-facades"))
                    cachedLibrariesManifestFile.set(File(tmpDir, "stagea-manifest.txt"))
                }

                // Stage A builds stdlib + weak exports def, then Stage B fails cleanly on missing clang++
                expect { stageATask.buildSharedLibraries() }.toThrow(GradleException::class)
                expect(stageATask.capturedArgsList).toHaveLength(1)
                val firstCall = stageATask.capturedArgsList[0]
                expect(firstCall).toContain("-produce")
                expect(firstCall).toContain("static_cache")
                expect(firstCall).toContain("-opt")
                expect(firstCall).toContain("-Xbinary=enableReleaseBinaryCache=true")
                expect(firstCall).not.toContain("-g")

                // On linuxX64, Stage A succeeds on stdlib (Tier 0 klib) before Stage B checks ld.lld
                val linuxStageATask = project.tasks.register("linuxStageAShared", FakeShimBuildSharedLibsTask::class.java).get().apply {
                    konanTarget.set("linuxX64")
                    lazyLoadModules.set(false)
                    optimized.set(false)
                    debuggable.set(true)
                    konanHomePath.set(konanHome.absolutePath)
                    konanDataDirPath.set(konanData.absolutePath)
                    gradleUserHomePath.set(gradleHome.absolutePath)
                    inputKlibs.from(commonKlib, fsKlib)
                    outputSharedLibsDir.set(File(tmpDir, "linux-shared"))
                    facadeCacheRootDir.set(File(tmpDir, "linux-facades"))
                    cachedLibrariesManifestFile.set(File(tmpDir, "linux-manifest.txt"))
                }
                expect { linuxStageATask.buildSharedLibraries() }.toThrow(GradleException::class)
                expect(linuxStageATask.capturedArgsList).toHaveLength(1)
                val stdlibLinuxCall = linuxStageATask.capturedArgsList[0]
                expect(stdlibLinuxCall).toContain("dynamic_cache")
                expect(stdlibLinuxCall).toContain("-g")

                // Invalid konanHomePath fails cleanly
                val badHomeTask = project.tasks.register("badHome", FakeShimBuildSharedLibsTask::class.java).get().apply {
                    konanTarget.set("linuxX64")
                    lazyLoadModules.set(false)
                    optimized.set(false)
                    konanHomePath.set(File(tmpDir, "does-not-exist").absolutePath)
                    outputSharedLibsDir.set(File(tmpDir, "bad-shared"))
                }
                expect { badHomeTask.buildSharedLibraries() }.toThrow(GradleException::class)
            } finally {
                tmpDir.deleteRecursively()
            }
        }

        it("realizes link tasks wired by KNodeNativeSharedLinkHook with lazyLoadModules configurations") {
            val tmpDir = Files.createTempDirectory("knode-link-hook-").toFile()
            try {
                val project = ProjectBuilder.builder().withName("hookApp").withProjectDir(tmpDir).build()
                project.plugins.apply("org.jetbrains.kotlin.multiplatform")
                project.plugins.apply(KNodeGradlePlugin::class.java)

                val ext = project.extensions.getByType(KNodeExtension::class.java)
                ext.apply {
                    app {
                        appId = "com.example.hook"
                        baseName = "hook-app"
                    }
                    backends {
                        windows()
                        linux()
                    }
                    modules {
                        lazyLoadModules = true
                        fs()
                        path()
                    }
                }

                @Suppress("DEPRECATION")
                (project as org.gradle.api.internal.project.ProjectInternal).evaluate()

                // Realizing linkDebugExecutableMingwX64 & linkDebugExecutableLinuxX64 runs linkTaskProvider.configure
                val mingwLink = project.tasks.getByName("linkDebugExecutableMingwX64")
                val linuxLink = project.tasks.getByName("linkDebugExecutableLinuxX64")
                expect(mingwLink.actions).toHaveLength(1)
                expect(linuxLink.actions).toHaveLength(1)

                val mingwSharedTask = project.tasks.findByName("buildKNodeSharedLibsForLinkDebugExecutableMingwX64")
                    as? KNodeBuildNativeSharedLibsTask
                expect(mingwSharedTask).toBeNotNull()
                expect(mingwSharedTask?.lazyLoadModules?.get()).toBe(true)

                val lazyCfg = project.configurations.findByName("knodeLazyNativeModulesForLinkDebugExecutableMingwX64")
                expect(lazyCfg).toBeNotNull()
                expect((lazyCfg?.dependencies?.size ?: 0) >= 2).toBe(true)

                // Re-running configureProject is an idempotent no-op
                KNodeNativeSharedLinkHook().configureProject(project, ext, KNodeMultiplatformConfigurator())
                expect(mingwLink.actions).toHaveLength(1)
            } finally {
                tmpDir.deleteRecursively()
            }
        }
    }
}

private fun buildSmallStandardCoffWithWeakKotlin(): ByteArray {
    // 1 COMDAT .text section, 1 external symbol Kotlin_stageA_sym -> minimal valid COFF for writeWindowsWeakExportsDef
    val strTab = ByteArrayOutputStream().apply { write(ByteArray(4)) }
    val symOffStr = strTab.size()
    strTab.write("Kotlin_stageA_sym".toByteArray(Charsets.UTF_8))
    strTab.write(0)
    val strBytes = strTab.toByteArray()
    strBytes[0] = (strBytes.size and 0xFF).toByte()
    strBytes[1] = ((strBytes.size ushr 8) and 0xFF).toByte()

    val secOff = 20
    val symOff = secOff + 40
    val strOff = symOff + 18
    val out = ByteArray(strOff + strBytes.size)
    // AMD64 machine 0x8664, 1 section, symOff, 1 sym
    out[0] = 0x64; out[1] = 0x86.toByte()
    out[2] = 1
    out[8] = (symOff and 0xFF).toByte(); out[9] = ((symOff ushr 8) and 0xFF).toByte()
    out[12] = 1

    ".text".toByteArray(Charsets.US_ASCII).copyInto(out, secOff)
    // 0x60001020 (CODE | EXEC | READ | COMDAT)
    out[secOff + 36] = 0x20; out[secOff + 37] = 0x10; out[secOff + 39] = 0x60

    out[symOff + 4] = (symOffStr and 0xFF).toByte()
    out[symOff + 12] = 1 // sec 1
    out[symOff + 16] = 2 // EXTERNAL
    strBytes.copyInto(out, strOff)
    return out
}

internal fun writeEmbeddableWithMainKtJar(jarFile: File) {
    JarOutputStream(jarFile.outputStream().buffered()).use { jos ->
        val entries = mapOf(
            "org/jetbrains/kotlin/backend/konan/driver/phases/TopLevelPhasesKt.class" to
                buildSyntheticTopLevelPhasesClass(),
            "org/jetbrains/kotlin/backend/konan/CachedLibraries.class" to
                buildSyntheticCachedLibrariesClass(),
            "org/jetbrains/kotlin/backend/konan/CachedLibraries\$Companion.class" to
                buildSyntheticCachedLibrariesCompanionClass(),
            "org/jetbrains/kotlin/backend/common/lower/optimizations/PropertyAccessorInlineLowering.class" to
                buildSyntheticPropertyAccessorInlineClass(),
            "org/jetbrains/kotlin/cli/utilities/MainKt.class" to buildMainKtClassBytes()
        )
        for ((name, bytes) in entries) {
            jos.putNextEntry(JarEntry(name))
            jos.write(bytes)
            jos.closeEntry()
        }
    }
}

private fun buildMainKtClassBytes(): ByteArray {
    val cp = mutableListOf<ByteArray>()
    fun u8(s: String): Int {
        val b = s.toByteArray(Charsets.UTF_8)
        cp.add(ByteArrayOutputStream().apply {
            write(1); write((b.size ushr 8) and 0xFF); write(b.size and 0xFF); write(b)
        }.toByteArray())
        return cp.size
    }
    fun u2(tag: Int, a: Int): Int {
        cp.add(byteArrayOf(tag.toByte(), ((a ushr 8) and 0xFF).toByte(), (a and 0xFF).toByte()))
        return cp.size
    }
    fun pair(tag: Int, a: Int, b: Int): Int {
        cp.add(byteArrayOf(tag.toByte(), ((a ushr 8) and 0xFF).toByte(), (a and 0xFF).toByte(), ((b ushr 8) and 0xFF).toByte(), (b and 0xFF).toByte()))
        return cp.size
    }

    val thisCls = u2(7, u8("org/jetbrains/kotlin/cli/utilities/MainKt"))
    val objCls = u2(7, u8("java/lang/Object"))
    val sysCls = u2(7, u8("java/lang/System"))
    val psCls = u2(7, u8("java/io/PrintStream"))
    val strCls = u2(7, u8("java/lang/String"))
    val fisCls = u2(7, u8("java/io/FileInputStream"))

    val sysOutRef = pair(9, sysCls, pair(12, u8("out"), u8("Ljava/io/PrintStream;")))
    val printlnRef = pair(10, psCls, pair(12, u8("println"), u8("(Ljava/lang/String;)V")))
    val getPropRef = pair(10, sysCls, pair(12, u8("getProperty"), u8("(Ljava/lang/String;)Ljava/lang/String;")))
    val getEnvRef = pair(10, sysCls, pair(12, u8("getenv"), u8("(Ljava/lang/String;)Ljava/lang/String;")))
    val exitRef = pair(10, sysCls, pair(12, u8("exit"), u8("(I)V")))
    val equalsRef = pair(10, strCls, pair(12, u8("equals"), u8("(Ljava/lang/Object;)Z")))
    val startsWithRef = pair(10, strCls, pair(12, u8("startsWith"), u8("(Ljava/lang/String;)Z")))
    val substringRef = pair(10, strCls, pair(12, u8("substring"), u8("(I)Ljava/lang/String;")))
    val strBytesInitRef = pair(10, strCls, pair(12, u8("<init>"), u8("([B)V")))
    val containsRef = pair(10, strCls, pair(12, u8("contains"), u8("(Ljava/lang/CharSequence;)Z")))
    val fisInitRef = pair(10, fisCls, pair(12, u8("<init>"), u8("(Ljava/lang/String;)V")))
    val fisReadAllRef = pair(10, fisCls, pair(12, u8("readAllBytes"), u8("()[B")))
    val fisCloseRef = pair(10, fisCls, pair(12, u8("close"), u8("()V")))

    val strKonanHome = u2(8, u8("konan.home"))
    val strKonanData = u2(8, u8("KONAN_DATA_DIR"))
    val strBlacklisted = u2(8, u8("TEST_BLACKLISTED"))
    val strFail = u2(8, u8("--fail"))
    val strAt = u2(8, u8("@"))

    val mName = u8("main")
    val mDesc = u8("([Ljava/lang/String;)V")
    val codeIdx = u8("Code")

    val code = ByteArrayOutputStream()
    fun u16(v: Int) { code.write((v ushr 8) and 0xFF); code.write(v and 0xFF) }
    // System.out.println(System.getProperty("konan.home"))
    code.write(0xB2); u16(sysOutRef); code.write(0x12); code.write(strKonanHome); code.write(0xB8); u16(getPropRef); code.write(0xB6); u16(printlnRef)
    // System.out.println(System.getenv("KONAN_DATA_DIR"))
    code.write(0xB2); u16(sysOutRef); code.write(0x12); code.write(strKonanData); code.write(0xB8); u16(getEnvRef); code.write(0xB6); u16(printlnRef)
    // System.out.println(System.getenv("TEST_BLACKLISTED"))
    code.write(0xB2); u16(sysOutRef); code.write(0x12); code.write(strBlacklisted); code.write(0xB8); u16(getEnvRef); code.write(0xB6); u16(printlnRef)
    // int i = 0;
    code.write(0x03); code.write(0x3C) // iconst_0; istore_1
    val loopStart = code.size()
    // if (i >= args.length) goto end
    code.write(0x1B); code.write(0x2A); code.write(0xBE) // iload_1; aload_0; arraylength
    val cmpPos = code.size()
    code.write(0xA2); u16(0) // placeholder if_icmpge
    // System.out.println(args[i])
    code.write(0xB2); u16(sysOutRef); code.write(0x2A); code.write(0x1B); code.write(0x32); code.write(0xB6); u16(printlnRef)
    // if ("--fail".equals(args[i])) System.exit(7)
    code.write(0x12); code.write(strFail); code.write(0x2A); code.write(0x1B); code.write(0x32); code.write(0xB6); u16(equalsRef)
    code.write(0x99); u16(8) // ifeq +8
    code.write(0x10); code.write(7); code.write(0xB8); u16(exitRef)
    // if (args[i].startsWith("@")) { read file; if (content.contains("--fail")) System.exit(7); }
    code.write(0x2A); code.write(0x1B); code.write(0x32); code.write(0x12); code.write(strAt); code.write(0xB6); u16(startsWithRef)
    val ifNotAtPos = code.size()
    code.write(0x99); u16(0) // placeholder ifeq skipAtCheck
    code.write(0xBB); u16(strCls); code.write(0x59) // new String; dup
    code.write(0xBB); u16(fisCls); code.write(0x59) // new FileInputStream; dup
    code.write(0x2A); code.write(0x1B); code.write(0x32); code.write(0x04); code.write(0xB6); u16(substringRef) // args[i].substring(1)
    code.write(0xB7); u16(fisInitRef) // FileInputStream(path)
    code.write(0x4D) // astore_2 (fis)
    code.write(0x2C); code.write(0xB6); u16(fisReadAllRef) // fis.readAllBytes()
    code.write(0xB7); u16(strBytesInitRef) // new String(bytes)
    code.write(0x2C); code.write(0xB6); u16(fisCloseRef) // fis.close()
    code.write(0x12); code.write(strFail); code.write(0xB6); u16(containsRef) // content.contains("--fail")
    code.write(0x99); u16(8) // ifeq +8
    code.write(0x10); code.write(7); code.write(0xB8); u16(exitRef)
    val skipAtCheckPos = code.size()
    // i++; goto loopStart
    code.write(0x84); code.write(1); code.write(1)
    val gotoPos = code.size()
    val backRel = loopStart - gotoPos
    code.write(0xA7); u16(backRel)
    val endPos = code.size()
    code.write(0xB1) // return

    val codeArr = code.toByteArray()
    val fwdRel = endPos - cmpPos
    codeArr[cmpPos + 1] = ((fwdRel ushr 8) and 0xFF).toByte()
    codeArr[cmpPos + 2] = (fwdRel and 0xFF).toByte()
    val skipAtRel = skipAtCheckPos - ifNotAtPos
    codeArr[ifNotAtPos + 1] = ((skipAtRel ushr 8) and 0xFF).toByte()
    codeArr[ifNotAtPos + 2] = (skipAtRel and 0xFF).toByte()

    val baos = ByteArrayOutputStream()
    DataOutputStream(baos).use { dos ->
        dos.writeInt(0xCAFEBABE.toInt())
        dos.writeShort(0); dos.writeShort(49)
        dos.writeShort(cp.size + 1); cp.forEach { dos.write(it) }
        dos.writeShort(0x0021); dos.writeShort(thisCls); dos.writeShort(objCls)
        dos.writeShort(0); dos.writeShort(0); dos.writeShort(1)
        dos.writeShort(0x0009); dos.writeShort(mName); dos.writeShort(mDesc); dos.writeShort(1)
        dos.writeShort(codeIdx); dos.writeInt(12 + codeArr.size)
        dos.writeShort(7); dos.writeShort(3); dos.writeInt(codeArr.size); dos.write(codeArr)
        dos.writeShort(0); dos.writeShort(0); dos.writeShort(0)
    }
    return baos.toByteArray()
}
