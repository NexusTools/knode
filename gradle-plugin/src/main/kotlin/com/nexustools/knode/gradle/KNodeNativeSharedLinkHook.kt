package com.nexustools.knode.gradle

import org.gradle.api.Action
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.attributes.Attribute
import org.gradle.api.attributes.AttributeContainer
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.TaskProvider
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.mpp.DisableCacheInKotlinVersion
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeCacheApi
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinNativeLink
import org.jetbrains.kotlin.gradle.utils.NativeCompilerDownloader
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.Locale

/**
 * Hooks desktop Kotlin/Native `EXECUTABLE` and `TEST` [KotlinNativeLink] tasks to build KNode modular
 * shared libraries via [KNodeBuildNativeSharedLibsTask], inject `-Xcached-library` flags for directly
 * linked groups, invoke patched `konanc`, and stage shared libraries (without `.dll.a`) beside the
 * output binary.
 */
internal class KNodeNativeSharedLinkHook {
    @OptIn(KotlinNativeCacheApi::class)
    fun configureProject(
        project: Project,
        extension: KNodeExtension,
        configurator: KNodeMultiplatformConfigurator
    ) {
        val projectExtras = project.extensions.extraProperties
        if (projectExtras.has(EXTRA_LINKING_REGISTERED)) return
        projectExtras.set(EXTRA_LINKING_REGISTERED, true)

        val kmp = project.extensions.findByType(KotlinMultiplatformExtension::class.java) ?: return
        val gradleUserHomePathValue = project.gradle.gradleUserHomeDir.absolutePath
        val buildDirProp = project.layout.buildDirectory

        val konanHomeDefault = NativeCompilerDownloader(project).compilerDirectory.absolutePath
        val konanDataDirDefault = System.getenv("KONAN_DATA_DIR")?.takeIf { it.isNotBlank() }
            ?: File(System.getProperty("user.home"), ".konan").absolutePath
        val resolvedKonanHomeProvider = project.providers.gradleProperty("kotlin.native.home")
            .orElse(konanHomeDefault)
        val resolvedKonanDataDirProvider = project.providers.gradleProperty("konan.data.dir")
            .orElse(konanDataDirDefault)

        kmp.targets.withType(KotlinNativeTarget::class.java).configureEach {
            val nativeTarget = this
            val targetName = nativeTarget.konanTarget.name
            if (!KNodeNativeSharedLibraryCatalog.isNativeDesktopKonanTarget(targetName)) {
                return@configureEach
            }

            nativeTarget.binaries.configureEach {
                val binary = this
                val kindName = binary.outputKind.name
                if (kindName != "EXECUTABLE" && kindName != "TEST") {
                    return@configureEach
                }

                binary.disableNativeCache(
                    DisableCacheInKotlinVersion.`2_4_20`,
                    "KNode links core, desktop, module, extension, and jest klibs as modular native shared libraries",
                    null
                )

                val linkTaskName = binary.linkTaskName
                val linkTaskProvider = binary.linkTaskProvider
                val capLinkTaskName = linkTaskName.replaceFirstChar { it.uppercaseChar() }
                val sharedTaskName = "buildKNodeSharedLibsFor$capLinkTaskName"

                val lazyStagedModules = project.provider { extension.modules.lazyStagedSharedModules() }
                val isLazyProvider = project.provider { extension.modules.lazyLoadModules }
                val includedStemsProvider = project.provider {
                    if (extension.modules.lazyLoadModules) {
                        extension.modules.lazyStagedSharedModules().map { it.sharedLibStem }.toSet()
                    } else {
                        extension.modules.resolveEffectiveModules().map { it.sharedLibStem }.toSet()
                    }
                }

                val lazyModulesConfigProvider = if (extension.modules.lazyLoadModules) {
                    val cfgName = "knodeLazyNativeModulesFor$capLinkTaskName"
                    val compileCfgName = binary.compilation.compileDependencyConfigurationName
                    val compileCfg = project.configurations.getByName(compileCfgName)
                    val existingCfg = project.configurations.findByName(cfgName)
                    val cfg = existingCfg ?: project.configurations.create(cfgName).apply {
                        isCanBeConsumed = false
                        isCanBeResolved = true
                        compileCfg.attributes.keySet().forEach { key ->
                            copyAttribute(compileCfg.attributes, attributes, key)
                        }
                    }
                    if (existingCfg == null) {
                        for (mod in extension.modules.lazyStagedSharedModules()) {
                            project.dependencies.add(
                                cfgName,
                                configurator.resolveModuleDependency(project, mod.gradleProjectPath, extension.knodeVersion)
                            )
                        }
                    }
                    cfg
                } else {
                    null
                }

                val sharedLibsTask: TaskProvider<KNodeBuildNativeSharedLibsTask> =
                    if (project.tasks.findByName(sharedTaskName) != null) {
                        project.tasks.named(sharedTaskName, KNodeBuildNativeSharedLibsTask::class.java)
                    } else {
                        project.tasks.register(sharedTaskName, KNodeBuildNativeSharedLibsTask::class.java) {
                            group = KNodeGradlePlugin.TASK_GROUP
                            description = "Builds modular KNode shared libraries for $linkTaskName."
                            inputKlibs.from(binary.compilation.compileDependencyFiles)
                            if (lazyModulesConfigProvider != null) {
                                inputKlibs.from(lazyModulesConfigProvider)
                            }
                            konanTarget.set(targetName)
                            lazyLoadModules.set(isLazyProvider)
                            optimized.set(project.provider { binary.optimized })
                            debuggable.set(project.provider { binary.debuggable })
                            includedModuleStems.set(includedStemsProvider)
                            konanHomePath.set(resolvedKonanHomeProvider)
                            konanDataDirPath.set(resolvedKonanDataDirProvider)
                            gradleUserHomePath.set(gradleUserHomePathValue)
                            stagingDirectories.set(emptyList())
                            val shortLinkKey = KNodeNativeLinkerSupport
                                .sha256Hex(linkTaskName.toByteArray(Charsets.UTF_8))
                                .take(8)
                            outputSharedLibsDir.set(
                                buildDirProp.dir("kn/$shortLinkKey/l")
                            )
                            facadeCacheRootDir.set(
                                buildDirProp.dir("kn/$shortLinkKey/f")
                            )
                            cachedLibrariesManifestFile.set(
                                buildDirProp.file("kn/$shortLinkKey/m.txt")
                            )
                        }
                    }

                val sharedLibsDirProvider = sharedLibsTask.flatMap { it.outputSharedLibsDir }
                val manifestFileProvider = sharedLibsTask.flatMap { it.cachedLibrariesManifestFile }

                // Keep configuration cache / UP-TO-DATE happy if lazy modules list changes
                lazyStagedModules.hashCode()

                linkTaskProvider.configure {
                    val linkTask = this
                    val taskExtras = linkTask.extensions.extraProperties
                    if (taskExtras.has(EXTRA_TASK_CONFIGURED)) {
                        return@configure
                    }
                    taskExtras.set(EXTRA_TASK_CONFIGURED, true)

                    val konanHomeProvider = readKonanHomeProvider(linkTask)
                    val konanDataDirProvider = readKonanDataDirProvider(linkTask)

                    linkTask.dependsOn(sharedLibsTask)
                    linkTask.inputs.files(sharedLibsDirProvider)
                    linkTask.inputs.file(manifestFileProvider)

                    val isOptimized = linkTask.optimized
                    val outFileProvider = linkTask.outputFile
                    val destDirProvider = linkTask.destinationDirectory

                    linkTask.setActions(emptyList())
                    linkTask.doLast(
                        Action<Task> {
                            val resolvedTask = this as KotlinNativeLink
                            executeDynamicSharedLink(
                                linkTask = resolvedTask,
                                targetName = targetName,
                                isOptimized = isOptimized,
                                konanHomeDir = File(konanHomeProvider.get()),
                                konanDataDir = konanDataDirProvider.orNull?.takeIf { it.isNotBlank() }?.let { File(it) },
                                gradleUserHomePathValue = gradleUserHomePathValue,
                                sharedLibsDir = sharedLibsDirProvider.get().asFile,
                                manifestFile = manifestFileProvider.get().asFile,
                                outFile = outFileProvider.get(),
                                destDir = destDirProvider.get().asFile
                            )
                        }
                    )
                }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> copyAttribute(
        src: AttributeContainer,
        dst: AttributeContainer,
        key: Attribute<T>
    ) {
        val value = src.getAttribute(key)
        if (value != null) {
            dst.attribute(key, value)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun readKonanHomeProvider(linkTask: KotlinNativeLink): Provider<String> =
        linkTask.javaClass.getMethod("getKonanHome").invoke(linkTask) as Provider<String>

    private fun readKonanDataDirProvider(linkTask: KotlinNativeLink): Provider<String> {
        val raw = linkTask.javaClass.getMethod("getKonanDataDir").invoke(linkTask) as Provider<*>
        return raw.map { it.toString() }.orElse("")
    }

    private fun executeDynamicSharedLink(
        linkTask: KotlinNativeLink,
        targetName: String,
        isOptimized: Boolean,
        konanHomeDir: File,
        konanDataDir: File?,
        gradleUserHomePathValue: String,
        sharedLibsDir: File,
        manifestFile: File,
        outFile: File,
        destDir: File
    ) {
        val baseArgs = buildBaseCompilerArgs(linkTask)
        val externalArgs = readExternalDependencyBuildArgs(linkTask)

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

        if (manifestFile.isFile) {
            manifestFile.readLines(Charsets.UTF_8)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .forEach { line ->
                    val parts = line.split('\t', limit = 2)
                    if (parts.size == 2) {
                        filteredArgs.add("-Xcached-library=${parts[0]},${parts[1]}")
                    }
                }
        }

        val shim = KNodeKonanCompilerShim()
        val hostKonan = KNodeKonanCompilerShim.hostKonanTargetName()
        filteredArgs.add(
            "-Xoverride-konan-properties=${shim.buildKonanOverrideArg(hostKonan, targetName, includeLinuxLinkerOverride = true)}"
        )
        if (KNodeNativeSharedLibraryCatalog.isWindowsKonanTarget(targetName)) {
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
        }
        if (isOptimized) {
            filteredArgs.add("-Xbinary=enableReleaseBinaryCache=true")
        }

        outFile.parentFile?.mkdirs()
        destDir.mkdirs()
        if (outFile.exists()) {
            outFile.delete()
        }

        val shimDir = File(gradleUserHomePathValue, "caches/knode-native-shared/shims/${konanHomeDir.name}")
        val shimJar = shim.ensureShimJar(konanHomeDir, shimDir)
        shim.runKonanc(
            konanHomeDir = konanHomeDir,
            shimJar = shimJar,
            konanDataDir = konanDataDir,
            args = filteredArgs
        )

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

        val isMac = KNodeNativeSharedLibraryCatalog.isMacOsKonanTarget(targetName)
        val isWin = KNodeNativeSharedLibraryCatalog.isWindowsKonanTarget(targetName)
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

        if (isMac && outFile.isFile) {
            KNodeNativeLinkerSupport.signMacBinary(outFile)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun buildBaseCompilerArgs(linkTask: KotlinNativeLink): List<String> {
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

    private fun readExternalDependencyBuildArgs(linkTask: KotlinNativeLink): List<String> {
        val getter = linkTask.javaClass.methods.firstOrNull {
            it.name.startsWith("getExternalDependenciesBuildCompilerArgs") && it.parameterCount == 0
        } ?: return emptyList()
        val prop = try {
            getter.invoke(linkTask)
        } catch (_: Throwable) {
            null
        } ?: return emptyList()
        val orNullMethod = prop.javaClass.methods.firstOrNull {
            it.name == "getOrNull" && it.parameterCount == 0
        } ?: return emptyList()
        val raw = try {
            orNullMethod.invoke(prop) as? List<*>
        } catch (_: Throwable) {
            null
        } ?: return emptyList()
        return raw.mapNotNull { it?.toString() }
    }

    companion object {
        private const val EXTRA_LINKING_REGISTERED = "knodeNativeSharedLinkingRegistered"
        private const val EXTRA_TASK_CONFIGURED = "knodeNativeSharedTaskConfigured"
    }
}
