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
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeModuleSystemTest {
    private class InMemoryPathModule : KNodePathModule {
        override val sep: String = "/"
        override val delimiter: String = ":"
        override val posix: KNodePathModule get() = this
        override val win32: KNodePathModule get() = this

        override fun resolve(vararg paths: String): String = normalize(paths.joinToString("/"))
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

    private class InMemoryFsModule(
        private val files: Map<String, String>
    ) : KNodeFsModule {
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

        private fun unsupported(): Nothing = throw KNodeUnsupportedCapabilityException("in-memory-fs")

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

    @AfterTest
    fun tearDown() {
        KNodeModuleSystem.clearLoader()
        KNodeModuleRegistry.clear()
    }

    @Test
    fun builtinIntrospectionAndPackageResolutionWorkWithoutCycles() {
        assertTrue(KNodeModuleSystem.isBuiltin("fs"))
        assertTrue(KNodeModuleSystem.isBuiltin("node:stream/web"))
        assertFalse(KNodeModuleSystem.isBuiltin("left-pad"))
        assertTrue(KNodeModuleSystem.builtinModules.contains("fs"))
        assertTrue(KNodeModuleSystem.builtinModules.contains("stream/web"))

        val fs = InMemoryFsModule(
            mapOf(
                "/app/package.json" to """{"name":"my-app","imports":{"#utils":"./src/utils.js"}}""",
                "/app/src/index.js" to "module.exports = 1;",
                "/app/src/utils.js" to "module.exports = 2;",
                "/app/data.json" to """{"port":8080,"tags":["a","b"]}""",
                "/app/node_modules/pkg-a/package.json" to """{"name":"pkg-a","exports":{".":{"require":"./dist/cjs.js","import":"./dist/esm.mjs"},"./sub/*":"./dist/*.js"}}""",
                "/app/node_modules/pkg-a/dist/cjs.js" to "exports.cjs = true;",
                "/app/node_modules/pkg-a/dist/esm.mjs" to "export const esm = true;",
                "/app/node_modules/pkg-a/dist/helper.js" to "exports.h = 1;"
            )
        )
        val path = InMemoryPathModule()

        val foundPkg = KNodeModuleSystem.findPackageJSON("/app/src/index.js", fsProvider = { fs }, pathProvider = { path })
        assertEquals("/app/package.json", foundPkg)

        val require = KNodeModuleSystem.createRequireFunction("/app/src/index.js", fsProvider = { fs }, pathProvider = { path })
        assertEquals("/app/node_modules/pkg-a/dist/cjs.js", require.resolve("pkg-a"))
        assertEquals("/app/node_modules/pkg-a/dist/helper.js", require.resolve("pkg-a/sub/helper"))
        assertEquals("/app/src/utils.js", require.resolve("#utils"))
        assertEquals(
            "/app/node_modules/pkg-a/dist/esm.mjs",
            KNodeModuleSystem.resolve("pkg-a", "/app/src/index.js", isEsm = true, fsProvider = { fs }, pathProvider = { path })
        )

        val jsonData = require("../data.json") as Map<*, *>
        assertEquals(8080, jsonData["port"])

        val hookDisp = KNodeModuleSystem.registerHooks(
            KNodeModuleHooks(
                resolve = { spec, _ -> if (spec == "virtual:mod") "/virtual/mod.js" else null },
                load = { url -> if (url == "/virtual/mod.js") "42" else null }
            )
        )
        assertEquals("/virtual/mod.js", require.resolve("virtual:mod"))

        assertFailsWith<KNodeUnsupportedCapabilityException> {
            require("virtual:mod")
        }

        KNodeModuleSystem.registerLoader(object : KNodeModuleLoader {
            override fun loadModule(resolvedPath: String, sourceOverride: String?, requireFn: (String) -> Any?): Any? =
                "$resolvedPath:$sourceOverride"
        })
        assertEquals("/virtual/mod.js:42", require("virtual:mod"))
        hookDisp.dispose()

        KNodeModuleRegistry.registerProvider(KNodeModuleModuleProvider)
        assertSame(KNodeModuleSystem, KNode.module)
        assertSame(KNodeModuleSystem, KNode.require(KNodeModuleId.MODULE.specifier))
        assertSame(KNodeModuleSystem, require("node:module"))
    }
}
