package com.nexustools.knode.daemon

import com.nexustools.knode.model.KNodeFsMkdirOptions
import com.nexustools.knode.modules.fs.KNodeFs
import com.nexustools.knode.modules.path.KNodePath
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess

/**
 * `jsAndWasmMain` implementation writing atomic PID and status metadata on Node.js runtimes
 * and failing fast in browser runtimes without local filesystem support.
 */
internal actual object PlatformDaemonHostMetadataSupport {
    actual fun writeMetadata(
        contract: DaemonLaunchContract,
        resolvedEndpoint: String,
        state: DaemonLifecycleState
    ) {
        val runtimeDir = contract.runtimeDir.trim()
        if (runtimeDir.isEmpty()) return
        if (!KNodeModuleRegistry.isRegistered(KNodeModuleId.FS) || !KNodeModuleRegistry.isRegistered(KNodeModuleId.PATH)) {
            throw DaemonUnsupportedException(
                "DaemonHost runtimeDir metadata requires a Node.js runtime with node:fs and node:path registered."
            )
        }
        KNodeFs.mkdirSync(runtimeDir, KNodeFsMkdirOptions(recursive = true))
        val pid = KNodeProcess.pid.toLong()
        atomicWriteText(KNodePath.join(runtimeDir, "daemon.pid"), "$pid\n", pid)
        atomicWriteText(
            KNodePath.join(runtimeDir, "daemon.status.json"),
            buildStatusJson(pid, contract, resolvedEndpoint, state),
            pid
        )
    }

    actual fun clearMetadata(contract: DaemonLaunchContract) {
        val runtimeDir = contract.runtimeDir.trim()
        if (runtimeDir.isEmpty()) return
        if (!KNodeModuleRegistry.isRegistered(KNodeModuleId.FS) || !KNodeModuleRegistry.isRegistered(KNodeModuleId.PATH)) {
            return
        }
        val pidPath = KNodePath.join(runtimeDir, "daemon.pid")
        if (KNodeFs.existsSync(pidPath)) {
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
