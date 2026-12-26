package com.nexustools.knode.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.util.Locale
import java.util.Properties

/**
 * Compiles and stages modular Kotlin/Native shared libraries (`knode`, `knode-windows`/`knode-macos`/
 * `knode-linux`, `knode-mod-*`, `knode-ext-*`, and `knode-jest`) via Stage A per-klib cache compilation
 * (`dynamic_cache`/`static_cache`) and Stage B combined group linking (`clang++`/`ld.lld`/`xcrun ld`).
 *
 * Outputs are content-addressed cached under `<gradleUserHome>/caches/knode-native-shared/` keyed by
 * transitive klib fingerprints, Konan compiler identity, and build flags.
 *
 * When [lazyLoadModules] is `true`, dynamic `knode-mod-*` libraries are built and staged alongside the
 * executable while omitting them from [cachedLibrariesManifestFile] so `KNodeModuleRegistry` can
 * `LoadLibraryW` / `dlopen` them on demand without static import linkage.
 */
@DisableCachingByDefault(
    because = "Maintains a cross-project content-addressed shared library cache under Gradle user home"
)
abstract class KNodeBuildNativeSharedLibsTask : DefaultTask() {
    @get:Input
    abstract val konanTarget: Property<String>

    @get:Input
    abstract val lazyLoadModules: Property<Boolean>

    @get:Input
    abstract val optimized: Property<Boolean>

    @get:Input
    @get:Optional
    abstract val debuggable: Property<Boolean>

    @get:Input
    @get:Optional
    abstract val konanHomePath: Property<String>

    @get:Input
    @get:Optional
    abstract val konanDataDirPath: Property<String>

    @get:Input
    @get:Optional
    abstract val gradleUserHomePath: Property<String>

    @get:Input
    abstract val includedModuleStems: SetProperty<String>

    @get:Input
    @get:Optional
    abstract val additionalIncludedModuleStems: SetProperty<String>

    @get:Input
    @get:Optional
    abstract val extraWindowsSystemLibs: ListProperty<String>

    @get:InputFiles
    @get:Classpath
    abstract val inputKlibs: ConfigurableFileCollection

    @get:InputFiles
    @get:Classpath
    abstract val additionalConsumerKlibs: ConfigurableFileCollection

    @get:Internal
    val extraKlibFiles: ConfigurableFileCollection
        get() = additionalConsumerKlibs

    @get:Input
    abstract val stagingDirectories: ListProperty<String>

    @get:OutputDirectory
    abstract val outputSharedLibsDir: DirectoryProperty

    @get:OutputDirectory
    @get:Optional
    abstract val facadeCacheRootDir: DirectoryProperty

    @get:OutputFile
    @get:Optional
    abstract val cachedLibrariesManifestFile: RegularFileProperty

    open fun createCatalog(): KNodeNativeSharedLibraryCatalog = KNodeNativeSharedLibraryCatalog()

    open fun createCompilerShim(): KNodeKonanCompilerShim = KNodeKonanCompilerShim()

    open fun createCoffPartitioner(): KNodeWindowsCoffObjectPartitioner = KNodeWindowsCoffObjectPartitioner()

    /**
     * Resolves the topological build plan for all configured input klibs (including
     * [additionalConsumerKlibs] and platform klibs when Konan home is available).
     */
    open fun resolveBuildPlans(): List<KNodeSharedLibraryPlan> {
        val rawTarget = konanTarget.get()
        val normTarget = KNodeNativeSharedLibraryCatalog.toKonanTargetName(rawTarget)
        val lazy = lazyLoadModules.getOrElse(false)
        val filterSet = resolveCombinedModuleStems()
        val konanHomeDir = try {
            resolveKonanHomeDirectory()
        } catch (_: GradleException) {
            null
        }
        val klibCandidates = resolveCombinedKlibCandidates(konanHomeDir)
        val manifests = klibCandidates.mapNotNull { KNodeKlibManifestInfo.readOrNull(it, normTarget) }
        val platformRoot = konanHomeDir?.let { File(it, "klib/platform/$normTarget").absoluteFile.normalize() }
            ?.takeIf { it.isDirectory }
        return createCatalog().planSharedLibraries(
            manifests = manifests,
            konanTarget = normTarget,
            lazyLoadModules = lazy,
            includedModuleStems = filterSet,
            platformKlibsRootDir = platformRoot
        )
    }

    private fun resolveCombinedModuleStems(): Set<String>? {
        val combined = linkedSetOf<String>()
        includedModuleStems.orNull?.let { combined.addAll(it) }
        additionalIncludedModuleStems.orNull?.let { combined.addAll(it) }
        return combined.takeIf { it.isNotEmpty() }
    }

    private fun resolveCombinedKlibCandidates(konanHomeDir: File?): List<File> = buildList {
        (inputKlibs.files + additionalConsumerKlibs.files)
            .asSequence()
            .filter { it.exists() }
            .map { it.absoluteFile.normalize() }
            .distinct()
            .sortedBy { it.absolutePath }
            .forEach { add(it) }
        if (konanHomeDir != null) {
            val stdlibDir = File(konanHomeDir, "klib/common/stdlib").absoluteFile.normalize()
            if (stdlibDir.isDirectory && none { it == stdlibDir }) {
                add(stdlibDir)
            }
        }
    }

    /**
     * Computes linker inputs that should be passed directly into a consumer executable link task.
     */
    open fun resolveConsumerDirectLinkLibraries(plans: List<KNodeSharedLibraryPlan>): List<File> {
        val outDir = outputSharedLibsDir.get().asFile
        val isWin = KNodeNativeSharedLibraryCatalog.isWindowsKonanTarget(konanTarget.get())
        return plans.filter { it.linkDirectlyIntoConsumer }.mapNotNull { plan ->
            val fileName = if (isWin) plan.importLibraryFileName else plan.sharedLibraryFileName
            fileName?.let { File(outDir, it) }
        }
    }

    @TaskAction
    open fun buildSharedLibraries() {
        val rawTarget = konanTarget.get()
        val target = KNodeNativeSharedLibraryCatalog.toKonanTargetName(rawTarget)
        if (!KNodeNativeSharedLibraryCatalog.isNativeDesktopKonanTarget(target)) {
            throw GradleException("KNodeBuildNativeSharedLibsTask invoked for non-desktop target '$rawTarget'")
        }

        val isOpt = optimized.getOrElse(false)
        val isDbg = debuggable.getOrElse(!isOpt)
        val lazy = lazyLoadModules.getOrElse(false)
        val filterSet = resolveCombinedModuleStems()

        val konanHomeDir = resolveKonanHomeDirectory()
        val konanDataDir = konanDataDirPath.orNull?.trim()?.takeIf { it.isNotEmpty() }?.let { File(it) }
            ?: System.getenv("KONAN_DATA_DIR")?.trim()?.takeIf { it.isNotEmpty() }?.let { File(it) }
            ?: File(System.getProperty("user.home"), ".konan")
        val gradleUserHome = gradleUserHomePath.orNull?.trim()?.takeIf { it.isNotEmpty() }
            ?: project.gradle.gradleUserHomeDir.absolutePath

        val resolvedLibraryFiles = resolveCombinedKlibCandidates(konanHomeDir)

        val catalog = createCatalog()
        val shim = createCompilerShim()
        val partitioner = createCoffPartitioner()

        val manifests = resolvedLibraryFiles.mapNotNull { KNodeKlibManifestInfo.readOrNull(it, target) }
        val platformKlibsRoot = File(konanHomeDir, "klib/platform/$target").absoluteFile.normalize()
            .takeIf { it.isDirectory }

        val plans = catalog.planSharedLibraries(
            manifests = manifests,
            konanTarget = target,
            lazyLoadModules = lazy,
            includedModuleStems = filterSet,
            platformKlibsRootDir = platformKlibsRoot
        )

        val sharedOutDir = outputSharedLibsDir.get().asFile
        val facadeOutDir = facadeCacheRootDir.orNull?.asFile
            ?: File(sharedOutDir.parentFile ?: sharedOutDir.absoluteFile.parentFile, "${sharedOutDir.name}-facades")
        val manifestFile = cachedLibrariesManifestFile.orNull?.asFile
            ?: File(sharedOutDir.parentFile ?: sharedOutDir.absoluteFile.parentFile, "${sharedOutDir.name}-cached-libraries.txt")

        KNodeNativeLinkerSupport.cleanDirectory(sharedOutDir)
        KNodeNativeLinkerSupport.cleanDirectory(facadeOutDir)

        if (plans.isEmpty()) {
            manifestFile.parentFile?.mkdirs()
            manifestFile.writeText("", Charsets.UTF_8)
            return
        }

        val manifestByUniqueName = LinkedHashMap<String, KNodeKlibManifestInfo>()
        for (m in manifests) {
            manifestByUniqueName[m.uniqueName] = m
        }
        if (platformKlibsRoot != null) {
            for (plan in plans) {
                for (i in plan.klibFiles.indices) {
                    val uName = plan.uniqueNames[i]
                    if (uName !in manifestByUniqueName) {
                        KNodeKlibManifestInfo.readOrNull(plan.klibFiles[i], target)?.let { info ->
                            manifestByUniqueName[uName] = info
                        }
                    }
                }
            }
        }

        val planByStem = plans.associateBy { it.stem }
        val planIndexByStem = plans.withIndex().associate { it.value.stem to it.index }
        val transitiveUpstreamsByStem = computeTransitiveUpstreams(plans, planByStem, planIndexByStem)

        val orderedKlibInfos = plans.flatMap { plan ->
            plan.uniqueNames.map { manifestByUniqueName.getValue(it) }
        }
        val klibByUniqueName = orderedKlibInfos.associateBy { it.uniqueName }

        val konanProps = KNodeNativeLinkerSupport.loadKonanProperties(konanHomeDir)
        val hostKonan = KNodeKonanCompilerShim.hostKonanTargetName()
        val modeKey = "opt-$isOpt-dbg-$isDbg"
        val konanVersionKey = konanHomeDir.name
        val cacheRoot = File(gradleUserHome, "caches/knode-native-shared/$konanVersionKey/$target/$modeKey")
        cacheRoot.mkdirs()

        val shimDir = File(gradleUserHome, "caches/knode-native-shared/shims/$konanVersionKey")
        val shimJar = shim.ensureShimJar(konanHomeDir, shimDir)
        val embeddableJar = File(konanHomeDir, "konan/lib/kotlin-native-compiler-embeddable.jar")
        val shimStampHash = KNodeNativeLinkerSupport.sha256Hex(
            (shim.buildStamp(embeddableJar) + "|$CACHE_SCHEMA_VERSION|$target|$modeKey").toByteArray(Charsets.UTF_8)
        )

        val klibHashes = orderedKlibInfos.associate { info ->
            info.uniqueName to KNodeNativeLinkerSupport.computeKlibFingerprint(info.klibFile, target)
        }
        val klibStageAFingerprints = LinkedHashMap<String, String>()
        for (info in orderedKlibInfos) {
            val material = buildString {
                append(CACHE_SCHEMA_VERSION).append('|')
                append(shimStampHash).append('|')
                append(target).append('|')
                append(modeKey).append('|')
                append(info.uniqueName).append('=').append(klibHashes.getValue(info.uniqueName)).append('|')
                if (KNodeNativeLinkerSupport.isStaticPlatformCacheKlib(info.uniqueName, target)) {
                    append("platStaticV1|")
                }
                for (dep in collectTransitiveCachedDependencies(info, klibByUniqueName, klibStageAFingerprints)) {
                    append("dep:").append(dep.uniqueName).append('=')
                        .append(klibStageAFingerprints.getValue(dep.uniqueName)).append('|')
                }
            }
            klibStageAFingerprints[info.uniqueName] =
                KNodeNativeLinkerSupport.sha256Hex(material.toByteArray(Charsets.UTF_8)).take(24)
        }

        val isWin = KNodeNativeSharedLibraryCatalog.isWindowsKonanTarget(target)
        val isMac = KNodeNativeSharedLibraryCatalog.isMacOsKonanTarget(target)
        val extraWinLibs = extraWindowsSystemLibs.orNull
            ?.map { it.trim().removePrefix("-l") }
            ?.filter { it.isNotEmpty() }
            ?.distinct()
            .orEmpty()

        val groupFingerprints = LinkedHashMap<String, String>()
        for (plan in plans) {
            val upstreams = transitiveUpstreamsByStem.getValue(plan.stem)
            val forcedSyms = catalog.forcedExportSymbolsForGroup(plan)
            val material = buildString {
                append(CACHE_SCHEMA_VERSION).append('|')
                append(shimStampHash).append('|')
                append(target).append('|')
                append(modeKey).append('|')
                append(plan.stem).append('|')
                if (KNodeNativeSharedLibraryCatalog.isLinuxKonanTarget(target) ||
                    KNodeNativeSharedLibraryCatalog.isWindowsKonanTarget(target)
                ) {
                    append("platStaticGroupV1|")
                }
                for (sym in forcedSyms) {
                    append("symBridgeV1:").append(sym).append('|')
                }
                for (up in upstreams) {
                    append("up:").append(up).append('=').append(groupFingerprints.getValue(up)).append('|')
                }
                if (isWin && extraWinLibs.isNotEmpty()) {
                    append("winLibs:").append(extraWinLibs.sorted().joinToString(",")).append('|')
                }
                for (uName in plan.uniqueNames) {
                    append("klib:").append(uName).append('=')
                        .append(klibStageAFingerprints.getValue(uName)).append('|')
                }
            }
            groupFingerprints[plan.stem] =
                KNodeNativeLinkerSupport.sha256Hex(material.toByteArray(Charsets.UTF_8)).take(24)
        }

        val lockFile = File(cacheRoot, "build.lock")
        val facadeEntries = mutableListOf<Pair<File, File>>()
        val extraLinkLibs = mutableListOf<File>()

        synchronized(IN_PROCESS_CACHE_LOCK) {
            RandomAccessFile(lockFile, "rw").use { raf ->
                raf.channel.lock().use {
                    val cachedGroupDirs = LinkedHashMap<String, File>()

                    for (plan in plans) {
                        val fp = groupFingerprints.getValue(plan.stem)
                        val persistentGroupDir = File(cacheRoot, "groups/${plan.stem}-$fp")
                        val completeMarker = File(persistentGroupDir, ".complete")
                        val groupInfos = plan.uniqueNames.map { manifestByUniqueName.getValue(it) }
                        val upstreamStems = transitiveUpstreamsByStem.getValue(plan.stem)

                        if (!completeMarker.isFile) {
                            buildGroupIntoCache(
                                plan = plan,
                                groupInfos = groupInfos,
                                upstreamGroupStems = upstreamStems,
                                persistentGroupDir = persistentGroupDir,
                                cacheRoot = cacheRoot,
                                upstreamGroupDirs = cachedGroupDirs,
                                klibByUniqueName = klibByUniqueName,
                                klibStageAFingerprints = klibStageAFingerprints,
                                konanHomeDir = konanHomeDir,
                                konanDataDir = konanDataDir,
                                konanProps = konanProps,
                                hostKonan = hostKonan,
                                konanTarget = target,
                                optimized = isOpt,
                                debuggable = isDbg,
                                shim = shim,
                                shimJar = shimJar,
                                partitioner = partitioner,
                                forcedExportSymbols = catalog.forcedExportSymbolsForGroup(plan),
                                extraWindowsSystemLibs = extraWinLibs
                            )
                        }
                        cachedGroupDirs[plan.stem] = persistentGroupDir

                        val cachedSharedLib = File(persistentGroupDir, "lib/${plan.sharedLibraryFileName}")
                        if (!cachedSharedLib.isFile) {
                            throw GradleException(
                                "Expected cached shared library ${cachedSharedLib.absolutePath} is missing"
                            )
                        }
                        val targetSharedLib = File(sharedOutDir, plan.sharedLibraryFileName)
                        val groupLibsDir = File(persistentGroupDir, "lib")
                        groupLibsDir.listFiles()
                            ?.filter { it.isFile && isManagedLibraryForPlan(it.name, plan) }
                            ?.sortedBy { it.name }
                            ?.forEach { srcLib ->
                                val dstLib = File(sharedOutDir, srcLib.name)
                                if (dstLib.exists()) {
                                    dstLib.delete()
                                }
                                srcLib.copyTo(dstLib, overwrite = true)
                                if (!isWin) {
                                    dstLib.setExecutable(true, false)
                                }
                                if (isMac) {
                                    KNodeNativeLinkerSupport.signMacBinary(dstLib, identifier = plan.stem)
                                }
                            }

                        // Populate task facades and cached-libraries manifest ONLY for directly-linked groups.
                        // Lazy modules remain excluded from cached-libraries.txt so the consumer does not
                        // import-link them statically, while still being staged beside the binary.
                        if (plan.linkDirectlyIntoConsumer) {
                            if (isWin) {
                                val primaryImplibName = "${plan.stem}.dll.a"
                                File(persistentGroupDir, "implib")
                                    .listFiles()
                                    ?.filter {
                                        it.isFile &&
                                            it.name.lowercase(Locale.ROOT).endsWith(".dll.a") &&
                                            !it.name.equals(primaryImplibName, ignoreCase = true)
                                    }
                                    ?.sortedBy { it.name }
                                    ?.forEach { extraLinkLibs.add(it) }
                            }
                            for (info in groupInfos) {
                                val cacheStem = KNodeNativeSharedLibraryCatalog.cacheStem(info.uniqueName)
                                val facadeName = "$cacheStem-cache"
                                val cachedFacade = File(
                                    persistentGroupDir,
                                    "facades/${KNodeNativeLinkerSupport.sanitizeFacadeDirName(info.uniqueName)}"
                                )
                                val taskFacade = File(facadeOutDir, facadeName)
                                val taskFacadeBin = File(taskFacade, "bin")
                                taskFacadeBin.mkdirs()
                                KNodeNativeLinkerSupport.copyFacadeSupportToCacheDir(cachedFacade, taskFacade)

                                if (KNodeNativeLinkerSupport.isStaticPlatformCacheKlib(info.uniqueName, target)) {
                                    val staticArtifactName = "lib$cacheStem-cache.a"
                                    val srcStatic = File(cachedFacade, staticArtifactName)
                                    if (!srcStatic.isFile) {
                                        throw GradleException(
                                            "Expected cached static platform archive ${srcStatic.absolutePath} is missing"
                                        )
                                    }
                                    KNodeNativeLinkerSupport.linkOrCopyArtifact(
                                        srcStatic,
                                        File(taskFacadeBin, staticArtifactName)
                                    )
                                } else {
                                    val artifactName = KNodeNativeSharedLibraryCatalog.cacheArtifactFileName(
                                        info.uniqueName,
                                        target
                                    )
                                    val artifactFile = File(taskFacadeBin, artifactName)
                                    KNodeNativeLinkerSupport.linkOrCopyArtifact(targetSharedLib, artifactFile)
                                }
                                facadeEntries.add(info.klibFile to taskFacade)
                            }
                        }
                    }
                }
            }
        }

        manifestFile.parentFile?.mkdirs()
        val manifestLines = buildList {
            for ((klibFile, facadeDir) in facadeEntries) {
                add("${klibFile.absolutePath}\t${facadeDir.absolutePath}")
            }
            for (extraImplib in extraLinkLibs.distinctBy { it.absolutePath }) {
                add("$EXTRA_LINK_LIB_MARKER\t${extraImplib.absolutePath}")
            }
        }
        manifestFile.writeText(
            if (manifestLines.isEmpty()) "" else manifestLines.joinToString("\n") + "\n",
            Charsets.UTF_8
        )

        syncStagedSharedLibraries(
            plans = plans,
            sourceDir = sharedOutDir,
            destPaths = stagingDirectories.getOrElse(emptyList()),
            isWin = isWin,
            isMac = isMac
        )
    }

    private fun buildGroupIntoCache(
        plan: KNodeSharedLibraryPlan,
        groupInfos: List<KNodeKlibManifestInfo>,
        upstreamGroupStems: List<String>,
        persistentGroupDir: File,
        cacheRoot: File,
        upstreamGroupDirs: Map<String, File>,
        klibByUniqueName: Map<String, KNodeKlibManifestInfo>,
        klibStageAFingerprints: Map<String, String>,
        konanHomeDir: File,
        konanDataDir: File,
        konanProps: Properties,
        hostKonan: String,
        konanTarget: String,
        optimized: Boolean,
        debuggable: Boolean,
        shim: KNodeKonanCompilerShim,
        shimJar: File,
        partitioner: KNodeWindowsCoffObjectPartitioner,
        forcedExportSymbols: List<String>,
        extraWindowsSystemLibs: List<String> = emptyList()
    ) {
        val parentDir = persistentGroupDir.parentFile ?: error("Missing parent dir for $persistentGroupDir")
        parentDir.mkdirs()
        val stagingDir = File(parentDir, "${persistentGroupDir.name}.tmp.${ProcessHandle.current().pid()}")
        KNodeNativeLinkerSupport.cleanDirectory(stagingDir)

        try {
            val stageAFacadesRoot = File(stagingDir, "stageAFacades")
            val extractedNativeDir = File(stagingDir, "nativeArchives")
            val weakExportsDir = File(stagingDir, "weakExports")
            val libDir = File(stagingDir, "lib")
            val implibDir = File(stagingDir, "implib")
            val facadesMetaDir = File(stagingDir, "facades")
            stageAFacadesRoot.mkdirs()
            extractedNativeDir.mkdirs()
            weakExportsDir.mkdirs()
            libDir.mkdirs()
            implibDir.mkdirs()
            facadesMetaDir.mkdirs()

            val builtKlibStageAFacades = LinkedHashMap<String, File>()
            val upstreamSharedLibs = mutableListOf<File>()
            val upstreamWindowsImplibs = mutableListOf<File>()
            val upstreamPlatformStaticArchives = mutableListOf<File>()
            val groupPlatformStaticArchives = mutableListOf<File>()

            for (upStem in upstreamGroupStems) {
                val upDir = upstreamGroupDirs.getValue(upStem)
                val upLibName = createCatalog().formatSharedLibraryFileName(upStem, konanTarget)
                val upSharedLib = File(upDir, "lib/$upLibName")
                val upGroupLibs = File(upDir, "lib")
                    .listFiles()
                    ?.filter { it.isFile && isManagedSharedLibraryFileName(it.name) }
                    ?.sortedBy { it.name }
                    .orEmpty()
                if (upGroupLibs.isNotEmpty()) {
                    upstreamSharedLibs.addAll(upGroupLibs)
                } else {
                    upstreamSharedLibs.add(upSharedLib)
                }
                if (KNodeNativeSharedLibraryCatalog.isWindowsKonanTarget(konanTarget)) {
                    val upImplibs = File(upDir, "implib")
                        .listFiles()
                        ?.filter { it.isFile && it.name.lowercase(Locale.ROOT).endsWith(".dll.a") }
                        ?.sortedBy { it.name }
                        .orEmpty()
                    if (upImplibs.isNotEmpty()) {
                        upstreamWindowsImplibs.addAll(upImplibs)
                    } else if (upGroupLibs.isNotEmpty()) {
                        upstreamWindowsImplibs.addAll(upGroupLibs)
                    } else {
                        upstreamWindowsImplibs.add(upSharedLib)
                    }
                }
                val upFacadesDir = File(upDir, "facades")
                upFacadesDir.listFiles()?.filter { it.isDirectory }?.forEach { metaDir ->
                    val uniqueNameFile = File(metaDir, "unique_name")
                    if (!uniqueNameFile.isFile) return@forEach
                    val uniqueName = uniqueNameFile.readText(Charsets.UTF_8).trim()
                    val cacheStem = KNodeNativeSharedLibraryCatalog.cacheStem(uniqueName)
                    val stageFacade = File(stageAFacadesRoot, "$cacheStem-cache")
                    val binDir = File(stageFacade, "bin")
                    binDir.mkdirs()
                    KNodeNativeLinkerSupport.copyFacadeSupportToCacheDir(metaDir, stageFacade)
                    if (KNodeNativeLinkerSupport.isStaticPlatformCacheKlib(uniqueName, konanTarget)) {
                        val staticName = "lib$cacheStem-cache.a"
                        val staticArchive = File(metaDir, staticName)
                        if (!staticArchive.isFile) {
                            throw GradleException(
                                "Expected upstream static platform archive ${staticArchive.absolutePath} is missing"
                            )
                        }
                        KNodeNativeLinkerSupport.linkOrCopyArtifact(staticArchive, File(binDir, staticName))
                        upstreamPlatformStaticArchives.add(staticArchive)
                    } else {
                        val artifactName = KNodeNativeSharedLibraryCatalog.cacheArtifactFileName(
                            uniqueName,
                            konanTarget
                        )
                        KNodeNativeLinkerSupport.linkOrCopyArtifact(upSharedLib, File(binDir, artifactName))
                    }
                    builtKlibStageAFacades[uniqueName] = stageFacade
                }
            }

            val groupObjectFiles = mutableListOf<File>()
            val groupStaticArchives = mutableListOf<File>()
            var weakExportsDefFile: File? = null
            val isWindows = KNodeNativeSharedLibraryCatalog.isWindowsKonanTarget(konanTarget)
            val isLinux = KNodeNativeSharedLibraryCatalog.isLinuxKonanTarget(konanTarget)
            val isMac = KNodeNativeSharedLibraryCatalog.isMacOsKonanTarget(konanTarget)
            val dependenciesDir = File(konanDataDir, "dependencies")
            val llvmHomeDir = KNodeNativeLinkerSupport.resolveLlvmHomeDir(konanProps, dependenciesDir, hostKonan)
            val klibsCacheRoot = File(cacheRoot, "klibs")
            klibsCacheRoot.mkdirs()

            for ((klibIdx, info) in groupInfos.withIndex()) {
                val sanitizedKlibName = KNodeNativeLinkerSupport.sanitizeFacadeDirName(info.uniqueName)
                val cacheStem = KNodeNativeSharedLibraryCatalog.cacheStem(info.uniqueName)
                val klibStageAFp = klibStageAFingerprints.getValue(info.uniqueName)
                val persistentKlibDir = File(klibsCacheRoot, "$sanitizedKlibName-$klibStageAFp")
                val klibCompleteMarker = File(persistentKlibDir, ".complete")
                val cacheDirName = "$cacheStem-cache"
                val isStaticPlatform = KNodeNativeLinkerSupport.isStaticPlatformCacheKlib(info.uniqueName, konanTarget)
                val useStaticStageA = isStaticPlatform || isWindows
                val stageAArtifactName = if (useStaticStageA) {
                    "lib$cacheStem-cache.a"
                } else {
                    KNodeNativeSharedLibraryCatalog.cacheArtifactFileName(info.uniqueName, konanTarget)
                }
                val fallbackStageAArtifactName = KNodeNativeSharedLibraryCatalog.cacheArtifactFileName(
                    info.uniqueName,
                    konanTarget
                )

                if (!klibCompleteMarker.isFile) {
                    val klibStagingDir =
                        File(klibsCacheRoot, "${persistentKlibDir.name}.tmp.${ProcessHandle.current().pid()}")
                    KNodeNativeLinkerSupport.cleanDirectory(klibStagingDir)
                    try {
                        val objTmpDir = File(klibStagingDir, "workObjs")
                        val localStageADir = File(klibStagingDir, "stageAWork")
                        val stagedObjectsOut = File(klibStagingDir, "objects")
                        val stagedFacadeOut = File(klibStagingDir, "facade")
                        val stagedBinOut = File(klibStagingDir, "stageABin")
                        objTmpDir.mkdirs()
                        localStageADir.mkdirs()
                        stagedObjectsOut.mkdirs()
                        stagedFacadeOut.mkdirs()
                        stagedBinOut.mkdirs()

                        val transitiveDeps = collectTransitiveCachedDependencies(
                            rootKlib = info,
                            klibByUniqueName = klibByUniqueName,
                            availableFacades = builtKlibStageAFacades
                        )

                        val konancArgs = buildList {
                            add("-produce")
                            add(if (useStaticStageA) "static_cache" else "dynamic_cache")
                            add("-target")
                            add(konanTarget)
                            add("-Xadd-cache=${info.klibFile.absolutePath}")
                            add("-Xcache-directory=${localStageADir.absolutePath}")
                            if (builtKlibStageAFacades.isNotEmpty()) {
                                add("-Xcache-directory=${stageAFacadesRoot.absolutePath}")
                            }
                            add("-Xtemporary-files-dir=${objTmpDir.absolutePath}")
                            add(
                                "-Xoverride-konan-properties=${
                                    shim.buildKonanOverrideArg(
                                        hostKonan = hostKonan,
                                        targetKonan = konanTarget,
                                        includeLinuxLinkerOverride = info.uniqueName != "stdlib"
                                    )
                                }"
                            )
                            if (debuggable) {
                                add("-g")
                            }
                            if (optimized) {
                                add("-opt")
                                add("-Xbinary=enableReleaseBinaryCache=true")
                            }
                            for (dep in transitiveDeps) {
                                if (dep.uniqueName != "stdlib" &&
                                    !KNodeNativeSharedLibraryCatalog.isPlatformKlibUniqueName(dep.uniqueName)
                                ) {
                                    add("-l")
                                    add(dep.klibFile.absolutePath)
                                }
                            }
                            if (isWindows && !useStaticStageA) {
                                add("-linker-option")
                                add("-Wl,--export-all-symbols")
                                add("-linker-option")
                                add("-Wl,--allow-multiple-definition")
                                add("-linker-option")
                                add("-Wl,--gc-sections")
                                for (winLib in KNodeNativeLinkerSupport.mergedWindowsSystemLibs(extraWindowsSystemLibs)) {
                                    add("-linker-option")
                                    add("-l$winLib")
                                }
                                val klibOpts = KNodeNativeLinkerSupport.collectGroupAndPlatformLinkerOpts(
                                    groupKlibs = listOf(info),
                                    konanHomeDir = konanHomeDir,
                                    konanTarget = konanTarget
                                )
                                for (opt in klibOpts) {
                                    add("-linker-option")
                                    add(opt)
                                }
                            } else if (isMac && !useStaticStageA) {
                                val klibOpts = KNodeNativeLinkerSupport.normalizeDirectLdOptions(
                                    KNodeNativeLinkerSupport.collectGroupAndPlatformLinkerOpts(
                                        groupKlibs = listOf(info),
                                        konanHomeDir = konanHomeDir,
                                        konanTarget = konanTarget
                                    ),
                                    isMac = true
                                )
                                for (opt in klibOpts) {
                                    add("-linker-option")
                                    add(opt)
                                }
                            }
                        }

                        shim.runKonanc(
                            konanHomeDir = konanHomeDir,
                            shimJar = shimJar,
                            konanDataDir = konanDataDir,
                            args = konancArgs
                        )

                        File(stagedFacadeOut, "unique_name").writeText(info.uniqueName, Charsets.UTF_8)

                        val monolithicOutDir = File(localStageADir, cacheDirName)
                        val srcMetadata = File(monolithicOutDir, "metadata.properties")
                        val srcBitcodeDeps = File(monolithicOutDir, "bin/bitcode_deps")
                        if (!srcMetadata.isFile || !srcBitcodeDeps.isFile) {
                            throw GradleException(
                                "Expected Stage A facade files missing in ${monolithicOutDir.absolutePath} " +
                                    "(available entries: ${monolithicOutDir.list()?.joinToString()})"
                            )
                        }
                        srcMetadata.copyTo(File(stagedFacadeOut, "metadata.properties"), overwrite = true)
                        srcBitcodeDeps.copyTo(File(stagedFacadeOut, "bitcode_deps"), overwrite = true)
                        val srcIrDir = File(monolithicOutDir, "ir")
                        if (srcIrDir.isDirectory) {
                            KNodeNativeLinkerSupport.copyIrDirectory(srcIrDir, File(stagedFacadeOut, "ir"))
                        }

                        val klibObjs = objTmpDir.walkTopDown()
                            .filter { it.isFile && it.extension == "o" }
                            .sortedBy { it.absolutePath }
                            .toList()
                        if (klibObjs.isEmpty()) {
                            throw GradleException(
                                "No object files produced in ${objTmpDir.absolutePath} for klib '${info.uniqueName}'"
                            )
                        }

                        val stageAArtifact = File(monolithicOutDir, "bin/$stageAArtifactName")
                        val cachedStageABin = File(stagedBinOut, stageAArtifactName)
                        if (isWindows && info.uniqueName == "stdlib") {
                            val defFile = File(klibStagingDir, "weak_exports.def")
                            val weakCount = KNodeNativeLinkerSupport.writeWindowsWeakExportsDef(klibObjs, defFile)
                            if (weakCount > 0) {
                                val stageAStdlibImplib = File(klibStagingDir, "stdlib-stageA.dll.a")
                                val probeStdlibDll = File(klibStagingDir, "stdlib-stageA-probe.dll")
                                KNodeNativeLinkerSupport.linkWindowsSharedLibrary(
                                    llvmHomeDir = llvmHomeDir,
                                    dependenciesDir = dependenciesDir,
                                    konanProps = konanProps,
                                    konanTarget = konanTarget,
                                    objectFiles = klibObjs,
                                    staticArchives = emptyList(),
                                    platformStaticArchives = emptyList(),
                                    upstreamLibraries = emptyList(),
                                    extraLinkerOpts = emptyList(),
                                    forcedExportSymbols = emptyList(),
                                    weakExportsDefFile = defFile,
                                    outDll = probeStdlibDll,
                                    outImplib = stageAStdlibImplib,
                                    strip = !debuggable,
                                    extraWindowsSystemLibs = extraWindowsSystemLibs
                                )
                                if (probeStdlibDll.exists()) {
                                    probeStdlibDll.delete()
                                }
                            }
                            if (stageAArtifact.isFile) {
                                stageAArtifact.copyTo(cachedStageABin, overwrite = true)
                            }
                        } else if (stageAArtifact.isFile) {
                            if (isWindows && isStaticPlatform) {
                                val probeUpstreamLibs = buildList {
                                    addAll(upstreamWindowsImplibs)
                                    File(weakExportsDir, "stdlib-stageA.dll.a")
                                        .takeIf { it.isFile }
                                        ?.let { add(it) }
                                }.distinct()
                                val builtPlatArchives = builtKlibStageAFacades.values
                                    .flatMap { facadeDir ->
                                        File(facadeDir, "bin")
                                            .listFiles()
                                            ?.filter { it.isFile && it.extension == "a" }
                                            .orEmpty()
                                    }
                                    .distinctBy { it.name }
                                val klibOpts = KNodeNativeLinkerSupport.collectGroupAndPlatformLinkerOpts(
                                    groupKlibs = listOf(info),
                                    konanHomeDir = konanHomeDir,
                                    konanTarget = konanTarget
                                )
                                val stubObj = KNodeNativeLinkerSupport.buildWindowsPlatformDeadIntrinsicStubObject(
                                    llvmHomeDir = llvmHomeDir,
                                    dependenciesDir = dependenciesDir,
                                    konanProps = konanProps,
                                    konanTarget = konanTarget,
                                    objectFiles = klibObjs,
                                    alreadyBuiltPlatformArchives = builtPlatArchives,
                                    upstreamLibs = probeUpstreamLibs,
                                    klibOpts = klibOpts,
                                    workDir = objTmpDir,
                                    extraWindowsSystemLibs = extraWindowsSystemLibs,
                                    partitioner = partitioner
                                )
                                partitioner.partitionObjectsIntoArchive(
                                    objectFiles = klibObjs + listOfNotNull(stubObj),
                                    llvmArExecutable = KNodeNativeLinkerSupport.resolveLlvmTool(llvmHomeDir, "llvm-ar"),
                                    targetArchive = cachedStageABin
                                )
                            } else {
                                stageAArtifact.copyTo(cachedStageABin, overwrite = true)
                                if (!isWindows && !isStaticPlatform) {
                                    cachedStageABin.setExecutable(true, false)
                                }
                            }
                        } else if (isStaticPlatform) {
                            throw GradleException(
                                "Expected Stage A static platform archive missing at ${stageAArtifact.absolutePath}"
                            )
                        }

                        if (!isStaticPlatform) {
                            klibObjs.forEachIndexed { oIdx, objFile ->
                                val paddedIdx = oIdx.toString().padStart(4, '0')
                                objFile.copyTo(
                                    File(stagedObjectsOut, "${paddedIdx}_${objFile.name}"),
                                    overwrite = true
                                )
                            }
                        }

                        KNodeSymlinkPreservingCopy.deletePathNoFollow(objTmpDir.toPath())
                        KNodeSymlinkPreservingCopy.deletePathNoFollow(localStageADir.toPath())
                        File(klibStagingDir, ".complete").writeText("ok\n", Charsets.UTF_8)
                        KNodeSymlinkPreservingCopy.deletePathNoFollow(persistentKlibDir.toPath())
                        Files.move(
                            klibStagingDir.toPath(),
                            persistentKlibDir.toPath(),
                            StandardCopyOption.REPLACE_EXISTING
                        )
                    } finally {
                        KNodeSymlinkPreservingCopy.deletePathNoFollow(klibStagingDir.toPath())
                    }
                }

                val klibMetaDir = File(facadesMetaDir, sanitizedKlibName)
                klibMetaDir.mkdirs()
                val cachedKlibFacadeDir = File(persistentKlibDir, "facade")
                File(cachedKlibFacadeDir, "unique_name").copyTo(File(klibMetaDir, "unique_name"), overwrite = true)
                File(cachedKlibFacadeDir, "metadata.properties").copyTo(
                    File(klibMetaDir, "metadata.properties"),
                    overwrite = true
                )
                File(cachedKlibFacadeDir, "bitcode_deps").copyTo(File(klibMetaDir, "bitcode_deps"), overwrite = true)
                val cachedKlibIr = File(cachedKlibFacadeDir, "ir")
                if (cachedKlibIr.isDirectory) {
                    KNodeNativeLinkerSupport.copyIrDirectory(cachedKlibIr, File(klibMetaDir, "ir"))
                }

                val stageABinPrimary = File(persistentKlibDir, "stageABin/$stageAArtifactName")
                val stageABin = if (stageABinPrimary.isFile) {
                    stageABinPrimary
                } else {
                    File(persistentKlibDir, "stageABin/$fallbackStageAArtifactName")
                }
                if (isStaticPlatform) {
                    if (!stageABin.isFile) {
                        throw GradleException(
                            "Expected cached Stage A static platform archive missing at ${stageABin.absolutePath}"
                        )
                    }
                    val metaStaticArchive = File(klibMetaDir, stageAArtifactName)
                    stageABin.copyTo(metaStaticArchive, overwrite = true)
                    groupPlatformStaticArchives.add(metaStaticArchive)
                } else {
                    val cachedKlibObjs = File(persistentKlibDir, "objects")
                        .listFiles()
                        ?.filter { it.isFile && it.extension == "o" }
                        ?.sortedBy { it.name }
                        .orEmpty()
                    if (cachedKlibObjs.isEmpty()) {
                        throw GradleException(
                            "No cached Stage A object files found in ${persistentKlibDir.absolutePath}/objects"
                        )
                    }
                    groupObjectFiles.addAll(cachedKlibObjs)
                }

                val cachedWeakDef = File(persistentKlibDir, "weak_exports.def")
                if (isWindows && info.uniqueName == "stdlib") {
                    if (cachedWeakDef.isFile) {
                        weakExportsDefFile = cachedWeakDef
                    }
                    val cachedStdlibImplib = File(persistentKlibDir, "stdlib-stageA.dll.a")
                    if (cachedStdlibImplib.isFile) {
                        cachedStdlibImplib.copyTo(File(weakExportsDir, "stdlib-stageA.dll.a"), overwrite = true)
                    }
                }

                val inGroupFacade = File(stageAFacadesRoot, cacheDirName)
                val inGroupBin = File(inGroupFacade, "bin")
                inGroupBin.mkdirs()
                KNodeNativeLinkerSupport.copyFacadeSupportToCacheDir(klibMetaDir, inGroupFacade)
                if (stageABin.isFile) {
                    KNodeNativeLinkerSupport.linkOrCopyArtifact(stageABin, File(inGroupBin, stageABin.name))
                }
                builtKlibStageAFacades[info.uniqueName] = inGroupFacade

                val extractedFromKlib = KNodeNativeLinkerSupport.extractBundledKlibNativeBinaries(
                    klibFile = info.klibFile,
                    konanTarget = konanTarget,
                    destDir = File(extractedNativeDir, "${klibIdx}_${sanitizedKlibName}")
                )
                for (nat in extractedFromKlib) {
                    if (nat.extension.equals("o", ignoreCase = true)) {
                        groupObjectFiles.add(nat)
                    } else {
                        groupStaticArchives.add(nat)
                    }
                }
            }

            // Stage B: link combined group shared library.
            val demandPlatformArchives = (upstreamPlatformStaticArchives + groupPlatformStaticArchives)
                .distinctBy { it.name }
                .reversed()
            val groupLinkerOpts = KNodeNativeLinkerSupport.collectGroupAndPlatformLinkerOpts(
                groupKlibs = groupInfos,
                konanHomeDir = konanHomeDir,
                konanTarget = konanTarget
            )
            val bridgeObj = KNodeNativeLinkerSupport.buildForcedExportBridgeObject(
                llvmHomeDir = llvmHomeDir,
                konanTarget = konanTarget,
                objectFiles = groupObjectFiles,
                forcedExportSymbols = forcedExportSymbols,
                workDir = stagingDir
            )
            val linkObjectFiles = if (bridgeObj != null) {
                groupObjectFiles + bridgeObj
            } else {
                groupObjectFiles
            }
            val outSharedLib = File(libDir, plan.sharedLibraryFileName)
            when {
                isMac -> {
                    KNodeNativeLinkerSupport.linkMacOsSharedLibrary(
                        konanProps = konanProps,
                        konanTarget = konanTarget,
                        objectFiles = linkObjectFiles,
                        staticArchives = groupStaticArchives,
                        upstreamDylibs = upstreamSharedLibs,
                        extraLinkerOpts = groupLinkerOpts,
                        forcedExportSymbols = forcedExportSymbols,
                        installName = "@rpath/${plan.sharedLibraryFileName}",
                        outDylib = outSharedLib,
                        strip = !debuggable,
                        workDir = stagingDir
                    )
                }
                isLinux -> {
                    KNodeNativeLinkerSupport.linkLinuxSharedLibrary(
                        llvmHomeDir = llvmHomeDir,
                        dependenciesDir = dependenciesDir,
                        konanProps = konanProps,
                        konanTarget = konanTarget,
                        groupId = plan.stem,
                        soName = plan.sharedLibraryFileName,
                        objectFiles = linkObjectFiles,
                        staticArchives = groupStaticArchives,
                        platformStaticArchives = demandPlatformArchives,
                        upstreamSos = upstreamSharedLibs,
                        extraLinkerOpts = groupLinkerOpts,
                        forcedExportSymbols = forcedExportSymbols,
                        outSo = outSharedLib,
                        strip = !debuggable
                    )
                }
                isWindows -> {
                    KNodeNativeLinkerSupport.linkWindowsSharedLibraryOrShards(
                        llvmHomeDir = llvmHomeDir,
                        dependenciesDir = dependenciesDir,
                        konanProps = konanProps,
                        konanTarget = konanTarget,
                        groupId = plan.stem,
                        objectFiles = linkObjectFiles,
                        staticArchives = groupStaticArchives,
                        platformStaticArchives = demandPlatformArchives,
                        upstreamLibraries = upstreamWindowsImplibs,
                        extraLinkerOpts = groupLinkerOpts,
                        forcedExportSymbols = forcedExportSymbols,
                        weakExportsDefFile = weakExportsDefFile,
                        libDir = libDir,
                        implibDir = implibDir,
                        strip = !debuggable,
                        workDir = stagingDir,
                        partitioner = partitioner,
                        extraWindowsSystemLibs = extraWindowsSystemLibs
                    )
                }
            }

            File(stagingDir, ".complete").writeText("ok\n", Charsets.UTF_8)
            KNodeSymlinkPreservingCopy.deletePathNoFollow(persistentGroupDir.toPath())
            Files.move(stagingDir.toPath(), persistentGroupDir.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            KNodeSymlinkPreservingCopy.deletePathNoFollow(stagingDir.toPath())
        }
    }

    private fun computeTransitiveUpstreams(
        plans: List<KNodeSharedLibraryPlan>,
        planByStem: Map<String, KNodeSharedLibraryPlan>,
        planIndex: Map<String, Int>
    ): Map<String, List<String>> {
        val result = LinkedHashMap<String, List<String>>()
        for (plan in plans) {
            val transitive = linkedSetOf<String>()
            fun visit(stem: String) {
                val p = planByStem[stem] ?: return
                for (dep in p.dependencyStems) {
                    if (dep in planByStem && transitive.add(dep)) {
                        visit(dep)
                    }
                }
            }
            visit(plan.stem)
            result[plan.stem] = transitive.sortedBy { planIndex[it] ?: Int.MAX_VALUE }
        }
        return result
    }

    private fun collectTransitiveCachedDependencies(
        rootKlib: KNodeKlibManifestInfo,
        klibByUniqueName: Map<String, KNodeKlibManifestInfo>,
        availableFacades: Map<String, *>
    ): List<KNodeKlibManifestInfo> {
        val visited = linkedSetOf<String>()
        val result = mutableListOf<KNodeKlibManifestInfo>()

        fun dfs(info: KNodeKlibManifestInfo) {
            for (depName in info.depends) {
                if (depName == info.uniqueName || !visited.add(depName)) continue
                val depInfo = klibByUniqueName[depName] ?: continue
                if (!availableFacades.containsKey(depName)) continue
                dfs(depInfo)
                result.add(depInfo)
            }
        }
        dfs(rootKlib)
        return result
    }

    /**
     * Stages built shared libraries into each configured executable/test destination directory without
     * copying static/import libraries (`.dll.a`) alongside executables.
     */
    open fun syncStagedSharedLibraries(
        plans: List<KNodeSharedLibraryPlan>,
        sourceDir: File,
        destPaths: List<String>,
        isWin: Boolean,
        isMac: Boolean
    ) {
        val activeStems = plans.filter { it.stageBesideExecutable }
            .map { it.stem.lowercase(Locale.ROOT) }
            .toSet()
        val activeExactNames = plans.filter { it.stageBesideExecutable }
            .map { it.sharedLibraryFileName.lowercase(Locale.ROOT) }
            .toSet()

        fun isActiveSharedLibFile(name: String): Boolean {
            val lower = name.lowercase(Locale.ROOT)
            if (lower in activeExactNames) return true
            if (isWin && lower.endsWith(".dll")) {
                val base = lower.removeSuffix(".dll")
                val pIdx = base.lastIndexOf("-p")
                if (pIdx > 0) {
                    val stemPart = base.substring(0, pIdx)
                    val suffixPart = base.substring(pIdx + 2)
                    if (stemPart in activeStems && suffixPart.isNotEmpty() && suffixPart.all { it.isDigit() }) {
                        return true
                    }
                }
            }
            return false
        }

        for (destPath in destPaths) {
            val destDir = File(destPath)
            destDir.mkdirs()

            destDir.listFiles()?.forEach { existing ->
                val ep = existing.toPath()
                if ((Files.isSymbolicLink(ep) || Files.isRegularFile(ep, LinkOption.NOFOLLOW_LINKS)) &&
                    (existing.name.lowercase(Locale.ROOT).endsWith(".dll.a") ||
                        ((isManagedSharedLibraryFileName(existing.name) ||
                            plans.any { isManagedLibraryForPlan(existing.name, it) }) &&
                            !isActiveSharedLibFile(existing.name)))
                ) {
                    KNodeSymlinkPreservingCopy.deletePathNoFollow(ep)
                }
            }

            sourceDir.listFiles()
                ?.filter { file ->
                    val p = file.toPath()
                    (Files.isSymbolicLink(p) || Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) &&
                        isActiveSharedLibFile(file.name)
                }
                ?.sortedBy { it.name }
                ?.forEach { src ->
                    val dst = File(destDir, src.name)
                    KNodeSymlinkPreservingCopy.copyEntryPreservingSymlinks(
                        src = src,
                        dst = dst,
                        sourceRoot = sourceDir,
                        setExecutableOnBinaries = !isWin
                    )
                    if (isMac && !Files.isSymbolicLink(dst.toPath())) {
                        signMacBinary(dst)
                    }
                }
        }
    }

    protected open fun isManagedLibraryForPlan(
        fileName: String,
        plan: KNodeSharedLibraryPlan
    ): Boolean {
        if (isManagedSharedLibraryFileName(fileName)) return true
        val lower = fileName.lowercase(Locale.ROOT)
        val exactLower = plan.sharedLibraryFileName.lowercase(Locale.ROOT)
        if (lower == exactLower || lower == "lib$exactLower") return true
        val stemLower = plan.stem.lowercase(Locale.ROOT)
        val isPartPrefix = lower.startsWith("$stemLower-p") || lower.startsWith("lib$stemLower-p")
        if (isPartPrefix && (lower.endsWith(".dll") || lower.endsWith(".so") || lower.endsWith(".dylib"))) {
            val partSuffix = lower.substringAfterLast("-p").substringBefore('.')
            if (partSuffix.isNotEmpty() && partSuffix.all { it.isDigit() }) {
                return true
            }
        }
        return false
    }

    protected open fun resolveKonanHomeDirectory(): File {
        val explicit = konanHomePath.orNull?.trim().orEmpty()
        if (explicit.isNotEmpty()) {
            val dir = File(explicit)
            if (!dir.isDirectory) {
                throw GradleException("Configured konanHomePath does not exist: ${dir.absolutePath}")
            }
            return dir
        }
        val sysProp = System.getProperty("konan.home")?.trim().orEmpty()
        if (sysProp.isNotEmpty()) {
            val dir = File(sysProp)
            if (dir.isDirectory) return dir
        }
        val userHomeKonan = File(System.getProperty("user.home"), ".konan")
        val found = userHomeKonan.listFiles { f ->
            f.isDirectory && f.name.startsWith("kotlin-native-prebuilt-")
        }?.maxByOrNull { it.name }
        return found
            ?: throw GradleException(
                "Unable to locate Kotlin/Native Konan home directory. Configure konanHomePath or KONAN_DATA_DIR."
            )
    }

    companion object {
        private const val CACHE_SCHEMA_VERSION = "v2"
        const val EXTRA_LINK_LIB_MARKER = "@EXTRA_LINK_LIB"
        private val IN_PROCESS_CACHE_LOCK = Any()
        private val MANAGED_SHARED_LIB_REGEX = Regex(
            "^(lib)?(klib|knode)([.-][^.]*)?\\.(dylib|so|dll)$",
            RegexOption.IGNORE_CASE
        )

        val WINDOWS_SYSTEM_LIBS: List<String> = KNodeNativeLinkerSupport.WINDOWS_SYSTEM_LIBS

        fun isManagedSharedLibraryFileName(name: String): Boolean =
            MANAGED_SHARED_LIB_REGEX.matches(name)

        fun signMacBinary(file: File, identifier: String? = null) =
            KNodeNativeLinkerSupport.signMacBinary(file, identifier)
    }
}
