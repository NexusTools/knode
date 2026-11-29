package com.nexustools.knode.modules.workerthreads

import com.nexustools.knode.api.KNodeMessagePort
import com.nexustools.knode.loop.KNodeEventLoop

internal data class WorkerContextState(
    val threadId: Int,
    val workerData: Any?,
    val parentPort: KNodeMessagePort?,
    val workerLoop: KNodeEventLoop
)
