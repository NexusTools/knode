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
        extraRpaths: List<String> = defaultRpathsForTarget(targetName),
        extraWindowsSystemLibs: List<String> = emptyList(),
        installName: String? = null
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
            for (winLib in KNodeNativeLinkerSupport.mergedWindowsSystemLibs(extraWindowsSystemLibs)) {
                filteredArgs.add("-linker-option")
                filteredArgs.add("-l$winLib")
            }
        } else if (KNodeNativeSharedLibraryCatalog.isMacOsKonanTarget(normTarget) ||
            KNodeNativeSharedLibraryCatalog.isLinuxKonanTarget(normTarget)
        ) {
            if (KNodeNativeSharedLibraryCatalog.isMacOsKonanTarget(normTarget) && !installName.isNullOrBlank()) {
                filteredArgs.add("-linker-options")
                filteredArgs.add("-install_name ${installName.trim()}")
            }
            for (rpath in extraRpaths.distinct()) {
                val clean = rpath.trim()
                if (clean.isNotEmpty()) {
                    filteredArgs.add("-linker-options")
                    filteredArgs.add("-rpath $clean")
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
        stageSharedLibraries: Boolean = true,
        extraWindowsSystemLibs: List<String> = emptyList()
    ) {
        val baseArgs = buildBaseCompilerArgs(linkTask)
        val externalArgs = readExternalDependencyBuildArgs(linkTask)
        val isMac = KNodeNativeSharedLibraryCatalog.isMacOsKonanTarget(targetName)
        val isWin = KNodeNativeSharedLibraryCatalog.isWindowsKonanTarget(targetName)
        val effectiveOutFile = overrideOutputFile ?: outFile
        val installName = if (isMac && linkTask.binary.outputKind.name == "DYNAMIC") {
            "@rpath/${effectiveOutFile.name}"
        } else {
            null
        }
        val filteredArgs = buildDynamicLinkArgs(
            baseArgs = baseArgs,
            externalArgs = externalArgs,
            targetName = targetName,
            isOptimized = isOptimized,
            konanHomeDir = konanHomeDir,
            manifestFile = manifestFile,
            overrideOutputFile = overrideOutputFile,
            extraRpaths = extraRpaths,
            extraWindowsSystemLibs = extraWindowsSystemLibs,
            installName = installName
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

    open fun buildBaseCompilerArgs(linkTask: KotlinNativeLink): List<String> =
        KgpReflectionAdapter.buildBaseCompilerArgs(linkTask)

    open fun readExternalDependencyBuildArgs(linkTask: KotlinNativeLink): List<String> =
        KgpReflectionAdapter.readExternalDependencyBuildArgs(linkTask)

    open fun readKonanHomeProvider(linkTask: KotlinNativeLink, fallback: Provider<String>): Provider<String> =
        KgpReflectionAdapter.readKonanHomeProvider(linkTask, fallback)

    open fun readKonanDataDirProvider(linkTask: KotlinNativeLink, fallback: Provider<String>): Provider<String> =
        KgpReflectionAdapter.readKonanDataDirProvider(linkTask, fallback)

    private object KgpReflectionAdapter {
        private const val CREATE_CTX_CLASS =
            "org.jetbrains.kotlin.gradle.plugin.KotlinCompilerArgumentsProducer\$CreateCompilerArgumentsContext"
        private const val COMMON_TOOL_ARGS_CLASS =
            "org.jetbrains.kotlin.cli.common.arguments.CommonToolArguments"
        private const val ARGUMENT_UTILS_CLASS =
            "org.jetbrains.kotlin.compilerRunner.ArgumentUtils"

        private fun kgpError(linkTask: KotlinNativeLink, detail: String, cause: Throwable): GradleException =
            GradleException(
                "Incompatible Kotlin Gradle Plugin internal link API on '${linkTask.path}' ($detail): " +
                    (cause.cause?.message ?: cause.message ?: cause.javaClass.simpleName),
                cause
            )

        @Suppress("UNCHECKED_CAST")
        fun buildBaseCompilerArgs(linkTask: KotlinNativeLink): List<String> =
            try {
                val ctxClass = Class.forName(CREATE_CTX_CLASS)
                val companionObj = ctxClass.getField("Companion").get(null)
                val defaultCtx = companionObj.javaClass.getMethod("getDefault").invoke(companionObj)
                val argsObj = linkTask.javaClass
                    .getMethod("createCompilerArguments", ctxClass)
                    .invoke(linkTask, defaultCtx)
                val commonToolArgsClass = Class.forName(COMMON_TOOL_ARGS_CLASS)
                val argUtilsClass = Class.forName(ARGUMENT_UTILS_CLASS)
                argUtilsClass
                    .getMethod("convertArgumentsToStringList", commonToolArgsClass)
                    .invoke(null, argsObj) as List<String>
            } catch (err: ReflectiveOperationException) {
                throw kgpError(linkTask, "buildBaseCompilerArgs", err)
            } catch (err: ClassCastException) {
                throw kgpError(linkTask, "buildBaseCompilerArgs", err)
            }

        fun readExternalDependencyBuildArgs(linkTask: KotlinNativeLink): List<String> {
            val getter = linkTask.javaClass.methods.firstOrNull {
                it.name.startsWith("getExternalDependenciesBuildCompilerArgs") && it.parameterCount == 0
            } ?: return emptyList()
            return try {
                val prop = getter.invoke(linkTask) ?: return emptyList()
                val orNullMethod = prop.javaClass.methods.firstOrNull {
                    it.name == "getOrNull" && it.parameterCount == 0
                } ?: return emptyList()
                val raw = orNullMethod.invoke(prop) as? List<*> ?: return emptyList()
                raw.mapNotNull { it?.toString() }
            } catch (err: ReflectiveOperationException) {
                throw kgpError(linkTask, "readExternalDependencyBuildArgs", err)
            }
        }

        @Suppress("UNCHECKED_CAST")
        fun readKonanHomeProvider(linkTask: KotlinNativeLink, fallback: Provider<String>): Provider<String> =
            try {
                val legacyMethod = linkTask.javaClass.methods.firstOrNull {
                    it.name == "getKonanHome" && it.parameterCount == 0
                }
                if (legacyMethod != null) {
                    (legacyMethod.invoke(linkTask) as Provider<String>).orElse(fallback)
                } else {
                    val npMethod = linkTask.javaClass.methods.firstOrNull {
                        it.parameterCount == 0 && (it.name == "getKotlinNativeProvider" || it.name.startsWith("getKotlinNativeProvider\$"))
                    }
                    val npProvider = npMethod?.invoke(linkTask) as? Provider<*>
                    npProvider?.flatMap { np ->
                        val bundleMethod = np.javaClass.methods.firstOrNull {
                            it.parameterCount == 0 && (it.name == "getBundleDirectory" || it.name.startsWith("getBundleDirectory\$"))
                        }
                        try {
                            (bundleMethod?.invoke(np) as? Provider<String>) ?: fallback
                        } catch (err: ReflectiveOperationException) {
                            throw kgpError(linkTask, "readKonanHomeProvider.getBundleDirectory", err)
                        }
                    }?.orElse(fallback) ?: fallback
                }
            } catch (err: ReflectiveOperationException) {
                throw kgpError(linkTask, "readKonanHomeProvider", err)
            } catch (err: ClassCastException) {
                throw kgpError(linkTask, "readKonanHomeProvider", err)
            }

        @Suppress("UNCHECKED_CAST")
        fun readKonanDataDirProvider(linkTask: KotlinNativeLink, fallback: Provider<String>): Provider<String> =
            try {
                val legacyMethod = linkTask.javaClass.methods.firstOrNull {
                    it.name == "getKonanDataDir" && it.parameterCount == 0
                }
                if (legacyMethod != null) {
                    val raw = legacyMethod.invoke(linkTask) as Provider<*>
                    raw.map { it.toString() }.orElse(fallback)
                } else {
                    val npMethod = linkTask.javaClass.methods.firstOrNull {
                        it.parameterCount == 0 && (it.name == "getKotlinNativeProvider" || it.name.startsWith("getKotlinNativeProvider\$"))
                    }
                    val npProvider = npMethod?.invoke(linkTask) as? Provider<*>
                    npProvider?.flatMap { np ->
                        val ddMethod = np.javaClass.methods.firstOrNull {
                            it.name == "getKonanDataDir" && it.parameterCount == 0
                        }
                        try {
                            (ddMethod?.invoke(np) as? Provider<*>)?.map { it.toString() } ?: fallback
                        } catch (err: ReflectiveOperationException) {
                            throw kgpError(linkTask, "readKonanDataDirProvider.getKonanDataDir", err)
                        }
                    }?.orElse(fallback) ?: fallback
                }
            } catch (err: ReflectiveOperationException) {
                throw kgpError(linkTask, "readKonanDataDirProvider", err)
            } catch (err: ClassCastException) {
                throw kgpError(linkTask, "readKonanDataDirProvider", err)
            }
    }
}
