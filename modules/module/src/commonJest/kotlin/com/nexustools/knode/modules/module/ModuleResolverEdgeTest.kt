package com.nexustools.knode.modules.module

import com.nexustools.knode.api.KNodeFsFileHandle
import com.nexustools.knode.api.KNodeFsModule
import com.nexustools.knode.api.KNodeFsWatcher
import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeFsDirent
import com.nexustools.knode.model.KNodeFsMkdirOptions
import com.nexustools.knode.model.KNodeFsReadStreamOptions
import com.nexustools.knode.model.KNodeFsReaddirOptions
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.model.KNodeFsStats
import com.nexustools.knode.model.KNodeFsWatchEvent
import com.nexustools.knode.model.KNodeFsWatchOptions
import com.nexustools.knode.model.KNodeFsWriteStreamOptions
import com.nexustools.knode.model.KNodeParsedPath
import com.nexustools.knode.promise.KNodePromise

private class ResolverTestPath : KNodePathModule {
    override val sep: String = "/"
    override val delimiter: String = ":"
    override val posix: KNodePathModule get() = this
    override val win32: KNodePathModule get() = this

    override fun resolve(vararg paths: String): String = normalize(paths.filter { it.isNotEmpty() }.joinToString("/"))
    override fun normalize(path: String): String {
        val isAbs = path.startsWith("/")
        val parts = mutableListOf<String>()
        for (p in path.split('/')) {
            when (p) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts.add(p)
            }
        }
        val joined = parts.joinToString("/")
        return if (isAbs) "/$joined" else joined.ifEmpty { "." }
    }
    override fun isAbsolute(path: String): Boolean = path.startsWith("/")
    override fun join(vararg paths: String): String = normalize(paths.filter { it.isNotEmpty() }.joinToString("/"))
    override fun relative(from: String, to: String): String = to
    override fun toNamespacedPath(path: String): String = path
    override fun dirname(path: String): String {
        val norm = normalize(path)
        val idx = norm.lastIndexOf('/')
        return when {
            idx < 0 -> "."
            idx == 0 -> "/"
            else -> norm.substring(0, idx)
        }
    }
    override fun basename(path: String, suffix: String?): String = path.substringAfterLast('/')
    override fun extname(path: String): String = ""
    override fun parse(path: String): KNodeParsedPath = KNodeParsedPath(base = basename(path))
    override fun format(pathObject: KNodeParsedPath): String = pathObject.base
    override fun matchesGlob(path: String, pattern: String): Boolean = path == pattern
}

private class ResolverTestFs(private val files: Map<String, String>) : KNodeFsModule {
    private val dirs: Set<String> = buildSet {
        add("/")
        for (file in files.keys) {
            var cur = file.substringBeforeLast('/', "")
            while (cur.isNotEmpty()) {
                add(cur)
                cur = cur.substringBeforeLast('/', "")
            }
        }
    }
    private fun unsupported(): Nothing = throw KNodeUnsupportedCapabilityException("test-fs")
    override fun existsSync(path: String): Boolean = files.containsKey(path) || dirs.contains(path)
    override fun statSync(path: String): KNodeFsStats = KNodeFsStats(
        isFile = files.containsKey(path),
        isDirectory = dirs.contains(path)
    )
    override fun readTextFileSync(path: String, encoding: KNodeBufferEncoding): String =
        files[path] ?: throw KNodeException("ENOENT: $path", code = "ENOENT")
    override fun readFile(path: String): KNodePromise<KNodeBuffer> = unsupported()
    override fun readTextFile(path: String, encoding: KNodeBufferEncoding): KNodePromise<String> = unsupported()
    override fun readFileSync(path: String): KNodeBuffer = unsupported()
    override fun writeFile(path: String, data: KNodeBuffer, mode: Int): KNodePromise<Unit> = unsupported()
    override fun writeTextFile(path: String, data: String, encoding: KNodeBufferEncoding, mode: Int): KNodePromise<Unit> = unsupported()
    override fun writeFileSync(path: String, data: KNodeBuffer, mode: Int) = unsupported()
    override fun writeTextFileSync(path: String, data: String, encoding: KNodeBufferEncoding, mode: Int) = unsupported()
    override fun appendFile(path: String, data: KNodeBuffer): KNodePromise<Unit> = unsupported()
    override fun appendFileSync(path: String, data: KNodeBuffer) = unsupported()
    override fun access(path: String, mode: Int): KNodePromise<Unit> = unsupported()
    override fun accessSync(path: String, mode: Int) = unsupported()
    override fun stat(path: String): KNodePromise<KNodeFsStats> = unsupported()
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
    override fun watch(filename: String, options: KNodeFsWatchOptions, listener: ((KNodeFsWatchEvent) -> Unit)?): KNodeFsWatcher = unsupported()
}

@JestSuite("ModuleResolverEdge")
val moduleResolverEdgeSuite = jestSuite("ModuleResolverEdge") {
    describe("ModuleResolver and ModuleJsonParser deep edge cases") {
        it("resolves imports, self-references, wildcard/conditional exports, file:// URLs, and node_modules") {
            val fs = ResolverTestFs(
                mapOf(
                    "/app/package.json" to """
                        {
                          "name": "my-app",
                          "imports": {
                            "#internal/*": { "import": "./src/*.mjs", "default": "./src/*.js" }
                          },
                          "exports": {
                            ".": [null, { "require": "./dist/index.cjs", "import": "./dist/index.mjs" }],
                            "./sub/*": "./dist/sub/*.js"
                          }
                        }
                    """.trimIndent(),
                    "/app/src/util.js" to "module.exports = {}",
                    "/app/src/util.mjs" to "export default {}",
                    "/app/dist/index.cjs" to "module.exports = 1",
                    "/app/dist/index.mjs" to "export default 1",
                    "/app/dist/sub/math.js" to "module.exports = 2",
                    "/app/sub/index.js" to "module.exports = 3",
                    "/app/node_modules/@scope/pkg/package.json" to """{"main":"./lib"}""",
                    "/app/node_modules/@scope/pkg/lib/index.js" to "module.exports = 4",
                    "/app/node_modules/bare-pkg/other.js" to "module.exports = 5",
                    "/app/node_modules/single-file.js" to "module.exports = 6"
                )
            )
            val resolver = ModuleResolver(fsProvider = { fs }, pathProvider = { ResolverTestPath() })

            expect(resolver.resolve("node:fs", "/app/src/util.js")).toBe("node:fs")
            expect(resolver.findPackageJSON("", base = "")).toBeNull()
            expect(resolver.resolve("file://localhost/app/src/util.js", "/app/index.js")).toBe("/app/src/util.js")
            expect(resolver.resolve("#internal/util", "/app/src/util.js", isEsm = false)).toBe("/app/src/util.js")
            expect(resolver.resolve("#internal/util", "/app/src/util.js", isEsm = true)).toBe("/app/src/util.mjs")

            // Self-reference + wildcard exports + not-exported error
            expect(resolver.resolve("my-app", "/app/src/util.js", isEsm = false)).toBe("/app/dist/index.cjs")
            expect(resolver.resolve("my-app", "/app/src/util.js", isEsm = true)).toBe("/app/dist/index.mjs")
            expect(resolver.resolve("my-app/sub/math", "/app/src/util.js")).toBe("/app/dist/sub/math.js")
            expect { resolver.resolve("my-app/private", "/app/src/util.js") }.toThrow(KNodeException::class)

            // Scoped node_modules directory + bare node_modules without package.json + single file package
            expect(resolver.resolve("@scope/pkg", "/app/src/util.js")).toBe("/app/node_modules/@scope/pkg/lib/index.js")
            expect(resolver.resolve("bare-pkg/other", "/app/src/util.js")).toBe("/app/node_modules/bare-pkg/other.js")
            expect(resolver.resolve("single-file", "/app/src/util.js")).toBe("/app/node_modules/single-file.js")
            expect(resolver.resolve("./sub", "/app/index.js", isEsm = false)).toBe("/app/sub/index.js")
            expect(resolver.resolve("./src/util.mjs", "/app/index.js", isEsm = true)).toBe("/app/src/util.mjs")
            expect(resolver.resolve("@scope/pkg/lib/index.js", "/app/src/util.js", isEsm = true))
                .toBe("/app/node_modules/@scope/pkg/lib/index.js")
            expect { resolver.resolve("./src/util", "/app/index.js", isEsm = true) }.toThrow(KNodeException::class)
            expect { resolver.resolve("missing-pkg", "/app/src/util.js") }.toThrow(KNodeException::class)
            expect { resolver.resolve("file:///missing.js", "/app/src/util.js") }.toThrow(KNodeException::class)
            expect { resolver.resolve("#missing", "/app/src/util.js") }.toThrow(KNodeException::class)

            // Conditional exports string target, array fallback, and self-ref fallback without exports
            val fs2 = ResolverTestFs(
                mapOf(
                    "/lib/package.json" to """{"name":"str-pkg","exports":"./entry.js","imports":{"#only":"./imp.js"}}""",
                    "/lib/entry.js" to "module.exports = 1",
                    "/lib/imp.js" to "module.exports = 2",
                    "/lib/node_modules/main-only/package.json" to """{"main":"./main"}""",
                    "/lib/node_modules/main-only/main.js" to "module.exports = 3",
                    "/lib/node_modules/idx-only/index.mjs" to "export default 4",
                    "/plain/package.json" to """{"name":"no-exports"}""",
                    "/plain/index.js" to "module.exports = 5"
                )
            )
            val r2 = ModuleResolver(fsProvider = { fs2 }, pathProvider = { ResolverTestPath() })
            expect(r2.resolve("str-pkg", "/lib/caller.js")).toBe("/lib/entry.js")
            expect(r2.resolve("#only", "/lib/caller.js")).toBe("/lib/imp.js")
            expect(r2.resolve("main-only", "/lib/caller.js")).toBe("/lib/node_modules/main-only/main.js")
            expect(r2.resolve("idx-only", "/lib/caller.js", isEsm = true)).toBe("/lib/node_modules/idx-only/index.mjs")
            expect(r2.resolve("no-exports", "/plain/caller.js")).toBe("/plain/index.js")
            expect(r2.findPackageJSON("/lib/entry.js")).toBe("/lib/package.json")
            expect { r2.resolve("str-pkg/other", "/lib/caller.js") }.toThrow(KNodeException::class)
        }

        it("parses JSON escapes, numbers, empty containers, and rejects malformed package.json") {
            val parsed = ModuleJsonParser.parseObject(
                """{"emptyObj":{},"emptyArr":[],"neg":-1.5e+2,"long":9000000000,"esc":"\"\\\/\b\f\n\r\t\u0041","b":true,"f":false,"n":null}"""
            )
            expect(parsed["emptyObj"]).toEqual(emptyMap<String, Any?>())
            expect(parsed["emptyArr"]).toEqual(emptyList<Any?>())
            expect(parsed["neg"]).toBe(-150.0)
            expect(parsed["long"]).toBe(9_000_000_000L)
            expect(parsed["esc"]).toBe("\"\\/\b\u000C\n\r\tA")
            expect(parsed["b"]).toBe(true)
            expect(parsed["f"]).toBe(false)
            expect(parsed["n"]).toBeNull()

            val badInputs = listOf(
                "",
                "{} extra",
                "[]",
                "{1:2}",
                "{\"a\" 1}",
                "{\"a\":1",
                "{\"a\":1;",
                "[1",
                "[1;",
                "\"\\q\"",
                "\"\\u12\"",
                "\"\\uZZZZ\"",
                "\"a\nb\"",
                "\"unterminated",
                "tru",
                "-"
            )
            for (bad in badInputs) {
                if (bad == "[]") {
                    expect { ModuleJsonParser.parseObject(bad) }.toThrow(KNodeException::class)
                } else {
                    expect { ModuleJsonParser.parse(bad) }.toThrow(KNodeException::class)
                }
            }
        }
    }
}
