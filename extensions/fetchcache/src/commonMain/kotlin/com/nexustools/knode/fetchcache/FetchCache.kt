package com.nexustools.knode.fetchcache

import com.nexustools.knode.api.KNodeFetchHeaders
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.api.KNodeFetchResponse
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.fetchcache.internal.CachedFetchResponse
import com.nexustools.knode.fetchcache.internal.FetchCacheHeadersUtil
import com.nexustools.knode.fetchcache.internal.FetchCachePlatform
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.modules.fetch.FetchHeaders
import com.nexustools.knode.modules.fetch.KNodeFetch
import com.nexustools.knode.modules.stream.Readable
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * RFC 9111 private HTTP response cache wrapping a [KNodeFetchModule] upstream.
 *
 * Features in-memory or persistent disk storage ([FetchCacheStore]), conditional
 * `ETag`/`Last-Modified` revalidation, `Vary` negotiation, `stale-while-revalidate`
 * and `stale-if-error`, concurrent request coalescing, streaming body writes with
 * `maxEntryBytes` enforcement, LRU eviction, WHATWG `RequestInit.cache` modes,
 * synchronous fresh reads via [peekFreshSync], and transparent browser passthrough.
 */
class FetchCache(
    val options: FetchCacheOptions = FetchCacheOptions(),
    private val upstream: KNodeFetchModule = KNodeFetch
) : KNodeFetchModule {
    private sealed interface StreamWriteCommand {
        class Write(val chunk: KNodeBuffer) : StreamWriteCommand
        object End : StreamWriteCommand
        class Error(val error: Throwable) : StreamWriteCommand
    }

    private class CoalescedOutcome(
        val buildResponse: (KNodeEventLoop?) -> KNodeFetchResponse
    )

    private class InFlightRequest(
        val key: String
    ) {
        val lock = KNodePlatformLock()
        val waiters = mutableListOf<CompletableDeferred<CoalescedOutcome>>()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val statsLock = KNodePlatformLock()
    private val inFlightLock = KNodePlatformLock()
    private val inFlightRequests = LinkedHashMap<String, InFlightRequest>()
    private val backgroundRevalidations = LinkedHashSet<Pair<String, String>>()
    private val storeWriteMutex = Mutex()

    private var hitsCount: Long = 0L
    private var missesCount: Long = 0L
    private var revalidationsCount: Long = 0L
    private var swrHitsCount: Long = 0L
    private var sieHitsCount: Long = 0L
    private var storesCount: Long = 0L
    private var evictionsCount: Long = 0L
    private var evictedBytesCount: Long = 0L
    private var bytesStoredCount: Long = 0L

    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.FETCH

    val stats: FetchCacheStats
        get() = statsLock.withLock {
            FetchCacheStats(
                hits = hitsCount,
                misses = missesCount,
                revalidations = revalidationsCount,
                staleWhileRevalidateHits = swrHitsCount,
                staleIfErrorHits = sieHitsCount,
                stores = storesCount,
                evictions = evictionsCount,
                evictedBytes = evictedBytesCount,
                bytesStored = bytesStoredCount
            )
        }

    override fun createHeaders(init: Map<String, String>): KNodeFetchHeaders =
        upstream.createHeaders(init)

    override fun fetch(url: String, init: KNodeFetchRequestInit): KNodePromise<KNodeFetchResponse> {
        val callerLoop = KNodeEventLoop.currentOrNull() ?: KNodeEventLoop.default
        KNodeFetchRequestInit.invalidCacheModeException(init.cache)?.let { err ->
            return KNodePromise.reject(err, callerLoop)
        }
        val initSignal = init.signal
        if (initSignal != null && initSignal.aborted) {
            val reason = initSignal.reason ?: KNodeException("The operation was aborted", code = "ABORT_ERR")
            return KNodePromise.reject(reason, callerLoop)
        }
        if (FetchCachePlatform.isBrowserHttpCacheManaged) {
            return upstream.fetch(url, init).then { resp ->
                CachedFetchResponse.wrap(resp, FetchCacheStatus.BYPASS)
            }
        }
        return KNodePromise.async(scope, callerLoop) {
            executeFetch(url, init, callerLoop)
        }
    }

    /**
     * Synchronously returns a strictly fresh cached response snapshot when backed by a
     * [SynchronousFetchCacheStore], or `null` on miss/staleness/browser targets.
     */
    fun peekFreshSync(
        url: String,
        headers: Map<String, String> = emptyMap()
    ): FetchCacheSnapshot? {
        if (FetchCachePlatform.isBrowserHttpCacheManaged) {
            return null
        }
        val syncStore = options.store as? SynchronousFetchCacheStore
            ?: throw KNodeUnsupportedCapabilityException(
                capability = "SynchronousFetchCacheStore",
                message = "peekFreshSync requires a store implementing SynchronousFetchCacheStore"
            )

        val canonicalUrl = FetchCachePolicy.canonicalizeUrl(url)
        val primaryKey = FetchCachePolicy.primaryKey("GET", canonicalUrl)
        val normalizedReqHeaders = FetchCacheHeadersUtil.normalizeMap(headers)
        val candidates = syncStore.listMetaSync(primaryKey)
        val entry = candidates.firstOrNull { FetchCachePolicy.matchesVary(it, normalizedReqHeaders) }
            ?: return null

        val nowMs = options.clock()
        val action = FetchCachePolicy.evaluateEntry(
            entry = entry,
            requestHeaders = normalizedReqHeaders,
            cacheMode = KNodeFetchRequestInit.CACHE_DEFAULT,
            nowMs = nowMs,
            options = options
        )
        if (action != FetchCachePolicy.EntryAction.FRESH_HIT) {
            return null
        }
        val body = syncStore.readBodySync(entry.primaryKey, entry.variantKey) ?: return null
        val ageSeconds = FetchCachePolicy.computeAgeMs(entry, nowMs) / 1000L
        val contentType = FetchCacheHeadersUtil.getIgnoreCase(entry.headers, "content-type")
        return FetchCacheSnapshot(
            url = entry.finalUrl,
            status = entry.status,
            statusText = entry.statusText,
            headers = entry.headers,
            contentType = contentType,
            body = body,
            storedAtMs = entry.storedAtMs,
            ageSeconds = ageSeconds
        )
    }

    suspend fun evict(url: String) {
        if (FetchCachePlatform.isBrowserHttpCacheManaged) return
        val canonicalUrl = FetchCachePolicy.canonicalizeUrl(url)
        evictCanonicalUrl(canonicalUrl)
    }

    suspend fun invalidate(urlOrPrefix: String) {
        if (FetchCachePlatform.isBrowserHttpCacheManaged) return
        val canonical = FetchCachePolicy.canonicalizeUrl(urlOrPrefix)
        val allEntries = options.store.listMeta(null)
        val nowMs = options.clock()
        for (entry in allEntries) {
            if (entry.url == canonical || entry.url.startsWith(canonical)) {
                options.store.delete(entry.primaryKey, entry.variantKey)
                emitEvent(FetchCacheEvent.Invalidated(entry.url, nowMs))
            }
        }
        recomputeStoredBytes()
    }

    suspend fun clear() {
        if (FetchCachePlatform.isBrowserHttpCacheManaged) return
        options.store.clear()
        statsLock.withLock {
            bytesStoredCount = 0L
        }
    }

    fun close() {
        scope.cancel()
    }

    private suspend fun executeFetch(
        rawUrl: String,
        init: KNodeFetchRequestInit,
        callerLoop: KNodeEventLoop
    ): KNodeFetchResponse {
        val canonicalUrl = FetchCachePolicy.canonicalizeUrl(rawUrl)
        val method = init.method.trim().uppercase()
        val reqHeaders = FetchCacheHeadersUtil.normalizeMap(init.headers)
        val reqCc = FetchCachePolicy.effectiveRequestCacheControl(reqHeaders)
        val cacheableMethod = method in options.cacheableMethods.map { it.uppercase() }
        val bypassStore = init.cache == KNodeFetchRequestInit.CACHE_NO_STORE ||
            (options.respectNoStore && reqCc.noStore)

        if (!cacheableMethod || bypassStore) {
            val resp = withBoundLoop(callerLoop) { upstream.fetch(rawUrl, init) }.await()
            val respHeaders = headersToMap(resp.headers)
            val targets = FetchCachePolicy.invalidationTargets(
                method = method,
                canonicalUrl = canonicalUrl,
                status = resp.status,
                responseHeaders = respHeaders,
                onInvalidHeader = { msg -> options.logger.warn(msg) }
            )
            for (target in targets) {
                evictCanonicalUrl(target)
            }
            return CachedFetchResponse.wrap(resp, FetchCacheStatus.BYPASS)
        }

        val primaryKey = FetchCachePolicy.primaryKey(method, canonicalUrl)

        if (init.cache == KNodeFetchRequestInit.CACHE_ONLY_IF_CACHED) {
            val matched = findMatchingEntry(primaryKey, reqHeaders)
                ?: throw KNodeException(
                    message = "Fetch request with cache='only-if-cached' missed cache for '$canonicalUrl'",
                    code = "ERR_FETCH_ONLY_IF_CACHED"
                )
            val nowMs = options.clock()
            val action = FetchCachePolicy.evaluateEntry(matched, reqHeaders, init.cache, nowMs, options)
            val status = if (action == FetchCachePolicy.EntryAction.FRESH_HIT) {
                FetchCacheStatus.HIT
            } else {
                FetchCacheStatus.STALE
            }
            serveStoredEntry(matched, status, nowMs, callerLoop)?.let { return it }
            throw KNodeException(
                message = "Fetch request with cache='only-if-cached' missed cache for '$canonicalUrl'",
                code = "ERR_FETCH_ONLY_IF_CACHED"
            )
        }

        if (init.cache != KNodeFetchRequestInit.CACHE_RELOAD) {
            val matched = findMatchingEntry(primaryKey, reqHeaders)
            if (matched != null) {
                val nowMs = options.clock()
                val action = FetchCachePolicy.evaluateEntry(matched, reqHeaders, init.cache, nowMs, options)
                when (action) {
                    FetchCachePolicy.EntryAction.FRESH_HIT -> {
                        serveStoredEntry(matched, FetchCacheStatus.HIT, nowMs, callerLoop)?.let { return it }
                    }
                    FetchCachePolicy.EntryAction.FORCE_HIT -> {
                        val isFresh = FetchCachePolicy.computeAgeMs(matched, nowMs) <
                            FetchCachePolicy.computeFreshnessLifetimeMs(matched, options)
                        val cStatus = if (isFresh) FetchCacheStatus.HIT else FetchCacheStatus.STALE
                        serveStoredEntry(matched, cStatus, nowMs, callerLoop)?.let { return it }
                    }
                    FetchCachePolicy.EntryAction.STALE_WHILE_REVALIDATE -> {
                        val resp = serveStoredEntry(matched, FetchCacheStatus.STALE, nowMs, callerLoop, swr = true)
                        if (resp != null) {
                            launchBackgroundRevalidation(matched, rawUrl, init, reqHeaders, callerLoop)
                            return resp
                        }
                    }
                    FetchCachePolicy.EntryAction.REVALIDATE,
                    FetchCachePolicy.EntryAction.STALE_IF_ERROR_ELIGIBLE -> {
                        if (init.cache == KNodeFetchRequestInit.CACHE_DEFAULT && reqCc.onlyIfCached) {
                            throw KNodeException(
                                message = "Fetch request with Cache-Control: only-if-cached requires network revalidation for '$canonicalUrl'",
                                code = "ERR_FETCH_ONLY_IF_CACHED"
                            )
                        }
                    }
                }
            } else if (init.cache == KNodeFetchRequestInit.CACHE_DEFAULT && reqCc.onlyIfCached) {
                throw KNodeException(
                    message = "Fetch request with Cache-Control: only-if-cached missed cache for '$canonicalUrl'",
                    code = "ERR_FETCH_ONLY_IF_CACHED"
                )
            }
        }

        return fetchAndCoalesce(
            rawUrl = rawUrl,
            canonicalUrl = canonicalUrl,
            method = method,
            primaryKey = primaryKey,
            init = init,
            reqHeaders = reqHeaders,
            callerLoop = callerLoop
        )
    }

    private suspend fun fetchAndCoalesce(
        rawUrl: String,
        canonicalUrl: String,
        method: String,
        primaryKey: String,
        init: KNodeFetchRequestInit,
        reqHeaders: Map<String, String>,
        callerLoop: KNodeEventLoop
    ): KNodeFetchResponse {
        val coalesceKey = buildCoalesceKey(primaryKey, init.cache, reqHeaders)
        var isLeader = false
        var waiterDeferred: CompletableDeferred<CoalescedOutcome>? = null
        val flight = inFlightLock.withLock {
            val existing = inFlightRequests[coalesceKey]
            if (existing != null) {
                val d = CompletableDeferred<CoalescedOutcome>()
                existing.lock.withLock {
                    existing.waiters.add(d)
                }
                waiterDeferred = d
                existing
            } else {
                isLeader = true
                InFlightRequest(coalesceKey).also { inFlightRequests[coalesceKey] = it }
            }
        }

        if (!isLeader) {
            val signal = init.signal
            var abortDisp: com.nexustools.knode.io.KNodeDisposable? = null
            if (signal != null) {
                if (signal.aborted) {
                    throw signal.reason ?: KNodeException("The operation was aborted", code = "ABORT_ERR")
                }
                abortDisp = signal.addAbortListener { reason ->
                    waiterDeferred!!.completeExceptionally(reason)
                }
            }
            return try {
                val outcome = waiterDeferred!!.await()
                withBoundLoop(callerLoop) { outcome.buildResponse(callerLoop) }
            } finally {
                abortDisp?.dispose()
            }
        }

        try {
            val candidate = if (init.cache != KNodeFetchRequestInit.CACHE_RELOAD) {
                findMatchingEntry(primaryKey, reqHeaders)
            } else {
                null
            }
            val result = performUpstreamAndPersist(
                rawUrl = rawUrl,
                canonicalUrl = canonicalUrl,
                method = method,
                primaryKey = primaryKey,
                init = init,
                reqHeaders = reqHeaders,
                candidate = candidate,
                flight = flight,
                callerLoop = callerLoop
            )
            return result
        } catch (err: Throwable) {
            val waiters = removeFlightAndTakeWaiters(flight)
            for (w in waiters) {
                w.completeExceptionally(err)
            }
            throw err
        }
    }

    private suspend fun performUpstreamAndPersist(
        rawUrl: String,
        canonicalUrl: String,
        method: String,
        primaryKey: String,
        init: KNodeFetchRequestInit,
        reqHeaders: Map<String, String>,
        candidate: FetchCacheEntry?,
        flight: InFlightRequest,
        callerLoop: KNodeEventLoop
    ): KNodeFetchResponse {
        val outboundHeaders = if (candidate != null) {
            FetchCachePolicy.buildConditionalHeaders(init.headers, candidate)
        } else {
            init.headers
        }

        val abortCtrl = KNodeAbortController()
        val callerSignal = init.signal
        var signalDisp: com.nexustools.knode.io.KNodeDisposable? = null
        if (callerSignal != null) {
            if (callerSignal.aborted) {
                throw callerSignal.reason ?: KNodeException("The operation was aborted", code = "ABORT_ERR")
            }
            signalDisp = callerSignal.addAbortListener { reason ->
                val hasWaiters = flight.lock.withLock { flight.waiters.isNotEmpty() }
                if (!hasWaiters) {
                    abortCtrl.abort(reason)
                }
            }
        }

        val upstreamInit = init.copy(headers = outboundHeaders, signal = abortCtrl.signal)
        val requestSentAtMs = options.clock()
        val upstreamResp = try {
            withBoundLoop(callerLoop) { upstream.fetch(rawUrl, upstreamInit) }.await()
        } catch (err: Throwable) {
            signalDisp?.dispose()
            val nowMs = options.clock()
            val callerAborted = callerSignal?.aborted == true
            if (!callerAborted && candidate != null &&
                FetchCachePolicy.isStaleIfErrorEligible(candidate, reqHeaders, nowMs, options)
            ) {
                val fallback = deliverStaleToAll(candidate, flight, nowMs, "stale-if-error", callerLoop)
                if (fallback != null) return fallback
            }
            throw err
        }
        signalDisp?.dispose()

        val responseReceivedAtMs = options.clock()

        // Check 5xx stale-if-error
        if (upstreamResp.status in 500..599 && candidate != null &&
            FetchCachePolicy.isStaleIfErrorEligible(candidate, reqHeaders, responseReceivedAtMs, options)
        ) {
            drainAndCloseSilently(upstreamResp.body)
            val fallback = deliverStaleToAll(candidate, flight, responseReceivedAtMs, "stale-if-error", callerLoop)
            if (fallback != null) return fallback
        }

        // 304 Not Modified revalidation
        if (upstreamResp.status == 304 && candidate != null) {
            drainAndCloseSilently(upstreamResp.body)
            val resp304Map = headersToMap(upstreamResp.headers)
            val mergedHeaders = FetchCachePolicy.merge304Headers(candidate.headers, resp304Map)
            val updatedEntry = candidate.copy(
                headers = mergedHeaders,
                requestSentAtMs = requestSentAtMs,
                responseReceivedAtMs = responseReceivedAtMs,
                storedAtMs = responseReceivedAtMs,
                lastAccessedAtMs = responseReceivedAtMs
            )
            options.store.updateMeta(updatedEntry)
            statsLock.withLock { revalidationsCount++ }
            emitEvent(FetchCacheEvent.Revalidated(canonicalUrl, responseReceivedAtMs, 304))

            val waiters = removeFlightAndTakeWaiters(flight)
            val totalBranches = 1 + waiters.size
            val branches = createBodyBranchesFromStore(updatedEntry, totalBranches, callerLoop)
            val ageSec = FetchCachePolicy.computeAgeMs(updatedEntry, responseReceivedAtMs) / 1000L

            for (i in waiters.indices) {
                val branch = branches[i + 1]
                waiters[i].complete(
                    CoalescedOutcome {
                        CachedFetchResponse(
                            status = updatedEntry.status,
                            statusText = updatedEntry.statusText,
                            url = updatedEntry.finalUrl,
                            redirected = updatedEntry.redirected,
                            headers = mapToFetchHeaders(updatedEntry.headers),
                            body = branch,
                            cacheStatus = FetchCacheStatus.REVALIDATED,
                            storedAtMs = updatedEntry.storedAtMs,
                            ageSeconds = ageSec
                        )
                    }
                )
            }
            return CachedFetchResponse(
                status = updatedEntry.status,
                statusText = updatedEntry.statusText,
                url = updatedEntry.finalUrl,
                redirected = updatedEntry.redirected,
                headers = mapToFetchHeaders(updatedEntry.headers),
                body = branches[0],
                cacheStatus = FetchCacheStatus.REVALIDATED,
                storedAtMs = updatedEntry.storedAtMs,
                ageSeconds = ageSec
            )
        }

        // Normal upstream response (miss or 2xx replacement)
        val rawRespHeaders = headersToMap(upstreamResp.headers)
        if (candidate != null && upstreamResp.status in 200..299) {
            statsLock.withLock { revalidationsCount++ }
            emitEvent(FetchCacheEvent.Revalidated(canonicalUrl, responseReceivedAtMs, upstreamResp.status))
        } else {
            statsLock.withLock { missesCount++ }
            emitEvent(FetchCacheEvent.Miss(canonicalUrl, responseReceivedAtMs))
        }

        val storable = FetchCachePolicy.isResponseStorable(
            method = method,
            status = upstreamResp.status,
            requestHeaders = reqHeaders,
            responseHeaders = rawRespHeaders,
            cacheMode = init.cache,
            options = options
        )
        val contentLength = FetchCacheHeadersUtil.getIgnoreCase(rawRespHeaders, "content-length")
            ?.trim()
            ?.toLongOrNull()
        val withinLimits = options.maxEntryBytes > 0L &&
            options.maxEntries > 0 &&
            options.maxTotalBytes > 0L &&
            (contentLength == null || contentLength <= options.maxEntryBytes)
        val shouldStore = storable && withinLimits

        val waiters = removeFlightAndTakeWaiters(flight)
        val totalBranches = 1 + waiters.size
        val respStatus = if (candidate != null && upstreamResp.status in 200..299) {
            FetchCacheStatus.REVALIDATED
        } else {
            FetchCacheStatus.MISS
        }

        val origBody = upstreamResp.body
        if (!shouldStore) {
            val branches: List<KNodeReadable?> = if (origBody == null) {
                List(totalBranches) { null }
            } else if (totalBranches == 1) {
                listOf(origBody)
            } else {
                teeReadable(origBody, totalBranches, callerLoop)
            }
            deliverBranchesToWaiters(
                waiters = waiters,
                branches = branches,
                status = upstreamResp.status,
                statusText = upstreamResp.statusText,
                url = upstreamResp.url,
                redirected = upstreamResp.redirected,
                headers = rawRespHeaders,
                cacheStatus = respStatus,
                storedAtMs = null,
                ageSeconds = 0L
            )
            return CachedFetchResponse(
                status = upstreamResp.status,
                statusText = upstreamResp.statusText,
                url = upstreamResp.url,
                redirected = upstreamResp.redirected,
                headers = mapToFetchHeaders(rawRespHeaders),
                body = branches[0],
                cacheStatus = respStatus,
                storedAtMs = null,
                ageSeconds = 0L
            )
        }

        val varyNames = FetchCachePolicy.parseVaryHeaderNames(rawRespHeaders) ?: emptyList()
        val varyHeaders = FetchCachePolicy.buildVaryHeaders(varyNames, reqHeaders)
        val variantKey = FetchCachePolicy.buildVariantKey(varyNames, varyHeaders)
        val storedHeaders = FetchCacheHeadersUtil.stripSetCookie(rawRespHeaders)
        val entryDraft = FetchCacheEntry(
            primaryKey = primaryKey,
            variantKey = variantKey,
            method = method,
            url = canonicalUrl,
            finalUrl = upstreamResp.url,
            redirected = upstreamResp.redirected,
            status = upstreamResp.status,
            statusText = upstreamResp.statusText,
            headers = storedHeaders,
            varyHeaders = varyHeaders,
            requestSentAtMs = requestSentAtMs,
            responseReceivedAtMs = responseReceivedAtMs,
            storedAtMs = responseReceivedAtMs,
            lastAccessedAtMs = responseReceivedAtMs,
            bodySizeBytes = 0L
        )

        val writeTx = options.store.beginWrite(primaryKey, variantKey)
        if (origBody == null) {
            storeWriteMutex.withLock {
                writeTx.commit(entryDraft)
                recordStoreAndEvictLocked(entryDraft)
            }
            val branches = List<KNodeReadable?>(totalBranches) { null }
            deliverBranchesToWaiters(
                waiters = waiters,
                branches = branches,
                status = upstreamResp.status,
                statusText = upstreamResp.statusText,
                url = upstreamResp.url,
                redirected = upstreamResp.redirected,
                headers = rawRespHeaders,
                cacheStatus = respStatus,
                storedAtMs = responseReceivedAtMs,
                ageSeconds = 0L
            )
            return CachedFetchResponse(
                status = upstreamResp.status,
                statusText = upstreamResp.statusText,
                url = upstreamResp.url,
                redirected = upstreamResp.redirected,
                headers = mapToFetchHeaders(rawRespHeaders),
                body = null,
                cacheStatus = respStatus,
                storedAtMs = responseReceivedAtMs,
                ageSeconds = 0L
            )
        }

        val branches = withBoundLoop(callerLoop) { List(totalBranches) { Readable() } }
        pumpAndStoreBody(
            origBody = origBody,
            branches = branches,
            writeTx = writeTx,
            entryDraft = entryDraft
        )

        deliverBranchesToWaiters(
            waiters = waiters,
            branches = branches,
            status = upstreamResp.status,
            statusText = upstreamResp.statusText,
            url = upstreamResp.url,
            redirected = upstreamResp.redirected,
            headers = rawRespHeaders,
            cacheStatus = respStatus,
            storedAtMs = responseReceivedAtMs,
            ageSeconds = 0L
        )
        return CachedFetchResponse(
            status = upstreamResp.status,
            statusText = upstreamResp.statusText,
            url = upstreamResp.url,
            redirected = upstreamResp.redirected,
            headers = mapToFetchHeaders(rawRespHeaders),
            body = branches[0],
            cacheStatus = respStatus,
            storedAtMs = responseReceivedAtMs,
            ageSeconds = 0L
        )
    }

    private fun pumpAndStoreBody(
        origBody: KNodeReadable,
        branches: List<Readable>,
        writeTx: FetchCacheWriteTransaction,
        entryDraft: FetchCacheEntry
    ) {
        val channel = Channel<StreamWriteCommand>(Channel.UNLIMITED)
        scope.launch {
            var writtenBytes = 0L
            var overflowed = false
            var txAborted = false
            try {
                for (cmd in channel) {
                    when (cmd) {
                        is StreamWriteCommand.Write -> {
                            if (!overflowed && !txAborted) {
                                val nextTotal = writtenBytes + cmd.chunk.length.toLong()
                                if (nextTotal > options.maxEntryBytes) {
                                    overflowed = true
                                    txAborted = true
                                    writeTx.abort()
                                } else {
                                    writeTx.writeBody(cmd.chunk)
                                    writtenBytes = nextTotal
                                }
                            }
                        }
                        is StreamWriteCommand.End -> {
                            if (!overflowed && !txAborted) {
                                val committed = entryDraft.copy(bodySizeBytes = writtenBytes)
                                storeWriteMutex.withLock {
                                    writeTx.commit(committed)
                                    recordStoreAndEvictLocked(committed)
                                }
                            }
                            for (b in branches) b.push(null)
                            return@launch
                        }
                        is StreamWriteCommand.Error -> {
                            if (!txAborted) {
                                txAborted = true
                                writeTx.abort()
                            }
                            for (b in branches) b.destroy(cmd.error)
                            return@launch
                        }
                    }
                }
            } catch (err: Throwable) {
                if (!txAborted) {
                    txAborted = true
                    try {
                        writeTx.abort()
                    } catch (abortErr: Throwable) {
                        options.logger.warn("Failed aborting cache write transaction: ${abortErr.message}")
                    }
                }
                for (b in branches) b.destroy(err)
            }
        }

        var streamSettled = false
        fun finishStream(cmd: StreamWriteCommand) {
            if (!streamSettled) {
                streamSettled = true
                channel.trySend(cmd)
                channel.close()
            }
        }

        if (origBody.isEnded) {
            finishStream(StreamWriteCommand.End)
            return
        }

        origBody.onError { err ->
            finishStream(StreamWriteCommand.Error(err))
        }
        origBody.onEnd {
            finishStream(StreamWriteCommand.End)
        }
        origBody.onData { chunk ->
            for (b in branches) {
                b.push(chunk)
            }
            channel.trySend(StreamWriteCommand.Write(chunk))
        }
        if (origBody.isEnded) {
            finishStream(StreamWriteCommand.End)
        } else {
            origBody.resume()
        }
    }

    private fun launchBackgroundRevalidation(
        entry: FetchCacheEntry,
        rawUrl: String,
        init: KNodeFetchRequestInit,
        reqHeaders: Map<String, String>,
        callerLoop: KNodeEventLoop
    ) {
        val bgKey = entry.primaryKey to entry.variantKey
        val shouldStart = inFlightLock.withLock {
            backgroundRevalidations.add(bgKey)
        }
        if (!shouldStart) return

        scope.launch {
            try {
                val outboundHeaders = FetchCachePolicy.buildConditionalHeaders(init.headers, entry)
                val bgInit = init.copy(headers = outboundHeaders, signal = null)
                val sentAt = options.clock()
                val resp = withBoundLoop(callerLoop) { upstream.fetch(rawUrl, bgInit) }.await()
                val recvAt = options.clock()
                if (resp.status == 304) {
                    drainAndCloseSilently(resp.body)
                    val merged = FetchCachePolicy.merge304Headers(entry.headers, headersToMap(resp.headers))
                    val updated = entry.copy(
                        headers = merged,
                        requestSentAtMs = sentAt,
                        responseReceivedAtMs = recvAt,
                        storedAtMs = recvAt,
                        lastAccessedAtMs = recvAt
                    )
                    options.store.updateMeta(updated)
                    statsLock.withLock { revalidationsCount++ }
                    emitEvent(FetchCacheEvent.Revalidated(entry.url, recvAt, 304))
                } else {
                    val rawRespHeaders = headersToMap(resp.headers)
                    val storable = FetchCachePolicy.isResponseStorable(
                        method = entry.method,
                        status = resp.status,
                        requestHeaders = reqHeaders,
                        responseHeaders = rawRespHeaders,
                        cacheMode = KNodeFetchRequestInit.CACHE_DEFAULT,
                        options = options
                    )
                    if (!storable) {
                        drainAndCloseSilently(resp.body)
                    } else {
                        val bodyBytes = resp.bytes().await()
                        if (bodyBytes.length.toLong() <= options.maxEntryBytes) {
                            val varyNames = FetchCachePolicy.parseVaryHeaderNames(rawRespHeaders) ?: emptyList()
                            val varyHeaders = FetchCachePolicy.buildVaryHeaders(varyNames, reqHeaders)
                            val variantKey = FetchCachePolicy.buildVariantKey(varyNames, varyHeaders)
                            val writeTx = options.store.beginWrite(entry.primaryKey, variantKey)
                            try {
                                if (bodyBytes.length > 0) {
                                    writeTx.writeBody(bodyBytes)
                                }
                                val updated = FetchCacheEntry(
                                    primaryKey = entry.primaryKey,
                                    variantKey = variantKey,
                                    method = entry.method,
                                    url = entry.url,
                                    finalUrl = resp.url,
                                    redirected = resp.redirected,
                                    status = resp.status,
                                    statusText = resp.statusText,
                                    headers = FetchCacheHeadersUtil.stripSetCookie(rawRespHeaders),
                                    varyHeaders = varyHeaders,
                                    requestSentAtMs = sentAt,
                                    responseReceivedAtMs = recvAt,
                                    storedAtMs = recvAt,
                                    lastAccessedAtMs = recvAt,
                                    bodySizeBytes = bodyBytes.length.toLong()
                                )
                                storeWriteMutex.withLock {
                                    writeTx.commit(updated)
                                    recordStoreAndEvictLocked(updated)
                                }
                                statsLock.withLock { revalidationsCount++ }
                                emitEvent(FetchCacheEvent.Revalidated(entry.url, recvAt, resp.status))
                            } catch (err: Throwable) {
                                writeTx.abort()
                                throw err
                            }
                        }
                    }
                }
            } catch (err: Throwable) {
                options.logger.warn("Background stale-while-revalidate failed for '${entry.url}': ${err.message}")
            } finally {
                inFlightLock.withLock {
                    backgroundRevalidations.remove(bgKey)
                }
            }
        }
    }

    private suspend fun deliverStaleToAll(
        candidate: FetchCacheEntry,
        flight: InFlightRequest,
        nowMs: Long,
        reason: String,
        callerLoop: KNodeEventLoop
    ): KNodeFetchResponse? {
        val waiters = removeFlightAndTakeWaiters(flight)
        val total = 1 + waiters.size
        val branches = try {
            createBodyBranchesFromStore(candidate, total, callerLoop)
        } catch (err: Throwable) {
            for (w in waiters) w.completeExceptionally(err)
            return null
        }
        val updated = candidate.copy(lastAccessedAtMs = nowMs)
        options.store.updateMeta(updated)
        statsLock.withLock { sieHitsCount++ }
        emitEvent(FetchCacheEvent.StaleServed(candidate.url, nowMs, reason))
        val ageSec = FetchCachePolicy.computeAgeMs(updated, nowMs) / 1000L
        deliverBranchesToWaiters(
            waiters = waiters,
            branches = branches,
            status = updated.status,
            statusText = updated.statusText,
            url = updated.finalUrl,
            redirected = updated.redirected,
            headers = updated.headers,
            cacheStatus = FetchCacheStatus.STALE,
            storedAtMs = updated.storedAtMs,
            ageSeconds = ageSec
        )
        return CachedFetchResponse(
            status = updated.status,
            statusText = updated.statusText,
            url = updated.finalUrl,
            redirected = updated.redirected,
            headers = mapToFetchHeaders(updated.headers),
            body = branches[0],
            cacheStatus = FetchCacheStatus.STALE,
            storedAtMs = updated.storedAtMs,
            ageSeconds = ageSec
        )
    }

    private suspend fun serveStoredEntry(
        entry: FetchCacheEntry,
        cacheStatus: FetchCacheStatus,
        nowMs: Long,
        callerLoop: KNodeEventLoop,
        swr: Boolean = false
    ): KNodeFetchResponse? {
        val body = withBoundLoop(callerLoop) {
            options.store.openBody(entry.primaryKey, entry.variantKey)
        } ?: return null

        val updated = entry.copy(lastAccessedAtMs = nowMs)
        options.store.updateMeta(updated)
        val ageSec = FetchCachePolicy.computeAgeMs(updated, nowMs) / 1000L
        statsLock.withLock {
            if (swr) {
                swrHitsCount++
            } else {
                hitsCount++
            }
        }
        if (swr) {
            emitEvent(FetchCacheEvent.StaleServed(updated.url, nowMs, "stale-while-revalidate"))
        } else {
            emitEvent(FetchCacheEvent.Hit(updated.url, nowMs, ageSec))
        }
        return CachedFetchResponse(
            status = updated.status,
            statusText = updated.statusText,
            url = updated.finalUrl,
            redirected = updated.redirected,
            headers = mapToFetchHeaders(updated.headers),
            body = body,
            cacheStatus = cacheStatus,
            storedAtMs = updated.storedAtMs,
            ageSeconds = ageSec
        )
    }

    private suspend fun createBodyBranchesFromStore(
        entry: FetchCacheEntry,
        count: Int,
        callerLoop: KNodeEventLoop
    ): List<KNodeReadable?> {
        val body = withBoundLoop(callerLoop) {
            options.store.openBody(entry.primaryKey, entry.variantKey)
        } ?: return List(count) { null }
        if (count <= 1) return listOf(body)
        return teeReadable(body, count, callerLoop)
    }

    private fun teeReadable(
        source: KNodeReadable,
        count: Int,
        callerLoop: KNodeEventLoop
    ): List<KNodeReadable> = withBoundLoop(callerLoop) {
        val branches = List(count) { Readable() }
        var ended = false
        fun finish() {
            if (!ended) {
                ended = true
                for (b in branches) b.push(null)
            }
        }
        if (source.isEnded) {
            finish()
        } else {
            source.onError { err ->
                ended = true
                for (b in branches) b.destroy(err)
            }
            source.onEnd { finish() }
            source.onData { chunk ->
                for (b in branches) b.push(chunk)
            }
            if (source.isEnded) {
                finish()
            } else {
                source.resume()
            }
        }
        branches
    }

    private fun deliverBranchesToWaiters(
        waiters: List<CompletableDeferred<CoalescedOutcome>>,
        branches: List<KNodeReadable?>,
        status: Int,
        statusText: String,
        url: String,
        redirected: Boolean,
        headers: Map<String, String>,
        cacheStatus: FetchCacheStatus,
        storedAtMs: Long?,
        ageSeconds: Long
    ) {
        for (i in waiters.indices) {
            val branch = branches[i + 1]
            waiters[i].complete(
                CoalescedOutcome {
                    CachedFetchResponse(
                        status = status,
                        statusText = statusText,
                        url = url,
                        redirected = redirected,
                        headers = mapToFetchHeaders(headers),
                        body = branch,
                        cacheStatus = cacheStatus,
                        storedAtMs = storedAtMs,
                        ageSeconds = ageSeconds
                    )
                }
            )
        }
    }

    private suspend fun recordStoreAndEvictLocked(committed: FetchCacheEntry) {
        val nowMs = options.clock()
        statsLock.withLock {
            storesCount++
        }
        emitEvent(FetchCacheEvent.Stored(committed.url, nowMs, committed.bodySizeBytes))

        val entries = options.store.listMeta(null)
        var totalBytes = entries.sumOf { it.bodySizeBytes }
        var totalCount = entries.size

        if (totalCount > options.maxEntries || totalBytes > options.maxTotalBytes) {
            val sorted = entries.sortedWith(
                compareBy<FetchCacheEntry> {
                    if (it.primaryKey == committed.primaryKey && it.variantKey == committed.variantKey) 1 else 0
                }.thenBy { it.lastAccessedAtMs }.thenBy { it.storedAtMs }
            )
            var evicted = 0L
            var evictedBytes = 0L
            for (victim in sorted) {
                if (totalCount <= options.maxEntries && totalBytes <= options.maxTotalBytes) break
                options.store.delete(victim.primaryKey, victim.variantKey)
                totalCount--
                totalBytes = (totalBytes - victim.bodySizeBytes).coerceAtLeast(0L)
                evicted++
                evictedBytes += victim.bodySizeBytes
                emitEvent(FetchCacheEvent.Evicted(victim.url, nowMs, victim.bodySizeBytes, "lru"))
            }
            statsLock.withLock {
                evictionsCount += evicted
                evictedBytesCount += evictedBytes
                bytesStoredCount = totalBytes
            }
        } else {
            statsLock.withLock {
                bytesStoredCount = totalBytes
            }
        }
    }

    private suspend fun recomputeStoredBytes() {
        val total = options.store.listMeta(null).sumOf { it.bodySizeBytes }
        statsLock.withLock {
            bytesStoredCount = total
        }
    }

    private suspend fun findMatchingEntry(
        primaryKey: String,
        reqHeaders: Map<String, String>
    ): FetchCacheEntry? {
        val entries = options.store.listMeta(primaryKey)
        return entries.firstOrNull { FetchCachePolicy.matchesVary(it, reqHeaders) }
    }

    private suspend fun evictCanonicalUrl(canonicalUrl: String) {
        val nowMs = options.clock()
        for (method in options.cacheableMethods) {
            val pKey = FetchCachePolicy.primaryKey(method, canonicalUrl)
            val entries = options.store.listMeta(pKey)
            for (entry in entries) {
                options.store.delete(entry.primaryKey, entry.variantKey)
                emitEvent(FetchCacheEvent.Invalidated(entry.url, nowMs))
            }
        }
        recomputeStoredBytes()
    }

    private fun removeFlightAndTakeWaiters(flight: InFlightRequest): List<CompletableDeferred<CoalescedOutcome>> {
        inFlightLock.withLock {
            if (inFlightRequests[flight.key] === flight) {
                inFlightRequests.remove(flight.key)
            }
        }
        return flight.lock.withLock {
            val copy = flight.waiters.toList()
            flight.waiters.clear()
            copy
        }
    }

    private fun buildCoalesceKey(
        primaryKey: String,
        cacheMode: String,
        reqHeaders: Map<String, String>
    ): String {
        val sortedHeaders = reqHeaders.entries
            .sortedBy { it.key }
            .joinToString("\n") { "${it.key}:${it.value}" }
        return "$cacheMode\u0000$primaryKey\u0000$sortedHeaders"
    }

    private fun headersToMap(headers: KNodeFetchHeaders): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for ((k, v) in headers.entries()) {
            val key = k.trim().lowercase()
            if (key.isEmpty()) continue
            val prev = out[key]
            out[key] = if (prev == null) v.trim() else "$prev, ${v.trim()}"
        }
        return out
    }

    private fun mapToFetchHeaders(map: Map<String, String>): KNodeFetchHeaders =
        FetchHeaders(map)

    private fun drainAndCloseSilently(body: KNodeReadable?) {
        if (body == null) return
        body.onError { }
        body.onData { }
        body.resume()
        body.dispose()
    }

    private fun emitEvent(event: FetchCacheEvent) {
        options.onEvent?.invoke(event)
    }

    private inline fun <T> withBoundLoop(loop: KNodeEventLoop?, block: () -> T): T {
        if (loop == null) return block()
        val prev = KNodeEventLoop.currentOrNull()
        if (prev === loop) return block()
        KNodeEventLoop.setCurrent(loop)
        return try {
            block()
        } finally {
            KNodeEventLoop.setCurrent(prev)
        }
    }
}
