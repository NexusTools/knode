package com.nexustools.knode.gradle.spi

import com.nexustools.knode.gradle.KNodeTargetScope
import org.gradle.api.Project

/**
 * Service Provider Interface implemented by first-party and third-party KNode extension plugins
 * to participate in build wiring, target bootstrap registration, code generation, and packaging.
 */
interface KNodeExtensionContributor {
    /**
     * Canonical extension identifier (e.g. `"ipc"`, `"binarycodecs"`, `"websockets"`).
     */
    val id: String

    /**
     * Gradle module paths triggering this contributor (e.g. `[":extensions:ipc"]`).
     */
    val triggerModulePaths: Set<String>

    /**
     * Determines whether this contributor is active for the current [context].
     */
    fun isEnabled(context: KNodeExtensionBuildContext): Boolean {
        val active = context.enabledExtensionModulePaths + context.customExtensionModulePaths
        return triggerModulePaths.any { it in active }
    }

    /**
     * Optional extension Gradle dependencies required in addition to [triggerModulePaths].
     */
    fun additionalGradleDependencies(
        scope: KNodeTargetScope,
        context: KNodeExtensionBuildContext
    ): List<String> = emptyList()

    /**
     * Optional built-in Node.js modules required when this extension is enabled.
     */
    fun requiredBuiltinModules(context: KNodeExtensionBuildContext): List<String> = emptyList()

    /**
     * Optional compile-time annotation scan specification.
     */
    fun annotationScanSpec(): KNodeAnnotationScanSpec? = null

    /**
     * Optional provider registration call statements injected into generated target bootstrap code.
     */
    fun providerInstallerCalls(
        scope: KNodeTargetScope,
        context: KNodeExtensionBuildContext
    ): List<String> = emptyList()

    /**
     * Optional generated Kotlin source files emitted during bootstrap generation.
     */
    fun generateSources(
        scope: KNodeTargetScope,
        context: KNodeExtensionBuildContext
    ): List<KNodeGeneratedSource> = emptyList()

    /**
     * Optional Android build/manifest contribution.
     */
    fun contributeAndroid(context: KNodeExtensionBuildContext): KNodeAndroidExtensionContribution? = null

    /**
     * Optional Desktop native packaging contribution.
     */
    fun contributeDesktop(
        scope: KNodeTargetScope,
        context: KNodeExtensionBuildContext
    ): KNodeDesktopExtensionContribution? = null

    /**
     * Optional NodeJS runtime contribution.
     */
    fun contributeNodeJs(context: KNodeExtensionBuildContext): KNodeNodeJsExtensionContribution? = null

    /**
     * Optional hook allowing direct project-level task/configuration wiring.
     */
    fun configureProject(project: Project, context: KNodeExtensionBuildContext) {}
}
