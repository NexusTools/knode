rootProject.name = "knode-npm-gradle-plugin"

val includedBuildIdentity = runCatching {
    gradle.javaClass.getMethod("getIdentityPath").invoke(gradle)?.toString()
}.getOrNull().orEmpty().trimStart(':')
val sanitizedAliasId = includedBuildIdentity.replace(Regex("[^A-Za-z0-9_-]"), "_")
val rootHasDirectNpmPlugin = run {
    var rootGradle = gradle
    while (rootGradle.parent != null) {
        rootGradle = rootGradle.parent!!
    }
    if (rootGradle == gradle) {
        false
    } else {
        val canonicalSelfDir = runCatching { rootProject.projectDir.canonicalFile }.getOrElse { rootProject.projectDir }
        runCatching {
            rootGradle.includedBuilds.any { it.projectDir.canonicalFile == canonicalSelfDir }
        }.getOrElse { false }
    }
}
val isPrimaryNpmPluginBuild = includedBuildIdentity.isEmpty() ||
    !includedBuildIdentity.contains(':') ||
    (!rootHasDirectNpmPlugin && includedBuildIdentity == "GenericUI:genericui-knode-npm-gradle-plugin")
if (!isPrimaryNpmPluginBuild) {
    rootProject.buildFileName = "alias-root.gradle.kts"
    val aliasProjectPath = ":$sanitizedAliasId"
    val aliasDir = file("build-aliases/$sanitizedAliasId")
    aliasDir.mkdirs()
    val aliasBuildScript = file("build-aliases/$sanitizedAliasId/build.gradle.kts")
    val desiredScript = """
        import org.jetbrains.kotlin.gradle.dsl.JvmTarget
        import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

        plugins {
            `kotlin-dsl`
            `java-gradle-plugin`
        }

        group = "com.nexustools.knode.npm.alias.$sanitizedAliasId"
        version = "0.1.0-SNAPSHOT"

        java {
            sourceCompatibility = JavaVersion.VERSION_11
            targetCompatibility = JavaVersion.VERSION_11
        }

        tasks.withType<JavaCompile>().configureEach {
            options.release.set(11)
        }

        tasks.withType<KotlinCompile>().configureEach {
            compilerOptions {
                jvmTarget.set(JvmTarget.JVM_11)
            }
        }

        kotlin {
            sourceSets {
                named("main") {
                    kotlin.setSrcDirs(listOf(rootProject.file("src/main/kotlin")))
                }
                named("test") {
                    kotlin.setSrcDirs(emptyList<Any>())
                }
            }
        }

        sourceSets {
            named("main") {
                java.setSrcDirs(listOf(rootProject.file("src/main/java")))
                resources.setSrcDirs(listOf(rootProject.file("src/main/resources")))
            }
            named("test") {
                java.setSrcDirs(emptyList<Any>())
                resources.setSrcDirs(emptyList<Any>())
            }
        }

        dependencies {
            implementation(gradleApi())
            implementation(libs.kotlin.gradle.plugin)
        }

        gradlePlugin {
            plugins {
                create("knodeNpm") {
                    id = "com.nexustools.knode.npm"
                    implementationClass = "com.nexustools.knode.npm.gradle.KNodeNpmPackagePlugin"
                }
            }
        }
    """.trimIndent() + "\n"
    if (!aliasBuildScript.isFile || aliasBuildScript.readText() != desiredScript) {
        aliasBuildScript.writeText(desiredScript)
    }
    include(aliasProjectPath)
    project(aliasProjectPath).projectDir = aliasDir
}

pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}
