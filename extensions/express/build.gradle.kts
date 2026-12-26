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
        namespace = "com.nexustools.knode.express"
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

    mingwX64 {
        binaries.all {
            linkerOpts("-lws2_32", "-lbcrypt")
        }
    }
    linuxX64()
    linuxArm64()

    js {
        nodejs()
    }

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        nodejs()
    }

    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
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
            group("jsAndWasm") {
                withJs()
                withWasmJs()
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":common"))
            api(project(":modules:http"))
            api(project(":modules:https"))
            api(project(":modules:net"))
            api(project(":modules:tls"))
            api(project(":modules:fs"))
            api(project(":modules:path"))
            api(project(":modules:url"))
            api(project(":modules:querystring"))
            api(project(":modules:crypto"))
            api(project(":modules:zlib"))
            api(project(":modules:stream"))
            api(project(":extensions:nulllogger"))
            implementation(libs.kotlinx.coroutines.core)
        }
        val commonJest = maybeCreate("commonJest").apply {
            dependencies {
                implementation(project(":jest:core"))
            }
        }
        val systemJest = maybeCreate("systemJest").apply { dependsOn(commonJest) }
        maybeCreate("jvmJest").apply { dependsOn(systemJest) }
        maybeCreate("androidJest").apply { dependsOn(systemJest) }
        maybeCreate("nativeJest").apply { dependsOn(systemJest) }
        val jsAndWasmJest = maybeCreate("jsAndWasmJest").apply {
            dependsOn(commonJest)
            dependencies {
                implementation(project(":nodejs"))
            }
        }
        maybeCreate("jsJest").apply { dependsOn(jsAndWasmJest) }
        maybeCreate("wasmJsJest").apply { dependsOn(jsAndWasmJest) }
    }
}
