package com.nexustools.knode.runtime

import com.nexustools.knode.KNode
import com.nexustools.knode.api.KNodeCryptoCipher
import com.nexustools.knode.api.KNodeCryptoDecipher
import com.nexustools.knode.api.KNodeCryptoHash
import com.nexustools.knode.api.KNodeCryptoHmac
import com.nexustools.knode.api.KNodeCryptoModule
import com.nexustools.knode.api.KNodeFsFileHandle
import com.nexustools.knode.api.KNodeFsModule
import com.nexustools.knode.api.KNodeFsWatcher
import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.model.KNodeFsDirent
import com.nexustools.knode.model.KNodeFsMkdirOptions
import com.nexustools.knode.model.KNodeFsReadStreamOptions
import com.nexustools.knode.model.KNodeFsReaddirOptions
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.model.KNodeFsStats
import com.nexustools.knode.model.KNodeFsWatchEvent
import com.nexustools.knode.model.KNodeFsWatchOptions
import com.nexustools.knode.model.KNodeFsWriteStreamOptions
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeParsedPath
import com.nexustools.knode.model.KNodeScryptOptions
import com.nexustools.knode.promise.KNodePromise

private class StubPathModule : KNodePathModule {
    override val sep: String = "/"
    override val delimiter: String = ":"
    override val posix: KNodePathModule get() = this
    override val win32: KNodePathModule get() = this
    override fun resolve(vararg paths: String): String = paths.joinToString("/")
    override fun normalize(path: String): String = path
    override fun isAbsolute(path: String): Boolean = path.startsWith("/")
    override fun join(vararg paths: String): String = paths.joinToString("/")
    override fun relative(from: String, to: String): String = to
    override fun toNamespacedPath(path: String): String = path
    override fun dirname(path: String): String = path.substringBeforeLast('/', "")
    override fun basename(path: String, suffix: String?): String = path.substringAfterLast('/')
    override fun extname(path: String): String = ""
    override fun parse(path: String): KNodeParsedPath = KNodeParsedPath(base = basename(path))
    override fun format(pathObject: KNodeParsedPath): String = pathObject.base
    override fun matchesGlob(path: String, pattern: String): Boolean = path == pattern
}

private class StubFsModule : KNodeFsModule {
    private fun unimplemented(): Nothing = throw KNodeUnsupportedCapabilityException("stub")
    override fun readFile(path: String): KNodePromise<KNodeBuffer> = unimplemented()
    override fun readTextFile(path: String, encoding: KNodeBufferEncoding): KNodePromise<String> = unimplemented()
    override fun readFileSync(path: String): KNodeBuffer = unimplemented()
    override fun readTextFileSync(path: String, encoding: KNodeBufferEncoding): String = unimplemented()
    override fun writeFile(path: String, data: KNodeBuffer, mode: Int): KNodePromise<Unit> = unimplemented()
    override fun writeTextFile(path: String, data: String, encoding: KNodeBufferEncoding, mode: Int): KNodePromise<Unit> = unimplemented()
    override fun writeFileSync(path: String, data: KNodeBuffer, mode: Int) = unimplemented()
    override fun writeTextFileSync(path: String, data: String, encoding: KNodeBufferEncoding, mode: Int) = unimplemented()
    override fun appendFile(path: String, data: KNodeBuffer): KNodePromise<Unit> = unimplemented()
    override fun appendFileSync(path: String, data: KNodeBuffer) = unimplemented()
    override fun existsSync(path: String): Boolean = unimplemented()
    override fun access(path: String, mode: Int): KNodePromise<Unit> = unimplemented()
    override fun accessSync(path: String, mode: Int) = unimplemented()
    override fun stat(path: String): KNodePromise<KNodeFsStats> = unimplemented()
    override fun statSync(path: String): KNodeFsStats = unimplemented()
    override fun lstat(path: String): KNodePromise<KNodeFsStats> = unimplemented()
    override fun lstatSync(path: String): KNodeFsStats = unimplemented()
    override fun mkdir(path: String, options: KNodeFsMkdirOptions): KNodePromise<String?> = unimplemented()
    override fun mkdirSync(path: String, options: KNodeFsMkdirOptions): String? = unimplemented()
    override fun readdir(path: String, options: KNodeFsReaddirOptions): KNodePromise<List<String>> = unimplemented()
    override fun readdirSync(path: String, options: KNodeFsReaddirOptions): List<String> = unimplemented()
    override fun readdirWithFileTypes(path: String, options: KNodeFsReaddirOptions): KNodePromise<List<KNodeFsDirent>> = unimplemented()
    override fun readdirWithFileTypesSync(path: String, options: KNodeFsReaddirOptions): List<KNodeFsDirent> = unimplemented()
    override fun unlink(path: String): KNodePromise<Unit> = unimplemented()
    override fun unlinkSync(path: String) = unimplemented()
    override fun rmdir(path: String): KNodePromise<Unit> = unimplemented()
    override fun rmdirSync(path: String) = unimplemented()
    override fun rm(path: String, options: KNodeFsRmOptions): KNodePromise<Unit> = unimplemented()
    override fun rmSync(path: String, options: KNodeFsRmOptions) = unimplemented()
    override fun rename(oldPath: String, newPath: String): KNodePromise<Unit> = unimplemented()
    override fun renameSync(oldPath: String, newPath: String) = unimplemented()
    override fun copyFile(src: String, dest: String, mode: Int): KNodePromise<Unit> = unimplemented()
    override fun copyFileSync(src: String, dest: String, mode: Int) = unimplemented()
    override fun symlink(target: String, path: String, type: String?): KNodePromise<Unit> = unimplemented()
    override fun symlinkSync(target: String, path: String, type: String?) = unimplemented()
    override fun readlink(path: String): KNodePromise<String> = unimplemented()
    override fun readlinkSync(path: String): String = unimplemented()
    override fun realpath(path: String): KNodePromise<String> = unimplemented()
    override fun realpathSync(path: String): String = unimplemented()
    override fun chmod(path: String, mode: Int): KNodePromise<Unit> = unimplemented()
    override fun chmodSync(path: String, mode: Int) = unimplemented()
    override fun chown(path: String, uid: Int, gid: Int): KNodePromise<Unit> = unimplemented()
    override fun chownSync(path: String, uid: Int, gid: Int) = unimplemented()
    override fun truncate(path: String, length: Long): KNodePromise<Unit> = unimplemented()
    override fun truncateSync(path: String, length: Long) = unimplemented()
    override fun mkdtemp(prefix: String): KNodePromise<String> = unimplemented()
    override fun mkdtempSync(prefix: String): String = unimplemented()
    override fun open(path: String, flags: String, mode: Int): KNodePromise<KNodeFsFileHandle> = unimplemented()
    override fun openSync(path: String, flags: String, mode: Int): Int = unimplemented()
    override fun closeSync(fd: Int) = unimplemented()
    override fun readSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int = unimplemented()
    override fun writeSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int = unimplemented()
    override fun createReadStream(path: String, options: KNodeFsReadStreamOptions): KNodeReadable = unimplemented()
    override fun createWriteStream(path: String, options: KNodeFsWriteStreamOptions): KNodeWritable = unimplemented()
    override fun watch(filename: String, options: KNodeFsWatchOptions, listener: ((KNodeFsWatchEvent) -> Unit)?): KNodeFsWatcher = unimplemented()
}

private class StubCryptoModule : KNodeCryptoModule {
    private fun unimplemented(): Nothing = throw KNodeUnsupportedCapabilityException("stub")
    override fun getHashes(): List<String> = emptyList()
    override fun getCiphers(): List<String> = emptyList()
    override fun createHash(algorithm: String): KNodeCryptoHash = unimplemented()
    override fun createHmac(algorithm: String, key: KNodeBuffer): KNodeCryptoHmac = unimplemented()
    override fun createCipheriv(algorithm: String, key: KNodeBuffer, iv: KNodeBuffer, authTagLength: Int?): KNodeCryptoCipher = unimplemented()
    override fun createDecipheriv(algorithm: String, key: KNodeBuffer, iv: KNodeBuffer, authTagLength: Int?): KNodeCryptoDecipher = unimplemented()
    override fun randomBytes(size: Int): KNodeBuffer = unimplemented()
    override fun randomBytesAsync(size: Int): KNodePromise<KNodeBuffer> = unimplemented()
    override fun randomInt(min: Int, max: Int): Int = unimplemented()
    override fun randomUUID(): String = unimplemented()
    override fun pbkdf2(password: KNodeBuffer, salt: KNodeBuffer, iterations: Int, keylen: Int, digest: String): KNodePromise<KNodeBuffer> = unimplemented()
    override fun pbkdf2Sync(password: KNodeBuffer, salt: KNodeBuffer, iterations: Int, keylen: Int, digest: String): KNodeBuffer = unimplemented()
    override fun scrypt(password: KNodeBuffer, salt: KNodeBuffer, keylen: Int, options: KNodeScryptOptions): KNodePromise<KNodeBuffer> = unimplemented()
    override fun scryptSync(password: KNodeBuffer, salt: KNodeBuffer, keylen: Int, options: KNodeScryptOptions): KNodeBuffer = unimplemented()
    override fun hkdf(digest: String, ikm: KNodeBuffer, salt: KNodeBuffer, info: KNodeBuffer, keylen: Int): KNodePromise<KNodeBuffer> = unimplemented()
    override fun hkdfSync(digest: String, ikm: KNodeBuffer, salt: KNodeBuffer, info: KNodeBuffer, keylen: Int): KNodeBuffer = unimplemented()
    override fun timingSafeEqual(a: KNodeBuffer, b: KNodeBuffer): Boolean = unimplemented()
    override fun sign(algorithm: String?, data: KNodeBuffer, privateKeyPem: String): KNodeBuffer = unimplemented()
    override fun verify(algorithm: String?, data: KNodeBuffer, publicKeyPem: String, signature: KNodeBuffer): Boolean = unimplemented()
    override fun generateKeyPair(type: String, options: KNodeKeyPairOptions): KNodePromise<KNodeCryptoKeyPair> = unimplemented()
}

@JestSuite("KNodeModuleRegistry")
val knodeModuleRegistrySuite = jestSuite("KNodeModuleRegistry") {
    describe("KNodeModuleRegistry") {
        afterEach {
            KNodeModuleRegistry.clear()
        }

        it("accessingPathLeavesFsAndCryptoUnloaded") {
            KNodeModuleRegistry.clear()
            var pathCreates = 0
            var fsCreates = 0
            var cryptoCreates = 0

            KNodeModuleRegistry.registerFactory(KNodeModuleId.PATH) {
                pathCreates++
                StubPathModule()
            }
            KNodeModuleRegistry.registerFactory(KNodeModuleId.FS) {
                fsCreates++
                StubFsModule()
            }
            KNodeModuleRegistry.registerFactory(KNodeModuleId.CRYPTO) {
                cryptoCreates++
                StubCryptoModule()
            }

            expect(KNode.isModuleLoaded(KNodeModuleId.PATH)).toBe(false)
            expect(KNode.isModuleLoaded(KNodeModuleId.FS)).toBe(false)
            expect(KNode.isModuleLoaded(KNodeModuleId.CRYPTO)).toBe(false)

            val pathMod = KNode.path
            expect(pathMod.join("a", "b")).toBe("a/b")
            expect(KNode.require("node:path")).toBe(pathMod)
            expect(KNode.getBuiltinModule("path")).toBe(pathMod)

            expect(pathCreates).toBe(1)
            expect(fsCreates).toBe(0)
            expect(cryptoCreates).toBe(0)

            expect(KNode.isModuleLoaded(KNodeModuleId.PATH)).toBe(true)
            expect(KNode.pathSlot.isLoaded).toBe(true)
            expect(KNode.isModuleLoaded(KNodeModuleId.FS)).toBe(false)
            expect(KNode.fsSlot.isLoaded).toBe(false)
            expect(KNode.isModuleLoaded(KNodeModuleId.CRYPTO)).toBe(false)
            expect(KNode.cryptoSlot.isLoaded).toBe(false)
        }

        it("unenabledModuleFailsFastAndAll35ModuleIdsResolve") {
            KNodeModuleRegistry.clear()
            expect(KNodeModuleId.entries.size).toBe(35)
            for (id in KNodeModuleId.entries) {
                expect(KNodeModuleId.fromSpecifier(id.moduleName)).toBe(id)
                expect(KNodeModuleId.fromSpecifier(id.specifier)).toBe(id)
            }

            var error: KNodeModuleNotEnabledException? = null
            try {
                KNode.require("node:dns")
            } catch (err: KNodeModuleNotEnabledException) {
                error = err
            }
            expect(error).toBeNotNull()
            expect(error!!.moduleId).toBe(KNodeModuleId.DNS)
            expect(KNode.getBuiltinModule("node:dns")).toBeNull()
        }
    }
}
