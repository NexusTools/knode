package com.nexustools.knode.daemon

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.model.KNodeFsMkdirOptions
import com.nexustools.knode.modules.fs.KNodeFs
import com.nexustools.knode.modules.path.KNodePath
import com.nexustools.knode.runtime.KNodeProcess

/**
 * Shared helper writing and clearing atomic runtime metadata (`daemon.pid`, `daemon.status.json`)
 * when a [DaemonHost] starts with a non-blank `runtimeDir`.
 */
internal object PlatformDaemonHostMetadataSupport {
    fun writeMetadata(
        contract: DaemonLaunchContract,
        resolvedEndpoint: String,
        state: DaemonLifecycleState
    ) {
        val runtimeDir = contract.runtimeDir.trim()
        if (runtimeDir.isEmpty()) return
        try {
            KNodeFs.mkdirSync(runtimeDir, KNodeFsMkdirOptions(recursive = true))
        } catch (e: KNodeUnsupportedCapabilityException) {
            throw DaemonUnsupportedException(
                message = "DaemonHost runtimeDir metadata requires a runtime with filesystem support.",
                cause = e
            )
        }
        val pid = KNodeProcess.pid.toLong()
        atomicWriteText(KNodePath.join(runtimeDir, "daemon.pid"), "$pid\n", pid)
        atomicWriteText(
            KNodePath.join(runtimeDir, "daemon.status.json"),
            buildStatusJson(pid, contract, resolvedEndpoint, state),
            pid
        )
    }

    fun clearMetadata(contract: DaemonLaunchContract) {
        val runtimeDir = contract.runtimeDir.trim()
        if (runtimeDir.isEmpty()) return
        val pidPath = KNodePath.join(runtimeDir, "daemon.pid")
        val pidExists = try {
            KNodeFs.existsSync(pidPath)
        } catch (_: KNodeUnsupportedCapabilityException) {
            return
        }
        if (pidExists) {
            KNodeFs.unlinkSync(pidPath)
        }
        val statusPath = KNodePath.join(runtimeDir, "daemon.status.json")
        if (KNodeFs.existsSync(statusPath)) {
            val pid = KNodeProcess.pid.toLong()
            atomicWriteText(
                statusPath,
                buildStatusJson(pid, contract, contract.endpointName, DaemonLifecycleState.STOPPED),
                pid
            )
        }
    }

    private fun atomicWriteText(targetPath: String, content: String, pid: Long) {
        val tmpPath = "$targetPath.tmp.$pid"
        KNodeFs.writeTextFileSync(tmpPath, content)
        KNodeFs.renameSync(tmpPath, targetPath)
    }

    private fun buildStatusJson(
        pid: Long,
        contract: DaemonLaunchContract,
        resolvedEndpoint: String,
        state: DaemonLifecycleState
    ): String {
        val parentPidJson = contract.parentPid?.toString() ?: "null"
        return buildString {
            append('{')
            append("\"pid\":").append(pid).append(',')
            append("\"endpoint\":\"").append(escapeJson(contract.endpointName)).append("\",")
            append("\"resolvedEndpoint\":\"").append(escapeJson(resolvedEndpoint)).append("\",")
            append("\"state\":\"").append(state.name).append("\",")
            append("\"supervised\":").append(contract.supervised).append(',')
            append("\"parentPid\":").append(parentPidJson)
            append("}\n")
        }
    }

    private fun escapeJson(value: String): String = buildString(value.length) {
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }
}
