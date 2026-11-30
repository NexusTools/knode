package com.nexustools.knode.gradle

import com.nexustools.knode.jest.dsl.jestSuite
import org.gradle.api.GradleException
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

val kNodeCoffAndCatalogDeepSuite = jestSuite("KNodeCoffAndCatalogDeep") {
    describe("KNodeWindowsCoffObjectPartitioner -bigobj, overflow relocs, COMDAT, and AR error paths") {
        it("rejects corrupt AR headers, invalid member sizes, and truncated AR payloads") {
            val tmpDir = Files.createTempDirectory("knode-ar-err-").toFile()
            try {
                val partitioner = KNodeWindowsCoffObjectPartitioner()

                // Missing AR magic falls through to inspectCoffHeader -> unsupported magic error
                val notAr = File(tmpDir, "notar.bin").apply { writeBytes(ByteArray(32) { 1 }) }
                expect { partitioner.inspectInputFile(notAr) }.toThrow(GradleException::class)

                // Corrupt AR fmag bytes at +58/+59
                val badFmag = buildArMemberBytes("obj.o/", ByteArray(20)).also {
                    it[8 + 58] = 'X'.code.toByte()
                }
                val badFmagFile = File(tmpDir, "badfmag.a").apply { writeBytes(badFmag) }
                expect { partitioner.inspectInputFile(badFmagFile) }.toThrow(GradleException::class)

                // Invalid non-numeric member size
                val badSize = buildArMemberBytes("obj.o/", ByteArray(20)).also {
                    "NOTANUMBER".toByteArray(Charsets.US_ASCII).copyInto(it, 8 + 48)
                }
                val badSizeFile = File(tmpDir, "badsize.a").apply { writeBytes(badSize) }
                expect { partitioner.inspectInputFile(badSizeFile) }.toThrow(GradleException::class)

                // Truncated AR member payload
                val truncPayload = buildArMemberBytes("obj.o/", ByteArray(20)).copyOf(8 + 60 + 4)
                val truncFile = File(tmpDir, "trunc.a").apply { writeBytes(truncPayload) }
                expect { partitioner.inspectInputFile(truncFile) }.toThrow(GradleException::class)

                // Empty AR archive with only // and /SYM64/ returns (1, 0)
                val specialOnly = buildArMembers(listOf("//" to ByteArray(4), "/SYM64/" to ByteArray(4)))
                val specialFile = File(tmpDir, "special.a").apply { writeBytes(specialOnly) }
                expect(partitioner.inspectInputFile(specialFile)).toEqual(1 to 0)

                // partitionObjectsIntoArchive error when tool fails
                val javaBin = File(
                    System.getProperty("java.home"),
                    if (KNodeKonanCompilerShim.isWindowsHost()) "bin/java.exe" else "bin/java"
                )
                val monoObj = File(tmpDir, "mono.o").apply { writeBytes(buildBigObjCoffObject()) }
                val outArchive = File(tmpDir, "out/libbroken.a")
                expect {
                    partitioner.partitionObjectsIntoArchive(
                        objectFiles = listOf(monoObj),
                        llvmArExecutable = javaBin,
                        targetArchive = outArchive
                    )
                }.toThrow(GradleException::class)
                expect(outArchive.isFile).toBe(true)
            } finally {
                tmpDir.deleteRecursively()
            }
        }

        it("decomposes -bigobj COFF objects including COMDAT associative sections, .bss, abs, undef, and reloc overflow") {
            val partitioner = KNodeWindowsCoffObjectPartitioner()
            expect(partitioner.partitionSingleCoffObject(ByteArray(10))).toHaveLength(0)

            val bigObjBytes = buildBigObjCoffObject()
            val members = partitioner.partitionSingleCoffObject(bigObjBytes)
            expect(members).toHaveLength(1)

            val (secCount, symCount) = partitioner.inspectCoffHeader(members[0], "emitted-bigobj-part.o")
            // Should keep .text$long_fn_name + .bss$state_buf + COMDAT associative .rdata$assoc (3 sections), strip .debug$T & unreferenced internal section
            expect(secCount).toBe(3)
            expect(symCount).toBeGreaterThan(5)

            // Reloc overflow (IMAGE_SCN_LNK_NRELOC_OVFL with numRelocs == 0xFFFF) round-trips cleanly
            val ovflBytes = buildOverflowRelocStandardCoffObject()
            val ovflMembers = partitioner.partitionSingleCoffObject(ovflBytes)
            expect(ovflMembers).toHaveLength(1)
            expect(partitioner.inspectCoffHeader(ovflMembers[0], "ovfl.o").first).toBe(1)
        }
    }

    describe("KNodeNativeSharedLibraryCatalog platform discovery, cycle detection, extensions, and manifests") {
        it("discovers transitive platform klibs from disk, ranks intra-group items, and detects cycles") {
            val tmpDir = Files.createTempDirectory("knode-cat-deep-").toFile()
            try {
                val catalog = KNodeNativeSharedLibraryCatalog()
                val platRoot = File(tmpDir, "klib/platform/linux_x64").apply { mkdirs() }
                File(platRoot, "org.jetbrains.kotlin.native.platform.posix/default").mkdirs()
                File(platRoot, "org.jetbrains.kotlin.native.platform.posix/default/manifest").writeText(
                    "unique_name=org.jetbrains.kotlin.native.platform.posix\n" +
                        "depends=stdlib org.jetbrains.kotlin.native.platform.linux\n"
                )
                File(platRoot, "org.jetbrains.kotlin.native.platform.linux/default").mkdirs()
                File(platRoot, "org.jetbrains.kotlin.native.platform.linux/default/manifest").writeText(
                    "unique_name=org.jetbrains.kotlin.native.platform.linux\ndepends=stdlib\n"
                )

                val zipKlib = File(tmpDir, "app-ext.klib")
                ZipOutputStream(zipKlib.outputStream().buffered()).use { zos ->
                    zos.putNextEntry(ZipEntry("default/manifest"))
                    zos.write(
                        ("unique_name=com.nexustools.knode.extensions.websockets:client\n" +
                            "depends=org.jetbrains.kotlin.native.platform.posix com.nexustools.knode:common\n" +
                            "linkerOpts.linux_x64=-lpthread -ldl\n").toByteArray()
                    )
                    zos.closeEntry()
                }
                val parsedZip = KNodeKlibManifestInfo.readOrNull(zipKlib, "linuxX64")
                expect(parsedZip).toBeNotNull()
                expect(parsedZip?.linkerOpts).toEqual(listOf("-lpthread", "-ldl"))
                expect(KNodeKlibManifestInfo.readOrNull(File(tmpDir, "nonexistent.klib"), "linuxX64")).toBeNull()

                val manifests = listOf(
                    KNodeKlibManifestInfo(File(tmpDir, "coroutines.klib"), "org.jetbrains.kotlinx:kotlinx-coroutines-core", depends = listOf("org.jetbrains.kotlinx:atomicfu")),
                    KNodeKlibManifestInfo(File(tmpDir, "atomicfu.klib"), "org.jetbrains.kotlinx:atomicfu", depends = listOf("stdlib")),
                    KNodeKlibManifestInfo(File(tmpDir, "stdlib.klib"), "stdlib"),
                    KNodeKlibManifestInfo(File(tmpDir, "common.klib"), "com.nexustools.knode:common", depends = listOf("stdlib", "org.jetbrains.kotlinx:kotlinx-coroutines-core")),
                    KNodeKlibManifestInfo(File(tmpDir, "system.klib"), "com.nexustools.knode:system", depends = listOf("com.nexustools.knode:common")),
                    KNodeKlibManifestInfo(File(tmpDir, "desktop.klib"), "com.nexustools.knode:desktop", depends = listOf("com.nexustools.knode:system")),
                    KNodeKlibManifestInfo(File(tmpDir, "fs.klib"), "com.nexustools.knode.modules:fs", depends = listOf("com.nexustools.knode:desktop")),
                    parsedZip!!
                )

                val plans = catalog.planSharedLibraries(
                    manifests = manifests,
                    konanTarget = "linuxX64",
                    platformKlibsRootDir = platRoot
                )
                val corePlan = plans.first { it.stem == "knode" }
                expect(corePlan.uniqueNames.first()).toBe("stdlib")
                expect(corePlan.uniqueNames).toContain("org.jetbrains.kotlin.native.platform.posix")
                expect(corePlan.uniqueNames).toContain("org.jetbrains.kotlin.native.platform.linux")
                val fsPlan = plans.first { it.stem == "knode-mod-fs" }
                expect(fsPlan.dependencyStems).toContain("knode-linux")
                expect(catalog.forcedExportSymbolsForGroup(fsPlan)).toHaveLength(1)
                expect(catalog.forcedExportSymbolsForGroup(corePlan)).toHaveLength(0)

                // Platform-only planning without explicit knode core falls back to creating core group
                val platOnlyPlans = catalog.planSharedLibraries(
                    manifests = listOf(
                        KNodeKlibManifestInfo(
                            File(platRoot, "org.jetbrains.kotlin.native.platform.linux"),
                            "org.jetbrains.kotlin.native.platform.linux"
                        )
                    ),
                    konanTarget = "linuxX64",
                    platformKlibsRootDir = platRoot
                )
                expect(platOnlyPlans.map { it.stem }).toEqual(listOf("knode"))

                // Extension / Jest / Apple target classification branches
                expect(
                    catalog.classifyKlibGroup(
                        KNodeKlibManifestInfo(File("custom.klib"), "com.nexustools.knode.extensions:custom"),
                        "macosX64"
                    )?.stem
                ).toBe("knode-ext-custom")
                expect(
                    catalog.classifyKlibGroup(
                        KNodeKlibManifestInfo(File("ws-cinterop.klib"), "com.nexustools.knode.extensions.websockets:client-cinterop-ws"),
                        "macosArm64"
                    )?.stem
                ).toBe("knode-ext-websockets-client")
                expect(
                    catalog.classifyKlibGroup(
                        KNodeKlibManifestInfo(File("jest-cli.klib"), "knode:jest:cli"),
                        "iosArm64"
                    )?.stem
                ).toBe("knode-jest")
                expect(catalog.formatSharedLibraryFileName("knode", "iosArm64")).toBe("libknode.dylib")
                expect(KNodeNativeSharedLibraryCatalog.cacheArtifactFileName("knode:common", "tvosArm64"))
                    .toBe("libknode_common-cache.dylib")
                expect(KNodeNativeSharedLibraryCatalog.cacheArtifactFileName("knode:common", "linuxArm64"))
                    .toBe("libknode_common-cache.so")

                // Circular dependency between two groups throws GradleException
                val cycleA = KNodeKlibManifestInfo(
                    File("modA.klib"),
                    "com.nexustools.knode.modules:http",
                    depends = listOf("com.nexustools.knode.modules:net")
                )
                val cycleB = KNodeKlibManifestInfo(
                    File("modB.klib"),
                    "com.nexustools.knode.modules:net",
                    depends = listOf("com.nexustools.knode.modules:http")
                )
                expect {
                    catalog.planSharedLibraries(listOf(cycleA, cycleB), konanTarget = "linuxX64")
                }.toThrow(GradleException::class)
            } finally {
                tmpDir.deleteRecursively()
            }
        }
    }
}

private fun buildArMemberBytes(name: String, payload: ByteArray): ByteArray =
    buildArMembers(listOf(name to payload))

private fun buildArMembers(members: List<Pair<String, ByteArray>>): ByteArray {
    val out = ByteArrayOutputStream()
    out.write("!<arch>\n".toByteArray(Charsets.US_ASCII))
    for ((name, payload) in members) {
        val hdr = buildString(60) {
            append(name.padEnd(16, ' '))
            append("0".padEnd(12, ' '))
            append("0".padEnd(6, ' '))
            append("0".padEnd(6, ' '))
            append("100644".padEnd(8, ' '))
            append(payload.size.toString().padEnd(10, ' '))
            append("`\n")
        }
        out.write(hdr.toByteArray(Charsets.US_ASCII))
        out.write(payload)
        if ((payload.size and 1) == 1) out.write('\n'.code)
    }
    return out.toByteArray()
}

private fun putU16(buf: ByteArray, off: Int, v: Int) {
    buf[off] = (v and 0xFF).toByte()
    buf[off + 1] = ((v ushr 8) and 0xFF).toByte()
}

private fun putU32(buf: ByteArray, off: Int, v: Int) {
    buf[off] = (v and 0xFF).toByte()
    buf[off + 1] = ((v ushr 8) and 0xFF).toByte()
    buf[off + 2] = ((v ushr 16) and 0xFF).toByte()
    buf[off + 3] = ((v ushr 24) and 0xFF).toByte()
}

private fun writeCoffStr(strTab: ByteArrayOutputStream, text: String): Int {
    val off = strTab.size()
    strTab.write(text.toByteArray(Charsets.UTF_8))
    strTab.write(0)
    return off
}

private fun buildBigObjCoffObject(): ByteArray {
    val strTab = ByteArrayOutputStream().apply { write(ByteArray(4)) }
    val sec1NameOff = writeCoffStr(strTab, ".text\$very_long_fn_section")
    val sec2NameOff = writeCoffStr(strTab, ".bss\$state_buf")
    val sec3NameOff = writeCoffStr(strTab, ".rdata\$assoc")
    val longSymOff = writeCoffStr(strTab, "very_long_exported_symbol")
    val strTabBytes = strTab.toByteArray()
    putU32(strTabBytes, 0, strTabBytes.size)

    // 5 sections in -bigobj: 1=.text(long), 2=.bss, 3=.rdata(COMDAT assoc to 1), 4=.debug$T(stripped), 5=.text$dead_static(pruned)
    val numSec = 5
    val rawText = byteArrayOf(0xC3.toByte(), 0x90.toByte(), 0x90.toByte(), 0x90.toByte())
    val rawRdata = byteArrayOf(1, 2, 3, 4)
    val secTableOff = 56
    val dataOff = secTableOff + numSec * 40
    val relocOff = dataOff + rawText.size + rawRdata.size
    // 2 relocs in sec 1: slot 8 (bss_var), slot 9 (@abs_x), slot 10 (ext_fn)
    val numRelocs = 3
    val symTableOff = relocOff + numRelocs * 10
    // Symbols (20 bytes each in bigobj):
    // 0: @feat.00 (sec=-1)
    // 1: .text$... secDef + 2: aux
    // 3: .bss$state_buf secDef + 4: aux
    // 5: .rdata$assoc secDef + 6: aux (selection=5 associative, assocSec=1)
    // 7: very_long_exported_symbol (sec=1, EXTERNAL)
    // 8: bss_var (sec=2, STATIC)
    // 9: @abs_const (sec=-1, STATIC)
    // 10: external_dep (sec=0, EXTERNAL)
    // 11: dead_static (sec=5, STATIC)
    // 12: src.c (CLASS_FILE, sec=-2)
    val numSyms = 13
    val strOff = symTableOff + numSyms * 20
    val out = ByteArray(strOff + strTabBytes.size)

    // -bigobj 56-byte header
    putU16(out, 0, 0)
    putU16(out, 2, 0xFFFF)
    putU16(out, 6, KNodeWindowsCoffObjectPartitioner.IMAGE_FILE_MACHINE_AMD64)
    putU32(out, 44, numSec)
    putU32(out, 48, symTableOff)
    putU32(out, 52, numSyms)

    fun writeSecHdr(idx: Int, name: String?, nameStrOff: Int, size: Int, ptrData: Int, ptrRel: Int, nRel: Int, ch: Int) {
        val off = secTableOff + idx * 40
        if (name != null) {
            name.toByteArray(Charsets.US_ASCII).copyInto(out, off)
        } else {
            "/$nameStrOff".toByteArray(Charsets.US_ASCII).copyInto(out, off)
        }
        putU32(out, off + 16, size)
        putU32(out, off + 20, ptrData)
        putU32(out, off + 24, ptrRel)
        putU16(out, off + 32, nRel)
        putU32(out, off + 36, ch)
    }

    writeSecHdr(0, null, sec1NameOff, rawText.size, dataOff, relocOff, numRelocs, 0x60000020)
    writeSecHdr(1, null, sec2NameOff, 64, 0, 0, 0, 0x00000080) // IMAGE_SCN_CNT_UNINITIALIZED_DATA
    writeSecHdr(2, null, sec3NameOff, rawRdata.size, dataOff + rawText.size, 0, 0, 0x40001040)
    writeSecHdr(3, ".debug\$T", 0, 4, dataOff, 0, 0, 0x42000040)
    writeSecHdr(4, ".text\$d", 0, 2, dataOff, 0, 0, 0x60000020)

    rawText.copyInto(out, dataOff)
    rawRdata.copyInto(out, dataOff + rawText.size)

    // Relocations for section 1: slot 8 (bss_var -> unions sec1 & sec2), slot 9 (@abs_x), slot 10 (ext_fn)
    putU32(out, relocOff, 0); putU32(out, relocOff + 4, 8); putU16(out, relocOff + 8, 4)
    putU32(out, relocOff + 10, 1); putU32(out, relocOff + 14, 9); putU16(out, relocOff + 18, 4)
    putU32(out, relocOff + 20, 2); putU32(out, relocOff + 24, 10); putU16(out, relocOff + 28, 4)

    fun writeBigSym(slot: Int, shortName: String?, strOffset: Int, value: Int, sec: Int, sc: Int, aux: Int) {
        val off = symTableOff + slot * 20
        if (shortName != null) {
            shortName.toByteArray(Charsets.US_ASCII).copyInto(out, off)
        } else {
            putU32(out, off + 4, strOffset)
        }
        putU32(out, off + 8, value)
        putU32(out, off + 12, sec)
        out[off + 18] = sc.toByte()
        out[off + 19] = aux.toByte()
    }

    writeBigSym(0, "@feat.00", 0, 0x11, -1, 3, 0)
    writeBigSym(1, null, sec1NameOff, 0, 1, 3, 1)
    writeBigSym(3, null, sec2NameOff, 0, 2, 3, 1)
    writeBigSym(5, null, sec3NameOff, 0, 3, 3, 1)
    // Aux for sec 3 (slot 6): selection=5 (associative), assocSec=1
    val aux6 = symTableOff + 6 * 20
    putU32(out, aux6 + 8, 123) // checksum
    putU16(out, aux6 + 12, 1)  // assocSec low 16
    out[aux6 + 14] = 5         // IMAGE_COMDAT_SELECT_ASSOCIATIVE
    writeBigSym(7, null, longSymOff, 0, 1, 2, 0)
    writeBigSym(8, "bss_var", 0, 0, 2, 3, 0)
    writeBigSym(9, "@abs_x", 0, 99, -1, 3, 0)
    writeBigSym(10, "ext_fn", 0, 0, 0, 2, 0)
    writeBigSym(11, "dead_s", 0, 0, 5, 3, 0)
    writeBigSym(12, "src.c", 0, 0, -2, 103, 0)

    strTabBytes.copyInto(out, strOff)
    return out
}

private fun buildOverflowRelocStandardCoffObject(): ByteArray {
    // 1 section with IMAGE_SCN_LNK_NRELOC_OVFL + numRelocs=0xFFFF pointing to 1 real reloc (ovflTotal=2)
    val rawCode = byteArrayOf(0xC3.toByte(), 0x90.toByte())
    val secOff = 20
    val dataOff = secOff + 40
    val relocOff = dataOff + rawCode.size
    val symOff = relocOff + 2 * 10
    val strOff = symOff + 2 * 18
    val out = ByteArray(strOff + 4)

    putU16(out, 0, KNodeWindowsCoffObjectPartitioner.IMAGE_FILE_MACHINE_AMD64)
    putU16(out, 2, 1)
    putU32(out, 8, symOff)
    putU32(out, 12, 2)

    ".text".toByteArray(Charsets.US_ASCII).copyInto(out, secOff)
    putU32(out, secOff + 16, rawCode.size)
    putU32(out, secOff + 20, dataOff)
    putU32(out, secOff + 24, relocOff)
    putU16(out, secOff + 32, 0xFFFF)
    putU32(out, secOff + 36, 0x61000020) // includes IMAGE_SCN_LNK_NRELOC_OVFL (0x01000000)

    rawCode.copyInto(out, dataOff)
    // Overflow sentinel record (total = 2 -> 1 actual reloc)
    putU32(out, relocOff, 2)
    // Actual reloc -> slot 1 (ext_sym)
    putU32(out, relocOff + 10, 0)
    putU32(out, relocOff + 14, 1)
    putU16(out, relocOff + 18, 4)

    // Sym 0: entry_fn in sec 1 (external)
    "entry_fn".toByteArray(Charsets.US_ASCII).copyInto(out, symOff)
    putU16(out, symOff + 12, 1)
    out[symOff + 16] = 2

    // Sym 1: ext_sym (undef external)
    "ext_sym".toByteArray(Charsets.US_ASCII).copyInto(out, symOff + 18)
    putU16(out, symOff + 18 + 12, 0)
    out[symOff + 18 + 16] = 2

    putU32(out, strOff, 4)
    return out
}
