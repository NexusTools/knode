package com.nexustools.knode.gradle

import com.nexustools.knode.gradle.nativebuild.KNodeCInteropConfig
import com.nexustools.knode.gradle.nativebuild.KNodeJniConfig
import com.nexustools.knode.gradle.nativebuild.KNodeNativeLibraryLinkConfig
import com.nexustools.knode.npm.gradle.KNodeNpmPackageConfig
import org.gradle.api.Action

/**
 * Top-level Gradle DSL extension (`knode { ... }`) registered by [KNodeGradlePlugin].
 *
 * Designed with open properties and virtual builder hooks so higher-level framework plugins
 * (such as GenericUI) can subclass or compose KNode configuration cleanly without duplicating logic.
 */
open class KNodeExtension {
    open var knodeVersion: String = DEFAULT_KNODE_VERSION
    open var isLibrary: Boolean = false
    open var enableModularNativeSharedLibraries: Boolean = true
    open var generateBootstrap: Boolean = true
    open var jvmToolchainVersion: Int = 11

    open val app: KNodeAppConfig = createAppConfig()
    open val backends: KNodeBackendsConfig = createBackendsConfig()
    open val modules: KNodeModulesConfig = createModulesConfig()
    open val extensions: KNodeExtensionsConfig = createExtensionsConfig()
    open val sourceSets: KNodeSourceSetsConfig = createSourceSetsConfig()
    open val testing: KNodeTestingConfig = createTestingConfig()
    open val jni: KNodeJniConfig = KNodeJniConfig()
    open val npmPackage: KNodeNpmPackageConfig = createNpmPackageConfig()

    open val cinterops: MutableList<KNodeCInteropConfig> = mutableListOf()
    open val nativeLibraries: MutableList<KNodeNativeLibraryLinkConfig> = mutableListOf()

    protected val configuredHooks = mutableListOf<Action<KNodeExtension>>()
    internal var onConfiguredCallback: (() -> Unit)? = null
    internal var npmPackageConfigured: Boolean = false

    open fun app(action: Action<KNodeAppConfig>) {
        action.execute(app)
        onConfiguredCallback?.invoke()
    }

    open fun backends(action: Action<KNodeBackendsConfig>) {
        action.execute(backends)
        onConfiguredCallback?.invoke()
    }

    open fun modules(action: Action<KNodeModulesConfig>) {
        action.execute(modules)
        onConfiguredCallback?.invoke()
    }

    open fun extensions(action: Action<KNodeExtensionsConfig>) {
        action.execute(extensions)
        onConfiguredCallback?.invoke()
    }

    open fun sourceSets(action: Action<KNodeSourceSetsConfig>) {
        action.execute(sourceSets)
    }

    open fun testing(action: Action<KNodeTestingConfig>) {
        action.execute(testing)
    }

    open fun jni(action: Action<KNodeJniConfig>) {
        action.execute(jni)
    }

    open fun npmPackage(action: Action<KNodeNpmPackageConfig>) {
        npmPackageConfigured = true
        action.execute(npmPackage)
        onConfiguredCallback?.invoke()
    }

    open fun cinterop(action: Action<KNodeCInteropConfig>) {
        val config = KNodeCInteropConfig()
        action.execute(config)
        cinterops.add(config)
    }

    open fun nativeLibrary(action: Action<KNodeNativeLibraryLinkConfig>) {
        val config = KNodeNativeLibraryLinkConfig()
        action.execute(config)
        nativeLibraries.add(config)
        onConfiguredCallback?.invoke()
    }

    /**
     * Convenience hook registering an extension requirement via [KNodeExtensionsConfig.requireExtension].
     */
    open fun requireExtension(modulePath: String, requiredBy: String = "external") {
        extensions.requireExtension(modulePath, requiredBy)
    }

    /**
     * Synchronizes cross-block requirements (such as `modules.webSocket()` requiring
     * `:extensions:websockets:client` and enabled extensions requiring core Node modules) and
     * runs any deferred configuration hooks.
     */
    open fun finalizeConfiguration() {
        if (modules.webSocketEnabled) {
            extensions.requireExtension(
                KNodeExtensionsConfig.MODULE_WEBSOCKETS_CLIENT,
                requiredBy = "knode.modules.webSocket"
            )
        }
        extensions.applyModuleRequirements(modules)
        for (hook in configuredHooks) {
            hook.execute(this)
        }
    }

    open fun onFinalize(hook: Action<KNodeExtension>) {
        configuredHooks.add(hook)
    }

    protected open fun createAppConfig(): KNodeAppConfig = KNodeAppConfig()
    protected open fun createBackendsConfig(): KNodeBackendsConfig = KNodeBackendsConfig()
    protected open fun createModulesConfig(): KNodeModulesConfig = KNodeModulesConfig()
    protected open fun createExtensionsConfig(): KNodeExtensionsConfig = KNodeExtensionsConfig()
    protected open fun createSourceSetsConfig(): KNodeSourceSetsConfig = KNodeSourceSetsConfig()
    protected open fun createTestingConfig(): KNodeTestingConfig = KNodeTestingConfig()
    protected open fun createNpmPackageConfig(): KNodeNpmPackageConfig = KNodeNpmPackageConfig()

    companion object {
        const val EXTENSION_NAME = "knode"
        const val DEFAULT_KNODE_VERSION = "0.1.0-SNAPSHOT"
    }
}
