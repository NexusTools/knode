package com.nexustools.knode.gradle

import com.nexustools.knode.gradle.settings.KNodeSettingsPlugin
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@JestSuite
val kNodeNativeSharedLibraryCatalogSuite = jestSuite("KNodeNativeSharedLibraryCatalog") {
    describe("classifyKlibGroup and platform filenames") {
        val catalog = KNodeNativeSharedLibraryCatalog()

        it("classifies Konan runtime into klib, knode core into knode, desktop runtime per OS, and returns null on non-desktop") {
            val stdlib = KNodeKlibManifestInfo(File("stdlib.klib"), "stdlib")
            val common = KNodeKlibManifestInfo(File("common.klib"), "com.nexustools.knode:common")
            val system = KNodeKlibManifestInfo(File("system.klib"), "com.nexustools.knode:system")
            val desktop = KNodeKlibManifestInfo(File("desktop.klib"), "com.nexustools.knode:desktop")

            expect(catalog.classifyKlibGroup(stdlib, "mingwX64")?.stem).toBe("klib")
            expect(catalog.classifyKlibGroup(common, "mingwX64")?.stem).toBe("knode")
            expect(catalog.classifyKlibGroup(system, "mingwX64")?.stem).toBe("knode")
            expect(catalog.classifyKlibGroup(desktop, "mingwX64")?.stem).toBe("knode-windows")
            expect(catalog.classifyKlibGroup(desktop, "macosArm64")?.stem).toBe("knode-macos")
            expect(catalog.classifyKlibGroup(desktop, "linuxX64")?.stem).toBe("knode-linux")

            for (nonDesktop in listOf("iosArm64", "iosSimulatorArm64", "androidArm64", "jvm", "wasmJs", "js")) {
                expect(catalog.classifyKlibGroup(stdlib, nonDesktop)).toBeNull()
                expect(catalog.classifyKlibGroup(common, nonDesktop)).toBeNull()
                expect(catalog.planSharedLibraries(listOf(stdlib, common), nonDesktop).isEmpty()).toBe(true)
            }
        }

        it("classifies all 35 built-in modules, extensions, and jest framework") {
            for (mod in KNodeBuiltinModuleDescriptor.values()) {
                val manifest = KNodeKlibManifestInfo(
                    klibFile = File("${mod.sharedLibStem}.klib"),
                    uniqueName = "com.nexustools.knode.modules:${mod.mavenArtifactId}"
                )
                val plan = catalog.classifyKlibGroup(manifest, "mingwX64")
                expect(plan).toBeNotNull()
                expect(plan?.stem).toBe(mod.sharedLibStem)
                expect(plan?.isDynamicModule).toBe(true)
            }

            val ipcManifest = KNodeKlibManifestInfo(File("ipc.klib"), "com.nexustools.knode.extensions:ipc")
            val wsServerManifest = KNodeKlibManifestInfo(
                File("ws-server.klib"),
                "com.nexustools.knode.extensions.websockets:server"
            )
            val jestManifest = KNodeKlibManifestInfo(File("jest.klib"), "com.nexustools.knode.jest:core")

            expect(catalog.classifyKlibGroup(ipcManifest, "linuxX64")?.stem).toBe("knode-ext-ipc")
            expect(catalog.classifyKlibGroup(wsServerManifest, "linuxX64")?.stem).toBe("knode-ext-websockets-server")
            expect(catalog.classifyKlibGroup(jestManifest, "linuxX64")?.stem).toBe("knode-jest")

            for (ext in listOf("webrtc", "gamepad", "nulllogger", "fetchcache", "daemon", "location", "usb", "bluetooth", "webauthn", "schema")) {
                val m = KNodeKlibManifestInfo(File("$ext.klib"), "com.nexustools.knode.extensions:$ext")
                expect(catalog.classifyKlibGroup(m, "mingwX64")?.stem).toBe("knode-ext-$ext")
            }
            for (aiSub in listOf("common", "openai", "claude", "gemini", "grok", "lmstudio", "antigravity", "copilot")) {
                val m = KNodeKlibManifestInfo(File("aitooling-$aiSub.klib"), "com.nexustools.knode.extensions.aitooling:$aiSub")
                expect(catalog.classifyKlibGroup(m, "mingwX64")?.stem).toBe("knode-ext-aitooling-$aiSub")
            }
            val canonicalWithNewExts = catalog.buildCanonicalManifestSet(
                konanTarget = "mingwX64",
                includeDesktop = false,
                includeAllModules = false,
                includedExtensions = setOf(
                    ":extensions:nulllogger",
                    ":extensions:fetchcache",
                    ":extensions:aitooling:common",
                    ":extensions:aitooling:openai",
                    ":extensions:aitooling:copilot",
                    ":extensions:ast:common",
                    ":extensions:ast:kotlin",
                    ":extensions:codeanalysis"
                )
            )
            expect(canonicalWithNewExts.any { it.uniqueName == "com.nexustools.knode.extensions:nulllogger" }).toBe(true)
            expect(canonicalWithNewExts.any { it.uniqueName == "com.nexustools.knode.extensions:fetchcache" }).toBe(true)
            expect(canonicalWithNewExts.any { it.uniqueName == "com.nexustools.knode.extensions.aitooling:common" }).toBe(true)
            expect(canonicalWithNewExts.any { it.uniqueName == "com.nexustools.knode.extensions.aitooling:openai" }).toBe(true)
            expect(canonicalWithNewExts.any { it.uniqueName == "com.nexustools.knode.extensions.aitooling:copilot" }).toBe(true)
            expect(canonicalWithNewExts.any { it.uniqueName == "com.nexustools.knode.extensions.ast:common" }).toBe(true)
            expect(canonicalWithNewExts.any { it.uniqueName == "com.nexustools.knode.extensions.ast:kotlin" }).toBe(true)
            expect(canonicalWithNewExts.any { it.uniqueName == "com.nexustools.knode.extensions:codeanalysis" }).toBe(true)
            expect(
                catalog.classifyKlibGroup(
                    KNodeKlibManifestInfo(File("ast-common.klib"), "com.nexustools.knode.extensions.ast:common"),
                    "linuxX64"
                )?.stem
            ).toBe("knode-ext-ast-common")
            expect(
                catalog.classifyKlibGroup(
                    KNodeKlibManifestInfo(File("ast-kotlin.klib"), "com.nexustools.knode.extensions.ast:kotlin"),
                    "mingwX64"
                )?.stem
            ).toBe("knode-ext-ast-kotlin")
            expect(
                catalog.classifyKlibGroup(
                    KNodeKlibManifestInfo(File("codeanalysis.klib"), "com.nexustools.knode.extensions:codeanalysis"),
                    "macosArm64"
                )?.stem
            ).toBe("knode-ext-codeanalysis")
            expect(
                catalog.classifyKlibGroup(
                    KNodeKlibManifestInfo(File("bt-cinterop.klib"), "com.nexustools.knode.extensions:bluetooth-cinterop-cb"),
                    "macosArm64"
                )?.stem
            ).toBe("knode-ext-bluetooth")
            expect(
                catalog.classifyKlibGroup(
                    KNodeKlibManifestInfo(File("sub-cinterop.klib"), "com.nexustools.knode.extensions.audio:core-cinterop-aaudio"),
                    "linuxX64"
                )?.stem
            ).toBe("knode-ext-audio-core")

            val moduleCinterops = listOf(
                "com.nexustools.knode.modules:fs-cinterop-fsevents" to "knode-mod-fs",
                "com.nexustools.knode.modules:os-cinterop-appleos" to "knode-mod-os",
                "com.nexustools.knode.modules:os-cinterop-linuxos" to "knode-mod-os",
                "com.nexustools.knode.modules:os-cinterop-win32os" to "knode-mod-os",
                "com.nexustools.knode.modules:tls-cinterop-applenw" to "knode-mod-tls",
                "com.nexustools.knode.modules:tty-cinterop-posixtty" to "knode-mod-tty",
                "com.nexustools.knode.modules:zlib-cinterop-applecompression" to "knode-mod-zlib",
                "com.nexustools.knode.modules:child-process-cinterop-posixspawn" to "knode-mod-child-process"
            )
            for (target in listOf("macosArm64", "linuxArm64", "mingwX64")) {
                for ((uniqueName, expectedStem) in moduleCinterops) {
                    expect(
                        catalog.classifyKlibGroup(
                            KNodeKlibManifestInfo(File("$expectedStem-cinterop.klib"), uniqueName),
                            target
                        )?.stem
                    ).toBe(expectedStem)
                }
            }
        }

        it("formats Windows DLLs without lib prefix alongside Linux .so and macOS .dylib") {
            expect(catalog.formatSharedLibraryFileName("klib", "mingwX64")).toBe("klib.dll")
            expect(catalog.formatImportLibraryFileName("klib", "mingwX64")).toBe("klib.dll.a")
            expect(catalog.formatSharedLibraryFileName("klib", "linuxX64")).toBe("libklib.so")
            expect(catalog.formatSharedLibraryFileName("klib", "macosArm64")).toBe("libklib.dylib")
            expect(catalog.formatSharedLibraryFileName("knode", "mingwX64")).toBe("knode.dll")
            expect(catalog.formatSharedLibraryFileName("knode-mod-fs", "mingwX64")).toBe("knode-mod-fs.dll")
            expect(catalog.formatImportLibraryFileName("knode-mod-fs", "mingwX64")).toBe("knode-mod-fs.dll.a")

            expect(catalog.formatSharedLibraryFileName("knode-mod-fs", "linuxX64")).toBe("libknode-mod-fs.so")
            expect(catalog.formatImportLibraryFileName("knode-mod-fs", "linuxX64")).toBeNull()

            expect(catalog.formatSharedLibraryFileName("knode-mod-fs", "macosArm64")).toBe("libknode-mod-fs.dylib")
            expect(catalog.formatImportLibraryFileName("knode-mod-fs", "macosArm64")).toBeNull()
        }

        it("orders shared libraries with Kahn topological sort and honors lazyLoadModules flag") {
            val manifests = catalog.buildCanonicalManifestSet(
                konanTarget = "mingwX64",
                includeDesktop = true,
                includeAllModules = true,
                includedExtensions = setOf(":extensions:ipc", ":extensions:binarycodecs"),
                includeJest = true
            )

            val eagerPlans = catalog.planSharedLibraries(
                manifests = manifests,
                konanTarget = "mingwX64",
                lazyLoadModules = false,
                includedModuleStems = setOf("knode-mod-fs", "knode-mod-stream", "knode-mod-os", "knode-mod-path")
            )
            val eagerStems = eagerPlans.map { it.stem }
            expect(eagerStems.indexOf("klib") < eagerStems.indexOf("knode")).toBe(true)
            expect(eagerStems.indexOf("knode") < eagerStems.indexOf("knode-windows")).toBe(true)
            expect(eagerStems.indexOf("knode-mod-stream") < eagerStems.indexOf("knode-mod-fs")).toBe(true)
            expect(eagerStems.indexOf("knode-mod-fs") < eagerStems.indexOf("knode-jest")).toBe(true)
            val eagerFsPlan = eagerPlans.first { it.stem == "knode-mod-fs" }
            expect(eagerFsPlan.linkDirectlyIntoConsumer).toBe(true)
            expect(eagerPlans.any { it.stem == "knode-mod-vm" }).toBe(false)

            val lazyPlans = catalog.planSharedLibraries(
                manifests = manifests,
                konanTarget = "mingwX64",
                lazyLoadModules = true
            )
            val dynamicModulePlans = lazyPlans.filter { it.isDynamicModule }
            expect(dynamicModulePlans).toHaveLength(35)
            for (modPlan in dynamicModulePlans) {
                expect(modPlan.linkDirectlyIntoConsumer).toBe(false)
                expect(modPlan.stageBesideExecutable).toBe(true)
            }
            val klibPlan = lazyPlans.first { it.stem == "klib" }
            expect(klibPlan.linkDirectlyIntoConsumer).toBe(true)
            val corePlan = lazyPlans.first { it.stem == "knode" }
            expect(corePlan.linkDirectlyIntoConsumer).toBe(true)
        }
    }

    describe("KNodeWindowsCoffObjectPartitioner and KNodeSettingsPlugin") {
        it("inspects valid COFF object headers, buckets by weights, and rejects bad magic") {
            val partitioner = KNodeWindowsCoffObjectPartitioner(
                maxSectionsPerBucket = 100,
                maxSymbolsPerBucket = 100,
                maxObjectsPerBucket = 3
            )
            val header = ByteBuffer.allocate(KNodeWindowsCoffObjectPartitioner.COFF_HEADER_SIZE)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putShort(0, KNodeWindowsCoffObjectPartitioner.IMAGE_FILE_MACHINE_AMD64.toShort())
                .putShort(2, 12.toShort())
                .putInt(12, 42)
                .array()
            val (sections, symbols) = partitioner.inspectCoffHeader(header, "test.o")
            expect(sections).toBe(12)
            expect(symbols).toBe(42)

            val buckets = partitioner.partitionWeightedItems(
                items = listOf("a", "b", "c", "d"),
                sectionCost = { 45 },
                symbolCost = { 30 }
            )
            expect(buckets).toHaveLength(2)

            val badHeader = ByteArray(KNodeWindowsCoffObjectPartitioner.COFF_HEADER_SIZE)
            var thrown: Throwable? = null
            try {
                partitioner.inspectCoffHeader(badHeader, "corrupt.o")
            } catch (t: Throwable) {
                thrown = t
            }
            expect(thrown).toBeNotNull()
        }

        it("renders Android companion wrapper scripts cleanly from KNodeSettingsPlugin") {
            val settingsPlugin = KNodeSettingsPlugin()
            val buildScript = settingsPlugin.renderAndroidCompanionBuildScript(
                targetKmpProjectPath = ":",
                applicationId = "com.example.demo",
                minSdk = 24,
                compileSdk = 37,
                targetSdk = 37
            )
            expect(buildScript).toContain("id(\"com.android.application\")")
            expect(buildScript).toContain("applicationId = \"com.example.demo\"")
            expect(buildScript).toContain("compileSdk = 37")
        }
    }
}
