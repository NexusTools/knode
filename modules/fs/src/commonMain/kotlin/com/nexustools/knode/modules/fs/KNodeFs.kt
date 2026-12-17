package com.nexustools.knode.modules.fs

import com.nexustools.knode.api.KNodeFsModule

/**
 * Built-in `node:fs` module implementation backed by native OS file-system APIs across
 * JVM, Android, Windows Win32, Linux POSIX, Apple Darwin, and JS/Wasm registry targets.
 */
expect object KNodeFs : KNodeFsModule {
    val promises: KNodeFsPromises
}
