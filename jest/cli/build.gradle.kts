import org.gradle.api.tasks.bundling.Jar
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    id("com.nexustools.knode.jest")
}

kotlin {
    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }

    macosArm64 {
        binaries {
            executable("kjest") {
                entryPoint = "com.nexustools.knode.jest.cli.main"
            }
        }
    }

    macosX64 {
        binaries {
            executable("kjest") {
                entryPoint = "com.nexustools.knode.jest.cli.main"
            }
        }
    }

    mingwX64 {
        binaries {
            executable("kjest") {
                entryPoint = "com.nexustools.knode.jest.cli.main"
            }
        }
    }

    linuxX64 {
        binaries {
            executable("kjest") {
                entryPoint = "com.nexustools.knode.jest.cli.main"
            }
        }
    }

    js {
        nodejs()
        binaries.executable()
    }

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        nodejs()
        binaries.executable()
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":jest:core"))
        }
    }
}

tasks.withType<Jar>().configureEach {
    if (name == "jvmJar") {
        manifest {
            attributes("Main-Class" to "com.nexustools.knode.jest.cli.KJestCliMainKt")
        }
    }
}
