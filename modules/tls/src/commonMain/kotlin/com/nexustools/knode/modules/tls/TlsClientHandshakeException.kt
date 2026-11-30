package com.nexustools.knode.modules.tls

/**
 * Internal wrapper indicating a per-client TLS handshake failure in an accepting listener.
 */
internal class TlsClientHandshakeException(cause: Throwable) : Exception(cause.message, cause)
