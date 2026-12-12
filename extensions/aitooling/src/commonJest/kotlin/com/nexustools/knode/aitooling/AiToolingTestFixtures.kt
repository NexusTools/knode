package com.nexustools.knode.aitooling

import com.nexustools.knode.api.KNodeFetchHeaders
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.api.KNodeFetchResponse
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.modules.fetch.FetchHeaders
import com.nexustools.knode.promise.KNodePromise
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeout

internal expect fun ensureAiToolingTestPlatformInstalled()

internal expect fun hasWorkingFileSystemForTest(): Boolean

internal expect fun cleanupTestTempDir(dir: String)

internal suspend fun <T> runOnDefaultLoop(
    timeoutMs: Long = 20_000L,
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

internal class ScriptedFetchModule(
    private val handler: (url: String, init: KNodeFetchRequestInit) -> KNodeFetchResponse
) : KNodeFetchModule {
    val requests = mutableListOf<Pair<String, KNodeFetchRequestInit>>()

    override fun fetch(url: String, init: KNodeFetchRequestInit): KNodePromise<KNodeFetchResponse> {
        requests.add(url to init)
        return KNodePromise.resolve(handler(url, init))
    }

    override fun createHeaders(init: Map<String, String>): KNodeFetchHeaders = FetchHeaders(init)
}

internal class ScriptedFetchResponse(
    override val status: Int,
    override val statusText: String = if (status in 200..299) "OK" else "Error",
    override val body: KNodeReadable? = null,
    private val textPayload: String = "",
    override val url: String = "https://example.test/",
    override val redirected: Boolean = false,
    override val headers: KNodeFetchHeaders = FetchHeaders()
) : KNodeFetchResponse {
    override val ok: Boolean
        get() = status in 200..299

    override var bodyUsed: Boolean = false
        private set

    override fun arrayBuffer(): KNodePromise<KNodeBuffer> = bytes()

    override fun bytes(): KNodePromise<KNodeBuffer> {
        bodyUsed = true
        return KNodePromise.resolve(KNodeBuffer.from(textPayload))
    }

    override fun text(): KNodePromise<String> {
        bodyUsed = true
        return KNodePromise.resolve(textPayload)
    }

    override fun clone(): KNodeFetchResponse = ScriptedFetchResponse(
        status = status,
        statusText = statusText,
        body = body,
        textPayload = textPayload,
        url = url,
        redirected = redirected,
        headers = headers
    )
}
