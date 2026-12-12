import org.gradle.api.Project
import org.gradle.api.artifacts.ProjectDependency
import org.gradle.api.tasks.testing.AbstractTestTask
import org.gradle.testing.jacoco.plugins.JacocoPluginExtension
import org.gradle.testing.jacoco.tasks.JacocoReport
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.KotlinCompilation
import org.jetbrains.kotlin.gradle.tasks.BaseKotlinCompile
import org.jetbrains.kotlin.gradle.tasks.KotlinNativeCompile
import java.io.File

plugins {
    alias(libs.plugins.androidMultiplatformLibrary) apply false
    alias(libs.plugins.kotlinJvm) apply false
    alias(libs.plugins.kotlinMultiplatform) apply false
    jacoco
}

configure<JacocoPluginExtension> {
    toolVersion = "0.8.16"
}

allprojects {
    val parentSuffix = parent?.path?.trimStart(':')?.replace(':', '.') ?: ""
    group = if (parentSuffix.isEmpty()) {
        "com.nexustools.knode"
    } else {
        "com.nexustools.knode.$parentSuffix"
    }
    version = "0.1.0-SNAPSHOT"
}

fun addFriendCompilation(
    consumer: KotlinCompilation<*>,
    friendProj: Project,
    friendComp: KotlinCompilation<*>
) {
    val friendOutputs = friendComp.output.classesDirs
    val friendTargetName = friendComp.target.name
    val isJvmOrAndroid = friendTargetName == "jvm" ||
        friendTargetName == "android" ||
        friendTargetName.isEmpty()
    val jarTaskNames = if (isJvmOrAndroid) {
        setOf(
            "jvmJar",
            "jar",
            "bundleAndroidMainClassesToCompileJar",
            "bundleAndroidMainClassesToRuntimeJar"
        )
    } else {
        emptySet()
    }
    val friendJarOutputs = friendProj.tasks.matching { it.name in jarTaskNames }
    consumer.compileTaskProvider.configure {
        when (this) {
            is BaseKotlinCompile -> {
                friendPaths.from(friendOutputs)
                if (isJvmOrAndroid) {
                    friendPaths.from(friendJarOutputs)
                }
            }
            is KotlinNativeCompile -> {
                val friendModuleCol = javaClass.methods
                    .firstOrNull { it.name.startsWith("getFriendModule") && it.parameterCount == 0 }
                    ?.invoke(this) as? org.gradle.api.file.ConfigurableFileCollection
                friendModuleCol?.from(friendOutputs)
            }
        }
    }
}

fun collectDirectProjectDependencies(project: Project, commonOnly: Boolean): Set<Project> {
    val result = linkedSetOf<Project>()
    for (config in project.configurations.toList()) {
        if (commonOnly) {
            val name = config.name
            val isCommonConfig = name.startsWith("commonMain") ||
                name == "api" ||
                name == "implementation" ||
                name == "compileOnly"
            if (!isCommonConfig) continue
        }
        for (dep in config.dependencies.withType(ProjectDependency::class.java)) {
            val targetProject = project.rootProject.findProject(dep.path)
            if (targetProject != null && targetProject != project) {
                result.add(targetProject)
            }
        }
    }
    return result
}

fun collectTransitiveFriendProjects(start: Project, commonOnly: Boolean): Set<Project> {
    val visited = linkedSetOf<Project>()
    val queue = ArrayDeque<Project>()
    for (direct in collectDirectProjectDependencies(start, commonOnly)) {
        if (visited.add(direct)) {
            queue.add(direct)
        }
    }
    while (queue.isNotEmpty()) {
        val current = queue.removeFirst()
        for (next in collectDirectProjectDependencies(current, commonOnly)) {
            if (next != start && visited.add(next)) {
                queue.add(next)
            }
        }
    }
    return visited
}

gradle.projectsEvaluated {
    for (subproject in subprojects) {
        if (
            subproject.path == ":common" ||
            subproject.path == ":gradle-plugin" ||
            subproject.path == ":idea-plugin" ||
            subproject.path == ":jest:gradle-plugin"
        ) {
            continue
        }

        val kmpExt = subproject.extensions.findByType(KotlinMultiplatformExtension::class.java)
        if (kmpExt != null) {
            val allFriends = collectTransitiveFriendProjects(subproject, commonOnly = false)
            val commonFriends = collectTransitiveFriendProjects(subproject, commonOnly = true)

            for (target in kmpExt.targets) {
                for (compilation in target.compilations) {
                    if (target.name == "metadata") {
                        val depSourceSetNames = compilation.allKotlinSourceSets.map { it.name }.toSet()
                        val isNativeMeta = compilation.name in setOf(
                            "nativeMain", "nativeDesktopMain", "appleMain", "iosMain", "macosMain", "linuxMain", "mingwMain"
                        )
                        val isDesktopNativeMeta = compilation.name in setOf("nativeDesktopMain", "macosMain", "linuxMain", "mingwMain")
                        val isAppleMeta = compilation.name in setOf("appleMain", "iosMain", "macosMain")
                        for (friendProj in commonFriends) {
                            val friendKmp = friendProj.extensions.findByType(KotlinMultiplatformExtension::class.java)
                                ?: continue
                            if (friendKmp.targets.count { it.name != "metadata" } <= 1) continue
                            val friendMetaTarget = friendKmp.targets.findByName("metadata") ?: continue
                            for (friendComp in friendMetaTarget.compilations) {
                                val fName = friendComp.name
                                if (fName == "commonMain" ||
                                    fName == compilation.name ||
                                    fName in depSourceSetNames ||
                                    (isNativeMeta && fName == "nativeMain") ||
                                    (isDesktopNativeMeta && fName == "nativeDesktopMain") ||
                                    (isAppleMeta && fName == "appleMain")
                                ) {
                                    addFriendCompilation(compilation, friendProj, friendComp)
                                }
                            }
                        }
                    } else {
                        for (friendProj in allFriends) {
                            val friendKmp = friendProj.extensions.findByType(KotlinMultiplatformExtension::class.java)
                            if (friendKmp != null) {
                                val friendTarget = friendKmp.targets.findByName(target.name)
                                val friendComp = friendTarget?.compilations?.findByName("main")
                                    ?: friendTarget?.compilations?.findByName("${target.name}Main")
                                if (friendComp != null) {
                                    addFriendCompilation(compilation, friendProj, friendComp)
                                }
                            } else if (target.name == "jvm") {
                                val friendJvm = friendProj.extensions.findByType(KotlinJvmProjectExtension::class.java)
                                val friendComp = friendJvm?.target?.compilations?.findByName("main")
                                if (friendComp != null) {
                                    addFriendCompilation(compilation, friendProj, friendComp)
                                }
                            }
                        }
                    }
                }
            }
        }

        val jvmExt = subproject.extensions.findByType(KotlinJvmProjectExtension::class.java)
        if (jvmExt != null) {
            val allFriends = collectTransitiveFriendProjects(subproject, commonOnly = false)
            for (compilation in jvmExt.target.compilations) {
                for (friendProj in allFriends) {
                    val friendKmp = friendProj.extensions.findByType(KotlinMultiplatformExtension::class.java)
                    if (friendKmp != null) {
                        val friendComp = friendKmp.targets.findByName("jvm")
                            ?.compilations
                            ?.findByName("main")
                        if (friendComp != null) {
                            addFriendCompilation(compilation, friendProj, friendComp)
                        }
                    } else {
                        val friendJvm = friendProj.extensions.findByType(KotlinJvmProjectExtension::class.java)
                        val friendComp = friendJvm?.target?.compilations?.findByName("main")
                        if (friendComp != null) {
                            addFriendCompilation(compilation, friendProj, friendComp)
                        }
                    }
                }
            }
        }
    }

    val rootAggregateNames = listOf(
        "jest",
        "jestJvm",
        "jestAndroid",
        "jestWindows",
        "jestWindowsX64",
        "jestLinux",
        "jestLinuxX64",
        "jestLinuxArm64",
        "jestMacos",
        "jestMacosArm64",
        "jestMacosX64",
        "jestIos",
        "jestIosSimulatorArm64",
        "jestIosArm64",
        "jestIosX64",
        "jestNode",
        "jestNodeJs",
        "jestNodeWasmJs",
        "jestWeb",
        "jestWebJs",
        "jestWebWasmJs",
        "jestCoverageReport",
        "verifyKNodeJestOnlyTests"
    )
    for (taskName in rootAggregateNames) {
        val matchingSubTasks = subprojects.mapNotNull { it.tasks.findByName(taskName) }
        val pluginBuildTask = if ((taskName == "jest" || taskName == "jestJvm") &&
            gradle.includedBuilds.any { it.name == "knode-jest-gradle-plugin" }
        ) {
            gradle.includedBuild("knode-jest-gradle-plugin").task(":$taskName")
        } else {
            null
        }
        if (matchingSubTasks.isNotEmpty() || pluginBuildTask != null) {
            val taskGroup = "verification"
            val existing = tasks.findByName(taskName)
            val provider = if (existing != null) {
                tasks.named(taskName)
            } else {
                tasks.register(taskName) {
                    group = taskGroup
                    description = "Aggregates $taskName across KNode modules"
                }
            }
            provider.configure {
                if (matchingSubTasks.isNotEmpty()) {
                    dependsOn(matchingSubTasks)
                }
                if (pluginBuildTask != null) {
                    dependsOn(pluginBuildTask)
                }
            }
        }
    }
}

val jacocoMergedExcludes = listOf(
    "**/R.class",
    "**/R\$*.class",
    "**/BuildConfig.*",
    "**/Manifest*.*",
    "**/GeneratedKJestMainKt*",
    "**/*Test*.*"
)

tasks.register<JacocoReport>("jestCoverageReportMerged") {
    group = "verification"
    description = "Generates merged JaCoCo XML and CSV coverage reports across all KNode subprojects."
    executionData.from(provider {
        subprojects.flatMap { sub ->
            val jacocoDir = File(sub.layout.buildDirectory.get().asFile, "jacoco")
            if (!jacocoDir.isDirectory) {
                emptyList()
            } else {
                jacocoDir.listFiles()
                    ?.filter { it.isFile && it.extension == "exec" && it.exists() }
                    .orEmpty()
            }
        }
    })
    classDirectories.from(provider {
        val seenClassRelPaths = HashSet<String>()
        val trees = mutableListOf<Any>()
        for (sub in subprojects) {
            val buildDir = sub.layout.buildDirectory.get().asFile
            val candidateDirs = listOf(
                File(buildDir, "classes/kotlin/jvm/main"),
                File(buildDir, "classes/kotlin/main"),
                File(buildDir, "classes/java/main"),
                File(buildDir, "classes/kotlin/android/main")
            ).filter { it.isDirectory }
            for (dir in candidateDirs) {
                val alreadySeenSnapshot = HashSet(seenClassRelPaths)
                trees.add(
                    sub.fileTree(dir) {
                        include("**/*.class")
                        exclude(jacocoMergedExcludes)
                        if (alreadySeenSnapshot.isNotEmpty()) {
                            exclude { details ->
                                !details.isDirectory &&
                                    details.relativePath.pathString in alreadySeenSnapshot
                            }
                        }
                    }
                )
                dir.walkTopDown()
                    .filter { it.isFile && it.extension == "class" }
                    .forEach { file ->
                        seenClassRelPaths.add(file.relativeTo(dir).invariantSeparatorsPath)
                    }
            }
        }
        trees
    })
    sourceDirectories.from(provider {
        subprojects.flatMap { sub ->
            val srcRoot = sub.file("src")
            if (!srcRoot.isDirectory) {
                emptyList()
            } else {
                srcRoot.listFiles()
                    ?.filter { it.isDirectory && (it.name == "main" || it.name.endsWith("Main")) }
                    ?.flatMap { ssDir ->
                        listOf(File(ssDir, "kotlin"), File(ssDir, "java")).filter { it.isDirectory }
                    }
                    .orEmpty()
            }
        }.distinct()
    })
    reports {
        xml.required.set(true)
        xml.outputLocation.set(layout.buildDirectory.file("reports/jacoco/jestCoverageReportMerged/jestCoverageReportMerged.xml"))
        csv.required.set(true)
        csv.outputLocation.set(layout.buildDirectory.file("reports/jacoco/jestCoverageReportMerged/jestCoverageReportMerged.csv"))
        html.required.set(false)
    }
    mustRunAfter(provider {
        subprojects.flatMap { sub ->
            val names = buildSet {
                addAll(sub.tasks.withType(JacocoReport::class.java).names)
                addAll(sub.tasks.withType(AbstractTestTask::class.java).names)
                addAll(sub.tasks.names.filter { it == "jest" || it.startsWith("jest") })
            }
            names.map { sub.tasks.named(it) }
        }
    })
    onlyIf {
        executionData.files.any { it.exists() && it.length() > 0L }
    }
}
