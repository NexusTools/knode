import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    `kotlin-dsl`
    `java-gradle-plugin`
    id("com.nexustools.knode.jest")
}

group = "com.nexustools.knode"
version = "0.1.0-SNAPSHOT"

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

tasks.withType<KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
    }
}

kotlin.target.compilations.maybeCreate("jest")

dependencies {
    implementation(libs.kotlin.gradle.plugin)
    api("com.nexustools.knode.jest:knode-jest-gradle-plugin:0.1.0-SNAPSHOT")
    api("com.nexustools.knode.npm:knode-npm-gradle-plugin:0.1.0-SNAPSHOT")
    implementation(gradleApi())
    "jestImplementation"(project(":jest:core"))
    "jestImplementation"(gradleTestKit())
}

gradlePlugin {
    testSourceSets(sourceSets.getByName("jest"))
    plugins {
        create("knodePlugin") {
            id = "com.nexustools.knode"
            displayName = "KNode Multiplatform Plugin"
            description = "Configures KNode Node.js multiplatform targets, modular built-in modules, extensions, native shared libraries, and Jest testing."
            implementationClass = "com.nexustools.knode.gradle.KNodeGradlePlugin"
        }
        create("knodeSettingsPlugin") {
            id = "com.nexustools.knode.settings"
            displayName = "KNode Settings Plugin"
            description = "Synthesizes companion Android wrapper modules and protects nested composite builds."
            implementationClass = "com.nexustools.knode.gradle.settings.KNodeSettingsPlugin"
        }
    }
}
