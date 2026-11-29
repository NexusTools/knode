package com.nexustools.knode.modules.crypto

import com.nexustools.knode.api.KNodeCryptoModule

/**
 * Built-in `node:crypto` module implementation delegating to the host cryptographic engine.
 */
object KNodeCrypto : KNodeCryptoModule by createPlatformCryptoModule() {
    val webcrypto: WebCrypto by lazy { WebCrypto(this) }
}
