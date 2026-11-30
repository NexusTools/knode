package com.nexustools.knode.jest.gradle

import com.sun.net.httpserver.HttpServer
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import java.io.File
import java.net.InetSocketAddress
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipFile
import javax.inject.Inject

/**
 * Executes compiled `knode:jest` test entrypoints across JVM, AndroidHostTest, Native,
 * Node.js, and Browser targets without JUnit or Karma.
 */
abstract class KJestExecTask : DefaultTask() {
    @get:Inject
    abstract val execOperations: ExecOperations

    @get:Input
    abstract val executionMode: Property<String>

    @get:Input
    @get:Optional
    abstract val mainClassName: Property<String>

    @get:Classpath
    @get:Optional
    abstract val jvmClasspath: ConfigurableFileCollection

    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val executableFile: RegularFileProperty

    @get:InputDirectory
    @get:Optional
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val browserDistDir: DirectoryProperty

    @get:Input
    @get:Optional
    abstract val nodeExecutable: Property<String>

    @get:Input
    abstract val cliArgs: ListProperty<String>

    @get:Input
    @get:Optional
    abstract val workingDirPath: Property<String>

    @get:Input
    @get:Optional
    abstract val extraJvmArgs: ListProperty<String>

    @get:Classpath
    @get:Optional
    abstract val jacocoAgentFiles: ConfigurableFileCollection

    @get:OutputFile
    @get:Optional
    abstract val jacocoExecFile: RegularFileProperty

    @TaskAction
    fun executeTests() {
        val args = cliArgs.getOrElse(emptyList())
        when (executionMode.get()) {
            MODE_JVM -> runJvm(args)
            MODE_NATIVE -> runNative(args)
            MODE_NODE -> runNode(args)
            MODE_BROWSER -> runBrowser(args)
            else -> throw GradleException("Unsupported kjest executionMode: ${executionMode.get()}")
        }
    }

    private fun runJvm(args: List<String>) {
        val mainCls = mainClassName.orNull
            ?: throw GradleException("mainClassName is required for JVM kjest execution")
        val workDir = workingDirPath.orNull?.let { File(it) }
        val resolvedAgentArg = resolveJacocoJvmArg()
        val extraArgs = extraJvmArgs.getOrElse(emptyList())
        execOperations.javaexec {
            classpath = jvmClasspath
            mainClass.set(mainCls)
            this.args = args
            if (Runtime.version().feature() >= 16) {
                jvmArgs(
                    "--add-opens=java.base/java.lang=ALL-UNNAMED",
                    "--add-opens=java.base/java.lang.invoke=ALL-UNNAMED",
                    "--add-opens=java.base/java.util=ALL-UNNAMED",
                    "--add-opens=java.base/java.io=ALL-UNNAMED",
                    "--add-opens=java.base/java.net=ALL-UNNAMED"
                )
            }
            if (resolvedAgentArg != null) {
                jvmArgs(resolvedAgentArg)
            }
            if (extraArgs.isNotEmpty()) {
                jvmArgs(extraArgs)
            }
            if (workDir != null) {
                workingDir = workDir
            }
        }
    }

    private fun resolveJacocoJvmArg(): String? {
        val execOut = jacocoExecFile.orNull?.asFile ?: return null
        val agentArchive = jacocoAgentFiles.files.firstOrNull { it.isFile } ?: return null
        execOut.parentFile?.mkdirs()
        if (execOut.exists()) {
            execOut.delete()
        }
        val agentJar = ZipFile(agentArchive).use { zip ->
            val entry = zip.getEntry("jacocoagent.jar")
            if (entry != null) {
                temporaryDir.mkdirs()
                val extracted = File(temporaryDir, "jacocoagent.jar")
                zip.getInputStream(entry).use { input ->
                    Files.copy(input, extracted.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
                extracted
            } else {
                agentArchive
            }
        }
        return "-javaagent:${agentJar.absolutePath}=destfile=${execOut.absolutePath},append=false"
    }

    private fun runNative(args: List<String>) {
        val bin = executableFile.orNull?.asFile
            ?: throw GradleException("executableFile is required for Native kjest execution")
        if (!bin.isFile) {
            throw GradleException("Built kjest native executable not found: ${bin.absolutePath}")
        }
        val workDir = workingDirPath.orNull?.let { File(it) }
        execOperations.exec {
            executable = bin.absolutePath
            this.args = args
            if (workDir != null) {
                workingDir = workDir
            }
        }
    }

    private fun runNode(args: List<String>) {
        val entry = executableFile.orNull?.asFile
            ?: throw GradleException("executableFile is required for Node kjest execution")
        if (!entry.isFile) {
            throw GradleException("Compiled kjest Node entrypoint not found: ${entry.absolutePath}")
        }
        val nodeBin = resolveNodeBinary()
        val workDir = workingDirPath.orNull?.let { File(it) }
        execOperations.exec {
            executable = nodeBin
            this.args = listOf(entry.absolutePath) + args
            if (workDir != null) {
                workingDir = workDir
            }
        }
    }

    private fun runBrowser(args: List<String>) {
        val distDir = browserDistDir.orNull?.asFile
            ?: throw GradleException("browserDistDir is required for Browser kjest execution")
        val entryFile = executableFile.orNull?.asFile
            ?: throw GradleException("executableFile is required for Browser kjest execution")
        val browserBin = findHeadlessBrowserBinary()
            ?: throw GradleException(
                "No headless Chromium/Chrome/Edge binary found on PATH or standard install paths. " +
                    "Set CHROME_BIN or EDGE_BIN to run $name."
            )

        val relEntry = distDir.toPath().relativize(entryFile.toPath()).toString().replace('\\', '/')
        val doneLatch = CountDownLatch(1)
        val exitCode = AtomicInteger(1)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val baseUrl = "http://127.0.0.1:$port"

        server.createContext("/__kjest_log") { ex ->
            val text = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            print(text)
            System.out.flush()
            ex.sendResponseHeaders(204, -1)
            ex.close()
        }
        server.createContext("/__kjest_done") { ex ->
            val query = ex.requestURI.rawQuery ?: ""
            val parsedCode = query.split('&')
                .firstOrNull { it.startsWith("code=") }
                ?.substringAfter('=')
                ?.toIntOrNull()
                ?: 1
            exitCode.set(parsedCode)
            ex.sendResponseHeaders(204, -1)
            ex.close()
            doneLatch.countDown()
        }
        server.createContext("/") { ex ->
            val rawPath = ex.requestURI.path.trimStart('/')
            if (rawPath.isEmpty() || rawPath == "index.html") {
                val scriptTag = if (relEntry.endsWith(".mjs", ignoreCase = true)) {
                    """<script type="module" src="./$relEntry"></script>"""
                } else {
                    """<script src="./$relEntry"></script>"""
                }
                val html = """
                    <!DOCTYPE html>
                    <html>
                    <head><meta charset="utf-8" /><title>kjest browser runner</title></head>
                    <body>
                      <script>window.__kjestReportUrl = "$baseUrl";</script>
                      $scriptTag
                    </body>
                    </html>
                """.trimIndent().toByteArray(Charsets.UTF_8)
                ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
                ex.sendResponseHeaders(200, html.size.toLong())
                ex.responseBody.use { it.write(html) }
                return@createContext
            }
            val candidate = File(distDir, rawPath).canonicalFile
            if (!candidate.path.startsWith(distDir.canonicalPath) || !candidate.isFile) {
                ex.sendResponseHeaders(404, -1)
                ex.close()
                return@createContext
            }
            val contentType = when (candidate.extension.lowercase()) {
                "js", "mjs" -> "application/javascript; charset=utf-8"
                "wasm" -> "application/wasm"
                "json", "map" -> "application/json; charset=utf-8"
                "html" -> "text/html; charset=utf-8"
                "css" -> "text/css; charset=utf-8"
                else -> "application/octet-stream"
            }
            val bytes = candidate.readBytes()
            ex.responseHeaders.add("Content-Type", contentType)
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()

        val tempProfile = Files.createTempDirectory("kjest-browser-").toFile()
        var process: Process? = null
        try {
            val queryParams = buildList {
                add("kjestCallback=${URLEncoder.encode(baseUrl, "UTF-8")}")
                for (arg in args) {
                    add("kjestArg=${URLEncoder.encode(arg, "UTF-8")}")
                }
            }.joinToString("&")
            val targetUrl = "$baseUrl/index.html?$queryParams"
            val cmd = listOf(
                browserBin,
                "--headless",
                "--disable-gpu",
                "--no-sandbox",
                "--disable-dev-shm-usage",
                "--user-data-dir=${tempProfile.absolutePath}",
                targetUrl
            )
            process = ProcessBuilder(cmd)
                .redirectErrorStream(true)
                .start()
            val completed = doneLatch.await(120, TimeUnit.SECONDS)
            if (!completed) {
                throw GradleException("Timed out waiting for kjest browser tests after 120s")
            }
            if (exitCode.get() != 0) {
                throw GradleException("kjest browser tests failed with exit code ${exitCode.get()}")
            }
        } finally {
            process?.destroyForcibly()
            server.stop(0)
            tempProfile.deleteRecursively()
        }
    }

    private fun resolveNodeBinary(): String {
        val explicit = nodeExecutable.orNull?.takeIf { it.isNotBlank() }
        if (explicit != null) return explicit
        val envNode = System.getenv("NODE_EXE")?.takeIf { it.isNotBlank() && File(it).isFile }
        if (envNode != null) return envNode
        return "node"
    }

    private fun findHeadlessBrowserBinary(): String? {
        val envCandidates = listOfNotNull(
            System.getenv("CHROME_BIN"),
            System.getenv("EDGE_BIN"),
            System.getenv("CHROMIUM_BIN")
        )
        for (path in envCandidates) {
            if (File(path).isFile) return path
        }
        val os = System.getProperty("os.name").lowercase()
        val fixedCandidates = when {
            os.contains("win") -> listOf(
                "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
                "C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe",
                "C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe",
                "C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe"
            )
            os.contains("mac") -> listOf(
                "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
                "/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge",
                "/Applications/Chromium.app/Contents/MacOS/Chromium"
            )
            else -> listOf(
                "/usr/bin/google-chrome",
                "/usr/bin/chromium",
                "/usr/bin/chromium-browser",
                "/usr/bin/microsoft-edge"
            )
        }
        for (path in fixedCandidates) {
            if (File(path).isFile) return path
        }
        return null
    }

    companion object {
        const val MODE_JVM: String = "JVM"
        const val MODE_NATIVE: String = "NATIVE"
        const val MODE_NODE: String = "NODE"
        const val MODE_BROWSER: String = "BROWSER"
    }
}
