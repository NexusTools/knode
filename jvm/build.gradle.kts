import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
    id("com.nexustools.knode.jest")
}

kotlin {
    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }

    android {
        namespace = "com.nexustools.knode.jvm"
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

    sourceSets {
        val commonMain by getting {
            dependencies {
                api(project(":system"))
                implementation(libs.kotlinx.coroutines.core)
            }
        }

        val jvmSharedMain by creating {
            dependsOn(commonMain)
        }

        val jvmOnlyMain by creating {
            dependsOn(jvmSharedMain)
        }

        val jvmMain by getting {
            dependsOn(jvmOnlyMain)
        }

        val androidMain by getting {
            dependsOn(jvmSharedMain)
        }

        val commonJest = maybeCreate("commonJest").apply {
            dependencies {
                implementation(project(":jest:core"))
            }
        }

        val jvmSharedJest = maybeCreate("jvmSharedJest").apply {
            dependsOn(commonJest)
        }

        val jvmJest = maybeCreate("jvmJest").apply {
            dependsOn(jvmSharedJest)
        }

        val androidJest = maybeCreate("androidJest").apply {
            dependsOn(jvmSharedJest)
        }
    }
}

kjest {
    timeoutMs.set(120_000L)
}
