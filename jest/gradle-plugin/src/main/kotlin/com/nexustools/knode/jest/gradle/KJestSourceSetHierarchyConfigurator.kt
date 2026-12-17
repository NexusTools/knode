package com.nexustools.knode.jest.gradle

import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.plugins.ide.idea.model.IdeaModel
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.KotlinCompilation
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType
import org.jetbrains.kotlin.gradle.plugin.KotlinSourceSet
import org.jetbrains.kotlin.gradle.plugin.KotlinSourceSetTree
import java.io.File

/**
 * Configures isolated `KotlinSourceSetTree("jest")` (or custom `treeName`) compilations and
 * shared source sets (`commonJest`, `nativeJest`, `appleJest`, `webJest`, etc.) without
 * mutating `commonMain`/`nativeMain` default hierarchies or creating legacy `kjestTest` compilations.
 */
object KJestSourceSetHierarchyConfigurator {
    fun ensureDefaultHierarchyAppliedIfNeeded(
        project: Project,
        kmp: KotlinMultiplatformExtension,
        allowedSourceSetTreeSuffixes: List<String> = emptyList()
    ) {
        val hasAppliedTemplates = try {
            val hierarchyGetter = kmp.javaClass.methods.firstOrNull {
                (it.name == "getHierarchy" || it.name.startsWith("getHierarchy\$")) && it.parameterCount == 0
            } ?: throw GradleException(
                "Incompatible Kotlin Gradle Plugin API on ${kmp.javaClass.name}: missing getHierarchy() method"
            )
            val hierarchyObj = hierarchyGetter.invoke(kmp)
            val templatesGetter = hierarchyObj?.javaClass?.methods?.firstOrNull {
                it.name == "getAppliedTemplates" && it.parameterCount == 0
            }
            val templates = templatesGetter?.invoke(hierarchyObj) as? Collection<*>
            templates != null && templates.isNotEmpty()
        } catch (err: ReflectiveOperationException) {
            throw GradleException(
                "Failed to inspect Kotlin Multiplatform hierarchy templates on '${project.path}': ${err.message}",
                err
            )
        }
        if (hasAppliedTemplates) return

        val applyProp = project.providers.gradleProperty("kotlin.mpp.applyDefaultHierarchyTemplate").orNull
        if (applyProp.equals("false", ignoreCase = true)) return

        val hasManualNonJestHierarchy = kmp.sourceSets.any { ss ->
            !ss.name.endsWith("Jest") &&
                allowedSourceSetTreeSuffixes.none { suffix -> suffix.isNotBlank() && ss.name.endsWith(suffix.trim()) } &&
                ss.dependsOn.isNotEmpty()
        }
        if (hasManualNonJestHierarchy) return

        kmp.applyDefaultHierarchyTemplate()
    }

    fun tryReclassifyAndroidHostTestTree(
        hostTestComp: KotlinCompilation<*>,
        treeName: String,
        allowedSourceSetTreeSuffixes: List<String> = emptyList()
    ): Boolean {
        if (isCompilationInTree(hostTestComp, treeName)) {
            return true
        }
        val currentTree = resolveCompilationTreeName(hostTestComp)
        if (currentTree != null &&
            currentTree != "test" &&
            currentTree != "hostTest" &&
            currentTree != "androidHostTest" &&
            currentTree != treeName
        ) {
            return false
        }
        if (hostTestComp.defaultSourceSet.dependsOn.any {
            it.name == "commonTest" ||
                it.name.endsWith("Test") ||
                it.name.endsWith("Jest") ||
                allowedSourceSetTreeSuffixes.any { suffix -> suffix.isNotBlank() && it.name.endsWith(suffix.trim()) }
        }) {
            return false
        }
        return try {
            val cl = hostTestComp.javaClass.classLoader
            val classifierKt = Class.forName(
                "org.jetbrains.kotlin.gradle.plugin.hierarchy.KotlinSourceSetTreeClassifierKt",
                true,
                cl
            )
            val classifierCls = Class.forName(
                "org.jetbrains.kotlin.gradle.plugin.hierarchy.KotlinSourceSetTreeClassifier",
                true,
                cl
            )
            val nameClassifierCls = Class.forName(
                "org.jetbrains.kotlin.gradle.plugin.hierarchy.KotlinSourceSetTreeClassifier\$Name",
                true,
                cl
            )
            val setter = classifierKt.methods.firstOrNull {
                it.name == "setSourceSetTreeClassifier" && it.parameterCount == 2
            } ?: throw GradleException(
                "Incompatible Kotlin Gradle Plugin API: KotlinSourceSetTreeClassifierKt.setSourceSetTreeClassifier not found"
            )
            val nameInstance = nameClassifierCls.getConstructor(String::class.java).newInstance(treeName)
            check(classifierCls.isInstance(nameInstance))
            setter.invoke(null, hostTestComp, nameInstance)
            true
        } catch (err: ReflectiveOperationException) {
            throw GradleException(
                "Failed to reclassify Android hostTest compilation '${hostTestComp.name}' to tree '$treeName': ${err.message}",
                err
            )
        }
    }

    fun isCompilationInTree(
        compilation: KotlinCompilation<*>,
        treeName: String
    ): Boolean = resolveCompilationTreeName(compilation) == treeName

    private fun resolveCompilationTreeName(compilation: KotlinCompilation<*>): String? {
        return try {
            val cl = compilation.javaClass.classLoader
            val classifierKt = Class.forName(
                "org.jetbrains.kotlin.gradle.plugin.hierarchy.KotlinSourceSetTreeClassifierKt",
                true,
                cl
            )
            val getter = classifierKt.methods.firstOrNull {
                it.name == "getSourceSetTreeClassifier" && it.parameterCount == 1
            } ?: throw GradleException(
                "Incompatible Kotlin Gradle Plugin API: KotlinSourceSetTreeClassifierKt.getSourceSetTreeClassifier not found"
            )
            val classifier = getter.invoke(null, compilation) ?: return null
            when (classifier.javaClass.simpleName) {
                "Name" -> classifier.javaClass.getMethod("getName").invoke(classifier) as? String
                "Default" -> compilation.name
                "Property" -> {
                    val prop = classifier.javaClass.getMethod("getProperty").invoke(classifier)
                    val value = prop?.javaClass?.getMethod("getOrNull")?.invoke(prop)
                    value?.javaClass?.getMethod("getName")?.invoke(value) as? String
                }
                else -> null
            }
        } catch (err: ReflectiveOperationException) {
            throw GradleException(
                "Failed to inspect Kotlin source-set tree classifier for '${compilation.name}': ${err.message}",
                err
            )
        }
    }

    fun registerIdeaTestRoots(
        project: Project,
        kotlinDirs: Collection<File>,
        resourceDirs: Collection<File>
    ) {
        if (kotlinDirs.isEmpty() && resourceDirs.isEmpty()) return
        project.plugins.withId("idea") {
            project.extensions.findByType(IdeaModel::class.java)?.let { idea ->
                if (kotlinDirs.isNotEmpty()) {
                    idea.module.testSources.from(kotlinDirs)
                }
                if (resourceDirs.isNotEmpty()) {
                    idea.module.testResources.from(resourceDirs)
                }
            }
        }
    }

    fun configureKmpJestTree(
        project: Project,
        kmp: KotlinMultiplatformExtension,
        extension: KJestExtension,
        treeName: String,
        allowLegacyBridge: Boolean
    ): Map<String, KotlinCompilation<*>> {
        ensureDefaultHierarchyAppliedIfNeeded(
            project = project,
            kmp = kmp,
            allowedSourceSetTreeSuffixes = extension.allowedSourceSetTreeSuffixes.getOrElse(emptyList())
        )

        kmp.applyHierarchyTemplate {
            withSourceSetTree(KotlinSourceSetTree(treeName))
            common {
                withCompilations { true }
                group("native") {
                    withNative()
                    group("apple") {
                        withApple()
                        group("ios") { withIos() }
                        group("tvos") { withTvos() }
                        group("watchos") { withWatchos() }
                        group("macos") { withMacos() }
                    }
                    group("linux") { withLinux() }
                    group("mingw") { withMingw() }
                    group("androidNative") { withAndroidNative() }
                }
                group("web") {
                    withJs()
                    withWasmJs()
                }
            }
        }

        val treeCap = treeName.replaceFirstChar { it.uppercaseChar() }
        val commonTreeSs = kmp.sourceSets.maybeCreate("common$treeCap")

        val result = linkedMapOf<String, KotlinCompilation<*>>()
        for (target in kmp.targets.toList()) {
            if (target.name == "metadata") continue
            if (target.platformType == KotlinPlatformType.androidJvm || target.name == "android") continue
            val mainComp = target.compilations.findByName("main") ?: continue
            val comp = target.compilations.maybeCreate(treeName)
            if (mainComp !in comp.associatedCompilations) {
                comp.associateWith(mainComp)
            }
            result[target.name] = comp
        }

        if (extension.autoAddJestCoreDependency.getOrElse(true) && project.path != ":jest:core") {
            addJestCoreDependency(project, commonTreeSs.implementationConfigurationName)
        }

        if (allowLegacyBridge) {
            val commonTestSs = kmp.sourceSets.findByName("commonTest")
            if (commonTestSs != null) {
                mirrorSourceSet(project, commonTestSs, commonTreeSs)
            }
            for ((_, jestComp) in result) {
                val testComp = jestComp.target.compilations.findByName("test") ?: continue
                mirrorCompilationLegacyTest(project, kmp, testComp, jestComp, treeCap)
            }
        }

        val ideaKotlinDirs = linkedSetOf<File>()
        val ideaResourceDirs = linkedSetOf<File>()
        for (ss in kmp.sourceSets) {
            if (ss.name == treeName || ss.name.endsWith(treeCap)) {
                ideaKotlinDirs.addAll(ss.kotlin.srcDirs)
                ideaResourceDirs.addAll(ss.resources.srcDirs)
            }
        }
        registerIdeaTestRoots(project, ideaKotlinDirs, ideaResourceDirs)

        return result
    }

    fun configureJvmJestCompilation(
        project: Project,
        jvmExt: KotlinJvmProjectExtension,
        extension: KJestExtension,
        treeName: String,
        allowLegacyBridge: Boolean
    ): KotlinCompilation<*> {
        val mainComp = jvmExt.target.compilations.getByName("main")
        val comp = jvmExt.target.compilations.maybeCreate(treeName)
        if (mainComp !in comp.associatedCompilations) {
            comp.associateWith(mainComp)
        }

        if (extension.autoAddJestCoreDependency.getOrElse(true) && project.path != ":jest:core") {
            addJestCoreDependency(project, comp.defaultSourceSet.implementationConfigurationName)
        }

        if (allowLegacyBridge) {
            val testComp = jvmExt.target.compilations.findByName("test")
            if (testComp != null) {
                mirrorSourceSet(project, testComp.defaultSourceSet, comp.defaultSourceSet)
                extendCompilationConfigurations(project, testComp, comp)
            }
        }

        registerIdeaTestRoots(
            project = project,
            kotlinDirs = comp.defaultSourceSet.kotlin.srcDirs,
            resourceDirs = comp.defaultSourceSet.resources.srcDirs
        )

        return comp
    }

    internal fun addJestCoreDependency(project: Project, configurationName: String) {
        if (project.path == ":jest:core") return
        val cfg = project.configurations.findByName(configurationName) ?: return
        val inReactor = project.rootProject.findProject(":jest:core")
        val notation: Any = inReactor ?: "com.nexustools.knode.jest:core:${resolvePluginVersion()}"
        project.dependencies.add(cfg.name, notation)
    }

    internal fun mirrorSourceSet(
        project: Project,
        sourceSs: KotlinSourceSet,
        targetSs: KotlinSourceSet
    ) {
        if (sourceSs === targetSs) return
        val ownKotlin = targetSs.kotlin.srcDirs.toSet()
        val ownResources = targetSs.resources.srcDirs.toSet()
        val buildDirPath = project.layout.buildDirectory.get().asFile.absoluteFile.normalize().path

        targetSs.kotlin.srcDirs(
            project.provider {
                sourceSs.kotlin.srcDirs.filter { dir ->
                    val norm = dir.absoluteFile.normalize().path
                    dir !in ownKotlin &&
                        norm != buildDirPath &&
                        !norm.startsWith(buildDirPath + File.separator)
                }
            }
        )
        targetSs.resources.srcDirs(
            project.provider {
                sourceSs.resources.srcDirs.filter { dir ->
                    val norm = dir.absoluteFile.normalize().path
                    dir !in ownResources &&
                        norm != buildDirPath &&
                        !norm.startsWith(buildDirPath + File.separator)
                }
            }
        )

        extendSourceSetConfigurations(project, sourceSs, targetSs)
    }

    private fun mirrorCompilationLegacyTest(
        project: Project,
        kmp: KotlinMultiplatformExtension,
        testComp: KotlinCompilation<*>,
        jestComp: KotlinCompilation<*>,
        treeCap: String
    ) {
        val testSs = testComp.defaultSourceSet
        val jestSs = jestComp.defaultSourceSet
        mirrorSourceSet(project, testSs, jestSs)

        for (ss in testComp.allKotlinSourceSets) {
            if (ss === testSs || ss.name == "commonTest") continue
            val mappedName = if (ss.name.endsWith("Test")) {
                ss.name.removeSuffix("Test") + treeCap
            } else {
                null
            }
            val mappedTargetSs = mappedName?.let { kmp.sourceSets.findByName(it) }
            if (mappedTargetSs != null) {
                mirrorSourceSet(project, ss, mappedTargetSs)
            } else {
                mirrorSourceSet(project, ss, jestSs)
            }
        }

        extendCompilationConfigurations(project, testComp, jestComp)
    }

    private fun extendSourceSetConfigurations(
        project: Project,
        sourceSs: KotlinSourceSet,
        targetSs: KotlinSourceSet
    ) {
        val pairs = listOf(
            targetSs.implementationConfigurationName to sourceSs.implementationConfigurationName,
            targetSs.compileOnlyConfigurationName to sourceSs.compileOnlyConfigurationName,
            targetSs.runtimeOnlyConfigurationName to sourceSs.runtimeOnlyConfigurationName
        )
        for ((targetCfgName, srcCfgName) in pairs) {
            if (targetCfgName == srcCfgName) continue
            val targetCfg = project.configurations.findByName(targetCfgName)
            val srcCfg = project.configurations.findByName(srcCfgName)
            if (targetCfg != null && srcCfg != null && targetCfg !== srcCfg) {
                targetCfg.extendsFrom(srcCfg)
            }
        }
    }

    private fun extendCompilationConfigurations(
        project: Project,
        sourceComp: KotlinCompilation<*>,
        targetComp: KotlinCompilation<*>
    ) {
        val pairs = listOf(
            targetComp.compileDependencyConfigurationName to sourceComp.compileDependencyConfigurationName,
            targetComp.runtimeDependencyConfigurationName to sourceComp.runtimeDependencyConfigurationName
        )
        for ((targetCfgName, srcCfgName) in pairs) {
            if (targetCfgName != null && srcCfgName != null && targetCfgName != srcCfgName) {
                val targetCfg = project.configurations.findByName(targetCfgName)
                val srcCfg = project.configurations.findByName(srcCfgName)
                if (targetCfg != null && srcCfg != null && targetCfg !== srcCfg) {
                    targetCfg.extendsFrom(srcCfg)
                }
            }
        }
    }

    private fun resolvePluginVersion(): String =
        KJestSourceSetHierarchyConfigurator::class.java.`package`
            ?.implementationVersion
            ?.takeIf { it.isNotBlank() }
            ?: "0.1.0-SNAPSHOT"
}
