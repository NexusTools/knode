package com.nexustools.knode.gradle.spi

import com.nexustools.knode.gradle.KNodeBuiltinExtensionCatalog
import com.nexustools.knode.gradle.KNodeTargetScope

/**
 * Built-in ServiceLoader-registered [KNodeExtensionContributor] supplying built-in module propagation
 * and target bootstrap registration metadata for first-party KNode extension families.
 */
open class KNodeBuiltinExtensionsContributor : KNodeExtensionContributor {
    override val id: String = "knode-builtin-extensions"

    override val triggerModulePaths: Set<String> = KNodeBuiltinExtensionCatalog.TRIGGER_MODULE_PATHS

    override fun requiredBuiltinModules(context: KNodeExtensionBuildContext): List<String> {
        val active = context.enabledExtensionModulePaths + context.customExtensionModulePaths
        val modules = linkedSetOf<String>()
        KNodeBuiltinExtensionCatalog.requiredBuiltinModulesFor(active) { builtinModule, _ ->
            modules.add(builtinModule)
        }
        return modules.toList()
    }

    override fun additionalGradleDependencies(
        scope: KNodeTargetScope,
        context: KNodeExtensionBuildContext
    ): List<String> {
        val active = context.enabledExtensionModulePaths + context.customExtensionModulePaths
        return KNodeBuiltinExtensionCatalog.additionalExtensionDependenciesFor(active, scope)
    }
}
