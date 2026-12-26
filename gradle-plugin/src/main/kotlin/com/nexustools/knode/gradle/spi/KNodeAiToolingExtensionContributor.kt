package com.nexustools.knode.gradle.spi

import com.nexustools.knode.gradle.KNodeExtensionsConfig
import com.nexustools.knode.gradle.KNodeTargetScope

/**
 * Built-in `ServiceLoader`-registered [KNodeExtensionContributor] for `:extensions:aitooling:*`.
 *
 * Emits static `<Provider>Plugin.register()` calls into `KNodeGeneratedBootstrap` for every
 * enabled `:extensions:aitooling:<provider>` module so [AiProviderRegistry] and [ModelCatalog]
 * are populated automatically without reflection or hardcoded provider branches in `:common`.
 */
open class KNodeAiToolingExtensionContributor : KNodeExtensionContributor {

    override val id: String = "aitooling"

    override val triggerModulePaths: Set<String> = buildSet {
        add(KNodeExtensionsConfig.MODULE_AITOOLING_COMMON)
        for ((modulePath, _) in PROVIDER_PLUGIN_REGISTRARS) {
            add(modulePath)
        }
    }

    override fun providerInstallerCalls(
        scope: KNodeTargetScope,
        context: KNodeExtensionBuildContext
    ): List<String> {
        val active = context.enabledExtensionModulePaths + context.customExtensionModulePaths
        val calls = mutableListOf<String>()
        for ((modulePath, registrarCall) in PROVIDER_PLUGIN_REGISTRARS) {
            if (modulePath in active) {
                calls.add(registrarCall)
            }
        }
        return calls
    }

    companion object {
        private val PROVIDER_PLUGIN_REGISTRARS: List<Pair<String, String>> = listOf(
            KNodeExtensionsConfig.MODULE_AITOOLING_OPENAI to "com.nexustools.knode.aitooling.openai.OpenAiProviderPlugin.register()",
            KNodeExtensionsConfig.MODULE_AITOOLING_CLAUDE to "com.nexustools.knode.aitooling.claude.ClaudeAiProviderPlugin.register()",
            KNodeExtensionsConfig.MODULE_AITOOLING_GEMINI to "com.nexustools.knode.aitooling.gemini.GeminiAiProviderPlugin.register()",
            KNodeExtensionsConfig.MODULE_AITOOLING_GROK to "com.nexustools.knode.aitooling.grok.GrokAiProviderPlugin.register()",
            KNodeExtensionsConfig.MODULE_AITOOLING_LMSTUDIO to "com.nexustools.knode.aitooling.lmstudio.LmStudioAiProviderPlugin.register()",
            KNodeExtensionsConfig.MODULE_AITOOLING_ANTIGRAVITY to "com.nexustools.knode.aitooling.antigravity.AntigravityAiProviderPlugin.register()",
            KNodeExtensionsConfig.MODULE_AITOOLING_COPILOT to "com.nexustools.knode.aitooling.copilot.CopilotAiProviderPlugin.register()"
        )
    }
}
