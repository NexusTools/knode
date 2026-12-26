package com.nexustools.knode.npm.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/**
 * Runs `npm publish` against the staged package directory. Defaults to `--dry-run` unless
 * `-PnpmPublishConfirm=true` is explicitly provided.
 */
abstract class KNodePublishNpmModuleTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val packageDir: DirectoryProperty

    @get:Input
    abstract val publishAccess: Property<String>

    @get:Input
    abstract val publishTag: Property<String>

    @get:Input
    @get:Optional
    abstract val registryUrl: Property<String>

    @get:Input
    abstract val dryRun: Property<Boolean>

    @TaskAction
    open fun publishModule() {
        val pkgRoot = packageDir.get().asFile
        if (!pkgRoot.isDirectory) {
            throw GradleException("Staged npm package directory does not exist: ${pkgRoot.absolutePath}")
        }
        val args = buildPublishArgs(
            publishAccess = publishAccess.getOrElse("public"),
            publishTag = publishTag.getOrElse("latest"),
            registryUrl = registryUrl.orNull,
            dryRun = dryRun.getOrElse(true)
        )
        val result = NpmCommandRunner.runTool(
            tool = "npm",
            args = args,
            workingDir = pkgRoot,
            description = "npm publish for ${pkgRoot.name}"
        )
        logger.lifecycle(result.output.trim())
    }

    companion object {
        fun buildPublishArgs(
            publishAccess: String,
            publishTag: String,
            registryUrl: String?,
            dryRun: Boolean
        ): List<String> = buildList {
            add("publish")
            if (publishAccess.isNotBlank()) {
                add("--access")
                add(publishAccess.trim())
            }
            if (publishTag.isNotBlank()) {
                add("--tag")
                add(publishTag.trim())
            }
            if (!registryUrl.isNullOrBlank()) {
                add("--registry")
                add(registryUrl.trim())
            }
            if (dryRun) {
                add("--dry-run")
            }
        }
    }
}
