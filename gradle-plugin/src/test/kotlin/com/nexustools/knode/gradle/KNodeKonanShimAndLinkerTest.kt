package com.nexustools.knode.gradle

import com.nexustools.knode.jest.dsl.jestSuite
import java.io.File
import java.util.zip.ZipFile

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

        it("patches real local Kotlin/Native embeddable compiler classes when ~/.konan is present") {
            val konanRoot = File(System.getProperty("user.home"), ".konan")
            val prebuilt = konanRoot.listFiles { f ->
                f.isDirectory && f.name.startsWith("kotlin-native-prebuilt-") &&
                    File(f, "konan/lib/kotlin-native-compiler-embeddable.jar").isFile
            }?.maxByOrNull { it.name }

            if (prebuilt != null) {
                val outShimDir = File(System.getProperty("java.io.tmpdir"), "knode-test-shim-${System.nanoTime()}")
                try {
                    val mainShim = shim.ensureShimJar(prebuilt, outShimDir)
                    val optShim = shim.ensurePerFileOptShimJar(prebuilt, outShimDir)
                    expect(mainShim.isFile).toBe(true)
                    expect(optShim.isFile).toBe(true)

                    ZipFile(mainShim).use { zip ->
                        expect(zip.getEntry("org/jetbrains/kotlin/backend/konan/driver/phases/TopLevelPhasesKt.class")).toBeNotNull()
                        expect(zip.getEntry("org/jetbrains/kotlin/backend/konan/CachedLibraries.class")).toBeNotNull()
                        expect(zip.getEntry("org/jetbrains/kotlin/backend/konan/CachedLibraries\$Companion.class")).toBeNotNull()
                    }
                    ZipFile(optShim).use { zip ->
                        expect(zip.getEntry("org/jetbrains/kotlin/backend/common/lower/optimizations/PropertyAccessorInlineLowering.class")).toBeNotNull()
                    }
                } finally {
                    outShimDir.deleteRecursively()
                }
            } else {
                expect(true).toBe(true)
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
            val corePlan = plans.first { it.stem == "knode" }
            expect(corePlan.uniqueNames[0]).toBe("stdlib")
            expect(corePlan.uniqueNames.contains("org.jetbrains.kotlinx:atomicfu-cinterop-interop")).toBe(true)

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
