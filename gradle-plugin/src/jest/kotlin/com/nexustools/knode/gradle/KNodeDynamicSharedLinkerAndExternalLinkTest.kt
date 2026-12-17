package com.nexustools.knode.gradle

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import org.gradle.api.GradleException
import org.gradle.testfixtures.ProjectBuilder
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.tasks.KotlinNativeLink
import java.io.File
import java.nio.file.Files

internal abstract class FakeExternalExecLinkTask : KNodeExternalExecutableLinkTask() {
    var capturedTarget: String? = null
    var capturedOptimized: Boolean? = null
    var capturedOutFile: File? = null
    var capturedOverrideOutFile: File? = null
    var capturedStageSharedLibs: Boolean? = null
    var capturedRpaths: List<String> = emptyList()
    var capturedManifestFile: File? = null
    var capturedSharedLibsDir: File? = null
    var capturedSourceLinkTaskPath: String? = null

    override fun createDynamicLinker(): KNodeDynamicSharedLinker = object : KNodeDynamicSharedLinker() {
        override fun executeDynamicSharedLink(
            linkTask: KotlinNativeLink,
            targetName: String,
            isOptimized: Boolean,
            konanHomeDir: File,
            konanDataDir: File?,
            gradleUserHomePathValue: String,
            sharedLibsDir: File,
            manifestFile: File,
            outFile: File,
            destDir: File,
            overrideOutputFile: File?,
            extraRpaths: List<String>,
            stageSharedLibraries: Boolean,
            extraWindowsSystemLibs: List<String>
        ) {
            capturedSourceLinkTaskPath = linkTask.path
            capturedTarget = targetName
            capturedOptimized = isOptimized
            capturedOutFile = outFile
            capturedOverrideOutFile = overrideOutputFile
            capturedStageSharedLibs = stageSharedLibraries
            capturedRpaths = extraRpaths
            capturedManifestFile = manifestFile
            capturedSharedLibsDir = sharedLibsDir
            outFile.parentFile?.mkdirs()
            outFile.writeText("fake-linked-binary", Charsets.UTF_8)
        }
    }
}

@JestSuite
val kNodeDynamicSharedLinkerAndExternalLinkSuite = jestSuite("KNodeDynamicSharedLinkerAndExternalLink") {

    describe("KNodeBuildNativeSharedLibsTask union klibs and module stems planning") {
        it("deduplicates klibs across inputKlibs and additionalConsumerKlibs in topological order") {
            val tmpDir = Files.createTempDirectory("knode-union-plan-").toFile()
            try {
                val konanHome = File(tmpDir, "konan-home").apply {
                    File(this, "klib/common/stdlib/default").mkdirs()
                    File(this, "klib/common/stdlib/default/manifest").writeText("unique_name=stdlib\n")
                }

                fun writeKlib(name: String, uniqueName: String, depends: List<String>): File {
                    val dir = File(tmpDir, name)
                    File(dir, "default").mkdirs()
                    File(dir, "default/manifest").writeText(
                        buildString {
                            appendLine("unique_name=$uniqueName")
                            if (depends.isNotEmpty()) {
                                appendLine("depends=${depends.joinToString(" ")}")
                            }
                        }
                    )
                    return dir
                }

                val commonGui = writeKlib("gui/common", "com.nexustools.knode:common", listOf("stdlib"))
                val commonDaemonCopy = writeKlib("daemon/common", "com.nexustools.knode:common", listOf("stdlib"))
                val systemKlib = writeKlib("gui/system", "com.nexustools.knode:system", listOf("stdlib", "com.nexustools.knode:common"))
                val fsKlib = writeKlib("gui/fs", "com.nexustools.knode.modules:fs", listOf("stdlib", "com.nexustools.knode:common", "com.nexustools.knode:system"))
                val httpKlib = writeKlib("daemon/http", "com.nexustools.knode.modules:http", listOf("stdlib", "com.nexustools.knode:common", "com.nexustools.knode:system"))
                val netKlib = writeKlib("daemon/net", "com.nexustools.knode.modules:net", listOf("stdlib", "com.nexustools.knode:common", "com.nexustools.knode:system"))
                val daemonExtKlib = writeKlib("daemon/ext-daemon", "com.nexustools.knode.extensions:daemon", listOf("stdlib", "com.nexustools.knode:common", "com.nexustools.knode.modules:fs"))

                val project = ProjectBuilder.builder().withProjectDir(tmpDir).build()
                val task = project.tasks.register("unionShared", KNodeBuildNativeSharedLibsTask::class.java).get().apply {
                    konanTarget.set("linuxX64")
                    lazyLoadModules.set(false)
                    optimized.set(false)
                    konanHomePath.set(konanHome.absolutePath)
                    includedModuleStems.set(setOf("knode-mod-fs"))
                    additionalIncludedModuleStems.set(setOf("knode-mod-fs", "knode-mod-http"))
                    inputKlibs.from(commonGui, systemKlib, fsKlib)
                    additionalConsumerKlibs.from(commonDaemonCopy, httpKlib, netKlib, daemonExtKlib)
                    outputSharedLibsDir.set(File(tmpDir, "out-shared"))
                }

                // extraKlibFiles aliases additionalConsumerKlibs cleanly
                expect(task.extraKlibFiles.files).toEqual(task.additionalConsumerKlibs.files)

                val plans = task.resolveBuildPlans()
                val stems = plans.map { it.stem }

                // Each stem appears at most once; netKlib is excluded by union filter; fs + http + daemon ext included.
                expect(stems.distinct().size).toEqual(stems.size)
                expect(stems).toContain("klib")
                expect(stems).toContain("knode")
                expect(stems).toContain("knode-mod-fs")
                expect(stems).toContain("knode-mod-http")
                expect(stems).toContain("knode-ext-daemon")
                expect(stems).not.toContain("knode-mod-net")

                // Topological ordering: klib < knode < knode-mod-fs < knode-ext-daemon
                expect(stems.indexOf("klib")).toBeLessThan(stems.indexOf("knode"))
                expect(stems.indexOf("knode")).toBeLessThan(stems.indexOf("knode-mod-fs"))
                expect(stems.indexOf("knode-mod-fs")).toBeLessThan(stems.indexOf("knode-ext-daemon"))

                // Duplicate common klib appears once inside knode group
                val corePlan = plans.first { it.stem == "knode" }
                expect(corePlan.uniqueNames.count { it == "com.nexustools.knode:common" }).toEqual(1)
            } finally {
                tmpDir.deleteRecursively()
            }
        }
    }

    describe("KNodeDynamicSharedLinker argument construction and directory link flags") {
        it("computes per-OS rpaths, directory link args, and dynamic konanc args") {
            val tmpDir = Files.createTempDirectory("knode-dyn-linker-").toFile()
            try {
                val linker = KNodeDynamicSharedLinker()

                expect(linker.defaultRpathsForTarget("macosArm64")).toEqual(
                    listOf("@executable_path/../Frameworks", "@loader_path")
                )
                expect(linker.defaultRpathsForTarget("linuxX64")).toEqual(listOf("\$ORIGIN"))
                expect(linker.defaultRpathsForTarget("mingwX64")).toEqual(emptyList<String>())

                val macDir = File(tmpDir, "mac-libs").apply {
                    mkdirs()
                    File(this, "libklib.dylib").writeText("")
                    File(this, "libknode.dylib").writeText("")
                    File(this, "unrelated.txt").writeText("")
                }
                val macDirArgs = linker.computeDynamicLinkArgsForDirectory(macDir, "macosArm64")
                expect(macDirArgs).toContain("-L${macDir.absolutePath}")
                expect(macDirArgs).toContain("-rpath")
                expect(macDirArgs).toContain("@executable_path/../Frameworks")
                expect(macDirArgs).toContain("-lklib")
                expect(macDirArgs).toContain("-lknode")
                expect(macDirArgs).not.toContain("-lunrelated.txt")

                val winDir = File(tmpDir, "win-libs").apply {
                    mkdirs()
                    File(this, "klib.dll").writeText("")
                    File(this, "klib.dll.a").writeText("")
                    File(this, "knode.dll.a").writeText("")
                }
                val winDirArgs = linker.computeDynamicLinkArgsForDirectory(winDir, "mingwX64")
                expect(winDirArgs).toContain("-L${winDir.absolutePath}")
                expect(winDirArgs).toContain(File(winDir, "klib.dll.a").absolutePath)
                expect(winDirArgs).toContain(File(winDir, "knode.dll.a").absolutePath)
                expect(winDirArgs).not.toContain("-rpath")

                val linuxDir = File(tmpDir, "linux-libs").apply {
                    mkdirs()
                    File(this, "libknode-mod-fs.so").writeText("")
                }
                val linuxDirArgs = linker.computeDynamicLinkArgsForDirectory(linuxDir, "linuxX64")
                expect(linuxDirArgs).toContain("\$ORIGIN")
                expect(linuxDirArgs).toContain("-lknode-mod-fs")

                val konanHome = File(tmpDir, "konan").apply { mkdirs() }
                val manifest = File(tmpDir, "m.txt").apply {
                    writeText(
                        "${tmpDir.absolutePath}/common.klib\t${tmpDir.absolutePath}/facades/common-cache\n" +
                            "${KNodeBuildNativeSharedLibsTask.EXTRA_LINK_LIB_MARKER}\t${tmpDir.absolutePath}/klib-p1.dll.a\n"
                    )
                }
                val overriddenExe = File(tmpDir, "out/co-daemon.exe")
                val builtWinArgs = linker.buildDynamicLinkArgs(
                    baseArgs = listOf(
                        "-produce", "program",
                        "-o", "${tmpDir.absolutePath}/original.exe",
                        "-Xcache-directory=/stale/cache",
                        "-Xmake-per-file-cache",
                        "-l", "app.klib"
                    ),
                    externalArgs = listOf("-Xoverride-konan-properties=old=1"),
                    targetName = "mingwX64",
                    isOptimized = true,
                    konanHomeDir = konanHome,
                    manifestFile = manifest,
                    overrideOutputFile = overriddenExe
                )
                expect(builtWinArgs).not.toContain("${tmpDir.absolutePath}/original.exe")
                expect(builtWinArgs).not.toContain("/stale/cache")
                expect(builtWinArgs).not.toContain("-Xmake-per-file-cache")
                expect(builtWinArgs).not.toContain("old=1")
                expect(builtWinArgs).toContain("-o")
                expect(builtWinArgs).toContain(overriddenExe.absolutePath)
                expect(builtWinArgs).toContain("-Xcache-directory=${File(tmpDir, "facades").absolutePath}")
                expect(builtWinArgs).toContain("${tmpDir.absolutePath}/klib-p1.dll.a")
                expect(builtWinArgs).toContain("-Wl,--allow-multiple-definition")
                expect(builtWinArgs).toContain("-Xbinary=enableReleaseBinaryCache=true")

                val builtMacArgs = linker.buildDynamicLinkArgs(
                    baseArgs = listOf("-produce", "program", "-o", "${tmpDir.absolutePath}/orig-mac"),
                    externalArgs = emptyList(),
                    targetName = "macosArm64",
                    isOptimized = false,
                    konanHomeDir = konanHome,
                    manifestFile = manifest,
                    overrideOutputFile = File(tmpDir, "Contents/MacOS/daemon")
                )
                expect(builtMacArgs).toContain("-rpath @executable_path/../Frameworks")
                expect(builtMacArgs).toContain("-rpath @loader_path")
                expect(builtMacArgs).not.toContain("-Xbinary=enableReleaseBinaryCache=true")
            } finally {
                tmpDir.deleteRecursively()
            }
        }
    }

    describe("KNodeExternalExecutableLinkTask cross-project wiring and execution") {
        it("links external project KotlinNativeLink lazily without mutating source project") {
            val tmpDir = Files.createTempDirectory("knode-ext-link-task-").toFile()
            try {
                val root = ProjectBuilder.builder().withName("root").withProjectDir(tmpDir).build()
                val daemonProj = ProjectBuilder.builder().withName("daemon").withParent(root)
                    .withProjectDir(File(tmpDir, "daemon").apply { mkdirs() }).build()
                val guiProj = ProjectBuilder.builder().withName("gui").withParent(root)
                    .withProjectDir(File(tmpDir, "gui").apply { mkdirs() }).build()

                daemonProj.plugins.apply("org.jetbrains.kotlin.multiplatform")
                val daemonKmp = daemonProj.extensions.getByType(KotlinMultiplatformExtension::class.java)
                daemonKmp.mingwX64 {
                    binaries.executable {
                        baseName = "my-daemon"
                    }
                }
                @Suppress("DEPRECATION")
                (daemonProj as org.gradle.api.internal.project.ProjectInternal).evaluate()

                val sourceLink = daemonProj.tasks.getByName("linkDebugExecutableMingwX64") as KotlinNativeLink
                val originalSourceOut = sourceLink.outputFile.get()

                val konanHome = File(tmpDir, "konan-home").apply { mkdirs() }
                val sharedDir = File(tmpDir, "gui-shared").apply { mkdirs() }
                val manifestFile = File(tmpDir, "gui-manifest.txt").apply { writeText("") }
                val facadeDir = File(tmpDir, "gui-facades").apply { mkdirs() }

                val sharedTaskProvider = guiProj.tasks.register("guiSharedLibs", KNodeBuildNativeSharedLibsTask::class.java) {
                    konanTarget.set("mingwX64")
                    lazyLoadModules.set(false)
                    optimized.set(false)
                    konanHomePath.set(konanHome.absolutePath)
                    outputSharedLibsDir.set(sharedDir)
                    cachedLibrariesManifestFile.set(manifestFile)
                    facadeCacheRootDir.set(facadeDir)
                }

                val bundledExe = File(tmpDir, "gui/build/genericui/daemongui/mingwX64/debug/my-daemon.exe")
                val extLinkTask = guiProj.tasks.register("linkCoBundledDaemonDebugExecutableMingwX64", FakeExternalExecLinkTask::class.java).get().apply {
                    sourceLinkTaskPath.set(":daemon:linkDebugExecutableMingwX64")
                    sharedLibsTask.set(sharedTaskProvider)
                    konanTarget.set("mingwX64")
                    optimized.set(false)
                    outputExecutable.set(bundledExe)
                }

                // Conventions derive from sharedLibsTask and register task dependency automatically
                expect(extLinkTask.sharedLibsDir.get().asFile.absolutePath).toBe(sharedDir.absolutePath)
                expect(extLinkTask.cachedLibrariesManifestFile.get().asFile.absolutePath).toBe(manifestFile.absolutePath)
                expect(extLinkTask.facadeCacheRootDir.get().asFile.absolutePath).toBe(facadeDir.absolutePath)
                expect(extLinkTask.stageSharedLibraries.get()).toBe(false)
                val deps = extLinkTask.taskDependencies.getDependencies(extLinkTask).map { it.name }
                expect(deps).toContain("guiSharedLibs")

                extLinkTask.linkExternalExecutable()

                expect(extLinkTask.capturedSourceLinkTaskPath).toBe(":daemon:linkDebugExecutableMingwX64")
                expect(extLinkTask.capturedTarget).toBe("mingw_x64")
                expect(extLinkTask.capturedOptimized).toBe(false)
                expect(extLinkTask.capturedOverrideOutFile?.absolutePath).toBe(bundledExe.absolutePath)
                expect(extLinkTask.capturedStageSharedLibs).toBe(false)
                expect(extLinkTask.capturedManifestFile?.absolutePath).toBe(manifestFile.absolutePath)
                expect(bundledExe.isFile).toBe(true)

                // Source project's link task output remains untouched
                expect(sourceLink.outputFile.get().absolutePath).toBe(originalSourceOut.absolutePath)

                // Error validation paths
                val badPathTask = guiProj.tasks.register("badPathExtLink", FakeExternalExecLinkTask::class.java).get().apply {
                    sourceLinkTaskPath.set(":daemon:doesNotExist")
                    sharedLibsTask.set(sharedTaskProvider)
                    konanTarget.set("mingwX64")
                    optimized.set(false)
                    outputExecutable.set(File(tmpDir, "bad.exe"))
                }
                expect { badPathTask.linkExternalExecutable() }.toThrow(GradleException::class)

                val nonDesktopTask = guiProj.tasks.register("nonDesktopExtLink", FakeExternalExecLinkTask::class.java).get().apply {
                    sourceLinkTaskPath.set(":daemon:linkDebugExecutableMingwX64")
                    sharedLibsTask.set(sharedTaskProvider)
                    konanTarget.set("iosArm64")
                    optimized.set(false)
                    outputExecutable.set(File(tmpDir, "ios.kexe"))
                }
                expect { nonDesktopTask.linkExternalExecutable() }.toThrow(GradleException::class)
            } finally {
                tmpDir.deleteRecursively()
            }
        }
    }
}
