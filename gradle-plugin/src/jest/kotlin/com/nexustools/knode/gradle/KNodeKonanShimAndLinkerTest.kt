package com.nexustools.knode.gradle

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.zip.ZipFile

@JestSuite
val kNodeKonanShimAndLinkerSuite = jestSuite("KNodeKonanShimAndLinker") {
    describe("KNodeKonanCompilerShim and bytecode patching") {
        val shim = KNodeKonanCompilerShim()

        it("uses MainKt entry class and builds normalized override properties") {
            expect(KNodeKonanCompilerShim.KONAN_CLI_MAIN_CLASS)
                .toBe("org.jetbrains.kotlin.cli.utilities.MainKt")

            val winOverride = shim.buildKonanOverrideArg("mingwX64", "mingwX64", includeLinuxLinkerOverride = true)
            expect(winOverride)
                .toBe("cacheableTargets.mingw_x64=macos_arm64 macos_x64 linux_x64 linux_arm64 mingw_x64")

            val linuxArmOverride = shim.buildKonanOverrideArg("linuxX64", "linuxArm64", includeLinuxLinkerOverride = true)
            expect(linuxArmOverride).toContain("cacheableTargets.linux_x64=")
            expect(linuxArmOverride).toContain("clangFlags.linux_arm64=")
            expect(linuxArmOverride).toContain("linkerKonanFlags.linux_arm64=")

            val stdlibLinuxOverride = shim.buildKonanOverrideArg("linuxX64", "linuxX64", includeLinuxLinkerOverride = false)
            expect(stdlibLinuxOverride.contains("linkerKonanFlags")).toBe(false)
        }

        it("produces deterministic buildStamp values") {
            val tmpFile = File.createTempFile("knode-embeddable-", ".jar")
            try {
                tmpFile.writeBytes(byteArrayOf(1, 2, 3, 4))
                val stamp = shim.buildStamp(tmpFile)
                expect(stamp).toContain("version=v2")
                expect(stamp).toContain("size=4")
            } finally {
                tmpFile.delete()
            }
        }

        it("patches synthetic Kotlin/Native embeddable compiler classes deterministically and caches by stamp") {
            val tmpRoot = File(System.getProperty("java.io.tmpdir"), "knode-test-konan-${System.nanoTime()}")
            try {
                val konanHome = File(tmpRoot, "konan-home")
                val embeddableJar = File(konanHome, "konan/lib/kotlin-native-compiler-embeddable.jar")
                embeddableJar.parentFile.mkdirs()

                JarOutputStream(embeddableJar.outputStream().buffered()).use { jos ->
                    fun writeEntry(name: String, bytes: ByteArray) {
                        jos.putNextEntry(JarEntry(name))
                        jos.write(bytes)
                        jos.closeEntry()
                    }
                    writeEntry(
                        "org/jetbrains/kotlin/backend/konan/driver/phases/TopLevelPhasesKt.class",
                        buildSyntheticTopLevelPhasesClass()
                    )
                    writeEntry(
                        "org/jetbrains/kotlin/backend/konan/CachedLibraries.class",
                        buildSyntheticCachedLibrariesClass()
                    )
                    writeEntry(
                        "org/jetbrains/kotlin/backend/konan/CachedLibraries\$Companion.class",
                        buildSyntheticCachedLibrariesCompanionClass()
                    )
                    writeEntry(
                        "org/jetbrains/kotlin/backend/common/lower/optimizations/PropertyAccessorInlineLowering.class",
                        buildSyntheticPropertyAccessorInlineClass()
                    )
                }

                val outShimDir = File(tmpRoot, "shim-out")
                val mainShim = shim.ensureShimJar(konanHome, outShimDir)
                val optShim = shim.ensurePerFileOptShimJar(konanHome, outShimDir)
                expect(mainShim.isFile).toBe(true)
                expect(optShim.isFile).toBe(true)

                ZipFile(mainShim).use { zip ->
                    val topEntry = zip.getEntry("org/jetbrains/kotlin/backend/konan/driver/phases/TopLevelPhasesKt.class")
                    expect(topEntry).toBeNotNull()
                    val topBytes = zip.getInputStream(topEntry!!).use { it.readBytes() }
                    val topText = topBytes.toString(Charsets.UTF_8)
                    expect(topText).toContain("getHasDynamicCaches")
                    expect(topText.contains("getHasStaticCaches")).toBe(false)

                    val cachedEntry = zip.getEntry("org/jetbrains/kotlin/backend/konan/CachedLibraries.class")
                    expect(cachedEntry).toBeNotNull()
                    val cachedBytes = zip.getInputStream(cachedEntry!!).use { it.readBytes() }
                    // Verify `invokestatic Intrinsics.areEqual` (0xB8) was replaced with `pop; pop; iconst_0` (0x57, 0x57, 0x03) before `ifeq` (0x99).
                    val patchedGuard = byteArrayOf(0x57, 0x57, 0x03, 0x99.toByte())
                    expect(containsSubarray(cachedBytes, patchedGuard)).toBe(true)

                    val companionEntry = zip.getEntry("org/jetbrains/kotlin/backend/konan/CachedLibraries\$Companion.class")
                    expect(companionEntry).toBeNotNull()
                    val companionBytes = zip.getInputStream(companionEntry!!).use { it.readBytes() }
                    val companionText = companionBytes.toString(Charsets.UTF_8)
                    expect(companionText).toContain("java/lang/String")
                    expect(companionText).toContain("replace")
                    expect(companionText).toContain("(CC)Ljava/lang/String;")
                    // Verify `bipush ':'; bipush '_'; invokevirtual` was inserted.
                    expect(containsSubarray(companionBytes, byteArrayOf(0x10, ':'.code.toByte(), 0x10, '_'.code.toByte(), 0xB6.toByte()))).toBe(true)
                }

                ZipFile(optShim).use { zip ->
                    val propEntry = zip.getEntry("org/jetbrains/kotlin/backend/common/lower/optimizations/PropertyAccessorInlineLowering.class")
                    expect(propEntry).toBeNotNull()
                    val propBytes = zip.getInputStream(propEntry!!).use { it.readBytes() }
                    // Verify `aload_0; aload_1; invokevirtual; ireturn` became `nop; nop; nop; nop; iconst_0; ireturn`.
                    expect(containsSubarray(propBytes, byteArrayOf(0x00, 0x00, 0x00, 0x00, 0x03, 0xAC.toByte()))).toBe(true)
                }

                // Re-running with unchanged embeddable JAR reuses the cached shim JAR via stamp match.
                val firstModified = mainShim.lastModified()
                val secondShim = shim.ensureShimJar(konanHome, outShimDir)
                expect(secondShim.absolutePath).toBe(mainShim.absolutePath)
                expect(secondShim.lastModified()).toBe(firstModified)
            } finally {
                tmpRoot.deleteRecursively()
            }
        }
    }

    describe("KNodeKlibManifestInfo linkerOpts and catalog normalization") {
        it("parses linkerOpts, target linkerOpts, native_targets, and shell-quoted tokens") {
            val manifestText = """
                unique_name=com.nexustools.knode.modules:tls
                short_name=tls
                depends=stdlib com.nexustools.knode:common
                native_targets=mingw_x64 linux_x64
                linkerOpts=-lm -L"C:/Program Files/Test"
                linkerOpts.mingw_x64=-lcrypt32 -lsecur32
                interop=true
            """.trimIndent()

            val info = KNodeKlibManifestInfo.parseManifestText(
                klibLocation = File("tls.klib"),
                manifestText = manifestText,
                konanTargetName = "mingwX64"
            )
            expect(info.uniqueName).toBe("com.nexustools.knode.modules:tls")
            expect(info.targets).toHaveLength(2)
            expect(info.isInterop).toBe(true)
            expect(info.linkerOpts).toHaveLength(4)
            expect(info.linkerOpts[1]).toBe("-LC:/Program Files/Test")
            expect(info.linkerOpts[2]).toBe("-lcrypt32")
            expect(info.linkerOpts[3]).toBe("-lsecur32")
        }

        it("classifies atomicfu-cinterop-interop in core, normalizes targets, and provides register symbols") {
            val catalog = KNodeNativeSharedLibraryCatalog()
            expect(KNodeNativeSharedLibraryCatalog.toKonanTargetName("mingwX64")).toBe("mingw_x64")
            expect(KNodeNativeSharedLibraryCatalog.cacheStem("com.nexustools.knode:common"))
                .toBe("com.nexustools.knode_common")
            expect(KNodeNativeSharedLibraryCatalog.cacheArtifactFileName("com.nexustools.knode:common", "mingwX64"))
                .toBe("com.nexustools.knode_common-cache.dll")
            expect(KNodeNativeSharedLibraryCatalog.cacheArtifactFileName("com.nexustools.knode:common", "linuxX64"))
                .toBe("libcom.nexustools.knode_common-cache.so")
            expect(KNodeNativeSharedLibraryCatalog.cacheArtifactFileName("com.nexustools.knode:common", "macosArm64"))
                .toBe("libcom.nexustools.knode_common-cache.dylib")

            val manifests = listOf(
                KNodeKlibManifestInfo(File("common.klib"), "com.nexustools.knode:common", depends = listOf("org.jetbrains.kotlinx:atomicfu", "stdlib")),
                KNodeKlibManifestInfo(File("atomicfu.klib"), "org.jetbrains.kotlinx:atomicfu", depends = listOf("org.jetbrains.kotlinx:atomicfu-cinterop-interop", "stdlib")),
                KNodeKlibManifestInfo(File("atomicfu-cinterop.klib"), "org.jetbrains.kotlinx:atomicfu-cinterop-interop", depends = listOf("stdlib")),
                KNodeKlibManifestInfo(File("stdlib.klib"), "stdlib"),
                KNodeKlibManifestInfo(File("fs.klib"), "com.nexustools.knode.modules:fs", depends = listOf("com.nexustools.knode:common"))
            )
            val plans = catalog.planSharedLibraries(manifests, "mingwX64", lazyLoadModules = true)
            val klibPlan = plans.first { it.stem == "klib" }
            expect(klibPlan.uniqueNames[0]).toBe("stdlib")
            expect(klibPlan.uniqueNames.contains("org.jetbrains.kotlinx:atomicfu-cinterop-interop")).toBe(true)
            val corePlan = plans.first { it.stem == "knode" }
            expect(corePlan.dependencyStems.contains("klib")).toBe(true)

            val fsPlan = plans.first { it.stem == "knode-mod-fs" }
            expect(catalog.forcedExportSymbolsForGroup(fsPlan)).toHaveLength(1)
            expect(catalog.forcedExportSymbolsForGroup(fsPlan)[0]).toBe("knode_mod_fs_register")
        }

        it("resolves snake_case and camelCase register bridges and skips already exported symbols") {
            val defined = setOf(
                "kfun:com.nexustools.knode.modules.fs#knode_mod_fs_register(){}",
                "kfun:com.nexustools.knode.modules.path#knodeModPathRegister(){}",
                "knode_mod_os_register"
            )
            val bridges = KNodeNativeLinkerSupport.resolveForcedExportBridges(
                definedSymbols = defined,
                forcedExportSymbols = listOf(
                    "knode_mod_fs_register",
                    "knode_mod_path_register",
                    "knode_mod_os_register",
                    "knode_mod_missing_register"
                ),
                isMacOs = false
            )
            expect(bridges).toEqual(
                listOf(
                    "knode_mod_fs_register" to "kfun:com.nexustools.knode.modules.fs#knode_mod_fs_register(){}",
                    "knode_mod_path_register" to "kfun:com.nexustools.knode.modules.path#knodeModPathRegister(){}"
                )
            )
        }

        it("renders LLVM forced export bridge IR cleanly for Windows, Linux, and macOS") {
            val winIr = KNodeNativeLinkerSupport.renderForcedExportBridgeIr(
                konanTarget = "mingw_x64",
                bridges = listOf(
                    "knode_mod_path_register" to "kfun:com.nexustools.knode.modules.path#knodeModPathRegister(){}"
                )
            )
            expect(winIr.contains("target triple = \"x86_64-pc-windows-gnu\"")).toBe(true)
            expect(winIr.contains("define dllexport void @\"knode_mod_path_register\"()")).toBe(true)
            expect(winIr.contains("tail call void @\"kfun:com.nexustools.knode.modules.path#knodeModPathRegister(){}\"()")).toBe(true)

            val linuxIr = KNodeNativeLinkerSupport.renderForcedExportBridgeIr(
                konanTarget = "linux_x64",
                bridges = listOf(
                    "knode_mod_fs_register" to "kfun:com.nexustools.knode.modules.fs#knode_mod_fs_register(){}"
                )
            )
            expect(linuxIr.contains("target triple = \"x86_64-unknown-linux-gnu\"")).toBe(true)
            expect(linuxIr.contains("define dso_local void @\"knode_mod_fs_register\"()")).toBe(true)

            val macIr = KNodeNativeLinkerSupport.renderForcedExportBridgeIr(
                konanTarget = "macos_arm64",
                bridges = listOf(
                    "knode_mod_fs_register" to "_kfun:com.nexustools.knode.modules.fs#knode_mod_fs_register(){}",
                    "knode_mod_path_register" to "kfun:com.nexustools.knode.modules.path#knodeModPathRegister(){}"
                )
            )
            expect(macIr.contains("target triple = \"arm64-apple-macos11.0\"")).toBe(true)
            expect(macIr.contains("define void @\"knode_mod_fs_register\"()")).toBe(true)
            expect(macIr.contains("declare void @\"kfun:com.nexustools.knode.modules.fs#knode_mod_fs_register(){}\"()")).toBe(true)
            expect(macIr.contains("declare void @\"\\01kfun:com.nexustools.knode.modules.path#knodeModPathRegister(){}\"()")).toBe(true)
        }
    }
}

private class SyntheticClassWriter(
    private val thisClass: String,
    private val superClass: String = "java/lang/Object"
) {
    private val cpBytes = ByteArrayOutputStream()
    private var cpCount = 1
    private val utf8Cache = LinkedHashMap<String, Int>()
    private val classCache = LinkedHashMap<String, Int>()
    private val methods = ArrayList<MethodSpec>()

    private data class MethodSpec(
        val nameIdx: Int,
        val descIdx: Int,
        val codeAttrNameIdx: Int,
        val maxStack: Int,
        val maxLocals: Int,
        val code: ByteArray
    )

    fun utf8(value: String): Int = utf8Cache.getOrPut(value) {
        val idx = cpCount++
        val bytes = value.toByteArray(Charsets.UTF_8)
        cpBytes.write(1)
        cpBytes.write((bytes.size ushr 8) and 0xFF)
        cpBytes.write(bytes.size and 0xFF)
        cpBytes.write(bytes)
        idx
    }

    fun clazz(internalName: String): Int = classCache.getOrPut(internalName) {
        val nameIdx = utf8(internalName)
        val idx = cpCount++
        cpBytes.write(7)
        cpBytes.write((nameIdx ushr 8) and 0xFF)
        cpBytes.write(nameIdx and 0xFF)
        idx
    }

    fun nameAndType(name: String, desc: String): Int {
        val n = utf8(name)
        val d = utf8(desc)
        val idx = cpCount++
        cpBytes.write(12)
        cpBytes.write((n ushr 8) and 0xFF)
        cpBytes.write(n and 0xFF)
        cpBytes.write((d ushr 8) and 0xFF)
        cpBytes.write(d and 0xFF)
        return idx
    }

    fun fieldRef(owner: String, name: String, desc: String): Int {
        val c = clazz(owner)
        val nat = nameAndType(name, desc)
        val idx = cpCount++
        cpBytes.write(9)
        cpBytes.write((c ushr 8) and 0xFF)
        cpBytes.write(c and 0xFF)
        cpBytes.write((nat ushr 8) and 0xFF)
        cpBytes.write(nat and 0xFF)
        return idx
    }

    fun methodRef(owner: String, name: String, desc: String): Int {
        val c = clazz(owner)
        val nat = nameAndType(name, desc)
        val idx = cpCount++
        cpBytes.write(10)
        cpBytes.write((c ushr 8) and 0xFF)
        cpBytes.write(c and 0xFF)
        cpBytes.write((nat ushr 8) and 0xFF)
        cpBytes.write(nat and 0xFF)
        return idx
    }

    fun addMethod(name: String, desc: String, maxStack: Int, maxLocals: Int, code: ByteArray) {
        methods += MethodSpec(
            nameIdx = utf8(name),
            descIdx = utf8(desc),
            codeAttrNameIdx = utf8("Code"),
            maxStack = maxStack,
            maxLocals = maxLocals,
            code = code
        )
    }

    fun toByteArray(): ByteArray {
        val thisIdx = clazz(thisClass)
        val superIdx = clazz(superClass)
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { dos ->
            dos.writeInt(0xCAFEBABE.toInt())
            dos.writeShort(0)
            dos.writeShort(52)
            dos.writeShort(cpCount)
            dos.write(cpBytes.toByteArray())
            dos.writeShort(0x0021)
            dos.writeShort(thisIdx)
            dos.writeShort(superIdx)
            dos.writeShort(0) // interfaces
            dos.writeShort(0) // fields
            dos.writeShort(methods.size)
            for (m in methods) {
                dos.writeShort(0x0001)
                dos.writeShort(m.nameIdx)
                dos.writeShort(m.descIdx)
                dos.writeShort(1) // Code attribute
                dos.writeShort(m.codeAttrNameIdx)
                dos.writeInt(12 + m.code.size)
                dos.writeShort(m.maxStack)
                dos.writeShort(m.maxLocals)
                dos.writeInt(m.code.size)
                dos.write(m.code)
                dos.writeShort(0) // exception_table_length
                dos.writeShort(0) // attributes_count
            }
            dos.writeShort(0) // class attributes
        }
        return out.toByteArray()
    }
}

internal fun buildSyntheticTopLevelPhasesClass(): ByteArray =
    SyntheticClassWriter("org/jetbrains/kotlin/backend/konan/driver/phases/TopLevelPhasesKt").apply {
        utf8("getHasStaticCaches")
    }.toByteArray()

internal fun buildSyntheticCachedLibrariesClass(): ByteArray =
    SyntheticClassWriter("org/jetbrains/kotlin/backend/konan/CachedLibraries").apply {
        val cpTarget = fieldRef(
            "org/jetbrains/kotlin/backend/konan/CachedLibraries",
            "target",
            "Lorg/jetbrains/kotlin/konan/target/KonanTarget;"
        )
        val cpMingw = fieldRef(
            "org/jetbrains/kotlin/konan/target/KonanTarget\$MINGW_X64",
            "INSTANCE",
            "Lorg/jetbrains/kotlin/konan/target/KonanTarget\$MINGW_X64;"
        )
        val cpAreEqual = methodRef(
            "kotlin/jvm/internal/Intrinsics",
            "areEqual",
            "(Ljava/lang/Object;Ljava/lang/Object;)Z"
        )
        addMethod(
            name = "<init>",
            desc = "()V",
            maxStack = 2,
            maxLocals = 1,
            code = byteArrayOf(
                0x2A,
                0xB4.toByte(), ((cpTarget ushr 8) and 0xFF).toByte(), (cpTarget and 0xFF).toByte(),
                0xB2.toByte(), ((cpMingw ushr 8) and 0xFF).toByte(), (cpMingw and 0xFF).toByte(),
                0xB8.toByte(), ((cpAreEqual ushr 8) and 0xFF).toByte(), (cpAreEqual and 0xFF).toByte(),
                0x99.toByte(), 0x00, 0x03,
                0xB1.toByte()
            )
        )
    }.toByteArray()

internal fun buildSyntheticCachedLibrariesCompanionClass(): ByteArray =
    SyntheticClassWriter("org/jetbrains/kotlin/backend/konan/CachedLibraries\$Companion").apply {
        val cpGetUnique = methodRef(
            "org/jetbrains/kotlin/library/KotlinLibraryKt",
            "getUniqueName",
            "(Lorg/jetbrains/kotlin/library/BaseKotlinLibrary;)Ljava/lang/String;"
        )
        val cpSbAppend = methodRef(
            "java/lang/StringBuilder",
            "append",
            "(Ljava/lang/String;)Ljava/lang/StringBuilder;"
        )
        val cpFileChild = methodRef(
            "org/jetbrains/kotlin/konan/file/File",
            "child",
            "(Ljava/lang/String;)Lorg/jetbrains/kotlin/konan/file/File;"
        )
        addMethod(
            name = "getCachedLibraryName",
            desc = "(Ljava/lang/String;)Ljava/lang/String;",
            maxStack = 2,
            maxLocals = 2,
            code = byteArrayOf(
                0x2A,
                0x2B,
                0xB6.toByte(), ((cpSbAppend ushr 8) and 0xFF).toByte(), (cpSbAppend and 0xFF).toByte(),
                0xB0.toByte()
            )
        )
        addMethod(
            name = "getPerFileCachedLibraryName",
            desc = "(Lorg/jetbrains/kotlin/library/KotlinLibrary;)Ljava/lang/String;",
            maxStack = 2,
            maxLocals = 2,
            code = byteArrayOf(
                0x2B,
                0xB8.toByte(), ((cpGetUnique ushr 8) and 0xFF).toByte(), (cpGetUnique and 0xFF).toByte(),
                0xB6.toByte(), ((cpSbAppend ushr 8) and 0xFF).toByte(), (cpSbAppend and 0xFF).toByte(),
                0xB0.toByte()
            )
        )
        addMethod(
            name = "computeLibraryCacheDirectory",
            desc = "(Lorg/jetbrains/kotlin/konan/file/File;Lorg/jetbrains/kotlin/library/KotlinLibrary;Ljava/lang/String;)Lorg/jetbrains/kotlin/konan/file/File;",
            maxStack = 2,
            maxLocals = 4,
            code = byteArrayOf(
                0x2A,
                0x2C,
                0xB8.toByte(), ((cpGetUnique ushr 8) and 0xFF).toByte(), (cpGetUnique and 0xFF).toByte(),
                0xB6.toByte(), ((cpFileChild ushr 8) and 0xFF).toByte(), (cpFileChild and 0xFF).toByte(),
                0xB0.toByte()
            )
        )
    }.toByteArray()

internal fun buildSyntheticPropertyAccessorInlineClass(): ByteArray =
    SyntheticClassWriter("org/jetbrains/kotlin/backend/common/lower/optimizations/PropertyAccessorInlineLowering").apply {
        val cpClosedWorld = methodRef(
            "org/jetbrains/kotlin/backend/common/lower/optimizations/PropertyAccessorInlineLowering",
            "isSafeToInlineInClosedWorld",
            "(Lorg/jetbrains/kotlin/ir/declarations/IrProperty;)Z"
        )
        addMethod(
            name = "isSafeToInline",
            desc = "(Lorg/jetbrains/kotlin/ir/declarations/IrProperty;)Z",
            maxStack = 2,
            maxLocals = 2,
            code = byteArrayOf(
                0x2A,
                0x2B,
                0xB6.toByte(), ((cpClosedWorld ushr 8) and 0xFF).toByte(), (cpClosedWorld and 0xFF).toByte(),
                0xAC.toByte()
            )
        )
    }.toByteArray()

private fun containsSubarray(haystack: ByteArray, needle: ByteArray): Boolean {
    if (needle.isEmpty()) return true
    if (haystack.size < needle.size) return false
    for (i in 0..(haystack.size - needle.size)) {
        var matched = true
        for (j in needle.indices) {
            if (haystack[i + j] != needle[j]) {
                matched = false
                break
            }
        }
        if (matched) return true
    }
    return false
}
