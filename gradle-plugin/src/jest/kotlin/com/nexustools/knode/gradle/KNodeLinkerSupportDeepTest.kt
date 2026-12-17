package com.nexustools.knode.gradle

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import org.gradle.api.GradleException
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.Properties

@JestSuite
val kNodeLinkerSupportDeepSuite = jestSuite("KNodeLinkerSupportDeep") {
    describe("KNodeNativeLinkerSupport ELF64/COFF symbols, forced export bridges, and option normalization") {
        it("resolves forced export bridges and renders IR across Windows, Linux, and macOS targets") {
            val bridges = KNodeNativeLinkerSupport.resolveForcedExportBridges(
                definedSymbols = setOf(
                    "already_exported",
                    "_already_mac",
                    "kfun:com.example#registerFs(){}",
                    "_kfun:com.example#registerMac(){}",
                    "unrelated_sym"
                ),
                forcedExportSymbols = listOf("", "already_exported", "already_mac", "register_fs", "register_mac", "missing_fn"),
                isMacOs = true
            )
            expect(bridges).toEqual(
                listOf(
                    "register_fs" to "kfun:com.example#registerFs(){}",
                    "register_mac" to "_kfun:com.example#registerMac(){}"
                )
            )
            expect(
                KNodeNativeLinkerSupport.resolveForcedExportBridges(emptySet(), listOf("a"), isMacOs = false)
            ).toHaveLength(0)

            val winIr = KNodeNativeLinkerSupport.renderForcedExportBridgeIr("mingwX64", listOf("reg_fs" to "kfun:a#b\"c\\d(){}"))
            expect(winIr).toContain("target triple = \"x86_64-pc-windows-gnu\"")
            expect(winIr).toContain("define dllexport void @\"reg_fs\"()")
            expect(winIr).toContain("kfun:a#b\\22c\\5Cd(){}")

            val linuxArmIr = KNodeNativeLinkerSupport.renderForcedExportBridgeIr("linuxArm64", listOf("reg_net" to "kfun:a#net(){}"))
            expect(linuxArmIr).toContain("target triple = \"aarch64-unknown-linux-gnu\"")
            expect(linuxArmIr).toContain("define dso_local void @\"reg_net\"()")

            val linuxX64Ir = KNodeNativeLinkerSupport.renderForcedExportBridgeIr("linuxX64", listOf("reg_x64" to "kfun:a#x64(){}"))
            expect(linuxX64Ir).toContain("target triple = \"x86_64-unknown-linux-gnu\"")

            val macArmIr = KNodeNativeLinkerSupport.renderForcedExportBridgeIr(
                "macosArm64",
                listOf("reg_a" to "_kfun:a#regA(){}", "reg_b" to "kfun:b#regB(){}")
            )
            expect(macArmIr).toContain("target triple = \"arm64-apple-macos11.0\"")
            expect(macArmIr).toContain("declare void @\"kfun:a#regA(){}\"()")
            expect(macArmIr).toContain("declare void @\"\\01kfun:b#regB(){}\"()")
            expect(macArmIr).toContain("define void @\"reg_a\"()")

            val macX64Ir = KNodeNativeLinkerSupport.renderForcedExportBridgeIr("macosX64", listOf("reg_m" to "_kfun:m#regM(){}"))
            expect(macX64Ir).toContain("target triple = \"x86_64-apple-macos11.0\"")

            expect {
                KNodeNativeLinkerSupport.renderForcedExportBridgeIr("iosArm64", listOf("reg" to "kfun:x#y(){}"))
            }.toThrow(GradleException::class)
        }

        it("parses ELF64 and COFF objects for bridge synthesis, weak -bigobj exports, and normalizes ld options") {
            val tmpDir = Files.createTempDirectory("knode-linker-deep-").toFile()
            try {
                // normalizeDirectLdOptions for both Linux (isMac=false) and macOS (isMac=true)
                val macOpts = KNodeNativeLinkerSupport.normalizeDirectLdOptions(
                    listOf("-Wl,-framework,Security", "-static-libgcc", "-pthread", "--defsym", "__cxa_demangle=x"),
                    isMac = true
                )
                expect(macOpts).toEqual(listOf("-framework", "Security", "-static-libgcc", "-pthread", "--defsym", "__cxa_demangle=x"))

                val linuxOpts = KNodeNativeLinkerSupport.normalizeDirectLdOptions(
                    listOf("-Wl,-rpath,/opt", "-static-libgcc", "-static-libstdc++", "-pthread", "--defsym", "__cxa_demangle=foo", "--defsym=__cxa_demangle=bar", "-lz"),
                    isMac = false
                )
                expect(linuxOpts).toEqual(listOf("-rpath", "/opt", "-lpthread", "-lz"))

                // Synthetic ELF64 .o with defined STB_GLOBAL and STB_WEAK symbols + undefined symbol
                val elfObj = File(tmpDir, "elf.o").apply {
                    writeBytes(buildElf64Object(listOf("already_here", "kfun:demo#registerElf(){}")))
                }
                val fakeLlvm = File(tmpDir, "llvm").apply { mkdirs() }
                // Empty forced list / empty objects short-circuits
                expect(
                    KNodeNativeLinkerSupport.buildForcedExportBridgeObject(fakeLlvm, "linuxX64", emptyList(), listOf("a"), tmpDir)
                ).toBeNull()
                // Exact symbol already defined in ELF -> no bridge needed (returns null)
                expect(
                    KNodeNativeLinkerSupport.buildForcedExportBridgeObject(fakeLlvm, "linuxX64", listOf(elfObj), listOf("already_here"), tmpDir)
                ).toBeNull()
                // Missing C symbol matching kfun in ELF -> emits forced_export_bridges.ll before failing on missing clang
                val bridgeWork = File(tmpDir, "bridge-work")
                expect {
                    KNodeNativeLinkerSupport.buildForcedExportBridgeObject(
                        fakeLlvm,
                        "linuxX64",
                        listOf(elfObj),
                        listOf("register_elf"),
                        bridgeWork
                    )
                }.toThrow(GradleException::class)
                val emittedLl = File(bridgeWork, "forced_export_bridges.ll")
                expect(emittedLl.isFile).toBe(true)
                expect(emittedLl.readText()).toContain("define dso_local void @\"register_elf\"()")

                // Synthetic COFF weak exports in -bigobj format (weak fn + COMDAT data) + empty weak .def
                val emptyDef = File(tmpDir, "empty.def")
                expect(KNodeNativeLinkerSupport.writeWindowsWeakExportsDef(listOf(elfObj), emptyDef)).toBe(0)
                expect(emptyDef.exists()).toBe(false)

                val bigWeakObj = File(tmpDir, "bigweak.o").apply { writeBytes(buildBigObjWeakCoff()) }
                val bigDef = File(tmpDir, "bigweak.def")
                expect(KNodeNativeLinkerSupport.writeWindowsWeakExportsDef(listOf(bigWeakObj), bigDef)).toBe(2)
                val defText = bigDef.readText()
                expect(defText).toContain("  Kotlin_big_code\n")
                expect(defText).toContain("  Kotlin_big_comdat DATA")

                // COFF defined symbols bridge check on mingwX64
                expect {
                    KNodeNativeLinkerSupport.buildForcedExportBridgeObject(
                        fakeLlvm,
                        "mingwX64",
                        listOf(bigWeakObj),
                        listOf("big_win_entry"),
                        File(tmpDir, "win-bridge")
                    )
                }.toThrow(GradleException::class)
                expect(File(tmpDir, "win-bridge/forced_export_bridges.ll").readText())
                    .toContain("define dllexport void @\"big_win_entry\"()")

                // Headless Windows system libs omit GUI libraries while supporting extra libs + multi-arch triples
                expect(KNodeNativeLinkerSupport.WINDOWS_SYSTEM_LIBS).not.toContain("gdi32")
                expect(KNodeNativeLinkerSupport.WINDOWS_SYSTEM_LIBS).not.toContain("user32")
                expect(KNodeNativeLinkerSupport.WINDOWS_SYSTEM_LIBS).not.toContain("opengl32")
                expect(KNodeNativeLinkerSupport.mergedWindowsSystemLibs(listOf("gdi32", "-luser32")))
                    .toContain("gdi32")
                expect(KNodeNativeLinkerSupport.llvmTripleForKonanTarget("mingwArm64"))
                    .toBe("aarch64-pc-windows-gnu")
                expect(KNodeNativeLinkerSupport.windowsLldMachineFlag("mingwX86"))
                    .toBe("/machine:x86")
            } finally {
                tmpDir.deleteRecursively()
            }
        }
    }

    describe("KNodeNativeLinkerSupport konanHome, properties, process execution, and link guards") {
        it("validates toolchain discovery, platform linkerOpts collection, file helpers, and linker error paths") {
            val tmpDir = Files.createTempDirectory("knode-linker-env-").toFile()
            try {
                // collectGroupAndPlatformLinkerOpts recursively across platform klibs
                val konanHome = File(tmpDir, "konan-home").apply {
                    File(this, "konan").mkdirs()
                    File(this, "konan/konan.properties").writeText("llvmHome.mingw_x64=llvm-mingw\n")
                    val platDir = File(this, "klib/platform/linux_x64")
                    File(platDir, "org.jetbrains.kotlin.native.platform.a/default").mkdirs()
                    File(platDir, "org.jetbrains.kotlin.native.platform.a/default/manifest").writeText(
                        "unique_name=org.jetbrains.kotlin.native.platform.a\ndepends=org.jetbrains.kotlin.native.platform.b\nlinkerOpts.linux_x64=-la\n"
                    )
                    File(platDir, "org.jetbrains.kotlin.native.platform.b/default").mkdirs()
                    File(platDir, "org.jetbrains.kotlin.native.platform.b/default/manifest").writeText(
                        "unique_name=org.jetbrains.kotlin.native.platform.b\nlinkerOpts.linux_x64=-lb\n"
                    )
                }
                val loadedProps = KNodeNativeLinkerSupport.loadKonanProperties(konanHome)
                expect(loadedProps.getProperty("llvmHome.mingw_x64")).toBe("llvm-mingw")
                expect { KNodeNativeLinkerSupport.loadKonanProperties(File(tmpDir, "no-konan")) }.toThrow(GradleException::class)

                val klibInfo = KNodeKlibManifestInfo(
                    File(tmpDir, "mod.klib"),
                    "com.nexustools.knode.modules:net",
                    depends = listOf("org.jetbrains.kotlin.native.platform.a"),
                    linkerOpts = listOf("-lmod")
                )
                val opts = KNodeNativeLinkerSupport.collectGroupAndPlatformLinkerOpts(listOf(klibInfo), konanHome, "linuxX64")
                expect(opts).toEqual(listOf("-lmod", "-la", "-lb"))

                val depsDir = File(tmpDir, "deps").apply { mkdirs() }
                expect { KNodeNativeLinkerSupport.resolveLlvmHomeDir(Properties(), depsDir, "linux_x64") }
                    .toThrow(GradleException::class)
                expect { KNodeNativeLinkerSupport.resolveLlvmHomeDir(loadedProps, depsDir, "mingw_x64") }
                    .toThrow(GradleException::class)
                val llvmDir = File(depsDir, "llvm-mingw").apply {
                    File(this, "bin").mkdirs()
                    val toolName = if (KNodeKonanCompilerShim.isWindowsHost()) "clang++.exe" else "clang++"
                    File(this, "bin/$toolName").writeText("stub")
                }
                expect(KNodeNativeLinkerSupport.resolveLlvmHomeDir(loadedProps, depsDir, "mingw_x64")).toEqual(llvmDir)
                expect(KNodeNativeLinkerSupport.resolveLlvmTool(llvmDir, "clang++").isFile).toBe(true)
                expect { KNodeNativeLinkerSupport.resolveLlvmTool(llvmDir, "ld.lld") }.toThrow(GradleException::class)

                // firstExistingFile, cleanDirectory, linkOrCopyArtifact
                val f1 = File(tmpDir, "missing.o")
                val f2 = File(tmpDir, "present.o").apply { writeText("obj-data") }
                expect(KNodeNativeLinkerSupport.firstExistingFile(f1, f2)).toEqual(f2)
                expect { KNodeNativeLinkerSupport.firstExistingFile(f1) }.toThrow(GradleException::class)

                val linkedDst = File(tmpDir, "links/linked.o")
                KNodeNativeLinkerSupport.linkOrCopyArtifact(f2, linkedDst)
                KNodeNativeLinkerSupport.linkOrCopyArtifact(f2, linkedDst)
                expect(linkedDst.readText()).toBe("obj-data")

                // runProcessOutput on java executable (success and failure)
                val javaBin = File(
                    System.getProperty("java.home"),
                    if (KNodeKonanCompilerShim.isWindowsHost()) "bin/java.exe" else "bin/java"
                )
                val verOut = KNodeNativeLinkerSupport.runProcessOutput(listOf(javaBin.absolutePath, "-version"))
                expect(verOut.lowercase()).toContain("version")
                expect {
                    KNodeNativeLinkerSupport.runProcessOutput(listOf(javaBin.absolutePath, "--no-such-knode-flag"))
                }.toThrow(GradleException::class)

                // Linker guards for Linux/Windows missing properties or unsupported targets
                expect {
                    KNodeNativeLinkerSupport.linkWindowsSharedLibrary(
                        llvmHomeDir = llvmDir,
                        dependenciesDir = depsDir,
                        konanProps = Properties(),
                        konanTarget = "mingw_x64",
                        objectFiles = emptyList(),
                        staticArchives = emptyList(),
                        platformStaticArchives = emptyList(),
                        upstreamLibraries = emptyList(),
                        extraLinkerOpts = emptyList(),
                        forcedExportSymbols = emptyList(),
                        weakExportsDefFile = null,
                        outDll = File(tmpDir, "out.dll"),
                        outImplib = File(tmpDir, "out.dll.a"),
                        strip = false
                    )
                }.toThrow(GradleException::class)

                // Add ld.lld stub so linkLinuxSharedLibrary validates targetSysRoot / libGcc / archEmul
                val ldLldName = if (KNodeKonanCompilerShim.isWindowsHost()) "ld.lld.exe" else "ld.lld"
                File(llvmDir, "bin/$ldLldName").writeText("stub")
                val linuxProps = Properties().apply {
                    setProperty("targetSysRoot.linux_x64", "sysroot")
                    setProperty("libGcc.linux_x64", "lib/gcc")
                }
                val sysRoot = File(depsDir, "sysroot").apply {
                    File(this, "usr/lib64").mkdirs()
                    File(this, "usr/lib64/crti.o").writeText("")
                    File(this, "usr/lib64/crtn.o").writeText("")
                    File(this, "lib/gcc").mkdirs()
                }
                expect(sysRoot.isDirectory).toBe(true)
                expect {
                    KNodeNativeLinkerSupport.linkLinuxSharedLibrary(
                        llvmHomeDir = llvmDir,
                        dependenciesDir = depsDir,
                        konanProps = Properties(),
                        konanTarget = "linux_x64",
                        groupId = "knode",
                        soName = "libknode.so",
                        objectFiles = emptyList(),
                        staticArchives = emptyList(),
                        platformStaticArchives = emptyList(),
                        upstreamSos = emptyList(),
                        extraLinkerOpts = emptyList(),
                        forcedExportSymbols = emptyList(),
                        outSo = File(tmpDir, "libknode.so"),
                        strip = false
                    )
                }.toThrow(GradleException::class)
                expect {
                    KNodeNativeLinkerSupport.linkLinuxSharedLibrary(
                        llvmHomeDir = llvmDir,
                        dependenciesDir = depsDir,
                        konanProps = linuxProps,
                        konanTarget = "linux_mips64",
                        groupId = "knode",
                        soName = "libknode.so",
                        objectFiles = emptyList(),
                        staticArchives = emptyList(),
                        platformStaticArchives = emptyList(),
                        upstreamSos = emptyList(),
                        extraLinkerOpts = emptyList(),
                        forcedExportSymbols = emptyList(),
                        outSo = File(tmpDir, "libknode.so"),
                        strip = false
                    )
                }.toThrow(GradleException::class)
                // COFF undefined symbol inspection & dead platform stub IR emission across Windows arches
                val stubCoff = File(tmpDir, "stubtest.o").apply { writeBytes(buildCoffWithUndefinedAndDefined()) }
                val (undefs, defs) = KNodeWindowsCoffObjectPartitioner().collectUndefinedAndDefinedSymbolsFromObject(stubCoff)
                expect(undefs).toContain("missing_win_api")
                expect(undefs).toContain("__imp_missing_imp_api")
                expect(defs).toContain("defined_win_api")
                val deadStubProps = Properties().apply { setProperty("targetSysRoot.mingw_arm64", "sysroot-arm64") }
                File(depsDir, "sysroot-arm64").mkdirs()
                val deadWork = File(tmpDir, "dead-work")
                expect {
                    KNodeNativeLinkerSupport.buildWindowsPlatformDeadIntrinsicStubObject(
                        llvmHomeDir = llvmDir,
                        dependenciesDir = depsDir,
                        konanProps = deadStubProps,
                        konanTarget = "mingwArm64",
                        objectFiles = listOf(stubCoff),
                        alreadyBuiltPlatformArchives = emptyList(),
                        upstreamLibs = emptyList(),
                        klibOpts = emptyList(),
                        workDir = deadWork
                    )
                }.toThrow(GradleException::class)
                val deadLl = File(deadWork, "dead_platform_stubs.ll").readText()
                expect(deadLl).toContain("target triple = \"aarch64-pc-windows-gnu\"")
                expect(deadLl).toContain("define hidden void @\"missing_win_api\"()")
                expect(deadLl).toContain("@\"__imp_missing_imp_api\" = hidden global ptr @\"__knode_win_dead_stub\"")
                expect(deadLl).not.toContain("defined_win_api")
            } finally {
                tmpDir.deleteRecursively()
            }
        }
    }
}

private fun putLe16(buf: ByteArray, off: Int, v: Int) {
    buf[off] = (v and 0xFF).toByte()
    buf[off + 1] = ((v ushr 8) and 0xFF).toByte()
}

private fun putLe32(buf: ByteArray, off: Int, v: Int) {
    buf[off] = (v and 0xFF).toByte()
    buf[off + 1] = ((v ushr 8) and 0xFF).toByte()
    buf[off + 2] = ((v ushr 16) and 0xFF).toByte()
    buf[off + 3] = ((v ushr 24) and 0xFF).toByte()
}

private fun putLe64(buf: ByteArray, off: Int, v: Long) {
    for (i in 0 until 8) {
        buf[off + i] = ((v ushr (i * 8)) and 0xFFL).toByte()
    }
}

private fun buildElf64Object(definedGlobalNames: List<String>): ByteArray {
    val strTab = ByteArrayOutputStream().apply { write(0) }
    val nameOffsets = definedGlobalNames.map { name ->
        val off = strTab.size()
        strTab.write(name.toByteArray(Charsets.UTF_8))
        strTab.write(0)
        off
    }
    val undefOff = strTab.size()
    strTab.write("undef_sym".toByteArray(Charsets.UTF_8))
    strTab.write(0)
    val strBytes = strTab.toByteArray()

    val symCount = 1 + definedGlobalNames.size + 1
    val symBytes = ByteArray(symCount * 24)
    definedGlobalNames.forEachIndexed { idx, _ ->
        val off = (idx + 1) * 24
        putLe32(symBytes, off, nameOffsets[idx])
        symBytes[off + 4] = ((if (idx % 2 == 0) 1 else 2) shl 4).toByte() // STB_GLOBAL or STB_WEAK
        putLe16(symBytes, off + 6, 1) // defined in section 1
    }
    val uOff = (1 + definedGlobalNames.size) * 24
    putLe32(symBytes, uOff, undefOff)
    symBytes[uOff + 4] = (1 shl 4).toByte()
    putLe16(symBytes, uOff + 6, 0) // SHN_UNDEF

    val shOff = 64
    val strDataOff = shOff + 3 * 64
    val symDataOff = strDataOff + strBytes.size
    val out = ByteArray(symDataOff + symBytes.size)

    // ELF64 header
    out[0] = 0x7F; out[1] = 'E'.code.toByte(); out[2] = 'L'.code.toByte(); out[3] = 'F'.code.toByte()
    out[4] = 2; out[5] = 1; out[6] = 1
    putLe16(out, 16, 1)
    putLe64(out, 40, shOff.toLong())
    putLe16(out, 58, 64)
    putLe16(out, 60, 3)

    // Section 1: SHT_STRTAB (type 3)
    val s1 = shOff + 64
    putLe32(out, s1 + 4, 3)
    putLe64(out, s1 + 24, strDataOff.toLong())
    putLe64(out, s1 + 32, strBytes.size.toLong())

    // Section 2: SHT_SYMTAB (type 2), link=1, entsize=24
    val s2 = shOff + 128
    putLe32(out, s2 + 4, 2)
    putLe64(out, s2 + 24, symDataOff.toLong())
    putLe64(out, s2 + 32, symBytes.size.toLong())
    putLe32(out, s2 + 40, 1)
    putLe64(out, s2 + 56, 24L)

    strBytes.copyInto(out, strDataOff)
    symBytes.copyInto(out, symDataOff)
    return out
}

private fun buildBigObjWeakCoff(): ByteArray {
    val strTab = ByteArrayOutputStream().apply { write(ByteArray(4)) }
    fun addStr(s: String): Int {
        val o = strTab.size()
        strTab.write(s.toByteArray(Charsets.UTF_8))
        strTab.write(0)
        return o
    }
    val weakCodeOff = addStr("Kotlin_big_code")
    val comdatDataOff = addStr("Kotlin_big_comdat")
    val targetCodeOff = addStr("big_target_fn")
    val winKfunOff = addStr("kfun:demo#bigWinEntry(){}")
    val strBytes = strTab.toByteArray()
    putLe32(strBytes, 0, strBytes.size)

    // 2 sections: 1=.text (code), 2=.rdata (COMDAT 0x1000 data)
    // 5 sym slots (20B each):
    // 0: big_target_fn (sec 1, external)
    // 1: Kotlin_big_code (weak external sc=105, aux=1 -> targetIdx=0)
    // 2: aux pointing to slot 0
    // 3: Kotlin_big_comdat (sc=2, sec=2 COMDAT)
    // 4: kfun:demo#bigWinEntry(){} (sc=2, sec=1)
    val secOff = 56
    val symOff = secOff + 2 * 40
    val strOff = symOff + 5 * 20
    val out = ByteArray(strOff + strBytes.size)

    putLe16(out, 0, 0)
    putLe16(out, 2, 0xFFFF)
    putLe16(out, 6, KNodeWindowsCoffObjectPartitioner.IMAGE_FILE_MACHINE_AMD64)
    putLe32(out, 44, 2)
    putLe32(out, 48, symOff)
    putLe32(out, 52, 5)

    ".text".toByteArray(Charsets.US_ASCII).copyInto(out, secOff)
    putLe32(out, secOff + 36, 0x60000020)
    ".rdata".toByteArray(Charsets.US_ASCII).copyInto(out, secOff + 40)
    putLe32(out, secOff + 40 + 36, 0x40001040)

    fun writeBig(slot: Int, nameOff: Int, sec: Int, type: Int, sc: Int, aux: Int) {
        val o = symOff + slot * 20
        putLe32(out, o + 4, nameOff)
        putLe32(out, o + 12, sec)
        putLe16(out, o + 16, type)
        out[o + 18] = sc.toByte()
        out[o + 19] = aux.toByte()
    }
    writeBig(0, targetCodeOff, 1, 0x20, 2, 0)
    writeBig(1, weakCodeOff, 0, 0, 105, 1)
    putLe32(out, symOff + 2 * 20, 0) // aux target slot 0
    writeBig(3, comdatDataOff, 2, 0, 2, 0)
    writeBig(4, winKfunOff, 1, 0x20, 2, 0)

    strBytes.copyInto(out, strOff)
    return out
}

private fun buildCoffWithUndefinedAndDefined(): ByteArray {
    val strTab = ByteArrayOutputStream().apply { write(ByteArray(4)) }
    fun addStr(s: String): Int {
        val o = strTab.size()
        strTab.write(s.toByteArray(Charsets.UTF_8))
        strTab.write(0)
        return o
    }
    val defOff = addStr("defined_win_api")
    val undefOff = addStr("missing_win_api")
    val impOff = addStr("__imp_missing_imp_api")
    val strBytes = strTab.toByteArray()
    putLe32(strBytes, 0, strBytes.size)

    // Standard COFF: 1 section (.text), 3 symbols (18B each)
    val secOff = 20
    val symOff = secOff + 40
    val strOff = symOff + 3 * 18
    val out = ByteArray(strOff + strBytes.size)

    putLe16(out, 0, KNodeWindowsCoffObjectPartitioner.IMAGE_FILE_MACHINE_ARM64)
    putLe16(out, 2, 1) // 1 section
    putLe32(out, 8, symOff)
    putLe32(out, 12, 3)

    ".text".toByteArray(Charsets.US_ASCII).copyInto(out, secOff)
    putLe32(out, secOff + 36, 0x60000020)

    fun writeSym(slot: Int, nameOff: Int, sec: Int, type: Int) {
        val o = symOff + slot * 18
        putLe32(out, o + 4, nameOff)
        putLe16(out, o + 12, sec)
        putLe16(out, o + 14, type)
        out[o + 16] = 2.toByte() // IMAGE_SYM_CLASS_EXTERNAL
    }
    writeSym(0, defOff, 1, 0x20)
    writeSym(1, undefOff, 0, 0x20)
    writeSym(2, impOff, 0, 0)

    strBytes.copyInto(out, strOff)
    return out
}
