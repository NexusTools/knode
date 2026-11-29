package com.nexustools.knode.modules.os

import com.nexustools.knode.api.KNodeOsModule

/**
 * Built-in `node:os` module implementation delegating to the host operating system.
 */
object KNodeOs : KNodeOsModule by createPlatformOsModule()
