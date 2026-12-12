package com.nexustools.knode.idea.service

import com.nexustools.knode.idea.generator.KNodeBuildFileInspector
import com.nexustools.knode.idea.generator.KNodeBuildInspectionResult
import com.nexustools.knode.idea.generator.KNodeGradleScriptGenerator
import com.nexustools.knode.idea.generator.KNodeStarterSourceGenerator
import com.nexustools.knode.idea.model.KNodeExtensionModule
import com.nexustools.knode.idea.model.KNodeProjectConfig
import com.nexustools.knode.idea.model.KNodeTargetBackend
import java.io.File

/**
 * Coordinates creating KNode projects on disk, inspecting existing `build.gradle.kts` files,
 * and updating KNode backends, built-in modules, and extension configurations cleanly.
 */
open class KNodeProjectManagerService(
    protected open val scriptGenerator: KNodeGradleScriptGenerator = KNodeGradleScriptGenerator(),
    protected open val buildInspector: KNodeBuildFileInspector = KNodeBuildFileInspector(scriptGenerator),
    protected open val starterGenerator: KNodeStarterSourceGenerator = KNodeStarterSourceGenerator()
) {
    /**
     * Scaffolds a new multiplatform KNode project inside [targetDir] using [config].
     */
    open fun createProject(config: KNodeProjectConfig, targetDir: File): List<File> {
        val norm = config.normalized()
        val errors = norm.validate()
        if (errors.isNotEmpty()) {
            throw IllegalArgumentException(errors.joinToString(" "))
        }
        if (!targetDir.exists() && !targetDir.mkdirs()) {
            throw IllegalStateException("Failed to create target project directory: ${targetDir.absolutePath}")
        }

        val writtenFiles = mutableListOf<File>()

        fun writeRel(relativePath: String, content: String) {
            val out = File(targetDir, relativePath)
            out.parentFile?.mkdirs()
            out.writeText(content, Charsets.UTF_8)
            writtenFiles.add(out)
        }

        writeRel("settings.gradle.kts", scriptGenerator.generateSettingsGradleKts(norm))
        writeRel("gradle.properties", scriptGenerator.generateGradleProperties(norm))
        writeRel("build.gradle.kts", scriptGenerator.generateRootBuildGradleKts(norm))
        writeRel("AGENTS.md", starterGenerator.generateAgentsMd(norm))

        for ((relPath, source) in starterGenerator.generateStarterSources(norm)) {
            writeRel(relPath, source)
        }

        return writtenFiles
    }

    /**
     * Inspects `build.gradle.kts` inside [projectDir] and returns parsed KNode configuration state.
     */
    open fun inspectProject(projectDir: File): KNodeBuildInspectionResult {
        val buildFile = resolveBuildFile(projectDir)
            ?: return KNodeBuildInspectionResult(
                isKNodeProject = false,
                backends = emptySet(),
                extensions = emptySet(),
                modules = emptySet(),
                lazyLoadModules = false
            )
        return buildInspector.inspect(buildFile.readText(Charsets.UTF_8))
    }

    /**
     * Updates an existing project's `build.gradle.kts` with new [backends], [modules], and [extensions],
     * also synchronizing Android companion properties in `gradle.properties` when needed.
     */
    open fun updateProjectConfiguration(
        projectDir: File,
        backends: Set<KNodeTargetBackend>,
        modules: Set<String>,
        extensions: Set<KNodeExtensionModule>,
        lazyLoadModules: Boolean = false
    ): File {
        val buildFile = resolveBuildFile(projectDir)
            ?: throw IllegalStateException(
                "No build.gradle.kts found in project directory: ${projectDir.absolutePath}"
            )
        val original = buildFile.readText(Charsets.UTF_8)
        val updated = buildInspector.updateConfiguration(
            buildScriptContent = original,
            backends = backends,
            modules = modules,
            extensions = extensions,
            lazyLoadModules = lazyLoadModules
        )
        buildFile.writeText(updated, Charsets.UTF_8)
        syncAndroidPropertiesIfNeeded(projectDir, KNodeTargetBackend.ANDROID in backends)
        return buildFile
    }

    /**
     * Locates the primary `build.gradle.kts` file inside [projectDir].
     */
    open fun resolveBuildFile(projectDir: File): File? {
        val direct = File(projectDir, "build.gradle.kts")
        if (direct.isFile) return direct
        val shared = File(projectDir, "shared/build.gradle.kts")
        if (shared.isFile) return shared
        return null
    }

    protected open fun syncAndroidPropertiesIfNeeded(projectDir: File, androidEnabled: Boolean) {
        val propsFile = File(projectDir, "gradle.properties")
        if (!propsFile.isFile && !androidEnabled) return
        val existingLines = if (propsFile.isFile) {
            propsFile.readLines(Charsets.UTF_8).toMutableList()
        } else {
            mutableListOf()
        }
        val keyPrefix = "knode.android.companion.enabled="
        val idx = existingLines.indexOfFirst { it.trim().startsWith(keyPrefix) }
        val replacement = "${keyPrefix}$androidEnabled"
        if (idx >= 0) {
            existingLines[idx] = replacement
        } else if (androidEnabled) {
            existingLines.add(replacement)
        }
        propsFile.writeText(existingLines.joinToString("\n") + "\n", Charsets.UTF_8)
    }
}
