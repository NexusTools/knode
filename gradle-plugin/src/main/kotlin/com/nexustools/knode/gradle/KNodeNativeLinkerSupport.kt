package com.nexustools.knode.gradle

import org.gradle.api.GradleException
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Locale
import java.util.Properties

/**
 * Internal helper object housing native toolchain discovery, Stage B shared library linking
 * (Windows `clang++`/`ld.lld`, Linux `ld.lld`, macOS `xcrun ld`), COFF weak-symbol `.def` generation,
 * Windows dead-intrinsic stub generation, klib native payload extraction, and facade support copying.
 */
internal object KNodeNativeLinkerSupport {
    private const val STUB_SYMBOL = "__knode_win_dead_stub"

    val WINDOWS_SYSTEM_LIBS: List<String> = listOf(
        "shell32",
        "ole32",
        "oleaut32",
        "uuid",
        "shlwapi",
        "winmm",
        "ws2_32",
        "advapi32",
        "crypt32",
        "version",
        "ntdll",
        "rpcrt4",
        "secur32",
        "wininet",
        "winhttp",
        "iphlpapi",
        "dnsapi",
        "userenv",
        "psapi"
    )

    private val STANDARD_MINGW_RUNTIME_LIBS: List<String> = listOf(
        "kernel32",
        "bcrypt",
        "mingw32",
        "mingwex",
        "moldname",
        "msvcrt",
        "msvcrt-os",
        "ucrt",
        "ucrtbase",
        "gcc",
        "gcc_eh",
        "gcc_s",
        "winpthread",
        "pthread",
        "stdc++",
        "c++"
    )

    private val WINDOWS_LINKER_BUILTIN_SYMBOLS: Set<String> = setOf(
        "__image_base__",
        "_image_base__",
        "__ImageBase",
        "__CTOR_LIST__",
        "__DTOR_LIST__",
        "__RUNTIME_PSEUDO_RELOC_LIST__",
        "__RUNTIME_PSEUDO_RELOC_LIST_END__",
        "__bss_start__",
        "__bss_end__",
        "__data_start__",
        "__data_end__",
        "_end",
        "_fltused",
        "@feat.00"
    )

    fun mergedWindowsSystemLibs(extraWindowsSystemLibs: List<String> = emptyList()): List<String> =
        (WINDOWS_SYSTEM_LIBS + extraWindowsSystemLibs)
            .map { it.trim().removePrefix("-l") }
            .filter { it.isNotEmpty() }
            .distinct()

    private data class CoffWeakSymbol(val name: String, val isData: Boolean)

    private data class RawCoffSym(
        val name: String,
        val secNum: Int,
        val type: Int,
        val storageClass: Int,
        val auxCount: Int,
        val symOffset: Int
    )

    private class CoffObjectInfo(
        val sectionCharacteristics: IntArray,
        val symByIndex: Array<RawCoffSym?>,
        val symEntrySize: Int
    )

    fun isStaticPlatformCacheKlib(uniqueName: String, konanTarget: String): Boolean =
        KNodeNativeSharedLibraryCatalog.isPlatformKlibUniqueName(uniqueName) &&
            (KNodeNativeSharedLibraryCatalog.isLinuxKonanTarget(konanTarget) ||
                KNodeNativeSharedLibraryCatalog.isWindowsKonanTarget(konanTarget))

    fun copyFacadeSupportToCacheDir(srcMetaDir: File, dstCacheDir: File) {
        val dstBinDir = File(dstCacheDir, "bin")
        dstBinDir.mkdirs()
        File(srcMetaDir, "metadata.properties").copyTo(
            File(dstCacheDir, "metadata.properties"),
            overwrite = true
        )
        File(srcMetaDir, "bitcode_deps").copyTo(
            File(dstBinDir, "bitcode_deps"),
            overwrite = true
        )
        val srcIrDir = File(srcMetaDir, "ir")
        if (srcIrDir.isDirectory) {
            copyIrDirectory(srcIrDir, File(dstCacheDir, "ir"))
        }
    }

    fun copyIrDirectory(srcIrDir: File, dstIrDir: File) {
        dstIrDir.mkdirs()
        srcIrDir.listFiles()?.forEach { child ->
            if (child.isFile) {
                child.copyTo(File(dstIrDir, child.name), overwrite = true)
            }
        }
    }

    fun collectGroupAndPlatformLinkerOpts(
        groupKlibs: List<KNodeKlibManifestInfo>,
        konanHomeDir: File,
        konanTarget: String
    ): List<String> {
        val normTarget = KNodeNativeSharedLibraryCatalog.toKonanTargetName(konanTarget)
        val result = mutableListOf<String>()
        for (klib in groupKlibs) {
            result.addAll(klib.linkerOpts)
        }

        val platformRoot = File(konanHomeDir, "klib/platform/$normTarget")
        if (platformRoot.isDirectory) {
            val visitedPlatform = linkedSetOf<String>()
            val queue = ArrayDeque<String>()
            for (klib in groupKlibs) {
                for (dep in klib.depends) {
                    if (KNodeNativeSharedLibraryCatalog.isPlatformKlibUniqueName(dep) && visitedPlatform.add(dep)) {
                        queue.addLast(dep)
                    }
                }
            }
            while (queue.isNotEmpty()) {
                val platName = queue.removeFirst()
                val platDir = File(platformRoot, platName)
                val platManifest = KNodeKlibManifestInfo.readOrNull(platDir, normTarget) ?: continue
                result.addAll(platManifest.linkerOpts)
                for (dep in platManifest.depends) {
                    if (KNodeNativeSharedLibraryCatalog.isPlatformKlibUniqueName(dep) && visitedPlatform.add(dep)) {
                        queue.addLast(dep)
                    }
                }
            }
        }
        return result
    }

    fun linkMacOsSharedLibrary(
        konanProps: Properties,
        konanTarget: String,
        objectFiles: List<File>,
        staticArchives: List<File>,
        upstreamDylibs: List<File>,
        extraLinkerOpts: List<String>,
        forcedExportSymbols: List<String>,
        installName: String,
        outDylib: File,
        strip: Boolean,
        workDir: File
    ) {
        val localizedObjs = localizeDuplicateMacOsObjectSymbols(objectFiles, workDir)
        val arch = if (konanTarget == "macos_arm64") "arm64" else "x86_64"
        val minVersion = resolveKonanProperty(konanProps, "minVersion.macos") ?: "12.0"
        val sdkVersion = runProcessOutput(listOf("xcrun", "--sdk", "macosx", "--show-sdk-version")).trim()
            .ifEmpty { resolveKonanProperty(konanProps, "sdkVersion.macos") ?: "26.4" }
        val sdkPath = runProcessOutput(listOf("xcrun", "--sdk", "macosx", "--show-sdk-path")).trim()
        if (sdkPath.isEmpty() || !File(sdkPath).exists()) {
            throw GradleException("Unable to locate macOS SDK via xcrun --sdk macosx --show-sdk-path")
        }
        val clangRuntimeDir = File(runProcessOutput(listOf("xcrun", "clang", "--print-runtime-dir")).trim())
        val clangRt = File(clangRuntimeDir, "libclang_rt.osx.a")
        if (!clangRt.isFile) {
            throw GradleException("libclang_rt.osx.a not found at ${clangRt.absolutePath}")
        }

        val unwrappedOpts = normalizeDirectLdOptions(extraLinkerOpts, isMac = true)
        val cmd = buildList {
            add("xcrun")
            add("ld")
            add("-demangle")
            add("-dynamic")
            add("-arch")
            add(arch)
            add("-platform_version")
            add("macos")
            add(minVersion)
            add(sdkVersion)
            add("-syslibroot")
            add(sdkPath)
            for (sym in forcedExportSymbols) {
                val machSym = if (sym.startsWith("_")) sym else "_$sym"
                add("-u")
                add(machSym)
            }
            if (strip) {
                add("-dead_strip")
                add("-S")
            }
            add("-dylib")
            add("-install_name")
            add(installName)
            add("-rpath")
            add("@executable_path/../Frameworks")
            add("-rpath")
            add("@loader_path")
            add("-o")
            add(outDylib.absolutePath)

            localizedObjs.forEach { add(it.absolutePath) }
            staticArchives.forEach {
                add("-force_load")
                add(it.absolutePath)
            }
            upstreamDylibs.forEach { add(it.absolutePath) }
            add("-lSystem")
            add("-lc++")
            add("-lobjc")
            add("-framework")
            add("Foundation")
            addAll(unwrappedOpts)
            add(clangRt.absolutePath)
        }
        if (outDylib.exists()) {
            outDylib.delete()
        }
        runProcess(cmd)
        signMacBinary(outDylib)
    }

    private fun localizeDuplicateMacOsObjectSymbols(
        objectFiles: List<File>,
        workDir: File
    ): List<File> {
        if (objectFiles.size <= 1) return objectFiles
        val copiesDir = File(workDir, "localizedMacObjs")
        copiesDir.mkdirs()

        val seenExterns = mutableSetOf<String>()
        val result = mutableListOf<File>()
        for ((idx, srcObj) in objectFiles.withIndex()) {
            val definedExterns = runProcessOutput(listOf("xcrun", "nm", "-gU", srcObj.absolutePath))
                .lines()
                .mapNotNull { line -> line.trim().takeIf { it.isNotEmpty() }?.split(Regex("\\s+"))?.lastOrNull() }
                .distinct()
            if (idx == 0) {
                seenExterns.addAll(definedExterns)
                result.add(srcObj)
                continue
            }
            val duplicates = definedExterns.filter { !seenExterns.add(it) }
            if (duplicates.isEmpty()) {
                result.add(srcObj)
                continue
            }
            val copyObj = File(copiesDir, "${idx}_${srcObj.name}")
            srcObj.copyTo(copyObj, overwrite = true)
            val symListFile = File(copiesDir, "${idx}_localize.txt")
            symListFile.writeText(duplicates.joinToString("\n") + "\n", Charsets.UTF_8)
            runProcess(listOf("xcrun", "nmedit", "-R", symListFile.absolutePath, copyObj.absolutePath))
            result.add(copyObj)
        }
        return result
    }

    fun linkLinuxSharedLibrary(
        llvmHomeDir: File,
        dependenciesDir: File,
        konanProps: Properties,
        konanTarget: String,
        groupId: String,
        soName: String,
        objectFiles: List<File>,
        staticArchives: List<File>,
        platformStaticArchives: List<File>,
        upstreamSos: List<File>,
        extraLinkerOpts: List<String>,
        forcedExportSymbols: List<String>,
        outSo: File,
        strip: Boolean
    ) {
        val ldLld = resolveLlvmTool(llvmHomeDir, "ld.lld")
        val sysRootRel = resolveTargetKonanProperty(konanProps, "targetSysRoot", host = null, target = konanTarget)
            ?: throw GradleException("targetSysRoot.$konanTarget missing in konan.properties")
        val sysRoot = File(dependenciesDir, sysRootRel)
        val libGccRel = resolveKonanProperty(konanProps, "libGcc.$konanTarget")
            ?: throw GradleException("libGcc.$konanTarget missing in konan.properties")
        val libGccDir = File(sysRoot, libGccRel).canonicalFile

        val crti = firstExistingFile(
            File(sysRoot, "usr/lib64/crti.o"),
            File(sysRoot, "usr/lib/crti.o")
        )
        val crtn = firstExistingFile(
            File(sysRoot, "usr/lib64/crtn.o"),
            File(sysRoot, "usr/lib/crtn.o")
        )
        val crtBeginS = File(libGccDir, "crtbeginS.o")
        val crtEndS = File(libGccDir, "crtendS.o")

        val archEmul = when (konanTarget) {
            "linux_arm64" -> "aarch64linux"
            "linux_x64" -> "elf_x86_64"
            else -> throw GradleException("Unsupported Linux target '$konanTarget'")
        }
        val unwrappedOpts = normalizeDirectLdOptions(extraLinkerOpts, isMac = false)

        val cmd = buildList {
            add(ldLld.absolutePath)
            add("--sysroot=${sysRoot.absolutePath}")
            add("--eh-frame-hdr")
            add("-m")
            add(archEmul)
            add("-shared")
            add("-soname")
            add(soName)
            add("-rpath")
            add("\$ORIGIN")
            add("-rpath")
            add("\$ORIGIN/lib")
            add("-z")
            add("muldefs")
            add("-export-dynamic")
            for (sym in forcedExportSymbols) {
                add("--undefined=$sym")
            }
            add("-z")
            add("relro")
            add("--build-id")
            add("--hash-style=gnu")
            add("--gc-sections")
            if (strip) {
                add("-S")
            }
            add("-o")
            add(outSo.absolutePath)
            add(crti.absolutePath)
            add(crtBeginS.absolutePath)
            add("-L${libGccDir.absolutePath}")
            listOf("lib64", "lib", "usr/lib64", "usr/lib").forEach { rel ->
                val d = File(sysRoot, rel)
                if (d.isDirectory) add("-L${d.absolutePath}")
            }
            objectFiles.forEach { add(it.absolutePath) }
            if (staticArchives.isNotEmpty()) {
                add("--whole-archive")
                staticArchives.forEach { add(it.absolutePath) }
                add("--no-whole-archive")
            }
            if (platformStaticArchives.isNotEmpty()) {
                add("--start-group")
                platformStaticArchives.forEach { add(it.absolutePath) }
                add("--end-group")
            }
            upstreamSos.forEach { add(it.absolutePath) }
            addAll(unwrappedOpts)
            add("-Bstatic")
            add("-lstdc++")
            add("-Bdynamic")
            add("-ldl")
            add("-lm")
            add("-lpthread")
            if (groupId == KNodeNativeSharedLibraryCatalog.KLIB_STEM) {
                add("--defsym")
                add("__cxa_demangle=Konan_cxa_demangle")
            }
            add("--as-needed")
            add("-lgcc_s")
            add("--no-as-needed")
            add("-lc")
            add("-lgcc")
            add("--as-needed")
            add("-lgcc_s")
            add("--no-as-needed")
            add(crtEndS.absolutePath)
            add(crtn.absolutePath)
        }
        if (outSo.exists()) {
            outSo.delete()
        }
        runProcess(cmd)
    }

    fun linkWindowsSharedLibraryOrShards(
        llvmHomeDir: File,
        dependenciesDir: File,
        konanProps: Properties,
        konanTarget: String,
        groupId: String,
        objectFiles: List<File>,
        staticArchives: List<File>,
        platformStaticArchives: List<File>,
        upstreamLibraries: List<File>,
        extraLinkerOpts: List<String>,
        forcedExportSymbols: List<String>,
        weakExportsDefFile: File?,
        libDir: File,
        implibDir: File,
        strip: Boolean,
        workDir: File,
        partitioner: KNodeWindowsCoffObjectPartitioner = KNodeWindowsCoffObjectPartitioner(),
        extraWindowsSystemLibs: List<String> = emptyList()
    ) {
        val primaryDll = File(libDir, "$groupId.dll")
        val primaryImplib = File(implibDir, "$groupId.dll.a")
        val winShardsDir = File(workDir, "winShards")
        val shards = partitioner.partitionObjectsIntoExportShards(
            objectFiles = objectFiles,
            outputDir = winShardsDir
        )
        if (shards.size <= 1) {
            val cleanedObjectFiles = partitioner.stripExcludeSymbolsDirectives(
                objectFiles = objectFiles,
                destDir = File(workDir, "winCleanedObjs")
            )
            linkWindowsSharedLibrary(
                llvmHomeDir = llvmHomeDir,
                dependenciesDir = dependenciesDir,
                konanProps = konanProps,
                konanTarget = konanTarget,
                objectFiles = cleanedObjectFiles,
                staticArchives = staticArchives,
                platformStaticArchives = platformStaticArchives,
                upstreamLibraries = upstreamLibraries,
                extraLinkerOpts = extraLinkerOpts,
                forcedExportSymbols = forcedExportSymbols,
                weakExportsDefFile = weakExportsDefFile,
                outDll = primaryDll,
                outImplib = primaryImplib,
                strip = strip,
                extraWindowsSystemLibs = extraWindowsSystemLibs
            )
            return
        }

        val clangPlusPlus = resolveLlvmTool(llvmHomeDir, "clang++")
        val ldLld = resolveLlvmTool(llvmHomeDir, "ld.lld")
        val lldExe = resolveLlvmTool(llvmHomeDir, "lld")
        val sysRootRel = resolveTargetKonanProperty(konanProps, "targetSysRoot", host = null, target = konanTarget)
            ?: throw GradleException("targetSysRoot.$konanTarget missing in konan.properties")
        val sysRoot = File(dependenciesDir, sysRootRel)

        val shard0MergedExports = LinkedHashMap<String, Boolean>()
        for (sym in shards[0].exportedSymbols) {
            shard0MergedExports[sym.name] = sym.isData
        }
        val extraDefExports = KNodeWindowsCoffObjectPartitioner.parseWindowsModuleDefExports(weakExportsDefFile)
        for (sym in extraDefExports) {
            shard0MergedExports.putIfAbsent(sym.name, sym.isData)
        }
        for (archive in staticArchives) {
            for (sym in partitioner.collectDefinedExternalSymbolsFromArchive(archive)) {
                shard0MergedExports.putIfAbsent(sym.name, sym.isData)
            }
        }
        for (forcedSym in forcedExportSymbols) {
            val bare = forcedSym.trim().removePrefix("_")
            if (bare.isNotEmpty()) {
                shard0MergedExports.putIfAbsent(bare, false)
            }
        }

        val stems = shards.map { if (it.shardIndex == 0) groupId else "$groupId-p${it.shardIndex}" }
        val defFiles = shards.mapIndexed { idx, shard ->
            val stem = stems[idx]
            val defFile = File(winShardsDir, "$stem.def")
            val exports = if (idx == 0) {
                shard0MergedExports.entries.map {
                    KNodeWindowsCoffObjectPartitioner.WindowsExportedSymbol(it.key, it.value)
                }
            } else {
                shard.exportedSymbols
            }
            KNodeWindowsCoffObjectPartitioner.writeWindowsModuleDefFile(
                libraryName = "$stem.dll",
                exports = exports,
                defFile = defFile
            )
            defFile
        }

        val winMachineFlag = windowsLldMachineFlag(konanTarget)
        val winTriple = llvmTripleForKonanTarget(konanTarget)
        val winSystemLibs = mergedWindowsSystemLibs(extraWindowsSystemLibs)

        val preImplibs = shards.mapIndexed { idx, _ ->
            val stem = stems[idx]
            val preImplib = File(winShardsDir, "$stem.pre.dll.a")
            if (preImplib.exists()) {
                preImplib.delete()
            }
            runProcess(
                listOf(
                    lldExe.absolutePath,
                    "-flavor",
                    "link",
                    "/lib",
                    winMachineFlag,
                    "/def:${defFiles[idx].absolutePath}",
                    "/out:${preImplib.absolutePath}"
                )
            )
            preImplib
        }

        for (idx in shards.indices) {
            val stem = stems[idx]
            val shard = shards[idx]
            val outDll = File(libDir, "$stem.dll")
            val outImplib = File(implibDir, "$stem.dll.a")
            if (outDll.exists()) outDll.delete()
            if (outImplib.exists()) outImplib.delete()

            val cmd = buildList {
                add(clangPlusPlus.absolutePath)
                add("--sysroot")
                add(sysRoot.absolutePath)
                add("-target")
                add(winTriple)
                add("-shared")
                add("-fuse-ld=${ldLld.absolutePath}")
                add("-Wl,--allow-multiple-definition")
                add("-Wl,--out-implib,${outImplib.absolutePath}")
                if (idx == 0) {
                    for (sym in forcedExportSymbols) {
                        add("-Wl,-u,$sym")
                    }
                }
                if (strip) {
                    add("-Wl,-S")
                }
                add("-o")
                add(outDll.absolutePath)
                shard.objectFiles.forEach { add(it.absolutePath) }
                add(defFiles[idx].absolutePath)
                if (idx == 0 && staticArchives.isNotEmpty()) {
                    add("-Wl,--whole-archive")
                    staticArchives.forEach { add(it.absolutePath) }
                    add("-Wl,--no-whole-archive")
                }
                for (j in preImplibs.indices) {
                    if (j != idx) {
                        add(preImplibs[j].absolutePath)
                    }
                }
                if (platformStaticArchives.isNotEmpty()) {
                    add("-Wl,--start-group")
                    platformStaticArchives.forEach { add(it.absolutePath) }
                    add("-Wl,--end-group")
                }
                upstreamLibraries.forEach { add(it.absolutePath) }
                addAll(extraLinkerOpts)
                add("-static-libgcc")
                add("-static-libstdc++")
                add("-lbcrypt")
                add("-Wl,--dynamicbase")
                add("-Wl,--gc-sections")
                add("-Wl,-Bstatic,--whole-archive")
                add("-lwinpthread")
                add("-Wl,--no-whole-archive,-Bdynamic")
                winSystemLibs.forEach { add("-l$it") }
            }
            runProcess(cmd)
        }
    }

    fun linkWindowsSharedLibrary(
        llvmHomeDir: File,
        dependenciesDir: File,
        konanProps: Properties,
        konanTarget: String,
        objectFiles: List<File>,
        staticArchives: List<File>,
        platformStaticArchives: List<File>,
        upstreamLibraries: List<File>,
        extraLinkerOpts: List<String>,
        forcedExportSymbols: List<String>,
        weakExportsDefFile: File?,
        outDll: File,
        outImplib: File,
        strip: Boolean,
        extraWindowsSystemLibs: List<String> = emptyList()
    ) {
        val clangPlusPlus = resolveLlvmTool(llvmHomeDir, "clang++")
        val ldLld = resolveLlvmTool(llvmHomeDir, "ld.lld")
        val sysRootRel = resolveTargetKonanProperty(konanProps, "targetSysRoot", host = null, target = konanTarget)
            ?: throw GradleException("targetSysRoot.$konanTarget missing in konan.properties")
        val sysRoot = File(dependenciesDir, sysRootRel)
        val winTriple = llvmTripleForKonanTarget(konanTarget)
        val winSystemLibs = mergedWindowsSystemLibs(extraWindowsSystemLibs)

        val cmd = buildList {
            add(clangPlusPlus.absolutePath)
            add("--sysroot")
            add(sysRoot.absolutePath)
            add("-target")
            add(winTriple)
            add("-shared")
            add("-fuse-ld=${ldLld.absolutePath}")
            add("-Wl,--export-all-symbols")
            add("-Wl,--allow-multiple-definition")
            add("-Wl,--out-implib,${outImplib.absolutePath}")
            for (sym in forcedExportSymbols) {
                add("-Wl,-u,$sym")
            }
            if (strip) {
                add("-Wl,-S")
            }
            add("-o")
            add(outDll.absolutePath)
            objectFiles.forEach { add(it.absolutePath) }
            if (weakExportsDefFile != null && weakExportsDefFile.isFile) {
                add(weakExportsDefFile.absolutePath)
            }
            if (staticArchives.isNotEmpty()) {
                add("-Wl,--whole-archive")
                staticArchives.forEach { add(it.absolutePath) }
                add("-Wl,--no-whole-archive")
            }
            if (platformStaticArchives.isNotEmpty()) {
                add("-Wl,--start-group")
                platformStaticArchives.forEach { add(it.absolutePath) }
                add("-Wl,--end-group")
            }
            upstreamLibraries.forEach { add(it.absolutePath) }
            addAll(extraLinkerOpts)
            add("-static-libgcc")
            add("-static-libstdc++")
            add("-lbcrypt")
            add("-Wl,--dynamicbase")
            add("-Wl,--gc-sections")
            add("-Wl,-Bstatic,--whole-archive")
            add("-lwinpthread")
            add("-Wl,--no-whole-archive,-Bdynamic")
            winSystemLibs.forEach { add("-l$it") }
        }
        if (outDll.exists()) {
            outDll.delete()
        }
        if (outImplib.exists()) {
            outImplib.delete()
        }
        runProcess(cmd)
    }

    fun buildWindowsPlatformDeadIntrinsicStubObject(
        llvmHomeDir: File,
        dependenciesDir: File,
        konanProps: Properties,
        konanTarget: String,
        objectFiles: List<File>,
        alreadyBuiltPlatformArchives: List<File>,
        upstreamLibs: List<File>,
        klibOpts: List<String>,
        workDir: File,
        extraWindowsSystemLibs: List<String> = emptyList(),
        partitioner: KNodeWindowsCoffObjectPartitioner = KNodeWindowsCoffObjectPartitioner()
    ): File? {
        if (objectFiles.isEmpty()) return null
        val normTarget = KNodeNativeSharedLibraryCatalog.toKonanTargetName(konanTarget)
        val winTriple = llvmTripleForKonanTarget(normTarget)
        val sysRootRel = resolveTargetKonanProperty(konanProps, "targetSysRoot", host = null, target = normTarget)
            ?: throw GradleException("targetSysRoot.$konanTarget missing in konan.properties")
        val sysRoot = File(dependenciesDir, sysRootRel)

        val undefinedSymbols = linkedSetOf<String>()
        val definedSymbols = hashSetOf<String>()
        for (obj in objectFiles) {
            val (undefs, defs) = partitioner.collectUndefinedAndDefinedSymbolsFromObject(obj)
            undefinedSymbols.addAll(undefs)
            definedSymbols.addAll(defs)
        }
        if (undefinedSymbols.isEmpty()) {
            return null
        }

        for (archive in alreadyBuiltPlatformArchives) {
            definedSymbols.addAll(partitioner.collectAllDefinedSymbolsFromArchive(archive))
        }
        for (upLib in upstreamLibs) {
            definedSymbols.addAll(partitioner.collectAllDefinedSymbolsFromArchive(upLib))
        }
        for (sysArchive in collectWindowsSysrootArchives(llvmHomeDir, sysRoot, normTarget, klibOpts, extraWindowsSystemLibs)) {
            definedSymbols.addAll(partitioner.collectAllDefinedSymbolsFromArchive(sysArchive))
        }

        val rawSyms = linkedSetOf<String>()
        val impSyms = linkedSetOf<String>()
        for (sym in undefinedSymbols) {
            if (sym in definedSymbols ||
                sym in WINDOWS_LINKER_BUILTIN_SYMBOLS ||
                sym == STUB_SYMBOL ||
                sym.startsWith("kfun:") ||
                sym.startsWith("kclass:") ||
                sym.startsWith("ktype:") ||
                sym.startsWith("kintf:") ||
                sym.startsWith("_Konan") ||
                sym.startsWith(".refptr.") ||
                sym.startsWith("__real@") ||
                sym.startsWith("__xmm@") ||
                sym.startsWith("llvm.")
            ) {
                continue
            }
            if (sym.startsWith("__imp_")) {
                val baseName = sym.removePrefix("__imp_")
                if (baseName.isNotEmpty()) {
                    impSyms.add(baseName)
                }
            } else {
                rawSyms.add(sym)
            }
        }

        if (rawSyms.isEmpty() && impSyms.isEmpty()) {
            return null
        }

        val isWinX86 = normTarget == "mingw_x86"
        val stubIrSym = if (isWinX86) "\\01$STUB_SYMBOL" else STUB_SYMBOL
        val llFile = File(workDir, "dead_platform_stubs.ll")
        llFile.parentFile?.mkdirs()
        llFile.writeText(
            buildString {
                appendLine("target triple = \"$winTriple\"")
                appendLine("declare void @abort()")
                appendLine("define hidden void @\"$stubIrSym\"() {")
                appendLine("  call void @abort()")
                appendLine("  unreachable")
                appendLine("}")
                for (sym in rawSyms.sorted()) {
                    val escaped = escapeLlvmIrSymbol(sym)
                    val irSym = if (isWinX86) "\\01$escaped" else escaped
                    appendLine("define hidden void @\"$irSym\"() {")
                    appendLine("  call void @abort()")
                    appendLine("  unreachable")
                    appendLine("}")
                }
                for (sym in impSyms.sorted()) {
                    val escaped = escapeLlvmIrSymbol(sym)
                    val irSym = if (isWinX86) "\\01__imp_$escaped" else "__imp_$escaped"
                    appendLine("@\"$irSym\" = hidden global ptr @\"$stubIrSym\"")
                }
            },
            Charsets.UTF_8
        )

        val stubObj = File(workDir, "dead_platform_stubs.o")
        runProcess(
            resolveClangCc1Command(llvmHomeDir, isMacOs = false) + listOf(
                "-triple",
                winTriple,
                "-emit-obj",
                "-ffunction-sections",
                "-fdata-sections",
                "-x",
                "ir",
                llFile.absolutePath,
                "-o",
                stubObj.absolutePath
            )
        )
        return stubObj
    }

    private fun collectWindowsSysrootArchives(
        llvmHomeDir: File,
        sysRoot: File,
        normTarget: String,
        klibOpts: List<String>,
        extraWindowsSystemLibs: List<String>
    ): List<File> {
        val searchDirs = linkedSetOf<File>()
        if (sysRoot.isDirectory) {
            val archSubdir = when (normTarget) {
                "mingw_x64" -> "x86_64-w64-mingw32/lib"
                "mingw_arm64" -> "aarch64-w64-mingw32/lib"
                "mingw_x86" -> "i686-w64-mingw32/lib"
                else -> null
            }
            archSubdir?.let { File(sysRoot, it).takeIf { d -> d.isDirectory }?.let(searchDirs::add) }
            File(sysRoot, "lib").takeIf { it.isDirectory }?.let(searchDirs::add)
        }
        File(llvmHomeDir, "lib/clang").takeIf { it.isDirectory }?.listFiles()?.forEach { verDir ->
            File(verDir, "lib/windows").takeIf { it.isDirectory }?.let(searchDirs::add)
            File(verDir, "lib/mingw").takeIf { it.isDirectory }?.let(searchDirs::add)
        }
        val explicitFiles = linkedSetOf<File>()
        val requestedLibs = linkedSetOf<String>()
        requestedLibs.addAll(mergedWindowsSystemLibs(extraWindowsSystemLibs))
        requestedLibs.addAll(STANDARD_MINGW_RUNTIME_LIBS)
        for (opt in normalizeDirectLdOptions(klibOpts, isMac = false)) {
            when {
                opt.startsWith("-L") && opt.length > 2 -> {
                    File(opt.substring(2)).takeIf { it.isDirectory }?.let(searchDirs::add)
                }
                opt.startsWith("-l") && opt.length > 2 -> {
                    requestedLibs.add(opt.substring(2))
                }
                opt.endsWith(".a", ignoreCase = true) || opt.endsWith(".lib", ignoreCase = true) -> {
                    File(opt).takeIf { it.isFile }?.let(explicitFiles::add)
                }
            }
        }
        val result = linkedSetOf<File>()
        result.addAll(explicitFiles)
        for (dir in searchDirs) {
            for (libName in requestedLibs) {
                listOf("lib$libName.a", "lib$libName.dll.a", "$libName.lib", "$libName.a").forEach { fileName ->
                    val candidate = File(dir, fileName)
                    if (candidate.isFile) {
                        result.add(candidate)
                    }
                }
            }
            dir.listFiles()?.forEach { file ->
                if (file.isFile &&
                    file.name.startsWith("libclang_rt.builtins", ignoreCase = true) &&
                    file.extension.equals("a", ignoreCase = true)
                ) {
                    result.add(file)
                }
            }
        }
        return result.toList()
    }

    fun extractBundledKlibNativeBinaries(
        klibFile: File,
        konanTarget: String,
        destDir: File
    ): List<File> {
        val normTarget = KNodeNativeSharedLibraryCatalog.toKonanTargetName(konanTarget)
        val allowedIncludedExts = setOf("a", "o", "lib")
        val allowedNativeExts = setOf("a", "lib")
        val includedPrefix = "default/targets/$normTarget/included/"
        val nativePrefix = "default/targets/$normTarget/native/"
        val extracted = mutableListOf<File>()

        if (klibFile.isDirectory) {
            listOf(
                File(klibFile, includedPrefix) to allowedIncludedExts,
                File(klibFile, nativePrefix) to allowedNativeExts
            ).forEach { (dir, exts) ->
                if (!dir.isDirectory) return@forEach
                dir.walkTopDown()
                    .filter { it.isFile && it.extension.lowercase(Locale.ROOT) in exts && it.length() > 8 }
                    .sortedBy { it.absolutePath }
                    .forEach { src ->
                        destDir.mkdirs()
                        val dst = File(destDir, src.relativeTo(klibFile).path.replace('\\', '_').replace('/', '_'))
                        src.copyTo(dst, overwrite = true)
                        extracted.add(dst)
                    }
            }
        } else if (klibFile.isFile && klibFile.extension.equals("klib", ignoreCase = true)) {
            java.util.zip.ZipFile(klibFile).use { zip ->
                val entries = zip.entries().asSequence()
                    .filter { !it.isDirectory && it.size > 8 }
                    .filter { entry ->
                        val ext = entry.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                        (entry.name.startsWith(includedPrefix) && ext in allowedIncludedExts) ||
                            (entry.name.startsWith(nativePrefix) && ext in allowedNativeExts)
                    }
                    .sortedBy { it.name }
                    .toList()
                for (entry in entries) {
                    destDir.mkdirs()
                    val dst = File(destDir, entry.name.replace('/', '_'))
                    zip.getInputStream(entry).use { input ->
                        dst.outputStream().use { output -> input.copyTo(output) }
                    }
                    extracted.add(dst)
                }
            }
        }
        return extracted
    }

    fun writeWindowsWeakExportsDef(objectFiles: List<File>, defFile: File): Int {
        val weakExports = linkedMapOf<String, Boolean>()
        for (obj in objectFiles) {
            for (sym in readCoffWeakKotlinSymbols(obj)) {
                val prev = weakExports[sym.name]
                weakExports[sym.name] = if (prev == null) sym.isData else (prev && sym.isData)
            }
        }
        if (weakExports.isEmpty()) {
            return 0
        }
        defFile.parentFile?.mkdirs()
        defFile.writeText(
            buildString {
                appendLine("EXPORTS")
                for ((name, isData) in weakExports.entries.sortedBy { it.key }) {
                    if (isData) {
                        appendLine("  $name DATA")
                    } else {
                        appendLine("  $name")
                    }
                }
            },
            Charsets.UTF_8
        )
        return weakExports.size
    }

    private fun parseCoffObject(bytes: ByteArray): CoffObjectInfo? {
        if (bytes.size < 20) return null
        val machine = readU16LE(bytes, 0)
        val sig2 = readU16LE(bytes, 2)
        val isBigObj = machine == 0 && sig2 == 0xFFFF
        val numSections: Int
        val ptrSymTable: Long
        val numSymbols: Int
        val sectionTableOffset: Int
        val symEntrySize: Int

        if (isBigObj) {
            if (bytes.size < 56) return null
            numSections = readU32LE(bytes, 44)
            ptrSymTable = readU32LE(bytes, 48).toLong() and 0xFFFFFFFFL
            numSymbols = readU32LE(bytes, 52)
            sectionTableOffset = 56
            symEntrySize = 20
        } else {
            numSections = sig2
            ptrSymTable = readU32LE(bytes, 8).toLong() and 0xFFFFFFFFL
            numSymbols = readU32LE(bytes, 12)
            val optHdrSize = readU16LE(bytes, 16)
            sectionTableOffset = 20 + optHdrSize
            symEntrySize = 18
        }
        if (ptrSymTable <= 0L || numSymbols <= 0) return null

        val sectionCharacteristics = IntArray(numSections) { idx ->
            val off = sectionTableOffset + idx * 40
            if (off + 40 <= bytes.size) readU32LE(bytes, off + 36) else 0
        }
        val stringTableOffset = ptrSymTable.toInt() + numSymbols * symEntrySize

        val symByIndex = arrayOfNulls<RawCoffSym>(numSymbols)
        var idx = 0
        while (idx < numSymbols) {
            val off = ptrSymTable.toInt() + idx * symEntrySize
            if (off + symEntrySize > bytes.size) break
            val nameZero = readU32LE(bytes, off)
            val symName = if (nameZero != 0) {
                readFixedCString(bytes, off, 8)
            } else {
                val strOff = stringTableOffset + readU32LE(bytes, off + 4)
                readNullTerminatedString(bytes, strOff)
            }
            val secNum: Int
            val type: Int
            val storageClass: Int
            val auxCount: Int
            if (isBigObj) {
                secNum = readU32LE(bytes, off + 12)
                type = readU16LE(bytes, off + 16)
                storageClass = bytes[off + 18].toInt() and 0xFF
                auxCount = bytes[off + 19].toInt() and 0xFF
            } else {
                secNum = readI16LE(bytes, off + 12)
                type = readU16LE(bytes, off + 14)
                storageClass = bytes[off + 16].toInt() and 0xFF
                auxCount = bytes[off + 17].toInt() and 0xFF
            }
            symByIndex[idx] = RawCoffSym(symName, secNum, type, storageClass, auxCount, off)
            idx += 1 + auxCount
        }
        return CoffObjectInfo(sectionCharacteristics, symByIndex, symEntrySize)
    }

    private fun readCoffWeakKotlinSymbols(objFile: File): List<CoffWeakSymbol> {
        val bytes = objFile.readBytes()
        val parsed = parseCoffObject(bytes) ?: return emptyList()
        val numSections = parsed.sectionCharacteristics.size
        val result = mutableListOf<CoffWeakSymbol>()
        for (sym in parsed.symByIndex) {
            if (sym == null) continue
            if (!sym.name.startsWith("Kotlin_")) continue

            val isWeakExternal = sym.storageClass == 105
            val isComdatExternal = sym.storageClass == 2 && sym.secNum in 1..numSections &&
                (parsed.sectionCharacteristics[sym.secNum - 1] and 0x00001000) != 0
            if (!isWeakExternal && !isComdatExternal) continue

            val isData = if (isWeakExternal && sym.auxCount > 0 && sym.symOffset + parsed.symEntrySize + 4 <= bytes.size) {
                val targetIdx = readU32LE(bytes, sym.symOffset + parsed.symEntrySize)
                val targetSym = if (targetIdx in parsed.symByIndex.indices) parsed.symByIndex[targetIdx] else null
                isCoffSymbolData(targetSym?.type ?: sym.type, targetSym?.secNum ?: 0, parsed.sectionCharacteristics)
            } else {
                isCoffSymbolData(sym.type, sym.secNum, parsed.sectionCharacteristics)
            }
            result.add(CoffWeakSymbol(sym.name, isData))
        }
        return result
    }

    private fun readCoffDefinedExternalSymbols(objFile: File): Set<String> {
        val parsed = parseCoffObject(objFile.readBytes()) ?: return emptySet()
        val numSections = parsed.sectionCharacteristics.size
        val result = linkedSetOf<String>()
        for (sym in parsed.symByIndex) {
            if (sym == null) continue
            if (sym.storageClass == 2 && sym.secNum in 1..numSections && sym.name.isNotEmpty()) {
                result.add(sym.name)
            }
        }
        return result
    }

    private fun readElf64DefinedExternalSymbols(objFile: File): Set<String> {
        val bytes = objFile.readBytes()
        if (bytes.size < 64) return emptySet()
        if (bytes[0] != 0x7F.toByte() || bytes[1] != 'E'.code.toByte() ||
            bytes[2] != 'L'.code.toByte() || bytes[3] != 'F'.code.toByte()
        ) {
            return emptySet()
        }
        if ((bytes[4].toInt() and 0xFF) != 2 || (bytes[5].toInt() and 0xFF) != 1) {
            return emptySet()
        }
        val eShOffLong = readU64LE(bytes, 40)
        val eShentsize = readU16LE(bytes, 58)
        val eShnum = readU16LE(bytes, 60)
        if (eShOffLong < 64L || eShOffLong >= bytes.size.toLong() || eShentsize < 64 || eShnum <= 0) {
            return emptySet()
        }
        val eShOff = eShOffLong.toInt()
        val result = linkedSetOf<String>()

        for (sIdx in 0 until eShnum) {
            val shOff = eShOff + sIdx * eShentsize
            if (shOff < 0 || shOff + 64 > bytes.size) break
            val shType = readU32LE(bytes, shOff + 4)
            if (shType != 2) continue

            val symOffLong = readU64LE(bytes, shOff + 24)
            val symSizeLong = readU64LE(bytes, shOff + 32)
            val strIdx = readU32LE(bytes, shOff + 40)
            val symEntSize = readU64LE(bytes, shOff + 56).toInt().coerceAtLeast(24)
            if (strIdx !in 0 until eShnum) continue
            val strShOff = eShOff + strIdx * eShentsize
            if (strShOff < 0 || strShOff + 64 > bytes.size) continue

            val strTabOffLong = readU64LE(bytes, strShOff + 24)
            val strTabSizeLong = readU64LE(bytes, strShOff + 32)
            if (symOffLong < 0L || symSizeLong <= 0L || symOffLong + symSizeLong > bytes.size.toLong()) continue
            if (strTabOffLong < 0L || strTabSizeLong <= 0L || strTabOffLong + strTabSizeLong > bytes.size.toLong()) continue

            val symOff = symOffLong.toInt()
            val symEnd = (symOffLong + symSizeLong).toInt()
            val strTabOff = strTabOffLong.toInt()
            val strTabSize = strTabSizeLong.toInt()

            var cur = symOff
            while (cur + symEntSize <= symEnd && cur + 24 <= bytes.size) {
                val stName = readU32LE(bytes, cur)
                val stInfo = bytes[cur + 4].toInt() and 0xFF
                val stBind = (stInfo ushr 4) and 0xF
                val stShndx = readU16LE(bytes, cur + 6)
                if ((stBind == 1 || stBind == 2) && stShndx != 0 && stName in 1 until strTabSize) {
                    val symName = readNullTerminatedString(bytes, strTabOff + stName)
                    if (symName.isNotEmpty()) {
                        result.add(symName)
                    }
                }
                cur += symEntSize
            }
        }
        return result
    }

    internal fun resolveForcedExportBridges(
        definedSymbols: Set<String>,
        forcedExportSymbols: List<String>,
        isMacOs: Boolean
    ): List<Pair<String, String>> {
        if (forcedExportSymbols.isEmpty() || definedSymbols.isEmpty()) return emptyList()
        val sortedDefined = definedSymbols.sorted()
        val bridges = mutableListOf<Pair<String, String>>()
        for (rawForce in forcedExportSymbols.distinct()) {
            val cSym = rawForce.trim()
            if (cSym.isEmpty()) continue
            val bareCSym = cSym.removePrefix("_")
            if (bareCSym in definedSymbols || cSym in definedSymbols || (isMacOs && "_$bareCSym" in definedSymbols)) {
                continue
            }
            val wantNorm = bareCSym.replace("_", "").lowercase(Locale.ROOT)
            var matchedRaw: String? = null
            for (raw in sortedDefined) {
                val unprefixed = if (isMacOs && raw.startsWith("_")) raw.substring(1) else raw
                if (!unprefixed.startsWith("kfun:") || !unprefixed.endsWith("(){}")) continue
                val fnName = unprefixed.substringAfter('#', "").substringBefore("(){}", "")
                if (fnName.isNotEmpty() && fnName.replace("_", "").lowercase(Locale.ROOT) == wantNorm) {
                    matchedRaw = raw
                    break
                }
            }
            if (matchedRaw != null) {
                bridges.add(bareCSym to matchedRaw)
            }
        }
        return bridges
    }

    internal fun windowsLldMachineFlag(konanTarget: String): String =
        when (KNodeNativeSharedLibraryCatalog.toKonanTargetName(konanTarget)) {
            "mingw_x64" -> "/machine:x64"
            "mingw_arm64" -> "/machine:arm64"
            "mingw_x86" -> "/machine:x86"
            else -> throw GradleException("Unsupported Windows Konan target '$konanTarget'")
        }

    internal fun llvmTripleForKonanTarget(konanTarget: String): String =
        when (KNodeNativeSharedLibraryCatalog.toKonanTargetName(konanTarget)) {
            "mingw_x64" -> "x86_64-pc-windows-gnu"
            "mingw_arm64" -> "aarch64-pc-windows-gnu"
            "mingw_x86" -> "i686-pc-windows-gnu"
            "linux_x64" -> "x86_64-unknown-linux-gnu"
            "linux_arm64" -> "aarch64-unknown-linux-gnu"
            "macos_arm64" -> "arm64-apple-macos11.0"
            "macos_x64" -> "x86_64-apple-macos11.0"
            else -> throw GradleException("Unsupported Konan target '$konanTarget'")
        }

    internal fun renderForcedExportBridgeIr(
        konanTarget: String,
        bridges: List<Pair<String, String>>
    ): String {
        val normTarget = KNodeNativeSharedLibraryCatalog.toKonanTargetName(konanTarget)
        val triple = llvmTripleForKonanTarget(normTarget)
        val isMac = KNodeNativeSharedLibraryCatalog.isMacOsKonanTarget(normTarget)
        val isWin = KNodeNativeSharedLibraryCatalog.isWindowsKonanTarget(normTarget)

        return buildString {
            appendLine("target triple = \"$triple\"")
            val declaredTargets = linkedSetOf<String>()
            val resolvedEntries = bridges.map { (cSym, rawTargetSym) ->
                val irTargetSym = if (isMac) {
                    if (rawTargetSym.startsWith("_")) {
                        escapeLlvmIrSymbol(rawTargetSym.substring(1))
                    } else {
                        "\\01${escapeLlvmIrSymbol(rawTargetSym)}"
                    }
                } else {
                    escapeLlvmIrSymbol(rawTargetSym)
                }
                Triple(escapeLlvmIrSymbol(cSym), irTargetSym, cSym)
            }
            for ((_, irTargetSym, _) in resolvedEntries) {
                if (declaredTargets.add(irTargetSym)) {
                    appendLine("declare void @\"$irTargetSym\"()")
                }
            }
            for ((escapedCSym, irTargetSym, _) in resolvedEntries) {
                val linkage = when {
                    isWin -> "define dllexport void"
                    isMac -> "define void"
                    else -> "define dso_local void"
                }
                appendLine("$linkage @\"$escapedCSym\"() {")
                appendLine("  tail call void @\"$irTargetSym\"()")
                appendLine("  ret void")
                appendLine("}")
            }
        }
    }

    fun buildForcedExportBridgeObject(
        llvmHomeDir: File,
        konanTarget: String,
        objectFiles: List<File>,
        forcedExportSymbols: List<String>,
        workDir: File
    ): File? {
        if (forcedExportSymbols.isEmpty() || objectFiles.isEmpty()) return null
        val normTarget = KNodeNativeSharedLibraryCatalog.toKonanTargetName(konanTarget)
        val isMac = KNodeNativeSharedLibraryCatalog.isMacOsKonanTarget(normTarget)
        val isWin = KNodeNativeSharedLibraryCatalog.isWindowsKonanTarget(normTarget)

        val definedSymbols = linkedSetOf<String>()
        for (obj in objectFiles) {
            when {
                isWin -> definedSymbols.addAll(readCoffDefinedExternalSymbols(obj))
                isMac -> {
                    runProcessOutput(listOf("xcrun", "nm", "-gU", obj.absolutePath))
                        .lines()
                        .mapNotNull { line -> line.trim().takeIf { it.isNotEmpty() }?.split(Regex("\\s+"))?.lastOrNull() }
                        .forEach { definedSymbols.add(it) }
                }
                else -> definedSymbols.addAll(readElf64DefinedExternalSymbols(obj))
            }
        }

        val bridges = resolveForcedExportBridges(definedSymbols, forcedExportSymbols, isMacOs = isMac)
        if (bridges.isEmpty()) return null

        val llFile = File(workDir, "forced_export_bridges.ll")
        llFile.parentFile?.mkdirs()
        llFile.writeText(renderForcedExportBridgeIr(normTarget, bridges), Charsets.UTF_8)

        val triple = llvmTripleForKonanTarget(normTarget)
        val bridgeObj = File(workDir, "forced_export_bridges.o")
        val cc1Cmd = buildList {
            addAll(resolveClangCc1Command(llvmHomeDir, isMac))
            add("-triple")
            add(triple)
            add("-emit-obj")
            add("-ffunction-sections")
            add("-fdata-sections")
            add("-x")
            add("ir")
            add(llFile.absolutePath)
            add("-o")
            add(bridgeObj.absolutePath)
        }
        runProcess(cc1Cmd)
        return bridgeObj
    }

    private fun resolveClangCc1Command(llvmHomeDir: File, isMacOs: Boolean): List<String> {
        val isHostWindows = KNodeKonanCompilerShim.isWindowsHost()
        val clangCandidate = File(llvmHomeDir, if (isHostWindows) "bin/clang.exe" else "bin/clang")
        if (clangCandidate.isFile) {
            return listOf(clangCandidate.absolutePath, "-cc1")
        }
        if (isMacOs) {
            return listOf("xcrun", "clang", "-cc1")
        }
        return listOf(resolveLlvmTool(llvmHomeDir, "clang").absolutePath, "-cc1")
    }

    private fun escapeLlvmIrSymbol(sym: String): String =
        sym.replace("\\", "\\5C").replace("\"", "\\22")

    private fun isCoffSymbolData(type: Int, secNum: Int, sectionCharacteristics: IntArray): Boolean {
        if ((type and 0xF0) == 0x20) return false
        if (secNum in 1..sectionCharacteristics.size) {
            val ch = sectionCharacteristics[secNum - 1]
            if ((ch and 0x00000020) != 0) return false
        }
        return true
    }

    fun normalizeDirectLdOptions(opts: List<String>, isMac: Boolean): List<String> {
        val out = mutableListOf<String>()
        for (opt in opts) {
            if (opt.startsWith("-Wl,")) {
                val parts = opt.removePrefix("-Wl,").split(',').filter { it.isNotEmpty() }
                out.addAll(parts)
            } else if (!isMac && (opt == "-static-libgcc" || opt == "-static-libstdc++")) {
                continue
            } else if (!isMac && opt == "-pthread") {
                out.add("-lpthread")
            } else {
                out.add(opt)
            }
        }
        val filtered = mutableListOf<String>()
        var skipNext = false
        for (i in out.indices) {
            if (skipNext) {
                skipNext = false
                continue
            }
            val token = out[i]
            if (!isMac && token == "--defsym" && i + 1 < out.size && out[i + 1].contains("__cxa_demangle")) {
                skipNext = true
                continue
            }
            if (!isMac && token.startsWith("--defsym=") && token.contains("__cxa_demangle")) {
                continue
            }
            filtered.add(token)
        }
        return filtered
    }

    fun resolveLlvmHomeDir(konanProps: Properties, dependenciesDir: File, hostKonan: String): File {
        val rel = resolveKonanProperty(konanProps, "llvmHome.$hostKonan")
            ?: throw GradleException("llvmHome.$hostKonan missing in konan.properties")
        val dir = File(dependenciesDir, rel)
        if (!dir.isDirectory) {
            throw GradleException("Konan LLVM directory not found at ${dir.absolutePath}")
        }
        return dir
    }

    fun resolveLlvmTool(llvmHomeDir: File, baseName: String): File {
        val isHostWindows = KNodeKonanCompilerShim.isWindowsHost()
        val candidate = File(llvmHomeDir, if (isHostWindows) "bin/$baseName.exe" else "bin/$baseName")
        if (!candidate.isFile) {
            throw GradleException("Required LLVM tool $baseName not found at ${candidate.absolutePath}")
        }
        return candidate
    }

    fun loadKonanProperties(konanHomeDir: File): Properties {
        val propsFile = File(konanHomeDir, "konan/konan.properties")
        if (!propsFile.isFile) {
            throw GradleException("konan.properties not found at ${propsFile.absolutePath}")
        }
        return Properties().apply {
            propsFile.bufferedReader(Charsets.UTF_8).use { load(it) }
        }
    }

    fun resolveTargetKonanProperty(props: Properties, prefix: String, host: String?, target: String): String? {
        if (host != null) {
            resolveKonanProperty(props, "$prefix.$host-$target")?.let { return it }
        }
        return resolveKonanProperty(props, "$prefix.$target")
    }

    fun resolveKonanProperty(props: Properties, key: String, depth: Int = 0): String? {
        if (depth > 16) return null
        val raw = props.getProperty(key)?.trim() ?: return null
        val regex = Regex("\\$([A-Za-z0-9_.-]+)")
        return regex.replace(raw) { match ->
            val refKey = match.groupValues[1]
            resolveKonanProperty(props, refKey, depth + 1) ?: match.value
        }
    }

    fun computeKlibFingerprint(klibFile: File, konanTarget: String): String {
        val normTarget = KNodeNativeSharedLibraryCatalog.toKonanTargetName(konanTarget)
        val md = MessageDigest.getInstance("SHA-256")
        md.update(normTarget.toByteArray(Charsets.UTF_8))
        if (klibFile.isDirectory) {
            klibFile.walkTopDown()
                .filter { it.isFile }
                .sortedBy { it.relativeTo(klibFile).path }
                .forEach { f ->
                    val rel = f.relativeTo(klibFile).path.replace('\\', '/')
                    if (!rel.startsWith("default/targets/") || rel.startsWith("default/targets/$normTarget/")) {
                        md.update(rel.toByteArray(Charsets.UTF_8))
                        md.update(0)
                        md.update(f.readBytes())
                    }
                }
        } else if (klibFile.isFile) {
            md.update(klibFile.name.toByteArray(Charsets.UTF_8))
            md.update(klibFile.readBytes())
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    fun sanitizeFacadeDirName(uniqueName: String): String =
        uniqueName.replace(Regex("[^A-Za-z0-9._-]"), "_")

    fun linkOrCopyArtifact(targetFile: File, linkFile: File) {
        linkFile.parentFile?.mkdirs()
        if (linkFile.exists() || Files.isSymbolicLink(linkFile.toPath())) {
            linkFile.delete()
        }
        val linked = try {
            if (KNodeKonanCompilerShim.isWindowsHost()) {
                // Use NTFS hard links on Windows so MinGW clang++ never traverses relative symlinks
                // toward deep Gradle cache paths approaching MAX_PATH. Cross-drive falls back to copy.
                Files.createLink(linkFile.toPath(), targetFile.toPath())
            } else {
                val relTarget = linkFile.parentFile.toPath().relativize(targetFile.toPath())
                Files.createSymbolicLink(linkFile.toPath(), relTarget)
            }
            true
        } catch (_: IOException) {
            false
        } catch (_: UnsupportedOperationException) {
            false
        } catch (_: SecurityException) {
            false
        }
        if (!linked) {
            targetFile.copyTo(linkFile, overwrite = true)
            linkFile.setExecutable(targetFile.canExecute(), false)
        }
    }

    fun cleanDirectory(dir: File) {
        KNodeSymlinkPreservingCopy.deletePathNoFollow(dir.toPath())
        dir.mkdirs()
    }

    fun firstExistingFile(vararg candidates: File): File =
        candidates.firstOrNull { it.isFile }
            ?: throw GradleException(
                "None of expected files exist: ${candidates.joinToString { it.absolutePath }}"
            )

    fun signMacBinary(file: File, identifier: String? = null) {
        if (Files.isSymbolicLink(file.toPath())) return
        val cmd = buildList {
            add("codesign")
            add("--force")
            add("--sign")
            add("-")
            if (!identifier.isNullOrBlank()) {
                add("--identifier")
                add(identifier)
            }
            add(file.absolutePath)
        }
        runProcess(cmd)
    }

    fun runProcess(command: List<String>) {
        runProcessOutput(command)
    }

    fun runProcessOutput(command: List<String>): String {
        val pb = ProcessBuilder(command)
        pb.redirectErrorStream(true)
        val proc = pb.start()
        val out = proc.inputStream.bufferedReader(Charsets.UTF_8).readText()
        val exit = proc.waitFor()
        if (exit != 0) {
            throw GradleException(
                buildString {
                    appendLine("Command failed with exit code $exit:")
                    appendLine("  ${command.joinToString(" ")}")
                    if (out.isNotBlank()) {
                        appendLine("Output:")
                        appendLine(out.trimEnd())
                    }
                }
            )
        }
        return out
    }

    private fun readU16LE(bytes: ByteArray, off: Int): Int =
        (bytes[off].toInt() and 0xFF) or ((bytes[off + 1].toInt() and 0xFF) shl 8)

    private fun readI16LE(bytes: ByteArray, off: Int): Int {
        val v = readU16LE(bytes, off)
        return if ((v and 0x8000) != 0) v or -0x10000 else v
    }

    private fun readU32LE(bytes: ByteArray, off: Int): Int =
        (bytes[off].toInt() and 0xFF) or
            ((bytes[off + 1].toInt() and 0xFF) shl 8) or
            ((bytes[off + 2].toInt() and 0xFF) shl 16) or
            ((bytes[off + 3].toInt() and 0xFF) shl 24)

    private fun readU64LE(bytes: ByteArray, off: Int): Long {
        var v = 0L
        for (i in 0 until 8) {
            v = v or ((bytes[off + i].toLong() and 0xFFL) shl (i * 8))
        }
        return v
    }

    private fun readFixedCString(bytes: ByteArray, off: Int, maxLen: Int): String {
        var len = 0
        while (len < maxLen && off + len < bytes.size && bytes[off + len] != 0.toByte()) {
            len++
        }
        return String(bytes, off, len, Charsets.UTF_8)
    }

    private fun readNullTerminatedString(bytes: ByteArray, off: Int): String {
        if (off < 0 || off >= bytes.size) return ""
        var end = off
        while (end < bytes.size && bytes[end] != 0.toByte()) {
            end++
        }
        return String(bytes, off, end - off, Charsets.UTF_8)
    }
}
