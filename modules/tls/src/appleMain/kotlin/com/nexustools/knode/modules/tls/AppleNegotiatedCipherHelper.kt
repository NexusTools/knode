@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.tls

import platform.Security.SSLContextRef

internal expect fun appleReadNegotiatedCipherCode(ctx: SSLContextRef): Int?
