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
        namespace = "com.nexustools.knode.modules.os"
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

    listOf(
        iosArm64(),
        iosSimulatorArm64(),
        macosArm64()
    ).forEach { appleTarget ->
        appleTarget.compilations.getByName("main") {
            cinterops {
                create("appleos") {
                    defFile(project.file("src/nativeInterop/cinterop/appleos.def"))
                    packageName("com.nexustools.knode.modules.os.appleos")
                }
            }
        }
    }

    mingwX64 {
        compilations.getByName("main") {
            cinterops {
                create("win32os") {
                    defFile(project.file("src/nativeInterop/cinterop/win32os.def"))
                    packageName("com.nexustools.knode.modules.os.win32os")
                    includeDirs("src/nativeInterop/cinterop")
                }
            }
        }
        binaries.all {
            linkerOpts("-lws2_32", "-liphlpapi", "-ladvapi32", "-luserenv")
        }
    }
    listOf(
        linuxX64(),
        linuxArm64()
    ).forEach { linuxTarget ->
        linuxTarget.compilations.getByName("main") {
            cinterops {
                create("linuxos") {
                    defFile(project.file("src/nativeInterop/cinterop/linuxos.def"))
                    packageName("com.nexustools.knode.modules.os.linuxos")
                }
            }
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
        }
        val commonJest = maybeCreate("commonJest").apply {
            dependencies {
                implementation(project(":jest:core"))
            }
        }
        named("jvmAndAndroidMain").dependencies {
            implementation(project(":system"))
            implementation(project(":jvm"))
        }
        named("androidMain").dependencies {
            implementation(project(":mobile"))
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

kjest {
    timeoutMs.set(120_000L)
}
