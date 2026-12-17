package com.nexustools.knode.gradle

import com.nexustools.knode.gradle.spi.KNodeExtensionBuildContext
import com.nexustools.knode.gradle.spi.KNodeGeneratedSource
import com.nexustools.knode.gradle.spi.KNodeSchemaCodegenEngine
import com.nexustools.knode.gradle.spi.KNodeSchemaColorTypeAdapter
import com.nexustools.knode.gradle.spi.KNodeSchemaExtensionContributor
import com.nexustools.knode.gradle.spi.KNodeDiscoveredSymbol
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jest.gradle.KJestExtension
import com.nexustools.knode.jest.gradle.KJestGradlePlugin
import org.gradle.api.GradleException
import org.gradle.api.internal.project.ProjectInternal
import org.gradle.testfixtures.ProjectBuilder
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinNativeLink
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.Properties

private fun isUnixLikeHost(): Boolean =
    !System.getProperty("os.name").orEmpty().lowercase().contains("win")

private fun isMacOsHost(): Boolean =
    System.getProperty("os.name").orEmpty().lowercase().let {
        it.contains("mac") || it.contains("darwin")
    }

private fun makeToolScript(binDir: File, name: String, body: String): File {
    binDir.mkdirs()
    val script = File(binDir, name)
    script.writeText(body, Charsets.UTF_8)
    script.setExecutable(true, false)
    return script
}

private fun installFakeLlvmToolchain(llvmHomeDir: File, markerBytes: ByteArray = "fake-linked\n".toByteArray()) {
    val binDir = File(llvmHomeDir, "bin")
    val clangBody = """
        #!/bin/sh
        out=""
        implib=""
        prev=""
        for arg in "${'$'}@"; do
          if [ "${'$'}prev" = "-o" ]; then
            out="${'$'}arg"
            prev=""
            continue
          fi
          case "${'$'}arg" in
            -Wl,--out-implib,*)
              implib="${'$'}{arg#-Wl,--out-implib,}"
              ;;
            /out:*)
              out="${'$'}{arg#/out:}"
              ;;
          esac
          prev="${'$'}arg"
        done
        if [ -n "${'$'}out" ]; then
          mkdir -p "${'$'}(dirname "${'$'}out")"
          printf 'FAKE_BIN' > "${'$'}out"
        fi
        if [ -n "${'$'}implib" ]; then
          mkdir -p "${'$'}(dirname "${'$'}implib")"
          printf '!<arch>\n' > "${'$'}implib"
        fi
        exit 0
    """.trimIndent() + "\n"
    makeToolScript(binDir, "clang", clangBody)
    makeToolScript(binDir, "clang++", clangBody)
    makeToolScript(binDir, "ld.lld", clangBody)
    makeToolScript(binDir, "lld", clangBody)
    makeToolScript(binDir, "llvm-ar", clangBody)
    makeToolScript(binDir, "ar", clangBody)
    check(markerBytes.isNotEmpty()) { "markerBytes must be non-empty" }
}

private fun buildCoffWithSymbols(
    machine: Int = KNodeWindowsCoffObjectPartitioner.IMAGE_FILE_MACHINE_AMD64,
    definedCode: List<String> = listOf("fn_ok"),
    definedData: List<String> = emptyList(),
    undefined: List<String> = emptyList(),
    weak: List<Pair<String, String>> = emptyList(),
    excluded: List<String> = emptyList()
): ByteArray {
    val strTab = ByteArrayOutputStream().apply { write(ByteArray(4)) }
    fun addStr(s: String): Int {
        val off = strTab.size()
        strTab.write(s.toByteArray(Charsets.UTF_8))
        strTab.write(0)
        return off
    }

    data class Spec(val strOff: Int, val sec: Short, val type: Int, val sc: Int, val aux: Int, val targetSlot: Int = -1)
    val specs = mutableListOf<Spec>()
    for (s in definedCode) specs.add(Spec(addStr(s), 1, 0x20, 2, 0))
    for (s in definedData) specs.add(Spec(addStr(s), 2, 0x00, 2, 0))
    for (s in excluded) specs.add(Spec(addStr(s), 1, 0x20, 2, 0))
    for (s in undefined) specs.add(Spec(addStr(s), 0, 0x20, 2, 0))
    for ((w, target) in weak) {
        val targetIdx = specs.size + 2
        specs.add(Spec(addStr(w), 0, 0x00, 105, 1, targetIdx))
        specs.add(Spec(0, 0, 0, 0, 0, targetIdx)) // aux placeholder
        specs.add(Spec(addStr(target), 2, 0x00, 2, 0))
    }

    val numSections = 2
    val numSymbols = specs.size
    val headerSize = 20 + numSections * 40
    val ptrSymTable = headerSize
    val symTableSize = numSymbols * 18
    val strBytes = strTab.toByteArray()
    ByteBuffer.wrap(strBytes).order(ByteOrder.LITTLE_ENDIAN).putInt(0, strBytes.size)

    val out = ByteArray(ptrSymTable + symTableSize + strBytes.size)
    val buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
    buf.putShort(0, machine.toShort())
    buf.putShort(2, numSections.toShort())
    buf.putInt(8, ptrSymTable)
    buf.putInt(12, numSymbols)

    ".text".toByteArray().copyInto(out, 20)
    buf.putInt(20 + 36, 0x60000020)
    ".rdata".toByteArray().copyInto(out, 20 + 40)
    buf.putInt(20 + 40 + 36, 0x40000040)

    specs.forEachIndexed { idx, sp ->
        val off = ptrSymTable + idx * 18
        if (sp.strOff == 0 && sp.targetSlot >= 0) {
            buf.putInt(off, sp.targetSlot)
        } else {
            buf.putInt(off + 4, sp.strOff)
            buf.putShort(off + 12, sp.sec)
            buf.putShort(off + 14, sp.type.toShort())
            out[off + 16] = sp.sc.toByte()
            out[off + 17] = sp.aux.toByte()
        }
    }
    strBytes.copyInto(out, ptrSymTable + symTableSize)
    return out
}

private fun buildArWithMembers(entries: List<Pair<String, ByteArray>>): ByteArray {
    val out = ByteArrayOutputStream()
    out.write("!<arch>\n".toByteArray(Charsets.US_ASCII))
    for ((name, payload) in entries) {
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
        if ((payload.size and 1) != 0) {
            out.write(0x0A)
        }
    }
    return out.toByteArray()
}

private fun buildShortImportObject(symbolName: String, importType: Int): ByteArray {
    val nameBytes = symbolName.toByteArray(Charsets.UTF_8) + byteArrayOf(0)
    val out = ByteArray(20 + nameBytes.size)
    val buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
    buf.putShort(0, 0)
    buf.putShort(2, 0xFFFF.toShort())
    buf.putShort(4, 0)
    buf.putShort(6, KNodeWindowsCoffObjectPartitioner.IMAGE_FILE_MACHINE_AMD64.toShort())
    buf.putShort(18, (importType and 0x3).toShort())
    nameBytes.copyInto(out, 20)
    return out
}

private fun buildSym64Index(names: List<String>): ByteArray {
    val out = ByteArrayOutputStream()
    val headerBuf = ByteBuffer.allocate(8 + names.size * 8).order(ByteOrder.BIG_ENDIAN)
    headerBuf.putLong(names.size.toLong())
    out.write(headerBuf.array())
    for (name in names) {
        out.write(name.toByteArray(Charsets.UTF_8))
        out.write(0)
    }
    return out.toByteArray()
}

private fun buildMinimalElf64Relocatable(symbols: List<String>): ByteArray {
    val strTab = ByteArrayOutputStream().apply { write(0) }
    val symEntries = mutableListOf(0)
    for (s in symbols) {
        symEntries.add(strTab.size())
        strTab.write(s.toByteArray(Charsets.UTF_8))
        strTab.write(0)
    }
    val strBytes = strTab.toByteArray()
    val shStrBytes = "\u0000.text\u0000.symtab\u0000.strtab\u0000.shstrtab\u0000".toByteArray(Charsets.US_ASCII)

    val ehSize = 64
    val symTabOff = ehSize
    val symTabSize = symEntries.size * 24
    val strTabOff = symTabOff + symTabSize
    val shStrOff = strTabOff + strBytes.size
    val shOff = (shStrOff + shStrBytes.size + 7) and -8
    val out = ByteArray(shOff + 5 * 64)
    val buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)

    out[0] = 0x7F; out[1] = 'E'.code.toByte(); out[2] = 'L'.code.toByte(); out[3] = 'F'.code.toByte()
    out[4] = 2; out[5] = 1; out[6] = 1
    buf.putShort(16, 1) // ET_REL
    buf.putShort(18, 62) // EM_X86_64
    buf.putInt(20, 1)
    buf.putLong(40, shOff.toLong())
    buf.putShort(52, 64)
    buf.putShort(58, 64)
    buf.putShort(60, 5)
    buf.putShort(62, 4)

    symEntries.forEachIndexed { idx, nameOff ->
        if (idx > 0) {
            val off = symTabOff + idx * 24
            buf.putInt(off, nameOff)
            out[off + 4] = (1 shl 4 or 2).toByte() // STB_GLOBAL | STT_FUNC
            buf.putShort(off + 6, 1) // SHN 1 (.text)
        }
    }
    strBytes.copyInto(out, strTabOff)
    shStrBytes.copyInto(out, shStrOff)

    fun writeSh(idx: Int, nameOff: Int, type: Int, offset: Long, size: Long, link: Int, entSize: Long) {
        val base = shOff + idx * 64
        buf.putInt(base, nameOff)
        buf.putInt(base + 4, type)
        buf.putLong(base + 24, offset)
        buf.putLong(base + 32, size)
        buf.putInt(base + 40, link)
        buf.putLong(base + 56, entSize)
    }
    writeSh(1, 1, 1, 64L, 4L, 0, 0L)
    writeSh(2, 7, 2, symTabOff.toLong(), symTabSize.toLong(), 3, 24L)
    writeSh(3, 15, 3, strTabOff.toLong(), strBytes.size.toLong(), 0, 0L)
    writeSh(4, 23, 3, shStrOff.toLong(), shStrBytes.size.toLong(), 0, 0L)
    return out
}

@JestSuite
val kNodeGradleCoverageDeepSuite = jestSuite("KNodeGradleCoverageDeep") {
    describe("KNodeSchemaCodegenEngine and KNodeSchemaExtensionContributor deep branches") {
        it("resolves registrar packages from symbols/appId/defaults and handles non-default codegen + stale cleanup") {
            val baseCtx = KNodeExtensionBuildContext(
                projectRootDir = File("."),
                projectName = "app",
                appId = "",
                appName = "App",
                appVersion = "1.0",
                baseName = "app",
                generatedPackageName = "",
                enabledExtensionModulePaths = emptySet()
            )
            expect(KNodeSchemaCodegenEngine.resolveRegistrarPackage(baseCtx)).toBe(KNodeSchemaCodegenEngine.DEFAULT_REGISTRAR_PACKAGE)

            val fromAppId = KNodeExtensionBuildContext(
                projectRootDir = File("."),
                projectName = "app",
                appId = "org.example.app",
                appName = "App",
                appVersion = "1.0",
                baseName = "app",
                generatedPackageName = "",
                enabledExtensionModulePaths = emptySet()
            )
            expect(KNodeSchemaCodegenEngine.resolveRegistrarPackage(fromAppId)).toBe("org.example.app.generated")
            val fromAppIdGen = KNodeExtensionBuildContext(
                projectRootDir = File("."),
                projectName = "app",
                appId = "org.example.app.generated",
                appName = "App",
                appVersion = "1.0",
                baseName = "app",
                generatedPackageName = "",
                enabledExtensionModulePaths = emptySet()
            )
            expect(KNodeSchemaCodegenEngine.resolveRegistrarPackage(fromAppIdGen)).toBe("org.example.app.generated")

            val fromSym = KNodeExtensionBuildContext(
                projectRootDir = File("."),
                projectName = "app",
                appId = "",
                appName = "App",
                appVersion = "1.0",
                baseName = "app",
                generatedPackageName = "",
                enabledExtensionModulePaths = emptySet(),
                discoveredSymbols = listOf(
                    KNodeDiscoveredSymbol("org.sym", "S", "org.sym.S", setOf("@SchemaData"))
                )
            )
            expect(KNodeSchemaCodegenEngine.resolveRegistrarPackage(fromSym)).toBe("org.sym.generated")

            val fromSettings = KNodeSchemaCodegenEngine.resolveRegistrarPackageFromSettings(null, "com.base.generated")
            expect(fromSettings).toBe("com.base.generated")
            expect(KNodeSchemaCodegenEngine.resolveRegistrarPackageFromSettings("com.explicit", "com.base")).toBe("com.explicit")

            val tmpDir = Files.createTempDirectory("knode-schema-deep-").toFile()
            try {
                val srcDir = File(tmpDir, "src/commonMain/kotlin/com/deep").apply { mkdirs() }
                val outDir = File(tmpDir, "out").apply { mkdirs() }
                val staleFile = File(outDir, "com/deep/StaleOld.kt").apply {
                    parentFile.mkdirs()
                    writeText("// stale")
                }

                File(srcDir, "AllTypes.kt").writeText(
                    """
                    package com.deep

                    import com.nexustools.knode.schema.*
                    import com.example.colors.Color
                    import com.example.extra.*

                    enum class Choice { A, B }

                    @SchemaData(id = "inner_req", title = "Inner")
                    data class InnerReq(val flag: Boolean)

                    @SchemaData(id = "deep_cfg", title = "Deep")
                    data class DeepCfg(
                        val reqBool: Boolean,
                        val reqInt: Int,
                        @SchemaField(min = 1.0, max = 9.0, step = 1.0, unit = "px", widgetHint = SchemaWidgetHint.SLIDER)
                        val reqUInt: UInt,
                        val optUInt: UInt? = null,
                        @SchemaField(min = 2.0)
                        val optMinUInt: UInt = 3u,
                        @SchemaField(max = 8.0)
                        val optMaxInt: Int? = 5,
                        val reqLong: Long,
                        val optLong: Long? = null,
                        @SchemaField(min = 0.0, max = 10.0)
                        val reqDouble: Double,
                        @SchemaField(max = 10.0)
                        val optDouble: Double? = null,
                        @SchemaField(min = 0.0, max = 5.0)
                        val reqFloat: Float,
                        @SchemaField(min = 1.0)
                        val optFloat: Float? = null,
                        val optBool: Boolean? = null,
                        val reqStr: String,
                        val reqColor: Color,
                        val reqSet: Set<String>,
                        val reqList: List<String>,
                        val reqNested: InnerReq,
                        val reqEnum: Choice,
                        val rawSample: String = ""${'"'}line "1" \n end""${'"'},
                        val chSample: Char = 'z'
                    )
                    """.trimIndent()
                )

                val adapter = KNodeSchemaColorTypeAdapter(
                    simpleName = "Color",
                    qualifiedName = "com.example.colors.Color",
                    defaultExpr = "Color.Black",
                    nullableExprTemplate = { rawExpr, defaultRef -> "fromHexNullable($rawExpr, $defaultRef)" },
                    nonNullExprTemplate = { rawExpr, defaultRef -> "fromHex($rawExpr, $defaultRef)" }
                )
                val firstPass = KNodeSchemaCodegenEngine.generateSchemaSources(
                    sourceDirectories = listOf(srcDir),
                    outputDirectory = outDir,
                    registrarPackageName = "com.deep.generated",
                    colorTypeAdapter = adapter
                )
                expect(staleFile.exists()).toBe(false)
                expect(firstPass.any { it.name == "DeepCfgSchemaDescriptor.kt" }).toBe(true)

                val generatedText = firstPass.first { it.name == "DeepCfgSchemaDescriptor.kt" }.readText()
                expect(generatedText).toContain("InnerReqSchemaDescriptor.defaultInstance()")
                expect(generatedText).toContain("Choice.entries.first()")
                expect(generatedText).toContain("Color.Black")
                expect(generatedText).toContain(".toUInt()")
                expect(generatedText.split("import com.nexustools.knode.schema.*").size - 1).toBe(1)
                expect(generatedText).toContain("import com.example.extra.*")

                // Second pass preserves unchanged files without failing
                val secondPass = KNodeSchemaCodegenEngine.generateSchemaSources(
                    sourceDirectories = listOf(srcDir),
                    outputDirectory = outDir,
                    registrarPackageName = "com.deep.generated",
                    colorTypeAdapter = adapter
                )
                expect(secondPass.size).toBe(firstPass.size)

                // KNodeSchemaExtensionContributor scanSpec and inactive configureProject branches
                val contributor = KNodeSchemaExtensionContributor()
                expect(contributor.annotationScanSpec().annotationSimpleNames).toContain("SchemaData")
                val emptyProject = ProjectBuilder.builder().withProjectDir(tmpDir).build()
                contributor.configureProject(emptyProject, baseCtx) // not enabled -> no-op
                expect(emptyProject.tasks.findByName(KNodeSchemaExtensionContributor.TASK_GENERATE_KNODE_SCHEMAS)).toBeNull()
            } finally {
                tmpDir.deleteRecursively()
            }
        }
    }

    describe("KNodeWindowsCoffObjectPartitioner archive/symbol inspection, sharding, and module .def") {
        it("exercises AR symbol index, short import headers, BigObj detection, multi-shard export split, and .def round-trip") {
            val tmpDir = Files.createTempDirectory("knode-coff-cov-").toFile()
            try {
                val partitioner = KNodeWindowsCoffObjectPartitioner(
                    maxSectionsPerBucket = 10,
                    maxSymbolsPerBucket = 20,
                    maxObjectsPerBucket = 10
                )

                val missingFile = File(tmpDir, "missing.a")
                expect(partitioner.collectDefinedExternalSymbolsFromArchive(missingFile)).toHaveLength(0)
                expect(partitioner.collectAllDefinedSymbolsFromArchive(missingFile)).toHaveLength(0)
                expect(partitioner.collectUndefinedAndDefinedSymbolsFromObject(missingFile).second).toHaveLength(0)

                val nonAr = File(tmpDir, "plain.bin").apply { writeBytes("NOT_AR".toByteArray()) }
                expect(partitioner.collectDefinedExternalSymbolsFromArchive(nonAr)).toHaveLength(0)
                expect(partitioner.collectAllDefinedSymbolsFromArchive(nonAr)).toHaveLength(0)

                val coffObj1 = File(tmpDir, "o1.o").apply {
                    writeBytes(
                        buildCoffWithSymbols(
                            definedCode = listOf("fn_a", "fn_b"),
                            definedData = listOf("data_a"),
                            undefined = listOf("ext_needed"),
                            weak = listOf("weak_fn" to "target_fn"),
                            excluded = listOf("__imp_skip", ".refptr.skip")
                        )
                    )
                }
                val coffObj2 = File(tmpDir, "o2.o").apply {
                    writeBytes(
                        buildCoffWithSymbols(
                            definedCode = listOf("fn_c", "fn_d"),
                            definedData = listOf("data_b")
                        )
                    )
                }

                // Standalone COFF passed to archive/object collectors
                val (undefs, defs) = partitioner.collectUndefinedAndDefinedSymbolsFromObject(coffObj1)
                expect(undefs).toContain("ext_needed")
                expect(defs).toContain("fn_a")
                expect(defs).toContain("weak_fn")
                expect(partitioner.collectAllDefinedSymbolsFromArchive(coffObj1)).toContain("fn_a")

                // AR with COFF members (no / index) + short import members
                val shortCode = buildShortImportObject("ShortCodeSym", 0)
                val shortData = buildShortImportObject("ShortDataSym", 1)
                val arFallback = File(tmpDir, "libfallback.a").apply {
                    writeBytes(
                        buildArWithMembers(
                            listOf(
                                "o1.o/" to coffObj1.readBytes(),
                                "imp0.o/" to shortCode,
                                "imp1.o/" to shortData
                            )
                        )
                    )
                }
                val extSyms = partitioner.collectDefinedExternalSymbolsFromArchive(arFallback)
                expect(extSyms.any { it.name == "fn_a" && !it.isData }).toBe(true)
                expect(extSyms.any { it.name == "data_a" && it.isData }).toBe(true)
                expect(extSyms.none { it.name.startsWith("__imp_") }).toBe(true)

                val allArchiveSyms = partitioner.collectAllDefinedSymbolsFromArchive(arFallback)
                expect(allArchiveSyms).toContain("__imp_ShortCodeSym")
                expect(allArchiveSyms).toContain("ShortCodeSym")
                expect(allArchiveSyms).toContain("__imp_ShortDataSym")
                expect(allArchiveSyms).not.toContain("ShortDataSym")

                // AR with /SYM64/ 64-bit symbol index
                val sym64Archive = File(tmpDir, "libsym64.a").apply {
                    writeBytes(buildArWithMembers(listOf("/SYM64/" to buildSym64Index(listOf("sym64_a", "sym64_b")))))
                }
                expect(partitioner.collectAllDefinedSymbolsFromArchive(sym64Archive)).toEqual(setOf("sym64_a", "sym64_b"))

                // Multi-shard partitioning + invalid maxExportsPerShard guard
                expect {
                    partitioner.partitionObjectsIntoExportShards(listOf(coffObj1), tmpDir, maxExportsPerShard = 0)
                }.toThrow(IllegalArgumentException::class)
                expect(partitioner.partitionObjectsIntoExportShards(emptyList(), tmpDir, 10)).toHaveLength(0)

                val coffCodeOnly = File(tmpDir, "o3.o").apply {
                    writeBytes(buildCoffWithSymbols(definedCode = listOf("fn_e", "fn_f", "fn_g")))
                }
                val shardDir = File(tmpDir, "shards")
                expect {
                    partitioner.partitionObjectsIntoExportShards(listOf(coffObj1), shardDir, maxExportsPerShard = 3)
                }.toThrow(GradleException::class)
                val shards = partitioner.partitionObjectsIntoExportShards(
                    listOf(coffObj1, coffCodeOnly),
                    shardDir,
                    maxExportsPerShard = 6
                )
                expect(shards.size).toBeGreaterThanOrEqual(2)

                // Module .def write + parse round-trip
                val defFile = File(tmpDir, "exports/mod.def")
                KNodeWindowsCoffObjectPartitioner.writeWindowsModuleDefFile(
                    libraryName = "mod.dll",
                    exports = listOf(
                        KNodeWindowsCoffObjectPartitioner.WindowsExportedSymbol("sym\"quoted", isData = true),
                        KNodeWindowsCoffObjectPartitioner.WindowsExportedSymbol("fn_plain", isData = false)
                    ),
                    defFile = defFile
                )
                val defContent = defFile.readText(Charsets.UTF_8) + "\n; trailing comment\nSECTIONS\nignored_sym\n"
                defFile.writeText(defContent, Charsets.UTF_8)
                val reparsed = KNodeWindowsCoffObjectPartitioner.parseWindowsModuleDefExports(defFile)
                expect(reparsed).toContainEqual(KNodeWindowsCoffObjectPartitioner.WindowsExportedSymbol("sym\"quoted", isData = true))
                expect(reparsed).toContainEqual(KNodeWindowsCoffObjectPartitioner.WindowsExportedSymbol("fn_plain", isData = false))
                expect(KNodeWindowsCoffObjectPartitioner.parseWindowsModuleDefExports(null)).toHaveLength(0)
            } finally {
                tmpDir.deleteRecursively()
            }
        }
    }

    describe("KNodeNativeLinkerSupport, KNodeBuildNativeSharedLibsTask, and KNodeDynamicSharedLinker") {
        it("exercises Linux/Windows/macOS shared linking, cache miss + hit buildSharedLibraries, and dynamic staging") {
            if (!isUnixLikeHost()) return@it
            val tmpDir = Files.createTempDirectory("knode-native-deep-").toFile()
            try {
                val konanHome = File(tmpDir, "konan-home").apply {
                    File(this, "konan/lib").mkdirs()
                    writeEmbeddableWithMainKtJar(File(this, "konan/lib/kotlin-native-compiler-embeddable.jar"))
                    File(this, "klib/common/stdlib/default").mkdirs()
                    File(this, "klib/common/stdlib/default/manifest").writeText("unique_name=stdlib\n")
                    File(this, "klib/platform/linux_x64/org.jetbrains.kotlin.native.platform.posix/default").mkdirs()
                    File(this, "klib/platform/linux_x64/org.jetbrains.kotlin.native.platform.posix/default/manifest")
                        .writeText("unique_name=org.jetbrains.kotlin.native.platform.posix\ndepends=stdlib\n")
                }
                val hostKonan = KNodeKonanCompilerShim.hostKonanTargetName()
                val konanData = File(tmpDir, "konan-data")
                val depsDir = File(konanData, "dependencies")
                val llvmDir = File(depsDir, "llvm-mock")
                installFakeLlvmToolchain(llvmDir)

                // Linux sysroot crti/crtn/crtbeginS/crtendS
                val linuxSysroot = File(depsDir, "sysroot-linux-x64")
                File(linuxSysroot, "usr/lib64").mkdirs()
                File(linuxSysroot, "usr/lib64/crti.o").writeBytes(byteArrayOf(0x7F))
                File(linuxSysroot, "usr/lib64/crtn.o").writeBytes(byteArrayOf(0x7F))
                val linuxGcc = File(linuxSysroot, "lib/gcc")
                linuxGcc.mkdirs()
                File(linuxGcc, "crtbeginS.o").writeBytes(byteArrayOf(0x7F))
                File(linuxGcc, "crtendS.o").writeBytes(byteArrayOf(0x7F))

                val winSysroot = File(depsDir, "sysroot-mingw-x64")
                File(winSysroot, "x86_64-w64-mingw32/lib").mkdirs()
                File(winSysroot, "x86_64-w64-mingw32/lib/libkernel32.a").writeBytes(
                    buildArWithMembers(listOf("k.o/" to buildCoffWithSymbols(definedCode = listOf("ExitProcess"))))
                )

                File(konanHome, "konan/konan.properties").writeText(
                    buildString {
                        appendLine("llvmHome.$hostKonan=llvm-mock")
                        appendLine("targetSysRoot.linux_x64=sysroot-linux-x64")
                        appendLine("libGcc.linux_x64=lib/gcc")
                        appendLine("targetSysRoot.mingw_x64=sysroot-mingw-x64")
                    }
                )
                val konanProps = KNodeNativeLinkerSupport.loadKonanProperties(konanHome)

                // 1. Direct linkLinuxSharedLibrary + buildForcedExportBridgeObject + linkWindowsSharedLibraryOrShards
                val linuxObj = File(tmpDir, "elf.o").apply {
                    writeBytes(buildMinimalElf64Relocatable(listOf("already", "kfun:demo#regFs(){}")))
                }
                val bridgeOut = KNodeNativeLinkerSupport.buildForcedExportBridgeObject(
                    llvmHomeDir = llvmDir,
                    konanTarget = "linux_x64",
                    objectFiles = listOf(linuxObj),
                    forcedExportSymbols = listOf("reg_fs"),
                    workDir = File(tmpDir, "bridge-work")
                )
                expect(bridgeOut?.isFile).toBe(true)
                val linuxStatic = File(tmpDir, "libextra.a").apply { writeBytes("!<arch>\n".toByteArray()) }
                val outLinuxSo = File(tmpDir, "link-out/libklib.so")
                outLinuxSo.parentFile.mkdirs()
                KNodeNativeLinkerSupport.linkLinuxSharedLibrary(
                    llvmHomeDir = llvmDir,
                    dependenciesDir = depsDir,
                    konanProps = konanProps,
                    konanTarget = "linux_x64",
                    groupId = KNodeNativeSharedLibraryCatalog.KLIB_STEM,
                    soName = "libklib.so",
                    objectFiles = listOf(linuxObj),
                    staticArchives = listOf(linuxStatic),
                    platformStaticArchives = listOf(linuxStatic),
                    upstreamSos = emptyList(),
                    extraLinkerOpts = listOf("-Wl,-z,now"),
                    forcedExportSymbols = listOf("missing_sym"),
                    outSo = outLinuxSo,
                    strip = true
                )
                expect(outLinuxSo.isFile).toBe(true)

                val coffSh1 = File(tmpDir, "w1.o").apply {
                    writeBytes(
                        buildCoffWithSymbols(
                            definedCode = listOf("w1", "w2", "w3"),
                            definedData = listOf("wd1"),
                            undefined = listOf("ExternalWinApi", "__imp_CustomImp")
                        )
                    )
                }
                val coffSh2 = File(tmpDir, "w2.o").apply {
                    writeBytes(buildCoffWithSymbols(definedCode = listOf("w4", "w5", "w6"), definedData = listOf("wd2")))
                }
                val stubObj = KNodeNativeLinkerSupport.buildWindowsPlatformDeadIntrinsicStubObject(
                    llvmHomeDir = llvmDir,
                    dependenciesDir = depsDir,
                    konanProps = konanProps,
                    konanTarget = "mingw_x64",
                    objectFiles = listOf(coffSh1),
                    alreadyBuiltPlatformArchives = emptyList(),
                    upstreamLibs = emptyList(),
                    klibOpts = listOf("-L${winSysroot.absolutePath}/x86_64-w64-mingw32/lib", "-lkernel32"),
                    workDir = File(tmpDir, "stub-work"),
                    extraWindowsSystemLibs = listOf("shell32")
                )
                expect(stubObj?.isFile).toBe(true)

                val winLibDir = File(tmpDir, "win-lib")
                val winImpDir = File(tmpDir, "win-imp")
                KNodeNativeLinkerSupport.linkWindowsSharedLibraryOrShards(
                    llvmHomeDir = llvmDir,
                    dependenciesDir = depsDir,
                    konanProps = konanProps,
                    konanTarget = "mingw_x64",
                    groupId = "knode-win-sharded",
                    objectFiles = listOf(coffSh1, coffSh2),
                    staticArchives = emptyList(),
                    platformStaticArchives = emptyList(),
                    upstreamLibraries = emptyList(),
                    extraLinkerOpts = emptyList(),
                    forcedExportSymbols = listOf("_forced_fn"),
                    weakExportsDefFile = null,
                    libDir = winLibDir,
                    implibDir = winImpDir,
                    workDir = File(tmpDir, "win-work"),
                    strip = true,
                    partitioner = KNodeWindowsCoffObjectPartitioner(maxSectionsPerBucket = 10, maxSymbolsPerBucket = 20),
                    extraWindowsSystemLibs = listOf("ws2_32")
                )
                expect(File(winLibDir, "knode-win-sharded.dll").isFile).toBe(true)

                // 2. Real macOS dylib link with duplicate object symbol localization when on macOS
                if (isMacOsHost() && File("/usr/bin/clang").canExecute()) {
                    val macWork = File(tmpDir, "mac-link").apply { mkdirs() }
                    val c1 = File(macWork, "a.c").apply {
                        writeText("int dup_helper(void) { return 1; }\nint knode_entry_a(void) { return dup_helper(); }\n")
                    }
                    val c2 = File(macWork, "b.c").apply {
                        writeText("int dup_helper(void) { return 1; }\nint knode_entry_b(void) { return 2; }\n")
                    }
                    val o1 = File(macWork, "a.o")
                    val o2 = File(macWork, "b.o")
                    val archFlag = if (System.getProperty("os.arch").orEmpty().lowercase().contains("arm")) "arm64" else "x86_64"
                    ProcessBuilder("/usr/bin/clang", "-arch", archFlag, "-c", c1.absolutePath, "-o", o1.absolutePath).start().waitFor()
                    ProcessBuilder("/usr/bin/clang", "-arch", archFlag, "-c", c2.absolutePath, "-o", o2.absolutePath).start().waitFor()
                    val outDylib = File(macWork, "libduptest.dylib")
                    KNodeNativeLinkerSupport.linkMacOsSharedLibrary(
                        konanProps = konanProps,
                        konanTarget = if (archFlag == "arm64") "macos_arm64" else "macos_x64",
                        objectFiles = listOf(o1, o2),
                        staticArchives = emptyList(),
                        upstreamDylibs = emptyList(),
                        extraLinkerOpts = listOf("-Wl,-dead_strip"),
                        forcedExportSymbols = listOf("knode_entry_a"),
                        installName = "@rpath/libduptest.dylib",
                        outDylib = outDylib,
                        strip = true,
                        workDir = macWork
                    )
                    expect(outDylib.isFile).toBe(true)
                }

                // 3. KNodeBuildNativeSharedLibsTask full buildSharedLibraries() cache-miss -> cache-hit on linuxX64
                val klibCommon = File(tmpDir, "klibs/common").apply {
                    File(this, "default").mkdirs()
                    File(this, "default/manifest").writeText("unique_name=com.nexustools.knode:common\ndepends=stdlib\n")
                }
                val klibFs = File(tmpDir, "klibs/fs").apply {
                    File(this, "default").mkdirs()
                    File(this, "default/manifest").writeText(
                        "unique_name=com.nexustools.knode.modules:fs\ndepends=stdlib com.nexustools.knode:common\n"
                    )
                }
                val gradleHome = File(tmpDir, "gradle-user-home").apply { mkdirs() }
                val sharedOut = File(tmpDir, "shared-out")
                val stageDir = File(tmpDir, "stage-dir")
                val facadeOut = File(tmpDir, "facade-out")
                val manifestOut = File(tmpDir, "manifest.txt")
                val project = ProjectBuilder.builder().withProjectDir(tmpDir).build()

                val linuxTask = project.tasks.register("fakeBuildLinux", FakeShimBuildSharedLibsTask::class.java).get().apply {
                    konanTarget.set("linuxX64")
                    lazyLoadModules.set(true)
                    optimized.set(false)
                    debuggable.set(true)
                    includedModuleStems.set(setOf("knode-mod-fs"))
                    konanHomePath.set(konanHome.absolutePath)
                    konanDataDirPath.set(konanData.absolutePath)
                    gradleUserHomePath.set(gradleHome.absolutePath)
                    inputKlibs.from(klibCommon, klibFs)
                    outputSharedLibsDir.set(sharedOut)
                    facadeCacheRootDir.set(facadeOut)
                    cachedLibrariesManifestFile.set(manifestOut)
                    stagingDirectories.set(listOf(stageDir.absolutePath))
                }
                // Pass 1: full buildGroupIntoCache
                linuxTask.buildSharedLibraries()
                expect(manifestOut.isFile).toBe(true)
                expect(File(sharedOut, "libklib.so").isFile).toBe(true)
                expect(File(sharedOut, "libknode.so").isFile).toBe(true)
                expect(File(sharedOut, "libknode-mod-fs.so").isFile).toBe(true)
                expect(File(stageDir, "libknode-mod-fs.so").isFile).toBe(true)

                // Pass 2: persistent cache hit skips shim calls
                val prevShimCalls = linuxTask.capturedArgsList.size
                linuxTask.buildSharedLibraries()
                expect(linuxTask.capturedArgsList.size).toBe(prevShimCalls)

                // 4. KNodeDynamicSharedLinker.executeDynamicSharedLink with fake shim & symlink staging + cleanup
                val linker = object : KNodeDynamicSharedLinker() {
                    override fun createCompilerShim(): KNodeKonanCompilerShim = object : KNodeKonanCompilerShim() {
                        override fun ensureShimJar(konanHomeDir: File, workDir: File): File =
                            File(workDir, "fake-shim.jar").apply { parentFile.mkdirs(); writeText("jar") }
                        override fun runKonanc(
                            konanHomeDir: File,
                            shimJar: File?,
                            konanDataDir: File?,
                            args: List<String>,
                            workingDir: File?
                        ): String = "ok"
                    }
                    override fun buildBaseCompilerArgs(linkTask: KotlinNativeLink): List<String> =
                        listOf("-produce", "program", "-target", "linux_x64")
                    override fun readExternalDependencyBuildArgs(linkTask: KotlinNativeLink): List<String> =
                        emptyList()
                }
                val dynProject = ProjectBuilder.builder().withProjectDir(tmpDir).build()
                dynProject.extensions.extraProperties.set("kotlin.native.home", konanHome.absolutePath)
                dynProject.plugins.apply("org.jetbrains.kotlin.multiplatform")
                val dynKmp = dynProject.extensions.getByType(KotlinMultiplatformExtension::class.java)
                val lxTarget = dynKmp.linuxX64("linuxX64")
                lxTarget.binaries.executable { entryPoint = "demo.main" }
                (dynProject as ProjectInternal).evaluate()
                val linkTask = dynProject.tasks.withType(KotlinNativeLink::class.java).first()

                val dynSharedDir = File(tmpDir, "dyn-shared").apply { mkdirs() }
                val dynDestDir = File(tmpDir, "dyn-dest").apply { mkdirs() }
                val dynOutBin = File(dynDestDir, "app.kexe").apply { writeText("old-bin") }
                File(dynDestDir, "klib.dll.a").writeText("stale-implib")
                File(dynDestDir, "libknode-mod-vm.so").writeText("stale-mod")
                val dynLib = File(dynSharedDir, "libklib.so").apply { writeText("real-so") }
                Files.createSymbolicLink(File(dynSharedDir, "libknode.so").toPath(), dynLib.toPath().fileName)

                // Inspect reflection providers on real KotlinNativeLink task
                val realLinker = KNodeDynamicSharedLinker()
                val baseArgsOrErr = try {
                    realLinker.buildBaseCompilerArgs(linkTask).isNotEmpty()
                } catch (err: GradleException) {
                    err.message.orEmpty().contains("buildBaseCompilerArgs")
                }
                expect(baseArgsOrErr).toBe(true)
                val extArgsOrErr = try {
                    realLinker.readExternalDependencyBuildArgs(linkTask)
                    true
                } catch (err: GradleException) {
                    err.message.orEmpty().contains("readExternalDependencyBuildArgs")
                }
                expect(extArgsOrErr).toBe(true)
                expect(realLinker.readKonanHomeProvider(linkTask, dynProject.provider { "/fallback-home" }).isPresent).toBe(true)
                expect(realLinker.readKonanDataDirProvider(linkTask, dynProject.provider { "/fallback-data" }).isPresent).toBe(true)

                linker.executeDynamicSharedLink(
                    linkTask = linkTask,
                    targetName = "linuxX64",
                    isOptimized = false,
                    konanHomeDir = konanHome,
                    konanDataDir = konanData,
                    gradleUserHomePathValue = gradleHome.absolutePath,
                    sharedLibsDir = dynSharedDir,
                    manifestFile = manifestOut,
                    outFile = dynOutBin,
                    destDir = dynDestDir,
                    stageSharedLibraries = true
                )
                expect(File(dynDestDir, "libklib.so").isFile).toBe(true)
                expect(File(dynDestDir, "klib.dll.a").exists()).toBe(false)
                expect(File(dynDestDir, "libknode-mod-vm.so").exists()).toBe(false)
            } finally {
                tmpDir.deleteRecursively()
            }
        }

        it("wires KNodeNativeSharedLinkHook with lazyLoadModules=true and testing disabled/custom opts on ProjectBuilder") {
            val tmpDir = Files.createTempDirectory("knode-hook-lazy-").toFile()
            try {
                // Case A: lazyLoadModules = true + mingwX64/linuxX64/macosArm64 executables + testing.enabled = false after KJest applied
                val projADir = File(tmpDir, "projA").apply { mkdirs() }
                val projectA = ProjectBuilder.builder().withName("lazyApp").withProjectDir(projADir).build()
                projectA.plugins.apply("org.jetbrains.kotlin.multiplatform")
                projectA.plugins.apply(KJestGradlePlugin::class.java)
                projectA.plugins.apply(KNodeGradlePlugin::class.java)

                val extA = projectA.extensions.getByType(KNodeExtension::class.java)
                extA.apply {
                    app {
                        appId = "com.example.lazy"
                        appName = "LazyApp"
                    }
                    backends {
                        windows()
                        linux()
                        macos()
                    }
                    modules {
                        fs()
                        lazyLoadModules = true
                    }
                    testing {
                        enabled = false
                    }
                }
                val kmpA = projectA.extensions.getByType(KotlinMultiplatformExtension::class.java)
                (kmpA.targets.getByName("mingwX64") as KotlinNativeTarget).binaries.findExecutable("debug")?.entryPoint = "demo.main"
                (kmpA.targets.getByName("linuxX64") as KotlinNativeTarget).binaries.findExecutable("debug")?.entryPoint = "demo.main"

                (projectA as ProjectInternal).evaluate()
                expect(projectA.extensions.getByType(KJestExtension::class.java).enabled.get()).toBe(false)
                expect(projectA.configurations.findByName("knodeLazyNativeModulesForLinkDebugExecutableMingwX64")).toBeNotNull()
                expect(projectA.tasks.findByName("buildKNodeSharedLibsForLinkDebugExecutableLinuxX64")).toBeNotNull()

                // Case B: custom testing options (enforceMainSourceHygiene, androidBootstrapMainClass, androidExtraJvmArgs)
                val projBDir = File(tmpDir, "projB").apply { mkdirs() }
                val projectB = ProjectBuilder.builder().withName("customTestOpts").withProjectDir(projBDir).build()
                projectB.plugins.apply("org.jetbrains.kotlin.multiplatform")
                projectB.plugins.apply(KNodeGradlePlugin::class.java)
                projectB.extensions.getByType(KNodeExtension::class.java).apply {
                    backends { jvm() }
                    testing {
                        enabled = true
                        useJestPlugin = false
                        enforceMainSourceHygiene = false
                        androidBootstrapMainClass = "com.example.Boot"
                        androidExtraJvmArgs.add("-Xmx512m")
                    }
                }
                (projectB as ProjectInternal).evaluate()
                expect(projectB.tasks.findByName(KNodeGradlePlugin.TASK_CHECK_NO_JUNIT)).toBeNotNull()
            } finally {
                tmpDir.deleteRecursively()
            }
        }
    }
}
