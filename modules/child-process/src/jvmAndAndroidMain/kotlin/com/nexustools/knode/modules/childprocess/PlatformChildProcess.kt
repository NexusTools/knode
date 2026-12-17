@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.model.KNodeExecOptions
import com.nexustools.knode.model.KNodeSpawnOptions
import com.nexustools.knode.runtime.KNodePlatformLock
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.AccessDeniedException
import java.nio.file.NoSuchFileException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.atomics.AtomicBoolean

internal actual object PlatformChildProcess {
    actual val isWindows: Boolean by lazy {
        System.getProperty("os.name").orEmpty().lowercase().contains("win")
    }

    actual fun buildExecShellCommand(command: String, options: KNodeExecOptions): Pair<String, List<String>> {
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

    actual fun spawnProcess(
        command: String,
        args: List<String>,
        options: KNodeSpawnOptions
    ): ChildProcessBackendHandle = spawnProcessInternal(command, args, options, ipcEnabled = false)

    actual fun spawnProcessWithIpc(
        command: String,
        args: List<String>,
        options: KNodeSpawnOptions
    ): ChildProcessBackendHandle = spawnProcessInternal(command, args, options, ipcEnabled = true)

    actual fun openInheritedIpcChannel(): ChildProcessIpcTransport? {
        val port = System.getenv("KNODE_CHANNEL_PORT")?.toIntOrNull() ?: return null
        val token = System.getenv("KNODE_CHANNEL_TOKEN")?.takeIf { it.isNotEmpty() } ?: return null
        if (port !in 1..65535) return null
        val socket = try {
            Socket(InetAddress.getLoopbackAddress(), port).also { sock ->
                val out = sock.getOutputStream()
                out.write("$token\n".toByteArray(Charsets.UTF_8))
                out.flush()
            }
        } catch (err: IOException) {
            throw KNodeSystemException("ECONNREFUSED", -111, "connect", message = err.message ?: "IPC connect failed", cause = err)
        }
        return JvmIpcSocketTransport(connectedSocket = socket, serverSocket = null, expectedToken = null)
    }

    private fun spawnProcessInternal(
        command: String,
        args: List<String>,
        options: KNodeSpawnOptions,
        ipcEnabled: Boolean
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
        var serverSocket: ServerSocket? = null
        var ipcTransport: JvmIpcSocketTransport? = null
        if (ipcEnabled) {
            val ss = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
            val token = generateIpcToken()
            pb.environment()["KNODE_CHANNEL_PORT"] = ss.localPort.toString()
            pb.environment()["KNODE_CHANNEL_TOKEN"] = token
            serverSocket = ss
            ipcTransport = JvmIpcSocketTransport(connectedSocket = null, serverSocket = ss, expectedToken = token)
        }
        val proc = try {
            pb.start()
        } catch (err: IOException) {
            serverSocket?.close()
            ipcTransport?.close()
            throw mapSpawnIoException(command, err)
        }
        return JvmHandle(proc, ipcTransport)
    }

    private fun mapSpawnIoException(command: String, err: IOException): KNodeSystemException {
        val hasPathSep = '/' in command || '\\' in command
        var code: String? = null
        var t: Throwable? = err
        while (t != null) {
            val msg = t.message.orEmpty().lowercase()
            when {
                t is NoSuchFileException ||
                    "no such file" in msg ||
                    "cannot find the file" in msg ||
                    "error=2," in msg ||
                    "error=2 " in msg ||
                    msg.endsWith("error=2") -> {
                    code = "ENOENT"
                    break
                }
                t is AccessDeniedException ||
                    "permission" in msg ||
                    "access is denied" in msg ||
                    "error=13," in msg ||
                    "error=13 " in msg ||
                    msg.endsWith("error=13") -> {
                    code = "EACCES"
                    break
                }
            }
            val next = t.cause
            t = if (next === t) null else next
        }
        val resolvedCode = code ?: if (hasPathSep && !File(command).exists()) "ENOENT" else "EIO"
        val errno = when (resolvedCode) {
            "ENOENT" -> -2
            "EACCES" -> -13
            else -> -1
        }
        return KNodeSystemException(resolvedCode, errno, "spawn", path = command, message = err.message ?: "spawn failed", cause = err)
    }

    private fun generateIpcToken(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        val sb = StringBuilder(32)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            if (v < 16) sb.append('0')
            sb.append(v.toString(16))
        }
        return sb.toString()
    }

    private class JvmIpcSocketTransport(
        connectedSocket: Socket?,
        private var serverSocket: ServerSocket?,
        private val expectedToken: String?
    ) : ChildProcessIpcTransport {
        private val lock = KNodePlatformLock()
        private val closedFlag = AtomicBoolean(false)
        private val closeFailure = AtomicReference<IOException?>(null)
        private val pendingWrites = ArrayDeque<ByteArray>()
        private var socket: Socket? = connectedSocket

        fun onProcessExited() {
            val ss = lock.withLock {
                if (socket == null) {
                    val cur = serverSocket
                    serverSocket = null
                    cur
                } else {
                    null
                }
            }
            if (ss != null && !ss.isClosed) {
                closeTracked(ss, closeFailure)
            }
        }

        override fun writeAll(data: ByteArray): Boolean {
            if (data.isEmpty()) return !closedFlag.load()
            if (closedFlag.load()) return false
            val activeSock = lock.withLock {
                if (closedFlag.load()) return false
                val s = socket
                if (s == null) {
                    if (serverSocket == null) return false
                    pendingWrites.addLast(data)
                    return true
                }
                s
            }
            return try {
                val out = activeSock.getOutputStream()
                out.write(data)
                out.flush()
                true
            } catch (_: IOException) {
                close()
                false
            }
        }

        override fun readChunk(maxBytes: Int): ByteArray? {
            val activeSock = ensureConnectedSocket() ?: return null
            val buf = ByteArray(maxBytes.coerceAtLeast(1024))
            return try {
                val n = activeSock.getInputStream().read(buf)
                if (n < 0) null else buf.copyOf(n)
            } catch (_: IOException) {
                null
            }
        }

        private fun ensureConnectedSocket(): Socket? {
            val existing = lock.withLock {
                if (closedFlag.load()) return null
                socket
            }
            if (existing != null) return existing
            val ss = lock.withLock { serverSocket } ?: return null
            val expectedBytes = expectedToken?.toByteArray(Charsets.UTF_8) ?: return null
            while (!closedFlag.load()) {
                val accepted = try {
                    ss.accept()
                } catch (_: IOException) {
                    return null
                }
                val tokenLine = try {
                    readLine(accepted.getInputStream())
                } catch (_: IOException) {
                    accepted.close()
                    continue
                }
                if (tokenLine == null || !MessageDigest.isEqual(tokenLine.toByteArray(Charsets.UTF_8), expectedBytes)) {
                    accepted.close()
                    continue
                }
                val toFlush = ArrayList<ByteArray>()
                val aborted = lock.withLock {
                    if (closedFlag.load()) {
                        true
                    } else {
                        socket = accepted
                        serverSocket = null
                        while (pendingWrites.isNotEmpty()) {
                            toFlush.add(pendingWrites.removeFirst())
                        }
                        false
                    }
                }
                if (!ss.isClosed) {
                    closeTracked(ss, closeFailure)
                }
                if (aborted) {
                    accepted.close()
                    return null
                }
                if (toFlush.isNotEmpty()) {
                    try {
                        val out = accepted.getOutputStream()
                        for (frame in toFlush) out.write(frame)
                        out.flush()
                    } catch (_: IOException) {
                        close()
                        return null
                    }
                }
                return accepted
            }
            return null
        }

        private fun readLine(input: java.io.InputStream): String? {
            val acc = ArrayList<Byte>(64)
            while (acc.size < 4096) {
                val b = input.read()
                if (b < 0) return if (acc.isEmpty()) null else String(acc.toByteArray(), Charsets.UTF_8)
                if (b == '\n'.code) return String(acc.toByteArray(), Charsets.UTF_8).trimEnd('\r')
                acc.add(b.toByte())
            }
            return null
        }

        override fun close() {
            if (!closedFlag.compareAndSet(false, true)) return
            val (s, ss) = lock.withLock {
                pendingWrites.clear()
                val curS = socket
                val curSs = serverSocket
                socket = null
                serverSocket = null
                curS to curSs
            }
            if (ss != null && !ss.isClosed) {
                closeTracked(ss, closeFailure)
            }
            if (s != null && !s.isClosed) {
                closeTracked(s, closeFailure)
            }
        }
    }

    private fun closeTracked(closeable: java.io.Closeable, failureRef: AtomicReference<IOException?>) {
        try {
            closeable.close()
        } catch (err: IOException) {
            if (!failureRef.compareAndSet(null, err)) {
                failureRef.get()?.addSuppressed(err)
            }
        }
    }

    private class JvmHandle(
        private val process: Process,
        override val ipcTransport: JvmIpcSocketTransport?
    ) : ChildProcessBackendHandle {
        private val closeFailure = AtomicReference<IOException?>(null)
        private val stdinStream = process.outputStream
        private val stdoutStream = process.inputStream
        private val stderrStream = process.errorStream

        override val pid: Int? by lazy { readJavaProcessPid(process) }

        override fun writeStdin(data: ByteArray) {
            if (data.isEmpty()) return
            stdinStream.write(data)
            stdinStream.flush()
        }

        override fun closeStdin() {
            closeTracked(stdinStream, closeFailure)
        }

        override fun readStdoutChunk(maxBytes: Int): ByteArray? = readChunk(stdoutStream, maxBytes)

        override fun readStderrChunk(maxBytes: Int): ByteArray? = readChunk(stderrStream, maxBytes)

        override fun waitForExit(): Pair<Int?, String?> {
            try {
                while (true) {
                    try {
                        val code = process.waitFor()
                        return code to null
                    } catch (_: InterruptedException) {
                        continue
                    }
                }
            } finally {
                ipcTransport?.onProcessExited()
            }
        }

        override fun kill(signal: String): Boolean {
            val sig = signal.uppercase()
            if (sig == "SIGKILL" || sig == "9") {
                process.destroyForcibly()
            } else {
                process.destroy()
            }
            return true
        }

        override fun close() {
            ipcTransport?.close()
            closeStdin()
            closeTracked(stdoutStream, closeFailure)
            closeTracked(stderrStream, closeFailure)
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
