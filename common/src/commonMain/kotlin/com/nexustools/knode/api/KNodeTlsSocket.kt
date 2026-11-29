package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeTlsPeerCertificate

/**
 * Encrypted TLS socket extending [KNodeNetSocket].
 */
interface KNodeTlsSocket : KNodeNetSocket {
    val encrypted: Boolean
    val authorized: Boolean
    val authorizationError: String?
    val alpnProtocol: String?

    fun getPeerCertificate(detailed: Boolean = false): KNodeTlsPeerCertificate?
    fun getProtocol(): String?
    fun getCipher(): String?
    fun onSecureConnect(listener: () -> Unit): KNodeDisposable
}
