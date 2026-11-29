package com.nexustools.knode.modules.tty

import com.nexustools.knode.api.KNodeTtyModule

/**
 * Built-in `node:tty` module implementation providing TTY detection and terminal streams.
 */
object KNodeTty : KNodeTtyModule by createPlatformTtyModule()
