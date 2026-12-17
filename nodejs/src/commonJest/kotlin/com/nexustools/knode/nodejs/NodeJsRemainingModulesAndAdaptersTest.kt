@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeAsyncHookCallbacks
import com.nexustools.knode.model.KNodeClusterSettings
import com.nexustools.knode.model.KNodeDgramOptions
import com.nexustools.knode.model.KNodeDgramSocketType
import com.nexustools.knode.model.KNodeDnsLookupOptions
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.model.KNodeFsMkdirOptions
import com.nexustools.knode.model.KNodeFsReadStreamOptions
import com.nexustools.knode.model.KNodeFsReaddirOptions
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.model.KNodeFsWatchOptions
import com.nexustools.knode.model.KNodeFsWriteStreamOptions
import com.nexustools.knode.model.KNodeHttp2ServerOptions
import com.nexustools.knode.model.KNodeHttp2SessionOptions
import com.nexustools.knode.model.KNodeHttp2Settings
import com.nexustools.knode.model.KNodeHttpRequestOptions
import com.nexustools.knode.model.KNodeHttpServerOptions
import com.nexustools.knode.model.KNodeHttpsServerOptions
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeNetServerOptions
import com.nexustools.knode.model.KNodeReadlineOptions
import com.nexustools.knode.model.KNodeScryptOptions
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.model.KNodeUtilInspectOptions
import com.nexustools.knode.model.KNodeVmScriptOptions
import com.nexustools.knode.api.KNodeWebReadableSource
import com.nexustools.knode.api.KNodeWebTransformer
import com.nexustools.knode.api.KNodeWebWritableSink
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeZlibOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.js.ExperimentalWasmJsInterop

@JestSuite("NodeJsRemainingModulesAndAdapters")
val nodeJsRemainingModulesAndAdaptersSuite = jestSuite("NodeJsRemainingModulesAndAdapters") {
    describe("NodeJsRemainingModulesAndAdapters") {
        beforeEach {
            KNodeModuleRegistry.clear()
            KNodeNodeJsRuntime.install()
        }

        afterEach {
            KNodeModuleRegistry.clear()
        }

        it("coversFsSyncAsyncFileHandleStreamsAndWatcher") {
            val fs = KNode.fs
            val dir = fs.mkdtemp(KNode.path.join(KNode.os.tmpdir(), "knode-fs-full-")).await()
            try {
                val sub = KNode.path.join(dir, "sub")
                fs.mkdir(sub, KNodeFsMkdirOptions(recursive = true)).await()
                val f1 = KNode.path.join(sub, "a.txt")
                val f2 = KNode.path.join(sub, "b.txt")
                val f3 = KNode.path.join(sub, "c.txt")
                val linkPath = KNode.path.join(sub, "a.link")

                fs.writeTextFile(f1, "alpha").await()
                expect(fs.readTextFile(f1).await()).toBe("alpha")
                expect(fs.readTextFile(f1, KNodeBufferEncoding.LATIN1).await()).toBe("alpha")
                fs.writeTextFile(f1, "616c706861", KNodeBufferEncoding.HEX).await()
                fs.appendFile(f1, KNodeBuffer.from("-beta")).await()
                expect(fs.readTextFileSync(f1)).toBe("alpha-beta")
                expect(fs.readTextFileSync(f1, KNodeBufferEncoding.LATIN1)).toBe("alpha-beta")

                fs.writeTextFileSync(f2, "67616d6d61", KNodeBufferEncoding.HEX)
                fs.appendFileSync(f2, KNodeBuffer.from("-end"))
                expect(fs.readTextFileSync(f2)).toBe("gamma-end")

                fs.access(f1, fs.constants.F_OK).await()
                fs.accessSync(f1, fs.constants.R_OK)
                expect(fs.stat(f1).await().isFile).toBe(true)
                expect(fs.lstat(f1).await().isFile).toBe(true)
                expect(fs.lstatSync(f1).isFile).toBe(true)

                fs.copyFile(f1, f3).await()
                expect(fs.readTextFileSync(f3)).toBe("alpha-beta")
                fs.copyFileSync(f2, f3)
                expect(fs.readTextFileSync(f3)).toBe("gamma-end")

                fs.rename(f3, KNode.path.join(sub, "c2.txt")).await()
                val c2 = KNode.path.join(sub, "c2.txt")
                fs.renameSync(c2, f3)
                expect(fs.existsSync(f3)).toBe(true)

                fs.symlink(f1, linkPath).await()
                expect(fs.lstatSync(linkPath).isSymbolicLink).toBe(true)
                expect(fs.readlink(linkPath).await()).toBe(f1)
                expect(fs.readlinkSync(linkPath)).toBe(f1)
                expect(fs.realpath(linkPath).await().endsWith("a.txt")).toBe(true)
                expect(fs.realpathSync(linkPath).endsWith("a.txt")).toBe(true)

                fs.chmod(f3, 0x1A4).await()
                fs.chmodSync(f3, 0x1A4)
                fs.truncate(f3, 5L).await()
                expect(fs.statSync(f3).size).toBe(5L)
                fs.truncateSync(f3, 3L)
                expect(fs.statSync(f3).size).toBe(3L)

                val names = fs.readdir(sub, KNodeFsReaddirOptions()).await()
                expect(names.contains("a.txt")).toBe(true)
                val dirents = fs.readdirWithFileTypes(sub).await()
                expect(dirents.any { it.name == "a.txt" && it.isFile }).toBe(true)
                val direntsSync = fs.readdirWithFileTypesSync(sub)
                expect(direntsSync.any { it.name == "a.link" && it.isSymbolicLink }).toBe(true)

                // FileHandle
                val fh = fs.open(f3, "r+").await()
                try {
                    expect(fh.fd).toBeGreaterThan(0)
                    expect(fh.isDisposed).toBe(false)
                    expect(fh.writeString("hello-fh", 0L).await()).toBe(8)
                    expect(fh.write(KNodeBuffer.from("!"), 0, 1, 8L).await()).toBe(1)
                    fh.sync().await()
                    fh.datasync().await()
                    expect(fh.stat().await().isFile).toBe(true)

                    val readBuf = KNodeBuffer.alloc(16)
                    val n1 = fh.read(readBuf, 2, 8, 0L).await()
                    expect(n1).toBe(8)
                    expect(readBuf.toString(KNodeBufferEncoding.UTF8, 2, 10)).toBe("hello-fh")

                    val n2 = fh.read(readBuf, 0, 1, 8L).await()
                    expect(n2).toBe(1)
                    expect(readBuf[0]).toBe('!'.code.toByte())

                    val fhReadAll = fs.open(f3, "r").await()
                    expect(fhReadAll.readFile().await().toString()).toBe("hello-fh!")
                    fhReadAll.close().await()

                    fh.truncate(5L).await()
                    expect(fs.statSync(f3).size).toBe(5L)
                } finally {
                    fh.close().await()
                    expect(fh.isDisposed).toBe(true)
                }

                // Sync fd
                val fd = fs.openSync(f3, "r+")
                try {
                    expect(fs.writeSync(fd, KNodeBuffer.from("XY"), 0, 2, 0L)).toBe(2)
                    val b = KNodeBuffer.alloc(5)
                    expect(fs.readSync(fd, b, 0, 5, 0L)).toBe(5)
                    expect(b.toString()).toBe("XYllo")
                } finally {
                    fs.closeSync(fd)
                }

                // File streams + watcher
                val streamFile = KNode.path.join(sub, "stream.txt")
                val ws = fs.createWriteStream(streamFile, KNodeFsWriteStreamOptions())
                ws.write("stream-payload")
                ws.end().await()
                val rs = fs.createReadStream(streamFile, KNodeFsReadStreamOptions())
                expect(rs.readAll().await().toString()).toBe("stream-payload")

                val watcher = fs.watch(sub, KNodeFsWatchOptions()) {}
                watcher.ref().unref()
                watcher.close()
                expect(watcher.isDisposed).toBe(true)

                fs.unlink(linkPath).await()
                fs.unlinkSync(f3)
                val emptyDir = KNode.path.join(dir, "empty1")
                val emptyDir2 = KNode.path.join(dir, "empty2")
                fs.mkdirSync(emptyDir)
                fs.mkdirSync(emptyDir2)
                fs.rmdir(emptyDir).await()
                fs.rmdirSync(emptyDir2)
                expect(fs.existsSync(emptyDir)).toBe(false)
                expect(fs.existsSync(emptyDir2)).toBe(false)
            } finally {
                fs.rm(dir, KNodeFsRmOptions(recursive = true, force = true)).await()
            }
        }

        it("coversStreamAdaptersAndCollapsedDuplexAdapter") {
            val streamMod = KNode.stream
            // Readable from bytes & buffer
            val rBytes = streamMod.readableFromBytes("hello-bytes".encodeToByteArray(), KNodeStreamOptions())
            expect(rBytes.readAll().await().toString()).toBe("hello-bytes")

            val rPaused = streamMod.readableFromBuffer(KNodeBuffer.from("abcdef"))
            rPaused.pause()
            expect(rPaused.isPaused).toBe(true)
            rPaused.unshift(KNodeBuffer.from("00"))
            val chunk = rPaused.read(4).await()
            expect(chunk != null).toBe(true)
            rPaused.resume()
            rPaused.close().await()
            expect(rPaused.isDisposed).toBe(true)

            // Collapsed 1-object NodeJsDuplexAdapter via createPassThrough
            val duplex = streamMod.createPassThrough(KNodeStreamOptions(highWaterMark = 1024))
            expect(duplex is NodeJsDuplexAdapter).toBe(true)
            expect(duplex.allowHalfOpen).toBe(true)
            expect(duplex.isWritable).toBe(true)
            expect(duplex.isReadable).toBe(true)
            expect(duplex.highWaterMark).toBe(1024)
            duplex.highWaterMark = 2048
            expect(duplex.highWaterMark).toBe(2048)
            duplex.byteOrder = KNodeByteOrder.BIG_ENDIAN
            expect(duplex.byteOrder).toBe(KNodeByteOrder.BIG_ENDIAN)

            val sinkChunks = mutableListOf<KNodeBuffer>()
            val memSink = streamMod.createMemoryWritable(KNodeStreamOptions()) { buf ->
                sinkChunks.add(buf)
                KNodePromise.resolve(Unit)
            }
            val pipeDone = duplex.pipe(memSink, endDestination = true)
            duplex.write("part1-")
            duplex.end(KNodeBuffer.from("part2")).await()
            val total = pipeDone.await()
            expect(total).toBe(11L)
            expect(KNodeBuffer.concat(sinkChunks).toString()).toBe("part1-part2")
            expect(duplex.bytesRead).toBe(11L)
            expect(duplex.bytesWritten).toBe(11L)
            expect(duplex.isEnded).toBe(true)
            expect(duplex.isFinished).toBe(true)

            // Null sink & native pipeline & finished
            val src = streamMod.readableFromBuffer(KNodeBuffer.from("pipe-test"))
            val pt = streamMod.createPassThrough()
            pt.write(KNodeBuffer.from("pt-ok"))
            expect(pt.read().await()?.toString()).toBe("pt-ok")
            pt.end().await()
            expect(pt.read().await()).toBeNull()
            streamMod.finished(pt).await()
            val sink = streamMod.nullSink()
            streamMod.pipeline(src, KNode.zlib.createGzip(), KNode.zlib.createGunzip(), destination = sink).await()
            streamMod.finished(sink).await()

            // Non-native pipe & pipeline fallback
            val customOut = StringBuilder()
            val noopDisp = object : KNodeDisposable {
                override var isDisposed: Boolean = false
                override fun dispose() {
                    isDisposed = true
                }
            }
            val customWritable = object : KNodeWritable {
                override var isDisposed: Boolean = false
                override val isWritable: Boolean get() = !isDisposed
                override val isFinished: Boolean get() = isDisposed
                override val bytesWritten: Long get() = customOut.length.toLong()
                override var highWaterMark: Int = 1024
                override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
                override fun write(buffer: KNodeBuffer): Boolean {
                    customOut.append(buffer.toString())
                    return true
                }
                override fun flush(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
                override fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> {
                    finalBuffer?.let { write(it) }
                    isDisposed = true
                    return KNodePromise.resolve(Unit)
                }
                override fun onDrain(listener: () -> Unit): KNodeDisposable = noopDisp
                override fun onFinish(listener: () -> Unit): KNodeDisposable = noopDisp
                override fun onError(listener: (Throwable) -> Unit): KNodeDisposable = noopDisp
                override fun onClose(listener: () -> Unit): KNodeDisposable = noopDisp
                override fun close(): KNodePromise<Unit> {
                    isDisposed = true
                    return KNodePromise.resolve(Unit)
                }
                override fun dispose() { isDisposed = true }
            }
            val src2 = streamMod.readableFromBuffer(KNodeBuffer.from("custom-pipe"))
            streamMod.pipeline(src2, destination = customWritable).await()
            expect(customOut.toString()).toBe("custom-pipe")
            streamMod.finished(customWritable).await()
        }

        it("coversCryptoCipherKeyPairScryptHkdfAndZlibStreams") {
            val crypto = KNode.crypto
            val key = crypto.randomBytes(32)
            val iv = crypto.randomBytes(12)
            val aad = KNodeBuffer.from("auth-data")
            val plain = KNodeBuffer.from("secret-aes-gcm-message")

            val cipher = crypto.createCipheriv("aes-256-gcm", key, iv, authTagLength = 16)
            cipher.setAAD(aad).setAutoPadding(true)
            val enc1 = cipher.update(plain)
            val enc2 = cipher.final()
            val tag = cipher.getAuthTag()
            val ciphertext = KNodeBuffer.concat(listOf(enc1, enc2))

            val decipher = crypto.createDecipheriv("aes-256-gcm", key, iv, authTagLength = 16)
            decipher.setAAD(aad).setAuthTag(tag).setAutoPadding(true)
            val dec = KNodeBuffer.concat(listOf(decipher.update(ciphertext), decipher.final()))
            expect(dec).toEqual(plain)

            val scryptSyncRes = crypto.scryptSync(KNodeBuffer.from("pw"), KNodeBuffer.from("salt"), 16, KNodeScryptOptions(cost = 1024))
            val scryptAsyncRes = crypto.scrypt(KNodeBuffer.from("pw"), KNodeBuffer.from("salt"), 16, KNodeScryptOptions(cost = 1024)).await()
            expect(scryptSyncRes).toEqual(scryptAsyncRes)

            val hkdfSyncRes = crypto.hkdfSync("sha256", KNodeBuffer.from("ikm"), KNodeBuffer.from("salt"), KNodeBuffer.from("info"), 24)
            val hkdfAsyncRes = crypto.hkdf("sha256", KNodeBuffer.from("ikm"), KNodeBuffer.from("salt"), KNodeBuffer.from("info"), 24).await()
            expect(hkdfSyncRes).toEqual(hkdfAsyncRes)

            val pbkSync = crypto.pbkdf2Sync(KNodeBuffer.from("pw"), KNodeBuffer.from("salt"), 100, 16, "sha256")
            expect(pbkSync.length).toBe(16)

            val kp = crypto.generateKeyPair("ed25519", KNodeKeyPairOptions()).await()
            val msg = KNodeBuffer.from("ed25519-msg")
            val sig = crypto.sign(null, msg, kp.privateKeyPem)
            expect(crypto.verify(null, msg, kp.publicKeyPem, sig)).toBe(true)

            // Zlib all codecs + transform streams
            val zlib = KNode.zlib
            val payload = KNodeBuffer.from("zlib-roundtrip-".repeat(6))
            expect(zlib.inflateSync(zlib.deflateSync(payload))).toEqual(payload)
            expect(zlib.inflate(zlib.deflate(payload).await()).await()).toEqual(payload)
            expect(zlib.inflateRawSync(zlib.deflateRawSync(payload))).toEqual(payload)
            expect(zlib.inflateRaw(zlib.deflateRaw(payload).await()).await()).toEqual(payload)
            expect(zlib.brotliDecompress(zlib.brotliCompress(payload).await()).await()).toEqual(payload)

            val gzTx = zlib.createGzip(KNodeZlibOptions())
            val gzPart = gzTx.transform(payload).await()
            val gzRest = gzTx.flushTransform().await()
            val gzFull = KNodeBuffer.concat(listOfNotNull(gzPart, gzRest))
            expect(zlib.gunzipSync(gzFull)).toEqual(payload)

            val gunzipTx = zlib.createGunzip()
            val gunzipPart = gunzipTx.transform(gzFull).await()
            val gunzipRest = gunzipTx.flushTransform().await()
            expect(KNodeBuffer.concat(listOfNotNull(gunzipPart, gunzipRest))).toEqual(payload)

            val defTx = zlib.createDeflate()
            val infTx = zlib.createInflate()
            val dRawTx = zlib.createDeflateRaw()
            val iRawTx = zlib.createInflateRaw()
            val brCTx = zlib.createBrotliCompress()
            val brDTx = zlib.createBrotliDecompress()
            defTx.dispose(); infTx.dispose(); dRawTx.dispose(); iRawTx.dispose(); brCTx.dispose(); brDTx.dispose()
        }

        it("coversHttpNetHttp2FetchTlsHttpsAndDgram") {
            // HTTP server + client + Fetch
            val http = KNode.http
            expect(http.methods.contains("GET")).toBe(true)
            expect(http.statusCodes[200]).toBe("OK")

            val httpServer = http.createServer(KNodeHttpServerOptions()) { req, res ->
                expect(req.httpVersion.isNotEmpty()).toBe(true)
                expect(req.method).toBe("POST")
                expect(req.url).toBe("/echo")
                expect(req.headers["x-test"]).toBe("yes")
                expect(req.rawHeaders.isNotEmpty()).toBe(true)
                req.readAll().then { body ->
                    res.statusCode = 201
                    res.statusMessage = "Created"
                    res.setHeader("X-Reply", "ok")
                    expect(res.getHeader("X-Reply")).toBe("ok")
                    res.setHeader("X-Temp", "1")
                    res.removeHeader("X-Temp")
                    expect(res.getHeader("X-Temp")).toBeNull()
                    res.writeHead(201, "Created", mapOf("Content-Type" to "text/plain"))
                    expect(res.headersSent).toBe(true)
                    res.end(body)
                }
            }
            val httpListen = KNodePromise.withResolvers<Int>(KNodeEventLoop.default)
            httpServer.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1")) {
                httpListen.resolve(httpServer.address()!!.port)
            }
            val httpPort = httpListen.promise.await()

            val httpResp = KNodePromise.withResolvers<Pair<Int?, String>>(KNodeEventLoop.default)
            val req = http.request(
                "http://127.0.0.1:$httpPort/echo",
                KNodeHttpRequestOptions(method = "POST", headers = mapOf("X-Test" to "yes"), timeoutMs = 5000L)
            ) { res ->
                res.readAll().then { buf ->
                    httpResp.resolve(res.statusCode to buf.toString())
                }
            }
            req.setHeader("X-Extra", "v")
            expect(req.getHeader("X-Extra")).toBe("v")
            req.removeHeader("X-Extra")
            req.setTimeout(5000L)
            req.end(KNodeBuffer.from("hello-http"))
            val (code, bodyText) = httpResp.promise.await()
            expect(code).toBe(201)
            expect(bodyText).toBe("hello-http")

            // Fetch against real HTTP server
            val fetchHeaders = KNode.fetch.createHeaders(mapOf("X-Init" to "1"))
            fetchHeaders.append("X-Add", "2")
            fetchHeaders.set("X-Set", "3")
            expect(fetchHeaders.has("X-Set")).toBe(true)
            expect(fetchHeaders.get("X-Set")).toBe("3")
            expect(fetchHeaders.keys().isNotEmpty()).toBe(true)
            expect(fetchHeaders.values().isNotEmpty()).toBe(true)
            expect(fetchHeaders.entries().isNotEmpty()).toBe(true)
            fetchHeaders.delete("X-Add")
            expect(fetchHeaders.has("X-Add")).toBe(false)

            val fResp = KNode.fetch.fetch(
                "http://127.0.0.1:$httpPort/echo",
                KNodeFetchRequestInit(
                    method = "POST",
                    headers = mapOf("X-Test" to "yes"),
                    body = KNodeBuffer.from("fetch-body")
                )
            ).await()
            expect(fResp.status).toBe(201)
            expect(fResp.ok).toBe(true)
            expect(fResp.url.contains("/echo")).toBe(true)
            expect(fResp.redirected).toBe(false)
            expect(fResp.headers.get("content-type")).toBe("text/plain")
            val cloned = fResp.clone()
            expect(fResp.text().await()).toBe("fetch-body")
            expect(cloned.bytes().await().toString()).toBe("fetch-body")
            httpServer.close().await()

            // HTTP2 loopback
            val h2 = KNode.http2
            val h2Server = h2.createServer(KNodeHttp2ServerOptions()) { stream, headers ->
                expect(stream.streamId).toBeGreaterThan(0)
                stream.respond(mapOf(":status" to "200"))
                stream.end(KNodeBuffer.from("h2-ok"))
            }
            val h2Listen = KNodePromise.withResolvers<Int>(KNodeEventLoop.default)
            h2Server.listen(0, "127.0.0.1") { h2Listen.resolve(h2Server.address()!!.port) }
            val h2Port = h2Listen.promise.await()

            val h2Client = h2.connect("http://127.0.0.1:$h2Port", KNodeHttp2SessionOptions(settings = KNodeHttp2Settings()))
            val h2Stream = h2Client.request(mapOf(":method" to "GET", ":path" to "/"), endStream = true)
            val h2Status = KNodePromise.withResolvers<String>(KNodeEventLoop.default)
            h2Stream.onResponseHeaders { hdrs, _ -> h2Status.resolve(hdrs[":status"] ?: "") }
            val h2Body = h2Stream.readAll().await()
            expect(h2Status.promise.await()).toBe("200")
            expect(h2Body.toString()).toBe("h2-ok")
            expect(h2Client.ping().await()).toBeGreaterThan(-1L)
            h2Client.close().await()
            h2Server.close().await()

            // Net server + socket getters
            val netServer = KNode.net.createServer(KNodeNetServerOptions()) { sock ->
                sock.setNoDelay(true).setKeepAlive(true, 100L).setTimeout(5000L).ref().unref().ref()
                expect(sock.localPort != null).toBe(true)
                expect(sock.remoteAddress != null).toBe(true)
                sock.end(KNodeBuffer.from("net-ok"))
            }
            netServer.maxConnections = 16
            expect(netServer.maxConnections).toBe(16)
            val netListen = KNodePromise.withResolvers<Int>(KNodeEventLoop.default)
            netServer.listen(0, "127.0.0.1") { netListen.resolve(netServer.address()!!.port) }
            val netPort = netListen.promise.await()
            expect(netServer.listening).toBe(true)
            expect(netServer.getConnections().await()).toBe(0)
            val netClient = KNode.net.connect(KNodeNetConnectOptions(port = netPort, host = "127.0.0.1"))
            expect(netClient.readAll().await().toString()).toBe("net-ok")
            netClient.closeSocket().await()
            netServer.close().await()

            // TLS & HTTPS lazy surface
            expect(KNode.tls.getCiphers().isNotEmpty()).toBe(true)
            val secCtx = KNode.tls.createSecureContext(KNodeTlsOptions())
            secCtx.dispose()
            expect(secCtx.isDisposed).toBe(true)
            val httpsSrv = KNode.https.createServer(KNodeHttpsServerOptions())
            httpsSrv.close().await()

            // Dgram UDP4 loopback
            val rxSock = KNode.dgram.createSocket(KNodeDgramSocketType.UDP4, KNodeDgramOptions())
            val txSock = KNode.dgram.createSocket(KNodeDgramSocketType.UDP4, KNodeDgramOptions())
            val rxAddr = rxSock.bind(0, "127.0.0.1").await()
            val msgDone = KNodePromise.withResolvers<String>(KNodeEventLoop.default)
            rxSock.onMessage { buf, rinfo ->
                msgDone.resolve("${buf.toString()}:${rinfo.port > 0}")
            }
            txSock.setBroadcast(true)
            txSock.setTTL(64)
            txSock.ref().unref().ref()
            expect(txSock.send(KNodeBuffer.from("udp-hi"), 0, 6, rxAddr.port, "127.0.0.1").await()).toBe(6)
            expect(msgDone.promise.await()).toBe("udp-hi:true")
            txSock.close().await()
            rxSock.close().await()
        }

        it("coversChildProcessWorkerThreadsClusterReadlineConsoleTtyDnsPerfInspectorUtilVmV8ModuleWebStreams") {
            // Child process
            val cp = KNode.childProcess
            val spawnRes = cp.spawnSync("node", listOf("-e", "process.stdout.write('sp-ok')"))
            expect(spawnRes.status).toBe(0)
            expect(spawnRes.stdout.toString()).toBe("sp-ok")
            expect(cp.execSync("node -e \"process.stdout.write('ex-ok')\"").toString()).toBe("ex-ok")
            expect(cp.execFileSync("node", listOf("-e", "process.stdout.write('ef-ok')")).toString()).toBe("ef-ok")
            val exAsync = cp.exec("node -e \"process.stdout.write('exa-ok')\"").await()
            expect(exAsync.stdout.toString()).toBe("exa-ok")
            val efAsync = cp.execFile("node", listOf("-e", "process.stdout.write('efa-ok')")).await()
            expect(efAsync.stdout.toString()).toBe("efa-ok")
            val child = cp.spawn("node", listOf("-e", "process.stdout.write('ch-ok')"))
            expect(child.stdout!!.readAll().await().toString()).toBe("ch-ok")
            child.dispose()

            // Worker threads MessageChannel
            val wt = KNode.workerThreads
            expect(wt.isMainThread).toBe(true)
            expect(wt.threadId).toBe(0)
            val ch = wt.createMessageChannel()
            val portMsg = KNodePromise.withResolvers<String>(KNodeEventLoop.default)
            ch.port2.onMessage { msg -> portMsg.resolve(msg?.toString() ?: "") }
            ch.port1.postMessage("hello-port")
            expect(portMsg.promise.await()).toBe("hello-port")
            ch.dispose()
            expect(ch.isDisposed).toBe(true)

            // Cluster
            expect(KNode.cluster.isPrimary).toBe(true)
            expect(KNode.cluster.isWorker).toBe(false)
            KNode.cluster.setupPrimary(KNodeClusterSettings(silent = false))

            // Readline
            val rlInput = KNode.stream.createPassThrough()
            val rlOutput = KNode.stream.nullSink()
            val rl = KNode.readline.createInterface(KNodeReadlineOptions(input = rlInput, output = rlOutput, prompt = "> "))
            expect(rl.getPrompt()).toBe("> ")
            rl.setPrompt("$ ")
            expect(rl.getPrompt()).toBe("$ ")
            val rlLine = KNodePromise.withResolvers<String>(KNodeEventLoop.default)
            rl.onLine { line -> rlLine.resolve(line) }
            rlInput.write("hello-rl\n")
            expect(rlLine.promise.await()).toBe("hello-rl")
            rl.pause().resume().close()
            rlInput.dispose()

            // Console
            val outBuf = StringBuilder()
            val customStream = KNode.stream.createMemoryWritable { buf ->
                outBuf.append(buf.toString())
                KNodePromise.resolve(Unit)
            }
            val customConsole = KNode.console.createConsole(customStream, customStream)
            customConsole.log("c-%s", "ok")
            customConsole.info("info")
            customConsole.warn("warn")
            customConsole.error("err")
            customConsole.debug("dbg")
            customConsole.assert(true, "unused")
            customConsole.time("t")
            customConsole.timeLog("t", "step")
            customConsole.timeEnd("t")
            customConsole.count("c")
            customConsole.countReset("c")
            customConsole.group("g")
            customConsole.groupEnd()
            KNode.timers.setTimeoutPromise(10L).await()
            expect(outBuf.toString().contains("c-ok")).toBe(true)

            // TTY
            expect(KNode.tty.isatty(-1)).toBe(false)

            // DNS
            expect(KNode.dns.getServers().isNotEmpty()).toBe(true)
            val looked = KNode.dns.lookup("localhost", KNodeDnsLookupOptions(all = true)).await()
            expect(looked.isNotEmpty()).toBe(true)

            // Timers
            val timerFired = KNodePromise.withResolvers<Boolean>(KNodeEventLoop.default)
            val th = KNode.timers.setTimeout(1L) { timerFired.resolve(true) }
            th.ref().unref().ref().refresh()
            expect(timerFired.promise.await()).toBe(true)
            val immFired = KNodePromise.withResolvers<Boolean>(KNodeEventLoop.default)
            val ih = KNode.timers.setImmediate { immFired.resolve(true) }
            ih.ref().unref().ref()
            expect(immFired.promise.await()).toBe(true)
            KNode.timers.setImmediatePromise().await()

            // PerfHooks
            val perf = KNode.perfHooks.performance
            expect(perf.timeOrigin).toBeGreaterThan(0.0)
            expect(perf.now()).toBeGreaterThan(0.0)
            perf.mark("m1")
            perf.mark("m2")
            val meas = perf.measure("m12", "m1", "m2")
            expect(meas.name).toBe("m12")
            expect(perf.getEntriesByName("m12").isNotEmpty()).toBe(true)
            expect(perf.getEntriesByType("measure").isNotEmpty()).toBe(true)
            perf.clearMarks()
            perf.clearMeasures()
            val delayMon = KNode.perfHooks.monitorEventLoopDelay(20)
            delayMon.enable()
            KNode.timers.setTimeoutPromise(5L).await()
            delayMon.disable()
            expect(delayMon.min >= 0L).toBe(true)
            delayMon.reset()
            delayMon.dispose()

            // AsyncHooks
            expect(KNode.asyncHooks.executionAsyncId()).toBeGreaterThan(0L)
            expect(KNode.asyncHooks.triggerAsyncId() >= 0L).toBe(true)
            val hook = KNode.asyncHooks.createHook(KNodeAsyncHookCallbacks())
            hook.enable().disable().dispose()

            // DiagnosticsChannel
            val chName = "knode-diag-test"
            val dch = KNode.diagnosticsChannel.channel(chName)
            var diagVal: Any? = null
            val diagSub = dch.subscribe { msg, _ -> diagVal = msg }
            expect(KNode.diagnosticsChannel.hasSubscribers(chName)).toBe(true)
            dch.publish("diag-ok")
            expect(diagVal).toBe("diag-ok")
            diagSub.dispose()

            val tch = KNode.diagnosticsChannel.tracingChannel("knode-trace-test")
            val traceEvents = mutableListOf<String>()
            val tSub = tch.subscribe(
                onStart = { traceEvents.add("start") },
                onEnd = { traceEvents.add("end") },
                onAsyncStart = { traceEvents.add("asyncStart") },
                onAsyncEnd = { traceEvents.add("asyncEnd") },
                onError = { traceEvents.add("error") }
            )
            expect(tch.traceSync({ 7 }, mutableMapOf("k" to "v"))).toBe(7)
            expect(tch.tracePromise({ KNodePromise.resolve(9) }, mutableMapOf()).await()).toBe(9)
            expect(traceEvents.contains("start")).toBe(true)
            expect(traceEvents.contains("asyncEnd")).toBe(true)
            tSub.dispose()

            // VM, V8, Module, Inspector
            val vmCtx = KNode.vm.createContext(mapOf("a" to 10))
            expect(KNode.vm.isContext(vmCtx)).toBe(true)
            vmCtx.set("b", 32)
            expect(vmCtx.get("b")).toBe(32.0)
            val script = KNode.vm.compileScript("a + b", KNodeVmScriptOptions())
            expect(script.runInContext(vmCtx)).toBe(42.0)
            expect(vmCtx.snapshot().containsKey("a")).toBe(true)

            expect(KNode.v8.getHeapSpaceStatistics().isNotEmpty()).toBe(true)
            val ser = KNode.v8.serialize("hello-v8")
            expect(KNode.v8.deserialize(ser)).toBe("hello-v8")

            expect(KNode.module.builtinModules.contains("fs") || KNode.module.builtinModules.contains("node:fs")).toBe(true)
            val reqFn = KNode.module.createRequire(KNode.path.join(KNode.os.tmpdir(), "dummy.js"))
            expect(reqFn("node:path") != null).toBe(true)

            val sess = KNode.inspector.createSession()
            sess.connect()
            val evalRes = sess.post("Runtime.evaluate", "{\"expression\":\"2+3\"}").await()
            expect(evalRes != null && evalRes.contains("5")).toBe(true)
            sess.disconnect()

            // Util
            expect(KNode.util.inspect(mapOf("x" to 1), KNodeUtilInspectOptions()).contains("x")).toBe(true)
            expect(KNode.util.isDeepStrictEqual(listOf(1, 2), listOf(1, 2))).toBe(true)
            expect(KNode.util.getSystemErrorName(-2).isNotEmpty()).toBe(true)
            expect(KNode.util.getSystemErrorMap().isNotEmpty()).toBe(true)
            val enc = KNode.util.createTextEncoder()
            val dst = KNodeBuffer.alloc(10)
            val (readChars, writtenBytes) = enc.encodeInto("abc", dst)
            expect(readChars).toBe(3)
            expect(writtenBytes).toBe(3)
            expect(dst.toString(KNodeBufferEncoding.UTF8, 0, 3)).toBe("abc")

            // WebStreams
            val wsChunks = mutableListOf<String>()
            val webSrc = KNode.webstreams.createReadableStream(
                object : KNodeWebReadableSource {
                    override fun start(
                        enqueue: (KNodeBuffer) -> Unit,
                        close: () -> Unit,
                        error: (Throwable) -> Unit
                    ): KNodePromise<Unit>? {
                        enqueue(KNodeBuffer.from("ws-1"))
                        close()
                        return null
                    }
                }
            )
            val webTx = KNode.webstreams.createTransformStream(
                object : KNodeWebTransformer {
                    override fun transform(
                        chunk: KNodeBuffer,
                        enqueue: (KNodeBuffer) -> Unit
                    ): KNodePromise<Unit>? {
                        enqueue(KNodeBuffer.from(chunk.toString().uppercase()))
                        return null
                    }
                }
            )
            val webSink = KNode.webstreams.createWritableStream(
                object : KNodeWebWritableSink {
                    override fun write(chunk: KNodeBuffer): KNodePromise<Unit>? {
                        wsChunks.add(chunk.toString())
                        return null
                    }
                }
            )
            webSrc.pipeThrough(webTx).pipeTo(webSink).await()
            expect(wsChunks).toEqual(listOf("WS-1"))

            val qByte = KNode.webstreams.createByteLengthQueuingStrategy(1024)
            expect(qByte.highWaterMark).toBe(1024)
            expect(qByte.size(KNodeBuffer.from("abc"))).toBe(3)
            val qCount = KNode.webstreams.createCountQueuingStrategy(4)
            expect(qCount.highWaterMark).toBe(4)
            expect(qCount.size(KNodeBuffer.from("abc"))).toBe(1)
        }
    }
}
