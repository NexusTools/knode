package com.nexustools.knode.gradle

import org.gradle.api.GradleException
import org.gradle.api.provider.Provider
import org.jetbrains.kotlin.gradle.tasks.KotlinNativeLink
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.Locale

/**
 * Reusable dynamic shared-library linker driving patched `konanc` against a
 * [KNodeBuildNativeSharedLibsTask] output directory and `cached-libraries` manifest, plus
 * computing target-specific dynamic linker flags (`-L`, `-l`, `-rpath`, `.dll.a`).
 */
open class KNodeDynamicSharedLinker {
    open fun createCompilerShim(): KNodeKonanCompilerShim = KNodeKonanCompilerShim()

    /**
     * Returns the default runtime library search paths (`-rpath`) for [targetName] executables.
     * On macOS this includes `@executable_path/../Frameworks` so co-bundled executables under
     * `Contents/MacOS` resolve shared libraries staged in `Contents/Frameworks`.
     */
    open fun defaultRpathsForTarget(targetName: String): List<String> = when {
        KNodeNativeSharedLibraryCatalog.isMacOsKonanTarget(targetName) ->
            listOf("@executable_path/../Frameworks", "@loader_path")
        KNodeNativeSharedLibraryCatalog.isLinuxKonanTarget(targetName) ->
            listOf("\$ORIGIN")
        else -> emptyList()
    }

    /**
     * Computes dynamic link arguments (`-L`, `-rpath`, import libs / `-l...`) for an external
     * native executable linking directly against shared libraries in [sharedLibsDir].
     */
    open fun computeDynamicLinkArgsForDirectory(
        sharedLibsDir: File,
        targetName: String,
        rpaths: List<String> = defaultRpathsForTarget(targetName)
    ): List<String> {
        val normTarget = KNodeNativeSharedLibraryCatalog.toKonanTargetName(targetName)
        val isWin = KNodeNativeSharedLibraryCatalog.isWindowsKonanTarget(normTarget)
        val isMac = KNodeNativeSharedLibraryCatalog.isMacOsKonanTarget(normTarget)
        val isLinux = KNodeNativeSharedLibraryCatalog.isLinuxKonanTarget(normTarget)

        val args = mutableListOf<String>()
        args.add("-L${sharedLibsDir.absolutePath}")
        if (isMac || isLinux) {
            for (rpath in rpaths.distinct()) {
                if (rpath.isNotBlank()) {
                    args.add("-rpath")
                    args.add(rpath)
                }
            }
        }

        val files = sharedLibsDir.listFiles()?.sortedBy { it.name }.orEmpty()
        if (isWin) {
            val implibs = files.filter {
                it.isFile && it.name.lowercase(Locale.ROOT).endsWith(".dll.a")
            }
            if (implibs.isNotEmpty()) {
                for (implib in implibs) {
                    args.add(implib.absolutePath)
                }
            } else {
                for (dll in files.filter { it.isFile && it.name.lowercase(Locale.ROOT).endsWith(".dll") }) {
                    args.add("-l${dll.name.removeSuffix(".dll")}")
                }
            }
        } else {
            val libExt = if (isMac) ".dylib" else ".so"
            for (file in files) {
                val name = file.name
                if (!KNodeBuildNativeSharedLibsTask.isManagedSharedLibraryFileName(name)) continue
                if (name.startsWith("lib") && name.endsWith(libExt)) {
                    val stem = name.removePrefix("lib").removeSuffix(libExt)
                    if (stem.isNotEmpty()) {
                        args.add("-l$stem")
                    }
                }
            }
        }
        return args
    }

    /**
     * Builds the `konanc` invocation argument list for linking a native executable dynamically against
     * the cached facades and extra import libraries recorded in [manifestFile].
     */
    open fun buildDynamicLinkArgs(
        baseArgs: List<String>,
        externalArgs: List<String>,
        targetName: String,
        isOptimized: Boolean,
        konanHomeDir: File,
        manifestFile: File,
        overrideOutputFile: File? = null,
        extraRpaths: List<String> = defaultRpathsForTarget(targetName)
    ): List<String> {
        val normTarget = KNodeNativeSharedLibraryCatalog.toKonanTargetName(targetName)
        val filteredArgs = mutableListOf<String>()
        var skipNext = false
        for (arg in baseArgs + externalArgs) {
            if (skipNext) {
                skipNext = false
                continue
            }
            when {
                arg == "-Xcached-library" ||
                    arg == "-Xcache-directory" ||
                    arg == "-Xauto-cache-from" ||
                    arg == "-Xoverride-konan-properties" -> {
                    skipNext = true
                }
                overrideOutputFile != null && (arg == "-o" || arg == "-output") -> {
                    skipNext = true
                }
                overrideOutputFile != null && (arg.startsWith("-o=") || arg.startsWith("-output=")) -> {
                    // Replaced below with overrideOutputFile.
                }
                arg.startsWith("-Xcached-library=") ||
                    arg.startsWith("-Xcache-directory=") ||
                    arg.startsWith("-Xauto-cache-from=") ||
                    arg.startsWith("-Xoverride-konan-properties=") ||
                    arg == "-Xmake-per-file-cache" -> {
                    // Managed explicitly below.
                }
                else -> filteredArgs.add(arg)
            }
        }

        if (overrideOutputFile != null) {
            filteredArgs.add("-o")
            filteredArgs.add(overrideOutputFile.absolutePath)
        }

        if (manifestFile.isFile) {
            val implicitCacheDirs = linkedSetOf<String>()
            manifestFile.readLines(Charsets.UTF_8)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .forEach { line ->
                    val parts = line.split('\t', limit = 2)
                    if (parts.size == 2) {
                        if (parts[0] == KNodeBuildNativeSharedLibsTask.EXTRA_LINK_LIB_MARKER) {
                            filteredArgs.add("-linker-option")
                            filteredArgs.add(parts[1])
                        } else {
                            File(parts[1]).parentFile?.absolutePath?.let { implicitCacheDirs.add(it) }
                        }
                    }
                }
            for (cacheDir in implicitCacheDirs) {
                filteredArgs.add("-Xcache-directory=$cacheDir")
            }
        }

        val shim = createCompilerShim()
        val hostKonan = KNodeKonanCompilerShim.hostKonanTargetName()
        filteredArgs.add(
            "-Xoverride-konan-properties=${shim.buildKonanOverrideArg(hostKonan, normTarget, includeLinuxLinkerOverride = true)}"
        )
        if (KNodeNativeSharedLibraryCatalog.isWindowsKonanTarget(normTarget)) {
            filteredArgs.add("-linker-option")
            filteredArgs.add("-Wl,--allow-multiple-definition")
            filteredArgs.add("-linker-option")
            filteredArgs.add("-Wl,--gc-sections")
            filteredArgs.add("-linker-option")
            filteredArgs.add("-lbcrypt")
            for (winLib in KNodeNativeLinkerSupport.WINDOWS_SYSTEM_LIBS) {
                filteredArgs.add("-linker-option")
                filteredArgs.add("-l$winLib")
            }
        } else if (KNodeNativeSharedLibraryCatalog.isMacOsKonanTarget(normTarget) ||
            KNodeNativeSharedLibraryCatalog.isLinuxKonanTarget(normTarget)
        ) {
            for (rpath in extraRpaths.distinct()) {
                val clean = rpath.trim()
                if (clean.isNotEmpty()) {
                    filteredArgs.add("-linker-option")
                    filteredArgs.add("-rpath")
                    filteredArgs.add("-linker-option")
                    filteredArgs.add(clean)
                }
            }
        }
        if (isOptimized) {
            filteredArgs.add("-Xbinary=enableReleaseBinaryCache=true")
        }
        return filteredArgs
    }

    /**
     * Executes dynamic shared-library linking for [linkTask] against [sharedLibsDir] and
     * [manifestFile], optionally staging managed shared libraries into [destDir].
     */
    open fun executeDynamicSharedLink(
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
        overrideOutputFile: File? = null,
        extraRpaths: List<String> = defaultRpathsForTarget(targetName),
        stageSharedLibraries: Boolean = true
    ) {
        val baseArgs = buildBaseCompilerArgs(linkTask)
        val externalArgs = readExternalDependencyBuildArgs(linkTask)
        val filteredArgs = buildDynamicLinkArgs(
            baseArgs = baseArgs,
            externalArgs = externalArgs,
            targetName = targetName,
            isOptimized = isOptimized,
            konanHomeDir = konanHomeDir,
            manifestFile = manifestFile,
            overrideOutputFile = overrideOutputFile,
            extraRpaths = extraRpaths
        )

        outFile.parentFile?.mkdirs()
        destDir.mkdirs()
        if (outFile.exists()) {
            outFile.delete()
        }

        val shim = createCompilerShim()
        val shimDir = File(gradleUserHomePathValue, "caches/knode-native-shared/shims/${konanHomeDir.name}")
        val shimJar = shim.ensureShimJar(konanHomeDir, shimDir)
        shim.runKonanc(
            konanHomeDir = konanHomeDir,
            shimJar = shimJar,
            konanDataDir = konanDataDir,
            args = filteredArgs
        )

        val isMac = KNodeNativeSharedLibraryCatalog.isMacOsKonanTarget(targetName)
        val isWin = KNodeNativeSharedLibraryCatalog.isWindowsKonanTarget(targetName)

        if (stageSharedLibraries) {
            val activeNames = sharedLibsDir.listFiles()
                ?.filter {
                    val p = it.toPath()
                    (Files.isSymbolicLink(p) || Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) &&
                        KNodeBuildNativeSharedLibsTask.isManagedSharedLibraryFileName(it.name)
                }
                ?.map { it.name }
                ?.toSet()
                .orEmpty()

            destDir.listFiles()?.forEach { existing ->
                val ep = existing.toPath()
                if ((Files.isSymbolicLink(ep) || Files.isRegularFile(ep, LinkOption.NOFOLLOW_LINKS)) &&
                    (existing.name.lowercase(Locale.ROOT).endsWith(".dll.a") ||
                        (KNodeBuildNativeSharedLibsTask.isManagedSharedLibraryFileName(existing.name) &&
                            existing.name !in activeNames))
                ) {
                    KNodeSymlinkPreservingCopy.deletePathNoFollow(ep)
                }
            }

            sharedLibsDir.listFiles()
                ?.filter {
                    val p = it.toPath()
                    (Files.isSymbolicLink(p) || Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) &&
                        KNodeBuildNativeSharedLibsTask.isManagedSharedLibraryFileName(it.name)
                }
                ?.sortedWith(
                    compareBy<File> { if (Files.isSymbolicLink(it.toPath())) 1 else 0 }
                        .thenBy { it.name }
                )
                ?.forEach { src ->
                    val dst = File(destDir, src.name)
                    KNodeSymlinkPreservingCopy.copyEntryPreservingSymlinks(
                        src = src,
                        dst = dst,
                        sourceRoot = sharedLibsDir,
                        setExecutableOnBinaries = !isWin
                    )
                    if (isMac && !Files.isSymbolicLink(dst.toPath())) {
                        KNodeNativeLinkerSupport.signMacBinary(dst)
                    }
                }
        }

        if (isMac && outFile.isFile) {
            KNodeNativeLinkerSupport.signMacBinary(outFile)
        }
    }

    @Suppress("UNCHECKED_CAST")
    open fun buildBaseCompilerArgs(linkTask: KotlinNativeLink): List<String> {
        val ctxClass = Class.forName(
            "org.jetbrains.kotlin.gradle.plugin.KotlinCompilerArgumentsProducer\$CreateCompilerArgumentsContext"
        )
        val companionObj = ctxClass.getField("Companion").get(null)
        val defaultCtx = companionObj.javaClass.getMethod("getDefault").invoke(companionObj)
        val argsObj = linkTask.javaClass
            .getMethod("createCompilerArguments", ctxClass)
            .invoke(linkTask, defaultCtx)
        val commonToolArgsClass = Class.forName("org.jetbrains.kotlin.cli.common.arguments.CommonToolArguments")
        val argUtilsClass = Class.forName("org.jetbrains.kotlin.compilerRunner.ArgumentUtils")
        return argUtilsClass
            .getMethod("convertArgumentsToStringList", commonToolArgsClass)
            .invoke(null, argsObj) as List<String>
    }

    open fun readExternalDependencyBuildArgs(linkTask: KotlinNativeLink): List<String> {
        val getter = linkTask.javaClass.methods.firstOrNull {
            it.name.startsWith("getExternalDependenciesBuildCompilerArgs") && it.parameterCount == 0
        } ?: return emptyList()
        val prop = try {
            getter.invoke(linkTask)
        } catch (t: Throwable) {
            throw GradleException("Failed to read external dependency build args from ${linkTask.path}", t)
        } ?: return emptyList()
        val orNullMethod = prop.javaClass.methods.firstOrNull {
            it.name == "getOrNull" && it.parameterCount == 0
        } ?: return emptyList()
        val raw = orNullMethod.invoke(prop) as? List<*> ?: return emptyList()
        return raw.mapNotNull { it?.toString() }
    }

    @Suppress("UNCHECKED_CAST")
    open fun readKonanHomeProvider(linkTask: KotlinNativeLink, fallback: Provider<String>): Provider<String> {
        val legacyMethod = linkTask.javaClass.methods.firstOrNull {
            it.name == "getKonanHome" && it.parameterCount == 0
        }
        if (legacyMethod != null) {
            return (legacyMethod.invoke(linkTask) as Provider<String>).orElse(fallback)
        }
        val npMethod = linkTask.javaClass.methods.firstOrNull {
            it.parameterCount == 0 && (it.name == "getKotlinNativeProvider" || it.name.startsWith("getKotlinNativeProvider\$"))
        }
        val npProvider = npMethod?.invoke(linkTask) as? Provider<*>
        return if (npProvider != null) {
            npProvider.flatMap { np ->
                val bundleMethod = np.javaClass.methods.firstOrNull {
                    it.parameterCount == 0 && (it.name == "getBundleDirectory" || it.name.startsWith("getBundleDirectory\$"))
                }
                (bundleMethod?.invoke(np) as? Provider<String>) ?: fallback
            }.orElse(fallback)
        } else {
            fallback
        }
    }

    @Suppress("UNCHECKED_CAST")
    open fun readKonanDataDirProvider(linkTask: KotlinNativeLink, fallback: Provider<String>): Provider<String> {
        val legacyMethod = linkTask.javaClass.methods.firstOrNull {
            it.name == "getKonanDataDir" && it.parameterCount == 0
        }
        if (legacyMethod != null) {
            val raw = legacyMethod.invoke(linkTask) as Provider<*>
            return raw.map { it.toString() }.orElse(fallback)
        }
        val npMethod = linkTask.javaClass.methods.firstOrNull {
            it.parameterCount == 0 && (it.name == "getKotlinNativeProvider" || it.name.startsWith("getKotlinNativeProvider\$"))
        }
        val npProvider = npMethod?.invoke(linkTask) as? Provider<*>
        return if (npProvider != null) {
            npProvider.flatMap { np ->
                val ddMethod = np.javaClass.methods.firstOrNull {
                    it.name == "getKonanDataDir" && it.parameterCount == 0
                }
                (ddMethod?.invoke(np) as? Provider<*>)?.map { it.toString() } ?: fallback
            }.orElse(fallback)
        } else {
            fallback
        }
    }
}
