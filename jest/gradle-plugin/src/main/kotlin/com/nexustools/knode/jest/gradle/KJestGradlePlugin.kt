package com.nexustools.knode.jest.gradle

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.TaskProvider
import org.gradle.api.tasks.testing.AbstractTestTask
import org.gradle.api.tasks.testing.Test
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.KotlinCompilation
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType
import org.jetbrains.kotlin.gradle.plugin.KotlinTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeCompilation
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType
import org.jetbrains.kotlin.gradle.targets.js.dsl.KotlinJsBinaryMode
import org.jetbrains.kotlin.gradle.targets.js.ir.KotlinJsIrCompilation
import org.jetbrains.kotlin.gradle.targets.js.ir.KotlinJsIrTarget
import org.jetbrains.kotlin.gradle.targets.js.webpack.KotlinWebpack
import org.jetbrains.kotlin.gradle.targets.js.webpack.KotlinWebpackConfig
import org.jetbrains.kotlin.konan.target.KonanTarget
import java.io.File
import java.time.Duration

/**
 * Gradle plugin (`com.nexustools.knode.jest`) registering zero-JUnit test discovery and
 * execution tasks using canonical `jest(Platform)(Arch)?` naming (`jestJvm`, `jestAndroid`,
 * `jestWindowsX64`/`jestWindows`, `jestLinuxX64`/`jestLinuxArm64`/`jestLinux`,
 * `jestMacosArm64`/`jestMacosX64`/`jestMacos`, `jestIosSimulatorArm64`/`jestIosArm64`/`jestIosX64`/`jestIos`,
 * `jestNodeJs`/`jestNodeWasmJs`/`jestNode`, `jestWebJs`/`jestWebWasmJs`/`jestWeb`, and `jest`)
 * backed by an isolated `KotlinSourceSetTree("jest")` hierarchy.
 */
class KJestGradlePlugin : Plugin<Project> {
    private var configured = false

    override fun apply(project: Project) {
        val extension = project.extensions.findByType(KJestExtension::class.java)
            ?: project.extensions.create("kjest", KJestExtension::class.java)
        extension.enforceMainSourceHygiene.convention(
            project.provider {
                project.rootProject.name == "knode" ||
                    project.group.toString().startsWith("com.nexustools.knode")
            }
        )

        disableLegacyTestTasks(project)

        project.plugins.withId("org.jetbrains.kotlin.multiplatform") {
            val kmp = project.extensions.findByType(KotlinMultiplatformExtension::class.java) ?: return@withId
            kmp.targets.all {
                val target = this
                if (target.name == "metadata") return@all
                if (target.platformType == KotlinPlatformType.androidJvm || target.name == "android") return@all
                target.compilations.all {
                    val mainComp = this
                    if (mainComp.name != "main") return@all
                    if (extension.autoCreateCompilationTree.getOrElse(true) && extension.enabled.getOrElse(true)) {
                        val treeName = extension.sourceSetTreeName.orNull?.trim()?.takeIf { it.isNotEmpty() }
                            ?: DEFAULT_SOURCE_SET_TREE_NAME
                        val comp = target.compilations.maybeCreate(treeName)
                        if (mainComp !in comp.associatedCompilations) {
                            comp.associateWith(mainComp)
                        }
                    }
                }
            }
        }

        project.afterEvaluate {
            // When KNodeGradlePlugin (or a subclass like GenericUiGradlePlugin) is also applied,
            // it invokes ensureConfigured(project) after creating targets and syncing KJestExtension.
            if (!project.extensions.extraProperties.has(EXTRA_DEFER_TO_KNODE_PLUGIN)) {
                ensureConfigured(project)
            }
        }
    }

    /**
     * Marks [project] as managed by an outer KNode plugin that will call [ensureConfigured] once
     * KMP targets and extension settings have been finalized.
     */
    fun deferConfigurationToKNode(project: Project) {
        project.extensions.extraProperties.set(EXTRA_DEFER_TO_KNODE_PLUGIN, true)
    }

    /**
     * Registers canonical `jest*` tasks for all enabled targets in [project] (idempotent).
     */
    fun ensureConfigured(project: Project) {
        if (configured) return
        configured = true

        val extension = project.extensions.getByType(KJestExtension::class.java)
        val allowLegacyBridge = project.providers.gradleProperty("kjest.allowLegacyTestSourceSets")
            .orNull
            ?.toBooleanStrictOrNull()
            ?: extension.allowLegacyTestSourceSets.getOrElse(false)
        val treeName = extension.sourceSetTreeName.orNull?.trim()?.takeIf { it.isNotEmpty() }
            ?: DEFAULT_SOURCE_SET_TREE_NAME

        val verifyTask = if (extension.forbidLegacyJUnit.getOrElse(true)) {
            registerVerifyJestOnlyTestsTask(project, extension, allowLegacyBridge)
        } else {
            null
        }
        if (!extension.enabled.getOrElse(true)) {
            finalizeLegacyTestTaskDisabling(project)
            rewireCheckTask(project, aggregateTask = null, verifyTask = verifyTask)
            return
        }

        val prefix = extension.taskPrefix.getOrElse(DEFAULT_TASK_PREFIX).trim().ifEmpty { DEFAULT_TASK_PREFIX }
        val aggregateTask = project.tasks.register(prefix) {
            group = VERIFICATION_GROUP
            description = "Runs all host-runnable knode:jest tests across enabled targets"
        }

        val cliArgsProvider = buildCliArgsProvider(project, extension)
        val projectDirPath = project.projectDir.absolutePath
        val platformGroups = linkedMapOf<String, MutableList<TaskProvider<KJestExecTask>>>()

        val kmp = project.extensions.findByType(KotlinMultiplatformExtension::class.java)
        if (kmp != null) {
            configureMultiplatformTargets(
                project = project,
                kmp = kmp,
                prefix = prefix,
                treeName = treeName,
                allowLegacyBridge = allowLegacyBridge,
                extension = extension,
                aggregateTask = aggregateTask,
                platformGroups = platformGroups,
                cliArgsProvider = cliArgsProvider,
                projectDirPath = projectDirPath
            )
        } else {
            val jvmExt = project.extensions.findByType(KotlinJvmProjectExtension::class.java)
            if (jvmExt != null) {
                val jestComp = KJestSourceSetHierarchyConfigurator.configureJvmJestCompilation(
                    project = project,
                    jvmExt = jvmExt,
                    extension = extension,
                    treeName = treeName,
                    allowLegacyBridge = allowLegacyBridge
                )
                wireJvmLikeTarget(
                    project = project,
                    prefix = prefix,
                    taskSuffix = "Jvm",
                    jestComp = jestComp,
                    extension = extension,
                    aggregateTask = aggregateTask,
                    cliArgsProvider = cliArgsProvider,
                    projectDirPath = projectDirPath
                )
            }
        }

        registerPlatformAggregateTasks(project, prefix, platformGroups)

        val coverageProp = project.providers.gradleProperty("kjestCoverage")
            .orNull
            ?.equals("true", ignoreCase = true) == true
        if (coverageProp || extension.coverage.getOrElse(false)) {
            KJestCoverageConfigurator.configureJvmAndAndroidJacoco(project, prefix)
        }
        KJestCoverageConfigurator.configureJsAndNativeCoverage(project, extension)

        rewireCheckTask(project, aggregateTask, verifyTask)
        finalizeLegacyTestTaskDisabling(project)
    }

    private fun registerVerifyJestOnlyTestsTask(
        project: Project,
        extension: KJestExtension,
        allowLegacyBridge: Boolean
    ): TaskProvider<Task> {
        if (project.tasks.findByName(TASK_VERIFY_JEST_ONLY_TESTS) != null) {
            return project.tasks.named(TASK_VERIFY_JEST_ONLY_TESTS)
        }
        val srcDir = project.layout.projectDirectory.dir("src")
        project.tasks.register(TASK_VERIFY_JEST_ONLY_TESTS, KJestSourceVerificationTask::class.java) {
            group = VERIFICATION_GROUP
            description = "Verifies test sources use com.nexustools.knode.jest exclusively (no JUnit or kotlin.test)."
            if (srcDir.asFile.isDirectory) {
                srcRootDir.set(srcDir)
            }
            allowLegacyTestSourceSets.set(allowLegacyBridge)
            enforceAntiCheat.set(extension.enforceAntiCheat)
            skipAntiCheatForProject.set(
                project.path == ":jest:core" ||
                    project.path == ":jest:gradle-plugin" ||
                    project.providers.gradleProperty("kjest.skipAntiCheat")
                        .orNull
                        ?.equals("true", ignoreCase = true) == true
            )
            enforceMainSourceHygiene.set(extension.enforceMainSourceHygiene)
            skipMainSourceHygieneForProject.set(
                project.providers.gradleProperty("kjest.skipMainSourceHygiene")
                    .orNull
                    ?.equals("true", ignoreCase = true) == true
            )
            allowSkipModifierSelfTests.set(
                project.path == ":jest:core" ||
                    extension.allowSkipModifierSelfTests.getOrElse(false)
            )
            allowedSourceSetTreeSuffixes.set(extension.allowedSourceSetTreeSuffixes)
        }
        return project.tasks.named(TASK_VERIFY_JEST_ONLY_TESTS)
    }

    private fun disableLegacyTestTasks(project: Project) {
        project.tasks.configureEach {
            if (isLegacyTestTask(this)) {
                enabled = false
                group = null
            }
        }
    }

    private fun finalizeLegacyTestTaskDisabling(project: Project) {
        val hideLegacyTask: (Task) -> Unit = { task ->
            if (isLegacyTestTask(task)) {
                task.enabled = false
                task.group = null
            }
        }
        project.tasks.withType(AbstractTestTask::class.java).configureEach {
            hideLegacyTask(this)
        }
        for (taskName in project.tasks.names.toList()) {
            if (taskName in LEGACY_TEST_TASK_NAMES) {
                project.tasks.named(taskName).configure {
                    hideLegacyTask(this)
                }
            }
        }
        project.gradle.projectsEvaluated {
            project.tasks.withType(AbstractTestTask::class.java).configureEach {
                hideLegacyTask(this)
            }
            for (taskName in project.tasks.names.toList()) {
                if (taskName in LEGACY_TEST_TASK_NAMES) {
                    project.tasks.named(taskName).configure {
                        hideLegacyTask(this)
                    }
                }
            }
        }
    }

    private fun rewireCheckTask(
        project: Project,
        aggregateTask: TaskProvider<Task>?,
        verifyTask: TaskProvider<Task>?
    ) {
        project.tasks.matching { it.name == "check" }.configureEach {
            val keptDeps = dependsOn.filterNot { dep -> isLegacyTestDependency(dep) }
            setDependsOn(keptDeps)
            if (aggregateTask != null) {
                dependsOn(aggregateTask)
            }
            if (verifyTask != null) {
                dependsOn(verifyTask)
            }
        }
    }

    private fun isLegacyTestDependency(dep: Any): Boolean = when (dep) {
        is Task -> isLegacyTestTask(dep)
        is TaskProvider<*> -> dep.name in LEGACY_TEST_TASK_NAMES
        is String -> dep in LEGACY_TEST_TASK_NAMES
        else -> false
    }

    private fun isLegacyTestTask(task: Task): Boolean {
        if (task is KJestExecTask ||
            task is KJestTestDiscoveryTask ||
            task is KJestCustomAndroidCompileTask ||
            task is KJestSourceVerificationTask
        ) {
            return false
        }
        if (task is AbstractTestTask) return true
        if (task.name in LEGACY_TEST_TASK_NAMES) return true
        return task.javaClass.name == KOTLIN_TEST_REPORT_CLASS
    }

    private fun registerPlatformAggregateTasks(
        project: Project,
        prefix: String,
        platformGroups: Map<String, List<TaskProvider<KJestExecTask>>>
    ) {
        for ((platformName, execTasks) in platformGroups) {
            if (execTasks.isEmpty()) continue
            val groupTaskName = "$prefix$platformName"
            if (project.tasks.findByName(groupTaskName) != null) continue
            project.tasks.register(groupTaskName) {
                group = VERIFICATION_GROUP
                description = "Runs knode:jest tests for $platformName targets"
                dependsOn(execTasks)
            }
        }
    }

    private fun configureMultiplatformTargets(
        project: Project,
        kmp: KotlinMultiplatformExtension,
        prefix: String,
        treeName: String,
        allowLegacyBridge: Boolean,
        extension: KJestExtension,
        aggregateTask: TaskProvider<Task>,
        platformGroups: MutableMap<String, MutableList<TaskProvider<KJestExecTask>>>,
        cliArgsProvider: Provider<List<String>>,
        projectDirPath: String
    ) {
        val jestCompilations = KJestSourceSetHierarchyConfigurator.configureKmpJestTree(
            project = project,
            kmp = kmp,
            extension = extension,
            treeName = treeName,
            allowLegacyBridge = allowLegacyBridge
        )

        for (target in kmp.targets.toList()) {
            when {
                target is KotlinNativeTarget -> {
                    val jestComp = jestCompilations[target.name] ?: continue
                    wireNativeTarget(
                        project = project,
                        prefix = prefix,
                        target = target,
                        jestComp = jestComp,
                        extension = extension,
                        aggregateTask = aggregateTask,
                        platformGroups = platformGroups,
                        cliArgsProvider = cliArgsProvider,
                        projectDirPath = projectDirPath
                    )
                }
                target is KotlinJsIrTarget -> {
                    val jestComp = jestCompilations[target.name] ?: continue
                    wireJsOrWasmTarget(
                        project = project,
                        prefix = prefix,
                        target = target,
                        jestComp = jestComp,
                        extension = extension,
                        aggregateTask = aggregateTask,
                        platformGroups = platformGroups,
                        cliArgsProvider = cliArgsProvider,
                        projectDirPath = projectDirPath
                    )
                }
                target.platformType == KotlinPlatformType.jvm -> {
                    val jestComp = jestCompilations[target.name] ?: continue
                    wireJvmLikeTarget(
                        project = project,
                        prefix = prefix,
                        taskSuffix = target.name.replaceFirstChar { it.uppercaseChar() },
                        jestComp = jestComp,
                        extension = extension,
                        aggregateTask = aggregateTask,
                        cliArgsProvider = cliArgsProvider,
                        projectDirPath = projectDirPath
                    )
                }
                target.platformType == KotlinPlatformType.androidJvm || target.name == "android" -> {
                    wireAndroidHostTarget(
                        project = project,
                        kmp = kmp,
                        prefix = prefix,
                        treeName = treeName,
                        allowLegacyBridge = allowLegacyBridge,
                        target = target,
                        extension = extension,
                        aggregateTask = aggregateTask,
                        cliArgsProvider = cliArgsProvider,
                        projectDirPath = projectDirPath
                    )
                }
            }
        }
    }

    private fun wireJvmLikeTarget(
        project: Project,
        prefix: String,
        taskSuffix: String,
        jestComp: KotlinCompilation<*>,
        extension: KJestExtension,
        aggregateTask: TaskProvider<Task>,
        cliArgsProvider: Provider<List<String>>,
        projectDirPath: String
    ) {
        val discoveryTask = registerDiscoveryTask(
            project = project,
            prefix = prefix,
            taskSuffix = taskSuffix,
            targetName = jestComp.target.name,
            sourceCompilation = jestComp,
            extension = extension
        )
        jestComp.defaultSourceSet.kotlin.srcDir(discoveryTask.flatMap { it.outputDir })

        val execTaskName = "$prefix$taskSuffix"
        val targetDisplayName = jestComp.target.name.ifEmpty { "jvm" }
        val mainClassProvider = resolvedGeneratedMainClassProvider(discoveryTask)
        val execTask = project.tasks.register(execTaskName, KJestExecTask::class.java) {
            group = VERIFICATION_GROUP
            description = "Runs knode:jest tests on $targetDisplayName"
            executionMode.set(KJestExecTask.MODE_JVM)
            mainClassName.set(mainClassProvider)
            bootstrapMainClass.convention(mainClassName.orElse(KJestExecTask.DEFAULT_BOOTSTRAP_MAIN_CLASS))
            jvmClasspath.from(jestComp.output.allOutputs)
            jvmClasspath.from(jestComp.runtimeDependencyFiles)
            cliArgs.set(cliArgsProvider)
            workingDirPath.set(projectDirPath)
            junitXmlEnabled.set(extension.junitXmlEnabled)
            junitXmlOutputDir.set(project.layout.buildDirectory.dir("test-results/$execTaskName"))
            timeout.convention(extension.taskTimeoutSeconds.map { Duration.ofSeconds(it.coerceAtLeast(1L)) })
            dependsOn(jestComp.compileAllTaskName)
        }
        aggregateTask.configure {
            dependsOn(execTask)
        }
    }

    private fun wireAndroidHostTarget(
        project: Project,
        kmp: KotlinMultiplatformExtension,
        prefix: String,
        treeName: String,
        allowLegacyBridge: Boolean,
        target: KotlinTarget,
        extension: KJestExtension,
        aggregateTask: TaskProvider<Task>,
        cliArgsProvider: Provider<List<String>>,
        projectDirPath: String
    ) {
        val hostTestComp = target.compilations.firstOrNull {
            it.name == "hostTest" || it.name == "androidHostTest"
        }
        val inJestTree = hostTestComp != null &&
            KJestSourceSetHierarchyConfigurator.tryReclassifyAndroidHostTestTree(
                hostTestComp,
                treeName,
                extension.allowedSourceSetTreeSuffixes.getOrElse(emptyList())
            )

        if (hostTestComp != null && inJestTree) {
            val treeCap = treeName.replaceFirstChar { it.uppercaseChar() }
            val commonTreeSs = kmp.sourceSets.findByName("common$treeCap")
            val jvmAndAndroidTreeSs = kmp.sourceSets.findByName("jvmAndAndroid$treeCap")
            val androidTreeSs = kmp.sourceSets.maybeCreate("android$treeCap")
            val parentSs = jvmAndAndroidTreeSs ?: commonTreeSs
            if (parentSs != null && parentSs !in androidTreeSs.dependsOn && androidTreeSs !== parentSs) {
                androidTreeSs.dependsOn(parentSs)
            }
            if (androidTreeSs !== hostTestComp.defaultSourceSet && androidTreeSs !in hostTestComp.defaultSourceSet.dependsOn) {
                hostTestComp.defaultSourceSet.dependsOn(androidTreeSs)
            }
            if (extension.autoAddJestCoreDependency.getOrElse(true) && project.path != ":jest:core") {
                KJestSourceSetHierarchyConfigurator.addJestCoreDependency(
                    project,
                    hostTestComp.defaultSourceSet.implementationConfigurationName
                )
            }
            if (allowLegacyBridge) {
                val legacyAndroidSs = kmp.sourceSets.findByName("androidHostTest")
                    ?: kmp.sourceSets.findByName("androidUnitTest")
                if (legacyAndroidSs != null && legacyAndroidSs !== hostTestComp.defaultSourceSet) {
                    KJestSourceSetHierarchyConfigurator.mirrorSourceSet(
                        project,
                        legacyAndroidSs,
                        hostTestComp.defaultSourceSet
                    )
                }
            }

            val discoveryTask = registerDiscoveryTask(
                project = project,
                prefix = prefix,
                taskSuffix = "Android",
                targetName = target.name,
                sourceCompilation = hostTestComp,
                extension = extension,
                extraSourceSets = listOfNotNull(commonTreeSs)
            )
            hostTestComp.defaultSourceSet.kotlin.srcDir(discoveryTask.flatMap { it.outputDir })

            KJestSourceSetHierarchyConfigurator.registerIdeaTestRoots(
                project = project,
                kotlinDirs = hostTestComp.defaultSourceSet.kotlin.srcDirs,
                resourceDirs = hostTestComp.defaultSourceSet.resources.srcDirs
            )

            val agpHostTestTask = project.tasks.findByName("testAndroidHostTest") as? Test
            val hasAgpKmpLibrary = project.plugins.hasPlugin("com.android.kotlin.multiplatform.library")
            val execTaskName = "${prefix}Android"
            val mainClassProvider = resolvedGeneratedMainClassProvider(discoveryTask)
            val execTask = project.tasks.register(execTaskName, KJestExecTask::class.java) {
                group = VERIFICATION_GROUP
                description = "Runs knode:jest tests on Android host"
                executionMode.set(KJestExecTask.MODE_JVM)
                mainClassName.set(mainClassProvider)
                bootstrapMainClass.set(
                    extension.androidBootstrapMainClass
                        .orElse(mainClassName)
                        .orElse(KJestExecTask.DEFAULT_BOOTSTRAP_MAIN_CLASS)
                )
                extraJvmArgs.set(extension.androidExtraJvmArgs)
                if (agpHostTestTask != null) {
                    jvmClasspath.setFrom(agpHostTestTask.classpath)
                } else {
                    jvmClasspath.from(
                        project.provider {
                            val lateAgpTest = project.tasks.findByName("testAndroidHostTest") as? Test
                            when {
                                lateAgpTest != null -> lateAgpTest.classpath
                                !hasAgpKmpLibrary -> project.files(
                                    hostTestComp.output.allOutputs,
                                    hostTestComp.runtimeDependencyFiles
                                )
                                else -> project.files()
                            }
                        }
                    )
                }
                cliArgs.set(cliArgsProvider)
                workingDirPath.set(projectDirPath)
                junitXmlEnabled.set(extension.junitXmlEnabled)
                junitXmlOutputDir.set(project.layout.buildDirectory.dir("test-results/$execTaskName"))
                timeout.convention(extension.taskTimeoutSeconds.map { Duration.ofSeconds(it.coerceAtLeast(1L)) })
                dependsOn(hostTestComp.compileTaskProvider)
                target.compilations.findByName("main")?.let { mainComp ->
                    dependsOn(mainComp.compileTaskProvider)
                }
            }
            aggregateTask.configure {
                dependsOn(execTask)
            }
            return
        }

        // D4 Android bypass: compile commonJest + androidJest independently via K2JVMCompiler
        wireAndroidBypassTarget(
            project = project,
            kmp = kmp,
            prefix = prefix,
            treeName = treeName,
            allowLegacyBridge = allowLegacyBridge,
            target = target,
            hostTestComp = hostTestComp,
            extension = extension,
            aggregateTask = aggregateTask,
            cliArgsProvider = cliArgsProvider,
            projectDirPath = projectDirPath
        )
    }

    private fun wireAndroidBypassTarget(
        project: Project,
        kmp: KotlinMultiplatformExtension,
        prefix: String,
        treeName: String,
        allowLegacyBridge: Boolean,
        target: KotlinTarget,
        hostTestComp: KotlinCompilation<*>?,
        extension: KJestExtension,
        aggregateTask: TaskProvider<Task>,
        cliArgsProvider: Provider<List<String>>,
        projectDirPath: String
    ) {
        val treeCap = treeName.replaceFirstChar { it.uppercaseChar() }
        val androidMainComp = target.compilations.findByName("main")
        val commonTreeSs = kmp.sourceSets.findByName("common$treeCap")
        val existingAndroidTreeSs = kmp.sourceSets.findByName("android$treeCap")
        val androidTreeImplName = existingAndroidTreeSs?.implementationConfigurationName
            ?: "android${treeCap}Implementation"
        val androidTreeRuntimeName = existingAndroidTreeSs?.runtimeOnlyConfigurationName
            ?: "android${treeCap}RuntimeOnly"

        val androidImplCfg = project.configurations.maybeCreate(androidTreeImplName)
        val androidRuntimeCfg = project.configurations.maybeCreate(androidTreeRuntimeName)
        val commonImplCfg = commonTreeSs?.let { project.configurations.findByName(it.implementationConfigurationName) }

        if (extension.autoAddJestCoreDependency.getOrElse(true) && project.path != ":jest:core") {
            KJestSourceSetHierarchyConfigurator.addJestCoreDependency(project, androidTreeImplName)
        }

        val androidKotlinSrcDir = project.file("src/android$treeCap/kotlin")
        val androidResSrcDir = project.file("src/android$treeCap/resources")
        val allAndroidKotlinDirs = (existingAndroidTreeSs?.kotlin?.srcDirs ?: emptySet()) + setOf(androidKotlinSrcDir)
        val allAndroidResDirs = (existingAndroidTreeSs?.resources?.srcDirs ?: emptySet()) + setOf(androidResSrcDir)

        if (allowLegacyBridge) {
            val commonTestSs = kmp.sourceSets.findByName("commonTest")
            if (commonTestSs != null && commonTreeSs != null) {
                KJestSourceSetHierarchyConfigurator.mirrorSourceSet(project, commonTestSs, commonTreeSs)
            }
            val legacyAndroidSs = kmp.sourceSets.findByName("androidHostTest")
                ?: kmp.sourceSets.findByName("androidUnitTest")
            if (legacyAndroidSs != null && legacyAndroidSs !== existingAndroidTreeSs) {
                project.configurations.findByName(legacyAndroidSs.implementationConfigurationName)?.let { legacyImpl ->
                    if (androidImplCfg !== legacyImpl) androidImplCfg.extendsFrom(legacyImpl)
                }
                project.configurations.findByName(legacyAndroidSs.runtimeOnlyConfigurationName)?.let { legacyRt ->
                    if (androidRuntimeCfg !== legacyRt) androidRuntimeCfg.extendsFrom(legacyRt)
                }
            }
        }

        KJestSourceSetHierarchyConfigurator.registerIdeaTestRoots(
            project = project,
            kotlinDirs = allAndroidKotlinDirs,
            resourceDirs = allAndroidResDirs
        )

        val extraSourceSets = buildList {
            if (commonTreeSs != null) add(commonTreeSs)
            if (existingAndroidTreeSs != null) add(existingAndroidTreeSs)
        }
        val discoveryTask = registerDiscoveryTask(
            project = project,
            prefix = prefix,
            taskSuffix = "Android",
            targetName = target.name,
            sourceCompilation = hostTestComp ?: androidMainComp,
            extension = extension,
            extraSourceSets = extraSourceSets,
            includePrimaryCompilationSources = hostTestComp != null
        )
        discoveryTask.configure {
            sourceFiles.from(project.fileTree(androidKotlinSrcDir) { include("**/*.kt") })
        }

        val androidBypassOutDir = project.layout.buildDirectory.dir("classes/kotlin/android/$treeName")
        val compilerCp = KJestCustomAndroidCompileTask.resolveKotlinCompilerClasspath(project)

        val androidCompileCpCfgName = "${prefix}Android${treeCap}CompileClasspath"
        val androidCompileCpCfg = project.configurations.findByName(androidCompileCpCfgName)
            ?: project.configurations.create(androidCompileCpCfgName).apply {
                isCanBeConsumed = false
                isCanBeResolved = true
                androidMainComp?.compileDependencyConfigurationName
                    ?.let { project.configurations.findByName(it) }
                    ?.let { mainCompileCfg ->
                        mainCompileCfg.attributes.keySet().forEach { key ->
                            @Suppress("UNCHECKED_CAST")
                            val attrKey = key as org.gradle.api.attributes.Attribute<Any>
                            mainCompileCfg.attributes.getAttribute(attrKey)?.let { value ->
                                attributes.attribute(attrKey, value)
                            }
                        }
                    }
                if (androidImplCfg !== commonImplCfg) extendsFrom(androidImplCfg)
                if (commonImplCfg != null) extendsFrom(commonImplCfg)
            }

        val androidRuntimeCpCfgName = "${prefix}Android${treeCap}RuntimeClasspath"
        val androidRuntimeCpCfg = project.configurations.findByName(androidRuntimeCpCfgName)
            ?: project.configurations.create(androidRuntimeCpCfgName).apply {
                isCanBeConsumed = false
                isCanBeResolved = true
                androidMainComp?.runtimeDependencyConfigurationName
                    ?.let { project.configurations.findByName(it) }
                    ?.let { mainRuntimeCfg ->
                        mainRuntimeCfg.attributes.keySet().forEach { key ->
                            @Suppress("UNCHECKED_CAST")
                            val attrKey = key as org.gradle.api.attributes.Attribute<Any>
                            mainRuntimeCfg.attributes.getAttribute(attrKey)?.let { value ->
                                attributes.attribute(attrKey, value)
                            }
                        }
                    }
                extendsFrom(androidImplCfg)
                extendsFrom(androidRuntimeCfg)
                if (commonImplCfg != null) extendsFrom(commonImplCfg)
                commonTreeSs?.let { project.configurations.findByName(it.runtimeOnlyConfigurationName) }?.let { extendsFrom(it) }
            }

        val compileTask = project.tasks.register("${prefix}CompileAndroid$treeCap", KJestCustomAndroidCompileTask::class.java) {
            group = VERIFICATION_GROUP
            description = "Compiles Android $treeName Kotlin sources via K2JVMCompiler"
            moduleName.set("${project.name}_android_$treeName")
            outputDir.set(androidBypassOutDir)
            compilerClasspath.from(compilerCp)

            if (commonTreeSs != null) {
                for (dir in commonTreeSs.kotlin.srcDirs) {
                    commonSourceFiles.from(project.fileTree(dir) { include("**/*.kt") })
                }
            }
            for (dir in allAndroidKotlinDirs) {
                androidSourceFiles.from(project.fileTree(dir) { include("**/*.kt") })
            }
            androidSourceFiles.from(discoveryTask.flatMap { it.outputDir })
            dependsOn(discoveryTask)

            if (androidMainComp != null) {
                friendPaths.from(androidMainComp.output.classesDirs)
                compileClasspath.from(androidMainComp.output.classesDirs)
                compileClasspath.from(androidMainComp.compileDependencyFiles)
                dependsOn(androidMainComp.compileTaskProvider)
            }
            if (hostTestComp != null) {
                compileClasspath.from(hostTestComp.compileDependencyFiles)
            } else {
                val jvmComp = kmp.targets.findByName("jvm")?.compilations?.findByName(treeName)
                if (jvmComp != null) {
                    compileClasspath.from(jvmComp.compileDependencyFiles)
                }
            }
            val artifactTypeAttr = org.gradle.api.attributes.Attribute.of("artifactType", String::class.java)
            compileClasspath.from(
                androidCompileCpCfg.incoming.artifactView {
                    attributes {
                        attribute(artifactTypeAttr, "android-classes-jar")
                    }
                }.files
            )
        }

        val execTaskName = "${prefix}Android"
        val mainClassProvider = resolvedGeneratedMainClassProvider(discoveryTask)
        val agpHostTestTask = project.tasks.findByName("testAndroidHostTest") as? Test
        val execTask = project.tasks.register(execTaskName, KJestExecTask::class.java) {
            group = VERIFICATION_GROUP
            description = "Runs knode:jest tests on Android host"
            executionMode.set(KJestExecTask.MODE_JVM)
            mainClassName.set(mainClassProvider)
            bootstrapMainClass.set(
                extension.androidBootstrapMainClass
                    .orElse(mainClassName)
                    .orElse(KJestExecTask.DEFAULT_BOOTSTRAP_MAIN_CLASS)
            )
            extraJvmArgs.set(extension.androidExtraJvmArgs)
            jvmClasspath.from(compileTask.flatMap { it.outputDir })
            if (androidMainComp != null) {
                jvmClasspath.from(androidMainComp.output.allOutputs)
                jvmClasspath.from(androidMainComp.runtimeDependencyFiles)
            }
            val artifactTypeAttr = org.gradle.api.attributes.Attribute.of("artifactType", String::class.java)
            jvmClasspath.from(
                androidRuntimeCpCfg.incoming.artifactView {
                    attributes {
                        attribute(artifactTypeAttr, "android-classes-jar")
                    }
                }.files
            )
            if (agpHostTestTask != null) {
                jvmClasspath.from(agpHostTestTask.classpath)
            } else if (hostTestComp != null) {
                jvmClasspath.from(hostTestComp.runtimeDependencyFiles)
            } else {
                val jvmComp = kmp.targets.findByName("jvm")?.compilations?.findByName(treeName)
                if (jvmComp != null) {
                    jvmClasspath.from(jvmComp.runtimeDependencyFiles)
                }
            }
            cliArgs.set(cliArgsProvider)
            workingDirPath.set(projectDirPath)
            junitXmlEnabled.set(extension.junitXmlEnabled)
            junitXmlOutputDir.set(project.layout.buildDirectory.dir("test-results/$execTaskName"))
            timeout.convention(extension.taskTimeoutSeconds.map { Duration.ofSeconds(it.coerceAtLeast(1L)) })
            dependsOn(compileTask)
            androidMainComp?.let { dependsOn(it.compileTaskProvider) }
        }
        aggregateTask.configure {
            dependsOn(execTask)
        }
    }

    private fun wireNativeTarget(
        project: Project,
        prefix: String,
        target: KotlinNativeTarget,
        jestComp: KotlinCompilation<*>,
        extension: KJestExtension,
        aggregateTask: TaskProvider<Task>,
        platformGroups: MutableMap<String, MutableList<TaskProvider<KJestExecTask>>>,
        cliArgsProvider: Provider<List<String>>,
        projectDirPath: String
    ) {
        val (platformGroup, archSuffix) = resolveNativePlatformAndArch(target)
        val fullSuffix = "$platformGroup$archSuffix"

        val discoveryTask = registerDiscoveryTask(
            project = project,
            prefix = prefix,
            taskSuffix = fullSuffix,
            targetName = target.name,
            sourceCompilation = jestComp,
            extension = extension
        )
        jestComp.defaultSourceSet.kotlin.srcDir(discoveryTask.flatMap { it.outputDir })

        val entryPointProvider = discoveryTask.flatMap { task ->
            task.generatedPackage.map { rawPkg ->
                val pkg = rawPkg.trim().ifEmpty { DEFAULT_GENERATED_PACKAGE }
                "$pkg.main"
            }
        }
        val nativeComp = jestComp as KotlinNativeCompilation
        target.binaries.executable("jestRunner", listOf(NativeBuildType.DEBUG)) {
            compilation = nativeComp
            entryPoint = entryPointProvider.get()
        }

        val jestBinary = target.binaries.getExecutable("jestRunner", NativeBuildType.DEBUG)
        val linkTaskProvider = jestBinary.linkTaskProvider
        val hostRunnable = isNativeTargetRunnableOnCurrentHost(target.konanTarget)

        val execTaskName = "$prefix$fullSuffix"
        val execTask = project.tasks.register(execTaskName, KJestExecTask::class.java) {
            group = VERIFICATION_GROUP
            description = "Runs knode:jest tests on native target ${target.name}"
            executionMode.set(KJestExecTask.MODE_NATIVE)
            executableFile.fileProvider(linkTaskProvider.flatMap { it.outputFile })
            cliArgs.set(cliArgsProvider)
            workingDirPath.set(projectDirPath)
            junitXmlEnabled.set(extension.junitXmlEnabled)
            junitXmlOutputDir.set(project.layout.buildDirectory.dir("test-results/$execTaskName"))
            timeout.convention(extension.taskTimeoutSeconds.map { Duration.ofSeconds(it.coerceAtLeast(1L)) })
            dependsOn(linkTaskProvider)
            onlyIf { hostRunnable }
        }
        if (archSuffix.isNotEmpty()) {
            platformGroups.getOrPut(platformGroup) { mutableListOf() }.add(execTask)
        }
        if (hostRunnable) {
            aggregateTask.configure {
                dependsOn(execTask)
            }
        }
    }

    private fun wireJsOrWasmTarget(
        project: Project,
        prefix: String,
        target: KotlinJsIrTarget,
        jestComp: KotlinCompilation<*>,
        extension: KJestExtension,
        aggregateTask: TaskProvider<Task>,
        platformGroups: MutableMap<String, MutableList<TaskProvider<KJestExecTask>>>,
        cliArgsProvider: Provider<List<String>>,
        projectDirPath: String
    ) {
        val jsFlavor = if (target.name.startsWith("wasmJs", ignoreCase = true)) "WasmJs" else "Js"
        val discoverSuffix = when {
            target.isNodejsConfigured && target.isBrowserConfigured -> jsFlavor
            target.isNodejsConfigured -> "Node$jsFlavor"
            target.isBrowserConfigured -> "Web$jsFlavor"
            else -> target.name.replaceFirstChar { it.uppercaseChar() }
        }

        val discoveryTask = registerDiscoveryTask(
            project = project,
            prefix = prefix,
            taskSuffix = discoverSuffix,
            targetName = target.name,
            sourceCompilation = jestComp,
            extension = extension
        )
        jestComp.defaultSourceSet.kotlin.srcDir(discoveryTask.flatMap { it.outputDir })

        val jsComp = jestComp as KotlinJsIrCompilation
        val executables = target.binaries.executable(jsComp)
        val devBinary = executables.first { it.mode == KotlinJsBinaryMode.DEVELOPMENT }
        val syncTaskProvider = devBinary.linkSyncTask
        val mainFileProvider = devBinary.mainFile
        val distDirProvider = project.layout.dir(mainFileProvider.map { it.asFile.parentFile })
        val nodeExeProvider = resolveNodeExecutableProvider(project)

        if (target.isNodejsConfigured) {
            val nodeTaskName = "${prefix}Node$jsFlavor"
            val nodeTask = project.tasks.register(nodeTaskName, KJestExecTask::class.java) {
                group = VERIFICATION_GROUP
                description = "Runs knode:jest tests on ${target.name} (Node.js)"
                executionMode.set(KJestExecTask.MODE_NODE)
                executableFile.set(mainFileProvider)
                nodeExecutable.set(nodeExeProvider)
                cliArgs.set(cliArgsProvider)
                workingDirPath.set(projectDirPath)
                junitXmlEnabled.set(extension.junitXmlEnabled)
                junitXmlOutputDir.set(project.layout.buildDirectory.dir("test-results/$nodeTaskName"))
                timeout.convention(extension.taskTimeoutSeconds.map { Duration.ofSeconds(it.coerceAtLeast(1L)) })
                dependsOn(syncTaskProvider)
            }
            platformGroups.getOrPut("Node") { mutableListOf() }.add(nodeTask)
            aggregateTask.configure {
                dependsOn(nodeTask)
            }
        }

        if (target.isBrowserConfigured) {
            val browserTaskName = "${prefix}Web$jsFlavor"
            val browserTask = project.tasks.register(browserTaskName, KJestExecTask::class.java) {
                group = VERIFICATION_GROUP
                description = "Runs knode:jest tests on ${target.name} (Browser)"
                executionMode.set(KJestExecTask.MODE_BROWSER)
                executableFile.set(mainFileProvider)
                browserDistDir.set(distDirProvider)
                cliArgs.set(cliArgsProvider)
                workingDirPath.set(projectDirPath)
                junitXmlEnabled.set(extension.junitXmlEnabled)
                junitXmlOutputDir.set(project.layout.buildDirectory.dir("test-results/$browserTaskName"))
                timeout.convention(extension.taskTimeoutSeconds.map { Duration.ofSeconds(it.coerceAtLeast(1L)) })
                dependsOn(syncTaskProvider)
            }
            if (target.name == "js" || target.name == "jsWeb") {
                project.tasks.withType(KotlinWebpack::class.java).configureEach {
                    if (compilation == jestComp && mode == KotlinWebpackConfig.Mode.DEVELOPMENT) {
                        val wpTask = this
                        browserTask.configure {
                            executableFile.set(wpTask.outputDirectory.file(wpTask.mainOutputFileName))
                            browserDistDir.set(wpTask.outputDirectory)
                            dependsOn(wpTask)
                        }
                    }
                }
            }
            platformGroups.getOrPut("Web") { mutableListOf() }.add(browserTask)
        }
    }

    private fun resolveNativePlatformAndArch(target: KotlinNativeTarget): Pair<String, String> =
        when (target.konanTarget) {
            KonanTarget.MINGW_X64 -> "Windows" to "X64"
            KonanTarget.LINUX_X64 -> "Linux" to "X64"
            KonanTarget.LINUX_ARM64 -> "Linux" to "Arm64"
            KonanTarget.MACOS_ARM64 -> "Macos" to "Arm64"
            KonanTarget.MACOS_X64 -> "Macos" to "X64"
            KonanTarget.IOS_SIMULATOR_ARM64 -> "Ios" to "SimulatorArm64"
            KonanTarget.IOS_ARM64 -> "Ios" to "Arm64"
            KonanTarget.IOS_X64 -> "Ios" to "X64"
            else -> target.name.replaceFirstChar { it.uppercaseChar() } to ""
        }

    private fun registerDiscoveryTask(
        project: Project,
        prefix: String,
        taskSuffix: String,
        targetName: String,
        sourceCompilation: KotlinCompilation<*>?,
        extension: KJestExtension,
        extraSourceSets: List<org.jetbrains.kotlin.gradle.plugin.KotlinSourceSet> = emptyList(),
        includePrimaryCompilationSources: Boolean = true
    ): TaskProvider<KJestTestDiscoveryTask> {
        val targetOutDir = project.layout.buildDirectory.dir("generated/kjest/$targetName/kotlin")
        val buildDirProvider = project.layout.buildDirectory.asFile

        return project.tasks.register("${prefix}Discover$taskSuffix", KJestTestDiscoveryTask::class.java) {
            this.targetName.set(targetName)
            this.autoDiscoverSuites.set(extension.autoDiscoverSuites)
            this.generatedPackage.convention(DEFAULT_GENERATED_PACKAGE)
            this.extraSuiteFactoryPatterns.set(extension.extraSuiteFactoryPatterns)
            this.outputDir.set(targetOutDir)
            this.sourceFiles.from(
                project.provider {
                    val excludedPath = targetOutDir.get().asFile.absoluteFile.normalize().path
                    val buildDirPath = buildDirProvider.get().absoluteFile.normalize().path
                    val collectedSourceSets = buildList {
                        if (includePrimaryCompilationSources && sourceCompilation != null) {
                            addAll(sourceCompilation.allKotlinSourceSets)
                        }
                        addAll(extraSourceSets)
                    }.distinctBy { it.name }

                    val trees = mutableListOf<Any>()
                    for (sourceSet in collectedSourceSets) {
                        for (srcDir in sourceSet.kotlin.srcDirs) {
                            val normalizedSrc = srcDir.absoluteFile.normalize().path
                            if (normalizedSrc == excludedPath ||
                                normalizedSrc.startsWith(excludedPath + File.separator) ||
                                normalizedSrc == buildDirPath ||
                                normalizedSrc.startsWith(buildDirPath + File.separator)
                            ) {
                                continue
                            }
                            trees.add(project.fileTree(srcDir) { include("**/*.kt") })
                        }
                    }
                    trees
                }
            )
        }
    }

    private fun resolvedGeneratedMainClassProvider(
        discoveryTask: TaskProvider<KJestTestDiscoveryTask>
    ): Provider<String> =
        discoveryTask.flatMap { task ->
            task.generatedPackage.map { rawPkg ->
                val pkg = rawPkg.trim().ifEmpty { DEFAULT_GENERATED_PACKAGE }
                "$pkg.GeneratedKJestMainKt"
            }
        }

    private fun buildCliArgsProvider(
        project: Project,
        extension: KJestExtension
    ): Provider<List<String>> {
        val providers = project.providers
        val propFilter = providers.gradleProperty("kjest.filter")
            .orElse(providers.gradleProperty("testNamePattern"))
        val propPathPattern = providers.gradleProperty("kjest.testPathPattern")
        val propUpdateSnap = providers.gradleProperty("kjest.updateSnapshot")
            .orElse(providers.gradleProperty("kjest.updateSnapshots"))
        val propBail = providers.gradleProperty("kjest.bail")
        val propVerbose = providers.gradleProperty("kjest.verbose")
        val propJson = providers.gradleProperty("kjest.json")
        val propTeamcity = providers.gradleProperty("kjest.teamcity")
        val propHtml = providers.gradleProperty("kjest.html")
        val propRunInBand = providers.gradleProperty("kjest.runInBand")
        val propMaxWorkers = providers.gradleProperty("kjest.maxWorkers")
        val ideaActive = providers.systemProperty("idea.active")
        val tcVersion = providers.environmentVariable("TEAMCITY_VERSION")

        return providers.provider {
            val args = mutableListOf<String>()
            val filter = propFilter.orNull ?: extension.testNamePattern.orNull
            if (!filter.isNullOrBlank()) {
                args.add("-t")
                args.add(filter)
            }
            val pathFilter = propPathPattern.orNull ?: extension.testPathPattern.orNull
            if (!pathFilter.isNullOrBlank()) {
                args.add("--testPathPattern")
                args.add(pathFilter)
            }
            val updateSnap = propUpdateSnap.orNull?.toBooleanStrictOrNull()
                ?: extension.updateSnapshots.getOrElse(false)
            if (updateSnap) {
                args.add("-u")
            }
            val bailCount = propBail.orNull?.toIntOrNull() ?: extension.bail.getOrElse(0)
            if (bailCount > 0) {
                args.add("--bail=$bailCount")
            }
            val verbose = propVerbose.orNull?.toBooleanStrictOrNull()
                ?: extension.verbose.getOrElse(false)
            if (verbose) {
                args.add("--verbose")
            }
            val json = propJson.orNull?.toBooleanStrictOrNull()
                ?: extension.jsonReport.getOrElse(false)
            if (json) {
                args.add("--json")
            }
            val html = propHtml.orNull?.toBooleanStrictOrNull()
                ?: extension.htmlReport.getOrElse(false)
            if (html) {
                args.add("--html")
            }
            val runInBand = propRunInBand.orNull?.toBooleanStrictOrNull()
                ?: extension.runInBand.getOrElse(false)
            if (runInBand) {
                args.add("--runInBand")
            }
            val workers = propMaxWorkers.orNull?.toIntOrNull() ?: extension.maxWorkers.getOrElse(4)
            args.add("--maxWorkers")
            args.add(workers.toString())

            val timeout = extension.timeoutMs.getOrElse(5000L)
            if (timeout != 5000L) {
                args.add("--testTimeout")
                args.add(timeout.toString())
            }
            val outFile = extension.outputFile.orNull
            if (!outFile.isNullOrBlank()) {
                args.add("--outputFile")
                args.add(outFile)
            }
            val snapDir = extension.snapshotDir.orNull
            if (!snapDir.isNullOrBlank()) {
                args.add("--snapshotDir")
                args.add(snapDir)
            }

            val isIdeaOrTc = ideaActive.orNull?.equals("true", ignoreCase = true) == true ||
                !tcVersion.orNull.isNullOrBlank()
            val teamcity = propTeamcity.orNull?.toBooleanStrictOrNull()
                ?: (extension.teamcity.getOrElse(false) || isIdeaOrTc)
            if (teamcity) {
                args.add("--teamcity")
            }
            args
        }
    }

    private fun resolveNodeExecutableProvider(project: Project): Provider<String> {
        val envNode = project.providers.environmentVariable("NODE_EXE")
        val gradleHome = project.gradle.gradleUserHomeDir
        return project.providers.provider {
            val explicitEnv = envNode.orNull?.takeIf { it.isNotBlank() && File(it).isFile }
            if (explicitEnv != null) {
                return@provider explicitEnv
            }
            val nodejsDir = File(gradleHome, "nodejs")
            if (nodejsDir.isDirectory) {
                val versionRegex = Regex("""node-v(\d+)\.(\d+)\.(\d+)""")
                val found = nodejsDir.walkTopDown()
                    .maxDepth(4)
                    .filter { file ->
                        file.isFile && (file.name == "node.exe" || file.name == "node") && file.canExecute()
                    }
                    .maxWithOrNull { a, b ->
                        val ma = versionRegex.find(a.absolutePath)
                        val mb = versionRegex.find(b.absolutePath)
                        val cmp = when {
                            ma != null && mb != null -> {
                                val (aMaj, aMin, aPatch) = ma.destructured
                                val (bMaj, bMin, bPatch) = mb.destructured
                                compareValuesBy(
                                    Triple(aMaj.toInt(), aMin.toInt(), aPatch.toInt()),
                                    Triple(bMaj.toInt(), bMin.toInt(), bPatch.toInt()),
                                    { it.first },
                                    { it.second },
                                    { it.third }
                                )
                            }
                            ma != null -> 1
                            mb != null -> -1
                            else -> 0
                        }
                        if (cmp != 0) cmp else a.absolutePath.compareTo(b.absolutePath)
                    }
                if (found != null) {
                    return@provider found.absolutePath
                }
            }
            "node"
        }
    }

    private fun isNativeTargetRunnableOnCurrentHost(konanTarget: KonanTarget): Boolean {
        val os = System.getProperty("os.name").lowercase()
        val arch = System.getProperty("os.arch").lowercase()
        val isArm64 = arch.contains("aarch64") || arch.contains("arm64")
        return when (konanTarget) {
            KonanTarget.MINGW_X64 -> os.contains("win")
            KonanTarget.LINUX_X64 -> os.contains("linux") && !isArm64
            KonanTarget.LINUX_ARM64 -> os.contains("linux") && isArm64
            KonanTarget.MACOS_ARM64 -> os.contains("mac") && isArm64
            KonanTarget.MACOS_X64 -> os.contains("mac") && !isArm64
            else -> false
        }
    }

    companion object {
        const val DEFAULT_TASK_PREFIX: String = "jest"
        const val DEFAULT_SOURCE_SET_TREE_NAME: String = "jest"
        const val DEFAULT_GENERATED_PACKAGE: String = "com.nexustools.knode.jest.generated"
        const val TASK_VERIFY_JEST_ONLY_TESTS: String = "verifyKNodeJestOnlyTests"
        private const val VERIFICATION_GROUP: String = "verification"
        private const val EXTRA_DEFER_TO_KNODE_PLUGIN: String = "kjestDeferToKNodePlugin"
        private const val KOTLIN_TEST_REPORT_CLASS: String =
            "org.jetbrains.kotlin.gradle.testing.KotlinTestReport"

        val LEGACY_TEST_TASK_NAMES: Set<String> = setOf(
            "test",
            "jvmTest",
            "testAndroid",
            "testAndroidHostTest",
            "testDebugUnitTest",
            "testReleaseUnitTest",
            "mingwX64Test",
            "mingwArm64Test",
            "mingwX86Test",
            "linuxX64Test",
            "linuxArm64Test",
            "macosArm64Test",
            "macosX64Test",
            "iosArm64Test",
            "iosSimulatorArm64Test",
            "iosX64Test",
            "jsNodeTest",
            "jsBrowserTest",
            "jsWebTest",
            "jsWebBrowserTest",
            "jsNodeNodeTest",
            "wasmJsNodeTest",
            "wasmJsBrowserTest",
            "wasmJsWebTest",
            "wasmJsWebBrowserTest",
            "wasmJsNodeNodeTest",
            "jsTest",
            "wasmJsTest",
            "androidConnectedCheck",
            "androidDeviceCheck",
            "allTests"
        )
    }
}
