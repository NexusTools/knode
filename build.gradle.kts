import org.gradle.api.Project
import org.gradle.api.artifacts.ProjectDependency
import org.gradle.api.tasks.testing.Test
import org.gradle.testing.jacoco.plugins.JacocoPlugin
import org.gradle.testing.jacoco.plugins.JacocoPluginExtension
import org.gradle.testing.jacoco.tasks.JacocoReport
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.KotlinCompilation
import org.jetbrains.kotlin.gradle.tasks.BaseKotlinCompile
import org.jetbrains.kotlin.gradle.tasks.KotlinNativeCompile

plugins {
    alias(libs.plugins.androidMultiplatformLibrary) apply false
    alias(libs.plugins.kotlinJvm) apply false
    alias(libs.plugins.kotlinMultiplatform) apply false
}

allprojects {
    val parentSuffix = parent?.path?.trimStart(':')?.replace(':', '.') ?: ""
    group = if (parentSuffix.isEmpty()) {
        "com.nexustools.knode"
    } else {
        "com.nexustools.knode.$parentSuffix"
    }
    version = "0.1.0-SNAPSHOT"

    tasks.withType(org.gradle.api.tasks.testing.AbstractTestTask::class.java).configureEach {
        timeout.set(java.time.Duration.ofSeconds(120))
    }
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

    val coverageEnabled = providers.gradleProperty("kjestCoverage")
        .orNull
        ?.equals("true", ignoreCase = true) == true
    if (coverageEnabled) {
        for (subproject in subprojects) {
            if (subproject.plugins.findPlugin("com.nexustools.knode.jest") != null) continue
            val testTask = (subproject.tasks.findByName("jvmTest") as? Test)
                ?: (subproject.tasks.findByName("testAndroidHostTest") as? Test)
                ?: continue
            subproject.plugins.apply(JacocoPlugin::class.java)
            subproject.extensions.getByType(JacocoPluginExtension::class.java).toolVersion = "0.8.14"
            val kmpCov = subproject.extensions.findByType(KotlinMultiplatformExtension::class.java)
            val mainComp = if (kmpCov != null) {
                kmpCov.targets.findByName("jvm")?.compilations?.findByName("main")
                    ?: kmpCov.targets.findByName("android")?.compilations?.findByName("main")
            } else {
                subproject.extensions.findByType(KotlinJvmProjectExtension::class.java)
                    ?.target
                    ?.compilations
                    ?.findByName("main")
            }
            if (mainComp != null && subproject.tasks.findByName("jacocoTestReport") == null) {
                val classTrees = mainComp.output.classesDirs.map { dir ->
                    subproject.fileTree(dir) {
                        exclude("**/R.class", "**/R\$*.class", "**/BuildConfig.*", "**/Manifest*.*", "**/*Test*.*")
                    }
                }
                val srcDirs = mainComp.allKotlinSourceSets.flatMap { it.kotlin.srcDirs }.distinct()
                val execFile = subproject.layout.buildDirectory.file("jacoco/${testTask.name}.exec")
                subproject.tasks.register("jacocoTestReport", JacocoReport::class.java) {
                    group = "verification"
                    description = "Generates JaCoCo XML/CSV coverage reports for ${testTask.name}"
                    executionData.from(execFile)
                    classDirectories.from(classTrees)
                    sourceDirectories.from(srcDirs)
                    reports {
                        xml.required.set(true)
                        csv.required.set(true)
                        html.required.set(false)
                    }
                    mustRunAfter(testTask)
                }
            }
        }
    }
}
