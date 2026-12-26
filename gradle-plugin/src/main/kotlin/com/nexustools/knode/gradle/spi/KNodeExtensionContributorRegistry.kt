package com.nexustools.knode.gradle.spi

import com.nexustools.knode.gradle.KNodeTargetScope
import java.util.ServiceConfigurationError
import java.util.ServiceLoader
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Discovers [KNodeExtensionContributor] implementations via `ServiceLoader` plus programmatic
 * registration and aggregates their contributions for KNode build configuration and bootstrap generation.
 */
object KNodeExtensionContributorRegistry {
    private val programmaticContributors = CopyOnWriteArrayList<KNodeExtensionContributor>()

    /**
     * Registers an additional [contributor] programmatically (replacing any previous instance with the same ID).
     */
    fun register(contributor: KNodeExtensionContributor) {
        programmaticContributors.removeAll { it.id == contributor.id }
        programmaticContributors.add(contributor)
    }

    /**
     * Unregisters a programmatically registered contributor by [id].
     */
    fun unregister(id: String) {
        programmaticContributors.removeAll { it.id == id }
    }

    /**
     * Loads all discovered [KNodeExtensionContributor] instances combining `ServiceLoader` and programmatic registrations.
     */
    fun discoverContributors(
        classLoader: ClassLoader = KNodeExtensionContributor::class.java.classLoader
    ): List<KNodeExtensionContributor> {
        val byId = linkedMapOf<String, KNodeExtensionContributor>()
        try {
            val loader = ServiceLoader.load(KNodeExtensionContributor::class.java, classLoader)
            for (contributor in loader) {
                byId[contributor.id] = contributor
            }
        } catch (err: ServiceConfigurationError) {
            throw IllegalStateException(
                "Failed to load KNodeExtensionContributor via ServiceLoader: ${err.message}",
                err
            )
        }
        for (contributor in programmaticContributors) {
            byId[contributor.id] = contributor
        }
        return byId.values.toList()
    }

    /**
     * Returns only contributors enabled for [context].
     */
    fun activeContributors(
        context: KNodeExtensionBuildContext,
        classLoader: ClassLoader = KNodeExtensionContributor::class.java.classLoader
    ): List<KNodeExtensionContributor> =
        discoverContributors(classLoader).filter { it.isEnabled(context) }

    /**
     * Collects deduplicated built-in module names requested by enabled contributors.
     */
    fun collectRequiredBuiltinModules(
        context: KNodeExtensionBuildContext,
        classLoader: ClassLoader = KNodeExtensionContributor::class.java.classLoader
    ): List<String> {
        val result = linkedSetOf<String>()
        for (contributor in activeContributors(context, classLoader)) {
            result.addAll(contributor.requiredBuiltinModules(context))
        }
        return result.toList()
    }

    /**
     * Collects deduplicated additional Gradle extension dependencies for [scope].
     */
    fun collectAdditionalGradleDependencies(
        scope: KNodeTargetScope,
        context: KNodeExtensionBuildContext,
        classLoader: ClassLoader = KNodeExtensionContributor::class.java.classLoader
    ): List<String> {
        val result = linkedSetOf<String>()
        for (contributor in activeContributors(context, classLoader)) {
            result.addAll(contributor.additionalGradleDependencies(scope, context))
        }
        return result.toList()
    }

    /**
     * Collects deduplicated bootstrap registration call statements for [scope].
     */
    fun collectProviderInstallerCalls(
        scope: KNodeTargetScope,
        context: KNodeExtensionBuildContext,
        classLoader: ClassLoader = KNodeExtensionContributor::class.java.classLoader
    ): List<String> {
        val result = linkedSetOf<String>()
        for (contributor in activeContributors(context, classLoader)) {
            result.addAll(contributor.providerInstallerCalls(scope, context))
        }
        return result.toList()
    }

    /**
     * Collects generated Kotlin source files across enabled contributors for [scope].
     */
    fun collectGeneratedSources(
        scope: KNodeTargetScope,
        context: KNodeExtensionBuildContext,
        classLoader: ClassLoader = KNodeExtensionContributor::class.java.classLoader
    ): List<KNodeGeneratedSource> {
        val result = mutableListOf<KNodeGeneratedSource>()
        for (contributor in activeContributors(context, classLoader)) {
            result.addAll(contributor.generateSources(scope, context))
        }
        return result
    }

    /**
     * Collects Node.js / npm packaging contributions emitted by enabled contributors for [context].
     */
    fun collectNodeJsContributions(
        context: KNodeExtensionBuildContext,
        classLoader: ClassLoader = KNodeExtensionContributor::class.java.classLoader
    ): List<KNodeNodeJsExtensionContribution> {
        val result = mutableListOf<KNodeNodeJsExtensionContribution>()
        for (contributor in activeContributors(context, classLoader)) {
            contributor.contributeNodeJs(context)?.let { result.add(it) }
        }
        return result
    }
}
