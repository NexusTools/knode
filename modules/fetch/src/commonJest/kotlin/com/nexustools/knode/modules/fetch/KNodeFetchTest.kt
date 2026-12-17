package com.nexustools.knode.modules.fetch

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.model.KNodeHttpsServerOptions
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.modules.http.KNodeHttp
import com.nexustools.knode.modules.https.KNodeHttps
import com.nexustools.knode.modules.net.KNodeNet
import com.nexustools.knode.modules.stream.KNodeStream
import com.nexustools.knode.modules.tls.KNodeTls
import com.nexustools.knode.modules.tls.PemCertParser
import com.nexustools.knode.modules.zlib.KNodeZlib
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeout

@JestSuite("KNodeFetch")
val knodeFetchSuite = jestSuite("KNodeFetch") {
    afterEach {
        KNodeModuleRegistry.clear()
    }

    it("FetchHeaders, FetchUrlResolver, and FetchResponse clone/bodyUsed semantics work") {
        val hdrs = FetchHeaders(mapOf("X-Custom" to " one "))
        hdrs.append("x-custom", "two")
        expect(hdrs.has("X-CUSTOM")).toBe(true)
        expect(hdrs.get("x-custom")).toBe("one, two")
        hdrs.set("X-Custom", "replaced")
        expect(hdrs.get("x-custom")).toBe("replaced")
        hdrs.set("Accept", "application/json")
        expect(hdrs.keys()).toEqual(listOf("x-custom", "accept"))
        expect(hdrs.values()).toEqual(listOf("replaced", "application/json"))
        expect(hdrs.entries().size).toBe(2)
        hdrs.delete("ACCEPT")
        expect(hdrs.has("accept")).toBe(false)

        // FetchUrlResolver parsing & redirect resolution
        val parts = FetchUrlResolver.parse("https://example.com:8443?k=v#frag")
        expect(parts.scheme).toBe("https")
        expect(parts.authority).toBe("example.com:8443")
        expect(parts.path).toBe("/?k=v")
        expect { FetchUrlResolver.parse("no-scheme") }.toThrow(KNodeException::class)
        expect { FetchUrlResolver.parse("ftp://host/file") }.toThrow(KNodeException::class)
        expect { FetchUrlResolver.parse("http:///empty-auth") }.toThrow(KNodeException::class)

        val base = "https://example.com/dir/sub/page?q=1"
        expect(FetchUrlResolver.resolveRedirect(base, "https://other.com/x")).toBe("https://other.com/x")
        expect(FetchUrlResolver.resolveRedirect(base, "//cdn.example.com/a")).toBe("https://cdn.example.com/a")
        expect(FetchUrlResolver.resolveRedirect(base, "/root")).toBe("https://example.com/root")
        expect(FetchUrlResolver.resolveRedirect(base, "?next=2")).toBe("https://example.com/dir/sub/page?next=2")
        expect(FetchUrlResolver.resolveRedirect(base, "rel.html")).toBe("https://example.com/dir/sub/rel.html")

        // FetchResponse null body & bodyUsed / clone errors
        val emptyResp = FetchResponse(204, "No Content", "http://127.0.0.1/", false, hdrs, null)
        expect(emptyResp.ok).toBe(true)
        expect(emptyResp.body).toBeNull()
        val emptyClone = emptyResp.clone()
        expect(emptyResp.arrayBuffer().await().length).toBe(0)
        expect(emptyResp.bodyUsed).toBe(true)
        expect { emptyResp.clone() }.toThrow(KNodeException::class)
        var doubleUseErr: Throwable? = null
        try {
            emptyResp.text().await()
        } catch (err: Throwable) {
            doubleUseErr = err
        }
        expect((doubleUseErr as? KNodeException)?.code).toBe("ERR_BODY_USED")
        expect(emptyClone.text().await()).toBe("")

        // FetchResponse streaming clone
        val src = KNodeStream.readableFromBuffer(KNodeBuffer.from("stream-payload"))
        val streamedResp = FetchResponse(200, "OK", "http://127.0.0.1/", false, hdrs, src)
        val cloned = streamedResp.clone()
        expect(streamedResp.text().await()).toBe("stream-payload")
        expect(cloned.bytes().await().toString()).toBe("stream-payload")
    }

    it("fetch handles redirects, gzip decompression, POST body, and clone") {
        KNodeModuleRegistry.registerProvider(KNodeFetchModuleProvider)
        expect(KNode.fetch).toBe(KNodeFetch)
        expect(KNode.isModuleLoaded(KNodeModuleId.FETCH)).toBe(true)

        if (!KNodeFetch.isNativeBackend()) {
            expect { KNodeFetch.createHeaders(mapOf("X-Custom" to "one")) }
                .toThrow(KNodeModuleNotEnabledException::class)
            expect { KNodeFetch.fetch("http://127.0.0.1:80/test") }
                .toThrow(KNodeModuleNotEnabledException::class)
            return@it
        }

        val hdrs = KNodeFetch.createHeaders(mapOf("X-Custom" to "one"))
        hdrs.append("x-custom", "two")
        expect(hdrs.has("X-CUSTOM")).toBe(true)
        expect(hdrs.get("x-custom")).toBe("one, two")

        val server = KNodeHttp.createServer { req, res ->
            val path = req.url ?: "/"
            val chunks = mutableListOf<String>()
            req.onData { buf -> chunks.add(buf.toString()) }
            req.onEnd {
                when (path) {
                    "/redirect" -> {
                        res.writeHead(302, headers = mapOf("Location" to "/target"))
                        res.end()
                    }
                    "/target" -> {
                        val gz = KNodeZlib.gzipSync(KNodeBuffer.from("fetched-gzip-ok"))
                        res.writeHead(
                            200,
                            headers = mapOf(
                                "Content-Encoding" to "gzip",
                                "Content-Length" to gz.length.toString()
                            )
                        )
                        res.end(gz)
                    }
                    "/echo" -> {
                        res.writeHead(200)
                        res.end(KNodeBuffer.from("${req.method}:${req.headers["x-tag"]}:${chunks.joinToString("")}"))
                    }
                    else -> {
                        res.writeHead(404)
                        res.end(KNodeBuffer.from("not-found"))
                    }
                }
            }
        }

        var redirectedFlag = false
        var finalUrl = ""
        var clonedText1 = ""
        var clonedText2 = ""
        var postText = ""
        var manualStatus = 0
        val done = CompletableDeferred<Unit>()

        server.onError { err ->
            server.close()
            if (!done.isCompleted) done.completeExceptionally(err)
        }
        server.listen(0, "127.0.0.1") {
            val port = server.address()!!.port
            val baseUrl = "http://127.0.0.1:$port"
            var pending = 3

            fun doneOne(err: Throwable? = null) {
                if (err != null && !done.isCompleted) {
                    server.close()
                    done.completeExceptionally(err)
                    return
                }
                pending--
                if (pending == 0) {
                    server.close()
                        .then { if (!done.isCompleted) done.complete(Unit) }
                        .catchError { closeErr -> if (!done.isCompleted) done.completeExceptionally(closeErr) }
                }
            }

            KNodeFetch.fetch("$baseUrl/redirect").thenCompose { resp ->
                expect(resp.ok).toBe(true)
                redirectedFlag = resp.redirected
                finalUrl = resp.url
                val clone = resp.clone()
                resp.text().thenCompose { t1 ->
                    clonedText1 = t1
                    expect(resp.bodyUsed).toBe(true)
                    clone.text().then { t2 ->
                        clonedText2 = t2
                        doneOne()
                    }
                }
            }.catchError { err ->
                doneOne(err)
            }

            KNodeFetch.fetch(
                "$baseUrl/echo",
                KNodeFetchRequestInit(
                    method = "POST",
                    headers = mapOf("X-Tag" to "fetch-post"),
                    body = KNodeBuffer.from("payload-body")
                )
            ).thenCompose { resp ->
                resp.text().then { t ->
                    postText = t
                    doneOne()
                }
            }.catchError { err ->
                doneOne(err)
            }

            KNodeFetch.fetch(
                "$baseUrl/redirect",
                KNodeFetchRequestInit(redirect = "manual")
            ).then { resp ->
                manualStatus = resp.status
                expect(resp.redirected).toBe(false)
                doneOne()
            }.catchError { err ->
                doneOne(err)
            }
        }

        try {
            withTimeout(15_000L) { done.await() }
        } finally {
            server.close()
        }

        expect(redirectedFlag).toBe(true)
        expect(finalUrl.endsWith("/target")).toBe(true)
        expect(clonedText1).toBe("fetched-gzip-ok")
        expect(clonedText2).toBe("fetched-gzip-ok")
        expect(postText).toBe("POST:fetch-post:payload-body")
        expect(manualStatus).toBe(302)
    }

    it("fetch handles redirect=error, max redirect depth, deflate, HEAD, and AbortSignal") {
        if (!KNodeFetch.isNativeBackend()) {
            expect { KNodeFetch.fetch("http://127.0.0.1:80/test") }
                .toThrow(KNodeModuleNotEnabledException::class)
            return@it
        }

        val (deflateText, headText, redirectErrCode, loopErrCode, abortErrCode) = runOnDefaultLoopNoManualRun {
            val server = KNodeHttp.createServer { req, res ->
                when (req.url) {
                    "/deflate" -> {
                        val df = KNodeZlib.deflateSync(KNodeBuffer.from("deflated-ok"))
                        res.writeHead(200, headers = mapOf("Content-Encoding" to "deflate", "Content-Length" to df.length.toString()))
                        res.end(df)
                    }
                    "/head" -> {
                        res.writeHead(200, headers = mapOf("Content-Length" to "12"))
                        res.end()
                    }
                    "/redir-loop" -> {
                        res.writeHead(302, headers = mapOf("Location" to "/redir-loop"))
                        res.end()
                    }
                    else -> {
                        res.writeHead(404)
                        res.end()
                    }
                }
            }
            try {
                val listening = CompletableDeferred<Int>()
                server.listen(0, "127.0.0.1") { listening.complete(server.address()!!.port) }
                val port = listening.await()
                val base = "http://127.0.0.1:$port"

                val dfResp = KNodeFetch.fetch("$base/deflate").await()
                val dfBody = dfResp.text().await()

                val hdResp = KNodeFetch.fetch("$base/head", KNodeFetchRequestInit(method = "HEAD")).await()
                val hdBody = hdResp.text().await()

                var rErrCode: String? = null
                try {
                    KNodeFetch.fetch("$base/redir-loop", KNodeFetchRequestInit(redirect = "error")).await()
                } catch (err: KNodeException) {
                    rErrCode = err.code
                }

                var lErrCode: String? = null
                try {
                    KNodeFetch.fetch("$base/redir-loop").await()
                } catch (err: KNodeException) {
                    lErrCode = err.code
                }

                val abortCtrl = KNodeAbortController().apply {
                    abort(KNodeException("fetch-aborted", code = "ABORT_ERR"))
                }
                var aErrCode: String? = null
                try {
                    KNodeFetch.fetch("$base/deflate", KNodeFetchRequestInit(signal = abortCtrl.signal)).await()
                } catch (err: KNodeException) {
                    aErrCode = err.code
                }

                listOf(dfBody, hdBody, rErrCode.orEmpty(), lErrCode.orEmpty(), aErrCode.orEmpty())
            } finally {
                server.close().await()
            }
        }

        expect(deflateText).toBe("deflated-ok")
        expect(headText).toBe("")
        expect(redirectErrCode).toBe("ERR_FETCH_REDIRECT")
        expect(loopErrCode).toBe("ERR_FETCH_TOO_MANY_REDIRECTS")
        expect(abortErrCode).toBe("ABORT_ERR")
    }

    it("HTTP GET and POST JSON with Content-Length work in Dispatchers.Default coroutine without manual loop.run()") {
        if (!KNodeFetch.isNativeBackend()) {
            expect { KNodeFetch.fetch("http://127.0.0.1:80/test") }
                .toThrow(KNodeModuleNotEnabledException::class)
            return@it
        }
        val (getStatus, getBody, postStatus, postBody) = runOnDefaultLoopNoManualRun {
            val server = KNodeHttp.createServer { req, res ->
                val chunks = mutableListOf<String>()
                req.onData { buf -> chunks.add(buf.toString()) }
                req.onEnd {
                    val bodyOut = when (req.url) {
                        "/get-json" -> """{"ok":true,"method":"${req.method}"}"""
                        "/post-json" -> {
                            val reqLen = req.headers["content-length"] ?: "missing"
                            val payload = chunks.joinToString("")
                            """{"len":"$reqLen","body":$payload}"""
                        }
                        else -> "{}"
                    }
                    val bytes = bodyOut.encodeToByteArray()
                    res.writeHead(
                        200,
                        headers = mapOf(
                            "Content-Type" to "application/json",
                            "Content-Length" to bytes.size.toString()
                        )
                    )
                    res.end(KNodeBuffer.wrap(bytes))
                }
            }
            try {
                val listening = CompletableDeferred<Int>()
                server.listen(0, "127.0.0.1") {
                    listening.complete(server.address()!!.port)
                }
                val port = listening.await()
                val base = "http://127.0.0.1:$port"

                val getResp = KNodeFetch.fetch("$base/get-json").await()
                val getText = getResp.text().await()

                val jsonPayload = """{"hello":"world"}"""
                val postResp = KNodeFetch.fetch(
                    "$base/post-json",
                    KNodeFetchRequestInit(
                        method = "POST",
                        headers = mapOf("Content-Type" to "application/json"),
                        body = KNodeBuffer.from(jsonPayload)
                    )
                ).await()
                val postText = postResp.text().await()

                listOf(getResp.status.toString(), getText, postResp.status.toString(), postText)
            } finally {
                server.close().await()
            }
        }

        expect(getStatus).toBe("200")
        expect(getBody).toBe("""{"ok":true,"method":"GET"}""")
        expect(postStatus).toBe("200")
        expect(postBody).toBe("""{"len":"17","body":{"hello":"world"}}""")
    }

    it("HTTP 401 JSON error response preserves status and JSON error body without manual loop.run()") {
        if (!KNodeFetch.isNativeBackend()) {
            expect { KNodeFetch.fetch("http://127.0.0.1:80/test") }
                .toThrow(KNodeModuleNotEnabledException::class)
            return@it
        }
        val (status, ok, body) = runOnDefaultLoopNoManualRun {
            val server = KNodeHttp.createServer { _, res ->
                val payload = """{"error":"unauthorized","code":401}"""
                val bytes = payload.encodeToByteArray()
                res.writeHead(
                    401,
                    statusMessage = "Unauthorized",
                    headers = mapOf(
                        "Content-Type" to "application/json",
                        "Content-Length" to bytes.size.toString()
                    )
                )
                res.end(KNodeBuffer.wrap(bytes))
            }
            try {
                val listening = CompletableDeferred<Int>()
                server.listen(0, "127.0.0.1") {
                    listening.complete(server.address()!!.port)
                }
                val port = listening.await()
                val resp = KNodeFetch.fetch("http://127.0.0.1:$port/auth").await()
                val text = resp.text().await()
                Triple(resp.status, resp.ok, text)
            } finally {
                server.close().await()
            }
        }

        expect(status).toBe(401)
        expect(ok).toBe(false)
        expect(body).toBe("""{"error":"unauthorized","code":401}""")
    }

    it("gzip decompression and redirect following complete without manual loop.run()") {
        if (!KNodeFetch.isNativeBackend()) {
            expect { KNodeFetch.fetch("http://127.0.0.1:80/test") }
                .toThrow(KNodeModuleNotEnabledException::class)
            return@it
        }
        val (redirected, url, text) = runOnDefaultLoopNoManualRun {
            val server = KNodeHttp.createServer { req, res ->
                when (req.url) {
                    "/start" -> {
                        res.writeHead(302, headers = mapOf("Location" to "/gz"))
                        res.end()
                    }
                    "/gz" -> {
                        val gz = KNodeZlib.gzipSync(KNodeBuffer.from("auto-pump-gzip-ok"))
                        res.writeHead(
                            200,
                            headers = mapOf(
                                "Content-Encoding" to "gzip",
                                "Content-Length" to gz.length.toString()
                            )
                        )
                        res.end(gz)
                    }
                    else -> {
                        res.writeHead(404)
                        res.end()
                    }
                }
            }
            try {
                val listening = CompletableDeferred<Int>()
                server.listen(0, "127.0.0.1") {
                    listening.complete(server.address()!!.port)
                }
                val port = listening.await()
                val resp = KNodeFetch.fetch("http://127.0.0.1:$port/start").await()
                val body = resp.text().await()
                Triple(resp.redirected, resp.url, body)
            } finally {
                server.close().await()
            }
        }

        expect(redirected).toBe(true)
        expect(url.endsWith("/gz")).toBe(true)
        expect(text).toBe("auto-pump-gzip-ok")
    }

    it("HTTPS/TLS loopback fetch completes without manual loop.run() and enforces certificate trust") {
        if (!KNodeFetch.isNativeBackend()) {
            expect { KNodeFetch.fetch("https://127.0.0.1:443/secret") }
                .toThrow(KNodeModuleNotEnabledException::class)
            return@it
        }
        if (!isTlsSupported()) {
            expect { KNodeTls.createServer(KNodeTlsOptions()) }
                .toThrow(KNodeUnsupportedCapabilityException::class)
            return@it
        }
        val (certPem, keyPem) = generateSelfSignedRsaCertSuspend("localhost")
        val (untrustedRejected, status, body) = runOnDefaultLoopNoManualRun {
            val server = KNodeHttps.createServer(
                KNodeHttpsServerOptions(
                    tls = KNodeTlsOptions(
                        cert = KNodeBuffer.from(certPem),
                        key = KNodeBuffer.from(keyPem)
                    )
                )
            ) { req, res ->
                val payload = "https-fetch:${req.method}:${req.url}".encodeToByteArray()
                res.writeHead(
                    200,
                    headers = mapOf("Content-Length" to payload.size.toString())
                )
                res.end(KNodeBuffer.wrap(payload))
            }
            try {
                val listening = CompletableDeferred<Int>()
                server.listen(0, "127.0.0.1") {
                    listening.complete(server.address()!!.port)
                }
                val port = listening.await()

                var rejectedUntrusted = false
                try {
                    KNodeFetch.fetch("https://127.0.0.1:$port/secret").await()
                } catch (_: KNodeException) {
                    rejectedUntrusted = true
                }

                val extraCa = KNodeTls.registerExtraCa(KNodeBuffer.from(certPem))
                try {
                    val resp = KNodeFetch.fetch("https://127.0.0.1:$port/secret").await()
                    val text = resp.text().await()
                    Triple(rejectedUntrusted, resp.status, text)
                } finally {
                    extraCa.dispose()
                }
            } finally {
                server.close().await()
            }
        }

        expect(untrustedRejected).toBe(true)
        expect(status).toBe(200)
        expect(body).toBe("https-fetch:GET:/secret")
    }

    it("connection refused rejects fetch promise promptly without hanging") {
        if (!KNodeFetch.isNativeBackend()) {
            expect { KNodeFetch.fetch("http://127.0.0.1:80/test") }
                .toThrow(KNodeModuleNotEnabledException::class)
            return@it
        }
        val rejected = runOnDefaultLoopNoManualRun {
            val probe = KNodeHttp.createServer()
            val boundPort = CompletableDeferred<Int>()
            probe.listen(0, "127.0.0.1") {
                boundPort.complete(probe.address()!!.port)
            }
            val unusedPort = boundPort.await()
            probe.close().await()

            var caught: Throwable? = null
            try {
                KNodeFetch.fetch("http://127.0.0.1:$unusedPort/unreachable").await()
            } catch (err: Throwable) {
                caught = err
            }
            caught
        }

        expect(rejected).toBeNotNull()
    }

    it("KNodeFetchRequestInit.cache defaults to 'default', preserves valid modes, and enforces only-if-cached / invalid-mode errors") {
        expect(KNodeFetchRequestInit().cache).toBe("default")
        expect(KNodeFetchRequestInit.VALID_CACHE_MODES).toEqual(
            setOf("default", "no-store", "reload", "no-cache", "force-cache", "only-if-cached")
        )
        expect(KNodeFetchRequestInit(cache = "no-store").cache).toBe("no-store")

        if (!KNodeFetch.isNativeBackend()) {
            expect { KNodeFetch.fetch("http://127.0.0.1:80/test", KNodeFetchRequestInit(cache = "reload")) }
                .toThrow(KNodeModuleNotEnabledException::class)
            return@it
        }

        val (invalidCode, onlyIfCachedCode, modesResults) = runOnDefaultLoopNoManualRun {
            var requestCount = 0
            val server = KNodeHttp.createServer { req, res ->
                requestCount++
                val payload = "hit-$requestCount:${req.url}".encodeToByteArray()
                res.writeHead(200, headers = mapOf("Content-Length" to payload.size.toString()))
                res.end(KNodeBuffer.wrap(payload))
            }
            try {
                val listening = CompletableDeferred<Int>()
                server.listen(0, "127.0.0.1") { listening.complete(server.address()!!.port) }
                val port = listening.await()
                val base = "http://127.0.0.1:$port"

                var badCode: String? = null
                try {
                    KNodeFetch.fetch("$base/item", KNodeFetchRequestInit(cache = "invalid-mode")).await()
                } catch (err: KNodeException) {
                    badCode = err.code
                }

                var oicCode: String? = null
                try {
                    KNodeFetch.fetch("$base/item", KNodeFetchRequestInit(cache = "only-if-cached")).await()
                } catch (err: KNodeException) {
                    oicCode = err.code
                }

                val bodies = listOf("default", "no-store", "reload", "no-cache", "force-cache").map { mode ->
                    KNodeFetch.fetch("$base/item", KNodeFetchRequestInit(cache = mode)).await().text().await()
                }
                Triple(badCode.orEmpty(), oicCode.orEmpty(), bodies)
            } finally {
                server.close().await()
            }
        }

        expect(invalidCode).toBe("ERR_INVALID_ARG_VALUE")
        expect(onlyIfCachedCode).toBe("ERR_FETCH_ONLY_IF_CACHED")
        expect(modesResults).toEqual(
            listOf(
                "hit-1:/item",
                "hit-2:/item",
                "hit-3:/item",
                "hit-4:/item",
                "hit-5:/item"
            )
        )
    }

    it("KNodeFetch rejects immediately on pre-head 0-byte EOF, post-head abort, and corrupt/truncated gzip bodies") {
        if (!KNodeFetch.isNativeBackend()) return@it

        // 1. Pre-head 0-byte EOF rejects fetch() immediately instead of hanging
        val preHeadErr = runOnDefaultLoopNoManualRun(timeoutMs = 5_000L) {
            val rawServer = KNodeNet.createServer { raw ->
                raw.onError { }
                raw.destroy()
            }
            try {
                val portDef = CompletableDeferred<Int>()
                rawServer.listen(0, "127.0.0.1") { portDef.complete(rawServer.address()!!.port) }
                val port = portDef.await()
                var caught: KNodeException? = null
                try {
                    KNodeFetch.fetch("http://127.0.0.1:$port/eof").await()
                } catch (err: KNodeException) {
                    caught = err
                }
                caught
            } finally {
                rawServer.close().await()
            }
        }
        expect(preHeadErr is KNodeException).toBe(true)
        expect((preHeadErr as KNodeException).code).toBe("ECONNRESET")

        // 2. Corrupt/truncated gzip body rejects response.text() immediately
        val gzipErr = runOnDefaultLoopNoManualRun(timeoutMs = 5_000L) {
            val rawServer = KNodeNet.createServer { raw ->
                raw.onError { }
                raw.onData {
                    val header = ("HTTP/1.1 200 OK\r\nContent-Encoding: gzip\r\nContent-Length: 4\r\nConnection: close\r\n\r\n").encodeToByteArray()
                    val badGzip = byteArrayOf(0x1f, 0x8b.toByte(), 0x08, 0x00)
                    raw.end(KNodeBuffer.wrap(header + badGzip))
                }
            }
            try {
                val portDef = CompletableDeferred<Int>()
                rawServer.listen(0, "127.0.0.1") { portDef.complete(rawServer.address()!!.port) }
                val port = portDef.await()
                val resp = KNodeFetch.fetch("http://127.0.0.1:$port/bad-gzip").await()
                var caught: KNodeException? = null
                try {
                    resp.text().await()
                } catch (err: KNodeException) {
                    caught = err
                }
                caught
            } finally {
                rawServer.close().await()
            }
        }
        expect(gzipErr).toBeNotNull()

        // 3. Aborting via KNodeAbortController after headers rejects response.text() immediately
        val abortErr = runOnDefaultLoopNoManualRun(timeoutMs = 5_000L) {
            var heldRaw: com.nexustools.knode.api.KNodeNetSocket? = null
            val server = KNodeNet.createServer { raw ->
                heldRaw = raw
                raw.onError { }
                raw.onData {
                    val hdr = "HTTP/1.1 200 OK\r\nContent-Encoding: gzip\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n"
                    raw.write(KNodeBuffer.from(hdr))
                }
            }
            try {
                val portDef = CompletableDeferred<Int>()
                server.listen(0, "127.0.0.1") { portDef.complete(server.address()!!.port) }
                val port = portDef.await()
                val controller = KNodeAbortController()
                val resp = KNodeFetch.fetch(
                    "http://127.0.0.1:$port/abort-mid-body",
                    KNodeFetchRequestInit(signal = controller.signal)
                ).await()
                val bodyPromise = resp.text()
                controller.abort(KNodeException("Aborted mid-body", code = "ABORT_ERR"))
                var caught: KNodeException? = null
                try {
                    bodyPromise.await()
                } catch (err: KNodeException) {
                    caught = err
                }
                caught
            } finally {
                heldRaw?.destroy()
                server.close().await()
            }
        }
        expect(abortErr is KNodeException).toBe(true)
        expect((abortErr as KNodeException).code).toBe("ABORT_ERR")
    }

    it("KNodeFetch handles split TLS chunked gzip responses and reports truncated chunk EOF cleanly") {
        if (!KNodeFetch.isNativeBackend() || !isTlsSupported()) return@it

        val (certPem, keyPem) = generateSelfSignedRsaCertSuspend("localhost")
        val (splitBody, truncErr) = runOnDefaultLoopNoManualRun(timeoutMs = 15_000L) {
            val gzipPayload = KNodeZlib.gzipSync(
                KNodeBuffer.from("""{"status":"success","items":[1,2,3]}""")
            ).toByteArray()
            val half = gzipPayload.size / 2
            val chunk1Data = gzipPayload.copyOfRange(0, half)
            val chunk2Data = gzipPayload.copyOfRange(half, gzipPayload.size)

            val tlsServer = KNodeTls.createServer(
                KNodeTlsOptions(
                    cert = KNodeBuffer.from(certPem),
                    key = KNodeBuffer.from(keyPem),
                    alpnProtocols = listOf("http/1.1")
                )
            ) { socket ->
                val reqBuf = StringBuilder()
                socket.onError { }
                socket.onData { buf ->
                    reqBuf.append(buf.toString())
                    val text = reqBuf.toString()
                    if (!text.contains("\r\n\r\n")) return@onData
                    val firstLine = text.substringBefore("\r\n")
                    val path = firstLine.split(' ').getOrNull(1) ?: "/"
                    if (path == "/split-gzip") {
                        val hdr = ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                            "Content-Encoding: gzip\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n")
                            .encodeToByteArray()
                        val c1 = "${chunk1Data.size.toString(16)}\r\n".encodeToByteArray() + chunk1Data + "\r\n".encodeToByteArray()
                        val c2 = "${chunk2Data.size.toString(16)}\r\n".encodeToByteArray() + chunk2Data + "\r\n".encodeToByteArray()
                        val fin = "0\r\n\r\n".encodeToByteArray()
                        socket.write(KNodeBuffer.wrap(hdr + c1))
                        KNodeEventLoop.current().setTimeout(25L) {
                            if (!socket.destroyed) {
                                socket.write(KNodeBuffer.wrap(c2))
                            }
                            KNodeEventLoop.current().setTimeout(25L) {
                                if (!socket.destroyed) {
                                    socket.end(KNodeBuffer.wrap(fin))
                                }
                            }
                        }
                    } else if (path == "/trunc-chunk") {
                        val partialJson = """{"status":"partial"}""".encodeToByteArray()
                        val hdr = ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                            "Transfer-Encoding: chunked\r\nConnection: close\r\n\r\n")
                            .encodeToByteArray()
                        val c1 = "${partialJson.size.toString(16)}\r\n".encodeToByteArray() + partialJson + "\r\n".encodeToByteArray()
                        socket.end(KNodeBuffer.wrap(hdr + c1))
                    }
                }
            }
            val extraCa = KNodeTls.registerExtraCa(KNodeBuffer.from(certPem))
            try {
                val portDef = CompletableDeferred<Int>()
                tlsServer.listen(0, "127.0.0.1") { portDef.complete(tlsServer.address()!!.port) }
                val port = portDef.await()

                val okText = KNodeFetch.fetch("https://127.0.0.1:$port/split-gzip").await().text().await()

                val truncResp = KNodeFetch.fetch("https://127.0.0.1:$port/trunc-chunk").await()
                var caughtTrunc: KNodeException? = null
                try {
                    truncResp.text().await()
                } catch (err: KNodeException) {
                    caughtTrunc = err
                }
                okText to caughtTrunc
            } finally {
                extraCa.dispose()
                tlsServer.close().await()
            }
        }

        expect(splitBody).toBe("""{"status":"success","items":[1,2,3]}""")
        expect(truncErr).toBeNotNull()
        expect(truncErr!!.code).toBe("HPE_INVALID_EOF_STATE")
        expect(truncErr.message?.contains("BODY_CHUNK_SIZE") == true).toBe(true)
    }

    it("fetch strips auth cookies cross-origin, rewrites 303 non-GET/HEAD to GET, and decodes brotli") {
        KNodeModuleRegistry.registerProvider(KNodeFetchModuleProvider)
        if (!KNodeFetch.isNativeBackend()) return@it

        val brotliPayload: KNodeBuffer? = try {
            KNodeZlib.brotliCompressSync(KNodeBuffer.from("brotli-decoded-ok"))
        } catch (_: KNodeUnsupportedCapabilityException) {
            null
        }
        val (put303Result, crossOriginResult, brResult) = runOnDefaultLoopNoManualRun(20_000L) {
            val targetAuth = CompletableDeferred<Map<String, String>>()
            val targetServer = KNodeHttp.createServer { req, res ->
                val seen = LinkedHashMap<String, String>()
                req.headers["authorization"]?.let { seen["authorization"] = it }
                req.headers["cookie"]?.let { seen["cookie"] = it }
                req.headers["proxy-authorization"]?.let { seen["proxy-authorization"] = it }
                seen["x-keep"] = req.headers["x-keep"].orEmpty()
                if (!targetAuth.isCompleted) targetAuth.complete(seen)
                res.writeHead(200, headers = mapOf("Content-Type" to "text/plain"))
                res.end(KNodeBuffer.from("cross-ok"))
            }
            val tPortDef = CompletableDeferred<Int>()
            targetServer.listen(0, "127.0.0.1") { tPortDef.complete(targetServer.address()!!.port) }
            val targetPort = tPortDef.await()

            val primaryServer = KNodeHttp.createServer { req, res ->
                when (req.url) {
                    "/put-303" -> {
                        res.writeHead(303, headers = mapOf("Location" to "/landed"))
                        res.end()
                    }
                    "/landed" -> {
                        val bodyBuf = StringBuilder()
                        req.onData { bodyBuf.append(it.toString()) }
                        req.onEnd {
                            val cl = req.headers["content-length"].orEmpty()
                            val ct = req.headers["content-type"].orEmpty()
                            res.writeHead(200)
                            res.end(KNodeBuffer.from("${req.method}|$cl|$ct|$bodyBuf"))
                        }
                    }
                    "/cross-redir" -> {
                        res.writeHead(302, headers = mapOf("Location" to "http://127.0.0.1:$targetPort/final"))
                        res.end()
                    }
                    "/brotli" -> {
                        val compressed = brotliPayload ?: KNodeBuffer.from(byteArrayOf(0x1b, 0x00, 0x00))
                        res.writeHead(
                            200,
                            headers = mapOf(
                                "Content-Encoding" to "br",
                                "Content-Length" to compressed.length.toString()
                            )
                        )
                        res.end(compressed)
                    }
                    else -> {
                        res.writeHead(404)
                        res.end()
                    }
                }
            }
            try {
                val pPortDef = CompletableDeferred<Int>()
                primaryServer.listen(0, "127.0.0.1") { pPortDef.complete(primaryServer.address()!!.port) }
                val pPort = pPortDef.await()
                val base = "http://127.0.0.1:$pPort"

                val putResp = KNodeFetch.fetch(
                    "$base/put-303",
                    KNodeFetchRequestInit(
                        method = "PUT",
                        headers = mapOf("Content-Type" to "application/json"),
                        body = KNodeBuffer.from("""{"x":1}""")
                    )
                ).await().text().await()

                val crossText = KNodeFetch.fetch(
                    "$base/cross-redir",
                    KNodeFetchRequestInit(
                        headers = mapOf(
                            "Authorization" to "Bearer secret-token",
                            "Cookie" to "sid=xyz",
                            "Proxy-Authorization" to "Basic abc",
                            "X-Keep" to "preserved"
                        )
                    )
                ).await().text().await()
                val seenCross = targetAuth.await()

                val brText = if (brotliPayload != null) {
                    KNodeFetch.fetch("$base/brotli").await().text().await()
                } else {
                    var unsupportedErr: KNodeUnsupportedCapabilityException? = null
                    try {
                        KNodeFetch.fetch("$base/brotli").await()
                    } catch (err: KNodeUnsupportedCapabilityException) {
                        unsupportedErr = err
                    }
                    if (unsupportedErr != null) "UNSUPPORTED_BR" else "UNEXPECTED_BR_PASS"
                }
                Triple(putResp, seenCross to crossText, brText)
            } finally {
                primaryServer.close().await()
                targetServer.close().await()
            }
        }

        expect(put303Result).toBe("GET|||")
        expect(crossOriginResult.second).toBe("cross-ok")
        expect(crossOriginResult.first["authorization"]).toBeNull()
        expect(crossOriginResult.first["cookie"]).toBeNull()
        expect(crossOriginResult.first["proxy-authorization"]).toBeNull()
        expect(crossOriginResult.first["x-keep"]).toBe("preserved")
        if (brotliPayload != null) {
            expect(brResult).toBe("brotli-decoded-ok")
        } else {
            expect(brResult).toBe("UNSUPPORTED_BR")
        }
    }
}

private suspend fun <T> runOnDefaultLoopNoManualRun(
    timeoutMs: Long = 15_000L,
    block: suspend CoroutineScope.() -> T
): T = withTimeout(timeoutMs) {
    CoroutineScope(Dispatchers.Default).async {
        val prev = KNodeEventLoop.setCurrent(KNodeEventLoop.default)
        try {
            block()
        } finally {
            KNodeEventLoop.setCurrent(prev)
        }
    }.await()
}

private fun formatUtcTimeFromEpochMillis(epochMillis: Long): String {
    val totalSeconds = epochMillis / 1000L
    val daysSinceEpoch = totalSeconds.floorDiv(86_400L)
    val secOfDay = totalSeconds.mod(86_400L).toInt()
    val z = daysSinceEpoch + 719_468L
    val era = (if (z >= 0L) z else z - 146_096L) / 146_097L
    val doe = (z - era * 146_097L).toInt()
    val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
    val y = yoe + era.toInt() * 400
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val day = doy - (153 * mp + 2) / 5 + 1
    val month = mp + (if (mp < 10) 3 else -9)
    val year = y + (if (month <= 2) 1 else 0)
    val hour = secOfDay / 3600
    val minute = (secOfDay % 3600) / 60
    val second = secOfDay % 60
    fun two(v: Int): String = v.toString().padStart(2, '0')
    return "${two(year % 100)}${two(month)}${two(day)}${two(hour)}${two(minute)}${two(second)}Z"
}

private fun defaultTestCertValidityWindow(): Pair<String, String> {
    val nowMs = KNodeEventLoop.current().hook.currentTimeMillis()
    val dayMs = 86_400_000L
    return formatUtcTimeFromEpochMillis(nowMs - 7L * dayMs) to
        formatUtcTimeFromEpochMillis(nowMs + 365L * dayMs)
}

private suspend fun generateSelfSignedRsaCertSuspend(commonName: String): Pair<String, String> {
    val keyPair = KNodeCrypto.generateKeyPair("rsa", KNodeKeyPairOptions(modulusLength = 2048)).await()
    val spkiDer = PemCertParser.extractPemBlocks(keyPair.publicKeyPem.encodeToByteArray()).first()
    val algSha256Rsa = derTlv(
        0x30,
        derTlv(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B)) +
            byteArrayOf(0x05, 0x00)
    )
    val version = derTlv(0xA0, byteArrayOf(0x02, 0x01, 0x02))
    val serial = derTlv(0x02, byteArrayOf(0x02, 0x34, 0x56, 0x78))
    val rdnCn = derTlv(0x31, derTlv(0x30, derTlv(0x06, byteArrayOf(0x55, 0x04, 0x03)) + derTlv(0x0C, commonName.encodeToByteArray())))
    val name = derTlv(0x30, rdnCn)
    val (defaultFrom, defaultTo) = defaultTestCertValidityWindow()
    val validity = derTlv(
        0x30,
        derTlv(0x17, defaultFrom.encodeToByteArray()) +
            derTlv(0x17, defaultTo.encodeToByteArray())
    )
    val sanVal = derTlv(
        0x30,
        derTlv(0x82, commonName.encodeToByteArray()) +
            derTlv(0x87, byteArrayOf(127, 0, 0, 1))
    )
    val sanExt = derTlv(0x30, derTlv(0x06, byteArrayOf(0x55, 0x1D, 0x11)) + derTlv(0x04, sanVal))
    val basicExt = derTlv(0x30, derTlv(0x06, byteArrayOf(0x55, 0x1D, 0x13)) + derTlv(0x01, byteArrayOf(0xFF.toByte())) + derTlv(0x04, derTlv(0x30, byteArrayOf(0x01, 0x01, 0xFF.toByte()))))
    val ekuVal = derTlv(0x30, derTlv(0x06, byteArrayOf(0x2B, 0x06, 0x01, 0x05, 0x05, 0x07, 0x03, 0x01)))
    val ekuExt = derTlv(0x30, derTlv(0x06, byteArrayOf(0x55, 0x1D, 0x25)) + derTlv(0x04, ekuVal))
    val extensions = derTlv(0xA3, derTlv(0x30, basicExt + ekuExt + sanExt))
    val tbs = derTlv(0x30, version + serial + algSha256Rsa + name + validity + name + spkiDer + extensions)
    val sig = KNodeCrypto.sign("sha256", KNodeBuffer.wrap(tbs), keyPair.privateKeyPem).toByteArray()
    val certDer = derTlv(0x30, tbs + algSha256Rsa + derTlv(0x03, byteArrayOf(0x00) + sig))
    return wrapPemBlock("CERTIFICATE", certDer) to keyPair.privateKeyPem
}

private fun derTlv(tag: Int, content: ByteArray): ByteArray {
    val len = content.size
    val lb = when {
        len < 128 -> byteArrayOf(len.toByte())
        len < 256 -> byteArrayOf(0x81.toByte(), len.toByte())
        else -> byteArrayOf(0x82.toByte(), (len ushr 8).toByte(), len.toByte())
    }
    val out = ByteArray(1 + lb.size + len)
    out[0] = tag.toByte()
    lb.copyInto(out, 1)
    content.copyInto(out, 1 + lb.size)
    return out
}

private fun wrapPemBlock(label: String, der: ByteArray): String {
    val abc = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    val sb = StringBuilder("-----BEGIN $label-----\n")
    var i = 0
    var col = 0
    while (i < der.size) {
        val b0 = der[i].toInt() and 0xFF
        val has1 = i + 1 < der.size
        val has2 = i + 2 < der.size
        val b1 = if (has1) der[i + 1].toInt() and 0xFF else 0
        val b2 = if (has2) der[i + 2].toInt() and 0xFF else 0
        sb.append(abc[(b0 ushr 2) and 0x3F])
        sb.append(abc[((b0 and 0x03) shl 4) or ((b1 ushr 4) and 0x0F)])
        sb.append(if (has1) abc[((b1 and 0x0F) shl 2) or ((b2 ushr 6) and 0x03)] else '=')
        sb.append(if (has2) abc[b2 and 0x3F] else '=')
        col += 4
        if (col >= 64) {
            sb.append('\n')
            col = 0
        }
        i += 3
    }
    if (col > 0) sb.append('\n')
    sb.append("-----END $label-----\n")
    return sb.toString()
}

private fun isTlsSupported(): Boolean = try {
    KNodeTls.getCiphers()
    true
} catch (_: KNodeUnsupportedCapabilityException) {
    false
} catch (_: KNodeModuleNotEnabledException) {
    false
}
