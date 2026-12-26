import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

group = "com.nexustools.knode.extensions"

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
    id("com.nexustools.knode.jest")
}

kotlin {
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }

    android {
        namespace = "com.nexustools.knode.codeanalysis"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()

        withHostTestBuilder {
            sourceSetTreeName = "jest"
        }.configure {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }

        compilerOptions {
            jvmTarget = JvmTarget.JVM_11
        }
    }

    iosArm64()
    iosSimulatorArm64()

    macosArm64()

    mingwX64()
    linuxX64()
    linuxArm64()

    js {
        browser()
        nodejs()
    }

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        browser()
        nodejs()
    }

    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
            group("system") {
                group("jvmAndAndroid") {
                    withJvm()
                    withCompilations { it.target.name == "android" }
                }
                group("native") {
                    group("nativeDesktop") {
                        withMingw()
                        withLinux()
                        withMacos()
                    }
                }
            }
            group("jsAndWasm") {
                withJs()
                withWasmJs()
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":common"))
            api(project(":extensions:ast:common"))
            implementation(project(":extensions:nulllogger"))
            implementation(project(":extensions:binarycodecs"))
            implementation(project(":modules:fs"))
            implementation(project(":modules:path"))
            implementation(project(":modules:crypto"))
        }
        val commonJest = maybeCreate("commonJest").apply {
            dependencies {
                implementation(project(":jest:core"))
                implementation(project(":modules:os"))
                implementation(project(":modules:fs"))
                implementation(project(":modules:path"))
                implementation(project(":modules:crypto"))
                implementation(project(":extensions:ast:kotlin"))
                implementation(project(":extensions:ast:java"))
                implementation(project(":extensions:ast:javascript"))
                implementation(project(":extensions:ast:typescript"))
                implementation(project(":extensions:ast:php"))
                implementation(project(":extensions:ast:swift"))
                implementation(project(":extensions:ast:python"))
                implementation(project(":extensions:ast:c"))
                implementation(project(":extensions:ast:cpp"))
                implementation(project(":extensions:ast:objc"))
                implementation(project(":extensions:ast:csharp"))
                implementation(project(":extensions:ast:rust"))
                implementation(project(":extensions:ast:go"))
                implementation(project(":extensions:ast:dart"))
                implementation(project(":extensions:ast:ruby"))
                implementation(project(":extensions:ast:sql"))
                implementation(project(":extensions:ast:html"))
                implementation(project(":extensions:ast:css"))
                implementation(project(":extensions:ast:json"))
                implementation(project(":extensions:ast:yaml"))
                implementation(project(":extensions:ast:toml"))
                implementation(project(":extensions:ast:markdown"))
                implementation(project(":extensions:ast:shell"))
                implementation(project(":extensions:ast:glsl"))
            }
        }
        val systemJest = maybeCreate("systemJest").apply {
            dependsOn(commonJest)
        }
        maybeCreate("jvmJest").apply { dependsOn(systemJest) }
        maybeCreate("androidJest").apply { dependsOn(systemJest) }
        maybeCreate("nativeJest").apply { dependsOn(systemJest) }
        val jsAndWasmJest = maybeCreate("jsAndWasmJest").apply {
            dependsOn(commonJest)
            dependencies {
                implementation(project(":nodejs"))
                implementation(project(":web"))
            }
        }
        maybeCreate("jsJest").apply { dependsOn(jsAndWasmJest) }
        maybeCreate("wasmJsJest").apply { dependsOn(jsAndWasmJest) }
    }
}

kjest {
    timeoutMs.set(120_000L)
}
