package com.nexustools.knode.modules.module

import com.nexustools.knode.KNode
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
import com.nexustools.knode.model.KNodeFsDirent
import com.nexustools.knode.model.KNodeFsMkdirOptions
import com.nexustools.knode.model.KNodeFsReadStreamOptions
import com.nexustools.knode.model.KNodeFsReaddirOptions
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.model.KNodeFsStats
import com.nexustools.knode.model.KNodeFsWatchEvent
import com.nexustools.knode.model.KNodeFsWatchOptions
import com.nexustools.knode.model.KNodeFsWriteStreamOptions
import com.nexustools.knode.model.KNodeModuleHooks
import com.nexustools.knode.model.KNodeParsedPath
import com.nexustools.knode.promise.KNodePromise
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ModuleExtendedTest {
    private class MemPath : KNodePathModule {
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

    private class MemFs(private val files: Map<String, String>) : KNodeFsModule {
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
        private fun unsupported(): Nothing = throw KNodeUnsupportedCapabilityException("mem-fs")
        override fun existsSync(path: String): Boolean = files.containsKey(path) || dirs.contains(path)
        override fun statSync(path: String): KNodeFsStats = KNodeFsStats(isFile = files.containsKey(path), isDirectory = dirs.contains(path))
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

    @AfterTest
    fun tearDown() {
        KNodeModuleSystem.clearLoader()
    }

    @Test
    fun jsonParserCoversAllTypesEscapesAndSyntaxErrors() {
        val parsed = ModuleJsonParser.parseObject(
            """
            {
              "emptyObj": {},
              "emptyArr": [],
              "str": "a\b\f\n\r\t\"\\\/\u0041",
              "int": -42,
              "long": 9000000000,
              "float": 1.25e-2,
              "negExp": -2E+3,
              "bools": [true, false, null]
            }
            """.trimIndent()
        )
        assertEquals(emptyMap<String, Any?>(), parsed["emptyObj"])
        assertEquals(emptyList<Any?>(), parsed["emptyArr"])
        assertEquals("a\b\u000C\n\r\t\"\\/A", parsed["str"])
        assertEquals(-42, parsed["int"])
        assertEquals(9000000000L, parsed["long"])
        assertEquals(0.0125, parsed["float"])
        assertEquals(-2000.0, parsed["negExp"])
        assertEquals(listOf(true, false, null), parsed["bools"])

        val invalidSamples = listOf(
            "",
            "{} trailing",
            "{badKey: 1}",
            "{\"k\" 1}",
            "{\"k\": 1",
            "{\"k\": 1 x}",
            "[1 2]",
            "[1",
            "\"unterminated",
            "\"\\q\"",
            "\"\\u12\"",
            "\"\\uZZZZ\"",
            "\"\n\"",
            "tru",
            "1.2.3",
            "@"
        )
        for (bad in invalidSamples) {
            assertEquals(
                "ERR_INVALID_PACKAGE_CONFIG",
                assertFailsWith<KNodeException> { ModuleJsonParser.parse(bad) }.code,
                "Expected error for '$bad'"
            )
        }
        assertEquals(
            "ERR_INVALID_PACKAGE_CONFIG",
            assertFailsWith<KNodeException> { ModuleJsonParser.parseObject("[1, 2]") }.code
        )
    }

    @Test
    fun moduleResolverAndRequireFunctionCoverExportsImportsSelfRefFileUrlsAndCaching() {
        val fs = MemFs(
            mapOf(
                "/repo/package.json" to """
                    {
                      "name": "self-pkg",
                      "exports": {
                        ".": "./lib/entry.js",
                        "./only-import": {"import": "./lib/esm.mjs"}
                      },
                      "imports": {
                        "#internal/*": [{"node": "./src/*.js"}, "./fallback/*.js"]
                      }
                    }
                """.trimIndent(),
                "/repo/lib/entry.js" to "exports.self = true;",
                "/repo/lib/esm.mjs" to "export const x = 1;",
                "/repo/src/helper.js" to "exports.h = 1;",
                "/repo/nested/sub/app.js" to "require('self-pkg');",
                "/repo/node_modules/string-export/package.json" to """{"name":"string-export","exports":"./main.js"}""",
                "/repo/node_modules/string-export/main.js" to "exports.ok = 1;",
                "/repo/node_modules/main-pkg/package.json" to """{"name":"main-pkg","main":"./dist"}""",
                "/repo/node_modules/main-pkg/dist/index.js" to "exports.idx = 1;",
                "/repo/node_modules/no-pkg/index.js" to "exports.raw = 1;",
                "/repo/node_modules/single-file.js" to "exports.sf = 1;",
                "/repo/node_modules/@scope/scoped/package.json" to """{"name":"@scope/scoped","exports":{"./*":"./out/*.cjs"}}""",
                "/repo/node_modules/@scope/scoped/out/feat.cjs" to "exports.f = 1;",
                "/repo/cfg.json" to """{"k":"v"}"""
            )
        )
        val path = MemPath()
        val resolver = ModuleResolver(fsProvider = { fs }, pathProvider = { path })

        // Self-reference + #imports array + wildcard + file:// URL
        assertEquals("/repo/lib/entry.js", resolver.resolve("self-pkg", "/repo/nested/sub/app.js"))
        assertEquals("/repo/src/helper.js", resolver.resolve("#internal/helper", "/repo/nested/sub/app.js"))
        assertEquals("/repo/lib/entry.js", resolver.resolve("file://localhost/repo/lib/entry.js", "/repo/nested/sub/app.js"))

        // String exports, main directory fallback, no package.json dir, direct file in node_modules, scoped wildcard
        assertEquals("/repo/node_modules/string-export/main.js", resolver.resolve("string-export", "/repo/nested/sub/app.js"))
        assertEquals("/repo/node_modules/main-pkg/dist/index.js", resolver.resolve("main-pkg", "/repo/nested/sub/app.js"))
        assertEquals("/repo/node_modules/no-pkg/index.js", resolver.resolve("no-pkg", "/repo/nested/sub/app.js"))
        assertEquals("/repo/node_modules/single-file.js", resolver.resolve("single-file", "/repo/nested/sub/app.js"))
        assertEquals("/repo/node_modules/@scope/scoped/out/feat.cjs", resolver.resolve("@scope/scoped/feat", "/repo/nested/sub/app.js"))

        // Unexported subpath -> ERR_PACKAGE_PATH_NOT_EXPORTED
        assertEquals(
            "ERR_PACKAGE_PATH_NOT_EXPORTED",
            assertFailsWith<KNodeException> {
                resolver.resolve("self-pkg/only-import", "/repo/nested/sub/app.js", isEsm = false)
            }.code
        )
        assertEquals("/repo/lib/esm.mjs", resolver.resolve("self-pkg/only-import", "/repo/nested/sub/app.js", isEsm = true))

        // Missing module & missing #import -> ERR_MODULE_NOT_FOUND
        assertEquals(
            "ERR_MODULE_NOT_FOUND",
            assertFailsWith<KNodeException> { resolver.resolve("nonexistent-pkg", "/repo/nested/sub/app.js") }.code
        )
        assertEquals(
            "ERR_MODULE_NOT_FOUND",
            assertFailsWith<KNodeException> { resolver.resolve("#missing", "/repo/nested/sub/app.js") }.code
        )
        assertNull(resolver.findPackageJSON("/"))

        // RequireFunction caching & findPackageJSON & load hook
        val req = RequireFunction("/repo/nested/sub/app.js", resolver, fsProvider = { fs }, pathProvider = { path })
        assertEquals("/repo/package.json", req.findPackageJSON())
        val firstJson = req("/repo/cfg.json")
        val secondJson = req("/repo/cfg.json")
        assertSame(firstJson, secondJson)

        var loadCalls = 0
        KNodeModuleSystem.registerLoader(object : KNodeModuleLoader {
            override fun loadModule(resolvedPath: String, sourceOverride: String?, requireFn: (String) -> Any?): Any? {
                loadCalls++
                return if (resolvedPath == "/repo/lib/entry.js") {
                    requireFn("string-export")
                } else {
                    resolvedPath
                }
            }
        })
        assertEquals("/repo/node_modules/string-export/main.js", req("self-pkg"))
        assertEquals(2, loadCalls)
        assertEquals("/repo/node_modules/string-export/main.js", req("self-pkg"))
        assertEquals(2, loadCalls) // cached on second call

        val hookDisp = KNodeModuleSystem.registerHooks(KNodeModuleHooks())
        hookDisp.dispose()
        assertFalse(KNodeModuleSystem.isBuiltin("not-a-builtin"))
    }
}
