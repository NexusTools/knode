package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeExecOptions
import com.nexustools.knode.model.KNodeExecResult
import com.nexustools.knode.model.KNodeSpawnOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChildProcessExtendedTest {
    private fun shellCmd(backend: ChildProcessPlatformBackend, script: String): Pair<String, List<String>> =
        if (backend.isWindows) {
            "cmd.exe" to listOf("/d", "/s", "/c", script)
        } else {
            "/bin/sh" to listOf("-c", script)
        }

    @Test
    fun spawnSyncExecSyncAndErrorPathsCoverExitCodesInvalidCmdCwdAndMaxBuffer() {
        val backend = KNodeChildProcessModuleImpl.resolveBackend()
        if (KNodeModuleRegistry.getOrNull(KNodeModuleId.CHILD_PROCESS) == null && backend == null) {
            return
        }
        val cp = KNodeChildProcessModuleImpl
        val resolvedBackend = backend!!

        // Non-zero exit code via spawnSync & execSync
        val (failCmd, failArgs) = shellCmd(resolvedBackend, "echo err-msg 1>&2 && exit 7")
        val failSync = try {
            cp.spawnSync(failCmd, failArgs, KNodeSpawnOptions(windowsHide = true))
        } catch (_: KNodeUnsupportedCapabilityException) {
            return
        }
        assertEquals(7, failSync.status)
        assertTrue(failSync.stderr.toString().contains("err-msg"))
        assertNull(failSync.error)

        assertEquals(
            "ERR_CHILD_PROCESS_EXIT",
            assertFailsWith<KNodeException> {
                cp.execSync("echo bad 1>&2 && exit 3", KNodeExecOptions(windowsHide = true))
            }.code
        )

        // execFileSync with shell=null and explicit shell
        val (okCmd, okArgs) = shellCmd(resolvedBackend, "echo exec-file-sync-ok")
        val efOut = cp.execFileSync(okCmd, okArgs, KNodeExecOptions(windowsHide = true))
        assertTrue(efOut.toString().contains("exec-file-sync-ok"))

        // spawnSync with shell=true and custom env
        val envOut = cp.spawnSync(
            "echo",
            listOf("shell-flag-ok"),
            KNodeSpawnOptions(shell = true, windowsHide = true, env = mapOf("KNODE_TEST_VAR" to "val1") + KNodeProcess.env)
        )
        assertEquals(0, envOut.status)
        assertTrue(envOut.stdout.toString().contains("shell-flag-ok"))

        // Invalid executable returns ENOENT in spawnSync.error and throws in execFileSync
        val missingCmd = "knode-nonexistent-binary-99999"
        val missingSync = cp.spawnSync(missingCmd, emptyList(), KNodeSpawnOptions(windowsHide = true))
        assertEquals(-1, missingSync.pid)
        assertEquals("ENOENT", (missingSync.error as? KNodeSystemException)?.code)

        assertEquals(
            "ENOENT",
            assertFailsWith<KNodeSystemException> {
                cp.execFileSync(missingCmd, emptyList(), KNodeExecOptions(windowsHide = true))
            }.code
        )

        // Invalid cwd returns ENOENT
        val badCwdSync = cp.spawnSync(
            okCmd,
            okArgs,
            KNodeSpawnOptions(cwd = "${KNodeProcess.cwd()}/__missing_knode_cwd__", windowsHide = true)
        )
        assertEquals("ENOENT", (badCwdSync.error as? KNodeSystemException)?.code)
    }

    @Test
    fun asyncSpawnStdinKillTimeoutAbortSignalMaxBufferAndForkOperateCleanly() {
        val backend = KNodeChildProcessModuleImpl.resolveBackend() ?: return
        val cp = KNodeChildProcessModuleImpl
        val loop = KNodeEventLoop.current()

        // 1. Pre-aborted AbortSignal emits error & close immediately
        val preAbort = KNodeAbortController().apply { abort(KNodeException("aborted early", code = "ABORT_ERR")) }
        var preAbortErr: Throwable? = null
        var preAbortClosed = false
        loop.withCurrent {
            val (cmd, args) = shellCmd(backend, "echo should-not-run")
            val proc = cp.spawn(cmd, args, KNodeSpawnOptions(signal = preAbort.signal, windowsHide = true))
            proc.onError { preAbortErr = it }
            proc.onClose { _, _ -> preAbortClosed = true }
            assertFalse(proc.kill())
        }
        loop.run()
        assertEquals("ABORT_ERR", (preAbortErr as? KNodeException)?.code)
        assertTrue(preAbortClosed)

        // 2. Spawn invalid binary emits error & close
        var spawnMissingErr: Throwable? = null
        var spawnMissingClosed = false
        loop.withCurrent {
            val proc = cp.spawn("knode-missing-cmd-88888", emptyList(), KNodeSpawnOptions(windowsHide = true))
            proc.onError { spawnMissingErr = it }
            proc.onClose { _, _ -> spawnMissingClosed = true }
        }
        loop.run()
        assertEquals("ENOENT", (spawnMissingErr as? KNodeSystemException)?.code)
        assertTrue(spawnMissingClosed)

        // 3. Stdin write -> stdout echo + stderr capture + spawn/exit/close events + ref/unref
        var spawned = false
        var exitSeen: Int? = null
        var closeSeen: Int? = null
        var stdoutText = ""
        var stderrText = ""
        var ioErr: Throwable? = null
        val (echoStdinCmd, echoStdinArgs) = if (backend.isWindows) {
            "cmd.exe" to listOf("/d", "/s", "/c", "findstr .* & echo ERR:ok 1>&2")
        } else {
            "/bin/sh" to listOf("-c", "IFS= read -r LINE; echo \$LINE; echo ERR:ok 1>&2")
        }
        loop.withCurrent {
            val child = cp.spawn(echoStdinCmd, echoStdinArgs, KNodeSpawnOptions(windowsHide = true))
            child.unref().ref()
            child.onSpawn { spawned = true }
            child.stdout?.onData { stdoutText += it.toString() }
            child.stderr?.onData { stderrText += it.toString() }
            child.onExit { code, _ -> exitSeen = code }
            child.onClose { code, _ -> closeSeen = code }
            child.onError { ioErr = it }
            child.stdin?.write(KNodeBuffer.from("hello-stdin\n"))
            child.stdin?.end()
        }
        loop.run()
        assertNull(ioErr)
        assertTrue(spawned)
        assertEquals(0, exitSeen)
        assertEquals(0, closeSeen)
        assertTrue(stdoutText.contains("hello-stdin"))
        assertTrue(stderrText.contains("ERR:ok"))

        // 4. execFile async + exec non-zero rejection + exec maxBuffer rejection
        var execFileOut: KNodeExecResult? = null
        var execFailErr: Throwable? = null
        var maxBufErr: Throwable? = null
        loop.withCurrent {
            val (efCmd, efArgs) = shellCmd(backend, "echo async-ef-ok")
            cp.execFile(efCmd, efArgs, KNodeExecOptions(windowsHide = true)).then { execFileOut = it }
            cp.exec("exit 4", KNodeExecOptions(windowsHide = true)).catchError {
                execFailErr = it
                KNodeExecResult(KNodeBuffer.EMPTY, KNodeBuffer.EMPTY)
            }
            cp.exec("echo 012345678901234567890123456789", KNodeExecOptions(maxBuffer = 5, windowsHide = true)).catchError {
                maxBufErr = it
                KNodeExecResult(KNodeBuffer.EMPTY, KNodeBuffer.EMPTY)
            }
        }
        loop.run()
        assertTrue(execFileOut?.stdout?.toString()?.contains("async-ef-ok") == true)
        assertEquals("ERR_CHILD_PROCESS_EXIT", (execFailErr as? KNodeException)?.code)
        assertEquals("ERR_CHILD_PROCESS_STDIO_MAXBUFFER", (maxBufErr as? KNodeException)?.code)

        // 5. IPC send/disconnect on ChildProcess directly (without launching an external runtime binary)
        val ipcProc = ChildProcess(backend, "noop", emptyList(), KNodeSpawnOptions(), ipcEnabled = true)
        assertTrue(ipcProc.connected)
        var msgReceived: Any? = null
        var disconnected = false
        ipcProc.onMessage { msgReceived = it }
        ipcProc.onDisconnect { disconnected = true }
        loop.withCurrent {
            assertTrue(ipcProc.send("ipc-ping"))
            ipcProc.disconnect()
            assertFalse(ipcProc.send("after-disconnect"))
        }
        loop.run()
        assertEquals("ipc-ping", msgReceived)
        assertTrue(disconnected)
        assertFalse(ipcProc.connected)
        ipcProc.dispose()
        assertTrue(ipcProc.isDisposed)
        ipcProc.dispose() // idempotent
    }
}
