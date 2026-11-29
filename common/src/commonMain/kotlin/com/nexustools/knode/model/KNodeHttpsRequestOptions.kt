package com.nexustools.knode.model

/**
 * Request options for `https.request` and `https.get`.
 */
data class KNodeHttpsRequestOptions(
    val http: KNodeHttpRequestOptions = KNodeHttpRequestOptions(),
    val tls: KNodeTlsConnectOptions = KNodeTlsConnectOptions()
)
