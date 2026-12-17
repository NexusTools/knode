package com.nexustools.knode.jest.gradle

import com.sun.net.httpserver.HttpServer
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.WebSocket
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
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
    abstract val bootstrapMainClass: Property<String>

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

    @get:Input
    @get:Optional
    abstract val environmentVariables: MapProperty<String, String>

    @get:Classpath
    @get:Optional
    abstract val jacocoAgentFiles: ConfigurableFileCollection

    @get:OutputFile
    @get:Optional
    abstract val jacocoExecFile: RegularFileProperty

    @get:Input
    abstract val junitXmlEnabled: Property<Boolean>

    @get:OutputDirectory
    @get:Optional
    abstract val junitXmlOutputDir: DirectoryProperty

    @get:OutputDirectory
    @get:Optional
    abstract val jsCoverageOutputDir: DirectoryProperty

    @get:OutputDirectory
    @get:Optional
    abstract val nativeCoverageOutputDir: DirectoryProperty

    @get:Input
    @get:Optional
    abstract val konanHomePath: Property<String>

    init {
        bootstrapMainClass.convention(mainClassName.orElse(DEFAULT_BOOTSTRAP_MAIN_CLASS))
        junitXmlEnabled.convention(true)
    }

    @TaskAction
    fun executeTests() {
        val baseArgs = cliArgs.getOrElse(emptyList())
        val xmlOutDir = if (junitXmlEnabled.getOrElse(true)) {
            junitXmlOutputDir.orNull?.asFile
        } else {
            null
        }
        val args = prepareEffectiveArgs(baseArgs, xmlOutDir)
        when (executionMode.get()) {
            MODE_JVM -> runJvm(args)
            MODE_NATIVE -> runNative(args)
            MODE_NODE -> runNode(args)
            MODE_BROWSER -> runBrowser(args, xmlOutDir)
            else -> throw GradleException("Unsupported kjest executionMode: ${executionMode.get()}")
        }
    }

    private fun prepareEffectiveArgs(baseArgs: List<String>, xmlOutDir: File?): List<String> {
        if (xmlOutDir == null) return baseArgs
        xmlOutDir.mkdirs()
        xmlOutDir.listFiles()
            ?.filter { it.isFile && it.name.startsWith("TEST-") && it.name.endsWith(".xml") }
            ?.forEach { it.delete() }

        val result = baseArgs.toMutableList()
        val hasJunitXml = result.any { it == "--junitXml" || it.startsWith("--junitXml=") }
        val hasJunitXmlDir = result.any { it == "--junitXmlDir" || it.startsWith("--junitXmlDir=") }
        if (!hasJunitXml) {
            result.add("--junitXml")
            result.add(File(xmlOutDir, "TEST-results.xml").absolutePath)
        }
        if (!hasJunitXmlDir) {
            result.add("--junitXmlDir")
            result.add(xmlOutDir.absolutePath)
        }
        return result
    }

    private fun runJvm(args: List<String>) {
        val mainCls = bootstrapMainClass.orNull?.takeIf { it.isNotBlank() }
            ?: mainClassName.orNull?.takeIf { it.isNotBlank() }
            ?: throw GradleException("bootstrapMainClass is required for JVM kjest execution")
        val discoveredMain = mainClassName.orNull?.takeIf { it.isNotBlank() }
        val workDir = workingDirPath.orNull?.let { File(it) }
        val resolvedAgentArg = resolveJacocoJvmArg()
        val extraArgs = extraJvmArgs.getOrElse(emptyList())
        val extraEnv = environmentVariables.getOrElse(emptyMap())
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
            if (discoveredMain != null && discoveredMain != mainCls) {
                jvmArgs("-Dkjest.generatedMainClass=$discoveredMain")
            }
            if (resolvedAgentArg != null) {
                jvmArgs(resolvedAgentArg)
            }
            if (extraArgs.isNotEmpty()) {
                jvmArgs(extraArgs)
            }
            if (extraEnv.isNotEmpty()) {
                environment(extraEnv)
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
        val extraJacocoOpts = if (name.endsWith("Android")) ",inclnolocationclasses=true,excludes=jdk.internal.*" else ""
        return "-javaagent:${agentJar.absolutePath}=destfile=${execOut.absolutePath},append=false$extraJacocoOpts"
    }

    private fun runNative(args: List<String>) {
        val bin = executableFile.orNull?.asFile
            ?: throw GradleException("executableFile is required for Native kjest execution")
        if (!bin.isFile) {
            throw GradleException("Built kjest native executable not found: ${bin.absolutePath}")
        }
        val workDir = workingDirPath.orNull?.let { File(it) }
        val extraEnv = environmentVariables.getOrElse(emptyMap()).toMutableMap()
        val covOut = nativeCoverageOutputDir.orNull?.asFile
        val profRaw = if (covOut != null) {
            covOut.mkdirs()
            File(covOut, "default.profraw").also {
                if (it.exists()) it.delete()
                extraEnv["LLVM_PROFILE_FILE"] = it.absolutePath
            }
        } else {
            null
        }
        if (isIosSimulatorExecutable(bin)) {
            val simUdid = resolveOrBootIosSimulatorUdid()
            val simChildEnv = LinkedHashMap<String, String>(extraEnv.size)
            for ((k, v) in extraEnv) {
                simChildEnv["SIMCTL_CHILD_$k"] = v
            }
            execOperations.exec {
                executable = "xcrun"
                this.args = listOf("simctl", "spawn", simUdid, bin.absolutePath) + args
                if (simChildEnv.isNotEmpty()) {
                    environment(simChildEnv)
                }
                if (workDir != null) {
                    workingDir = workDir
                }
            }
        } else {
            execOperations.exec {
                executable = bin.absolutePath
                this.args = args
                if (extraEnv.isNotEmpty()) {
                    environment(extraEnv)
                }
                if (workDir != null) {
                    workingDir = workDir
                }
            }
        }
        if (covOut != null && profRaw != null && profRaw.isFile && profRaw.length() > 0L) {
            try {
                exportNativeLlvmCoverage(bin, profRaw, covOut)
            } catch (err: IOException) {
                logger.warn("Failed to convert native LLVM coverage (${profRaw.absolutePath}): ${err.message}")
            } catch (err: GradleException) {
                logger.warn("Failed to convert native LLVM coverage (${profRaw.absolutePath}): ${err.message}")
            }
        }
    }

    private fun isIosSimulatorExecutable(bin: File): Boolean {
        val os = System.getProperty("os.name").lowercase()
        if (!os.contains("mac")) return false
        val normalizedPath = bin.absolutePath.replace('\\', '/')
        return normalizedPath.contains("/iosSimulatorArm64/") ||
            normalizedPath.contains("/iosX64/") ||
            name.contains("IosSimulator", ignoreCase = true) ||
            name.contains("IosX64", ignoreCase = true)
    }

    private fun resolveOrBootIosSimulatorUdid(): String {
        val bootedJson = runXcrunCapture("simctl", "list", "devices", "booted", "-j")
        findIosSimulatorUdid(bootedJson, requireBooted = true)?.let { return it }

        val availableJson = runXcrunCapture("simctl", "list", "devices", "available", "-j")
        val targetUdid = findIosSimulatorUdid(availableJson, requireBooted = false)
            ?: throw GradleException(
                "No available iOS Simulator device found for $name. Create or boot an iOS simulator in Xcode."
            )
        execOperations.exec {
            executable = "xcrun"
            args = listOf("simctl", "boot", targetUdid)
            isIgnoreExitValue = true
        }
        execOperations.exec {
            executable = "xcrun"
            args = listOf("simctl", "bootstatus", targetUdid, "-b")
        }
        return targetUdid
    }

    private fun runXcrunCapture(vararg cmdArgs: String): String {
        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()
        val result = execOperations.exec {
            executable = "xcrun"
            args = cmdArgs.toList()
            standardOutput = stdout
            errorOutput = stderr
            isIgnoreExitValue = true
        }
        if (result.exitValue != 0) {
            val errText = stderr.toString(Charsets.UTF_8).trim()
            throw GradleException(
                "xcrun ${cmdArgs.joinToString(" ")} failed (exit ${result.exitValue}): $errText"
            )
        }
        return stdout.toString(Charsets.UTF_8)
    }

    private fun runNode(args: List<String>) {
        val entry = executableFile.orNull?.asFile
            ?: throw GradleException("executableFile is required for Node kjest execution")
        if (!entry.isFile) {
            throw GradleException("Compiled kjest Node entrypoint not found: ${entry.absolutePath}")
        }
        val nodeBin = resolveNodeBinary()
        val workDir = workingDirPath.orNull?.let { File(it) }
        val extraEnv = environmentVariables.getOrElse(emptyMap()).toMutableMap()
        val covOut = jsCoverageOutputDir.orNull?.asFile
        val v8Raw = if (covOut != null) {
            covOut.mkdirs()
            File(covOut, "v8-raw").apply {
                deletePathNoFollow(toPath())
                mkdirs()
            }.also {
                extraEnv["NODE_V8_COVERAGE"] = it.absolutePath
            }
        } else {
            null
        }
        execOperations.exec {
            executable = nodeBin
            this.args = listOf(entry.absolutePath) + args
            if (extraEnv.isNotEmpty()) {
                environment(extraEnv)
            }
            if (workDir != null) {
                workingDir = workDir
            }
        }
        if (covOut != null && v8Raw != null) {
            KJestV8CoverageConverter.convertV8DirectoryToLcovAndCsv(
                rawDir = v8Raw,
                outputDir = covOut,
                sourceRootDir = workDir,
                logger = logger
            )
        }
    }

    private fun runBrowser(args: List<String>, xmlOutDir: File? = null) {
        val distDir = browserDistDir.orNull?.asFile
            ?: throw GradleException("browserDistDir is required for Browser kjest execution")
        val entryFile = executableFile.orNull?.asFile
            ?: throw GradleException("executableFile is required for Browser kjest execution")
        val browserBin = findHeadlessBrowserBinary()
            ?: throw GradleException(
                "No headless Chromium/Chrome/Edge binary found on PATH or standard install paths. " +
                    "Set CHROME_BIN or EDGE_BIN to run $name."
            )

        val scripts = resolveBrowserScriptOrder(distDir, entryFile)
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
        server.createContext("/__kjest_report") { ex ->
            val query = ex.requestURI.rawQuery ?: ""
            val rawPath = query.split('&')
                .firstOrNull { it.startsWith("path=") }
                ?.substringAfter('=')
                ?.let { URLDecoder.decode(it, "UTF-8") }
            val body = ex.requestBody.readBytes()
            if (xmlOutDir != null && !rawPath.isNullOrBlank()) {
                val canonicalOutDir = xmlOutDir.canonicalFile
                val requested = File(rawPath)
                val targetFile = if (requested.isAbsolute) {
                    requested.canonicalFile
                } else {
                    File(canonicalOutDir, requested.name).canonicalFile
                }
                if (targetFile.toPath().startsWith(canonicalOutDir.toPath()) && targetFile.name.isNotEmpty()) {
                    targetFile.parentFile?.mkdirs()
                    targetFile.writeBytes(body)
                }
            }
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
                val scriptTags = scripts.joinToString("\n                      ") { rel ->
                    if (rel.endsWith(".mjs", ignoreCase = true)) {
                        """<script type="module" src="./$rel"></script>"""
                    } else {
                        """<script src="./$rel"></script>"""
                    }
                }
                val html = """
                    <!DOCTYPE html>
                    <html>
                    <head><meta charset="utf-8" /><title>kjest browser runner</title></head>
                    <body>
                      <script>
                        window.__kjestReportUrl = "$baseUrl";
                        (function () {
                          var reported = false;
                          function fail(msg) {
                            if (reported) return;
                            reported = true;
                            try {
                              fetch(window.__kjestReportUrl + '/__kjest_log', { method: 'POST', body: String(msg) + '\n', keepalive: true })
                                .finally(function () {
                                  fetch(window.__kjestReportUrl + '/__kjest_done?code=1', { method: 'POST', keepalive: true });
                                });
                            } catch (reportErr) {
                              console.error('[kjest] Failed to report browser failure:', reportErr);
                            }
                          }
                          window.addEventListener('error', function (ev) {
                            fail('Uncaught browser error: ' + (ev && (ev.message || (ev.error && ev.error.stack)) || ev));
                          });
                          window.addEventListener('unhandledrejection', function (ev) {
                            var reason = ev && ev.reason;
                            fail('Unhandled browser rejection: ' + (reason && reason.stack ? reason.stack : reason));
                          });
                        })();
                      </script>
                      $scriptTags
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
        val covOut = jsCoverageOutputDir.orNull?.asFile
        val cdpPort = if (covOut != null) {
            try {
                ServerSocket(0).use { it.localPort }
            } catch (err: IOException) {
                logger.warn("Unable to allocate ephemeral CDP port for $name: ${err.message}")
                null
            }
        } else {
            null
        }
        val devToolsWsFuture = if (cdpPort != null) CompletableFuture<String?>() else null
        val browserOutput = StringBuilder()
        val maxOutputChars = 32 * 1024
        var cdpSession: CdpCoverageSession? = null
        var process: Process? = null
        var drainThread: Thread? = null
        try {
            val queryParams = buildList {
                add("kjestCallback=${URLEncoder.encode(baseUrl, "UTF-8")}")
                for (arg in args) {
                    add("kjestArg=${URLEncoder.encode(arg, "UTF-8")}")
                }
            }.joinToString("&")
            val targetUrl = "$baseUrl/index.html?$queryParams"
            val cmd = buildList {
                add(browserBin)
                add("--headless")
                add("--disable-gpu")
                add("--no-sandbox")
                add("--disable-dev-shm-usage")
                if (cdpPort != null) {
                    add("--remote-debugging-port=$cdpPort")
                }
                add("--user-data-dir=${tempProfile.absolutePath}")
                add(targetUrl)
            }
            val startedProcess = ProcessBuilder(cmd)
                .redirectErrorStream(true)
                .start()
            process = startedProcess
            drainThread = Thread {
                try {
                    startedProcess.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                        val marker = "DevTools listening on "
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (devToolsWsFuture != null && !devToolsWsFuture.isDone) {
                                val idx = line.indexOf(marker)
                                if (idx >= 0) {
                                    val candidate = line.substring(idx + marker.length).trim()
                                    if (candidate.startsWith("ws://") || candidate.startsWith("wss://")) {
                                        devToolsWsFuture.complete(candidate)
                                    }
                                }
                            }
                            synchronized(browserOutput) {
                                val remaining = maxOutputChars - browserOutput.length
                                if (remaining > 0) {
                                    val withNewline = "$line\n"
                                    val sliceLen = minOf(withNewline.length, remaining)
                                    browserOutput.appendRange(withNewline, 0, sliceLen)
                                }
                            }
                        }
                    }
                } catch (err: IOException) {
                    if (startedProcess.isAlive) {
                        logger.warn("Error draining headless browser output for $name: ${err.message}")
                    }
                } finally {
                    devToolsWsFuture?.complete(null)
                }
            }.apply {
                isDaemon = true
                name = "kjest-browser-stdout-$name"
                start()
            }

            if (cdpPort != null && devToolsWsFuture != null) {
                cdpSession = try {
                    connectCdpCoverageSession(cdpPort, devToolsWsFuture)
                } catch (err: IOException) {
                    logger.warn("CDP coverage unavailable for $name: ${err.message}")
                    null
                } catch (err: InterruptedException) {
                    Thread.currentThread().interrupt()
                    logger.warn("Interrupted while connecting CDP coverage for $name: ${err.message}")
                    null
                } catch (err: ExecutionException) {
                    logger.warn("CDP coverage unavailable for $name: ${err.cause?.message ?: err.message}")
                    null
                } catch (_: TimeoutException) {
                    logger.warn("Timed out waiting for CDP coverage endpoint for $name")
                    null
                }
            }

            val completed = doneLatch.await(120, TimeUnit.SECONDS)
            if (!completed) {
                val outSnapshot = synchronized(browserOutput) { browserOutput.toString().trim() }
                if (outSnapshot.isNotEmpty()) {
                    logger.error("Headless browser output for {}:\n{}", name, outSnapshot)
                }
                throw GradleException("Timed out waiting for kjest browser tests after 120s")
            }
            if (covOut != null && cdpSession != null) {
                try {
                    val resultArrayJson = cdpSession.takePreciseCoverageArrayJson()
                    if (resultArrayJson != null) {
                        covOut.mkdirs()
                        val v8Raw = File(covOut, "v8-raw").apply {
                            deletePathNoFollow(toPath())
                            mkdirs()
                        }
                        File(v8Raw, "cdp-coverage.json").writeText(
                            """{ "result": $resultArrayJson }""",
                            Charsets.UTF_8
                        )
                        KJestV8CoverageConverter.convertV8DirectoryToLcovAndCsv(
                            rawDir = v8Raw,
                            outputDir = covOut,
                            sourceRootDir = distDir,
                            logger = logger
                        )
                    }
                } catch (err: IOException) {
                    logger.warn("Failed to collect CDP coverage for $name: ${err.message}")
                } catch (err: InterruptedException) {
                    Thread.currentThread().interrupt()
                    logger.warn("Interrupted while collecting CDP coverage for $name")
                } catch (err: ExecutionException) {
                    logger.warn("Failed to collect CDP coverage for $name: ${err.cause?.message ?: err.message}")
                } catch (_: TimeoutException) {
                    logger.warn("Timed out collecting CDP coverage for $name")
                }
            }
            if (exitCode.get() != 0) {
                val outSnapshot = synchronized(browserOutput) { browserOutput.toString().trim() }
                if (outSnapshot.isNotEmpty()) {
                    logger.error("Headless browser output for {}:\n{}", name, outSnapshot)
                }
                throw GradleException("kjest browser tests failed with exit code ${exitCode.get()}")
            }
        } finally {
            try {
                cdpSession?.close()
            } catch (err: IOException) {
                logger.debug("Ignoring CDP session close error for $name: ${err.message}")
            } catch (err: IllegalStateException) {
                logger.debug("Ignoring CDP session close state for $name: ${err.message}")
            }
            process?.destroyForcibly()
            if (process != null) {
                try {
                    process.waitFor(3, TimeUnit.SECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
            if (drainThread != null) {
                try {
                    drainThread.join(500L)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
            server.stop(0)
            deleteTempProfileWithRetry(tempProfile.toPath())
        }
    }

    internal fun deleteTempProfileWithRetry(
        path: Path,
        deleter: (Path) -> Unit = { deletePathNoFollow(it) }
    ) {
        try {
            deleter(path)
        } catch (firstErr: IOException) {
            logger.debug("Retrying temp profile cleanup for {} after IOException: {}", name, firstErr.message)
            try {
                Thread.sleep(50L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                logger.warn("Interrupted while retrying temp profile cleanup for {}: {}", name, firstErr.message)
                return
            }
            try {
                deleter(path)
            } catch (retryErr: IOException) {
                logger.warn("Failed to delete temp browser profile {} for {}: {}", path, name, retryErr.message)
            }
        }
    }

    private fun exportNativeLlvmCoverage(bin: File, profRaw: File, covOut: File) {
        val llvmTools = findLlvmCoverageTools() ?: run {
            logger.warn("llvm-profdata / llvm-cov not found; skipping native LCOV export for ${bin.name}")
            return
        }
        val (llvmProfdata, llvmCov) = llvmTools
        val profData = File(covOut, "default.profdata")
        val lcovFile = File(covOut, "lcov.info")

        execOperations.exec {
            executable = llvmProfdata.absolutePath
            args = listOf("merge", "-sparse", profRaw.absolutePath, "-o", profData.absolutePath)
        }
        val lcovBytes = ByteArrayOutputStream()
        execOperations.exec {
            executable = llvmCov.absolutePath
            args = listOf("export", "-format=lcov", "-instr-profile=${profData.absolutePath}", bin.absolutePath)
            standardOutput = lcovBytes
        }
        lcovFile.writeBytes(lcovBytes.toByteArray())
    }

    private fun findLlvmCoverageTools(): Pair<File, File>? {
        val isWin = System.getProperty("os.name").lowercase().contains("win")
        val profdataName = if (isWin) "llvm-profdata.exe" else "llvm-profdata"
        val covName = if (isWin) "llvm-cov.exe" else "llvm-cov"

        val candidateDirs = mutableListOf<File>()
        val konanHome = konanHomePath.orNull?.takeIf { it.isNotBlank() }?.let { File(it) }
        if (konanHome != null && konanHome.isDirectory) {
            candidateDirs.add(File(konanHome, "bin"))
            File(konanHome, "dependencies").listFiles()
                ?.filter { it.isDirectory && it.name.contains("llvm", ignoreCase = true) }
                ?.forEach { candidateDirs.add(File(it, "bin")) }
            File(konanHome.parentFile ?: konanHome, "dependencies").listFiles()
                ?.filter { it.isDirectory && it.name.contains("llvm", ignoreCase = true) }
                ?.forEach { candidateDirs.add(File(it, "bin")) }
        }
        val konanDataDir = System.getenv("KONAN_DATA_DIR")?.takeIf { it.isNotBlank() }?.let { File(it) }
            ?: File(System.getProperty("user.home"), ".konan")
        File(konanDataDir, "dependencies").listFiles()
            ?.filter { it.isDirectory && it.name.contains("llvm", ignoreCase = true) }
            ?.forEach { candidateDirs.add(File(it, "bin")) }

        for (dir in candidateDirs) {
            val pd = File(dir, profdataName)
            val cv = File(dir, covName)
            if (pd.isFile && cv.isFile) {
                return pd to cv
            }
        }
        return null
    }

    private fun connectCdpCoverageSession(
        cdpPort: Int,
        devToolsWsFuture: CompletableFuture<String?>
    ): CdpCoverageSession? {
        val browserWsUrl = devToolsWsFuture.get(5, TimeUnit.SECONDS) ?: return null
        val http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .build()
        val targetWsUrl = try {
            val req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$cdpPort/json"))
                .timeout(Duration.ofSeconds(2))
                .GET()
                .build()
            val resp = http.send(req, HttpResponse.BodyHandlers.ofString())
            val targets = KJestJsonParser.parse(resp.body()) as? List<*>
            val parsedEntries = targets.orEmpty().mapNotNull { it as? Map<*, *> }
            val pageWs = parsedEntries
                .firstOrNull { entry ->
                    entry["type"] == "page" &&
                        (entry["webSocketDebuggerUrl"] as? String)?.isNotBlank() == true
                }
                ?.get("webSocketDebuggerUrl") as? String
            val anyWs = parsedEntries
                .firstOrNull { entry ->
                    (entry["webSocketDebuggerUrl"] as? String)?.isNotBlank() == true
                }
                ?.get("webSocketDebuggerUrl") as? String
            pageWs ?: anyWs ?: browserWsUrl
        } catch (err: IOException) {
            logger.warn("Failed to query CDP target list on port $cdpPort; using browser WS URL: ${err.message}")
            browserWsUrl
        } catch (err: IllegalArgumentException) {
            logger.warn("Malformed CDP /json response on port $cdpPort; using browser WS URL: ${err.message}")
            browserWsUrl
        }

        val session = CdpCoverageSession(logger)
        val ws = http.newWebSocketBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .buildAsync(URI.create(targetWsUrl), session)
            .get(3, TimeUnit.SECONDS)
        session.webSocket = ws
        ws.sendText("""{"id":1,"method":"Profiler.enable"}""", true).get(2, TimeUnit.SECONDS)
        ws.sendText(
            """{"id":2,"method":"Profiler.startPreciseCoverage","params":{"callCount":true,"detailed":true}}""",
            true
        ).get(2, TimeUnit.SECONDS)
        return session
    }

    private class CdpCoverageSession(
        private val logger: org.gradle.api.logging.Logger
    ) : WebSocket.Listener {
        @Volatile
        var webSocket: WebSocket? = null
        private val buffer = StringBuilder()
        private val takeCoverageFuture = CompletableFuture<Map<*, *>?>()

        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            synchronized(buffer) {
                buffer.append(data)
                if (last) {
                    val msg = buffer.toString()
                    buffer.setLength(0)
                    val parsed = try {
                        KJestJsonParser.parse(msg) as? Map<*, *>
                    } catch (err: IllegalArgumentException) {
                        logger.warn("Malformed CDP JSON message ignored: ${err.message}")
                        null
                    }
                    if ((parsed?.get("id") as? Number)?.toInt() == 3) {
                        takeCoverageFuture.complete(parsed)
                    }
                }
            }
            webSocket.request(1)
            return null
        }

        override fun onError(webSocket: WebSocket, error: Throwable) {
            takeCoverageFuture.completeExceptionally(error)
        }

        fun takePreciseCoverageArrayJson(): String? {
            val ws = webSocket ?: return null
            ws.sendText("""{"id":3,"method":"Profiler.takePreciseCoverage"}""", true).get(3, TimeUnit.SECONDS)
            val response = takeCoverageFuture.get(5, TimeUnit.SECONDS) ?: return null
            val resultObj = response["result"] as? Map<*, *> ?: return null
            val scriptResults = resultObj["result"] as? List<*> ?: return null
            return KJestJsonParser.stringify(scriptResults)
        }

        fun close() {
            webSocket?.sendClose(WebSocket.NORMAL_CLOSURE, "done")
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
        const val DEFAULT_BOOTSTRAP_MAIN_CLASS: String = "com.nexustools.knode.jest.cli.KJestCliMainKt"

        private val UMD_REQUIRE_REGEX = Regex("""require\s*\(\s*['"](\./[^'"\r\n]+\.js)['"]\s*\)""")
        private val UMD_DEFINE_BLOCK_REGEX = Regex("""define\s*\(\s*\[([^\]]*)\]""")
        private val UMD_QUOTED_JS_REGEX = Regex("""['"](\./[^'"\r\n]+\.js)['"]""")

        fun resolveBrowserScriptOrder(distDir: File, entryFile: File): List<String> {
            val canonicalDist = distDir.canonicalFile
            val canonicalEntry = entryFile.canonicalFile
            val distPath = canonicalDist.toPath()
            fun relPath(file: File): String =
                distPath.relativize(file.toPath()).toString().replace('\\', '/')

            if (canonicalEntry.extension.equals("mjs", ignoreCase = true) || !canonicalEntry.isFile) {
                return listOf(relPath(canonicalEntry))
            }

            val ordered = mutableListOf<String>()
            val visited = linkedSetOf<File>()
            val visiting = hashSetOf<File>()

            fun visit(file: File) {
                if (file in visited || file in visiting || !file.isFile) return
                visiting.add(file)
                val header = readHeaderUtf8(file, 8192)
                if (header.contains("typeof define === 'function'") || header.contains("typeof exports === 'object'")) {
                    val reqDeps = UMD_REQUIRE_REGEX.findAll(header).map { it.groupValues[1] }.toList()
                    val deps = if (reqDeps.isNotEmpty()) {
                        reqDeps
                    } else {
                        val defBlock = UMD_DEFINE_BLOCK_REGEX.find(header)?.groupValues?.get(1) ?: ""
                        UMD_QUOTED_JS_REGEX.findAll(defBlock).map { it.groupValues[1] }.toList()
                    }
                    val parent = file.parentFile
                    if (parent != null) {
                        for (dep in deps) {
                            val depFile = File(parent, dep).canonicalFile
                            if (depFile.isFile && depFile.toPath().startsWith(distPath)) {
                                visit(depFile)
                            }
                        }
                    }
                }
                visiting.remove(file)
                if (visited.add(file)) {
                    ordered.add(relPath(file))
                }
            }

            visit(canonicalEntry)
            return ordered
        }

        private fun readHeaderUtf8(file: File, maxBytes: Int): String {
            val buf = ByteArray(maxBytes)
            var total = 0
            file.inputStream().use { stream ->
                while (total < maxBytes) {
                    val read = stream.read(buf, total, maxBytes - total)
                    if (read <= 0) break
                    total += read
                }
            }
            return String(buf, 0, total, Charsets.UTF_8)
        }

        internal fun deletePathNoFollow(path: Path) {
            if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)) {
                return
            }
            val attrs = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            if (attrs.isSymbolicLink || attrs.isOther || !attrs.isDirectory) {
                Files.deleteIfExists(path)
                return
            }
            Files.list(path).use { children ->
                val childList = children.toList()
                for (child in childList) {
                    deletePathNoFollow(child)
                }
            }
            Files.deleteIfExists(path)
        }

        internal fun findIosSimulatorUdid(jsonText: String, requireBooted: Boolean): String? {
            val root = try {
                KJestJsonParser.parse(jsonText) as? Map<*, *>
            } catch (_: IllegalArgumentException) {
                null
            } ?: return null
            val devicesByRuntime = root["devices"] as? Map<*, *> ?: return null
            val candidates = mutableListOf<Pair<String, String>>()
            val runtimeEntries = devicesByRuntime.entries
                .mapNotNull { (k, v) ->
                    val runtimeKey = k?.toString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val list = v as? List<*> ?: return@mapNotNull null
                    runtimeKey to list
                }
                .sortedByDescending { it.first }
            for ((runtimeKey, list) in runtimeEntries) {
                val isIosRuntime = runtimeKey.contains("iOS", ignoreCase = true) &&
                    !runtimeKey.contains("tvOS", ignoreCase = true) &&
                    !runtimeKey.contains("watchOS", ignoreCase = true) &&
                    !runtimeKey.contains("visionOS", ignoreCase = true)
                if (!isIosRuntime) continue
                for (rawDev in list) {
                    val dev = rawDev as? Map<*, *> ?: continue
                    val udid = dev["udid"]?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                    val isAvailable = dev["isAvailable"] as? Boolean ?: true
                    if (!isAvailable) continue
                    val state = dev["state"]?.toString().orEmpty()
                    if (requireBooted && !state.equals("Booted", ignoreCase = true)) continue
                    val devName = dev["name"]?.toString().orEmpty()
                    candidates.add(devName to udid)
                }
            }
            return candidates.firstOrNull { it.first.contains("iPhone", ignoreCase = true) }?.second
                ?: candidates.firstOrNull()?.second
        }
    }
}
