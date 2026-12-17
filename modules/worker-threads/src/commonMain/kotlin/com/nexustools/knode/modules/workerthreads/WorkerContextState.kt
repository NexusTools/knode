package com.nexustools.knode.modules.workerthreads

import com.nexustools.knode.api.KNodeMessagePort
import com.nexustools.knode.api.KNodeWorker
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.loop.KNodeEventLoop

internal data class WorkerContextState(
    val threadId: Int,
    val workerData: Any?,
    val parentPort: KNodeMessagePort?,
    val workerLoop: KNodeEventLoop,
    val stdout: KNodeWritable? = null,
    val stderr: KNodeWritable? = null
)
