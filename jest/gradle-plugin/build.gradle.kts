import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    `kotlin-dsl`
    `java-gradle-plugin`
}

group = "com.nexustools.knode.jest"
version = "0.1.0-SNAPSHOT"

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
}

val jestSourceSet = sourceSets.create("jest") {
    compileClasspath += sourceSets.main.get().output
    runtimeClasspath += output + compileClasspath
}

kotlin.target.compilations.named("jest") {
    associateWith(kotlin.target.compilations.getByName("main"))
}

configurations.named(jestSourceSet.implementationConfigurationName) {
    extendsFrom(configurations.getByName("implementation"))
}
configurations.named(jestSourceSet.runtimeOnlyConfigurationName) {
    extendsFrom(configurations.getByName("runtimeOnly"))
}

dependencies {
    add(jestSourceSet.implementationConfigurationName, libs.kotlin.gradle.plugin)
    add(jestSourceSet.implementationConfigurationName, gradleTestKit())
}

val jestJvm = tasks.register<JavaExec>("jestJvm") {
    group = "verification"
    description = "Runs pure-Kotlin zero-JUnit unit tests for knode-jest-gradle-plugin"
    classpath = jestSourceSet.runtimeClasspath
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
    dependsOn("jestClasses")
}

val jest = tasks.register("jest") {
    group = "verification"
    description = "Runs all knode:jest tests in knode-jest-gradle-plugin"
    dependsOn(jestJvm)
}

tasks.withType<Test>().configureEach {
    enabled = false
    group = null
}

tasks.matching { it.name == "check" }.configureEach {
    val nonTestDeps = dependsOn.filterNot { dep ->
        val depName = when (dep) {
            is Task -> dep.name
            is TaskProvider<*> -> dep.name
            is String -> dep
            else -> ""
        }
        depName == "test" || dep is Test
    }
    setDependsOn(nonTestDeps)
    dependsOn(jest)
}

gradlePlugin {
    testSourceSets(jestSourceSet)
    plugins {
        create("kjest") {
            id = "com.nexustools.knode.jest"
            implementationClass = "com.nexustools.knode.jest.gradle.KJestGradlePlugin"
        }
    }
}
