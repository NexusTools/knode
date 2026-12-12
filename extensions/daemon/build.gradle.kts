import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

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
        namespace = "com.nexustools.knode.daemon"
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
            api(project(":extensions:binarycodecs"))
            api(libs.kotlinx.coroutines.core)
        }
        val commonJest = maybeCreate("commonJest").apply {
            dependencies {
                implementation(project(":jest:core"))
            }
        }
        val systemJest = maybeCreate("systemJest").apply {
            dependsOn(commonJest)
        }
        maybeCreate("jvmJest").apply { dependsOn(systemJest) }
        maybeCreate("androidJest").apply { dependsOn(systemJest) }
        val nativeDesktopJest = maybeCreate("nativeDesktopJest").apply {
            dependsOn(systemJest)
        }
        maybeCreate("mingwJest").apply { dependsOn(nativeDesktopJest) }
        maybeCreate("linuxJest").apply { dependsOn(nativeDesktopJest) }
        maybeCreate("macosJest").apply { dependsOn(nativeDesktopJest) }
        named("systemMain").dependencies {
            api(project(":system"))
            api(project(":extensions:ipc"))
            api(project(":modules:fs"))
            api(project(":modules:path"))
            api(project(":modules:os"))
        }
        named("jsAndWasmMain").dependencies {
            implementation(project(":extensions:ipc"))
            implementation(project(":modules:fs"))
            implementation(project(":modules:path"))
            implementation(project(":modules:os"))
        }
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
