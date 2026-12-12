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
        namespace = "com.nexustools.knode.ipc"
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
            linkerOpts("-ladvapi32")
        }
    }
    linuxX64 {
        binaries.all {
            linkerOpts("-lrt")
        }
    }
    linuxArm64 {
        binaries.all {
            linkerOpts("-lrt")
        }
    }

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
            api(project(":extensions:binarycodecs"))
            api(project(":modules:net"))
            api(project(":modules:fs"))
            api(project(":modules:stream"))
            api(libs.kotlinx.coroutines.core)
        }
        val commonJest = maybeCreate("commonJest").apply {
            dependencies {
                implementation(project(":jest:core"))
            }
        }
        val jsAndWasmJest = maybeCreate("jsAndWasmJest").apply {
            dependsOn(commonJest)
        }
        maybeCreate("jsJest").apply { dependsOn(jsAndWasmJest) }
        maybeCreate("wasmJsJest").apply { dependsOn(jsAndWasmJest) }
        named("jvmAndAndroidMain").dependencies {
            implementation(project(":system"))
            implementation(project(":jvm"))
        }
        named("androidMain").dependencies {
            implementation(project(":mobile"))
            implementation(libs.androidx.core.ktx)
            implementation(libs.kotlinx.coroutinesAndroid)
        }
        named("nativeMain").dependencies {
            implementation(project(":system"))
        }
        named("appleMain").dependencies {
            implementation(project(":apple"))
        }
        named("iosMain").dependencies {
            implementation(project(":mobile"))
        }
        named("macosMain").dependencies {
            implementation(project(":desktop"))
        }
        named("mingwMain").dependencies {
            implementation(project(":desktop"))
        }
        named("linuxMain").dependencies {
            implementation(project(":desktop"))
        }
    }
}
