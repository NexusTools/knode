plugins {
    alias(libs.plugins.kotlinMultiplatform)
    id("com.nexustools.knode.jest")
}

kotlin {
    macosArm64()
    iosArm64()
    iosSimulatorArm64()

    applyDefaultHierarchyTemplate()

    sourceSets {
        commonMain.dependencies {
            api(project(":system"))
            implementation(libs.kotlinx.coroutines.core)
        }
        val commonJest = maybeCreate("commonJest").apply {
            dependencies {
                implementation(project(":jest:core"))
            }
        }
    }
}

kjest {
    timeoutMs.set(120_000L)
}
