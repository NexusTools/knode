@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.fs

import platform.posix.stat

internal actual fun linuxStatNlink(st: stat): Long = st.st_nlink.toLong()

internal actual fun linuxStatBlksize(st: stat): Long = st.st_blksize.toLong()
