package com.nexustools.knode.conformance.nodejs

import java.io.File
import java.util.Properties

/**
 * Configuration for [NodeOfficialTestSuiteRunner] including NJS `:app` launcher resolution,
 * concurrency limits, watchdog timeouts, and strict anti-host-`node.exe` enforcement.
 */
data class NodeSuiteConfig(
    val testRoot: File = NodeTestDiscovery.resolveDefaultTestRoot(),
    val njsNodeExecutable: File? = resolveDefaultNjsExecutable(),
    val njsNodeMainClass: String = "com.nexustools.njs.NodeJS",
    val maxWorkers: Int = Runtime.getRuntime().availableProcessors().coerceIn(2, 8),
    val normalTimeoutMs: Long = 60_000L,
    val slowTimeoutMs: Long = 240_000L,
    val tempRootDir: File = File("build/tmp/nodejs-conformance"),
    val reportDir: File = File("build/reports/nodejs-conformance"),
    val baselineFile: File = File("conformance-baseline.json")
) {
    fun buildCommand(scriptArgs: List<String>): List<String> {
        val exe = njsNodeExecutable
            ?: error(
                "No NJS :app launcher executable/JAR configured or built. " +
                    "Build GenericUI :lib:NJS:app:fatJar or pass -Pknode.njs.executable=..."
            )
        validateNotHostNode(exe)
        return when {
            exe.extension.equals("jar", ignoreCase = true) -> {
                val javaBin = resolveJavaExecutable()
                listOf(javaBin, "-cp", exe.absolutePath, njsNodeMainClass) + scriptArgs
            }
            exe.extension.equals("bat", ignoreCase = true) || exe.extension.equals("cmd", ignoreCase = true) -> {
                listOf("cmd.exe", "/c", exe.absolutePath) + scriptArgs
            }
            else -> listOf(exe.absolutePath) + scriptArgs
        }
    }

    companion object {
        fun loadPropertiesFile(projectDir: File = File(".")): Properties {
            val props = Properties()
            val cfgFile = File(projectDir, "build/nodejs-conformance-config.properties")
            if (cfgFile.isFile) {
                cfgFile.inputStream().use { props.load(it) }
            }
            return props
        }

        fun resolveConfigProperty(key: String, projectDir: File = File(".")): String? {
            System.getProperty(key)?.takeIf { it.isNotBlank() }?.let { return it }
            val envKey = key.uppercase().replace('.', '_')
            System.getenv(envKey)?.takeIf { it.isNotBlank() }?.let { return it }
            val fileProps = loadPropertiesFile(projectDir)
            return fileProps.getProperty(key)?.takeIf { it.isNotBlank() }
        }

        fun validateNotHostNode(candidate: File) {
            val name = candidate.name.lowercase()
            require(name != "node" && name != "node.exe") {
                "Anti-cheating violation: njsNodeExecutable MUST point to the NJS :app launcher/JAR/binary, " +
                    "never host node/node.exe (rejected: ${candidate.absolutePath})"
            }
        }

        fun resolveDefaultNjsExecutable(startDir: File = File(".")): File? {
            val explicit = resolveConfigProperty("knode.njs.executable", startDir)
            if (explicit != null) {
                val f = File(explicit)
                validateNotHostNode(f)
                return f
            }
            val njsAppDir = listOf(
                File(startDir, "../NJS/app"),
                File(startDir, "../../NJS/app"),
                File(startDir, "../../../NJS/app"),
                File(startDir, "../../GenericUI/lib/NJS/app"),
                File(startDir, "../GenericUI/lib/NJS/app"),
                File("D:/Projects/NJS/app")
            ).firstOrNull { it.isDirectory } ?: return null

            val candidateLaunchers = listOf(
                File(njsAppDir, "build/install/njs-node/bin/njs-node.bat"),
                File(njsAppDir, "build/install/njs-node/bin/njs-node"),
                File(njsAppDir, "build/bin/njs-node.exe"),
                File(njsAppDir, "build/bin/njs-node"),
                File(njsAppDir, "build/libs/app-1.0-standalone.jar"),
                File(njsAppDir, "build/libs/app-jvm-1.0-standalone.jar")
            )
            val existing = candidateLaunchers.firstOrNull { it.isFile }
            if (existing != null) {
                validateNotHostNode(existing)
                return existing
            }
            val libsDir = File(njsAppDir, "build/libs")
            if (libsDir.isDirectory) {
                val standalone = libsDir.listFiles()
                    ?.firstOrNull { it.isFile && it.name.endsWith("-standalone.jar") }
                if (standalone != null) {
                    validateNotHostNode(standalone)
                    return standalone
                }
            }
            return null
        }

        private fun resolveJavaExecutable(): String {
            val javaHome = System.getProperty("java.home") ?: return "java"
            val winJava = File(javaHome, "bin/java.exe")
            if (winJava.isFile) return winJava.absolutePath
            val unixJava = File(javaHome, "bin/java")
            if (unixJava.isFile) return unixJava.absolutePath
            return "java"
        }
    }
}
