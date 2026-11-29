package com.nexustools.knode.gradle

import com.nexustools.knode.gradle.spi.KNodeExtensionBuildContext
import com.nexustools.knode.gradle.spi.KNodeExtensionContributorRegistry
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
        val enabledScopes = extension.backends.enabledTargetScopes()
        val providerCallsByScope = linkedMapOf<String, List<String>>()
        for (scope in enabledScopes) {
            val extCalls = extension.extensions.providerInstallerCallsForBackend(
                backendScope = scope,
                baseName = extension.app.baseName,
                generatedPackageName = extension.app.resolveGeneratedPackageName()
            )
            val spiCalls = KNodeExtensionContributorRegistry.collectProviderInstallerCalls(scope, spiContext)
            providerCallsByScope[scope.id] = (extCalls + spiCalls).distinct()
        }

        bootstrapTaskProvider.configure {
            enabled = extension.generateBootstrap
            targetScopes.set(enabledScopes.map { it.id })
            generatedPackageName.set(extension.app.resolveGeneratedPackageName())
            lazyLoadModules.set(extension.modules.lazyLoadModules)
            desktopJvmEnabled.set(extension.backends.desktopJvmEnabled)
            enabledModuleNames.set(effectiveModules.map { it.canonicalName })
            this.providerCallsByScope.set(providerCallsByScope)
        }

        if (project.extensions.findByName("kotlin") != null && extension.backends.hasAnyEnabled()) {
            val configurator = createConfigurator()
            configurator.configure(project, extension, generatedBootstrapRoot)
        }

        if (extension.enableModularNativeSharedLibraries) {
            registerNativeSharedLibraryTasks(project, extension)
        }

        wireJestTestingIntegration(project, extension)

        for (contributor in KNodeExtensionContributorRegistry.activeContributors(spiContext)) {
            contributor.configureProject(project, spiContext)
        }

        if (extension.generateBootstrap) {
            project.tasks.configureEach {
                if (name.startsWith("compileKotlin") || name.startsWith("compileCommon")) {
                    dependsOn(bootstrapTaskProvider)
                }
            }
        }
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
            val stageTest = project.layout.buildDirectory.dir("bin/$konanTarget/debugTest").get().asFile.absolutePath

            project.tasks.register(taskName, KNodeBuildNativeSharedLibsTask::class.java) {
                group = TASK_GROUP
                description = "Builds and stages modular KNode shared libraries for $konanTarget."
                this.konanTarget.set(konanTarget)
                this.lazyLoadModules.set(extension.modules.lazyLoadModules)
                this.optimized.set(false)
                this.includedModuleStems.set(effectiveStems)
                this.stagingDirectories.set(listOf(stageDebug, stageRelease, stageTest))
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
     * Applies `com.nexustools.knode.jest` (if present on plugin classpath) and configures aggregate
     * test timeout / legacy-JUnit verification tasks.
     */
    protected open fun wireJestTestingIntegration(project: Project, extension: KNodeExtension) {
        if (!extension.testing.enabled) return
        if (extension.testing.useJestPlugin && project.plugins.findPlugin("com.nexustools.knode.jest") == null) {
            try {
                Class.forName("com.nexustools.knode.jest.gradle.KJestGradlePlugin")
                project.plugins.apply("com.nexustools.knode.jest")
            } catch (_: ClassNotFoundException) {
                // :jest:gradle-plugin may not be on consumer buildscript classpath when wiring only :jest:core
            }
        }
        if (extension.testing.forbidLegacyJUnit) {
            registerLegacyJUnitCheckTask(project)
        }
    }

    /**
     * Registers a lightweight verification task rejecting forbidden `org.junit` / `kotlin.test` imports.
     */
    protected open fun registerLegacyJUnitCheckTask(project: Project): TaskProvider<Task> =
        project.tasks.register(TASK_CHECK_NO_JUNIT) {
            group = TASK_GROUP
            description = "Verifies test sources use com.nexustools.knode.jest exclusively (no JUnit or kotlin.test)."
            doLast {
                val srcRoot = File(project.projectDir, "src")
                if (!srcRoot.isDirectory) return@doLast
                val violations = mutableListOf<String>()
                srcRoot.walkTopDown()
                    .filter { it.isFile && it.extension == "kt" && it.invariantSeparatorsPath.contains("Test/") }
                    .forEach { file ->
                        val text = file.readText(Charsets.UTF_8)
                        if (text.contains("org.junit") || text.contains("import kotlin.test.")) {
                            violations.add(file.absolutePath)
                        }
                    }
                if (violations.isNotEmpty()) {
                    throw GradleException(
                        "Legacy JUnit / kotlin.test usage detected in Jest-configured KNode project:\n" +
                            violations.joinToString("\n") { " - $it" }
                    )
                }
            }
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
        const val TASK_CHECK_NO_JUNIT = "verifyKNodeJestOnlyTests"
    }
}
