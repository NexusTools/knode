package com.nexustools.knode.model

import com.nexustools.knode.api.KNodeWebReadableSource
import com.nexustools.knode.api.KNodeWebTransformer
import com.nexustools.knode.api.KNodeWebWritableSink
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.io.KNodeTransform
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.promise.KNodePromise

@JestSuite("KNodeModelsAndIoContracts")
val knodeModelsAndIoContractsSuite: JestSuiteNode = jestSuite("KNodeModelsAndIoContracts") {
    describe("KNode models and IO default interface contracts") {
        it("constructsAllCommonModelsWithDefaultsAndValidatesConstants") {
            expect(KNodeAsyncHookCallbacks().init).toBeNull()
            expect(KNodeClusterSettings().args).toEqual(emptyList<String>())
            val cpu = KNodeCpuInfo("arm64", 3200, KNodeCpuTimes(1L, 0L, 2L, 3L, 0L))
            expect(cpu.times.idle).toBe(3L)
            expect(KNodeCryptoKeyPair("pub", "priv").publicKeyPem).toBe("pub")
            expect(KNodeDgramOptions().type).toBe(KNodeDgramSocketType.UDP4)
            expect(KNodeDgramRemoteInfo("127.0.0.1", "IPv4", 8080, 12).port).toBe(8080)
            expect(KNodeDgramSocketType.UDP6.value).toBe("udp6")
            expect(KNodeDnsLookupAddress("::1", 6).family).toBe(6)
            expect(KNodeDnsLookupOptions().all).toBe(false)
            expect(KNodeDnsMxRecord("mx.example", 10).priority).toBe(10)
            expect(KNodeDnsRecordWithTtl("1.2.3.4").ttl).toBeNull()
            expect(KNodeDnsServiceInfo("host", "http").service).toBe("http")
            expect(KNodeDnsSoaRecord("ns", "admin", 1L, 2, 3, 4, 5).serial).toBe(1L)
            expect(KNodeDnsSrvRecord("srv", 443, 1, 5).port).toBe(443)
            expect(KNodeExecOptions().killSignal).toBe("SIGTERM")
            expect(KNodeExecResult(KNodeBuffer.EMPTY, KNodeBuffer.EMPTY).stdout.length).toBe(0)

            val reqInit = KNodeFetchRequestInit()
            expect(reqInit.method).toBe("GET")
            expect(reqInit.cache).toBe(KNodeFetchRequestInit.CACHE_DEFAULT)
            expect(KNodeFetchRequestInit.invalidCacheModeException(KNodeFetchRequestInit.CACHE_NO_STORE)).toBeNull()
            val invalidCacheErr = KNodeFetchRequestInit.invalidCacheModeException("bogus-cache")
            expect(invalidCacheErr).toBeNotNull()
            expect(invalidCacheErr!!.code).toBe("ERR_INVALID_ARG_VALUE")

            expect(KNodeFsConstants.O_CREAT).toBe(64)
            expect(KNodeFsDirent("f.txt", "/tmp", isFile = true, isDirectory = false).isSocket).toBe(false)
            expect(KNodeFsMkdirOptions().mode).toBe(0x1FF)
            expect(KNodeFsReadStreamOptions().highWaterMark).toBe(65536)
            expect(KNodeFsReaddirOptions().encoding).toBe(KNodeBufferEncoding.UTF8)
            expect(KNodeFsRmOptions().retryDelayMs).toBe(100L)
            expect(KNodeFsStats(isFile = true, isDirectory = false).blksize).toBe(4096L)
            expect(KNodeFsWatchEvent("change", "a.txt").filename).toBe("a.txt")
            expect(KNodeFsWatchOptions().persistent).toBe(true)
            expect(KNodeFsWriteStreamOptions().flags).toBe("w")

            expect(KNodeHttp2Constants.NGHTTP2_NO_ERROR).toBe(0)
            expect(KNodeHttp2Settings().headerTableSize).toBe(4096)
            expect(KNodeHttp2ServerOptions().settings.enablePush).toBe(true)
            expect(KNodeHttp2SessionOptions().settings.maxConcurrentStreams).toBe(100)
            expect(KNodeHttpRequestOptions().method).toBe("GET")
            expect(KNodeHttpServerOptions().keepAliveTimeoutMs).toBe(5000L)
            expect(KNodeHttpsRequestOptions().http.method).toBe("GET")
            expect(KNodeHttpsServerOptions().tls.rejectUnauthorized).toBe(true)
            expect(KNodeKeyPairOptions().modulusLength).toBe(2048)
            expect(KNodeModuleHooks().resolve).toBeNull()
            expect(KNodeNetConnectOptions().host).toBe("127.0.0.1")
            expect(KNodeNetListenOptions().backlog).toBe(511)
            expect(KNodeNetServerOptions().allowHalfOpen).toBe(false)
            expect(KNodeNetworkInterfaceInfo("127.0.0.1", "255.0.0.0", "IPv4", "00:00:00:00:00:00", true).internal).toBe(true)
            expect(KNodeParsedPath().base).toBe("")
            expect(KNodePerformanceEntry("mark", "mark", 1.0, 0.0).name).toBe("mark")
            expect(KNodeQuerystringOptions().maxKeys).toBe(1000)

            val writtenChunks = mutableListOf<KNodeBuffer>()
            var disposedFlag = false
            val defaultDisp = object : KNodeDisposable {
                override fun dispose() {
                    disposedFlag = true
                }
            }
            expect(defaultDisp.isDisposed).toBe(false)
            defaultDisp.dispose()
            expect(disposedFlag).toBe(true)

            val duplex = object : KNodeTransform {
                override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
                override val isReadable: Boolean = true
                override val isPaused: Boolean = false
                override val isEnded: Boolean = false
                override val bytesRead: Long = 0L
                override val isWritable: Boolean = true
                override val isFinished: Boolean = false
                override val bytesWritten: Long = 0L
                override var highWaterMark: Int = 1024
                override var isDisposed: Boolean = false
                override fun read(maxBytes: Int): KNodePromise<KNodeBuffer?> = KNodePromise.resolve(KNodeBuffer.alloc(maxBytes.coerceAtMost(2)))
                override fun readAll(): KNodePromise<KNodeBuffer> = KNodePromise.resolve(KNodeBuffer.EMPTY)
                override fun pause() = this
                override fun resume() = this
                override fun unshift(buffer: KNodeBuffer) {}
                override fun pipe(destination: KNodeWritable, endDestination: Boolean): KNodePromise<Long> {
                    if (endDestination) destination.end()
                    return KNodePromise.resolve(0L)
                }
                override fun write(buffer: KNodeBuffer): Boolean {
                    writtenChunks.add(buffer)
                    return true
                }
                override fun flush(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
                override fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> = KNodePromise.resolve(Unit)
                override fun onData(listener: (KNodeBuffer) -> Unit): KNodeDisposable = defaultDisp
                override fun onEnd(listener: () -> Unit): KNodeDisposable = defaultDisp
                override fun onDrain(listener: () -> Unit): KNodeDisposable = defaultDisp
                override fun onFinish(listener: () -> Unit): KNodeDisposable = defaultDisp
                override fun onError(listener: (Throwable) -> Unit): KNodeDisposable = defaultDisp
                override fun onClose(listener: () -> Unit): KNodeDisposable = defaultDisp
                override fun close(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
                override fun dispose() { isDisposed = true }
                override fun transform(chunk: KNodeBuffer): KNodePromise<KNodeBuffer?> = KNodePromise.resolve(chunk)
                override fun flushTransform(): KNodePromise<KNodeBuffer?> = KNodePromise.resolve(null)
            }
            expect((duplex as KNodeDuplex).allowHalfOpen).toBe(true)
            expect(duplex.read().await()?.length).toBe(2)
            expect(duplex.pipe(duplex).await()).toBe(0L)
            expect(duplex.write(byteArrayOf(1, 2, 3))).toBe(true)
            expect(duplex.write("hi")).toBe(true)
            expect(writtenChunks.size).toBe(2)
            expect(duplex.fail(IllegalStateException("fail"))).toBe(duplex)
            expect(duplex.isDisposed).toBe(true)

            expect(KNodeReadlineOptions(input = duplex).prompt).toBe("> ")
            expect(KNodeScryptOptions().cost).toBe(16384)
            expect(KNodeSocketAddress("127.0.0.1", "IPv4", 80).port).toBe(80)
            expect(KNodeSpawnOptions().killSignal).toBe("SIGTERM")
            expect(KNodeSpawnSyncResult(1, KNodeBuffer.EMPTY, KNodeBuffer.EMPTY, 0).pid).toBe(1)
            expect(KNodeStreamOptions().autoDestroy).toBe(true)
            expect(KNodeTlsConnectOptions().servername).toBe("127.0.0.1")
            expect(KNodeTlsOptions().rejectUnauthorized).toBe(true)
            expect(KNodeTlsPeerCertificate().subject).toEqual(emptyMap<String, String>())
            expect(KNodeUserInfo(1000, 1000, "u", "/home/u").username).toBe("u")
            expect(KNodeUtilInspectOptions().maxArrayLength).toBe(100)
            expect(KNodeV8HeapSpaceStatistics("new", 1, 2, 3, 4).spaceName).toBe("new")
            expect(KNodeV8HeapStatistics(1, 2, 3, 4, 5, 6, 7, 8, 9).heapSizeLimit).toBe(6L)
            expect(KNodeVmScriptOptions().filename).toBe("evalmachine.<anonymous>")
            expect(KNodeWebStreamReadResult(null, true).done).toBe(true)
            expect(KNodeWorkerOptions().argv).toEqual(emptyList<String>())
            expect(KNodeZlibConstants.Z_DEFAULT_COMPRESSION).toBe(-1)
            expect(KNodeZlibOptions().windowBits).toBe(15)

            // WebStreams default interface methods
            val src = object : KNodeWebReadableSource {}
            expect(src.start({}, {}, {})).toBeNull()
            expect(src.pull({}, {}, {})).toBeNull()
            expect(src.cancel()).toBeNull()
            val xf = object : KNodeWebTransformer {}
            expect(xf.start {}).toBeNull()
            expect(xf.transform(KNodeBuffer.EMPTY) {}).toBeNull()
            expect(xf.flush {}).toBeNull()
            val sink = object : KNodeWebWritableSink {}
            expect(sink.start()).toBeNull()
            expect(sink.write(KNodeBuffer.EMPTY)).toBeNull()
            expect(sink.close()).toBeNull()
            expect(sink.abort()).toBeNull()
        }
    }
}
