@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.fs

import platform.posix.stat

internal expect fun linuxStatNlink(st: stat): Long

internal expect fun linuxStatBlksize(st: stat): Long
