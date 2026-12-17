package com.nexustools.knode.modules.punycode

import com.nexustools.knode.api.KNodePunycodeModule

/**
 * RFC 3492 Punycode encoder, decoder, and IDNA domain converter implementing [KNodePunycodeModule].
 */
expect object KNodePunycode : KNodePunycodeModule {
    val ucs2: PunycodeUcs2
}
