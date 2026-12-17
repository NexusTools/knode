@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.jest.runner

import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

@JsFun("() => typeof globalThis.process !== 'undefined' && globalThis.process.versions != null && globalThis.process.versions.node != null")
private external fun wIsNodeJs(): Boolean

@JsFun("() => (typeof globalThis.process !== 'undefined' && globalThis.process.argv) ? globalThis.process.argv.slice(2) : []")
private external fun wReadNodeArgs(): JsAny

@JsFun("() => (typeof globalThis.location !== 'undefined' && globalThis.location.search) ? new URLSearchParams(globalThis.location.search).getAll('kjestArg') : []")
private external fun wReadBrowserArgs(): JsAny

@JsFun("(arr) => arr.length | 0")
private external fun wArrayLength(arr: JsAny): Int

@JsFun("(arr, idx) => String(arr[idx])")
private external fun wArrayGetString(arr: JsAny, idx: Int): String

@JsFun("(name) => (typeof globalThis.process !== 'undefined' && globalThis.process.env && globalThis.process.env[name] != null) ? String(globalThis.process.env[name]) : null")
private external fun wGetEnv(name: String): String?

@JsFun("() => (typeof globalThis.process !== 'undefined' && typeof globalThis.process.cwd === 'function') ? String(globalThis.process.cwd()) : '/'")
private external fun wCwd(): String

@JsFun("(text) => { globalThis.process.stdout.write(text); }")
private external fun wNodeStdout(text: String)

@JsFun("(text) => { globalThis.process.stderr.write(text); }")
private external fun wNodeStderr(text: String)

@JsFun("(line) => { console.log(line); }")
private external fun wConsoleLog(line: String)

@JsFun("(line) => { console.error(line); }")
private external fun wConsoleError(line: String)

@JsFun("(code) => { if (typeof globalThis.process !== 'undefined') globalThis.process.exitCode = code; }")
private external fun wSetNodeExitCode(code: Int)

@JsFun("(line) => { try { if (typeof globalThis.location !== 'undefined' && globalThis.location.search) { const cb = new URLSearchParams(globalThis.location.search).get('kjestCallback') || globalThis.__kjestReportUrl; if (cb && typeof globalThis.fetch === 'function') { globalThis.fetch(cb + '/__kjest_log', { method: 'POST', body: line + '\\n', keepalive: true }); } } } catch(e) { console.error('[kjest] postBrowserLog failed:', e); } }")
private external fun wPostBrowserLog(line: String)

@JsFun("(code) => { try { if (typeof globalThis.location !== 'undefined' && globalThis.location.search) { const cb = new URLSearchParams(globalThis.location.search).get('kjestCallback') || globalThis.__kjestReportUrl; if (cb && typeof globalThis.fetch === 'function') { const pending = Array.isArray(globalThis.__kjestPendingPosts) ? globalThis.__kjestPendingPosts : []; Promise.allSettled(pending).then(() => globalThis.fetch(cb + '/__kjest_done?code=' + code, { method: 'POST', keepalive: true })); } } } catch(e) { console.error('[kjest] postBrowserDone failed:', e); } }")
private external fun wPostBrowserDone(code: Int)

@JsFun("(path, body) => { try { if (typeof globalThis.location !== 'undefined' && globalThis.location.search) { const cb = new URLSearchParams(globalThis.location.search).get('kjestCallback') || globalThis.__kjestReportUrl; if (cb && typeof globalThis.fetch === 'function') { if (!Array.isArray(globalThis.__kjestPendingPosts)) globalThis.__kjestPendingPosts = []; const req = globalThis.fetch(cb + '/__kjest_report?path=' + encodeURIComponent(path), { method: 'POST', body: body, keepalive: true }); globalThis.__kjestPendingPosts.push(req); return true; } } } catch(e) { console.error('[kjest] postBrowserReport failed:', e); } return false; }")
private external fun wPostBrowserReport(path: String, body: String): Boolean

@JsFun("(n) => { if (typeof globalThis.process !== 'undefined' && typeof globalThis.process.getBuiltinModule === 'function') { try { return globalThis.process.getBuiltinModule('node:' + n) || globalThis.process.getBuiltinModule(n); } catch(e) { if (e && e.code !== 'MODULE_NOT_FOUND' && e.code !== 'ERR_UNKNOWN_BUILTIN_MODULE') console.warn('[kjest] getBuiltinModule failed:', e); } } if (typeof require === 'function') { try { return require(n); } catch(e) { if (e && e.code !== 'MODULE_NOT_FOUND' && e.code !== 'ERR_UNKNOWN_BUILTIN_MODULE') console.warn('[kjest] require failed:', e); } } if (typeof globalThis.process !== 'undefined' && globalThis.process.mainModule && typeof globalThis.process.mainModule.require === 'function') { try { return globalThis.process.mainModule.require(n); } catch(e) { if (e && e.code !== 'MODULE_NOT_FOUND' && e.code !== 'ERR_UNKNOWN_BUILTIN_MODULE') console.warn('[kjest] mainModule.require failed:', e); } } return null; }")
private external fun wResolveNodeModule(name: String): JsAny?

@JsFun("(fs, path) => Boolean(fs.existsSync(path))")
private external fun wFsExists(fs: JsAny, path: String): Boolean

@JsFun("(fs, path) => String(fs.readFileSync(path, 'utf8'))")
private external fun wFsReadUtf8(fs: JsAny, path: String): String

@JsFun("(fs, pathMod, path, content) => { if (pathMod != null) { fs.mkdirSync(pathMod.dirname(path), { recursive: true }); } fs.writeFileSync(path, content, 'utf8'); }")
private external fun wFsWriteUtf8(fs: JsAny, pathMod: JsAny?, path: String, content: String)

@JsFun("(fs, path) => { fs.unlinkSync(path); }")
private external fun wFsUnlink(fs: JsAny, path: String)

@JsFun("(pathMod, testPath, customDir) => { const fn = pathMod.basename(testPath) + '.snap'; const dir = customDir ? customDir : pathMod.join(pathMod.dirname(testPath), '__snapshots__'); return String(pathMod.join(dir, fn)); }")
private external fun wResolveSnapshotPath(pathMod: JsAny, testPath: String, customDir: String?): String

@JsFun("(nowFn, perfFn) => { const origDateNow = Date.now; const hasPerf = typeof globalThis.performance !== 'undefined' && typeof globalThis.performance.now === 'function'; const origPerfNow = hasPerf ? globalThis.performance.now.bind(globalThis.performance) : null; Date.now = () => nowFn(); if (hasPerf) { globalThis.performance.now = () => perfFn(); } return () => { Date.now = origDateNow; if (origPerfNow) { globalThis.performance.now = origPerfNow; } }; }")
private external fun wPatchGlobalClocks(nowFn: () -> Double, perfFn: () -> Double): JsAny

@JsFun("(fn) => { fn(); }")
private external fun wInvokeFn0(fn: JsAny)

@JsFun("() => typeof globalThis !== 'undefined' && globalThis.__KJEST_DEFER_MAIN_RUNNER__ === true")
private external fun wShouldDeferMainExecution(): Boolean

internal actual object JestJsPlatformBridge {
    private val stdoutBuffer = StringBuilder()
    private val stderrBuffer = StringBuilder()

    actual fun isNodeJs(): Boolean = wIsNodeJs()

    actual fun readNodeArgs(): List<String> {
        if (!isNodeJs()) return emptyList()
        val arr = wReadNodeArgs()
        val len = wArrayLength(arr)
        return List(len) { i -> wArrayGetString(arr, i) }
    }

    actual fun readBrowserArgs(): List<String> {
        val arr = wReadBrowserArgs()
        val len = wArrayLength(arr)
        return List(len) { i -> wArrayGetString(arr, i) }
    }

    actual fun getEnv(name: String): String? = wGetEnv(name)

    actual fun cwd(): String = wCwd()

    actual fun writeStdout(text: String) {
        if (isNodeJs()) {
            wNodeStdout(text)
        } else {
            stdoutBuffer.append(text)
            drainLines(stdoutBuffer, isErr = false)
        }
    }

    actual fun writeStderr(text: String) {
        if (isNodeJs()) {
            wNodeStderr(text)
        } else {
            stderrBuffer.append(text)
            drainLines(stderrBuffer, isErr = true)
        }
    }

    actual fun flushOutput() {
        if (!isNodeJs()) {
            if (stdoutBuffer.isNotEmpty()) {
                val msg = stdoutBuffer.toString()
                stdoutBuffer.clear()
                wConsoleLog(msg)
                wPostBrowserLog(msg)
            }
            if (stderrBuffer.isNotEmpty()) {
                val msg = stderrBuffer.toString()
                stderrBuffer.clear()
                wConsoleError(msg)
                wPostBrowserLog(msg)
            }
        }
    }

    actual fun setNodeExitCode(code: Int) = wSetNodeExitCode(code)

    actual fun notifyBrowserComplete(code: Int) {
        flushOutput()
        wPostBrowserDone(code)
    }

    actual fun fsReadText(path: String): String? {
        val fs = wResolveNodeModule("fs") ?: return null
        if (!wFsExists(fs, path)) return null
        return wFsReadUtf8(fs, path)
    }

    actual fun fsWriteText(path: String, content: String): Boolean {
        val fs = wResolveNodeModule("fs")
        if (fs == null) {
            if (!isNodeJs()) {
                return wPostBrowserReport(path, content)
            }
            return false
        }
        val pathMod = wResolveNodeModule("path")
        wFsWriteUtf8(fs, pathMod, path, content)
        return true
    }

    actual fun fsExists(path: String): Boolean? {
        val fs = wResolveNodeModule("fs") ?: return null
        return wFsExists(fs, path)
    }

    actual fun fsDelete(path: String): Boolean? {
        val fs = wResolveNodeModule("fs") ?: return null
        if (!wFsExists(fs, path)) return false
        wFsUnlink(fs, path)
        return true
    }

    actual fun fsResolveSnapshotPath(testFilePath: String, customDir: String?): String? {
        val pathMod = wResolveNodeModule("path") ?: return null
        val normalized = testFilePath.trim().ifEmpty { "default.spec.kt" }
        return wResolveSnapshotPath(pathMod, normalized, customDir)
    }

    actual fun patchGlobalClocks(nowMsFn: () -> Double, perfNowFn: () -> Double): (() -> Unit)? {
        val handle = wPatchGlobalClocks(nowMsFn, perfNowFn)
        return { wInvokeFn0(handle) }
    }

    actual fun shouldDeferMainExecution(): Boolean = wShouldDeferMainExecution()

    private fun drainLines(buf: StringBuilder, isErr: Boolean) {
        while (true) {
            val nl = buf.indexOf('\n')
            if (nl < 0) break
            val line = buf.substring(0, nl)
            buf.deleteRange(0, nl + 1)
            if (isErr) wConsoleError(line) else wConsoleLog(line)
            wPostBrowserLog(line)
        }
    }
}
