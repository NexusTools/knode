package com.nexustools.knode.gradle

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import org.gradle.api.GradleException
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@JestSuite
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

            // Oversized connected component (> 0xFFFE sections) emits valid PE/COFF BigObj and round-trips cleanly
            val hugeSectionCount = 66_000
            val hugeStrTab = ByteArrayOutputStream().apply { write(ByteArray(4)) }
            val hugeExtOff = writeCoffStr(hugeStrTab, "huge_root_symbol")
            val hugeStrBytes = hugeStrTab.toByteArray()
            putU32(hugeStrBytes, 0, hugeStrBytes.size)
            val hugeRelocs = hugeSectionCount - 1
            val hugeSecOff = 56
            val hugeDataOff = hugeSecOff + hugeSectionCount * 40
            val hugeRelOff = hugeDataOff + hugeSectionCount
            val hugeSymOff = hugeRelOff + (hugeRelocs + 1) * 10
            val hugeOut = ByteArray(hugeSymOff + hugeSectionCount * 20 + hugeStrBytes.size)
            putU16(hugeOut, 0, 0)
            putU16(hugeOut, 2, 0xFFFF)
            putU16(hugeOut, 4, 2)
            putU16(hugeOut, 6, KNodeWindowsCoffObjectPartitioner.IMAGE_FILE_MACHINE_AMD64)
            putU32(hugeOut, 44, hugeSectionCount)
            putU32(hugeOut, 48, hugeSymOff)
            putU32(hugeOut, 52, hugeSectionCount)
            for (i in 0 until hugeSectionCount) {
                val sh = hugeSecOff + i * 40
                ".rdata".toByteArray(Charsets.US_ASCII).copyInto(hugeOut, sh)
                putU32(hugeOut, sh + 16, 1)
                putU32(hugeOut, sh + 20, hugeDataOff + i)
                if (i == 0) {
                    putU32(hugeOut, sh + 24, hugeRelOff)
                    putU16(hugeOut, sh + 32, 0xFFFF)
                    putU32(hugeOut, sh + 36, 0x40000040 or 0x01000000)
                } else {
                    putU32(hugeOut, sh + 36, 0x40000040)
                }
                val so = hugeSymOff + i * 20
                if (i == 0) {
                    putU32(hugeOut, so + 4, hugeExtOff)
                    hugeOut[so + 18] = 2 // EXTERNAL
                } else {
                    "s$i".toByteArray(Charsets.US_ASCII).copyInto(hugeOut, so)
                    hugeOut[so + 18] = 3 // STATIC
                }
                putU32(hugeOut, so + 12, i + 1)
            }
            putU32(hugeOut, hugeRelOff, hugeRelocs + 1)
            for (r in 0 until hugeRelocs) {
                val ro = hugeRelOff + (r + 1) * 10
                putU32(hugeOut, ro, 0)
                putU32(hugeOut, ro + 4, r + 1)
                putU16(hugeOut, ro + 8, 4) // IMAGE_REL_AMD64_REL32
            }
            hugeStrBytes.copyInto(hugeOut, hugeSymOff + hugeSectionCount * 20)

            val hugeMembers = partitioner.partitionSingleCoffObject(hugeOut)
            expect(hugeMembers).toHaveLength(1)
            val (hugeEmittedSec, hugeEmittedSym) = partitioner.inspectCoffHeader(hugeMembers[0], "emitted-huge-bigobj.o")
            expect(hugeEmittedSec).toBe(hugeSectionCount)
            expect(hugeEmittedSym).toBeGreaterThan(hugeSectionCount)
            val roundTripMembers = partitioner.partitionSingleCoffObject(hugeMembers[0])
            expect(roundTripMembers).toHaveLength(1)
            expect(partitioner.inspectCoffHeader(roundTripMembers[0], "roundtrip-huge-bigobj.o").first).toBe(hugeSectionCount)
        }

        it("decodes Base64 //XXXXXX long COFF section names and strips >10MB-offset .debug sections") {
            val partitioner = KNodeWindowsCoffObjectPartitioner()
            // Construct a COFF object with a string table >10,000,000 bytes so section offsets use Microsoft //XXXXXX Base64:
            // Section 1: //AAAAAA+ -> padded base64 offset of ".debug_info" (relocs reference BOTH .text$a and .text$b)
            // Section 2: ".text$a" (offset in base64)
            // Section 3: ".text$b" (offset in base64)
            // Because .debug_info is decoded and stripped, .text$a and .text$b remain separate components!
            val b64Alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
            fun encodeB64Offset(off: Int): ByteArray = buildString(8) {
                append("//")
                for (shift in intArrayOf(30, 24, 18, 12, 6, 0)) {
                    append(b64Alphabet[(off ushr shift) and 0x3F])
                }
            }.toByteArray(Charsets.US_ASCII)

            val padLen = 10_000_000
            val debugName = ".debug_info".toByteArray(Charsets.US_ASCII)
            val textAName = ".text\$alpha_b64".toByteArray(Charsets.US_ASCII)
            val textBName = ".text\$beta_b64".toByteArray(Charsets.US_ASCII)
            val offDebug = padLen
            val offTextA = offDebug + debugName.size + 1
            val offTextB = offTextA + textAName.size + 1
            val strTabSize = offTextB + textBName.size + 1

            val numSec = 3
            val secTableOff = 20
            val dataOff = secTableOff + numSec * 40
            val relocOff = dataOff + 4 + 1 + 1 // 4B debug + 1B textA + 1B textB
            val numRelocs = 2
            val numSyms = 2 // 2 external symbols: sym_a (sec 2), sym_b (sec 3)
            val symTableOff = relocOff + numRelocs * 10
            val strTabOff = symTableOff + numSyms * 18

            val out = ByteArray(strTabOff + strTabSize)
            putU16(out, 0, KNodeWindowsCoffObjectPartitioner.IMAGE_FILE_MACHINE_AMD64)
            putU16(out, 2, numSec)
            putU32(out, 8, symTableOff)
            putU32(out, 12, numSyms)

            // Sec 1: .debug_info encoded as //XXXXXX with relocations pointing to sym 0 (sec 2) and sym 1 (sec 3)
            encodeB64Offset(offDebug).copyInto(out, secTableOff)
            putU32(out, secTableOff + 16, 4)
            putU32(out, secTableOff + 20, dataOff)
            putU32(out, secTableOff + 24, relocOff)
            putU16(out, secTableOff + 32, numRelocs)
            putU32(out, secTableOff + 36, 0x42000040)

            // Sec 2: .text$alpha_b64 encoded as //XXXXXX
            encodeB64Offset(offTextA).copyInto(out, secTableOff + 40)
            putU32(out, secTableOff + 40 + 16, 1)
            putU32(out, secTableOff + 40 + 20, dataOff + 4)
            putU32(out, secTableOff + 40 + 36, 0x60000020)
            out[dataOff + 4] = 0xC3.toByte()

            // Sec 3: .text$beta_b64 encoded as //XXXXXX
            encodeB64Offset(offTextB).copyInto(out, secTableOff + 80)
            putU32(out, secTableOff + 80 + 16, 1)
            putU32(out, secTableOff + 80 + 20, dataOff + 5)
            putU32(out, secTableOff + 80 + 36, 0x60000020)
            out[dataOff + 5] = 0xC3.toByte()

            // Relocs in .debug_info linking to sym 0 and sym 1
            putU32(out, relocOff, 0); putU32(out, relocOff + 4, 0); putU16(out, relocOff + 8, 4)
            putU32(out, relocOff + 10, 0); putU32(out, relocOff + 14, 1); putU16(out, relocOff + 18, 4)

            // Symbols: fn_a in sec 2 (EXTERNAL), fn_b in sec 3 (EXTERNAL)
            "fn_a".toByteArray(Charsets.US_ASCII).copyInto(out, symTableOff)
            putU16(out, symTableOff + 12, 2); out[symTableOff + 16] = 2
            "fn_b".toByteArray(Charsets.US_ASCII).copyInto(out, symTableOff + 18)
            putU16(out, symTableOff + 18 + 12, 3); out[symTableOff + 18 + 16] = 2

            // String table > 10MB
            putU32(out, strTabOff, strTabSize)
            debugName.copyInto(out, strTabOff + offDebug)
            textAName.copyInto(out, strTabOff + offTextA)
            textBName.copyInto(out, strTabOff + offTextB)

            val parts = partitioner.partitionSingleCoffObject(out)
            expect(parts).toHaveLength(2)
            expect(partitioner.inspectCoffHeader(parts[0], "partA.o").first).toBe(1)
            expect(partitioner.inspectCoffHeader(parts[1], "partB.o").first).toBe(1)
        }

        it("partitions oversized objects into DATA-safe Windows export shards under maxExportsPerShard") {
            val partitioner = KNodeWindowsCoffObjectPartitioner()
            val tmpShardDir = Files.createTempDirectory("knode-export-shards-").toFile()
            try {
                val shardInput = File(tmpShardDir, "large.o").apply {
                    writeBytes(buildExportShardingCoffObject())
                }
                val outShardDir = File(tmpShardDir, "shards")
                val shards = partitioner.partitionObjectsIntoExportShards(
                    objectFiles = listOf(shardInput),
                    outputDir = outShardDir,
                    maxExportsPerShard = 5
                )
                expect(shards.size).toBeGreaterThanOrEqual(3)
                for (shard in shards) {
                    expect(shard.exportedSymbols.size).toBeLessThanOrEqual(5)
                    for (obj in shard.objectFiles) {
                        val (secCnt, _) = partitioner.inspectCoffHeader(obj.readBytes(), obj.name)
                        expect(secCnt).toBeGreaterThan(0)
                    }
                    expect(shard.exportedSymbols.any { it.name.startsWith(".refptr.") }).toBe(false)
                }
                val shard0Exports = shards[0].exportedSymbols.associateBy { it.name }
                expect(shard0Exports["kclass:TestData"]?.isData).toBe(true)
                expect(shard0Exports["kfun:usesData"]?.isData).toBe(false)
                val allExportNames = shards.flatMap { it.exportedSymbols.map { sym -> sym.name } }
                expect(allExportNames.distinct().size).toBe(allExportNames.size)
                expect(allExportNames.contains("kfun:pure0")).toBe(true)
                expect(allExportNames.contains("kfun:pure9")).toBe(true)

                // Regression check: [large.o, small.o] with small.o containing DATA second must reserve small.o on Shard 0
                val smallObj = File(tmpShardDir, "small.o").apply {
                    writeBytes(buildSmallDataCoffObject("kclass:SecondObjData"))
                }
                val twoObjShards = partitioner.partitionObjectsIntoExportShards(
                    objectFiles = listOf(shardInput, smallObj),
                    outputDir = File(tmpShardDir, "two_shards"),
                    maxExportsPerShard = 5
                )
                expect(twoObjShards.size).toBeGreaterThanOrEqual(3)
                for (shard in twoObjShards) {
                    expect(shard.exportedSymbols.size).toBeLessThanOrEqual(5)
                }
                val twoShard0Exports = twoObjShards[0].exportedSymbols.associateBy { it.name }
                expect(twoShard0Exports["kclass:TestData"]?.isData).toBe(true)
                expect(twoShard0Exports["kclass:SecondObjData"]?.isData).toBe(true)

                // Strip -exclude-symbols:"..." from .drectve while keeping -defaultlib:user32 intact and skipping unmodified files
                val drectveText = " -exclude-symbols:\"kfun:Foo#bar(){}\" -defaultlib:user32 "
                val drectveObj = File(tmpShardDir, "with_drectve.o").apply {
                    writeBytes(buildSmallDataCoffObject("kclass:WithDrectve", extraDrectve = drectveText))
                }
                val cleanedDir = File(tmpShardDir, "cleaned")
                val cleaned = partitioner.stripExcludeSymbolsDirectives(
                    objectFiles = listOf(drectveObj, smallObj),
                    destDir = cleanedDir
                )
                expect(cleaned).toHaveLength(2)
                expect(cleaned[0].parentFile).toEqual(cleanedDir)
                expect(cleaned[1]).toEqual(smallObj)
                val cleanedRawStr = String(cleaned[0].readBytes(), Charsets.UTF_8)
                expect(cleanedRawStr.contains("-exclude-symbols")).toBe(false)
                expect(cleanedRawStr.contains("-defaultlib:user32")).toBe(true)
            } finally {
                tmpShardDir.deleteRecursively()
            }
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
                val klibPlan = plans.first { it.stem == "klib" }
                expect(klibPlan.uniqueNames.first()).toBe("stdlib")
                expect(klibPlan.uniqueNames).toContain("org.jetbrains.kotlin.native.platform.posix")
                expect(klibPlan.uniqueNames).toContain("org.jetbrains.kotlin.native.platform.linux")
                val corePlan = plans.first { it.stem == "knode" }
                expect(corePlan.dependencyStems).toContain("klib")
                val fsPlan = plans.first { it.stem == "knode-mod-fs" }
                expect(fsPlan.dependencyStems).toContain("knode-linux")
                expect(catalog.forcedExportSymbolsForGroup(fsPlan)).toHaveLength(1)
                expect(catalog.forcedExportSymbolsForGroup(corePlan)).toHaveLength(0)

                // Platform-only planning without explicit knode core falls back to creating Tier 0 klib group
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
                expect(platOnlyPlans.map { it.stem }).toEqual(listOf("klib"))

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
                        "macosArm64"
                    )?.stem
                ).toBe("knode-jest")
                expect(
                    catalog.classifyKlibGroup(
                        KNodeKlibManifestInfo(File("jest-cli.klib"), "knode:jest:cli"),
                        "iosArm64"
                    )
                ).toBeNull()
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

private fun buildExportShardingCoffObject(): ByteArray {
    // Sections (1-based):
    // 1: .rdata$TestData -> kclass:TestData (DATA)
    // 2: .text$usesData  -> kfun:usesData (CODE, REL32 reloc -> .refptr.kclass:TestData)
    // 3: .rdata$refptr   -> .refptr.kclass:TestData (DATA, ADDR64 reloc -> kclass:TestData)
    // 4..13: .text$pure0..pure9 -> kfun:pure0..pure9 (CODE; pure9 calls pure0 to exercise cross-shard UNDEF)
    val secNames = mutableListOf(".rdata", ".text", ".rdata") + List(10) { ".text" }
    val numSec = secNames.size
    val secCharacteristics = intArrayOf(
        0x40000040, // .rdata
        0x60000020, // .text
        0x40000040, // .rdata
        0x60000020, 0x60000020, 0x60000020, 0x60000020, 0x60000020,
        0x60000020, 0x60000020, 0x60000020, 0x60000020, 0x60000020
    )

    val strTab = ByteArrayOutputStream().apply { write(ByteArray(4)) }
    val symEntries = mutableListOf<Triple<Int, Int, Int>>() // (nameStrOff, secNum, type)

    fun addSym(name: String, secNum: Int, isFunc: Boolean): Int {
        val off = writeCoffStr(strTab, name)
        symEntries.add(Triple(off, secNum, if (isFunc) 0x20 else 0))
        return symEntries.size - 1
    }

    val symData = addSym("kclass:TestData", 1, false)
    val symUsesData = addSym("kfun:usesData", 2, true)
    val symRefptr = addSym(".refptr.kclass:TestData", 3, false)
    val pureSyms = (0 until 10).map { i -> addSym("kfun:pure$i", 4 + i, true) }

    val strBytes = strTab.toByteArray()
    putU32(strBytes, 0, strBytes.size)

    val rawPayloadSize = 8
    val headerSize = 20
    val secTableSize = numSec * 40
    val dataStart = headerSize + secTableSize
    val relocSec2Start = dataStart + numSec * rawPayloadSize
    val relocSec3Start = relocSec2Start + 10
    val relocSec13Start = relocSec3Start + 10
    val symStart = relocSec13Start + 10
    val strStart = symStart + symEntries.size * 18

    val out = ByteArray(strStart + strBytes.size)
    putU16(out, 0, KNodeWindowsCoffObjectPartitioner.IMAGE_FILE_MACHINE_AMD64)
    putU16(out, 2, numSec)
    putU32(out, 8, symStart)
    putU32(out, 12, symEntries.size)

    for (i in 0 until numSec) {
        val sh = headerSize + i * 40
        secNames[i].toByteArray(Charsets.US_ASCII).copyInto(out, sh)
        putU32(out, sh + 16, rawPayloadSize)
        putU32(out, sh + 20, dataStart + i * rawPayloadSize)
        when (i + 1) {
            2 -> {
                putU32(out, sh + 24, relocSec2Start)
                putU16(out, sh + 32, 1)
            }
            3 -> {
                putU32(out, sh + 24, relocSec3Start)
                putU16(out, sh + 32, 1)
            }
            13 -> {
                putU32(out, sh + 24, relocSec13Start)
                putU16(out, sh + 32, 1)
            }
        }
        putU32(out, sh + 36, secCharacteristics[i])
        out[dataStart + i * rawPayloadSize] = 0xC3.toByte()
    }

    // sec 2 (usesData) -> symRefptr (REL32 = 4)
    putU32(out, relocSec2Start + 4, symRefptr)
    putU16(out, relocSec2Start + 8, 4)
    // sec 3 (refptr) -> symData (ADDR64 = 1)
    putU32(out, relocSec3Start + 4, symData)
    putU16(out, relocSec3Start + 8, 1)
    // sec 13 (pure9) -> pure0 (REL32 = 4)
    putU32(out, relocSec13Start + 4, pureSyms[0])
    putU16(out, relocSec13Start + 8, 4)

    for ((idx, entry) in symEntries.withIndex()) {
        val so = symStart + idx * 18
        putU32(out, so + 4, entry.first)
        putU16(out, so + 12, entry.second)
        putU16(out, so + 14, entry.third)
        out[so + 16] = 2 // IMAGE_SYM_CLASS_EXTERNAL
    }
    strBytes.copyInto(out, strStart)
    return out
}

private fun buildSmallDataCoffObject(symName: String, extraDrectve: String? = null): ByteArray {
    val strTab = ByteArrayOutputStream().apply { write(ByteArray(4)) }
    val nameOff = writeCoffStr(strTab, symName)
    val strBytes = strTab.toByteArray()
    putU32(strBytes, 0, strBytes.size)

    val numSec = if (extraDrectve != null) 2 else 1
    val secOff = 20
    val dataOff = secOff + numSec * 40
    val drectveBytes = extraDrectve?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
    val symOff = dataOff + 8 + drectveBytes.size
    val strStart = symOff + 18
    val out = ByteArray(strStart + strBytes.size)

    putU16(out, 0, KNodeWindowsCoffObjectPartitioner.IMAGE_FILE_MACHINE_AMD64)
    putU16(out, 2, numSec)
    putU32(out, 8, symOff)
    putU32(out, 12, 1)

    ".rdata".toByteArray(Charsets.US_ASCII).copyInto(out, secOff)
    putU32(out, secOff + 16, 8)
    putU32(out, secOff + 20, dataOff)
    putU32(out, secOff + 36, 0x40000040)

    if (extraDrectve != null) {
        val sh2 = secOff + 40
        ".drectve".toByteArray(Charsets.US_ASCII).copyInto(out, sh2)
        putU32(out, sh2 + 16, drectveBytes.size)
        putU32(out, sh2 + 20, dataOff + 8)
        putU32(out, sh2 + 36, 0x00100A00)
        drectveBytes.copyInto(out, dataOff + 8)
    }

    putU32(out, symOff + 4, nameOff)
    putU16(out, symOff + 12, 1)
    out[symOff + 16] = 2 // IMAGE_SYM_CLASS_EXTERNAL

    strBytes.copyInto(out, strStart)
    return out
}
