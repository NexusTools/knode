package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.model.KNodeExecOptions
import com.nexustools.knode.model.KNodeSpawnOptions
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

internal class JvmChildProcessBackend : ChildProcessPlatformBackend {
    override val isWindows: Boolean =
        System.getProperty("os.name").orEmpty().lowercase().contains("win")

    override fun buildExecShellCommand(command: String, options: KNodeExecOptions): Pair<String, List<String>> {
        val explicit = options.shell
        if (explicit != null) {
            return if (explicit.lowercase().endsWith("cmd") || explicit.lowercase().endsWith("cmd.exe")) {
                explicit to listOf("/d", "/s", "/c", command)
            } else {
                explicit to listOf("-c", command)
            }
        }
        return if (isWindows) {
            (System.getenv("ComSpec") ?: "cmd.exe") to listOf("/d", "/s", "/c", command)
        } else {
            val sh = if (File("/bin/sh").exists()) "/bin/sh" else "/system/bin/sh"
            sh to listOf("-c", command)
        }
    }

    override fun spawnProcess(
        command: String,
        args: List<String>,
        options: KNodeSpawnOptions
    ): ChildProcessBackendHandle {
        val cmdList = ArrayList<String>(1 + args.size)
        cmdList.add(command)
        cmdList.addAll(args)
        val pb = ProcessBuilder(cmdList)
        options.cwd?.let { dir ->
            val f = File(dir)
            if (!f.exists() || !f.isDirectory) {
                throw KNodeSystemException("ENOENT", -2, "spawn", path = dir, message = "ENOENT: invalid cwd '$dir'")
            }
            pb.directory(f)
        }
        options.env?.let { customEnv ->
            val envMap = pb.environment()
            envMap.clear()
            envMap.putAll(customEnv)
        }
        val proc = try {
            pb.start()
        } catch (err: IOException) {
            val msg = err.message.orEmpty().lowercase()
            val code = when {
                "cannot find the file" in msg || "no such file" in msg || "error=2" in msg -> "ENOENT"
                "permission" in msg || "access is denied" in msg || "error=13" in msg -> "EACCES"
                else -> "EIO"
            }
            throw KNodeSystemException(code, -1, "spawn", path = command, message = err.message ?: "spawn failed", cause = err)
        }
        return JvmHandle(proc)
    }

    private class JvmHandle(
        private val process: Process
    ) : ChildProcessBackendHandle {
        private val stdinStream = process.outputStream
        private val stdoutStream = process.inputStream
        private val stderrStream = process.errorStream

        override val pid: Int? by lazy {
            try {
                val method = Process::class.java.getMethod("pid")
                (method.invoke(process) as? Long)?.toInt()
            } catch (_: NoSuchMethodException) {
                null
            } catch (_: SecurityException) {
                null
            }
        }

        override fun writeStdin(data: ByteArray) {
            if (data.isEmpty()) return
            stdinStream.write(data)
            stdinStream.flush()
        }

        override fun closeStdin() {
            try {
                stdinStream.close()
            } catch (_: IOException) {
                // Pipe close during shutdown
            }
        }

        override fun readStdoutChunk(maxBytes: Int): ByteArray? = readChunk(stdoutStream, maxBytes)

        override fun readStderrChunk(maxBytes: Int): ByteArray? = readChunk(stderrStream, maxBytes)

        override fun waitForExit(): Pair<Int?, String?> {
            while (true) {
                try {
                    val code = process.waitFor()
                    return code to null
                } catch (_: InterruptedException) {
                    continue
                }
            }
        }

        override fun kill(signal: String): Boolean {
            val sig = signal.uppercase()
            if (sig == "SIGKILL" || sig == "9") {
                process.destroyForcibly()
            } else {
                process.destroy()
                if (!process.waitFor(50, TimeUnit.MILLISECONDS) && sig != "SIGTERM" && sig != "15") {
                    process.destroyForcibly()
                }
            }
            return true
        }

        override fun close() {
            closeStdin()
            try {
                stdoutStream.close()
            } catch (_: IOException) {
                // Close cleanup
            }
            try {
                stderrStream.close()
            } catch (_: IOException) {
                // Close cleanup
            }
        }

        private fun readChunk(stream: java.io.InputStream, maxBytes: Int): ByteArray? {
            val buf = ByteArray(maxBytes.coerceAtLeast(1024))
            val n = try {
                stream.read(buf)
            } catch (_: IOException) {
                return null
            }
            if (n < 0) return null
            return buf.copyOf(n)
        }
    }
}
