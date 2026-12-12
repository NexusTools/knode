package com.nexustools.knode.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Task
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import org.jetbrains.kotlin.gradle.tasks.KotlinNativeLink
import org.jetbrains.kotlin.gradle.utils.NativeCompilerDownloader
import java.io.File

/**
 * Links an external project's native executable ([sourceLinkTaskPath], read lazily without mutating
 * the source project) against a consumer's deduplicated modular shared libraries produced by
 * [sharedLibsTask] into [outputExecutable].
 */
@DisableCachingByDefault(
    because = "Links against cross-project Kotlin/Native compiler caches and shared libraries"
)
abstract class KNodeExternalExecutableLinkTask : DefaultTask() {
    @get:Input
    abstract val sourceLinkTaskPath: Property<String>

    @get:Internal
    abstract val sharedLibsTask: Property<KNodeBuildNativeSharedLibsTask>

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sharedLibsDir: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val cachedLibrariesManifestFile: RegularFileProperty

    @get:InputDirectory
    @get:Optional
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val facadeCacheRootDir: DirectoryProperty

    @get:InputFiles
    @get:Classpath
    abstract val sourceKlibInputs: ConfigurableFileCollection

    @get:Input
    abstract val konanTarget: Property<String>

    @get:Input
    abstract val optimized: Property<Boolean>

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
    abstract val rpaths: ListProperty<String>

    @get:Input
    abstract val stageSharedLibraries: Property<Boolean>

    @get:OutputFile
    abstract val outputExecutable: RegularFileProperty

    init {
        sharedLibsDir.convention(sharedLibsTask.flatMap { it.outputSharedLibsDir })
        cachedLibrariesManifestFile.convention(sharedLibsTask.flatMap { it.cachedLibrariesManifestFile })
        facadeCacheRootDir.convention(sharedLibsTask.flatMap { it.facadeCacheRootDir })
        konanHomePath.convention(sharedLibsTask.flatMap { it.konanHomePath })
        konanDataDirPath.convention(sharedLibsTask.flatMap { it.konanDataDirPath })
        gradleUserHomePath.convention(sharedLibsTask.flatMap { it.gradleUserHomePath })
        stageSharedLibraries.convention(false)
        rpaths.convention(konanTarget.map { createDynamicLinker().defaultRpathsForTarget(it) })
    }

    open fun createDynamicLinker(): KNodeDynamicSharedLinker = KNodeDynamicSharedLinker()

    open fun resolveSourceLinkTask(): KotlinNativeLink {
        val rawPath = sourceLinkTaskPath.get().trim()
        if (rawPath.isEmpty()) {
            throw GradleException("sourceLinkTaskPath must not be blank.")
        }
        val resolvedTask: Task? = if (rawPath.startsWith(":")) {
            val lastColon = rawPath.lastIndexOf(':')
            val ownerPath = if (lastColon == 0) ":" else rawPath.substring(0, lastColon)
            val taskName = rawPath.substring(lastColon + 1)
            project.rootProject.findProject(ownerPath)?.tasks?.findByName(taskName)
        } else {
            project.tasks.findByName(rawPath)
        }
        return resolvedTask as? KotlinNativeLink
            ?: throw GradleException(
                "Expected KotlinNativeLink task at '$rawPath', found: ${resolvedTask?.javaClass?.simpleName ?: "null"}"
            )
    }

    @TaskAction
    open fun linkExternalExecutable() {
        val rawTarget = konanTarget.get()
        val normTarget = KNodeNativeSharedLibraryCatalog.toKonanTargetName(rawTarget)
        if (!KNodeNativeSharedLibraryCatalog.isNativeDesktopKonanTarget(normTarget)) {
            throw GradleException("KNodeExternalExecutableLinkTask invoked for non-desktop target '$rawTarget'")
        }

        val sourceLinkTask = resolveSourceLinkTask()
        val linker = createDynamicLinker()

        val konanHomeDefault = project.providers.provider {
            NativeCompilerDownloader(project).compilerDirectory.absolutePath
        }
        val konanHomeStr = konanHomePath.orNull?.trim()?.takeIf { it.isNotEmpty() }
            ?: linker.readKonanHomeProvider(sourceLinkTask, konanHomeDefault).get()
        val konanHomeDir = File(konanHomeStr)
        if (!konanHomeDir.isDirectory) {
            throw GradleException("Configured konanHomeDir does not exist: ${konanHomeDir.absolutePath}")
        }

        val konanDataFallback = System.getenv("KONAN_DATA_DIR")?.trim()?.takeIf { it.isNotEmpty() }
            ?: File(System.getProperty("user.home"), ".konan").absolutePath
        val konanDataStr = konanDataDirPath.orNull?.trim()?.takeIf { it.isNotEmpty() }
            ?: linker.readKonanDataDirProvider(sourceLinkTask, project.provider { konanDataFallback }).orNull
            ?: konanDataFallback
        val konanDataDir = konanDataStr.trim().takeIf { it.isNotEmpty() }?.let { File(it) }

        val gradleUserHome = gradleUserHomePath.orNull?.trim()?.takeIf { it.isNotEmpty() }
            ?: project.gradle.gradleUserHomeDir.absolutePath

        val outExe = outputExecutable.get().asFile
        val destDir = outExe.parentFile
            ?: throw GradleException("Missing parent directory for outputExecutable ${outExe.absolutePath}")
        val resolvedRpaths = rpaths.orNull?.takeIf { it.isNotEmpty() }
            ?: linker.defaultRpathsForTarget(normTarget)

        linker.executeDynamicSharedLink(
            linkTask = sourceLinkTask,
            targetName = normTarget,
            isOptimized = optimized.getOrElse(false),
            konanHomeDir = konanHomeDir,
            konanDataDir = konanDataDir,
            gradleUserHomePathValue = gradleUserHome,
            sharedLibsDir = sharedLibsDir.get().asFile,
            manifestFile = cachedLibrariesManifestFile.get().asFile,
            outFile = outExe,
            destDir = destDir,
            overrideOutputFile = outExe,
            extraRpaths = resolvedRpaths,
            stageSharedLibraries = stageSharedLibraries.getOrElse(false)
        )
    }
}
