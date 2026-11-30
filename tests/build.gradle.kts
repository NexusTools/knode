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
        namespace = "com.nexustools.knode.tests"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()

        withHostTest {}

        compilerOptions {
            jvmTarget = JvmTarget.JVM_11
        }
    }

    iosArm64()
    iosSimulatorArm64()

    macosArm64()
    macosX64()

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
            implementation(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(project(":jest:core"))
            implementation(project(":common"))
            implementation(libs.kotlinx.coroutines.core)
            implementation(project(":modules:assert"))
            implementation(project(":modules:async-hooks"))
            implementation(project(":modules:child-process"))
            implementation(project(":modules:cluster"))
            implementation(project(":modules:console"))
            implementation(project(":modules:crypto"))
            implementation(project(":modules:dgram"))
            implementation(project(":modules:diagnostics-channel"))
            implementation(project(":modules:dns"))
            implementation(project(":modules:fetch"))
            implementation(project(":modules:fs"))
            implementation(project(":modules:http"))
            implementation(project(":modules:http2"))
            implementation(project(":modules:https"))
            implementation(project(":modules:inspector"))
            implementation(project(":modules:module"))
            implementation(project(":modules:net"))
            implementation(project(":modules:os"))
            implementation(project(":modules:path"))
            implementation(project(":modules:perf-hooks"))
            implementation(project(":modules:punycode"))
            implementation(project(":modules:querystring"))
            implementation(project(":modules:readline"))
            implementation(project(":modules:stream"))
            implementation(project(":modules:string-decoder"))
            implementation(project(":modules:timers"))
            implementation(project(":modules:tls"))
            implementation(project(":modules:tty"))
            implementation(project(":modules:url"))
            implementation(project(":modules:util"))
            implementation(project(":modules:v8"))
            implementation(project(":modules:vm"))
            implementation(project(":modules:webstreams"))
            implementation(project(":modules:worker-threads"))
            implementation(project(":modules:zlib"))
        }
        named("jvmTest").dependencies {
            implementation(project(":system"))
            implementation(project(":jvm"))
            implementation(project(":desktop"))
        }
        named("androidHostTest").dependencies {
            implementation(project(":system"))
            implementation(project(":jvm"))
            implementation(project(":mobile"))
        }
        named("nativeTest").dependencies {
            implementation(project(":system"))
        }
        named("nativeDesktopTest").dependencies {
            implementation(project(":desktop"))
        }
        named("appleTest").dependencies {
            implementation(project(":apple"))
        }
        named("iosTest").dependencies {
            implementation(project(":mobile"))
        }
        named("jsAndWasmTest").dependencies {
            implementation(project(":web"))
            implementation(project(":nodejs"))
        }
    }
}

kjest {
    timeoutMs.set(120_000L)
}
