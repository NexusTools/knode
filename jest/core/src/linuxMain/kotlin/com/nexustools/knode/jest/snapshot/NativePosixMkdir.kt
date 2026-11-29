@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.jest.snapshot

import kotlinx.cinterop.convert
import platform.posix.mkdir

internal actual fun nativePosixMkdir(path: String): Int = mkdir(path, 493.convert())
