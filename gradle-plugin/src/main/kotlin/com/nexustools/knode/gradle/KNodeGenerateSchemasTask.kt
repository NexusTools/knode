package com.nexustools.knode.gradle

import com.nexustools.knode.gradle.spi.KNodeSchemaCodegenEngine
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File

/**
 * Gradle task scanning `@SchemaData` Kotlin data classes and generating `<ClassName>SchemaDescriptor.kt`
 * plus `GeneratedSchemaRegistrar.kt` into `commonMain` for standalone KNode projects using `:extensions:schema`.
 */
abstract class KNodeGenerateSchemasTask : DefaultTask() {

    @get:Input
    abstract val codegenEnabled: Property<Boolean>

    @get:Input
    @get:Optional
    abstract val projectRootPath: Property<String>

    @get:Input
    abstract val sourceDirectories: ListProperty<String>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    @get:Optional
    abstract val sourceFiles: ConfigurableFileCollection

    @get:Input
    abstract val basePackageName: Property<String>

    @get:Input
    @get:Optional
    abstract val configuredRegistrarPackage: Property<String>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    init {
        codegenEnabled.convention(true)
        sourceDirectories.convention(emptyList())
        basePackageName.convention("")
    }

    @TaskAction
    fun generateSchemas() {
        val outDir = outputDirectory.get().asFile
        if (!codegenEnabled.getOrElse(false)) {
            if (outDir.exists()) {
                outDir.deleteRecursively()
            }
            outDir.mkdirs()
            return
        }

        val rootDir = File(projectRootPath.orNull?.takeIf { it.isNotBlank() } ?: ".")
        val configuredDirs = sourceDirectories.orNull.orEmpty()
            .map { File(it) }
            .filter { it.exists() && it.isDirectory }
        val dirs = if (configuredDirs.isNotEmpty()) {
            configuredDirs
        } else {
            listOf(
                File(rootDir, "src/commonMain/kotlin"),
                File(rootDir, "src/common/kotlin"),
                File(rootDir, "src/main/kotlin")
            ).filter { it.exists() && it.isDirectory }
        }

        val registrarPkg = KNodeSchemaCodegenEngine.resolveRegistrarPackageFromSettings(
            explicitRegistrarPackage = configuredRegistrarPackage.orNull,
            basePackageName = basePackageName.orNull
        )
        KNodeSchemaCodegenEngine.generateSchemaSources(
            sourceDirectories = dirs,
            outputDirectory = outDir,
            registrarPackageName = registrarPkg
        )
    }
}
