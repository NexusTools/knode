package com.nexustools.knode.jest.snapshot

import platform.posix.mkdir

internal actual fun nativePosixMkdir(path: String): Int = mkdir(path)
