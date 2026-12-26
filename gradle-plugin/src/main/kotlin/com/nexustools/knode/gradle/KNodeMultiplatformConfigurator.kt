package com.nexustools.knode.gradle

import com.nexustools.knode.gradle.spi.KNodeExtensionBuildContext
import com.nexustools.knode.gradle.spi.KNodeExtensionContributorRegistry
import org.gradle.api.Action
import org.gradle.api.GradleException
import org.gradle.api.Project
import java.io.File
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap

/**
 * Configures Kotlin Multiplatform targets, source set hierarchy, modular KNode dependencies,
 * Windows/POSIX native link flags, and Jest test dependencies reflectively so KNode and downstream
 * framework plugins (such as GenericUI) share one consistent multiplatform setup without KGP
 * classloader conflicts in composite builds.
 */
open class KNodeMultiplatformConfigurator {
    /**
     * Resolves either an in-reactor Gradle subproject (`project(":...")`) or a Maven coordinate string.
     */
    open fun resolveModuleDependency(
        project: Project,
        modulePath: String,
        version: String = KNodeExtension.DEFAULT_KNODE_VERSION
    ): Any {
        if (!modulePath.startsWith(":")) {
            return modulePath
        }
        val segments = modulePath.split(':').filter { it.isNotEmpty() }
        if (segments.isEmpty()) {
            throw GradleException("Invalid KNode module path: '$modulePath'")
        }
        val artifactId = segments.last()
        val groupSuffix = segments.dropLast(1).joinToString(".")
        val expectedGroup = if (groupSuffix.isEmpty()) {
            DEFAULT_MAVEN_GROUP
        } else {
            "$DEFAULT_MAVEN_GROUP.$groupSuffix"
        }
        val direct = project.rootProject.findProject(modulePath)
        if (direct != null &&
            direct !== project &&
            isKNodeReactorProject(project.rootProject, direct, expectedGroup)
        ) {
            return direct
        }
        return "$expectedGroup:$artifactId:$version"
    }

    private fun isKNodeReactorProject(
        root: Project,
        candidate: Project,
        expectedGroup: String
    ): Boolean {
        val candidateGroup = candidate.group.toString()
        if (candidateGroup == expectedGroup || candidateGroup == DEFAULT_MAVEN_GROUP) return true
        if (root.group.toString() == DEFAULT_MAVEN_GROUP) return true
        return root.name == "knode"
    }

    /**
     * Computes the exact Kotlin target registration plan (names + JS environment kind) from [backends].
     */
    open fun resolveKotlinTargetNames(backends: KNodeBackendsConfig): List<String> =
        backends.describeEnabledTargets().flatMap { it.kotlinTargetNames }.distinct()

    /**
     * Eagerly registers enabled KMP targets and native executables during build-script evaluation
     * before KGP finalizes DSL / binary side effects (`*Binaries` tasks). Safe to invoke repeatedly.
     */
    open fun configureTargetsAndBinariesEarly(
        project: Project,
        extension: KNodeExtension
    ) {
        val kotlinExt = project.extensions.findByName("kotlin") ?: return
        configureCompilerOptions(kotlinExt)
        configureKotlinTargets(project, kotlinExt, extension)
        configureNativeBinariesAndLinks(project, kotlinExt, extension)
    }

    /**
     * Applies targets, hierarchy, dependencies, and compiler/linker flags to [project].
     */
    open fun configure(
        project: Project,
        extension: KNodeExtension,
        generatedBootstrapRoot: File? = null
    ) {
        val kotlinExt = project.extensions.findByName("kotlin")
            ?: throw GradleException(
                "Project '${project.path}' must apply 'org.jetbrains.kotlin.multiplatform' before configuring KNode backends."
            )

        configureCompilerOptions(kotlinExt)
        configureKotlinTargets(project, kotlinExt, extension)
        configureSourceSetsAndDependencies(project, kotlinExt, extension, generatedBootstrapRoot)
        configureNativeBinariesAndLinks(project, kotlinExt, extension)
    }

    protected open fun configureCompilerOptions(kotlinExt: Any) {
        if (!configuredCompilerOptsExtSet.add(kotlinExt)) return
        val compilerOptsMethod = findNoArgMethod(kotlinExt.javaClass, "getCompilerOptions")
            ?: return
        val compilerOpts = compilerOptsMethod.invoke(kotlinExt) ?: return
        val freeArgsMethod = findNoArgMethod(compilerOpts.javaClass, "getFreeCompilerArgs")
            ?: return
        val freeArgs = freeArgsMethod.invoke(compilerOpts) ?: return
        val addMethod = freeArgs.javaClass.methods.firstOrNull {
            it.name == "add" &&
                it.parameterCount == 1 &&
                (it.parameterTypes[0] == Any::class.java || it.parameterTypes[0] == String::class.java)
        } ?: return
        addMethod.invoke(freeArgs, "-Xexpect-actual-classes")
    }

    protected open fun configureKotlinTargets(
        project: Project,
        kotlinExt: Any,
        extension: KNodeExtension
    ) {
        val backends = extension.backends
        val targetsContainer = findNoArgMethod(kotlinExt.javaClass, "getTargets")?.invoke(kotlinExt)
        val findTargetByName = targetsContainer?.javaClass?.methods?.firstOrNull {
            it.name == "findByName" && it.parameterCount == 1 && it.parameterTypes[0] == String::class.java
        }

        fun hasTarget(targetName: String): Boolean {
            if (targetsContainer == null || findTargetByName == null) return false
            return findTargetByName.invoke(targetsContainer, targetName) != null
        }

        if (backends.jvmEnabled && !hasTarget("jvm")) {
            invokeNoArgOrConfigure(kotlinExt, "jvm")
        }
        if (backends.androidEnabled) {
            configureAndroidTarget(project, kotlinExt, ::hasTarget)
            configureAndroidHostTestSourceSetTree(project, kotlinExt, extension)
        }
        if (backends.windowsEnabled) {
            if (backends.windowsX64 && !hasTarget("mingwX64")) invokeNoArgOrConfigure(kotlinExt, "mingwX64")
            if (backends.windowsArm64 && !hasTarget("mingwArm64")) invokeNoArgOrConfigure(kotlinExt, "mingwArm64")
            if (backends.windowsX32 && !hasTarget("mingwX86")) invokeNoArgOrConfigure(kotlinExt, "mingwX86")
        }
        if (backends.macosEnabled) {
            if (backends.macosArm64 && !hasTarget("macosArm64")) invokeNoArgOrConfigure(kotlinExt, "macosArm64")
            if (backends.macosX64 && !hasTarget("macosX64")) {
                try {
                    val created = invokeNoArgOrConfigure(kotlinExt, "macosX64")
                    if (created == null && !hasTarget("macosX64")) {
                        project.logger.warn(
                            "Skipping 'macosX64' Kotlin target on project '${project.path}': " +
                                "target factory 'macosX64()' is unavailable in this Kotlin Gradle Plugin version."
                        )
                    }
                } catch (err: ReflectiveOperationException) {
                    project.logger.warn(
                        "Skipping deprecated/removed 'macosX64' Kotlin target on project '${project.path}': " +
                            (err.cause?.message ?: err.message ?: err.javaClass.simpleName)
                    )
                }
            }
        }
        if (backends.linuxEnabled) {
            if (backends.linuxX64 && !hasTarget("linuxX64")) invokeNoArgOrConfigure(kotlinExt, "linuxX64")
            if (backends.linuxArm64 && !hasTarget("linuxArm64")) invokeNoArgOrConfigure(kotlinExt, "linuxArm64")
        }
        if (backends.iosEnabled || backends.ipadosEnabled) {
            if (backends.iosArm64 && !hasTarget("iosArm64")) invokeNoArgOrConfigure(kotlinExt, "iosArm64")
            if (backends.iosSimulatorArm64 && !hasTarget("iosSimulatorArm64")) {
                invokeNoArgOrConfigure(kotlinExt, "iosSimulatorArm64")
            }
            if (backends.iosX64 && !hasTarget("iosX64")) invokeNoArgOrConfigure(kotlinExt, "iosX64")
        }

        val disambiguate = backends.requiresDualWebAndNodeDisambiguation()
        if (backends.webEnabled) {
            if (backends.jsWebEnabled) {
                val targetName = if (disambiguate) "jsWeb" else "js"
                if (!hasTarget(targetName)) {
                    val jsTarget = invokeTargetFactory(kotlinExt, "js", targetName)
                    if (jsTarget != null) {
                        invokeNoArgOrConfigure(jsTarget, "browser")
                    }
                }
            }
            if (backends.wasmJsWebEnabled) {
                val targetName = if (disambiguate) "wasmJsWeb" else "wasmJs"
                if (!hasTarget(targetName)) {
                    val wasmTarget = invokeTargetFactory(kotlinExt, "wasmJs", targetName)
                    if (wasmTarget != null) {
                        invokeNoArgOrConfigure(wasmTarget, "browser")
                    }
                }
            }
        }
        if (backends.nodejsEnabled) {
            if (backends.jsNodeEnabled) {
                val targetName = if (disambiguate) "jsNode" else "js"
                if (!hasTarget(targetName)) {
                    val jsTarget = invokeTargetFactory(kotlinExt, "js", targetName)
                    if (jsTarget != null) {
                        invokeNoArgOrConfigure(jsTarget, "nodejs")
                    }
                }
            }
            if (backends.wasmJsNodeEnabled) {
                val targetName = if (disambiguate) "wasmJsNode" else "wasmJs"
                if (!hasTarget(targetName)) {
                    val wasmTarget = invokeTargetFactory(kotlinExt, "wasmJs", targetName)
                    if (wasmTarget != null) {
                        invokeNoArgOrConfigure(wasmTarget, "nodejs")
                    }
                }
            }
        }
    }

    protected open fun configureAndroidTarget(
        project: Project,
        kotlinExt: Any,
        hasTarget: (String) -> Boolean = { false }
    ) {
        val hasAndroidKmpLib = project.plugins.hasPlugin("com.android.kotlin.multiplatform.library")
        if (hasAndroidKmpLib) {
            if (!hasTarget("android")) {
                invokeNoArgOrConfigure(kotlinExt, "androidLibrary")
            }
        } else if (!hasTarget("android")) {
            invokeNoArgOrConfigure(kotlinExt, "androidTarget")
        }
    }

    protected open fun configureAndroidHostTestSourceSetTree(
        project: Project,
        kotlinExt: Any,
        extension: KNodeExtension
    ) {
        if (!extension.testing.enabled) return
        if (!project.plugins.hasPlugin("com.android.kotlin.multiplatform.library")) return
        val targetsContainer = findNoArgMethod(kotlinExt.javaClass, "getTargets")?.invoke(kotlinExt) ?: return
        val findTargetByName = targetsContainer.javaClass.methods.firstOrNull {
            it.name == "findByName" && it.parameterCount == 1 && it.parameterTypes[0] == String::class.java
        } ?: return
        val androidTarget = findTargetByName.invoke(targetsContainer, "android") ?: return
        if (!configuredAndroidHostTestTreeSet.add(androidTarget)) return

        val treeName = extension.testing.sourceSetTreeName.trim().ifEmpty { "jest" }
        val methods = androidTarget.javaClass.methods
        val withHostTestBuilderFn1 = methods.firstOrNull {
            it.name == "withHostTestBuilder" &&
                it.parameterCount == 1 &&
                Function1::class.java.isAssignableFrom(it.parameterTypes[0])
        }
        val withHostTestBuilderAction = if (withHostTestBuilderFn1 == null) {
            methods.firstOrNull {
                it.name == "withHostTestBuilder" &&
                    it.parameterCount == 1 &&
                    org.gradle.api.Action::class.java.isAssignableFrom(it.parameterTypes[0])
            }
        } else {
            null
        }
        if (withHostTestBuilderFn1 == null && withHostTestBuilderAction == null) return

        try {
            val configurable = if (withHostTestBuilderFn1 != null) {
                val callback: (Any) -> Unit = { builder ->
                    applyHostTestBuilderTreeName(builder, treeName)
                }
                withHostTestBuilderFn1.invoke(androidTarget, callback)
            } else {
                withHostTestBuilderAction!!.invoke(androidTarget, org.gradle.api.Action<Any> {
                    applyHostTestBuilderTreeName(this, treeName)
                })
            }
            if (configurable != null) {
                val cfgMethods = configurable.javaClass.methods
                val configureFn1 = cfgMethods.firstOrNull {
                    it.name == "configure" &&
                        it.parameterCount == 1 &&
                        Function1::class.java.isAssignableFrom(it.parameterTypes[0])
                }
                val configureAction = if (configureFn1 == null) {
                    cfgMethods.firstOrNull {
                        it.name == "configure" &&
                            it.parameterCount == 1 &&
                            org.gradle.api.Action::class.java.isAssignableFrom(it.parameterTypes[0])
                    }
                } else {
                    null
                }
                if (configureFn1 != null) {
                    val hostTestCfg: (Any) -> Unit = { hostTest ->
                        applyHostTestOptions(hostTest)
                    }
                    configureFn1.invoke(configurable, hostTestCfg)
                } else if (configureAction != null) {
                    configureAction.invoke(configurable, org.gradle.api.Action<Any> {
                        applyHostTestOptions(this)
                    })
                }
            }
        } catch (err: ReflectiveOperationException) {
            throw GradleException(
                "Incompatible AGP Android KMP withHostTestBuilder API on '${project.path}': " +
                    (err.cause?.message ?: err.message ?: err.javaClass.simpleName),
                err
            )
        }
    }

    private fun applyHostTestBuilderTreeName(builder: Any, treeName: String) {
        builder.javaClass.methods.firstOrNull {
            it.name == "setSourceSetTreeName" && it.parameterCount == 1 && it.parameterTypes[0] == String::class.java
        }?.invoke(builder, treeName)
    }

    private fun applyHostTestOptions(hostTest: Any) {
        hostTest.javaClass.methods.firstOrNull {
            it.name == "setIncludeAndroidResources" && it.parameterCount == 1
        }?.invoke(hostTest, true)
        hostTest.javaClass.methods.firstOrNull {
            it.name == "setReturnDefaultValues" && it.parameterCount == 1
        }?.invoke(hostTest, true)
    }

    protected open fun configureSourceSetsAndDependencies(
        project: Project,
        kotlinExt: Any,
        extension: KNodeExtension,
        generatedBootstrapRoot: File?
    ) {
        val backends = extension.backends
        val version = extension.knodeVersion
        val spiContext = buildSpiContext(project, extension)
        val extraBuiltinModules = KNodeExtensionContributorRegistry.collectRequiredBuiltinModules(spiContext)
        for (modName in extraBuiltinModules) {
            extension.modules.requireModule(modName, "spi-contributor")
        }
        val directModulePaths = extension.modules.directCompileGradlePaths()

        // 1. commonMain
        addDependency(project, kotlinExt, "commonMain", resolveModuleDependency(project, ":common", version))
        val lazyModules = extension.modules.lazyStagedSharedModules()
        if (!extension.modules.lazyLoadModules) {
            for (modulePath in directModulePaths) {
                addDependency(project, kotlinExt, "commonMain", resolveModuleDependency(project, modulePath, version))
            }
        } else {
            // In lazy NJS mode, keep :modules:* out of commonMain & native compile graphs while wiring JVM/Android runtime.
            if (backends.jvmEnabled && project.configurations.findByName("jvmRuntimeOnly") != null) {
                for (mod in lazyModules) {
                    project.dependencies.add("jvmRuntimeOnly", resolveModuleDependency(project, mod.gradleProjectPath, version))
                }
            }
            if (backends.androidEnabled && project.configurations.findByName("androidRuntimeOnly") != null) {
                for (mod in lazyModules) {
                    project.dependencies.add("androidRuntimeOnly", resolveModuleDependency(project, mod.gradleProjectPath, version))
                }
            }
        }

        val commonExtensions = extension.extensions.enabledExtensionModulePathsForTarget(KNodeTargetScope.WEB)
        for (extPath in commonExtensions) {
            addDependency(project, kotlinExt, "commonMain", resolveModuleDependency(project, extPath, version))
        }
        val spiCommonExtensions = KNodeExtensionContributorRegistry.collectAdditionalGradleDependencies(
            KNodeTargetScope.WEB,
            spiContext
        ).filter { it !in commonExtensions }
        for (extPath in spiCommonExtensions) {
            addDependency(project, kotlinExt, "commonMain", resolveModuleDependency(project, extPath, version))
        }

        // 2. Platform-specific runtimes and restricted server/system extensions
        val allCommonExtensions = (commonExtensions + spiCommonExtensions).toSet()
        val baseSystemExtensions = extension.extensions.enabledExtensionModulePathsForTarget(KNodeTargetScope.SYSTEM_COMMON)
        val spiSystemExtensions = KNodeExtensionContributorRegistry.collectAdditionalGradleDependencies(
            KNodeTargetScope.SYSTEM_COMMON,
            spiContext
        )
        val systemExtensionPaths = (baseSystemExtensions + spiSystemExtensions)
            .distinct()
            .filter { it !in allCommonExtensions }

        if (backends.jvmEnabled) {
            addDependency(project, kotlinExt, "jvmMain", resolveModuleDependency(project, ":system", version))
            addDependency(project, kotlinExt, "jvmMain", resolveModuleDependency(project, ":jvm", version))
            if (backends.desktopJvmEnabled) {
                addDependency(project, kotlinExt, "jvmMain", resolveModuleDependency(project, ":desktop", version))
            }
            for (extPath in systemExtensionPaths) {
                addDependency(project, kotlinExt, "jvmMain", resolveModuleDependency(project, extPath, version))
            }
            if (generatedBootstrapRoot != null) {
                addKotlinSrcDir(kotlinExt, "jvmMain", File(generatedBootstrapRoot, KNodeTargetScope.JVM.id))
            }
        }

        if (backends.androidEnabled) {
            addDependency(project, kotlinExt, "androidMain", resolveModuleDependency(project, ":system", version))
            addDependency(project, kotlinExt, "androidMain", resolveModuleDependency(project, ":jvm", version))
            addDependency(project, kotlinExt, "androidMain", resolveModuleDependency(project, ":mobile", version))
            for (extPath in systemExtensionPaths) {
                addDependency(project, kotlinExt, "androidMain", resolveModuleDependency(project, extPath, version))
            }
            if (generatedBootstrapRoot != null) {
                addKotlinSrcDir(kotlinExt, "androidMain", File(generatedBootstrapRoot, KNodeTargetScope.ANDROID.id))
            }
        }

        if (backends.windowsEnabled) {
            configureNativeDesktopDependencies(
                project, kotlinExt, extension, systemExtensionPaths,
                KNodeTargetScope.WINDOWS, listOf("mingwX64Main", "mingwArm64Main", "mingwX86Main"),
                generatedBootstrapRoot
            )
        }
        if (backends.macosEnabled) {
            configureNativeDesktopDependencies(
                project, kotlinExt, extension, systemExtensionPaths,
                KNodeTargetScope.MACOS, listOf("macosArm64Main", "macosX64Main"),
                generatedBootstrapRoot
            )
        }
        if (backends.linuxEnabled) {
            configureNativeDesktopDependencies(
                project, kotlinExt, extension, systemExtensionPaths,
                KNodeTargetScope.LINUX, listOf("linuxX64Main", "linuxArm64Main"),
                generatedBootstrapRoot
            )
        }
        if (backends.iosEnabled || backends.ipadosEnabled) {
            val iosTargets = listOf("iosArm64Main", "iosSimulatorArm64Main", "iosX64Main")
            for (ss in iosTargets) {
                addDependencyIfExists(project, kotlinExt, ss, resolveModuleDependency(project, ":system", version))
                addDependencyIfExists(project, kotlinExt, ss, resolveModuleDependency(project, ":apple", version))
                addDependencyIfExists(project, kotlinExt, ss, resolveModuleDependency(project, ":mobile", version))
                for (extPath in systemExtensionPaths) {
                    addDependencyIfExists(project, kotlinExt, ss, resolveModuleDependency(project, extPath, version))
                }
                if (generatedBootstrapRoot != null) {
                    addKotlinSrcDirIfExists(kotlinExt, ss, File(generatedBootstrapRoot, KNodeTargetScope.IOS.id))
                }
            }
        }

        val disambiguate = backends.requiresDualWebAndNodeDisambiguation()
        if (backends.webEnabled) {
            val webSourceSets = buildList {
                if (backends.jsWebEnabled) add(if (disambiguate) "jsWebMain" else "jsMain")
                if (backends.wasmJsWebEnabled) add(if (disambiguate) "wasmJsWebMain" else "wasmJsMain")
            }
            for (ss in webSourceSets) {
                addDependencyIfExists(project, kotlinExt, ss, resolveModuleDependency(project, ":web", version))
                if (generatedBootstrapRoot != null) {
                    addKotlinSrcDirIfExists(kotlinExt, ss, File(generatedBootstrapRoot, KNodeTargetScope.WEB.id))
                }
            }
        }
        if (backends.nodejsEnabled) {
            val nodeSourceSets = buildList {
                if (backends.jsNodeEnabled) add(if (disambiguate) "jsNodeMain" else "jsMain")
                if (backends.wasmJsNodeEnabled) add(if (disambiguate) "wasmJsNodeMain" else "wasmJsMain")
            }
            for (ss in nodeSourceSets) {
                addDependencyIfExists(project, kotlinExt, ss, resolveModuleDependency(project, ":nodejs", version))
                for (extPath in systemExtensionPaths) {
                    addDependencyIfExists(project, kotlinExt, ss, resolveModuleDependency(project, extPath, version))
                }
                if (generatedBootstrapRoot != null) {
                    addKotlinSrcDirIfExists(kotlinExt, ss, File(generatedBootstrapRoot, KNodeTargetScope.NODEJS.id))
                }
            }
        }

        // 3. Jest testing framework wiring (zero JUnit / zero kotlin.test!)
        if (extension.testing.enabled && extension.testing.autoAddJestCoreDependency && project.path != ":jest:core") {
            val jestDep = resolveModuleDependency(project, ":jest:core", version)
            val treeName = extension.testing.sourceSetTreeName.trim().ifEmpty { "jest" }
            val treeCap = treeName.replaceFirstChar { it.uppercaseChar() }
            addDependencyIfAbsent(project, kotlinExt, "common$treeCap", jestDep)
            if (extension.testing.allowLegacyTestSourceSets) {
                addDependencyIfAbsent(project, kotlinExt, "commonTest", jestDep)
            }
        }

        // 4. Custom user sourceSet blocks
        for ((ssName, spec) in extension.sourceSets.configuredSpecs()) {
            for (srcDir in spec.configuredKotlinSrcDirs()) {
                addKotlinSrcDirIfExists(kotlinExt, ssName, srcDir)
            }
            for (depAction in spec.configuredDependencyActions()) {
                configureSourceSetDependenciesAction(project, kotlinExt, ssName, depAction)
            }
        }
    }

    protected open fun configureNativeDesktopDependencies(
        project: Project,
        kotlinExt: Any,
        extension: KNodeExtension,
        systemExtensionPaths: List<String>,
        scope: KNodeTargetScope,
        candidateSourceSets: List<String>,
        generatedBootstrapRoot: File?
    ) {
        val version = extension.knodeVersion
        for (ss in candidateSourceSets) {
            addDependencyIfExists(project, kotlinExt, ss, resolveModuleDependency(project, ":system", version))
            addDependencyIfExists(project, kotlinExt, ss, resolveModuleDependency(project, ":desktop", version))
            if (scope == KNodeTargetScope.MACOS) {
                addDependencyIfExists(project, kotlinExt, ss, resolveModuleDependency(project, ":apple", version))
            }
            for (extPath in systemExtensionPaths) {
                addDependencyIfExists(project, kotlinExt, ss, resolveModuleDependency(project, extPath, version))
            }
            if (generatedBootstrapRoot != null) {
                addKotlinSrcDirIfExists(kotlinExt, ss, File(generatedBootstrapRoot, scope.id))
            }
        }
    }

    protected open fun configureNativeBinariesAndLinks(
        project: Project,
        kotlinExt: Any,
        extension: KNodeExtension
    ) {
        if (extension.isLibrary) return
        val targetsContainer = findNoArgMethod(kotlinExt.javaClass, "getTargets")?.invoke(kotlinExt) ?: return
        val asMap = findNoArgMethod(targetsContainer.javaClass, "getAsMap")?.invoke(targetsContainer) as? Map<*, *>
            ?: return
        val baseName = extension.app.baseName.trim().ifEmpty { project.name }

        for ((rawName, targetObj) in asMap) {
            val targetName = rawName?.toString() ?: continue
            val target = targetObj ?: continue
            if (!isNativeExecutableTargetName(targetName)) continue

            val binariesGetter = findNoArgMethod(target.javaClass, "getBinaries") ?: continue
            val binaries = binariesGetter.invoke(target) ?: continue
            val existingExec = invokeExecutableBinaryDsl(binaries, baseName, targetName, extension)
            if (existingExec != null && KNodeNativeSharedLibraryCatalog.isWindowsKonanTarget(targetName)) {
                appendLinkerOpts(existingExec, WINDOWS_LINKER_FLAGS)
            }
        }
    }

    protected open fun isNativeExecutableTargetName(targetName: String): Boolean =
        targetName.startsWith("mingw") ||
            targetName.startsWith("linux") ||
            targetName.startsWith("macos")

    protected open fun buildSpiContext(project: Project, extension: KNodeExtension): KNodeExtensionBuildContext {
        val enabledPaths = extension.extensions.enabledExtensionModulePaths()
        return KNodeExtensionBuildContext(
            projectRootDir = project.projectDir,
            projectName = project.name,
            appId = extension.app.appId,
            appName = extension.app.appName,
            appVersion = extension.app.appVersion,
            baseName = extension.app.baseName,
            generatedPackageName = extension.app.resolveGeneratedPackageName(),
            enabledExtensionModulePaths = enabledPaths,
            customExtensionModulePaths = extension.extensions.customModulePaths,
            enabledTargetScopes = extension.backends.enabledTargetScopes().toSet(),
            extensionOptions = extension.extensions.extensionOptions
        )
    }

    private fun invokeExecutableBinaryDsl(
        binaries: Any,
        baseName: String,
        targetName: String,
        extension: KNodeExtension
    ): Any? {
        val entryPointStr = extension.app.entryPoint.trim().ifEmpty { "main" }
        val linkerOptsList = buildList {
            if (KNodeNativeSharedLibraryCatalog.isWindowsKonanTarget(targetName)) {
                addAll(WINDOWS_LINKER_FLAGS)
            }
            for (extraLib in extension.nativeLibraries) {
                val matchesScope = extraLib.targetScopes.isEmpty() ||
                    extraLib.targetScopes.any { targetName.startsWith(it, ignoreCase = true) }
                if (matchesScope) {
                    addAll(extraLib.linkerOpts)
                }
            }
        }

        val configureAction = Action<Any> {
            val exe = this
            exe.javaClass.methods.firstOrNull {
                it.name == "setBaseName" && it.parameterCount == 1
            }?.invoke(exe, baseName)
            exe.javaClass.methods.firstOrNull {
                it.name == "setEntryPoint" && it.parameterCount == 1
            }?.invoke(exe, entryPointStr)
            if (linkerOptsList.isNotEmpty()) {
                appendLinkerOpts(exe, linkerOptsList)
            }
        }

        val findExec = binaries.javaClass.methods.firstOrNull {
            it.name == "findExecutable" &&
                it.parameterCount == 1 &&
                it.parameterTypes[0] == String::class.java
        }
        val existingDebug = findExec?.invoke(binaries, "DEBUG")
        val existingRelease = findExec?.invoke(binaries, "RELEASE")
        if (existingDebug == null && existingRelease == null) {
            binaries.javaClass.methods.firstOrNull {
                it.name == "executable" &&
                    it.parameterCount == 1 &&
                    Action::class.java.isAssignableFrom(it.parameterTypes[0])
            }?.invoke(binaries, configureAction)
        } else {
            existingDebug?.let { configureAction.execute(it) }
            existingRelease?.let { configureAction.execute(it) }
        }
        return existingDebug ?: existingRelease
    }

    private fun appendLinkerOpts(binaryObj: Any, flags: List<String>) {
        val getter = findNoArgMethod(binaryObj.javaClass, "getLinkerOpts") ?: return
        val list = getter.invoke(binaryObj) as? MutableList<*> ?: return
        @Suppress("UNCHECKED_CAST")
        val stringList = list as MutableList<String>
        for (flag in flags) {
            if (flag !in stringList) {
                stringList.add(flag)
            }
        }
    }

    private fun invokeNoArgOrConfigure(receiver: Any, methodName: String): Any? {
        val noArg = receiver.javaClass.methods.firstOrNull {
            it.name == methodName && it.parameterCount == 0
        }
        if (noArg != null) {
            return noArg.invoke(receiver)
        }
        return null
    }

    private fun invokeTargetFactory(kotlinExt: Any, methodName: String, targetName: String): Any? {
        val noArgDefault = targetName == methodName
        if (noArgDefault) {
            return invokeNoArgOrConfigure(kotlinExt, methodName)
        }
        val namedMethod = kotlinExt.javaClass.methods.firstOrNull {
            it.name == methodName &&
                it.parameterCount == 1 &&
                it.parameterTypes[0] == String::class.java
        }
        if (namedMethod != null) {
            return namedMethod.invoke(kotlinExt, targetName)
        }
        return invokeNoArgOrConfigure(kotlinExt, methodName)
    }

    private fun findNamedSourceSet(kotlinExt: Any, sourceSetName: String): Any? {
        val container = findNoArgMethod(kotlinExt.javaClass, "getSourceSets")?.invoke(kotlinExt) ?: return null
        val findByName = container.javaClass.methods.firstOrNull {
            it.name == "findByName" && it.parameterCount == 1 && it.parameterTypes[0] == String::class.java
        } ?: return null
        return findByName.invoke(container, sourceSetName)
    }

    private fun addDependency(project: Project, kotlinExt: Any, sourceSetName: String, dependencyNotation: Any) {
        addDependencyIfExists(project, kotlinExt, sourceSetName, dependencyNotation)
    }

    private fun addDependencyIfAbsent(
        project: Project,
        kotlinExt: Any,
        sourceSetName: String,
        dependencyNotation: Any
    ) {
        val ss = findNamedSourceSet(kotlinExt, sourceSetName) ?: return
        val getImplCfg = findNoArgMethod(ss.javaClass, "getImplementationConfigurationName") ?: return
        val cfgName = getImplCfg.invoke(ss) as? String ?: return
        val cfg = project.configurations.findByName(cfgName) ?: return
        val alreadyPresent = cfg.dependencies.any { dep ->
            when (dependencyNotation) {
                is Project -> dep is org.gradle.api.artifacts.ProjectDependency && dep.path == dependencyNotation.path
                is String -> "${dep.group}:${dep.name}:${dep.version}" == dependencyNotation ||
                    "${dep.group}:${dep.name}" == dependencyNotation.substringBeforeLast(':')
                else -> false
            }
        }
        if (!alreadyPresent) {
            project.dependencies.add(cfgName, dependencyNotation)
        }
    }

    private fun addDependencyIfExists(
        project: Project,
        kotlinExt: Any,
        sourceSetName: String,
        dependencyNotation: Any
    ) {
        val ss = findNamedSourceSet(kotlinExt, sourceSetName) ?: return
        val getImplCfg = findNoArgMethod(ss.javaClass, "getImplementationConfigurationName") ?: return
        val cfgName = getImplCfg.invoke(ss) as? String ?: return
        if (project.configurations.findByName(cfgName) != null) {
            project.dependencies.add(cfgName, dependencyNotation)
        }
    }

    private fun addKotlinSrcDir(kotlinExt: Any, sourceSetName: String, dir: Any) {
        addKotlinSrcDirIfExists(kotlinExt, sourceSetName, dir)
    }

    private fun addKotlinSrcDirIfExists(kotlinExt: Any, sourceSetName: String, dir: Any) {
        val ss = findNamedSourceSet(kotlinExt, sourceSetName) ?: return
        val kotlinDirSet = findNoArgMethod(ss.javaClass, "getKotlin")?.invoke(ss) ?: return
        val srcDirMethod = kotlinDirSet.javaClass.methods.firstOrNull {
            it.name == "srcDir" && it.parameterCount == 1
        }
        srcDirMethod?.invoke(kotlinDirSet, dir)
    }

    private fun configureSourceSetDependenciesAction(
        project: Project,
        kotlinExt: Any,
        sourceSetName: String,
        action: org.gradle.api.Action<org.gradle.api.artifacts.dsl.DependencyHandler>
    ) {
        findNamedSourceSet(kotlinExt, sourceSetName) ?: return
        action.execute(project.dependencies)
    }

    private fun findNoArgMethod(clazz: Class<*>, name: String): Method? =
        clazz.methods.firstOrNull { it.name == name && it.parameterCount == 0 }

    companion object {
        const val DEFAULT_MAVEN_GROUP = "com.nexustools.knode"

        private val configuredCompilerOptsExtSet: MutableSet<Any> =
            Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

        private val configuredAndroidHostTestTreeSet: MutableSet<Any> =
            Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

        val WINDOWS_LINKER_FLAGS = listOf(
            "-Wl,--allow-multiple-definition",
            "-lbcrypt",
            "-lws2_32",
            "-liphlpapi",
            "-lcrypt32",
            "-lsecur32",
            "-luserenv",
            "-ldnsapi",
            "-lpsapi",
            "-lwinhttp",
            "-lole32"
        )
    }
}
