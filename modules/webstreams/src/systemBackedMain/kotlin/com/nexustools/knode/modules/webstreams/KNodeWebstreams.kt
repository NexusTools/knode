package com.nexustools.knode.modules.webstreams

import com.nexustools.knode.api.KNodeWebstreamsModule

/**
 * Native/JVM `node:stream/web` implementation backed by [DefaultWebstreamsModule].
 */
actual object KNodeWebstreams : KNodeWebstreamsModule by DefaultWebstreamsModule
