package com.nexustools.knode.npm.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/**
 * Runs `npm pack` on the staged package directory and writes the `.tgz` archive into [outputDir].
 */
abstract class KNodePackNpmModuleTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val packageDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    open fun packModule() {
        val pkgRoot = packageDir.get().asFile
        if (!pkgRoot.isDirectory) {
            throw GradleException("Staged npm package directory does not exist: ${pkgRoot.absolutePath}")
        }
        val outDir = outputDir.get().asFile
        if (outDir.exists()) {
            outDir.deleteRecursively()
        }
        outDir.mkdirs()

        val result = NpmCommandRunner.runTool(
            tool = "npm",
            args = listOf("pack", "--pack-destination", outDir.absolutePath),
            workingDir = pkgRoot,
            description = "npm pack for ${pkgRoot.name}"
        )
        logger.lifecycle(result.output.trim())
    }
}
