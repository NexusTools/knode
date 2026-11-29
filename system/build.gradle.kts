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
        namespace = "com.nexustools.knode.system"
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

    mingwX64()
    linuxX64()
    linuxArm64()

    sourceSets {
        val commonMain by getting {
            dependencies {
                api(project(":common"))
                implementation(libs.kotlinx.coroutines.core)
            }
        }

        val jvmAndAndroidMain by creating {
            dependsOn(commonMain)
        }

        val jvmMain by getting {
            dependsOn(jvmAndAndroidMain)
        }

        val androidMain by getting {
            dependsOn(jvmAndAndroidMain)
        }

        val nativeMain = maybeCreate("nativeMain").apply {
            dependsOn(commonMain)
        }

        val appleMain = maybeCreate("appleMain").apply {
            dependsOn(nativeMain)
        }

        val iosMain = maybeCreate("iosMain").apply {
            dependsOn(appleMain)
        }

        val iosArm64Main by getting {
            dependsOn(iosMain)
        }

        val iosSimulatorArm64Main by getting {
            dependsOn(iosMain)
        }

        val macosMain = maybeCreate("macosMain").apply {
            dependsOn(appleMain)
        }

        val macosArm64Main by getting {
            dependsOn(macosMain)
        }

        val macosX64Main by getting {
            dependsOn(macosMain)
        }

        val linuxMain = maybeCreate("linuxMain").apply {
            dependsOn(nativeMain)
        }

        val linuxX64Main by getting {
            dependsOn(linuxMain)
        }

        val linuxArm64Main by getting {
            dependsOn(linuxMain)
        }

        val mingwMain = maybeCreate("mingwMain").apply {
            dependsOn(nativeMain)
        }

        val mingwX64Main by getting {
            dependsOn(mingwMain)
        }

        val commonTest by getting {
            dependencies {
                implementation(libs.kotlin.test)
            }
        }

        val jvmTest by getting {
            dependsOn(commonTest)
        }

        val androidHostTest by getting {
            dependsOn(commonTest)
        }

        val nativeTest = maybeCreate("nativeTest").apply {
            dependsOn(commonTest)
        }

        val appleTest = maybeCreate("appleTest").apply {
            dependsOn(nativeTest)
        }

        val iosTest = maybeCreate("iosTest").apply {
            dependsOn(appleTest)
        }

        val iosArm64Test by getting {
            dependsOn(iosTest)
        }

        val iosSimulatorArm64Test by getting {
            dependsOn(iosTest)
        }

        val macosTest = maybeCreate("macosTest").apply {
            dependsOn(appleTest)
        }

        val macosArm64Test by getting {
            dependsOn(macosTest)
        }

        val macosX64Test by getting {
            dependsOn(macosTest)
        }

        val linuxTest = maybeCreate("linuxTest").apply {
            dependsOn(nativeTest)
        }

        val linuxX64Test by getting {
            dependsOn(linuxTest)
        }

        val linuxArm64Test by getting {
            dependsOn(linuxTest)
        }

        val mingwTest = maybeCreate("mingwTest").apply {
            dependsOn(nativeTest)
        }

        val mingwX64Test by getting {
            dependsOn(mingwTest)
        }
    }
}
