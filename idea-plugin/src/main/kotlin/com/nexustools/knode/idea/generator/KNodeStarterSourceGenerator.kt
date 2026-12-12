package com.nexustools.knode.idea.generator

import com.nexustools.knode.idea.model.KNodeProjectConfig
import com.nexustools.knode.idea.model.KNodeProjectTemplateType
import com.nexustools.knode.idea.model.KNodeTargetBackend

/**
 * Generates clean starter Kotlin source files, `AGENTS.md`, and `knode:jest` test suites tailored to [KNodeProjectConfig].
 */
open class KNodeStarterSourceGenerator {
    /**
     * Loads the bundled KNode consumer `AGENTS.md` template from classpath resources
     * (`META-INF/knode/templates/AGENTS.md`), failing fast if missing.
     */
    open fun generateAgentsMd(config: KNodeProjectConfig): String {
        val classLoader = this::class.java.classLoader ?: ClassLoader.getSystemClassLoader()
        val stream = classLoader.getResourceAsStream(BUNDLED_AGENTS_TEMPLATE_RESOURCE)
            ?: throw IllegalStateException(
                "Missing bundled KNode AGENTS.md template resource '$BUNDLED_AGENTS_TEMPLATE_RESOURCE'"
            )
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }
    /**
     * Generates relative-path -> file-content map for a complete KNode starter application.
     */
    open fun generateStarterSources(config: KNodeProjectConfig): Map<String, String> {
        val norm = config.normalized()
        val pkgPath = norm.packageName.replace('.', '/')
        val files = linkedMapOf<String, String>()

        files["src/commonMain/kotlin/$pkgPath/KNodeAppEntry.kt"] = generateCommonEntry(norm)
        files["src/commonJest/kotlin/$pkgPath/KNodeAppJestSuite.kt"] = generateStarterJestSuite(norm)

        if (KNodeTargetBackend.JVM in norm.selectedBackends) {
            files["src/jvmMain/kotlin/$pkgPath/Main.kt"] = generateJvmMain(norm)
        }
        if (KNodeTargetBackend.WINDOWS in norm.selectedBackends) {
            files["src/mingwX64Main/kotlin/$pkgPath/Main.kt"] = generateNativeMain(norm)
        }
        if (KNodeTargetBackend.MACOS in norm.selectedBackends) {
            files["src/macosMain/kotlin/$pkgPath/Main.kt"] = generateNativeMain(norm)
        }
        if (KNodeTargetBackend.LINUX in norm.selectedBackends) {
            files["src/linuxMain/kotlin/$pkgPath/Main.kt"] = generateNativeMain(norm)
        }
        if (KNodeTargetBackend.ANDROID in norm.selectedBackends) {
            files["src/androidMain/kotlin/$pkgPath/AndroidBootstrap.kt"] = generateAndroidBootstrap(norm)
        }
        if (KNodeTargetBackend.WEB in norm.selectedBackends) {
            val webSet = if (KNodeTargetBackend.NODEJS in norm.selectedBackends) "jsWebMain" else "jsMain"
            files["src/$webSet/kotlin/$pkgPath/WebMain.kt"] = generateWebMain(norm)
        }
        if (KNodeTargetBackend.NODEJS in norm.selectedBackends) {
            val nodeSet = if (KNodeTargetBackend.WEB in norm.selectedBackends) "jsNodeMain" else "jsMain"
            files["src/$nodeSet/kotlin/$pkgPath/NodeMain.kt"] = generateNodeMain(norm)
        }

        return files
    }

    /**
     * Renders `commonMain` shared entrypoint using KNode modules matching the chosen template.
     */
    open fun generateCommonEntry(config: KNodeProjectConfig): String {
        val sampleLines = when (config.templateType) {
            KNodeProjectTemplateType.NODEJS_CLI ->
                """        val cwd = KNode.process.cwd()
        val platform = KNode.os.platform()
        println("[${config.appName}] Running on ${'$'}platform in ${'$'}cwd")"""
            KNodeProjectTemplateType.MULTIPLATFORM_SERVER ->
                """        val hostname = KNode.os.hostname()
        println("[${config.appName}] Server initialized on host ${'$'}hostname")"""
            KNodeProjectTemplateType.FULLSTACK_WEB_NODE ->
                """        println("[${config.appName}] Full-stack Web + Node.js runtime ready")"""
            KNodeProjectTemplateType.MOBILE_BRIDGE ->
                """        println("[${config.appName}] Mobile KNode runtime ready")"""
            KNodeProjectTemplateType.LIBRARY ->
                """        println("[${config.appName}] Library module initialized")"""
        }

        return """package ${config.packageName}

import com.nexustools.knode.KNode

object KNodeAppEntry {
    fun greeting(): String = "Hello from ${config.appName} v${config.appVersion}"

    fun start() {
        println(greeting())
$sampleLines
    }
}
"""
    }

    /**
     * Renders JVM `main()` calling `KNodeGeneratedBootstrap.install()`.
     */
    open fun generateJvmMain(config: KNodeProjectConfig): String = """package ${config.packageName}

import ${config.packageName}.generated.KNodeGeneratedBootstrap

fun main() {
    KNodeGeneratedBootstrap.install()
    KNodeAppEntry.start()
}
"""

    /**
     * Renders Native Desktop `main()` calling `KNodeGeneratedBootstrap.install()`.
     */
    open fun generateNativeMain(config: KNodeProjectConfig): String = """package ${config.packageName}

import ${config.packageName}.generated.KNodeGeneratedBootstrap

fun main() {
    KNodeGeneratedBootstrap.install()
    KNodeAppEntry.start()
}
"""

    /**
     * Renders Android bootstrap initializer helper calling `KNodeGeneratedBootstrap.install(context)`.
     */
    open fun generateAndroidBootstrap(config: KNodeProjectConfig): String = """package ${config.packageName}

import android.content.Context
import ${config.packageName}.generated.KNodeGeneratedBootstrap

object AndroidBootstrap {
    fun initialize(context: Context) {
        KNodeGeneratedBootstrap.install(context)
        KNodeAppEntry.start()
    }
}
"""

    /**
     * Renders Web browser entrypoint calling `KNodeGeneratedBootstrap.install()`.
     */
    open fun generateWebMain(config: KNodeProjectConfig): String = """package ${config.packageName}

import ${config.packageName}.generated.KNodeGeneratedBootstrap

fun main() {
    KNodeGeneratedBootstrap.install()
    KNodeAppEntry.start()
}
"""

    /**
     * Renders Node.js JS entrypoint calling `KNodeGeneratedBootstrap.install()`.
     */
    open fun generateNodeMain(config: KNodeProjectConfig): String = """package ${config.packageName}

import ${config.packageName}.generated.KNodeGeneratedBootstrap

fun main() {
    KNodeGeneratedBootstrap.install()
    KNodeAppEntry.start()
}
"""

    /**
     * Renders an idiomatic `knode:jest` starter test suite (strictly zero JUnit and zero `kotlin.test`).
     */
    open fun generateStarterJestSuite(config: KNodeProjectConfig): String = """package ${config.packageName}

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val kNodeAppJestSuite: JestSuiteNode = jestSuite("${config.projectName}") {
    describe("KNodeAppEntry") {
        it("renders configured greeting message") {
            expect(KNodeAppEntry.greeting()).toEqual("Hello from ${config.appName} v${config.appVersion}")
        }
    }
}
"""

    companion object {
        const val BUNDLED_AGENTS_TEMPLATE_RESOURCE: String = "META-INF/knode/templates/AGENTS.md"
    }
}
