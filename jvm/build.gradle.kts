import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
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

        withHostTest {}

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

        val commonTest by getting {
            dependencies {
                implementation(libs.kotlin.test)
            }
        }

        val jvmSharedTest by creating {
            dependsOn(commonTest)
        }

        val jvmTest by getting {
            dependsOn(jvmSharedTest)
        }

        val androidHostTest by getting {
            dependsOn(jvmSharedTest)
        }
    }
}
