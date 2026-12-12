package com.nexustools.knode.daemon

/**
 * Shared command-line and environment launch conventions exchanged between a daemon supervisor
 * and a daemon host process.
 */
data class DaemonLaunchContract(
    val endpointName: String,
    val runtimeDir: String = "",
    val supervised: Boolean = false,
    val parentPid: Long? = null
) {
    fun toArgs(): List<String> {
        val cleanEndpoint = endpointName.trim()
        if (cleanEndpoint.isEmpty()) {
            throw DaemonUnsupportedException("DaemonLaunchContract.endpointName must not be blank.")
        }
        if (parentPid != null && parentPid <= 0L) {
            throw DaemonUnsupportedException("DaemonLaunchContract.parentPid must be positive, got $parentPid.")
        }
        return buildList {
            add(ARG_ENDPOINT)
            add(cleanEndpoint)
            val cleanDir = runtimeDir.trim()
            if (cleanDir.isNotEmpty()) {
                add(ARG_RUNTIME_DIR)
                add(cleanDir)
            }
            if (parentPid != null) {
                add(ARG_PARENT_PID)
                add(parentPid.toString())
            }
        }
    }

    fun toEnv(): Map<String, String> =
        if (supervised) mapOf(ENV_SUPERVISED to "1") else emptyMap()

    companion object {
        const val ARG_ENDPOINT: String = "--knode-daemon-endpoint"
        const val ARG_RUNTIME_DIR: String = "--knode-daemon-runtime-dir"
        const val ARG_PARENT_PID: String = "--knode-daemon-parent-pid"
        const val ENV_SUPERVISED: String = "KNODE_DAEMON_SUPERVISED"

        fun parse(
            args: List<String>,
            env: Map<String, String> = emptyMap(),
            defaultEndpoint: String = ""
        ): DaemonLaunchContract {
            var endpoint: String? = null
            var runtimeDir = ""
            var parentPid: Long? = null

            var i = 0
            while (i < args.size) {
                val arg = args[i]
                when {
                    arg == ARG_ENDPOINT -> {
                        val value = args.getOrNull(i + 1)
                            ?: throw DaemonUnsupportedException("Missing value for $ARG_ENDPOINT.")
                        val trimmed = value.trim()
                        if (trimmed.isEmpty()) {
                            throw DaemonUnsupportedException("Value for $ARG_ENDPOINT must not be blank.")
                        }
                        endpoint = trimmed
                        i += 2
                    }
                    arg.startsWith("$ARG_ENDPOINT=") -> {
                        val trimmed = arg.substringAfter('=').trim()
                        if (trimmed.isEmpty()) {
                            throw DaemonUnsupportedException("Value for $ARG_ENDPOINT must not be blank.")
                        }
                        endpoint = trimmed
                        i += 1
                    }
                    arg == ARG_RUNTIME_DIR -> {
                        val value = args.getOrNull(i + 1)
                            ?: throw DaemonUnsupportedException("Missing value for $ARG_RUNTIME_DIR.")
                        val trimmed = value.trim()
                        if (trimmed.isEmpty()) {
                            throw DaemonUnsupportedException("Value for $ARG_RUNTIME_DIR must not be blank.")
                        }
                        runtimeDir = trimmed
                        i += 2
                    }
                    arg.startsWith("$ARG_RUNTIME_DIR=") -> {
                        val trimmed = arg.substringAfter('=').trim()
                        if (trimmed.isEmpty()) {
                            throw DaemonUnsupportedException("Value for $ARG_RUNTIME_DIR must not be blank.")
                        }
                        runtimeDir = trimmed
                        i += 1
                    }
                    arg == ARG_PARENT_PID -> {
                        val value = args.getOrNull(i + 1)
                            ?: throw DaemonUnsupportedException("Missing value for $ARG_PARENT_PID.")
                        parentPid = parsePositivePid(value)
                        i += 2
                    }
                    arg.startsWith("$ARG_PARENT_PID=") -> {
                        parentPid = parsePositivePid(arg.substringAfter('='))
                        i += 1
                    }
                    else -> i += 1
                }
            }

            val resolvedEndpoint = (endpoint ?: defaultEndpoint.trim()).trim()
            if (resolvedEndpoint.isEmpty()) {
                throw DaemonUnsupportedException(
                    "Daemon endpoint is required via $ARG_ENDPOINT or defaultEndpoint."
                )
            }

            val supervised = parseSupervisedEnv(env[ENV_SUPERVISED])
            return DaemonLaunchContract(
                endpointName = resolvedEndpoint,
                runtimeDir = runtimeDir,
                supervised = supervised,
                parentPid = parentPid
            )
        }

        private fun parsePositivePid(raw: String): Long {
            val parsed = raw.trim().toLongOrNull()
                ?: throw DaemonUnsupportedException("Invalid $ARG_PARENT_PID value '$raw'.")
            if (parsed <= 0L) {
                throw DaemonUnsupportedException("$ARG_PARENT_PID must be positive, got $parsed.")
            }
            return parsed
        }

        private fun parseSupervisedEnv(raw: String?): Boolean {
            if (raw == null || raw.isBlank()) return false
            return when (raw.trim().lowercase()) {
                "1", "true", "yes" -> true
                "0", "false", "no" -> false
                else -> throw DaemonUnsupportedException("Invalid $ENV_SUPERVISED value '$raw'.")
            }
        }
    }
}
