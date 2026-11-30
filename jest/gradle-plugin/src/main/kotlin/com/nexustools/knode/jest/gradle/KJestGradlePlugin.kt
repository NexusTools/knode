package com.nexustools.knode.jest.gradle

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.TaskProvider
import org.gradle.testing.jacoco.plugins.JacocoPlugin
import org.gradle.testing.jacoco.plugins.JacocoPluginExtension
import org.gradle.testing.jacoco.tasks.JacocoReport
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.KotlinCompilation
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType
import org.jetbrains.kotlin.gradle.plugin.KotlinTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType
import org.jetbrains.kotlin.gradle.targets.js.dsl.KotlinJsBinaryMode
import org.jetbrains.kotlin.gradle.targets.js.ir.KotlinJsIrTarget
import org.jetbrains.kotlin.gradle.targets.js.webpack.KotlinWebpack
import org.jetbrains.kotlin.gradle.targets.js.webpack.KotlinWebpackConfig
import org.jetbrains.kotlin.konan.target.KonanTarget
import java.io.File

/**
 * Gradle plugin (`com.nexustools.knode.jest`) registering zero-JUnit test discovery and
 * execution tasks (`kjestJvmTest`, `kjestAndroidHostTest`, `kjestMingwX64Test`,
 * `kjestLinuxX64Test`, `kjestMacosArm64Test`, `kjestJsNodeTest`, `kjestJsBrowserTest`,
 * `kjestWasmJsNodeTest`, `kjestWasmJsBrowserTest`, and aggregate `kjestTest`).
 */
class KJestGradlePlugin : Plugin<Project> {
    override fun apply(project: Project) {
        val extension = project.extensions.create("kjest", KJestExtension::class.java)
        val aggregateTask = project.tasks.register("kjestTest") {
            group = VERIFICATION_GROUP
            description = "Runs all knode:jest tests across runnable targets"
        }

        val cliArgsProvider = buildCliArgsProvider(project, extension)
        val projectDirPath = project.projectDir.absolutePath

        project.afterEvaluate {
            val kmp = project.extensions.findByType(KotlinMultiplatformExtension::class.java)
            if (kmp != null) {
                configureMultiplatformTargets(
                    project = project,
                    kmp = kmp,
                    extension = extension,
                    aggregateTask = aggregateTask,
                    cliArgsProvider = cliArgsProvider,
                    projectDirPath = projectDirPath
                )
            } else {
                val jvmExt = project.extensions.findByType(KotlinJvmProjectExtension::class.java)
                if (jvmExt != null) {
                    val testComp = jvmExt.target.compilations.findByName("test")
                    if (testComp != null) {
                        wireJvmLikeTarget(
                            project = project,
                            taskSuffix = "Jvm",
                            testComp = testComp,
                            extension = extension,
                            aggregateTask = aggregateTask,
                            cliArgsProvider = cliArgsProvider,
                            projectDirPath = projectDirPath
                        )
                    }
                }
            }

            val coverageProp = project.providers.gradleProperty("kjestCoverage")
                .orNull
                ?.equals("true", ignoreCase = true) == true
            if (coverageProp || extension.coverage.getOrElse(false)) {
                configureKJestJacocoCoverage(project)
            }
        }
    }

    private fun configureKJestJacocoCoverage(project: Project) {
        project.plugins.apply(JacocoPlugin::class.java)
        project.extensions.getByType(JacocoPluginExtension::class.java).toolVersion = JACOCO_VERSION

        val jacocoAgentConfig = project.configurations.getByName("jacocoAgent")
        val jvmExecTasks = mutableListOf<TaskProvider<KJestExecTask>>()
        val execDataFiles = mutableListOf<Provider<org.gradle.api.file.RegularFile>>()

        project.tasks.withType(KJestExecTask::class.java).forEach { task ->
            if (task.executionMode.orNull == KJestExecTask.MODE_JVM) {
                val execOut = project.layout.buildDirectory.file("jacoco/${task.name}.exec")
                task.jacocoAgentFiles.from(jacocoAgentConfig)
                task.jacocoExecFile.set(execOut)
                jvmExecTasks.add(project.tasks.named(task.name, KJestExecTask::class.java))
                execDataFiles.add(execOut)
            }
        }

        if (jvmExecTasks.isEmpty()) return

        val kmp = project.extensions.findByType(KotlinMultiplatformExtension::class.java)
        val mainComp: KotlinCompilation<*>? = if (kmp != null) {
            val jvmTarget = kmp.targets.findByName("jvm")
            jvmTarget?.compilations?.findByName("main")
                ?: kmp.targets.findByName("android")?.compilations?.findByName("main")
        } else {
            project.extensions.findByType(KotlinJvmProjectExtension::class.java)
                ?.target
                ?.compilations
                ?.findByName("main")
        }
        if (mainComp == null) return

        val classTrees = mainComp.output.classesDirs.map { dir ->
            project.fileTree(dir) {
                exclude(
                    "**/R.class",
                    "**/R\$*.class",
                    "**/BuildConfig.*",
                    "**/Manifest*.*",
                    "**/*Test*.*",
                    "**/GeneratedKJestMainKt*"
                )
            }
        }
        val srcDirs = mainComp.allKotlinSourceSets.flatMap { it.kotlin.srcDirs }.distinct()

        project.tasks.register("kjestCoverageReport", JacocoReport::class.java) {
            group = VERIFICATION_GROUP
            description = "Generates JaCoCo XML/CSV coverage reports for knode:jest JVM/AndroidHost tests"
            executionData.from(execDataFiles)
            classDirectories.from(classTrees)
            sourceDirectories.from(srcDirs)
            reports {
                xml.required.set(true)
                csv.required.set(true)
                html.required.set(false)
            }
            mustRunAfter(jvmExecTasks)
        }
    }

    private fun configureMultiplatformTargets(
        project: Project,
        kmp: KotlinMultiplatformExtension,
        extension: KJestExtension,
        aggregateTask: TaskProvider<Task>,
        cliArgsProvider: Provider<List<String>>,
        projectDirPath: String
    ) {
        for (target in kmp.targets.toList()) {
            when {
                target is KotlinNativeTarget -> {
                    wireNativeTarget(
                        project = project,
                        target = target,
                        extension = extension,
                        aggregateTask = aggregateTask,
                        cliArgsProvider = cliArgsProvider,
                        projectDirPath = projectDirPath
                    )
                }
                target is KotlinJsIrTarget -> {
                    wireJsOrWasmTarget(
                        project = project,
                        target = target,
                        extension = extension,
                        aggregateTask = aggregateTask,
                        cliArgsProvider = cliArgsProvider,
                        projectDirPath = projectDirPath
                    )
                }
                target.platformType == KotlinPlatformType.jvm -> {
                    val testComp = target.compilations.findByName("test")
                    if (testComp != null) {
                        wireJvmLikeTarget(
                            project = project,
                            taskSuffix = target.name.replaceFirstChar { it.uppercaseChar() },
                            testComp = testComp,
                            extension = extension,
                            aggregateTask = aggregateTask,
                            cliArgsProvider = cliArgsProvider,
                            projectDirPath = projectDirPath
                        )
                    }
                }
                target.platformType == KotlinPlatformType.androidJvm || target.name == "android" -> {
                    wireAndroidHostTarget(
                        project = project,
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
        taskSuffix: String,
        testComp: KotlinCompilation<*>,
        extension: KJestExtension,
        aggregateTask: TaskProvider<Task>,
        cliArgsProvider: Provider<List<String>>,
        projectDirPath: String
    ) {
        val discoveryTask = registerDiscoveryTask(
            project = project,
            taskSuffix = "${taskSuffix}Test",
            targetName = testComp.target.name,
            sourceCompilation = testComp,
            extension = extension
        )
        testComp.defaultSourceSet.kotlin.srcDir(discoveryTask.flatMap { it.outputDir })

        val execTask = project.tasks.register("kjest${taskSuffix}Test", KJestExecTask::class.java) {
            group = VERIFICATION_GROUP
            description = "Runs knode:jest tests on ${testComp.target.name}"
            executionMode.set(KJestExecTask.MODE_JVM)
            mainClassName.set(GENERATED_MAIN_CLASS)
            jvmClasspath.from(testComp.output.allOutputs)
            jvmClasspath.from(testComp.runtimeDependencyFiles)
            cliArgs.set(cliArgsProvider)
            workingDirPath.set(projectDirPath)
            dependsOn(testComp.compileAllTaskName)
        }
        aggregateTask.configure {
            dependsOn(execTask)
        }
    }

    private fun wireAndroidHostTarget(
        project: Project,
        target: KotlinTarget,
        extension: KJestExtension,
        aggregateTask: TaskProvider<Task>,
        cliArgsProvider: Provider<List<String>>,
        projectDirPath: String
    ) {
        val hostTestComp = target.compilations.firstOrNull {
            it.name == "hostTest" || it.name == "androidHostTest"
        } ?: return
        run {
            val discoveryTask = registerDiscoveryTask(
                project = project,
                taskSuffix = "AndroidHostTest",
                targetName = target.name,
                sourceCompilation = hostTestComp,
                extension = extension
            )
            hostTestComp.defaultSourceSet.kotlin.srcDir(discoveryTask.flatMap { it.outputDir })

            val agpHostTestTask = project.tasks.findByName("testAndroidHostTest") as? org.gradle.api.tasks.testing.Test
            val execTask = project.tasks.register("kjestAndroidHostTest", KJestExecTask::class.java) {
                group = VERIFICATION_GROUP
                description = "Runs knode:jest tests on Android hostTest"
                executionMode.set(KJestExecTask.MODE_JVM)
                mainClassName.set(GENERATED_MAIN_CLASS)
                if (agpHostTestTask != null) {
                    jvmClasspath.from(agpHostTestTask.classpath)
                } else {
                    jvmClasspath.from(hostTestComp.output.allOutputs)
                    jvmClasspath.from(hostTestComp.runtimeDependencyFiles)
                }
                cliArgs.set(cliArgsProvider)
                workingDirPath.set(projectDirPath)
                dependsOn(hostTestComp.compileTaskProvider)
                target.compilations.findByName("main")?.let { mainComp ->
                    dependsOn(mainComp.compileTaskProvider)
                }
            }
            aggregateTask.configure {
                dependsOn(execTask)
            }
        }
    }

    private fun wireNativeTarget(
        project: Project,
        target: KotlinNativeTarget,
        extension: KJestExtension,
        aggregateTask: TaskProvider<Task>,
        cliArgsProvider: Provider<List<String>>,
        projectDirPath: String
    ) {
        val capTarget = target.name.replaceFirstChar { it.uppercaseChar() }
        val mainComp = target.compilations.getByName("main")
        val testComp = target.compilations.getByName("test")

        val kjestComp = target.compilations.create("kjestTest")
        kjestComp.associateWith(mainComp)
        inheritTestSourceSet(project, testComp, kjestComp)

        val discoveryTask = registerDiscoveryTask(
            project = project,
            taskSuffix = "${capTarget}Test",
            targetName = target.name,
            sourceCompilation = testComp,
            extension = extension
        )
        kjestComp.defaultSourceSet.kotlin.srcDir(discoveryTask.flatMap { it.outputDir })

        target.binaries.executable("kjestRunner", listOf(NativeBuildType.DEBUG)) {
            compilation = kjestComp
            entryPoint = GENERATED_MAIN_ENTRY
        }

        val kjestBinary = target.binaries.getExecutable("kjestRunner", NativeBuildType.DEBUG)
        val linkTaskProvider = kjestBinary.linkTaskProvider
        val hostRunnable = isNativeTargetRunnableOnCurrentHost(target.konanTarget)

        val execTask = project.tasks.register("kjest${capTarget}Test", KJestExecTask::class.java) {
            group = VERIFICATION_GROUP
            description = "Runs knode:jest tests on native target ${target.name}"
            executionMode.set(KJestExecTask.MODE_NATIVE)
            executableFile.fileProvider(linkTaskProvider.flatMap { it.outputFile })
            cliArgs.set(cliArgsProvider)
            workingDirPath.set(projectDirPath)
            dependsOn(linkTaskProvider)
            onlyIf { hostRunnable }
        }
        if (hostRunnable) {
            aggregateTask.configure {
                dependsOn(execTask)
            }
        }
    }

    private fun wireJsOrWasmTarget(
        project: Project,
        target: KotlinJsIrTarget,
        extension: KJestExtension,
        aggregateTask: TaskProvider<Task>,
        cliArgsProvider: Provider<List<String>>,
        projectDirPath: String
    ) {
        val capTarget = target.name.replaceFirstChar { it.uppercaseChar() }
        val mainComp = target.compilations.getByName("main")
        val testComp = target.compilations.getByName("test")

        val kjestComp = target.compilations.create("kjestTest")
        kjestComp.associateWith(mainComp)
        inheritTestSourceSet(project, testComp, kjestComp)

        val discoveryTask = registerDiscoveryTask(
            project = project,
            taskSuffix = "${capTarget}Test",
            targetName = target.name,
            sourceCompilation = testComp,
            extension = extension
        )
        kjestComp.defaultSourceSet.kotlin.srcDir(discoveryTask.flatMap { it.outputDir })

        val executables = target.binaries.executable(kjestComp)
        val devBinary = executables.first { it.mode == KotlinJsBinaryMode.DEVELOPMENT }
        val syncTaskProvider = devBinary.linkSyncTask
        val mainFileProvider = devBinary.mainFile
        val distDirProvider = project.layout.dir(mainFileProvider.map { it.asFile.parentFile })
        val nodeExeProvider = resolveNodeExecutableProvider(project)

        if (target.isNodejsConfigured) {
            val nodeTask = project.tasks.register("kjest${capTarget}NodeTest", KJestExecTask::class.java) {
                group = VERIFICATION_GROUP
                description = "Runs knode:jest tests on ${target.name} (Node.js)"
                executionMode.set(KJestExecTask.MODE_NODE)
                executableFile.set(mainFileProvider)
                nodeExecutable.set(nodeExeProvider)
                cliArgs.set(cliArgsProvider)
                workingDirPath.set(projectDirPath)
                dependsOn(syncTaskProvider)
            }
            aggregateTask.configure {
                dependsOn(nodeTask)
            }
        }

        if (target.isBrowserConfigured) {
            val browserTask = project.tasks.register("kjest${capTarget}BrowserTest", KJestExecTask::class.java) {
                group = VERIFICATION_GROUP
                description = "Runs knode:jest tests on ${target.name} (Browser)"
                executionMode.set(KJestExecTask.MODE_BROWSER)
                executableFile.set(mainFileProvider)
                browserDistDir.set(distDirProvider)
                cliArgs.set(cliArgsProvider)
                workingDirPath.set(projectDirPath)
                dependsOn(syncTaskProvider)
            }
            if (target.name == "js") {
                project.tasks.withType(KotlinWebpack::class.java).configureEach {
                    if (compilation == kjestComp && mode == KotlinWebpackConfig.Mode.DEVELOPMENT) {
                        val wpTask = this
                        browserTask.configure {
                            executableFile.set(wpTask.outputDirectory.file(wpTask.mainOutputFileName))
                            browserDistDir.set(wpTask.outputDirectory)
                            dependsOn(wpTask)
                        }
                    }
                }
            }
        }
    }

    private fun inheritTestSourceSet(
        project: Project,
        testComp: KotlinCompilation<*>,
        kjestComp: KotlinCompilation<*>
    ) {
        val kjestSs = kjestComp.defaultSourceSet
        val testSs = testComp.defaultSourceSet

        // Evaluate source directories lazily via Provider so Kotlin's fallback default hierarchy
        // (which may connect commonTest/intermediate test source sets after our afterEvaluate hook)
        // is completely resolved before compile tasks resolve inputs.
        val ownDirs = kjestSs.kotlin.srcDirs.toSet()
        val ownResDirs = kjestSs.resources.srcDirs.toSet()
        kjestSs.kotlin.srcDirs(
            project.provider {
                testComp.allKotlinSourceSets
                    .asSequence()
                    .filter { !it.name.contains("kjest", ignoreCase = true) }
                    .flatMap { it.kotlin.srcDirs.asSequence() }
                    .filter { dir ->
                        !dir.absolutePath.contains("generated${File.separator}kjest") && dir !in ownDirs
                    }
                    .distinct()
                    .toList()
            }
        )
        kjestSs.resources.srcDirs(
            project.provider {
                testComp.allKotlinSourceSets
                    .asSequence()
                    .filter { !it.name.contains("kjest", ignoreCase = true) }
                    .flatMap { it.resources.srcDirs.asSequence() }
                    .filter { dir -> dir !in ownResDirs }
                    .distinct()
                    .toList()
            }
        )

        val kjestImplCfg = project.configurations.findByName(kjestSs.implementationConfigurationName)
        val kjestCompileOnlyCfg = project.configurations.findByName(kjestSs.compileOnlyConfigurationName)
        val kjestRuntimeOnlyCfg = project.configurations.findByName(kjestSs.runtimeOnlyConfigurationName)
        for (srcSet in testComp.allKotlinSourceSets) {
            if (srcSet.name.contains("kjest", ignoreCase = true)) continue
            project.configurations.findByName(srcSet.implementationConfigurationName)?.let { srcCfg ->
                if (kjestImplCfg != null && srcCfg !== kjestImplCfg) {
                    kjestImplCfg.extendsFrom(srcCfg)
                }
            }
            project.configurations.findByName(srcSet.compileOnlyConfigurationName)?.let { srcCfg ->
                if (kjestCompileOnlyCfg != null && srcCfg !== kjestCompileOnlyCfg) {
                    kjestCompileOnlyCfg.extendsFrom(srcCfg)
                }
            }
            project.configurations.findByName(srcSet.runtimeOnlyConfigurationName)?.let { srcCfg ->
                if (kjestRuntimeOnlyCfg != null && srcCfg !== kjestRuntimeOnlyCfg) {
                    kjestRuntimeOnlyCfg.extendsFrom(srcCfg)
                }
            }
        }

        val rawPairs: List<Pair<String?, String?>> = listOf(
            kjestSs.implementationConfigurationName to testSs.implementationConfigurationName,
            kjestSs.compileOnlyConfigurationName to testSs.compileOnlyConfigurationName,
            kjestSs.runtimeOnlyConfigurationName to testSs.runtimeOnlyConfigurationName,
            kjestComp.compileDependencyConfigurationName to testComp.compileDependencyConfigurationName,
            kjestComp.runtimeDependencyConfigurationName to testComp.runtimeDependencyConfigurationName
        )
        for ((targetCfgName, sourceCfgName) in rawPairs) {
            if (targetCfgName != null && sourceCfgName != null && targetCfgName != sourceCfgName) {
                val targetCfg = project.configurations.findByName(targetCfgName)
                val sourceCfg = project.configurations.findByName(sourceCfgName)
                if (targetCfg != null && sourceCfg != null) {
                    targetCfg.extendsFrom(sourceCfg)
                }
            }
        }
    }

    private fun registerDiscoveryTask(
        project: Project,
        taskSuffix: String,
        targetName: String,
        sourceCompilation: KotlinCompilation<*>,
        extension: KJestExtension
    ): TaskProvider<KJestTestDiscoveryTask> {
        val targetOutDir = project.layout.buildDirectory.dir("generated/kjest/$targetName/kotlin")
        val outDirFile = targetOutDir.get().asFile
        val excludedPath = outDirFile.absoluteFile.normalize().path
        val buildDirPath = project.layout.buildDirectory.get().asFile.absoluteFile.normalize().path
        return project.tasks.register("kjestDiscover$taskSuffix", KJestTestDiscoveryTask::class.java) {
            this.targetName.set(targetName)
            this.autoDiscoverSuites.set(extension.autoDiscoverSuites)
            this.outputDir.set(targetOutDir)
            for (sourceSet in sourceCompilation.allKotlinSourceSets) {
                if (sourceSet.name.contains("kjest", ignoreCase = true)) continue
                for (srcDir in sourceSet.kotlin.srcDirs) {
                    val normalizedSrc = srcDir.absoluteFile.normalize().path
                    if (normalizedSrc == excludedPath ||
                        normalizedSrc.startsWith(excludedPath + File.separator) ||
                        normalizedSrc == buildDirPath ||
                        normalizedSrc.startsWith(buildDirPath + File.separator)
                    ) {
                        continue
                    }
                    this.sourceFiles.from(project.fileTree(srcDir) { include("**/*.kt") })
                }
            }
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
                val found = nodejsDir.walkTopDown()
                    .maxDepth(4)
                    .firstOrNull { file ->
                        file.isFile && (file.name == "node.exe" || file.name == "node") && file.canExecute()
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
        private const val VERIFICATION_GROUP: String = "verification"
        private const val JACOCO_VERSION: String = "0.8.14"
        private const val GENERATED_MAIN_CLASS: String =
            "com.nexustools.knode.jest.generated.GeneratedKJestMainKt"
        private const val GENERATED_MAIN_ENTRY: String =
            "com.nexustools.knode.jest.generated.main"
    }
}
