package com.nexustools.knode.modules.fs

import com.nexustools.knode.model.KNodeFsWatchEvent
import com.nexustools.knode.model.KNodeFsWatchOptions

internal expect fun startAppleWatch(
    filename: String,
    options: KNodeFsWatchOptions,
    onEvent: (KNodeFsWatchEvent) -> Unit,
    onError: (Throwable) -> Unit
): FsWatchSession
