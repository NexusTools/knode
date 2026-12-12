package com.nexustools.knode.gradle

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import org.gradle.api.GradleException
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@JestSuite
val kNodeCoffAndLinkerDeepSuite = jestSuite("KNodeCoffAndLinkerDeep") {
    describe("KNodeWindowsCoffObjectPartitioner object inspection, AR parsing, and COFF decomposition") {
        it("validates constructor parameters and inspects AMD64, I386, ARM64, and AR archives") {
            expect { KNodeWindowsCoffObjectPartitioner(maxSectionsPerBucket = 0) }.toThrow(IllegalArgumentException::class)
            expect { KNodeWindowsCoffObjectPartitioner(maxSymbolsPerBucket = 0) }.toThrow(IllegalArgumentException::class)
            expect { KNodeWindowsCoffObjectPartitioner(maxObjectsPerBucket = 0) }.toThrow(IllegalArgumentException::class)

            val partitioner = KNodeWindowsCoffObjectPartitioner(
                maxSectionsPerBucket = 10,
                maxSymbolsPerBucket = 20,
                maxObjectsPerBucket = 2
            )

            val tmpDir = Files.createTempDirectory("knode-coff-test-").toFile()
            try {
                val objA = File(tmpDir, "a.o").apply {
                    writeBytes(buildMinimalCoffBytes(KNodeWindowsCoffObjectPartitioner.IMAGE_FILE_MACHINE_I386, 4, 6))
                }
                val objB = File(tmpDir, "b.o").apply {
                    writeBytes(buildMinimalCoffBytes(KNodeWindowsCoffObjectPartitioner.IMAGE_FILE_MACHINE_ARM64, 5, 7))
                }
                val objC = File(tmpDir, "c.o").apply {
                    writeBytes(buildMinimalCoffBytes(KNodeWindowsCoffObjectPartitioner.IMAGE_FILE_MACHINE_AMD64, 3, 5))
                }

                expect(partitioner.inspectInputFile(objA)).toEqual(4 to 6)
                expect(partitioner.inspectInputFile(objB)).toEqual(5 to 7)

                val buckets = partitioner.partitionObjectFiles(listOf(objA, objB, objC))
                expect(buckets).toHaveLength(2)
                expect(buckets[0]).toEqual(listOf(objA, objB))
                expect(buckets[1]).toEqual(listOf(objC))
                expect(partitioner.partitionObjectFiles(emptyList())).toHaveLength(0)

                // Build a valid AR archive with special "/" member + two COFF members (including odd-length padding)
                val member1 = buildMinimalCoffBytes(KNodeWindowsCoffObjectPartitioner.IMAGE_FILE_MACHINE_AMD64, 2, 3) + byteArrayOf(0)
                val member2 = buildMinimalCoffBytes(KNodeWindowsCoffObjectPartitioner.IMAGE_FILE_MACHINE_AMD64, 7, 8)
                val arBytes = buildArArchive(
                    listOf(
                        "/" to ByteArray(4),
                        "m1.o/" to member1,
                        "m2.o/" to member2
                    )
                )
                val arFile = File(tmpDir, "libtest.a").apply { writeBytes(arBytes) }
                expect(partitioner.inspectInputFile(arFile)).toEqual(9 to 11)

                expect { partitioner.inspectInputFile(File(tmpDir, "missing.o")) }.toThrow(GradleException::class)
                expect { partitioner.inspectCoffHeader(ByteArray(4), "short.o") }.toThrow(GradleException::class)

                val negSym = buildMinimalCoffBytes(KNodeWindowsCoffObjectPartitioner.IMAGE_FILE_MACHINE_AMD64, 1, -1)
                expect { partitioner.inspectCoffHeader(negSym, "neg.o") }.toThrow(GradleException::class)
            } finally {
                tmpDir.deleteRecursively()
            }
        }

        it("decomposes a multi-section COFF object into connected-component COFF objects") {
            val partitioner = KNodeWindowsCoffObjectPartitioner()
            val monoBytes = buildMultiComponentCoffObject()
            val members = partitioner.partitionSingleCoffObject(monoBytes)

            // Component 1: .text$fn_alpha_long + .pdata$alpha (unioned by unwind reloc)
            // Component 2: .text$fn2
            // .debug$S and internal-only sections are dropped
            expect(members).toHaveLength(2)

            val parsed0 = partitioner.inspectCoffHeader(members[0], "member0.o")
            val parsed1 = partitioner.inspectCoffHeader(members[1], "member1.o")
            expect(parsed0.first).toBe(2)
            expect(parsed1.first).toBe(1)
            expect(parsed0.second).toBeGreaterThan(2)
            expect(parsed1.second).toBeGreaterThan(1)
        }
    }

    describe("KNodeNativeLinkerSupport utilities, weak exports, klib payloads, and properties") {
        it("resolves konan properties, normalizes ld flags, extracts klibs, computes fingerprints, and generates weak .def") {
            val tmpDir = Files.createTempDirectory("knode-linker-support-").toFile()
            try {
                expect(KNodeNativeLinkerSupport.isStaticPlatformCacheKlib("org.jetbrains.kotlin.native.platform.posix", "mingwX64")).toBe(true)
                expect(KNodeNativeLinkerSupport.isStaticPlatformCacheKlib("org.jetbrains.kotlin.native.platform.posix", "macosArm64")).toBe(false)
                expect(KNodeNativeLinkerSupport.isStaticPlatformCacheKlib("com.nexustools.knode:common", "linuxX64")).toBe(false)

                val props = Properties().apply {
                    setProperty("baseDir", "deps")
                    setProperty("targetSysRoot.linux_x64", "\$baseDir/sysroot-linux")
                    setProperty("targetSysRoot.linux_x64-linux_arm64", "\$baseDir/sysroot-cross")
                    setProperty("loopA", "\$loopB")
                    setProperty("loopB", "\$loopA")
                }
                expect(
                    KNodeNativeLinkerSupport.resolveTargetKonanProperty(props, "targetSysRoot", host = "linux_x64", target = "linux_arm64")
                ).toBe("deps/sysroot-cross")
                expect(
                    KNodeNativeLinkerSupport.resolveTargetKonanProperty(props, "targetSysRoot", host = null, target = "linux_x64")
                ).toBe("deps/sysroot-linux")
                expect(KNodeNativeLinkerSupport.resolveKonanProperty(props, "loopA")).toBe("\$loopB")
                expect(KNodeNativeLinkerSupport.resolveKonanProperty(props, "missingKey")).toBeNull()

                val normalized = KNodeNativeLinkerSupport.normalizeDirectLdOptions(
                    listOf("-Wl,-z,now", "-static-libgcc", "-static-libstdc++", "-pthread", "--defsym", "__cxa_demangle=foo", "--defsym=__cxa_demangle=bar", "-lm"),
                    isMac = false
                )
                expect(normalized).toEqual(listOf("-z", "now", "-lpthread", "-lm"))

                // Directory klib + zip .klib extraction and fingerprinting
                val dirKlib = File(tmpDir, "dir-klib").apply {
                    File(this, "default/targets/mingw_x64/included").mkdirs()
                    File(this, "default/targets/mingw_x64/included/helper.o").writeBytes(ByteArray(32) { 1 })
                    File(this, "default/targets/mingw_x64/native").mkdirs()
                    File(this, "default/targets/mingw_x64/native/libextra.a").writeBytes(ByteArray(32) { 2 })
                    File(this, "default/targets/linux_x64/native").mkdirs()
                    File(this, "default/targets/linux_x64/native/ignored.a").writeBytes(ByteArray(32) { 3 })
                }
                val extractedFromDir = KNodeNativeLinkerSupport.extractBundledKlibNativeBinaries(
                    klibFile = dirKlib,
                    konanTarget = "mingwX64",
                    destDir = File(tmpDir, "out-dir-extract")
                )
                expect(extractedFromDir).toHaveLength(2)

                val zipKlib = File(tmpDir, "sample.klib")
                ZipOutputStream(zipKlib.outputStream().buffered()).use { zos ->
                    zos.putNextEntry(ZipEntry("default/targets/linux_x64/native/libz.a"))
                    zos.write(ByteArray(24) { 7 })
                    zos.closeEntry()
                    zos.putNextEntry(ZipEntry("default/manifest"))
                    zos.write("unique_name=sample\nlinkerOpts.linux_x64=-lssl\n".toByteArray())
                    zos.closeEntry()
                }
                val extractedFromZip = KNodeNativeLinkerSupport.extractBundledKlibNativeBinaries(
                    klibFile = zipKlib,
                    konanTarget = "linuxX64",
                    destDir = File(tmpDir, "out-zip-extract")
                )
                expect(extractedFromZip).toHaveLength(1)

                val fp1 = KNodeNativeLinkerSupport.computeKlibFingerprint(dirKlib, "mingwX64")
                val fp2 = KNodeNativeLinkerSupport.computeKlibFingerprint(dirKlib, "mingwX64")
                expect(fp1).toBe(fp2)
                expect(fp1).toHaveLength(64)

                // Copy facade support
                val srcMeta = File(tmpDir, "meta").apply {
                    mkdirs()
                    File(this, "metadata.properties").writeText("k=v")
                    File(this, "bitcode_deps").writeText("dep")
                    File(this, "ir").mkdirs()
                    File(File(this, "ir"), "ir.bin").writeBytes(byteArrayOf(9, 8))
                }
                val dstFacade = File(tmpDir, "dst-facade")
                KNodeNativeLinkerSupport.copyFacadeSupportToCacheDir(srcMeta, dstFacade)
                expect(File(dstFacade, "metadata.properties").isFile).toBe(true)
                expect(File(dstFacade, "bin/bitcode_deps").isFile).toBe(true)
                expect(File(dstFacade, "ir/ir.bin").isFile).toBe(true)

                // Weak Kotlin_* exports .def generation
                val weakObj = File(tmpDir, "weak.o").apply {
                    writeBytes(buildWeakExportsCoffObject())
                }
                val defFile = File(tmpDir, "weak.def")
                val weakCount = KNodeNativeLinkerSupport.writeWindowsWeakExportsDef(listOf(weakObj), defFile)
                expect(weakCount).toBe(2)
                val defText = defFile.readText()
                expect(defText).toContain("EXPORTS")
                expect(defText).toContain("  Kotlin_func_sym")
                expect(defText).toContain("  Kotlin_data_sym DATA")

                // linkOrCopyArtifact + cleanDirectory + sanitizeFacadeDirName + firstExistingFile
                val srcArt = File(tmpDir, "src.dll").apply { writeText("dll-bytes") }
                val linkedArt = File(tmpDir, "linked/copy.dll")
                KNodeNativeLinkerSupport.linkOrCopyArtifact(srcArt, linkedArt)
                expect(linkedArt.readText()).toBe("dll-bytes")
                expect(KNodeNativeLinkerSupport.sanitizeFacadeDirName("com.foo:bar/baz")).toBe("com.foo_bar_baz")
                expect(KNodeNativeLinkerSupport.firstExistingFile(File(tmpDir, "nope"), srcArt)).toBe(srcArt)
                expect { KNodeNativeLinkerSupport.firstExistingFile(File(tmpDir, "nope")) }.toThrow(GradleException::class)
            } finally {
                tmpDir.deleteRecursively()
            }
        }
    }
}

private fun buildMinimalCoffBytes(machine: Int, sections: Int, symbols: Int): ByteArray =
    ByteBuffer.allocate(KNodeWindowsCoffObjectPartitioner.COFF_HEADER_SIZE)
        .order(ByteOrder.LITTLE_ENDIAN)
        .putShort(0, machine.toShort())
        .putShort(2, sections.toShort())
        .putInt(12, symbols)
        .array()

private fun buildArArchive(members: List<Pair<String, ByteArray>>): ByteArray {
    val out = ByteArrayOutputStream()
    out.write("!<arch>\n".toByteArray(Charsets.US_ASCII))
    for ((name, payload) in members) {
        val hdr = buildString {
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
        if ((payload.size and 1) == 1) {
            out.write('\n'.code)
        }
    }
    return out.toByteArray()
}

private fun buildMultiComponentCoffObject(): ByteArray {
    // Sections (1-based):
    // 1: ".text$fn_alpha_long" (long name via strtab, external symbol "fn_alpha_very_long_name")
    // 2: ".pdata$a" (unwind reloc pointing to external/static symbol in sec 1)
    // 3: ".text$b" (external symbol "fn_beta")
    // 4: ".debug$S" (debug section, should be dropped)
    val strTab = ByteArrayOutputStream().apply { write(ByteArray(4)) }
    fun addStr(s: String): Int {
        val off = strTab.size()
        strTab.write(s.toByteArray(Charsets.UTF_8))
        strTab.write(0)
        return off
    }

    val sec1NameOff = addStr(".text\$fn_alpha_long")
    val symAlphaOff = addStr("fn_alpha_very_long_name")
    val symUndefOff = addStr("external_target_fn")

    // Symbols (8 slots total):
    // 0: "@feat.00" (sec=-1, static=3)
    // 1: ".text$fn_alpha_long" secDef (sec=1, static=3, aux=1) + 2: aux
    // 3: "fn_alpha_very_long_name" (sec=1, external=2)
    // 4: ".pdata$a" secDef (sec=2, static=3, aux=1) + 5: aux
    // 6: "fn_beta" (sec=3, external=2)
    // 7: "external_target_fn" (sec=0, external=2)
    val numSections = 4
    val numSymbols = 8

    val sec1Raw = byteArrayOf(0xC3.toByte())
    val sec2Raw = byteArrayOf(0x00, 0x00, 0x00, 0x00)
    val sec3Raw = byteArrayOf(0xC3.toByte())
    val sec4Raw = byteArrayOf(0x01)

    // Relocations:
    // sec1 has 1 reloc pointing to slot 7 ("external_target_fn")
    // sec2 (.pdata$a) has 1 reloc pointing to slot 3 ("fn_alpha_very_long_name")
    val headerSize = 20 + numSections * 40
    var cursor = headerSize
    val ptrSec1Raw = cursor; cursor += sec1Raw.size
    val ptrSec1Rel = cursor; cursor += 10
    val ptrSec2Raw = cursor; cursor += sec2Raw.size
    val ptrSec2Rel = cursor; cursor += 10
    val ptrSec3Raw = cursor; cursor += sec3Raw.size
    val ptrSec4Raw = cursor; cursor += sec4Raw.size
    val ptrSymTable = cursor
    val symTableSize = numSymbols * 18
    val strBytes = strTab.toByteArray()
    ByteBuffer.wrap(strBytes).order(ByteOrder.LITTLE_ENDIAN).putInt(0, strBytes.size)

    val out = ByteArray(ptrSymTable + symTableSize + strBytes.size)
    val buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)

    buf.putShort(0, KNodeWindowsCoffObjectPartitioner.IMAGE_FILE_MACHINE_AMD64.toShort())
    buf.putShort(2, numSections.toShort())
    buf.putInt(8, ptrSymTable)
    buf.putInt(12, numSymbols)

    fun writeSecHdr(idx: Int, name: ByteArray, rawSize: Int, ptrRaw: Int, ptrRel: Int, numRel: Int, chars: Int) {
        val off = 20 + idx * 40
        name.copyInto(out, off, 0, minOf(8, name.size))
        buf.putInt(off + 16, rawSize)
        buf.putInt(off + 20, ptrRaw)
        buf.putInt(off + 24, ptrRel)
        buf.putShort(off + 32, numRel.toShort())
        buf.putInt(off + 36, chars)
    }

    writeSecHdr(0, "/$sec1NameOff".toByteArray(), sec1Raw.size, ptrSec1Raw, ptrSec1Rel, 1, 0x60000020)
    writeSecHdr(1, ".pdata\$a".toByteArray(), sec2Raw.size, ptrSec2Raw, ptrSec2Rel, 1, 0x40000040)
    writeSecHdr(2, ".text\$b".toByteArray(), sec3Raw.size, ptrSec3Raw, 0, 0, 0x60000020)
    writeSecHdr(3, ".debug\$S".toByteArray(), sec4Raw.size, ptrSec4Raw, 0, 0, 0x42000040)

    sec1Raw.copyInto(out, ptrSec1Raw)
    buf.putInt(ptrSec1Rel, 0); buf.putInt(ptrSec1Rel + 4, 7); buf.putShort(ptrSec1Rel + 8, 4)
    sec2Raw.copyInto(out, ptrSec2Raw)
    buf.putInt(ptrSec2Rel, 0); buf.putInt(ptrSec2Rel + 4, 3); buf.putShort(ptrSec2Rel + 8, 3)
    sec3Raw.copyInto(out, ptrSec3Raw)
    sec4Raw.copyInto(out, ptrSec4Raw)

    fun writeSymShort(slot: Int, name: String, value: Int, secNum: Short, type: Int, sc: Int, aux: Int) {
        val off = ptrSymTable + slot * 18
        val nb = name.toByteArray()
        nb.copyInto(out, off, 0, minOf(8, nb.size))
        buf.putInt(off + 8, value)
        buf.putShort(off + 12, secNum)
        buf.putShort(off + 14, type.toShort())
        out[off + 16] = sc.toByte()
        out[off + 17] = aux.toByte()
    }

    fun writeSymLong(slot: Int, strOff: Int, value: Int, secNum: Short, type: Int, sc: Int, aux: Int) {
        val off = ptrSymTable + slot * 18
        buf.putInt(off, 0)
        buf.putInt(off + 4, strOff)
        buf.putInt(off + 8, value)
        buf.putShort(off + 12, secNum)
        buf.putShort(off + 14, type.toShort())
        out[off + 16] = sc.toByte()
        out[off + 17] = aux.toByte()
    }

    writeSymShort(0, "@feat.00", 1, -1, 0, 3, 0)
    writeSymLong(1, sec1NameOff, 0, 1, 0, 3, 1)
    writeSymLong(3, symAlphaOff, 0, 1, 0x20, 2, 0)
    writeSymShort(4, ".pdata\$a", 0, 2, 0, 3, 1)
    writeSymShort(6, "fn_beta", 0, 3, 0x20, 2, 0)
    writeSymLong(7, symUndefOff, 0, 0, 0x20, 2, 0)

    strBytes.copyInto(out, ptrSymTable + symTableSize)
    return out
}

private fun buildWeakExportsCoffObject(): ByteArray {
    val strTab = ByteArrayOutputStream().apply { write(ByteArray(4)) }
    fun addStr(s: String): Int {
        val off = strTab.size()
        strTab.write(s.toByteArray(Charsets.UTF_8))
        strTab.write(0)
        return off
    }

    val funcSymOff = addStr("Kotlin_func_sym")
    val dataSymOff = addStr("Kotlin_data_sym")
    val numSections = 2
    val numSymbols = 3
    val headerSize = 20 + numSections * 40
    val ptrSymTable = headerSize
    val symTableSize = numSymbols * 18
    val strBytes = strTab.toByteArray()
    ByteBuffer.wrap(strBytes).order(ByteOrder.LITTLE_ENDIAN).putInt(0, strBytes.size)

    val out = ByteArray(ptrSymTable + symTableSize + strBytes.size)
    val buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
    buf.putShort(0, KNodeWindowsCoffObjectPartitioner.IMAGE_FILE_MACHINE_AMD64.toShort())
    buf.putShort(2, numSections.toShort())
    buf.putInt(8, ptrSymTable)
    buf.putInt(12, numSymbols)

    // Section 1: COMDAT code section (0x00001000 | 0x00000020)
    ".text".toByteArray().copyInto(out, 20)
    buf.putInt(20 + 36, 0x60001020)
    // Section 2: COMDAT data section (0x00001000 | 0x40000040)
    ".rdata".toByteArray().copyInto(out, 20 + 40)
    buf.putInt(20 + 40 + 36, 0x40001040)

    fun writeSym(slot: Int, strOff: Int, secNum: Short, type: Int, sc: Int, aux: Int) {
        val off = ptrSymTable + slot * 18
        buf.putInt(off + 4, strOff)
        buf.putShort(off + 12, secNum)
        buf.putShort(off + 14, type.toShort())
        out[off + 16] = sc.toByte()
        out[off + 17] = aux.toByte()
    }

    // Slot 0: COMDAT function symbol
    writeSym(0, funcSymOff, 1, 0x20, 2, 0)
    // Slot 1: Weak external pointing to slot 2 (data)
    writeSym(1, dataSymOff, 0, 0, 105, 1)
    buf.putInt(ptrSymTable + 2 * 18, 2) // weak default target slot = 2 (sec=2 data)
    // Slot 2: target data symbol in section 2
    "target".toByteArray().copyInto(out, ptrSymTable + 2 * 18)
    buf.putShort(ptrSymTable + 2 * 18 + 12, 2)
    out[ptrSymTable + 2 * 18 + 16] = 2

    strBytes.copyInto(out, ptrSymTable + symTableSize)
    return out
}
