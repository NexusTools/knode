import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    `kotlin-dsl`
    `java-gradle-plugin`
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(11)
}

tasks.withType<KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
    }
}

dependencies {
    implementation(gradleApi())
    compileOnly(libs.kotlin.gradle.plugin)
    testImplementation(libs.kotlin.gradle.plugin)
    testImplementation(gradleTestKit())
}

val testSourceSet = sourceSets.getByName("test")

val kjestPluginTest = tasks.register<JavaExec>("kjestPluginTest") {
    group = "verification"
    description = "Runs pure-Kotlin zero-JUnit unit tests for knode-jest-gradle-plugin"
    classpath = testSourceSet.runtimeClasspath
    mainClass.set("com.nexustools.knode.jest.gradle.KJestPluginTestRunnerKt")
    if (Runtime.version().feature() >= 16) {
        jvmArgs(
            "--add-opens=java.base/java.lang=ALL-UNNAMED",
            "--add-opens=java.base/java.lang.invoke=ALL-UNNAMED",
            "--add-opens=java.base/java.util=ALL-UNNAMED",
            "--add-opens=java.base/java.io=ALL-UNNAMED",
            "--add-opens=java.base/java.net=ALL-UNNAMED"
        )
    }
    dependsOn("testClasses")
}

tasks.named<Test>("test") {
    enabled = false
    dependsOn(kjestPluginTest)
}

gradlePlugin {
    plugins {
        create("kjest") {
            id = "com.nexustools.knode.jest"
            implementationClass = "com.nexustools.knode.jest.gradle.KJestGradlePlugin"
        }
    }
}
