package com.nexustools.knode.gradle

import com.nexustools.knode.gradle.spi.KNodeExtensionBuildContext
import com.nexustools.knode.gradle.spi.KNodeExtensionContributorRegistry
import com.nexustools.knode.jest.gradle.KJestExecTask
import org.gradle.api.Action
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.attributes.Attribute
import org.gradle.api.attributes.AttributeContainer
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

/**
 * Hooks desktop Kotlin/Native `EXECUTABLE` [KotlinNativeLink] tasks (including `jestRunner` test
 * executables) to build KNode modular shared libraries via [KNodeBuildNativeSharedLibsTask],
 * inject `-Xcached-library` flags for directly linked groups, invoke patched `konanc`, stage
 * shared libraries (without `.dll.a`) beside the output binary, and attach native [KJestExecTask]s.
 */
internal class KNodeNativeSharedLinkHook {
    private val dynamicLinker = KNodeDynamicSharedLinker()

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
                if (kindName != "EXECUTABLE") {
                    return@configureEach
                }

                binary.disableNativeCache(
                    DisableCacheInKotlinVersion.`2_5_0`,
                    "KNode links core, desktop, module, extension, and jest klibs as modular native shared libraries",
                    null
                )

                val linkTaskName = binary.linkTaskName
                val linkTaskProvider = binary.linkTaskProvider
                val capLinkTaskName = linkTaskName.replaceFirstChar { it.uppercaseChar() }
                val sharedTaskName = "buildKNodeSharedLibsFor$capLinkTaskName"

                val lazyStagedModules = project.provider { extension.modules.lazyStagedSharedModules() }
                val extraWinLibsProvider = project.provider {
                    if (!KNodeNativeSharedLibraryCatalog.isWindowsKonanTarget(targetName)) {
                        emptyList()
                    } else {
                        val spiContext = KNodeExtensionBuildContext(
                            projectRootDir = project.projectDir,
                            projectName = project.name,
                            appId = extension.app.appId,
                            appName = extension.app.appName,
                            appVersion = extension.app.appVersion,
                            baseName = extension.app.baseName,
                            generatedPackageName = extension.app.resolveGeneratedPackageName(),
                            enabledExtensionModulePaths = extension.extensions.enabledExtensionModulePaths(),
                            customExtensionModulePaths = extension.extensions.customModulePaths,
                            enabledTargetScopes = extension.backends.enabledTargetScopes().toSet(),
                            extensionOptions = extension.extensions.extensionOptions
                        )
                        KNodeExtensionContributorRegistry.activeContributors(spiContext)
                            .mapNotNull { it.contributeDesktop(KNodeTargetScope.WINDOWS, spiContext) }
                            .flatMap { it.windowsSystemLibs }
                            .distinct()
                    }
                }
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
                            extraWindowsSystemLibs.set(extraWinLibsProvider)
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

                linkTaskProvider.configure {
                    val linkTask = this
                    val taskExtras = linkTask.extensions.extraProperties
                    if (taskExtras.has(EXTRA_TASK_CONFIGURED)) {
                        return@configure
                    }
                    taskExtras.set(EXTRA_TASK_CONFIGURED, true)

                    val konanHomeProvider = dynamicLinker.readKonanHomeProvider(linkTask, resolvedKonanHomeProvider)
                    val konanDataDirProvider = dynamicLinker.readKonanDataDirProvider(linkTask, resolvedKonanDataDirProvider)

                    linkTask.dependsOn(sharedLibsTask)
                    linkTask.inputs.files(sharedLibsDirProvider)
                    linkTask.inputs.file(manifestFileProvider)
                    linkTask.inputs.property(
                        "knodeLazyStagedModules",
                        lazyStagedModules.map { mods -> mods.map { it.sharedLibStem }.sorted() }
                    )

                    val isOptimized = linkTask.optimized
                    val outFileProvider = linkTask.outputFile
                    val destDirProvider = linkTask.destinationDirectory

                    linkTask.setActions(emptyList())
                    linkTask.doLast(
                        Action<Task> {
                            val resolvedTask = this as KotlinNativeLink
                            dynamicLinker.executeDynamicSharedLink(
                                linkTask = resolvedTask,
                                targetName = targetName,
                                isOptimized = isOptimized,
                                konanHomeDir = File(konanHomeProvider.get()),
                                konanDataDir = konanDataDirProvider.orNull?.takeIf { it.isNotBlank() }?.let { File(it) },
                                gradleUserHomePathValue = gradleUserHomePathValue,
                                sharedLibsDir = sharedLibsDirProvider.get().asFile,
                                manifestFile = manifestFileProvider.get().asFile,
                                outFile = outFileProvider.get(),
                                destDir = destDirProvider.get().asFile,
                                stageSharedLibraries = true,
                                extraWindowsSystemLibs = extraWinLibsProvider.get()
                            )
                        }
                    )
                }
            }
        }

        project.tasks.withType(KJestExecTask::class.java).configureEach {
            if (executionMode.orNull == KJestExecTask.MODE_NATIVE) {
                val execTask = this
                val targetBinProvider = execTask.executableFile
                execTask.doFirst {
                    val binFile = targetBinProvider.orNull?.asFile ?: return@doFirst
                    val destDir = binFile.parentFile ?: return@doFirst
                    val targetSub = destDir.parentFile?.name ?: return@doFirst
                    val sharedLibsOut = buildDirProp.dir("knode/sharedLibs/$targetSub").get().asFile
                    if (sharedLibsOut.isDirectory) {
                        val isMac = KNodeNativeSharedLibraryCatalog.isMacOsKonanTarget(targetSub)
                        val isWin = KNodeNativeSharedLibraryCatalog.isWindowsKonanTarget(targetSub)
                        sharedLibsOut.listFiles()
                            ?.filter {
                                val p = it.toPath()
                                (Files.isSymbolicLink(p) || Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) &&
                                    KNodeBuildNativeSharedLibsTask.isManagedSharedLibraryFileName(it.name)
                            }
                            ?.forEach { src ->
                                val dst = File(destDir, src.name)
                                if (!dst.exists()) {
                                    KNodeSymlinkPreservingCopy.copyEntryPreservingSymlinks(
                                        src = src,
                                        dst = dst,
                                        sourceRoot = sharedLibsOut,
                                        setExecutableOnBinaries = !isWin
                                    )
                                    if (isMac && !Files.isSymbolicLink(dst.toPath())) {
                                        KNodeNativeLinkerSupport.signMacBinary(dst)
                                    }
                                }
                            }
                    }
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

    companion object {
        private const val EXTRA_LINKING_REGISTERED = "knodeNativeSharedLinkingRegistered"
        private const val EXTRA_TASK_CONFIGURED = "knodeNativeSharedTaskConfigured"
    }
}
