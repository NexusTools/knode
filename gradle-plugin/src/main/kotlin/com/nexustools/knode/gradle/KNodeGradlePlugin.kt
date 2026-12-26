package com.nexustools.knode.gradle

import com.nexustools.knode.gradle.spi.KNodeExtensionBuildContext
import com.nexustools.knode.gradle.spi.KNodeExtensionContributorRegistry
import com.nexustools.knode.jest.gradle.KJestCustomAndroidCompileTask
import com.nexustools.knode.jest.gradle.KJestExtension
import com.nexustools.knode.jest.gradle.KJestGradlePlugin
import com.nexustools.knode.jest.gradle.KJestSourceVerificationTask
import com.nexustools.knode.npm.gradle.KNodeNpmPackageConfigurator
import org.gradle.api.Action
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.tasks.TaskProvider
import java.io.File

/**
 * Primary Gradle plugin (`com.nexustools.knode`) configuring KNode multiplatform projects,
 * modular built-in Node.js dependencies, first-party extensions, generated runtime bootstraps,
 * native shared library builds/staging, and Jest testing hooks.
 *
 * Open by design so framework plugins (such as GenericUI) can subclass and reuse KNode wiring directly.
 */
open class KNodeGradlePlugin : Plugin<Project> {
    override fun apply(project: Project) {
        val extension = createExtension(project)
        project.extensions.add(KNodeExtension.EXTENSION_NAME, extension)

        project.plugins.withType(KJestGradlePlugin::class.java, Action<KJestGradlePlugin> {
            deferConfigurationToKNode(project)
        })

        extension.onConfiguredCallback = {
            if (project.extensions.findByName("kotlin") != null && extension.backends.hasAnyEnabled()) {
                createConfigurator().configureTargetsAndBinariesEarly(project, extension)
            }
        }

        val generatedBootstrapDir = project.layout.buildDirectory.dir("generated/sources/knodeBootstrap/kotlin")
        val bootstrapTaskProvider = registerBootstrapTask(project, extension, generatedBootstrapDir.get().asFile)

        project.afterEvaluate {
            onAfterEvaluate(project, extension, generatedBootstrapDir.get().asFile, bootstrapTaskProvider)
        }
    }

    /**
     * Creates the DSL extension instance registered under `knode`.
     */
    protected open fun createExtension(project: Project): KNodeExtension = KNodeExtension()

    /**
     * Creates the multiplatform target/dependency configurator.
     */
    protected open fun createConfigurator(): KNodeMultiplatformConfigurator =
        KNodeMultiplatformConfigurator()

    /**
     * Creates the native shared library catalog.
     */
    protected open fun createNativeSharedLibraryCatalog(): KNodeNativeSharedLibraryCatalog =
        KNodeNativeSharedLibraryCatalog()

    /**
     * Registers [KNodeGeneratedBootstrapTask] generating `KNodeGeneratedBootstrap.kt` per target.
     */
    protected open fun registerBootstrapTask(
        project: Project,
        extension: KNodeExtension,
        generatedBootstrapRoot: File
    ): TaskProvider<KNodeGeneratedBootstrapTask> =
        project.tasks.register(TASK_GENERATE_BOOTSTRAP, KNodeGeneratedBootstrapTask::class.java) {
            group = TASK_GROUP
            description = "Generates KNodeGeneratedBootstrap.kt per enabled target with explicit or lazy module registration."
            generatedExtraSourcesByScope.convention(emptyMap())
            outputDir.set(generatedBootstrapRoot)
        }

    protected open fun onAfterEvaluate(
        project: Project,
        extension: KNodeExtension,
        generatedBootstrapRoot: File,
        bootstrapTaskProvider: TaskProvider<KNodeGeneratedBootstrapTask>
    ) {
        extension.finalizeConfiguration()
        val spiContext = buildSpiContext(project, extension)

        for (modName in KNodeExtensionContributorRegistry.collectRequiredBuiltinModules(spiContext)) {
            extension.modules.requireModule(modName, "spi-contributor")
        }

        val effectiveModules = extension.modules.resolveEffectiveModules()
        val nodeJsContributions = KNodeExtensionContributorRegistry.collectNodeJsContributions(spiContext)
        for (contrib in nodeJsContributions) {
            for ((depName, depVersion) in contrib.npmDependencies) {
                extension.npmPackage.dependencies.putIfAbsent(depName, depVersion)
            }
            for (preload in contrib.bootstrapPreloadModules) {
                val trimmed = preload.trim()
                if (trimmed.isEmpty()) continue
                if (trimmed.contains('(')) {
                    if (trimmed !in extension.npmPackage.bootstrapPreloadCalls) {
                        extension.npmPackage.bootstrapPreloadCalls.add(trimmed)
                    }
                } else if (trimmed !in extension.npmPackage.requiredNodeBuiltins) {
                    extension.npmPackage.requiredNodeBuiltins.add(trimmed)
                }
            }
        }
        val enabledScopes = extension.backends.enabledTargetScopes()
        val providerCallsByScope = linkedMapOf<String, List<String>>()
        val extraSourcesByScope = linkedMapOf<String, Map<String, String>>()
        for (scope in enabledScopes) {
            providerCallsByScope[scope.id] = collectBootstrapProviderInstallerCalls(
                scope = scope,
                extension = extension,
                spiContext = spiContext
            )
            val generatedSources = KNodeExtensionContributorRegistry.collectGeneratedSources(scope, spiContext)
            if (generatedSources.isNotEmpty()) {
                val scopeSources = linkedMapOf<String, String>()
                for (src in generatedSources) {
                    val cleanRel = src.relativePath.trim().trimStart('/', '\\')
                    if (cleanRel.isNotEmpty()) {
                        scopeSources[cleanRel] = src.content
                    }
                }
                if (scopeSources.isNotEmpty()) {
                    extraSourcesByScope[scope.id] = scopeSources
                }
            }
        }

        bootstrapTaskProvider.configure {
            enabled = extension.generateBootstrap
            targetScopes.set(enabledScopes.map { it.id })
            generatedPackageName.set(extension.app.resolveGeneratedPackageName())
            lazyLoadModules.set(extension.modules.lazyLoadModules)
            desktopJvmEnabled.set(extension.backends.desktopJvmEnabled)
            enabledModuleNames.set(effectiveModules.map { it.canonicalName })
            this.providerCallsByScope.set(providerCallsByScope)
            this.generatedExtraSourcesByScope.set(extraSourcesByScope)
        }

        val hasKotlinAndBackends = project.extensions.findByName("kotlin") != null && extension.backends.hasAnyEnabled()
        val configurator = if (hasKotlinAndBackends) createConfigurator() else null
        if (configurator != null) {
            configurator.configureTargetsAndBinariesEarly(project, extension)
        }

        wireJestTestingIntegration(project, extension)

        if (configurator != null) {
            configurator.configure(project, extension, generatedBootstrapRoot)
        }

        if (extension.enableModularNativeSharedLibraries) {
            registerNativeSharedLibraryTasks(project, extension)
        }

        for (contributor in KNodeExtensionContributorRegistry.activeContributors(spiContext)) {
            contributor.configureProject(project, spiContext)
        }

        if (extension.npmPackage.enabled &&
            (extension.npmPackageConfigured || extension.npmPackage.packageName.isNotBlank())
        ) {
            if (extension.npmPackage.requiredNodeBuiltins.isEmpty() && effectiveModules.isNotEmpty()) {
                for (mod in effectiveModules) {
                    if (mod.canonicalName !in extension.npmPackage.requiredNodeBuiltins) {
                        extension.npmPackage.requiredNodeBuiltins.add(mod.canonicalName)
                    }
                }
            }
            KNodeNpmPackageConfigurator.configure(project, extension.npmPackage)
        }

        if (extension.generateBootstrap) {
            project.tasks.configureEach {
                if (isKotlinCompileTask(this)) {
                    dependsOn(bootstrapTaskProvider)
                }
            }
        }
    }

    /**
     * Collects provider/extension installer calls emitted inside `KNodeGeneratedBootstrap.install()`
     * for [scope]. Subclasses (such as GenericUI) can override to exclude framework-level SPI calls
     * that are emitted separately with richer discovery metadata.
     */
    protected open fun collectBootstrapProviderInstallerCalls(
        scope: KNodeTargetScope,
        extension: KNodeExtension,
        spiContext: KNodeExtensionBuildContext
    ): List<String> {
        val extCalls = extension.extensions.providerInstallerCallsForBackend(
            backendScope = scope,
            baseName = extension.app.baseName,
            generatedPackageName = extension.app.resolveGeneratedPackageName()
        )
        val spiCalls = KNodeExtensionContributorRegistry.collectProviderInstallerCalls(scope, spiContext)
        return (extCalls + spiCalls).distinct()
    }

    /**
     * Registers [KNodeBuildNativeSharedLibsTask] tasks for each enabled native desktop Konan target.
     */
    protected open fun registerNativeSharedLibraryTasks(
        project: Project,
        extension: KNodeExtension
    ) {
        val backends = extension.backends
        val activeKonanTargets = buildList {
            if (backends.windowsEnabled) {
                if (backends.windowsX64) add("mingwX64")
                if (backends.windowsArm64) add("mingwArm64")
                if (backends.windowsX32) add("mingwX86")
            }
            if (backends.macosEnabled) {
                if (backends.macosArm64) add("macosArm64")
                if (backends.macosX64) add("macosX64")
            }
            if (backends.linuxEnabled) {
                if (backends.linuxX64) add("linuxX64")
                if (backends.linuxArm64) add("linuxArm64")
            }
        }

        val effectiveStems = extension.modules.resolveEffectiveModules()
            .map { it.sharedLibStem }
            .toSet()

        for (konanTarget in activeKonanTargets) {
            val capTarget = konanTarget.replaceFirstChar { it.uppercaseChar() }
            val taskName = "buildKNodeNativeSharedLibs$capTarget"
            val outDir = project.layout.buildDirectory.dir("knode/sharedLibs/$konanTarget")
            val stageDebug = project.layout.buildDirectory.dir("bin/$konanTarget/debugExecutable").get().asFile.absolutePath
            val stageRelease = project.layout.buildDirectory.dir("bin/$konanTarget/releaseExecutable").get().asFile.absolutePath
            val stageJestRunner = project.layout.buildDirectory.dir("bin/$konanTarget/jestRunnerDebugExecutable").get().asFile.absolutePath

            project.tasks.register(taskName, KNodeBuildNativeSharedLibsTask::class.java) {
                group = TASK_GROUP
                description = "Builds and stages modular KNode shared libraries for $konanTarget."
                this.konanTarget.set(konanTarget)
                this.lazyLoadModules.set(extension.modules.lazyLoadModules)
                this.optimized.set(false)
                this.includedModuleStems.set(effectiveStems)
                this.stagingDirectories.set(listOf(stageDebug, stageRelease, stageJestRunner))
                this.outputSharedLibsDir.set(outDir)
            }
        }

        if (project.extensions.findByName("kotlin") != null) {
            try {
                KNodeNativeSharedLinkHook().configureProject(project, extension, createConfigurator())
            } catch (e: NoClassDefFoundError) {
                throw GradleException(
                    "Kotlin Multiplatform plugin classes unavailable while wiring KNode native shared links.",
                    e
                )
            }
        }
    }

    /**
     * Resolves the canonical task prefix passed to [KJestExtension.taskPrefix].
     * Subclasses (such as GenericUI) can override to e.g. `"jestElectricRunner"`.
     */
    protected open fun resolveJestTaskPrefix(project: Project, extension: KNodeExtension): String =
        extension.testing.taskPrefix.trim().ifEmpty { KJestGradlePlugin.DEFAULT_TASK_PREFIX }

    /**
     * Returns whether raw Jest tasks should be registered by [KJestGradlePlugin] for [project].
     */
    protected open fun shouldRegisterRawJestTasks(project: Project, extension: KNodeExtension): Boolean =
        extension.testing.enabled && !extension.testing.suppressRawJestTasks

    /**
     * Synchronizes [KNodeExtension.testing] settings onto the typed [KJestExtension].
     */
    protected open fun configureJestExtension(
        project: Project,
        extension: KNodeExtension,
        kjestExtension: KJestExtension
    ) {
        kjestExtension.enabled.convention(shouldRegisterRawJestTasks(project, extension))
        kjestExtension.taskPrefix.convention(resolveJestTaskPrefix(project, extension))
        kjestExtension.timeoutMs.convention(extension.testing.perTestTimeoutMs)
        kjestExtension.taskTimeoutSeconds.convention(extension.testing.testTimeoutSeconds)
        kjestExtension.forbidLegacyJUnit.convention(extension.testing.forbidLegacyJUnit)
        kjestExtension.allowLegacyTestSourceSets.convention(extension.testing.allowLegacyTestSourceSets)
        kjestExtension.enforceAntiCheat.convention(extension.testing.enforceAntiCheat)
        extension.testing.enforceMainSourceHygiene?.let {
            kjestExtension.enforceMainSourceHygiene.convention(it)
        }
        kjestExtension.sourceSetTreeName.convention(extension.testing.sourceSetTreeName)
        kjestExtension.autoAddJestCoreDependency.convention(extension.testing.autoAddJestCoreDependency)
        kjestExtension.coverage.convention(extension.testing.coverage)
        kjestExtension.jsCoverage.convention(extension.testing.jsCoverage)
        kjestExtension.nativeCoverage.convention(extension.testing.nativeCoverage)
        extension.testing.androidBootstrapMainClass?.let {
            kjestExtension.androidBootstrapMainClass.convention(it)
        }
        if (extension.testing.androidExtraJvmArgs.isNotEmpty()) {
            kjestExtension.androidExtraJvmArgs.convention(extension.testing.androidExtraJvmArgs.toList())
        }
    }

    /**
     * Applies `com.nexustools.knode.jest` directly, configures [KJestExtension] without reflection,
     * and ensures legacy-JUnit verification tasks are registered when enabled.
     */
    protected open fun wireJestTestingIntegration(project: Project, extension: KNodeExtension) {
        val existingJestPlugin = project.plugins.findPlugin(KJestGradlePlugin::class.java)
        if (!extension.testing.enabled) {
            if (existingJestPlugin != null) {
                val kjestExt = project.extensions.getByType(KJestExtension::class.java)
                kjestExt.enabled.convention(false)
                kjestExt.forbidLegacyJUnit.convention(false)
                existingJestPlugin.ensureConfigured(project)
            }
            return
        }
        if (extension.testing.useJestPlugin) {
            val jestPlugin = existingJestPlugin
                ?: project.plugins.apply(KJestGradlePlugin::class.java)
            jestPlugin.deferConfigurationToKNode(project)
            val kjestExt = project.extensions.getByType(KJestExtension::class.java)
            configureJestExtension(project, extension, kjestExt)
            jestPlugin.ensureConfigured(project)
        } else if (existingJestPlugin != null) {
            val kjestExt = project.extensions.getByType(KJestExtension::class.java)
            configureJestExtension(project, extension, kjestExt)
            existingJestPlugin.ensureConfigured(project)
        }
        if (extension.testing.forbidLegacyJUnit) {
            val verifyTask = if (project.tasks.findByName(TASK_CHECK_NO_JUNIT) != null) {
                project.tasks.named(TASK_CHECK_NO_JUNIT)
            } else {
                registerLegacyJUnitCheckTask(project)
            }
            project.tasks.matching { it.name == "check" }.configureEach {
                dependsOn(verifyTask)
            }
        }
    }

    /**
     * Registers [KJestSourceVerificationTask] rejecting forbidden `org.junit` / `kotlin.test`
     * imports and anti-cheat patterns when `verifyKNodeJestOnlyTests` has not already been
     * registered by [KJestGradlePlugin].
     */
    protected open fun registerLegacyJUnitCheckTask(project: Project): TaskProvider<Task> {
        if (project.tasks.findByName(TASK_CHECK_NO_JUNIT) != null) {
            return project.tasks.named(TASK_CHECK_NO_JUNIT)
        }
        val kjestExt = project.extensions.findByType(KJestExtension::class.java)
        val knodeExt = project.extensions.findByType(KNodeExtension::class.java)
        val srcDir = project.layout.projectDirectory.dir("src")
        project.tasks.register(TASK_CHECK_NO_JUNIT, KJestSourceVerificationTask::class.java) {
            group = "verification"
            description = "Verifies test sources use com.nexustools.knode.jest exclusively (no JUnit or kotlin.test)."
            if (srcDir.asFile.isDirectory) {
                srcRootDir.set(srcDir)
            }
            allowLegacyTestSourceSets.set(
                project.providers.gradleProperty("kjest.allowLegacyTestSourceSets")
                    .map { it.toBooleanStrictOrNull() ?: false }
                    .orElse(
                        kjestExt?.allowLegacyTestSourceSets
                            ?: project.provider { knodeExt?.testing?.allowLegacyTestSourceSets ?: false }
                    )
            )
            enforceAntiCheat.set(
                kjestExt?.enforceAntiCheat
                    ?: project.provider { knodeExt?.testing?.enforceAntiCheat ?: true }
            )
            skipAntiCheatForProject.set(
                project.path == ":jest:core" ||
                    project.path == ":jest:gradle-plugin" ||
                    project.providers.gradleProperty("kjest.skipAntiCheat")
                        .orNull
                        ?.equals("true", ignoreCase = true) == true
            )
            val isKNodeModule = project.rootProject.name == "knode" ||
                project.group.toString().startsWith("com.nexustools.knode")
            enforceMainSourceHygiene.set(
                kjestExt?.enforceMainSourceHygiene
                    ?: project.provider { knodeExt?.testing?.enforceMainSourceHygiene ?: isKNodeModule }
            )
            skipMainSourceHygieneForProject.set(
                project.providers.gradleProperty("kjest.skipMainSourceHygiene")
                    .orNull
                    ?.equals("true", ignoreCase = true) == true
            )
        }
        return project.tasks.named(TASK_CHECK_NO_JUNIT)
    }

    protected open fun buildSpiContext(project: Project, extension: KNodeExtension): KNodeExtensionBuildContext =
        KNodeExtensionBuildContext(
            projectRootDir = project.projectDir,
            projectName = project.name,
            appId = extension.app.appId,
            appName = extension.app.appName,
            appVersion = extension.app.appVersion,
            baseName = extension.app.baseName,
            generatedPackageName = extension.app.resolveGeneratedPackageName(),
            enabledExtensionModulePaths = extension.extensions.enabledExtensionModulePaths(),
            customExtensionModulePaths = extension.extensions.customModulePaths,
            enabledTargetScopes = extension.backends.enabledTargetScopes().toSet(),
            extensionOptions = extension.extensions.extensionOptions
        )

    companion object {
        const val TASK_GROUP = "knode"
        const val TASK_GENERATE_BOOTSTRAP = "generateKNodeBootstrap"
        const val TASK_CHECK_NO_JUNIT = KJestGradlePlugin.TASK_VERIFY_JEST_ONLY_TESTS

        internal fun isKotlinCompileTask(task: Task): Boolean =
            task is KJestCustomAndroidCompileTask ||
                task is org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask<*> ||
                task.name.startsWith("compileCommon") ||
                task.name.startsWith("compileAndroid") ||
                (task.name.startsWith("compile") &&
                    !task.name.startsWith("compileGenericUi") &&
                    task.name.contains("Kotlin"))
    }
}
