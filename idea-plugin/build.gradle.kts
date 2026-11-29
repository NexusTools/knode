import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    kotlin("jvm")
    `java-library`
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

dependencies {
    implementation(kotlin("stdlib"))
    testImplementation(project(":jest:core"))
}

tasks.jar {
    manifest {
        attributes(
            "Implementation-Title" to "KNode IntelliJ IDEA / Android Studio Plugin",
            "Implementation-Version" to project.version,
            "Plugin-Id" to "com.nexustools.knode.idea"
        )
    }
}
