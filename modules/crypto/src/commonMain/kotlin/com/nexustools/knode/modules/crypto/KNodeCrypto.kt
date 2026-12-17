package com.nexustools.knode.modules.crypto

import com.nexustools.knode.api.KNodeCryptoModule

/**
 * Built-in `node:crypto` module implementation backed by platform cryptography providers.
 */
expect object KNodeCrypto : KNodeCryptoModule {
    val webcrypto: WebCrypto
}
