@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.JsName

// ── Shared Emitter / Abort / Stream / Socket / HTTP / Process / ChildProcess ──

internal external interface NodeEventEmitterExternal : JsAny {
    fun on(event: String, listener: JsAny): JsAny
    fun off(event: String, listener: JsAny): JsAny
}

internal external interface NodeAbortControllerExternal : JsAny {
    val signal: JsAny
    fun abort()
    fun abort(reason: JsAny)
}

internal external interface NodePipeOptionsExternal : JsAny {
    var end: Boolean
}

internal external interface NodeStreamExternal : NodeEventEmitterExternal {
    val readable: JsAny?
    val readableEnded: Boolean
    val readableLength: Int
    val writable: JsAny?
    val writableFinished: Boolean
    val writableNeedDrain: Boolean
    val writableHighWaterMark: JsAny?
    val bytesRead: JsAny?
    val bytesWritten: JsAny?
    val destroyed: Boolean
    val allowHalfOpen: JsAny?

    fun isPaused(): Boolean
    fun read(size: Int): JsAny?
    fun pause(): JsAny
    fun resume(): JsAny
    fun unshift(chunk: JsAny)
    fun pipe(destination: JsAny, options: NodePipeOptionsExternal): JsAny
    fun write(chunk: JsAny): Boolean
    fun write(chunk: JsAny, cb: JsAny): Boolean
    fun end()
    fun end(cb: JsAny)
    fun end(chunk: JsAny, cb: JsAny)
    fun destroy()
    fun destroy(error: JsAny)
}

internal external interface NodeNetSocketExternal : NodeStreamExternal {
    val localAddress: String?
    val localPort: JsAny?
    val remoteAddress: String?
    val remotePort: JsAny?
    val remoteFamily: String?
    val connecting: Boolean

    fun connect(options: JsAny): JsAny
    fun connect(options: JsAny, listener: JsAny): JsAny
    fun address(): JsAny?
    fun setTimeout(msecs: Double): JsAny
    fun setTimeout(msecs: Double, callback: JsAny): JsAny
    fun setNoDelay(noDelay: Boolean): JsAny
    fun setKeepAlive(enable: Boolean, initialDelay: Double): JsAny
    fun ref(): JsAny
    fun unref(): JsAny
}

internal external interface NodeTlsCipherExternal : JsAny {
    val name: String?
}

internal external interface NodeTlsPeerCertExternal : JsAny {
    val subject: JsAny?
    val issuer: JsAny?
    @JsName("valid_from")
    val validFrom: String?
    @JsName("valid_to")
    val validTo: String?
    val fingerprint256: String?
    val serialNumber: String?
    val subjectaltname: String?
    val raw: JsAny?
}

internal external interface NodeTlsSocketExternal : NodeNetSocketExternal {
    val encrypted: JsAny?
    val authorized: Boolean
    val authorizationError: String?
    val alpnProtocol: String?

    fun getPeerCertificate(detailed: Boolean): NodeTlsPeerCertExternal?
    fun getProtocol(): String?
    fun getCipher(): NodeTlsCipherExternal?
}

internal external interface NodeNetServerExternal : NodeEventEmitterExternal {
    val listening: Boolean
    var maxConnections: JsAny?

    fun listen(options: JsAny)
    fun listen(options: JsAny, listener: JsAny)
    fun close()
    fun close(cb: JsAny)
    fun address(): JsAny?
    fun getConnections(cb: JsAny)
    fun ref(): JsAny
    fun unref(): JsAny
}

internal external interface NodeSocketAddressExternal : JsAny {
    val address: String?
    val family: String?
    val port: JsAny?
}

internal external interface NodeHttpIncomingMessageExternal : NodeStreamExternal {
    val httpVersion: String?
    val headers: JsAny?
    val rawHeaders: JsAny?
    val method: String?
    val url: String?
    val statusCode: JsAny?
    val statusMessage: String?
    val complete: Boolean
}

internal external interface NodeHttpServerResponseExternal : NodeStreamExternal {
    var statusCode: Int
    var statusMessage: String
    val headersSent: Boolean

    fun setHeader(name: String, value: String)
    fun getHeader(name: String): JsAny?
    fun removeHeader(name: String)
    fun writeHead(statusCode: Int, headers: JsAny)
    fun writeHead(statusCode: Int, statusMessage: String, headers: JsAny)
}

internal external interface NodeHttpClientRequestExternal : NodeStreamExternal {
    fun setHeader(name: String, value: String)
    fun getHeader(name: String): JsAny?
    fun removeHeader(name: String)
    fun setTimeout(msecs: Double)
    fun setTimeout(msecs: Double, callback: JsAny)
}

internal external interface NodeHttpServerExternal : NodeEventEmitterExternal {
    val listening: Boolean

    fun listen(options: JsAny)
    fun listen(options: JsAny, listener: JsAny)
    fun close()
    fun close(cb: JsAny)
    fun address(): JsAny?
}

internal external interface NodeChildProcessExternal : NodeEventEmitterExternal {
    val pid: JsAny?
    val stdin: NodeStreamExternal?
    val stdout: NodeStreamExternal?
    val stderr: NodeStreamExternal?
    val killed: Boolean
    val exitCode: JsAny?
    val signalCode: String?
    val connected: Boolean

    fun kill(signal: String): Boolean
    fun send(message: JsAny?): Boolean
    fun disconnect()
    fun ref()
    fun unref()
}

internal external interface NodeMemoryUsageExternal : JsAny {
    val rss: Double
    val heapTotal: Double
    val heapUsed: Double
    @JsName("external")
    val externalBytes: Double
    val arrayBuffers: Double
}

internal external interface NodeProcessExternal : JsAny {
    val pid: Int
    val ppid: Int
    val argv: JsAny?
    val execPath: String?
    val execArgv: JsAny?
    val stdin: NodeStreamExternal?
    val stdout: NodeStreamExternal?
    val stderr: NodeStreamExternal?
    val env: JsAny?

    fun cwd(): String
    fun chdir(directory: String)
    fun memoryUsage(): NodeMemoryUsageExternal?
    fun exit(code: Int)
    fun abort()
    fun kill(pid: Int, signal: String): Boolean
}

// ── node:fs & node:fs/promises ──

internal external interface NodeFsWriteOptionsExternal : JsAny {
    var mode: Int
}

internal external interface NodeFsMkdirOptionsExternal : JsAny {
    var recursive: Boolean
    var mode: Int
}

internal external interface NodeFsReaddirOptionsExternal : JsAny {
    var recursive: Boolean
    var encoding: String
    var withFileTypes: Boolean
}

internal external interface NodeFsRmOptionsExternal : JsAny {
    var recursive: Boolean
    var force: Boolean
    var maxRetries: Int
    var retryDelay: Double
}

internal external interface NodeFsReadStreamOptionsExternal : JsAny {
    var flags: String
    var mode: Int
    var autoClose: Boolean
    var start: Double
    var end: Double
    var highWaterMark: Int
}

internal external interface NodeFsWriteStreamOptionsExternal : JsAny {
    var flags: String
    var mode: Int
    var autoClose: Boolean
    var start: Double
    var highWaterMark: Int
}

internal external interface NodeFsWatchOptionsExternal : JsAny {
    var persistent: Boolean
    var recursive: Boolean
    var encoding: String
    var signal: JsAny
}

internal external interface NodeFsStatsExternal : JsAny {
    val dev: JsAny?
    val mode: JsAny?
    val nlink: JsAny?
    val uid: JsAny?
    val gid: JsAny?
    val rdev: JsAny?
    val size: JsAny?
    val blksize: JsAny?
    val blocks: JsAny?
    val atimeMs: JsAny?
    val mtimeMs: JsAny?
    val ctimeMs: JsAny?
    val birthtimeMs: JsAny?

    fun isFile(): Boolean
    fun isDirectory(): Boolean
    fun isSymbolicLink(): Boolean
    fun isBlockDevice(): Boolean
    fun isCharacterDevice(): Boolean
    fun isFIFO(): Boolean
    fun isSocket(): Boolean
}

internal external interface NodeFsDirentExternal : JsAny {
    val name: String?
    val parentPath: String?
    val path: String?

    fun isFile(): Boolean
    fun isDirectory(): Boolean
    fun isSymbolicLink(): Boolean
    fun isBlockDevice(): Boolean
    fun isCharacterDevice(): Boolean
    fun isFIFO(): Boolean
    fun isSocket(): Boolean
}

internal external interface NodeFsReadResultExternal : JsAny {
    val bytesRead: Int
}

internal external interface NodeFsWriteResultExternal : JsAny {
    val bytesWritten: Int
}

internal external interface NodeFsFileHandleExternal : JsAny {
    val fd: Int

    fun read(buffer: JsAny, offset: Int, length: Int): JsAny
    fun read(buffer: JsAny, offset: Int, length: Int, position: Double): JsAny
    fun readFile(): JsAny
    fun write(buffer: JsAny, offset: Int, length: Int): JsAny
    fun write(buffer: JsAny, offset: Int, length: Int, position: Double): JsAny
    fun stat(): JsAny
    fun truncate(length: Double): JsAny
    fun sync(): JsAny
    fun datasync(): JsAny
    fun close(): JsAny
}

internal external interface NodeFsWatcherExternal : NodeEventEmitterExternal {
    fun ref(): JsAny
    fun unref(): JsAny
    fun close()
}

internal external interface NodeFsPromisesExternal : JsAny {
    fun readFile(path: String): JsAny
    fun readFile(path: String, encoding: String): JsAny
    fun writeFile(path: String, data: JsAny, options: NodeFsWriteOptionsExternal): JsAny
    fun writeFile(path: String, data: String, options: NodeFsWriteOptionsExternal): JsAny
    fun appendFile(path: String, data: JsAny): JsAny
    fun access(path: String, mode: Int): JsAny
    fun stat(path: String): JsAny
    fun lstat(path: String): JsAny
    fun mkdir(path: String, options: NodeFsMkdirOptionsExternal): JsAny
    fun readdir(path: String, options: NodeFsReaddirOptionsExternal): JsAny
    fun unlink(path: String): JsAny
    fun rmdir(path: String): JsAny
    fun rm(path: String, options: NodeFsRmOptionsExternal): JsAny
    fun rename(oldPath: String, newPath: String): JsAny
    fun copyFile(src: String, dest: String, mode: Int): JsAny
    fun symlink(target: String, path: String): JsAny
    fun symlink(target: String, path: String, type: String): JsAny
    fun readlink(path: String): JsAny
    fun realpath(path: String): JsAny
    fun chmod(path: String, mode: Int): JsAny
    fun chown(path: String, uid: Int, gid: Int): JsAny
    fun truncate(path: String, length: Double): JsAny
    fun mkdtemp(prefix: String): JsAny
    fun open(path: String, flags: String, mode: Int): JsAny
}

internal external interface NodeFsExternal : JsAny {
    val promises: NodeFsPromisesExternal?

    fun readFileSync(path: String): JsAny
    fun readFileSync(path: String, encoding: String): String
    fun writeFileSync(path: String, data: JsAny, options: NodeFsWriteOptionsExternal)
    fun writeFileSync(path: String, data: String, options: NodeFsWriteOptionsExternal)
    fun appendFileSync(path: String, data: JsAny)
    fun existsSync(path: String): Boolean
    fun accessSync(path: String, mode: Int)
    fun statSync(path: String): NodeFsStatsExternal
    fun lstatSync(path: String): NodeFsStatsExternal
    fun mkdirSync(path: String, options: NodeFsMkdirOptionsExternal): String?
    fun readdirSync(path: String, options: NodeFsReaddirOptionsExternal): JsAny?
    fun unlinkSync(path: String)
    fun rmdirSync(path: String)
    fun rmSync(path: String, options: NodeFsRmOptionsExternal)
    fun renameSync(oldPath: String, newPath: String)
    fun copyFileSync(src: String, dest: String, mode: Int)
    fun symlinkSync(target: String, path: String)
    fun symlinkSync(target: String, path: String, type: String)
    fun readlinkSync(path: String): String
    fun realpathSync(path: String): String
    fun chmodSync(path: String, mode: Int)
    fun chownSync(path: String, uid: Int, gid: Int)
    fun truncateSync(path: String, length: Double)
    fun mkdtempSync(prefix: String): String
    fun openSync(path: String, flags: String, mode: Int): Int
    fun closeSync(fd: Int)
    fun readSync(fd: Int, buffer: JsAny, offset: Int, length: Int): Int
    fun readSync(fd: Int, buffer: JsAny, offset: Int, length: Int, position: Double): Int
    fun writeSync(fd: Int, buffer: JsAny, offset: Int, length: Int): Int
    fun writeSync(fd: Int, buffer: JsAny, offset: Int, length: Int, position: Double): Int
    fun createReadStream(path: String, options: NodeFsReadStreamOptionsExternal): NodeStreamExternal
    fun createWriteStream(path: String, options: NodeFsWriteStreamOptionsExternal): NodeStreamExternal
    fun watch(filename: String, options: NodeFsWatchOptionsExternal): NodeFsWatcherExternal
    fun watch(filename: String, options: NodeFsWatchOptionsExternal, listener: JsAny): NodeFsWatcherExternal
}

// ── node:path ──

internal external interface NodeParsedPathExternal : JsAny {
    var root: String
    var dir: String
    var base: String
    var ext: String
    var name: String
}

internal external interface NodePathExternal : JsAny {
    val sep: String?
    val delimiter: String?
    val posix: NodePathExternal
    val win32: NodePathExternal

    fun resolve(): String
    fun resolve(p0: String): String
    fun resolve(p0: String, p1: String): String
    fun resolve(p0: String, p1: String, p2: String): String
    fun resolve(p0: String, p1: String, p2: String, p3: String): String
    fun join(): String
    fun join(p0: String): String
    fun join(p0: String, p1: String): String
    fun join(p0: String, p1: String, p2: String): String
    fun join(p0: String, p1: String, p2: String, p3: String): String
    fun normalize(path: String): String
    fun isAbsolute(path: String): Boolean
    fun relative(from: String, to: String): String
    fun toNamespacedPath(path: String): String
    fun dirname(path: String): String
    fun basename(path: String): String
    fun basename(path: String, suffix: String): String
    fun extname(path: String): String
    fun parse(path: String): NodeParsedPathExternal?
    fun format(pathObject: NodeParsedPathExternal): String
    fun matchesGlob(path: String, pattern: String): Boolean
}

// ── node:os ──

internal external interface NodeCpuTimesExternal : JsAny {
    val user: JsAny?
    val nice: JsAny?
    val sys: JsAny?
    val idle: JsAny?
    val irq: JsAny?
}

internal external interface NodeCpuInfoExternal : JsAny {
    val model: String?
    val speed: JsAny?
    val times: NodeCpuTimesExternal?
}

internal external interface NodeNetworkInterfaceInfoExternal : JsAny {
    val address: String?
    val netmask: String?
    val family: String?
    val mac: String?
    @JsName("internal")
    val isInternal: Boolean
    val cidr: String?
    val scopeid: JsAny?
}

internal external interface NodeUserInfoExternal : JsAny {
    val uid: JsAny?
    val gid: JsAny?
    val username: String?
    val homedir: String?
    val shell: String?
}

internal external interface NodeOsExternal : JsAny {
    val EOL: String?
    val devNull: String?

    fun arch(): String
    fun platform(): String
    fun type(): String
    fun release(): String
    fun version(): String
    fun machine(): String
    fun endianness(): String
    fun hostname(): String
    fun homedir(): String
    fun tmpdir(): String
    fun freemem(): Double
    fun totalmem(): Double
    fun uptime(): Double
    fun loadavg(): JsAny?
    fun cpus(): JsAny?
    fun networkInterfaces(): JsAny?
    fun userInfo(): NodeUserInfoExternal?
    fun getPriority(pid: Int): Int
    fun setPriority(pid: Int, priority: Int)
}

// ── node:crypto ──

internal external interface NodeCryptoHashExternal : JsAny {
    fun update(data: JsAny): JsAny
    fun update(data: String, inputEncoding: String): JsAny
    fun digest(): JsAny
    fun digest(encoding: String): String
    fun copy(): NodeCryptoHashExternal
}

internal external interface NodeCryptoHmacExternal : JsAny {
    fun update(data: JsAny): JsAny
    fun update(data: String, inputEncoding: String): JsAny
    fun digest(): JsAny
    fun digest(encoding: String): String
}

internal external interface NodeCryptoCipherExternal : JsAny {
    fun setAAD(buffer: JsAny): JsAny
    fun setAutoPadding(autoPadding: Boolean): JsAny
    fun update(data: JsAny): JsAny
    fun final(): JsAny
    fun getAuthTag(): JsAny
}

internal external interface NodeCryptoDecipherExternal : JsAny {
    fun setAAD(buffer: JsAny): JsAny
    fun setAuthTag(tag: JsAny): JsAny
    fun setAutoPadding(autoPadding: Boolean): JsAny
    fun update(data: JsAny): JsAny
    fun final(): JsAny
}

internal external interface NodeCryptoCipherOptionsExternal : JsAny {
    var authTagLength: Int
}

internal external interface NodeScryptOptionsExternal : JsAny {
    var N: Int
    var r: Int
    var p: Int
    var maxmem: Double
}

internal external interface NodeKeyEncodingExternal : JsAny {
    var type: String
    var format: String
}

internal external interface NodeKeyPairOptionsExternal : JsAny {
    var modulusLength: Int
    var publicExponent: Int
    var namedCurve: String
    var publicKeyEncoding: NodeKeyEncodingExternal
    var privateKeyEncoding: NodeKeyEncodingExternal
}

internal external interface NodeCryptoExternal : JsAny {
    fun getHashes(): JsAny?
    fun getCiphers(): JsAny?
    fun createHash(algorithm: String): NodeCryptoHashExternal
    fun createHmac(algorithm: String, key: JsAny): NodeCryptoHmacExternal
    fun createCipheriv(algorithm: String, key: JsAny, iv: JsAny, options: NodeCryptoCipherOptionsExternal): NodeCryptoCipherExternal
    fun createDecipheriv(algorithm: String, key: JsAny, iv: JsAny, options: NodeCryptoCipherOptionsExternal): NodeCryptoDecipherExternal
    fun randomBytes(size: Int): JsAny
    fun randomBytes(size: Int, cb: JsAny)
    fun randomInt(min: Int, max: Int): Int
    fun randomUUID(): String
    fun pbkdf2(password: JsAny, salt: JsAny, iterations: Int, keylen: Int, digest: String, cb: JsAny)
    fun pbkdf2Sync(password: JsAny, salt: JsAny, iterations: Int, keylen: Int, digest: String): JsAny
    fun scrypt(password: JsAny, salt: JsAny, keylen: Int, options: NodeScryptOptionsExternal, cb: JsAny)
    fun scryptSync(password: JsAny, salt: JsAny, keylen: Int, options: NodeScryptOptionsExternal): JsAny
    fun hkdf(digest: String, ikm: JsAny, salt: JsAny, info: JsAny, keylen: Int, cb: JsAny)
    fun hkdfSync(digest: String, ikm: JsAny, salt: JsAny, info: JsAny, keylen: Int): JsAny
    fun timingSafeEqual(a: JsAny, b: JsAny): Boolean
    fun sign(algorithm: String?, data: JsAny, privateKey: String): JsAny
    fun verify(algorithm: String?, data: JsAny, publicKey: String, signature: JsAny): Boolean
    fun generateKeyPair(type: String, options: NodeKeyPairOptionsExternal, cb: JsAny)
}

// ── node:net & node:tls & node:dgram & node:dns ──

internal external interface NodeNetServerOptionsExternal : JsAny {
    var allowHalfOpen: Boolean
    var pauseOnConnect: Boolean
    var noDelay: Boolean
    var keepAlive: Boolean
    var keepAliveInitialDelay: Double
}

internal external interface NodeNetConnectOptionsExternal : JsAny {
    var path: String
    var port: Int
    var host: String
    var localAddress: String
    var localPort: Int
    var family: Int
    var noDelay: Boolean
    var keepAlive: Boolean
    var keepAliveInitialDelay: Double
    var timeout: Double
    var allowHalfOpen: Boolean
}

internal external interface NodeNetListenOptionsExternal : JsAny {
    var path: String
    var port: Int
    var host: String
    var backlog: Int
    var exclusive: Boolean
    var ipv6Only: Boolean
    var signal: JsAny
}

internal external interface NodeNetExternal : JsAny {
    fun createServer(options: NodeNetServerOptionsExternal): NodeNetServerExternal
    fun createServer(options: NodeNetServerOptionsExternal, listener: JsAny): NodeNetServerExternal
    fun connect(options: JsAny): NodeNetSocketExternal
    fun connect(options: JsAny, listener: JsAny): NodeNetSocketExternal
    fun connect(port: Int, host: String): NodeNetSocketExternal
    fun connect(port: Int, host: String, listener: JsAny): NodeNetSocketExternal
    fun isIP(input: String): Int
    fun isIPv4(input: String): Boolean
    fun isIPv6(input: String): Boolean
}

internal external interface NodeTlsOptionsExternal : JsAny {
    var key: JsAny
    var cert: JsAny
    var ca: JsAny
    var pfx: JsAny
    var passphrase: String
    var ciphers: String
    var ALPNProtocols: JsAny
    var minVersion: String
    var maxVersion: String
    var requestCert: Boolean
    var rejectUnauthorized: Boolean
    var port: Int
    var host: String
    var servername: String
    var timeout: Double
}

internal external interface NodeTlsExternal : JsAny {
    fun createServer(options: NodeTlsOptionsExternal): NodeNetServerExternal
    fun createServer(options: NodeTlsOptionsExternal, listener: JsAny): NodeNetServerExternal
    fun connect(options: NodeTlsOptionsExternal): NodeTlsSocketExternal
    fun connect(options: NodeTlsOptionsExternal, listener: JsAny): NodeTlsSocketExternal
    fun createSecureContext(options: NodeTlsOptionsExternal): JsAny
    fun getCiphers(): JsAny?
}

internal external interface NodeDgramOptionsExternal : JsAny {
    var type: String
    var reuseAddr: Boolean
    var ipv6Only: Boolean
    var recvBufferSize: Int
    var sendBufferSize: Int
    var signal: JsAny
}

internal external interface NodeDgramRemoteInfoExternal : JsAny {
    val address: String?
    val family: String?
    val port: JsAny?
    val size: JsAny?
}

internal external interface NodeDgramSocketExternal : NodeEventEmitterExternal {
    fun bind(port: Int, cb: JsAny)
    fun bind(port: Int, address: String, cb: JsAny)
    fun send(msg: JsAny, offset: Int, length: Int, port: Int, address: String, cb: JsAny)
    fun close()
    fun close(cb: JsAny)
    fun address(): JsAny?
    fun setBroadcast(flag: Boolean)
    fun setTTL(ttl: Int)
    fun setMulticastTTL(ttl: Int)
    fun setMulticastLoopback(flag: Boolean)
    fun addMembership(multicastAddress: String)
    fun addMembership(multicastAddress: String, multicastInterface: String)
    fun dropMembership(multicastAddress: String)
    fun dropMembership(multicastAddress: String, multicastInterface: String)
    fun ref(): JsAny
    fun unref(): JsAny
}

internal external interface NodeDgramExternal : JsAny {
    fun createSocket(options: NodeDgramOptionsExternal): NodeDgramSocketExternal
}

internal external interface NodeDnsLookupOptionsExternal : JsAny {
    var family: Int
    var hints: Int
    var all: Boolean
    var verbatim: Boolean
}

internal external interface NodeDnsTtlOptionsExternal : JsAny {
    var ttl: Boolean
}

internal external interface NodeDnsLookupAddressExternal : JsAny {
    val address: String?
    val family: JsAny?
}

internal external interface NodeDnsServiceInfoExternal : JsAny {
    val hostname: String?
    val service: String?
}

internal external interface NodeDnsRecordWithTtlExternal : JsAny {
    val address: String?
    val ttl: JsAny?
}

internal external interface NodeDnsMxRecordExternal : JsAny {
    val exchange: String?
    val priority: JsAny?
}

internal external interface NodeDnsSrvRecordExternal : JsAny {
    val name: String?
    val port: JsAny?
    val priority: JsAny?
    val weight: JsAny?
}

internal external interface NodeDnsSoaRecordExternal : JsAny {
    val nsname: String?
    val hostmaster: String?
    val serial: JsAny?
    val refresh: JsAny?
    val retry: JsAny?
    val expire: JsAny?
    val minttl: JsAny?
}

internal external interface NodeDnsPromisesExternal : JsAny {
    fun lookup(hostname: String, options: NodeDnsLookupOptionsExternal): JsAny
    fun lookupService(address: String, port: Int): JsAny
    fun resolve(hostname: String, rrtype: String): JsAny
    fun resolve4(hostname: String, options: NodeDnsTtlOptionsExternal): JsAny
    fun resolve6(hostname: String, options: NodeDnsTtlOptionsExternal): JsAny
    fun resolveMx(hostname: String): JsAny
    fun resolveTxt(hostname: String): JsAny
    fun resolveSrv(hostname: String): JsAny
    fun resolveCname(hostname: String): JsAny
    fun resolveNs(hostname: String): JsAny
    fun resolvePtr(hostname: String): JsAny
    fun resolveSoa(hostname: String): JsAny
    fun reverse(ip: String): JsAny
}

internal external interface NodeDnsExternal : JsAny {
    val promises: NodeDnsPromisesExternal?

    fun getServers(): JsAny?
    fun setServers(servers: JsAny)
}

// ── node:http, node:https, node:http2, node:fetch ──

internal external interface NodeHttpServerOptionsExternal : JsAny {
    var keepAliveTimeout: Double
    var headersTimeout: Double
    var requestTimeout: Double
    var maxHeaderSize: Int
    var key: JsAny
    var cert: JsAny
    var ca: JsAny
    var pfx: JsAny
    var passphrase: String
    var requestCert: Boolean
    var rejectUnauthorized: Boolean
}

internal external interface NodeHttpRequestOptionsExternal : JsAny {
    var method: String
    var host: String
    var hostname: String
    var port: Int
    var path: String
    var headers: JsAny
    var timeout: Double
    var signal: JsAny
    var servername: String
    var key: JsAny
    var cert: JsAny
    var ca: JsAny
    var rejectUnauthorized: Boolean
}

internal external interface NodeHttpExternal : JsAny {
    val METHODS: JsAny?
    val STATUS_CODES: JsAny?

    fun createServer(options: NodeHttpServerOptionsExternal): NodeHttpServerExternal
    fun createServer(options: NodeHttpServerOptionsExternal, listener: JsAny): NodeHttpServerExternal
    fun request(url: String, options: NodeHttpRequestOptionsExternal): NodeHttpClientRequestExternal
    fun request(url: String, options: NodeHttpRequestOptionsExternal, cb: JsAny): NodeHttpClientRequestExternal
    fun get(url: String, options: NodeHttpRequestOptionsExternal): NodeHttpClientRequestExternal
    fun get(url: String, options: NodeHttpRequestOptionsExternal, cb: JsAny): NodeHttpClientRequestExternal
}

internal external interface NodeHttp2SettingsExternal : JsAny {
    var headerTableSize: Int
    var enablePush: Boolean
    var initialWindowSize: Int
    var maxFrameSize: Int
    var maxConcurrentStreams: Int
    var maxHeaderListSize: Int
    var enableConnectProtocol: Boolean
}

internal external interface NodeHttp2SessionOptionsExternal : JsAny {
    var settings: NodeHttp2SettingsExternal
    var maxDeflateDynamicTableSize: Int
    var maxSessionMemory: Int
    var ca: JsAny
    var rejectUnauthorized: Boolean
    var servername: String
}

internal external interface NodeHttp2ServerOptionsExternal : JsAny {
    var settings: NodeHttp2SettingsExternal
    var allowHTTP1: Boolean
    var key: JsAny
    var cert: JsAny
    var ca: JsAny
    var pfx: JsAny
    var passphrase: String
}

internal external interface NodeHttp2EndStreamOptionsExternal : JsAny {
    var endStream: Boolean
}

internal external interface NodeHttp2StreamExternal : NodeStreamExternal {
    val id: JsAny?
    val closed: Boolean

    fun sendTrailers(headers: JsAny)
    fun close(code: Int, cb: JsAny)
    fun respond(headers: JsAny, options: NodeHttp2EndStreamOptionsExternal)
    fun pushStream(headers: JsAny, cb: JsAny)
}

internal external interface NodeHttp2SessionExternal : NodeEventEmitterExternal {
    val closed: Boolean
    val destroyed: Boolean
    val remoteSettings: NodeHttp2SettingsExternal?
    val localSettings: NodeHttp2SettingsExternal?

    fun settings(settings: NodeHttp2SettingsExternal)
    fun ping(cb: JsAny)
    fun goaway(code: Int, lastStreamId: Int)
    fun close(cb: JsAny)
    fun destroy(error: JsAny?, code: Int)
    fun request(headers: JsAny, options: NodeHttp2EndStreamOptionsExternal): NodeHttp2StreamExternal
}

internal external interface NodeHttp2ServerExternal : NodeEventEmitterExternal {
    val listening: Boolean

    fun listen(options: NodeNetListenOptionsExternal)
    fun listen(options: NodeNetListenOptionsExternal, listener: JsAny)
    fun close()
    fun close(cb: JsAny)
    fun address(): JsAny?
}

internal external interface NodeHttp2External : JsAny {
    fun connect(authority: String, options: NodeHttp2SessionOptionsExternal): NodeHttp2SessionExternal
    fun connect(authority: String, options: NodeHttp2SessionOptionsExternal, listener: JsAny): NodeHttp2SessionExternal
    fun createServer(options: NodeHttp2ServerOptionsExternal): NodeHttp2ServerExternal
    fun createServer(options: NodeHttp2ServerOptionsExternal, handler: JsAny): NodeHttp2ServerExternal
    fun createSecureServer(options: NodeHttp2ServerOptionsExternal): NodeHttp2ServerExternal
    fun createSecureServer(options: NodeHttp2ServerOptionsExternal, handler: JsAny): NodeHttp2ServerExternal
}

internal external interface NodeFetchRequestInitExternal : JsAny {
    var method: String
    var headers: JsAny
    var body: JsAny
    var redirect: String
    var cache: String
    var signal: JsAny
}

internal external interface NodeFetchHeadersExternal : JsAny {
    fun append(name: String, value: String)
    fun delete(name: String)
    fun get(name: String): String?
    fun has(name: String): Boolean
    fun set(name: String, value: String)
    fun entries(): JsAny?
    fun keys(): JsAny?
    fun values(): JsAny?
}

internal external interface NodeFetchResponseExternal : JsAny {
    val status: JsAny?
    val statusText: String?
    val ok: Boolean
    val url: String?
    val redirected: Boolean
    val headers: NodeFetchHeadersExternal
    val body: JsAny?
    val bodyUsed: Boolean

    fun arrayBuffer(): JsAny
    fun bytes(): JsAny
    fun text(): JsAny
    fun clone(): NodeFetchResponseExternal
}

internal external interface NodeFetchModuleExternal : JsAny {
    val Headers: JsAny
    fun fetch(url: String, init: NodeFetchRequestInitExternal): JsAny
}

// ── node:zlib ──

internal external interface NodeZlibOptionsExternal : JsAny {
    var chunkSize: Int
    var flush: Int
    var finishFlush: Int
    var windowBits: Int
    var level: Int
    var memLevel: Int
    var strategy: Int
    var dictionary: JsAny
    var params: JsAny
    var maxOutputLength: Int
}

internal external interface NodeZlibExternal : JsAny {
    fun gzip(buf: JsAny, opts: NodeZlibOptionsExternal, cb: JsAny)
    fun gzipSync(buf: JsAny, opts: NodeZlibOptionsExternal): JsAny
    fun gunzip(buf: JsAny, opts: NodeZlibOptionsExternal, cb: JsAny)
    fun gunzipSync(buf: JsAny, opts: NodeZlibOptionsExternal): JsAny
    fun deflate(buf: JsAny, opts: NodeZlibOptionsExternal, cb: JsAny)
    fun deflateSync(buf: JsAny, opts: NodeZlibOptionsExternal): JsAny
    fun inflate(buf: JsAny, opts: NodeZlibOptionsExternal, cb: JsAny)
    fun inflateSync(buf: JsAny, opts: NodeZlibOptionsExternal): JsAny
    fun deflateRaw(buf: JsAny, opts: NodeZlibOptionsExternal, cb: JsAny)
    fun deflateRawSync(buf: JsAny, opts: NodeZlibOptionsExternal): JsAny
    fun inflateRaw(buf: JsAny, opts: NodeZlibOptionsExternal, cb: JsAny)
    fun inflateRawSync(buf: JsAny, opts: NodeZlibOptionsExternal): JsAny
    fun brotliCompress(buf: JsAny, opts: NodeZlibOptionsExternal, cb: JsAny)
    fun brotliCompressSync(buf: JsAny, opts: NodeZlibOptionsExternal): JsAny
    fun brotliDecompress(buf: JsAny, opts: NodeZlibOptionsExternal, cb: JsAny)
    fun brotliDecompressSync(buf: JsAny, opts: NodeZlibOptionsExternal): JsAny
    fun zstdCompress(buf: JsAny, opts: NodeZlibOptionsExternal, cb: JsAny)
    fun zstdCompressSync(buf: JsAny, opts: NodeZlibOptionsExternal): JsAny
    fun zstdDecompress(buf: JsAny, opts: NodeZlibOptionsExternal, cb: JsAny)
    fun zstdDecompressSync(buf: JsAny, opts: NodeZlibOptionsExternal): JsAny

    fun createGzip(opts: NodeZlibOptionsExternal): NodeStreamExternal
    fun createGunzip(opts: NodeZlibOptionsExternal): NodeStreamExternal
    fun createDeflate(opts: NodeZlibOptionsExternal): NodeStreamExternal
    fun createInflate(opts: NodeZlibOptionsExternal): NodeStreamExternal
    fun createDeflateRaw(opts: NodeZlibOptionsExternal): NodeStreamExternal
    fun createInflateRaw(opts: NodeZlibOptionsExternal): NodeStreamExternal
    fun createBrotliCompress(opts: NodeZlibOptionsExternal): NodeStreamExternal
    fun createBrotliDecompress(opts: NodeZlibOptionsExternal): NodeStreamExternal
    fun createZstdCompress(opts: NodeZlibOptionsExternal): NodeStreamExternal
    fun createZstdDecompress(opts: NodeZlibOptionsExternal): NodeStreamExternal
}

// ── node:stream & node:stream/web ──

internal external interface NodeReadableCtorExternal : JsAny {
    fun from(iterable: JsAny, options: NodeStreamOptionsExternal): NodeStreamExternal
    fun fromWeb(readableStream: JsAny): NodeStreamExternal
}

internal external interface NodeStreamOptionsExternal : JsAny {
    var objectMode: Boolean
    var highWaterMark: Int
    var autoDestroy: Boolean
    var emitClose: Boolean
    var write: JsAny
    var read: JsAny
}

internal external interface NodeStreamModuleExternal : JsAny {
    val Readable: NodeReadableCtorExternal
    val Writable: JsAny
    val PassThrough: JsAny

    fun finished(stream: NodeStreamExternal, cb: JsAny)
}

internal external interface NodeWebStreamControllerExternal : JsAny {
    fun enqueue(chunk: JsAny)
    fun close()
    fun error(err: JsAny)
}

internal external interface NodeWebReadableSourceExternal : JsAny {
    var start: JsAny
    var pull: JsAny
    var cancel: JsAny
}

internal external interface NodeWebWritableSinkExternal : JsAny {
    var start: JsAny
    var write: JsAny
    var close: JsAny
    var abort: JsAny
}

internal external interface NodeWebTransformerExternal : JsAny {
    var start: JsAny
    var transform: JsAny
    var flush: JsAny
}

internal external interface NodeWebQueuingStrategyOptionsExternal : JsAny {
    var highWaterMark: Int
}

internal external interface NodeWebQueuingStrategyExternal : JsAny {
    val highWaterMark: JsAny?
    fun size(chunk: JsAny): JsAny?
}

internal external interface NodeWebStreamReadResultExternal : JsAny {
    val done: Boolean
    val value: JsAny?
}

internal external interface NodeWebReadableStreamReaderExternal : JsAny {
    val closed: JsAny
    fun read(): JsAny
    fun cancel(): JsAny
    fun cancel(reason: JsAny): JsAny
    fun releaseLock()
}

internal external interface NodeWebWritableStreamWriterExternal : JsAny {
    val closed: JsAny
    val ready: JsAny
    val desiredSize: JsAny?
    fun write(chunk: JsAny): JsAny
    fun close(): JsAny
    fun abort(): JsAny
    fun abort(reason: JsAny): JsAny
    fun releaseLock()
}

internal external interface NodeWebReadableStreamExternal : JsAny {
    val locked: Boolean
    fun getReader(): NodeWebReadableStreamReaderExternal
    fun cancel(): JsAny
    fun cancel(reason: JsAny): JsAny
    fun pipeTo(dest: NodeWebWritableStreamExternal, options: NodeSignalOptionExternal): JsAny
    fun pipeThrough(transform: NodeWebTransformStreamExternal, options: NodeSignalOptionExternal): NodeWebReadableStreamExternal
    fun tee(): JsAny
}

internal external interface NodeWebWritableStreamExternal : JsAny {
    val locked: Boolean
    fun getWriter(): NodeWebWritableStreamWriterExternal
    fun close(): JsAny
    fun abort(): JsAny
    fun abort(reason: JsAny): JsAny
}

internal external interface NodeWebTransformStreamExternal : JsAny {
    val readable: NodeWebReadableStreamExternal
    val writable: NodeWebWritableStreamExternal
}

internal external interface NodeWebStreamsExternal : JsAny {
    val ReadableStream: JsAny
    val WritableStream: JsAny
    val TransformStream: JsAny
    val ByteLengthQueuingStrategy: JsAny
    val CountQueuingStrategy: JsAny
}

internal external interface NodeSignalOptionExternal : JsAny {
    var signal: JsAny
}

// ── node:url, node:querystring, node:punycode, node:util, node:string_decoder ──

internal external interface NodeUrlSearchParamsExternal : JsAny {
    val size: JsAny?
    fun append(name: String, value: String)
    fun delete(name: String)
    fun delete(name: String, value: String)
    fun get(name: String): String?
    fun getAll(name: String): JsAny?
    fun has(name: String): Boolean
    fun has(name: String, value: String): Boolean
    fun set(name: String, value: String)
    fun sort()
    fun entries(): JsAny?
    fun keys(): JsAny?
    fun values(): JsAny?
    @JsName("toString")
    fun serialize(): String
}

internal external interface NodeUrlObjectExternal : JsAny {
    var href: String
    val origin: String
    var protocol: String
    var username: String
    var password: String
    var host: String
    var hostname: String
    var port: String
    var pathname: String
    var search: String
    val searchParams: NodeUrlSearchParamsExternal
    var hash: String
}

internal external interface NodeUrlExternal : JsAny {
    val URL: JsAny
    val URLSearchParams: JsAny

    fun format(urlObject: NodeUrlObjectExternal): String
    fun fileURLToPath(url: String): String
    fun pathToFileURL(path: String): NodeUrlObjectExternal
    fun domainToASCII(domain: String): String
    fun domainToUnicode(domain: String): String
}

internal external interface NodeQuerystringOptionsExternal : JsAny {
    var maxKeys: Int
    var decodeURIComponent: JsAny
}

internal external interface NodeQuerystringExternal : JsAny {
    fun parse(str: String, sep: String, eq: String, options: NodeQuerystringOptionsExternal): JsAny?
    fun stringify(obj: JsAny, sep: String, eq: String): String
    fun escape(str: String): String
    fun unescape(str: String): String
}

internal external interface NodePunycodeExternal : JsAny {
    val version: String?
    fun decode(input: String): String
    fun encode(input: String): String
    fun toASCII(domain: String): String
    fun toUnicode(domain: String): String
}

internal external interface NodeUtilInspectOptionsExternal : JsAny {
    var showHidden: Boolean
    var depth: Int
    var colors: Boolean
    var compact: Boolean
    var sorted: Boolean
    var maxArrayLength: Int
    var maxStringLength: Int
}

internal external interface NodeTextDecoderOptionsExternal : JsAny {
    var fatal: Boolean
    var ignoreBOM: Boolean
}

internal external interface NodeTextDecodeOptionsExternal : JsAny {
    var stream: Boolean
}

internal external interface NodeTextDecoderExternal : JsAny {
    val encoding: String?
    val fatal: Boolean
    val ignoreBOM: Boolean
    fun decode(input: JsAny, options: NodeTextDecodeOptionsExternal): String
}

internal external interface NodeEncodeIntoResultExternal : JsAny {
    val read: Int
    val written: Int
}

internal external interface NodeTextEncoderExternal : JsAny {
    val encoding: String?
    fun encode(input: String): JsAny
    fun encodeInto(source: String, destination: JsAny): NodeEncodeIntoResultExternal
}

internal external interface NodeJsMapExternal : JsAny {
    fun entries(): JsAny?
}

internal external interface NodeUtilExternal : JsAny {
    val TextDecoder: JsAny
    val TextEncoder: JsAny

    fun inspect(value: JsAny?, options: NodeUtilInspectOptionsExternal): String
    fun isDeepStrictEqual(val1: JsAny?, val2: JsAny?): Boolean
    fun getSystemErrorName(err: Int): String
    fun getSystemErrorMap(): NodeJsMapExternal?
    fun stripVTControlCharacters(str: String): String
}

internal external interface NodeStringDecoderInstanceExternal : JsAny {
    fun write(buffer: JsAny): String
    fun end(): String
    fun end(buffer: JsAny): String
}

internal external interface NodeStringDecoderExternal : JsAny {
    val StringDecoder: JsAny
}

// ── node:assert, node:timers, node:console, node:tty ──

internal external interface NodeAssertExternal : JsAny {
    fun ok(value: JsAny?)
    fun ok(value: JsAny?, message: String)
    fun equal(actual: JsAny?, expected: JsAny?)
    fun equal(actual: JsAny?, expected: JsAny?, message: String)
    fun notEqual(actual: JsAny?, expected: JsAny?)
    fun notEqual(actual: JsAny?, expected: JsAny?, message: String)
    fun strictEqual(actual: JsAny?, expected: JsAny?)
    fun strictEqual(actual: JsAny?, expected: JsAny?, message: String)
    fun notStrictEqual(actual: JsAny?, expected: JsAny?)
    fun notStrictEqual(actual: JsAny?, expected: JsAny?, message: String)
    fun deepStrictEqual(actual: JsAny?, expected: JsAny?)
    fun deepStrictEqual(actual: JsAny?, expected: JsAny?, message: String)
    fun notDeepStrictEqual(actual: JsAny?, expected: JsAny?)
    fun notDeepStrictEqual(actual: JsAny?, expected: JsAny?, message: String)
    fun throws(fn: JsAny, validator: JsAny)
    fun throws(fn: JsAny, validator: JsAny, message: String)
    fun doesNotThrow(fn: JsAny)
    fun doesNotThrow(fn: JsAny, message: String)
    fun match(value: String, regex: JsAny)
    fun match(value: String, regex: JsAny, message: String)
    fun doesNotMatch(value: String, regex: JsAny)
    fun doesNotMatch(value: String, regex: JsAny, message: String)
    fun fail()
    fun fail(message: String)
}

internal external interface NodeTimerHandleExternal : JsAny {
    fun ref(): JsAny
    fun unref(): JsAny
    fun refresh(): JsAny
}

internal external interface NodeTimersExternal : JsAny {
    fun setTimeout(cb: JsAny, delay: Double): NodeTimerHandleExternal
    fun setInterval(cb: JsAny, delay: Double): NodeTimerHandleExternal
    fun setImmediate(cb: JsAny): NodeTimerHandleExternal
    fun clearTimeout(handle: NodeTimerHandleExternal)
    fun clearInterval(handle: NodeTimerHandleExternal)
    fun clearImmediate(handle: NodeTimerHandleExternal)
}

internal external interface NodeTimersPromisesExternal : JsAny {
    fun setTimeout(delay: Double, value: JsAny?, options: NodeSignalOptionExternal): JsAny
    fun setImmediate(value: JsAny?, options: NodeSignalOptionExternal): JsAny
}

internal external interface NodeConsoleExternal : JsAny {
    val Console: JsAny
    fun time(label: String)
    fun timeEnd(label: String)
    fun count(label: String)
    fun countReset(label: String)
    fun groupEnd()
    fun clear()
}

internal external interface NodeTtyReadStreamExternal : NodeStreamExternal {
    val isTTY: Boolean
    val isRaw: Boolean
    fun setRawMode(mode: Boolean): JsAny
}

internal external interface NodeTtyWriteStreamExternal : NodeStreamExternal {
    val isTTY: Boolean
    val columns: JsAny?
    val rows: JsAny?

    fun clearLine(dir: Int): Boolean
    fun clearScreenDown(): Boolean
    fun cursorTo(x: Int): Boolean
    fun cursorTo(x: Int, y: Int): Boolean
    fun moveCursor(dx: Int, dy: Int): Boolean
    fun getColorDepth(): Int
    fun hasColors(count: Int): Boolean
}

internal external interface NodeTtyExternal : JsAny {
    val ReadStream: JsAny
    val WriteStream: JsAny
    fun isatty(fd: Int): Boolean
}

// ── node:child_process, node:worker_threads, node:cluster, node:readline ──

internal external interface NodeSpawnOptionsExternal : JsAny {
    var cwd: String
    var env: JsAny
    var argv0: String
    var shell: JsAny
    var detached: Boolean
    var windowsHide: Boolean
    var timeout: Double
    var killSignal: String
    var signal: JsAny
}

internal external interface NodeExecOptionsExternal : JsAny {
    var cwd: String
    var env: JsAny
    var shell: String
    var timeout: Double
    var maxBuffer: Int
    var killSignal: String
    var windowsHide: Boolean
    var encoding: String
    var signal: JsAny
}

internal external interface NodeSpawnSyncResultExternal : JsAny {
    val pid: JsAny?
    val stdout: JsAny?
    val stderr: JsAny?
    val status: JsAny?
    val signal: String?
    val error: JsAny?
}

internal external interface NodeChildProcessModuleExternal : JsAny {
    fun spawn(command: String, args: JsAny, options: NodeSpawnOptionsExternal): NodeChildProcessExternal
    fun exec(command: String, options: NodeExecOptionsExternal, cb: JsAny)
    fun execFile(file: String, args: JsAny, options: NodeExecOptionsExternal, cb: JsAny)
    fun spawnSync(command: String, args: JsAny, options: NodeSpawnOptionsExternal): NodeSpawnSyncResultExternal
    fun execSync(command: String, options: NodeExecOptionsExternal): JsAny
    fun execFileSync(file: String, args: JsAny, options: NodeExecOptionsExternal): JsAny
    fun fork(modulePath: String, args: JsAny, options: NodeSpawnOptionsExternal): NodeChildProcessExternal
}

internal external interface NodeWorkerOptionsExternal : JsAny {
    var workerData: JsAny?
    var env: JsAny
    var argv: JsAny
    var name: String
}

internal external interface NodeWorkerExternal : NodeEventEmitterExternal {
    val threadId: JsAny?
    val stdin: NodeStreamExternal?
    val stdout: NodeStreamExternal
    val stderr: NodeStreamExternal

    fun postMessage(value: JsAny?)
    fun terminate(): JsAny
    fun ref(): JsAny
    fun unref(): JsAny
}

internal external interface NodeMessagePortExternal : NodeEventEmitterExternal {
    fun postMessage(value: JsAny?)
    fun start()
    fun close()
    fun ref(): JsAny
    fun unref(): JsAny
}

internal external interface NodeMessageChannelExternal : JsAny {
    val port1: NodeMessagePortExternal
    val port2: NodeMessagePortExternal
}

internal external interface NodeWorkerThreadsExternal : JsAny {
    val isMainThread: JsAny?
    val threadId: JsAny?
    val workerData: JsAny?
    val parentPort: NodeMessagePortExternal?
    val Worker: JsAny
    val MessageChannel: JsAny
}

internal external interface NodeClusterSettingsExternal : JsAny {
    var exec: String
    var args: JsAny
    var silent: Boolean
    var execArgv: JsAny
    var cwd: String
}

internal external interface NodeClusterSettingsReadExternal : JsAny {
    val exec: String?
    val args: JsAny?
    val silent: Boolean
    val execArgv: JsAny?
    val cwd: String?
}

internal external interface NodeClusterWorkerExternal : NodeEventEmitterExternal {
    val id: JsAny?
    val process: NodeChildProcessExternal
    val exitedAfterDisconnect: Boolean

    fun send(message: JsAny?): Boolean
    fun kill(signal: String)
    fun disconnect()
    fun isConnected(): Boolean
    fun isDead(): Boolean
}

internal external interface NodeClusterExternal : NodeEventEmitterExternal {
    val isPrimary: JsAny?
    val isWorker: Boolean
    val worker: NodeClusterWorkerExternal?
    val workers: JsAny?
    val settings: NodeClusterSettingsReadExternal?

    fun setupPrimary(settings: NodeClusterSettingsExternal)
    fun fork(): NodeClusterWorkerExternal
    fun fork(env: JsAny): NodeClusterWorkerExternal
    fun disconnect()
    fun disconnect(cb: JsAny)
}

internal external interface NodeReadlineOptionsExternal : JsAny {
    var input: JsAny
    var output: JsAny
    var terminal: Boolean
    var prompt: String
    var historySize: Int
    var removeHistoryDuplicates: Boolean
    var crlfDelay: Double
    var signal: JsAny
}

internal external interface NodeReadlineInterfaceExternal : NodeEventEmitterExternal {
    val line: String?
    val cursor: JsAny?

    fun question(query: String, options: NodeSignalOptionExternal, cb: JsAny)
    fun prompt(preserveCursor: Boolean)
    fun setPrompt(prompt: String)
    fun getPrompt(): String
    fun pause(): JsAny
    fun resume(): JsAny
    fun write(data: String)
    fun close()
}

internal external interface NodeReadlineExternal : JsAny {
    fun createInterface(options: NodeReadlineOptionsExternal): NodeReadlineInterfaceExternal
    fun clearLine(stream: JsAny, dir: Int): Boolean
    fun clearScreenDown(stream: JsAny): Boolean
    fun cursorTo(stream: JsAny, x: Int): Boolean
    fun cursorTo(stream: JsAny, x: Int, y: Int): Boolean
    fun moveCursor(stream: JsAny, dx: Int, dy: Int): Boolean
}

// ── node:perf_hooks, node:async_hooks, node:diagnostics_channel, node:vm, node:v8, node:inspector, node:module ──

internal external interface NodePerformanceEntryExternal : JsAny {
    val name: String?
    val entryType: String?
    val startTime: JsAny?
    val duration: JsAny?
}

internal external interface NodePerformanceEntryListExternal : JsAny {
    fun getEntries(): JsAny?
}

internal external interface NodePerformanceExternal : JsAny {
    val timeOrigin: JsAny?

    fun now(): Double
    fun mark(name: String): NodePerformanceEntryExternal
    fun measure(name: String): NodePerformanceEntryExternal
    fun measure(name: String, startMark: String): NodePerformanceEntryExternal
    fun measure(name: String, startMark: String, endMark: String): NodePerformanceEntryExternal
    fun clearMarks()
    fun clearMarks(name: String)
    fun clearMeasures()
    fun clearMeasures(name: String)
    fun getEntries(): JsAny?
    fun getEntriesByName(name: String): JsAny?
    fun getEntriesByName(name: String, type: String): JsAny?
    fun getEntriesByType(type: String): JsAny?
}

internal external interface NodePerformanceObserverOptionsExternal : JsAny {
    var entryTypes: JsAny
}

internal external interface NodePerformanceObserverExternal : JsAny {
    fun observe(options: NodePerformanceObserverOptionsExternal)
    fun disconnect()
}

internal external interface NodeEventLoopDelayOptionsExternal : JsAny {
    var resolution: Int
}

internal external interface NodeEventLoopDelayMonitorExternal : JsAny {
    val min: JsAny?
    val max: JsAny?
    val mean: JsAny?
    val stddev: JsAny?

    fun enable(): Boolean
    fun disable(): Boolean
    fun reset()
    fun percentile(percentile: Double): JsAny?
}

internal external interface NodePerfHooksExternal : JsAny {
    val performance: NodePerformanceExternal
    val PerformanceObserver: JsAny

    fun monitorEventLoopDelay(options: NodeEventLoopDelayOptionsExternal): NodeEventLoopDelayMonitorExternal
}

internal external interface NodeAsyncHookCallbacksExternal : JsAny {
    var init: JsAny
    var before: JsAny
    var after: JsAny
    var destroy: JsAny
    var promiseResolve: JsAny
}

internal external interface NodeAsyncHookExternal : JsAny {
    fun enable(): JsAny
    fun disable(): JsAny
}

internal external interface NodeAsyncLocalStorageExternal : JsAny {
    fun run(store: JsAny, callback: JsAny)
    fun exit(callback: JsAny)
    fun getStore(): JsAny?
    fun enterWith(store: JsAny)
    fun disable()
}

internal external interface NodeAsyncHooksExternal : JsAny {
    val AsyncLocalStorage: JsAny

    fun executionAsyncId(): Double
    fun triggerAsyncId(): Double
    fun executionAsyncResource(): JsAny?
    fun createHook(callbacks: NodeAsyncHookCallbacksExternal): NodeAsyncHookExternal
}

internal external interface NodeDiagnosticsChannelInstanceExternal : JsAny {
    val name: String?
    val hasSubscribers: Boolean

    fun publish(message: JsAny?)
    fun subscribe(onMessage: JsAny)
    fun unsubscribe(onMessage: JsAny)
}

internal external interface NodeTracingChannelSubscribersExternal : JsAny {
    var start: JsAny
    var end: JsAny
    var asyncStart: JsAny
    var asyncEnd: JsAny
    var error: JsAny
}

internal external interface NodeTracingChannelExternal : JsAny {
    val hasSubscribers: Boolean
    val start: NodeDiagnosticsChannelInstanceExternal
    val end: NodeDiagnosticsChannelInstanceExternal
    val asyncStart: NodeDiagnosticsChannelInstanceExternal
    val asyncEnd: NodeDiagnosticsChannelInstanceExternal
    val error: NodeDiagnosticsChannelInstanceExternal

    fun traceSync(fn: JsAny, context: JsAny)
    fun subscribe(subscribers: NodeTracingChannelSubscribersExternal)
    fun unsubscribe(subscribers: NodeTracingChannelSubscribersExternal)
}

internal external interface NodeDiagnosticsChannelExternal : JsAny {
    fun channel(name: String): NodeDiagnosticsChannelInstanceExternal
    fun hasSubscribers(name: String): Boolean
    fun subscribe(name: String, onMessage: JsAny)
    fun unsubscribe(name: String, onMessage: JsAny)
    fun tracingChannel(name: String): NodeTracingChannelExternal
}

internal external interface NodeVmScriptOptionsExternal : JsAny {
    var filename: String
    var lineOffset: Int
    var columnOffset: Int
    var timeout: Double
    var breakOnSigint: Boolean
}

internal external interface NodeVmScriptExternal : JsAny {
    fun runInContext(contextifiedSandbox: JsAny, options: NodeVmScriptOptionsExternal): JsAny?
    fun runInThisContext(options: NodeVmScriptOptionsExternal): JsAny?
}

internal external interface NodeVmExternal : JsAny {
    val Script: JsAny

    fun createContext(sandbox: JsAny): JsAny
    fun isContext(maybeContext: JsAny): Boolean
    fun runInNewContext(code: String, contextObject: JsAny, options: NodeVmScriptOptionsExternal): JsAny?
    fun runInThisContext(code: String, options: NodeVmScriptOptionsExternal): JsAny?
}

internal external interface NodeV8HeapStatsExternal : JsAny {
    val total_heap_size: Double
    val total_heap_size_executable: Double
    val total_physical_size: Double
    val total_available_size: Double
    val used_heap_size: Double
    val heap_size_limit: Double
    val malloced_memory: Double
    val peak_malloced_memory: Double
    val external_memory: Double
}

internal external interface NodeV8HeapSpaceStatsExternal : JsAny {
    val space_name: String?
    val space_size: Double
    val space_used_size: Double
    val space_available_size: Double
    val physical_space_size: Double
}

internal external interface NodeV8External : JsAny {
    fun getHeapStatistics(): NodeV8HeapStatsExternal
    fun getHeapSpaceStatistics(): JsAny?
    fun serialize(value: JsAny?): JsAny
    fun deserialize(buffer: JsAny): JsAny?
    fun setFlagsFromString(flags: String)
    fun takeCoverage()
    fun stopCoverage()
}

internal external interface NodeInspectorNotificationExternal : JsAny {
    val method: String?
    val params: JsAny?
}

internal external interface NodeInspectorSessionExternal : NodeEventEmitterExternal {
    fun connect()
    fun disconnect()
    fun post(method: String, cb: JsAny)
    fun post(method: String, params: JsAny, cb: JsAny)
}

internal external interface NodeInspectorExternal : JsAny {
    val Session: JsAny

    fun open(port: Int, host: String, wait: Boolean)
    fun close()
    fun url(): String?
    fun waitForDebugger()
}

internal external interface NodeModuleHookHandleExternal : JsAny {
    fun deregister()
}

internal external interface NodeModuleHooksOptionsExternal : JsAny {
    var resolve: JsAny
    var load: JsAny
}

internal external interface NodeModuleResolveContextExternal : JsAny {
    val parentURL: String?
}

internal external interface NodeModuleResolveResultExternal : JsAny {
    var url: String
    var shortCircuit: Boolean
}

internal external interface NodeModuleLoadResultExternal : JsAny {
    var source: String
    var format: String
    var shortCircuit: Boolean
}

internal external interface NodeModuleLoaderExternal : JsAny {
    val builtinModules: JsAny?

    fun isBuiltin(moduleName: String): Boolean
    fun createRequire(filename: String): JsAny
    fun registerHooks(hooks: NodeModuleHooksOptionsExternal): NodeModuleHookHandleExternal?
    fun syncBuiltinESMExports()
}
