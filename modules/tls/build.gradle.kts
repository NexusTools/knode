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
        namespace = "com.nexustools.knode.modules.tls"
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
                create("applenw") {
                    defFile(project.file("src/nativeInterop/cinterop/applenw.def"))
                    packageName("com.nexustools.knode.modules.tls.applenw")
                }
            }
        }
    }

    mingwX64 {
        binaries.all {
            linkerOpts(
                "-Wl,--allow-multiple-definition",
                "-lbcrypt",
                "-lws2_32",
                "-liphlpapi",
                "-lcrypt32",
                "-lsecur32",
                "-luserenv",
                "-ldnsapi",
                "-lpsapi",
                "-lwinhttp",
                "-lole32",
                "-ladvapi32"
            )
        }
    }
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
            group("systemBacked") {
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
            api(project(":modules:stream"))
            api(project(":modules:net"))
            api(project(":modules:crypto"))
            api(project(":modules:dns"))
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
