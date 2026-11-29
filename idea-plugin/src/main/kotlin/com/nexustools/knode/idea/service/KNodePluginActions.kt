package com.nexustools.knode.idea.service

import com.nexustools.knode.idea.generator.KNodeBuildInspectionResult
import com.nexustools.knode.idea.model.KNodeExtensionModule
import com.nexustools.knode.idea.model.KNodeProjectConfig
import com.nexustools.knode.idea.model.KNodeTargetBackend
import java.io.File

/**
 * Pure-JVM entrypoints backing KNode IDE menu actions (`New KNode Project` and `Manage KNode Targets`).
 */
open class KNodePluginActions(
    protected open val service: KNodeProjectManagerService = KNodeProjectManagerService()
) {
    /**
     * Executes headless/direct project creation from IDE wizard state or external automation.
     */
    open fun executeNewProject(config: KNodeProjectConfig, targetDir: File): List<File> =
        service.createProject(config, targetDir)

    /**
     * Inspects an open project directory to determine whether KNode target management applies.
     */
    open fun inspectTargets(projectDir: File): KNodeBuildInspectionResult =
        service.inspectProject(projectDir)

    /**
     * Applies updated target, module, and extension selections to an open project directory.
     */
    open fun applyManagedTargets(
        projectDir: File,
        backends: Set<KNodeTargetBackend>,
        modules: Set<String>,
        extensions: Set<KNodeExtensionModule>,
        lazyLoadModules: Boolean = false
    ): File = service.updateProjectConfiguration(
        projectDir = projectDir,
        backends = backends,
        modules = modules,
        extensions = extensions,
        lazyLoadModules = lazyLoadModules
    )

    companion object {
        const val PLUGIN_ID = "com.nexustools.knode.idea"
        const val ACTION_NEW_PROJECT_ID = "com.nexustools.knode.idea.NewProject"
        const val ACTION_MANAGE_TARGETS_ID = "com.nexustools.knode.idea.ManageTargets"
    }
}
