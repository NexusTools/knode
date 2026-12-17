package com.nexustools.knode.jest.cli

import com.nexustools.knode.api.KNodeFsFileHandle
import com.nexustools.knode.api.KNodeFsModule
import com.nexustools.knode.api.KNodeFsWatcher
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.JestSuiteRegistry
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jest.runner.JestRunReport
import com.nexustools.knode.jest.runner.JestTestOutcome
import com.nexustools.knode.jest.runner.JestTestStatus
import com.nexustools.knode.model.KNodeFsDirent
import com.nexustools.knode.model.KNodeFsMkdirOptions
import com.nexustools.knode.model.KNodeFsReadStreamOptions
import com.nexustools.knode.model.KNodeFsReaddirOptions
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.model.KNodeFsStats
import com.nexustools.knode.model.KNodeFsWatchEvent
import com.nexustools.knode.model.KNodeFsWatchOptions
import com.nexustools.knode.model.KNodeFsWriteStreamOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

@JestSuite
val kJestCliSelfTestSuite: JestSuiteNode = jestSuite("KJestCliSelfTest") {
    describe("CLI options parsing") {
        it("parses all supported flags and values") {
            val opts = KJestCliOptionsParser.parse(
                arrayOf(
                    "--testPathPattern", "foo/bar",
                    "-t", "renders.*",
                    "-u",
                    "--bail=2",
                    "--verbose",
                    "--json",
                    "--outputFile", "out/report.json",
                    "--teamcity",
                    "--html",
                    "--runInBand",
                    "--maxWorkers", "8",
                    "--junitXml", "out/TEST-results.xml",
                    "--junitXmlDir", "out/junit-suites",
                    "--passWithNoTests"
                )
            )
            expect(opts.config.testPathPattern).toBe("foo/bar")
            expect(opts.config.testNamePattern).toBe("renders.*")
            expect(opts.config.updateSnapshots).toBe(true)
            expect(opts.config.bail).toBe(2)
            expect(opts.config.verbose).toBe(true)
            expect(opts.config.json).toBe(true)
            expect(opts.config.outputFile).toBe("out/report.json")
            expect(opts.config.teamcity).toBe(true)
            expect(opts.config.html).toBe(true)
            expect(opts.config.runInBand).toBe(true)
            expect(opts.config.maxWorkers).toBe(8)
            expect(opts.config.junitXmlOutputPath).toBe("out/TEST-results.xml")
            expect(opts.config.junitXmlPerSuiteDir).toBe("out/junit-suites")
            expect(opts.passWithNoTests).toBe(true)
        }

        it("parses short aliases, equals forms, watch, randomize, seed, snapshotDir, and trailing missing values") {
            val opts = KJestCliOptionsParser.parse(
                listOf(
                    "-h",
                    "-v",
                    "--listTests",
                    "--watchAll",
                    "--updateSnapshot",
                    "-b",
                    "--testTimeout=2500",
                    "-w", "3",
                    "-i",
                    "--no-color",
                    "--randomize",
                    "--seed", "777",
                    "--snapshotDir", "custom_snaps",
                    "positional/Spec"
                )
            )
            expect(opts.showHelp).toBe(true)
            expect(opts.showVersion).toBe(true)
            expect(opts.listTests).toBe(true)
            expect(opts.watch).toBe(true)
            expect(opts.config.updateSnapshots).toBe(true)
            expect(opts.config.bail).toBe(1)
            expect(opts.config.timeoutMs).toBe(2500L)
            expect(opts.config.maxWorkers).toBe(3)
            expect(opts.config.runInBand).toBe(true)
            expect(opts.config.colors).toBe(false)
            expect(opts.config.randomize).toBe(true)
            expect(opts.config.seed).toBe(777L)
            expect(opts.config.snapshotDir).toBe("custom_snaps")
            expect(opts.config.testPathPattern).toBe("positional/Spec")

            // Missing flag value at end of argument list should not throw
            val truncated = KJestCliOptionsParser.parse(arrayOf("-t"))
            expect(truncated.config.testNamePattern).toBeNull()
            expect(truncated.showHelp).toBe(false)
        }

        it("handles help, version, listTests with nested suites, execute, and resolveExitCode") {
            val buf = StringBuilder()
            val helpReport = KJestCliMain.execute(
                KJestCliOptionsParser.parse(arrayOf("--help")),
                emptyList()
            ) { buf.append(it) }
            expect(helpReport).toBeNull()
            expect(buf.toString()).toContain("--testNamePattern")
            expect(buf.toString()).toContain("--junitXml")
            expect(buf.toString()).toContain("--passWithNoTests")

            buf.clear()
            KJestCliMain.execute(
                KJestCliOptionsParser.parse(arrayOf("-v")),
                emptyList()
            ) { buf.append(it) }
            expect(buf.toString()).toContain("kjest v${KJestCliMain.VERSION}")

            var sampleAlphaCount = 0
            var sampleBetaCount = 0
            val sampleSuite = jestSuite("cli-sample", filePath = "specs/CliSampleSpec.kt") {
                it("alpha test") {
                    sampleAlphaCount += 1
                    expect(sampleAlphaCount).toBe(1)
                }
                describe("nested") {
                    it("beta test") {
                        sampleBetaCount += 1
                        expect(sampleBetaCount).toBe(1)
                    }
                }
            }
            JestSuiteRegistry.remove(sampleSuite)

            buf.clear()
            KJestCliMain.execute(
                KJestCliOptionsParser.parse(arrayOf("--listTests", "--testPathPattern", "CliSample", "-t", "beta")),
                listOf(sampleSuite)
            ) { buf.append(it) }
            expect(buf.toString()).toContain("cli-sample > nested > beta test")
            expect(buf.toString()).not.toContain("alpha test")

            val passReport = KJestCliMain.execute(
                KJestCliOptionsParser.parse(arrayOf("--json", "--no-color", "-t", "alpha")),
                listOf(sampleSuite)
            )
            expect(passReport).toBeNotNull()
            expect(passReport?.passedCount).toBe(1)
            expect(KJestCliMain.resolveExitCode(passReport!!, KJestCliOptionsParser.parse(emptyArray()))).toBe(0)

            val emptyReport = JestRunReport(outcomes = emptyList(), durationMs = 0.0, startTimeMs = 0L)
            expect(
                KJestCliMain.resolveExitCode(
                    emptyReport,
                    KJestCliOptionsParser.parse(arrayOf("--testPathPattern", "DoesNotExist"))
                )
            ).toBe(1)
            expect(
                KJestCliMain.resolveExitCode(
                    emptyReport,
                    KJestCliOptionsParser.parse(arrayOf("--testPathPattern", "DoesNotExist", "--passWithNoTests"))
                )
            ).toBe(0)
            expect(
                KJestCliMain.resolveExitCode(
                    emptyReport,
                    KJestCliOptionsParser.parse(emptyArray())
                )
            ).toBe(0)

            val failedReport = JestRunReport(
                outcomes = listOf(
                    JestTestOutcome("s", "t", "s > t", listOf("s"), JestTestStatus.FAILED, 1.0)
                ),
                durationMs = 1.0,
                startTimeMs = 0L
            )
            expect(
                KJestCliMain.resolveExitCode(failedReport, KJestCliOptionsParser.parse(arrayOf("--passWithNoTests")))
            ).toBe(1)

            // Invoke run() with exitOnComplete = false for non-exiting CLI execution
            KJestCliMain.run(args = arrayOf("--version"), suites = emptyList(), exitOnComplete = false)

            // Watch mode fails fast with KNodeUnsupportedCapabilityException when no fs runtime is installed
            var watchErr: KNodeUnsupportedCapabilityException? = null
            try {
                KJestCliMain.runWatchLoop(KJestCliOptionsParser.parse(arrayOf("--watch")), emptyList())
            } catch (err: KNodeUnsupportedCapabilityException) {
                watchErr = err
            }
            expect(watchErr).toBeNotNull()

            // Default-arg execute(options) with showHelp / showVersion / listTests
            expect(KJestCliMain.execute(KJestCliOptionsParser.parse(arrayOf("--help")))).toBeNull()
            expect(KJestCliMain.execute(KJestCliOptionsParser.parse(arrayOf("--version")))).toBeNull()
            expect(
                KJestCliMain.execute(
                    KJestCliOptionsParser.parse(arrayOf("--listTests", "--testPathPattern", "CliSample"))
                )
            ).toBeNull()
            KJestCliMain.run(args = arrayOf("--help"), exitOnComplete = false)
            KJestCliMain.run(args = arrayOf("--version"), exitOnComplete = false)
            KJestCliMain.run(args = arrayOf("--json", "--no-color", "-t", "alpha"), suites = listOf(sampleSuite), exitOnComplete = false)
        }

        it("runs watch loop on filesystem change and error events and cleans up on cancel") {
            val prevFs = KNodeModuleRegistry.getOrNull(KNodeModuleId.FS)
            var changeCallback: ((KNodeFsWatchEvent) -> Unit)? = null
            var errorCallback: ((Throwable) -> Unit)? = null
            var watcherDisposed = false
            var errorDispDisposed = false
            var runCount = 0

            val fakeFs = object : KNodeFsModule {
                private fun unsupported(): Nothing = throw KNodeUnsupportedCapabilityException("stub")
                override fun readFile(path: String): KNodePromise<KNodeBuffer> = unsupported()
                override fun readTextFile(path: String, encoding: KNodeBufferEncoding): KNodePromise<String> = unsupported()
                override fun readFileSync(path: String): KNodeBuffer = unsupported()
                override fun readTextFileSync(path: String, encoding: KNodeBufferEncoding): String = unsupported()
                override fun writeFile(path: String, data: KNodeBuffer, mode: Int): KNodePromise<Unit> = unsupported()
                override fun writeTextFile(path: String, data: String, encoding: KNodeBufferEncoding, mode: Int): KNodePromise<Unit> = unsupported()
                override fun writeFileSync(path: String, data: KNodeBuffer, mode: Int) = unsupported()
                override fun writeTextFileSync(path: String, data: String, encoding: KNodeBufferEncoding, mode: Int) = unsupported()
                override fun appendFile(path: String, data: KNodeBuffer): KNodePromise<Unit> = unsupported()
                override fun appendFileSync(path: String, data: KNodeBuffer) = unsupported()
                override fun existsSync(path: String): Boolean = unsupported()
                override fun access(path: String, mode: Int): KNodePromise<Unit> = unsupported()
                override fun accessSync(path: String, mode: Int) = unsupported()
                override fun stat(path: String): KNodePromise<KNodeFsStats> = unsupported()
                override fun statSync(path: String): KNodeFsStats = unsupported()
                override fun lstat(path: String): KNodePromise<KNodeFsStats> = unsupported()
                override fun lstatSync(path: String): KNodeFsStats = unsupported()
                override fun mkdir(path: String, options: KNodeFsMkdirOptions): KNodePromise<String?> = unsupported()
                override fun mkdirSync(path: String, options: KNodeFsMkdirOptions): String? = unsupported()
                override fun readdir(path: String, options: KNodeFsReaddirOptions): KNodePromise<List<String>> = unsupported()
                override fun readdirSync(path: String, options: KNodeFsReaddirOptions): List<String> = unsupported()
                override fun readdirWithFileTypes(path: String, options: KNodeFsReaddirOptions): KNodePromise<List<KNodeFsDirent>> = unsupported()
                override fun readdirWithFileTypesSync(path: String, options: KNodeFsReaddirOptions): List<KNodeFsDirent> = unsupported()
                override fun unlink(path: String): KNodePromise<Unit> = unsupported()
                override fun unlinkSync(path: String) = unsupported()
                override fun rmdir(path: String): KNodePromise<Unit> = unsupported()
                override fun rmdirSync(path: String) = unsupported()
                override fun rm(path: String, options: KNodeFsRmOptions): KNodePromise<Unit> = unsupported()
                override fun rmSync(path: String, options: KNodeFsRmOptions) = unsupported()
                override fun rename(oldPath: String, newPath: String): KNodePromise<Unit> = unsupported()
                override fun renameSync(oldPath: String, newPath: String) = unsupported()
                override fun copyFile(src: String, dest: String, mode: Int): KNodePromise<Unit> = unsupported()
                override fun copyFileSync(src: String, dest: String, mode: Int) = unsupported()
                override fun symlink(target: String, path: String, type: String?): KNodePromise<Unit> = unsupported()
                override fun symlinkSync(target: String, path: String, type: String?) = unsupported()
                override fun readlink(path: String): KNodePromise<String> = unsupported()
                override fun readlinkSync(path: String): String = unsupported()
                override fun realpath(path: String): KNodePromise<String> = unsupported()
                override fun realpathSync(path: String): String = unsupported()
                override fun chmod(path: String, mode: Int): KNodePromise<Unit> = unsupported()
                override fun chmodSync(path: String, mode: Int) = unsupported()
                override fun chown(path: String, uid: Int, gid: Int): KNodePromise<Unit> = unsupported()
                override fun chownSync(path: String, uid: Int, gid: Int) = unsupported()
                override fun truncate(path: String, length: Long): KNodePromise<Unit> = unsupported()
                override fun truncateSync(path: String, length: Long) = unsupported()
                override fun mkdtemp(prefix: String): KNodePromise<String> = unsupported()
                override fun mkdtempSync(prefix: String): String = unsupported()
                override fun open(path: String, flags: String, mode: Int): KNodePromise<KNodeFsFileHandle> = unsupported()
                override fun openSync(path: String, flags: String, mode: Int): Int = unsupported()
                override fun closeSync(fd: Int) = unsupported()
                override fun readSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int = unsupported()
                override fun writeSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int = unsupported()
                override fun createReadStream(path: String, options: KNodeFsReadStreamOptions): KNodeReadable = unsupported()
                override fun createWriteStream(path: String, options: KNodeFsWriteStreamOptions): KNodeWritable = unsupported()
                override fun watch(
                    filename: String,
                    options: KNodeFsWatchOptions,
                    listener: ((KNodeFsWatchEvent) -> Unit)?
                ): KNodeFsWatcher {
                    changeCallback = listener
                    return object : KNodeFsWatcher {
                        override val isDisposed: Boolean get() = watcherDisposed
                        override fun onChange(listener: (KNodeFsWatchEvent) -> Unit): KNodeDisposable = this
                        override fun onError(listener: (Throwable) -> Unit): KNodeDisposable {
                            errorCallback = listener
                            return object : KNodeDisposable {
                                override val isDisposed: Boolean get() = errorDispDisposed
                                override fun dispose() {
                                    errorDispDisposed = true
                                }
                            }
                        }
                        override fun onClose(listener: () -> Unit): KNodeDisposable = this
                        override fun ref(): KNodeFsWatcher = this
                        override fun unref(): KNodeFsWatcher = this
                        override fun close() { watcherDisposed = true }
                        override fun dispose() { watcherDisposed = true }
                    }
                }
            }

            try {
                KNodeModuleRegistry.registerInstance(KNodeModuleId.FS, fakeFs)
                val firstRunDone = CompletableDeferred<Unit>()
                val watchSuite2 = jestSuite("watch-suite-2") {
                    it("tracks runs") {
                        runCount++
                        expect(runCount).toBeGreaterThan(0)
                        if (runCount == 1) firstRunDone.complete(Unit)
                    }
                }
                JestSuiteRegistry.remove(watchSuite2)

                coroutineScope {
                    val job = launch(Dispatchers.Default) {
                        KJestCliMain.runWatchLoop(
                            KJestCliOptionsParser.parse(arrayOf("--watch", "--no-color", "--json")),
                            listOf(watchSuite2)
                        )
                    }
                    withTimeout(2_000L) { firstRunDone.await() }
                    delay(20L)
                    errorCallback?.invoke(IllegalStateException("watch-warn"))
                    changeCallback?.invoke(KNodeFsWatchEvent("change", "Spec.kt"))
                    changeCallback?.invoke(KNodeFsWatchEvent("change", "Spec.kt"))
                    val waitDeadline = 0
                    var attempts = waitDeadline
                    while (runCount < 2 && attempts < 100) {
                        delay(20L)
                        attempts++
                    }
                    expect(runCount).toBeGreaterThanOrEqual(2)
                    job.cancelAndJoin()
                }
                expect(watcherDisposed).toBe(true)
                expect(errorDispDisposed).toBe(true)
            } finally {
                if (prevFs != null) {
                    KNodeModuleRegistry.registerInstance(KNodeModuleId.FS, prevFs)
                } else {
                    KNodeModuleRegistry.clear()
                }
            }
        }
    }
}
