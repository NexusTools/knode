package com.nexustools.knode.modules.punycode

import com.nexustools.knode.api.KNodePunycodeModule

/**
 * Native/JVM `node:punycode` implementation backed by [DefaultPunycodeModule].
 */
actual object KNodePunycode : KNodePunycodeModule by DefaultPunycodeModule {
    actual val ucs2: PunycodeUcs2
        get() = PunycodeUcs2
}
