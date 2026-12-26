package com.nexustools.knode.npm.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.nio.file.Files
import java.util.zip.GZIPInputStream

/**
 * Verifies a staged npm package end-to-end:
 * 1. Asserts `package.json` contains zero `@nexustools/knode` dependencies.
 * 2. Asserts `dist/**/*.d.ts` contains zero leaked KNode internal wrapper symbols
 *    (`KNodeBuffer`, `KNodePromise`, `KNodeEventLoop`, `KNodeModule`).
 * 3. Runs `tsc --noEmit --strict --module NodeNext --moduleResolution NodeNext` against
 *    the staged package and [typeCheckConsumerSnippet].
 * 4. Runs `npm pack` into an isolated temp directory, unpacks the tarball alongside any
 *    sibling staged packages from `externalModulePackages`, and executes `node` on [smokeTestScript].
 */
abstract class KNodeVerifyNpmPackageTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val packageDir: DirectoryProperty

    @get:Input
    abstract val packageName: Property<String>

    @get:Input
    @get:Optional
    abstract val typeCheckConsumerSnippet: Property<String>

    @get:Input
    @get:Optional
    abstract val smokeTestScript: Property<String>

    @get:Input
    abstract val siblingPackageDirs: MapProperty<String, String>

    @get:InputFiles
    @get:Optional
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val siblingPackageInputDirs: ConfigurableFileCollection

    @TaskAction
    open fun verifyPackage() {
        val pkgRoot = packageDir.get().asFile
        if (!pkgRoot.isDirectory) {
            throw GradleException("Staged npm package directory does not exist: ${pkgRoot.absolutePath}")
        }
        val pkgName = packageName.get().trim()
        if (pkgName.isEmpty()) {
            throw GradleException("packageName must not be blank for verifyNpmPackage.")
        }

        val packageJsonFile = File(pkgRoot, "package.json")
        if (!packageJsonFile.isFile) {
            throw GradleException("Missing package.json in ${pkgRoot.absolutePath}")
        }
        val packageJsonText = packageJsonFile.readText(Charsets.UTF_8)
        assertNoMonolithicKNodeInPackageJson(packageJsonText)
        assertBinTargetsExist(pkgRoot, packageJsonText, "staged package directory")

        val distDir = File(pkgRoot, "dist")
        if (!distDir.isDirectory) {
            throw GradleException("Missing dist/ directory in ${pkgRoot.absolutePath}")
        }
        val indexDts = File(distDir, "index.d.ts")
        if (!indexDts.isFile) {
            throw GradleException("Missing dist/index.d.ts in ${pkgRoot.absolutePath}")
        }
        assertNoLeakedKNodeSymbolsInDts(distDir)

        val siblings = siblingPackageDirs.getOrElse(emptyMap()).mapValues { (_, path) -> File(path) }
        runTypeScriptVerification(pkgRoot, pkgName, siblings, typeCheckConsumerSnippet.orNull)
        runPackAndNodeSmokeVerification(pkgRoot, pkgName, siblings, smokeTestScript.orNull)
    }

    companion object {
        private val FORBIDDEN_PACKAGE_JSON_KEY_REGEX =
            Regex(""""@nexustools/knode"\s*:""")
        private val LEAKED_KNODE_SYMBOL_REGEX =
            Regex("""\b(KNodeBuffer|KNodePromise|KNodeEventLoop|KNodeModule)\b""")

        /**
         * Asserts `package.json` declares zero `@nexustools/knode` dependencies.
         */
        fun assertNoMonolithicKNodeInPackageJson(packageJsonText: String) {
            if (FORBIDDEN_PACKAGE_JSON_KEY_REGEX.containsMatchIn(packageJsonText)) {
                throw GradleException(
                    "Verification failed: package.json must not reference '${KNodePackageNpmModuleTask.FORBIDDEN_MONOLITHIC_KNODE_PACKAGE}'."
                )
            }
        }

        /**
         * Asserts every `"bin"` target declared in `package.json` exists under [packageRoot].
         */
        fun assertBinTargetsExist(packageRoot: File, packageJsonText: String, locationLabel: String) {
            val binBlockRegex = Regex(""""bin"\s*:\s*\{([^}]*)\}""")
            val binMatch = binBlockRegex.find(packageJsonText) ?: return
            val entryRegex = Regex(""""([^"]+)"\s*:\s*"([^"]+)"""")
            val normalizedRoot = packageRoot.canonicalFile.toPath()
            for (entry in entryRegex.findAll(binMatch.groupValues[1])) {
                val binName = entry.groupValues[1]
                val binTarget = entry.groupValues[2].trim()
                val cleanTarget = binTarget.removePrefix("./").trimStart('/', '\\')
                val targetFile = File(packageRoot, cleanTarget)
                if (!targetFile.canonicalFile.toPath().startsWith(normalizedRoot)) {
                    throw GradleException(
                        "Verification failed: bin target '$binName' -> '$binTarget' escapes $locationLabel."
                    )
                }
                if (!targetFile.isFile) {
                    throw GradleException(
                        "Verification failed: bin target '$binName' -> '$binTarget' is missing in $locationLabel (${targetFile.absolutePath})."
                    )
                }
            }
        }

        /**
         * Asserts no `.d.ts` file under [distDir] leaks KNode internal wrapper symbols.
         */
        fun assertNoLeakedKNodeSymbolsInDts(distDir: File) {
            val dtsFiles = distDir.walkTopDown()
                .filter { it.isFile && (it.name.endsWith(".d.ts") || it.name.endsWith(".d.mts")) }
                .sortedBy { it.path }
                .toList()
            if (dtsFiles.isEmpty()) {
                throw GradleException("Verification failed: no .d.ts files found under ${distDir.absolutePath}")
            }
            for (dtsFile in dtsFiles) {
                val lines = dtsFile.readLines(Charsets.UTF_8)
                lines.forEachIndexed { idx, line ->
                    val match = LEAKED_KNODE_SYMBOL_REGEX.find(line)
                    if (match != null) {
                        throw GradleException(
                            "Verification failed: leaked internal KNode symbol '${match.value}' found in " +
                                "${dtsFile.name}:${idx + 1}: ${line.trim()}"
                        )
                    }
                }
            }
        }

        private fun runTypeScriptVerification(
            pkgRoot: File,
            pkgName: String,
            siblings: Map<String, File>,
            snippet: String?
        ) {
            val tempDir = Files.createTempDirectory("knode-npm-tsc-").toFile()
            try {
                File(tempDir, "package.json").writeText(
                    KNodeNpmJsonWriter.writeValue(
                        linkedMapOf(
                            "name" to "knode-npm-tsc-verify",
                            "private" to true,
                            "type" to "module"
                        )
                    ) + "\n",
                    Charsets.UTF_8
                )
                installLocalPackageDirectory(tempDir, pkgName, pkgRoot)
                for ((sibName, sibDir) in siblings) {
                    if (sibDir.isDirectory && sibName != pkgName) {
                        installLocalPackageDirectory(tempDir, sibName, sibDir)
                    }
                }
                val consumerTs = File(tempDir, "consumer.ts")
                val effectiveSnippet = snippet?.takeIf { it.isNotBlank() }
                    ?: "import * as pkg from \"$pkgName\";\nexport const verifiedPkg: unknown = pkg;\n"
                consumerTs.writeText(effectiveSnippet, Charsets.UTF_8)

                NpmCommandRunner.runTool(
                    tool = "tsc",
                    args = listOf(
                        "--noEmit",
                        "--strict",
                        "--module", "NodeNext",
                        "--moduleResolution", "NodeNext",
                        "consumer.ts"
                    ),
                    workingDir = tempDir,
                    description = "TypeScript verification (tsc --noEmit --strict) for $pkgName"
                )
            } finally {
                tempDir.deleteRecursively()
            }
        }

        private fun runPackAndNodeSmokeVerification(
            pkgRoot: File,
            pkgName: String,
            siblings: Map<String, File>,
            smokeScript: String?
        ) {
            val tempDir = Files.createTempDirectory("knode-npm-pack-").toFile()
            try {
                val packDest = File(tempDir, "packed").apply { mkdirs() }
                NpmCommandRunner.runTool(
                    tool = "npm",
                    args = listOf("pack", "--pack-destination", packDest.absolutePath),
                    workingDir = pkgRoot,
                    description = "npm pack for $pkgName"
                )
                val tgzFile = packDest.listFiles().orEmpty()
                    .firstOrNull { it.isFile && it.name.endsWith(".tgz") }
                    ?: throw GradleException("npm pack did not produce a .tgz archive in ${packDest.absolutePath}")

                val consumerDir = File(tempDir, "consumer").apply { mkdirs() }
                File(consumerDir, "package.json").writeText(
                    KNodeNpmJsonWriter.writeValue(
                        linkedMapOf(
                            "name" to "knode-npm-smoke-verify",
                            "private" to true,
                            "type" to "module"
                        )
                    ) + "\n",
                    Charsets.UTF_8
                )

                val targetPkgDir = packageNodeModulesPath(consumerDir, pkgName)
                extractNpmTarball(tgzFile, targetPkgDir)
                val unpackedPkgJson = File(targetPkgDir, "package.json")
                if (unpackedPkgJson.isFile) {
                    assertBinTargetsExist(targetPkgDir, unpackedPkgJson.readText(Charsets.UTF_8), "unpacked tarball")
                }

                for ((sibName, sibDir) in siblings) {
                    if (sibDir.isDirectory && sibName != pkgName) {
                        installLocalPackageDirectory(consumerDir, sibName, sibDir)
                    }
                }

                val verifyScriptFile = File(consumerDir, "verify.mjs")
                val effectiveScript = smokeScript?.takeIf { it.isNotBlank() }
                    ?: """
                        import * as pkg from "$pkgName";
                        if (!pkg || typeof pkg !== "object") {
                            throw new Error("Expected module exports object from $pkgName");
                        }
                    """.trimIndent() + "\n"
                verifyScriptFile.writeText(effectiveScript, Charsets.UTF_8)

                NpmCommandRunner.runTool(
                    tool = "node",
                    args = listOf("verify.mjs"),
                    workingDir = consumerDir,
                    description = "Node.js ESM smoke verification for $pkgName"
                )
            } finally {
                tempDir.deleteRecursively()
            }
        }

        private fun packageNodeModulesPath(consumerDir: File, pkgName: String): File =
            File(consumerDir, "node_modules/${pkgName.trimStart('/')}")

        private fun installLocalPackageDirectory(consumerDir: File, pkgName: String, sourceDir: File) {
            val dest = packageNodeModulesPath(consumerDir, pkgName)
            if (dest.exists()) dest.deleteRecursively()
            dest.parentFile?.mkdirs()
            sourceDir.copyRecursively(dest, overwrite = true)
        }

        /**
         * Pure-JVM gzip+tar extractor stripping npm's leading `package/` prefix.
         */
        internal fun extractNpmTarball(tgzFile: File, destDir: File) {
            if (destDir.exists()) destDir.deleteRecursively()
            destDir.mkdirs()
            val normalizedDest = destDir.canonicalFile.toPath()
            GZIPInputStream(BufferedInputStream(FileInputStream(tgzFile))).use { gz ->
                val header = ByteArray(512)
                var longLinkName: String? = null
                while (true) {
                    val read = readFully(gz, header)
                    if (read < 512 || header.all { it == 0.toByte() }) break

                    val rawName = extractNullTerminatedAscii(header, 0, 100)
                    val sizeOctal = extractNullTerminatedAscii(header, 124, 12).trim()
                    val size = if (sizeOctal.isEmpty()) 0L else sizeOctal.toLong(8)
                    val typeFlag = header[156].toInt().toChar()
                    val prefix = extractNullTerminatedAscii(header, 345, 155)
                    val entryName = longLinkName ?: if (prefix.isNotEmpty()) "$prefix/$rawName" else rawName
                    longLinkName = null

                    val paddedBytes = ((size + 511L) / 512L) * 512L
                    if (typeFlag == 'L') {
                        val nameBytes = ByteArray(size.toInt())
                        if (size > 0) readFully(gz, nameBytes)
                        skipFully(gz, paddedBytes - size)
                        longLinkName = nameBytes.toString(Charsets.UTF_8).trimEnd('\u0000', '\n', '\r')
                        continue
                    }

                    val relPath = entryName.removePrefix("./").removePrefix("package/")
                    if (typeFlag == '5' || relPath.isEmpty() || relPath == "package") {
                        if (paddedBytes > 0) skipFully(gz, paddedBytes)
                        continue
                    }

                    if (typeFlag == '0' || typeFlag == '\u0000') {
                        val outFile = File(destDir, relPath)
                        if (!outFile.canonicalFile.toPath().startsWith(normalizedDest)) {
                            throw GradleException("Tar entry escapes target directory: '$entryName'")
                        }
                        outFile.parentFile?.mkdirs()
                        outFile.outputStream().use { out ->
                            val buf = ByteArray(8192)
                            var remaining = size
                            while (remaining > 0) {
                                val chunk = minOf(buf.size.toLong(), remaining).toInt()
                                val n = gz.read(buf, 0, chunk)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                                remaining -= n
                            }
                        }
                        skipFully(gz, paddedBytes - size)
                    } else {
                        skipFully(gz, paddedBytes)
                    }
                }
            }
        }

        private fun extractNullTerminatedAscii(buf: ByteArray, offset: Int, maxLen: Int): String {
            var end = offset
            val limit = minOf(buf.size, offset + maxLen)
            while (end < limit && buf[end] != 0.toByte()) {
                end++
            }
            return buf.copyOfRange(offset, end).toString(Charsets.UTF_8).trim()
        }

        private fun readFully(stream: java.io.InputStream, dest: ByteArray): Int {
            var total = 0
            while (total < dest.size) {
                val n = stream.read(dest, total, dest.size - total)
                if (n < 0) break
                total += n
            }
            return total
        }

        private fun skipFully(stream: java.io.InputStream, count: Long) {
            var remaining = count
            val discard = ByteArray(4096)
            while (remaining > 0) {
                val n = stream.read(discard, 0, minOf(discard.size.toLong(), remaining).toInt())
                if (n <= 0) break
                remaining -= n
            }
        }
    }
}
