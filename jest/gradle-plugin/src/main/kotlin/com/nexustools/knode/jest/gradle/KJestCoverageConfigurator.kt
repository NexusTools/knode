package com.nexustools.knode.jest.gradle

import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.FileCollection
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.TaskProvider
import org.gradle.testing.jacoco.plugins.JacocoPlugin
import org.gradle.testing.jacoco.plugins.JacocoPluginExtension
import org.gradle.testing.jacoco.tasks.JacocoReport
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.KotlinCompilation
import org.jetbrains.kotlin.gradle.utils.NativeCompilerDownloader
import java.io.File
import java.util.concurrent.atomic.AtomicReference

/**
 * Configures JaCoCo coverage (JVM + Android with duplicate class deduplication), V8/CDP coverage
 * (Node.js + Browser), and LLVM source-based coverage (Kotlin/Native) for `knode:jest` tasks.
 */
object KJestCoverageConfigurator {
    const val JACOCO_VERSION: String = "0.8.16"
    private const val VERIFICATION_GROUP: String = "verification"

    private val STANDARD_CLASS_EXCLUDES: List<String> = listOf(
        "**/R.class",
        "**/R\$*.class",
        "**/BuildConfig.*",
        "**/Manifest*.*",
        "**/*Test*.*",
        "**/*Jest*.*",
        "**/GeneratedKJestMainKt*"
    )

    fun configureJvmAndAndroidJacoco(
        project: Project,
        prefix: String
    ) {
        val jvmAndAndroidExecTasks = mutableListOf<TaskProvider<KJestExecTask>>()
        val jvmOnlyExecTasks = mutableListOf<TaskProvider<KJestExecTask>>()
        val androidOnlyExecTasks = mutableListOf<TaskProvider<KJestExecTask>>()

        val allExecDataFiles = mutableListOf<Provider<RegularFile>>()
        val jvmExecDataFiles = mutableListOf<Provider<RegularFile>>()
        val androidExecDataFiles = mutableListOf<Provider<RegularFile>>()

        project.tasks.withType(KJestExecTask::class.java).forEach { task ->
            if (task.executionMode.orNull == KJestExecTask.MODE_JVM) {
                val execOut = project.layout.buildDirectory.file("jacoco/${task.name}.exec")
                val provider = project.tasks.named(task.name, KJestExecTask::class.java)
                jvmAndAndroidExecTasks.add(provider)
                allExecDataFiles.add(execOut)
                if (task.name.endsWith("Android")) {
                    androidOnlyExecTasks.add(provider)
                    androidExecDataFiles.add(execOut)
                } else {
                    jvmOnlyExecTasks.add(provider)
                    jvmExecDataFiles.add(execOut)
                }
            }
        }

        if (jvmAndAndroidExecTasks.isEmpty()) return

        project.plugins.apply(JacocoPlugin::class.java)
        project.extensions.getByType(JacocoPluginExtension::class.java).toolVersion = JACOCO_VERSION
        val jacocoAgentConfig = project.configurations.getByName("jacocoAgent")

        for (taskProvider in jvmAndAndroidExecTasks) {
            taskProvider.configure {
                val execOut = project.layout.buildDirectory.file("jacoco/$name.exec")
                jacocoAgentFiles.from(jacocoAgentConfig)
                jacocoExecFile.set(execOut)
            }
        }

        val kmp = project.extensions.findByType(KotlinMultiplatformExtension::class.java)
        val jvmMainComp: KotlinCompilation<*>?
        val androidMainComp: KotlinCompilation<*>?
        if (kmp != null) {
            jvmMainComp = kmp.targets.findByName("jvm")?.compilations?.findByName("main")
            androidMainComp = kmp.targets.findByName("android")?.compilations?.findByName("main")
        } else {
            jvmMainComp = project.extensions.findByType(KotlinJvmProjectExtension::class.java)
                ?.target
                ?.compilations
                ?.findByName("main")
            androidMainComp = null
        }

        if (jvmMainComp == null && androidMainComp == null) return

        val jvmClassTrees = jvmMainComp?.let { filteredClassTrees(project, it) }
        val jvmSrcDirs = jvmMainComp?.let { comp ->
            project.provider { comp.allKotlinSourceSets.flatMap { it.kotlin.srcDirs }.distinct() }
        }

        val androidClassTrees = androidMainComp?.let { filteredClassTrees(project, it) }
        val androidSrcDirs = androidMainComp?.let { comp ->
            project.provider { comp.allKotlinSourceSets.flatMap { it.kotlin.srcDirs }.distinct() }
        }

        if (jvmMainComp != null && androidMainComp != null) {
            if (jvmOnlyExecTasks.isNotEmpty() && jvmClassTrees != null && jvmSrcDirs != null) {
                registerJacocoReportTask(
                    project = project,
                    taskName = "${prefix}JvmCoverageReport",
                    description = "Generates JaCoCo XML/CSV coverage reports for knode:jest JVM tests",
                    execDataFiles = jvmExecDataFiles,
                    classTrees = jvmClassTrees,
                    srcDirs = jvmSrcDirs,
                    execTasks = jvmOnlyExecTasks
                )
            }
            if (androidOnlyExecTasks.isNotEmpty() && androidClassTrees != null && androidSrcDirs != null) {
                registerJacocoReportTask(
                    project = project,
                    taskName = "${prefix}AndroidCoverageReport",
                    description = "Generates JaCoCo XML/CSV coverage reports for knode:jest Android host tests",
                    execDataFiles = androidExecDataFiles,
                    classTrees = androidClassTrees,
                    srcDirs = androidSrcDirs,
                    execTasks = androidOnlyExecTasks
                )
            }

            // Combined report: exclude relative .class paths already present in jvmMain from androidMain
            val jvmRelClassesCache = AtomicReference<Set<String>?>(null)
            fun resolveJvmRelativeClassPaths(): Set<String> {
                jvmRelClassesCache.get()?.let { return it }
                val collected = hashSetOf<String>()
                for (dir in jvmMainComp.output.classesDirs.files) {
                    if (dir.isDirectory) {
                        val base = dir.toPath()
                        dir.walkTopDown()
                            .filter { it.isFile && it.extension == "class" }
                            .forEach { file ->
                                collected.add(base.relativize(file.toPath()).toString().replace('\\', '/'))
                            }
                    }
                }
                jvmRelClassesCache.compareAndSet(null, collected)
                return jvmRelClassesCache.get() ?: collected
            }

            val deduplicatedAndroidTrees = androidMainComp.output.classesDirs.map { dir ->
                project.fileTree(dir) {
                    exclude(STANDARD_CLASS_EXCLUDES)
                    exclude { element ->
                        !element.isDirectory && element.relativePath.pathString in resolveJvmRelativeClassPaths()
                    }
                }
            }
            val combinedClassTrees = project.files(jvmClassTrees, deduplicatedAndroidTrees)
            val combinedSrcDirs = project.provider {
                (jvmSrcDirs?.get().orEmpty() + androidSrcDirs?.get().orEmpty()).distinct()
            }

            registerJacocoReportTask(
                project = project,
                taskName = "${prefix}CoverageReport",
                description = "Generates combined JaCoCo XML/CSV coverage reports for knode:jest JVM/Android tests",
                execDataFiles = allExecDataFiles,
                classTrees = combinedClassTrees,
                srcDirs = combinedSrcDirs,
                execTasks = jvmAndAndroidExecTasks
            )
        } else {
            val singleClassTrees = jvmClassTrees ?: androidClassTrees ?: return
            val singleSrcDirs = jvmSrcDirs ?: androidSrcDirs ?: return
            registerJacocoReportTask(
                project = project,
                taskName = "${prefix}CoverageReport",
                description = "Generates JaCoCo XML/CSV coverage reports for knode:jest JVM/Android tests",
                execDataFiles = allExecDataFiles,
                classTrees = singleClassTrees,
                srcDirs = singleSrcDirs,
                execTasks = jvmAndAndroidExecTasks
            )
        }
    }

    fun configureJsAndNativeCoverage(
        project: Project,
        extension: KJestExtension
    ) {
        val coverageProp = project.providers.gradleProperty("kjestCoverage")
            .orNull
            ?.equals("true", ignoreCase = true) == true
        val jsCovProp = project.providers.gradleProperty("kjestJsCoverage")
            .orNull
            ?.equals("true", ignoreCase = true) == true
        val nativeCovProp = project.providers.gradleProperty("kjestNativeCoverage")
            .orNull
            ?.equals("true", ignoreCase = true) == true

        val enableJs = coverageProp || jsCovProp || extension.coverage.getOrElse(false) || extension.jsCoverage.getOrElse(false)
        val enableNative = coverageProp || nativeCovProp || extension.coverage.getOrElse(false) || extension.nativeCoverage.getOrElse(false)

        if (!enableJs && !enableNative) return

        val konanHomeProvider = if (enableNative) {
            val konanHomeDefault = try {
                NativeCompilerDownloader(project).compilerDirectory.absolutePath
            } catch (err: GradleException) {
                project.logger.warn("Unable to locate default Kotlin/Native home via NativeCompilerDownloader: ${err.message}")
                null
            } catch (err: IllegalStateException) {
                project.logger.warn("Unable to locate default Kotlin/Native home via NativeCompilerDownloader: ${err.message}")
                null
            }
            val base = project.providers.gradleProperty("kotlin.native.home")
            if (konanHomeDefault != null) base.orElse(konanHomeDefault) else base
        } else {
            null
        }

        project.tasks.withType(KJestExecTask::class.java).configureEach {
            when (executionMode.orNull) {
                KJestExecTask.MODE_NODE, KJestExecTask.MODE_BROWSER -> {
                    if (enableJs) {
                        jsCoverageOutputDir.set(
                            project.layout.buildDirectory.dir("reports/kjest/coverage/$name")
                        )
                    }
                }
                KJestExecTask.MODE_NATIVE -> {
                    if (enableNative) {
                        nativeCoverageOutputDir.set(
                            project.layout.buildDirectory.dir("reports/kjest/coverage/$name")
                        )
                        if (konanHomeProvider != null) {
                            konanHomePath.set(konanHomeProvider)
                        }
                    }
                }
            }
        }
    }

    private fun filteredClassTrees(project: Project, comp: KotlinCompilation<*>): FileCollection {
        val trees = comp.output.classesDirs.map { dir ->
            project.fileTree(dir) {
                exclude(STANDARD_CLASS_EXCLUDES)
            }
        }
        return project.files(trees)
    }

    private fun registerJacocoReportTask(
        project: Project,
        taskName: String,
        description: String,
        execDataFiles: List<Provider<RegularFile>>,
        classTrees: FileCollection,
        srcDirs: Provider<List<File>>,
        execTasks: List<TaskProvider<KJestExecTask>>
    ) {
        if (project.tasks.findByName(taskName) != null) return
        project.tasks.register(taskName, JacocoReport::class.java) {
            group = VERIFICATION_GROUP
            this.description = description
            executionData.from(execDataFiles)
            classDirectories.from(classTrees)
            sourceDirectories.from(srcDirs)
            reports {
                xml.required.set(true)
                csv.required.set(true)
                html.required.set(false)
            }
            mustRunAfter(execTasks)
        }
    }
}
