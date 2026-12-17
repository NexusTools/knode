package com.nexustools.knode.jest.runner

internal actual object JestJsPlatformBridge {
    private val stdoutBuffer = StringBuilder()
    private val stderrBuffer = StringBuilder()

    private fun resolveNodeModule(name: String): dynamic {
        return js(
            "(function(n){" +
                "if (typeof globalThis.process !== 'undefined' && typeof globalThis.process.getBuiltinModule === 'function') {" +
                "  try { return globalThis.process.getBuiltinModule('node:' + n) || globalThis.process.getBuiltinModule(n); } catch(e) { if (e && e.code !== 'MODULE_NOT_FOUND' && e.code !== 'ERR_UNKNOWN_BUILTIN_MODULE') console.warn('[kjest] getBuiltinModule failed:', e); }" +
                "}" +
                "if (typeof require === 'function') { try { return require(n); } catch(e) { if (e && e.code !== 'MODULE_NOT_FOUND' && e.code !== 'ERR_UNKNOWN_BUILTIN_MODULE') console.warn('[kjest] require failed:', e); } }" +
                "if (typeof globalThis.process !== 'undefined' && globalThis.process.mainModule && typeof globalThis.process.mainModule.require === 'function') {" +
                "  try { return globalThis.process.mainModule.require(n); } catch(e) { if (e && e.code !== 'MODULE_NOT_FOUND' && e.code !== 'ERR_UNKNOWN_BUILTIN_MODULE') console.warn('[kjest] mainModule.require failed:', e); }" +
                "}" +
                "return null;" +
            "})"
        )(name)
    }

    actual fun isNodeJs(): Boolean =
        js("typeof globalThis.process !== 'undefined' && globalThis.process.versions != null && globalThis.process.versions.node != null") as Boolean

    actual fun readNodeArgs(): List<String> {
        if (!isNodeJs()) return emptyList()
        val argv: dynamic = js("globalThis.process.argv ? globalThis.process.argv.slice(2) : []")
        val len = (argv.length as Number).toInt()
        return List(len) { idx -> argv[idx].toString() }
    }

    actual fun readBrowserArgs(): List<String> {
        val raw: dynamic = js(
            "(function(){" +
                "if (typeof globalThis.location === 'undefined' || !globalThis.location.search) return [];" +
                "return new URLSearchParams(globalThis.location.search).getAll('kjestArg');" +
            "})()"
        )
        val len = (raw.length as Number).toInt()
        return List(len) { idx -> raw[idx].toString() }
    }

    actual fun getEnv(name: String): String? {
        if (!isNodeJs()) return null
        val v: dynamic = js("globalThis.process.env")[name]
        return if (v == null || v === undefined) null else v.toString()
    }

    actual fun cwd(): String {
        if (!isNodeJs()) return "/"
        return js("globalThis.process.cwd()") as String
    }

    actual fun writeStdout(text: String) {
        if (isNodeJs()) {
            js("globalThis.process.stdout.write")(text)
        } else {
            stdoutBuffer.append(text)
            drainLines(stdoutBuffer, isErr = false)
        }
    }

    actual fun writeStderr(text: String) {
        if (isNodeJs()) {
            js("globalThis.process.stderr.write")(text)
        } else {
            stderrBuffer.append(text)
            drainLines(stderrBuffer, isErr = true)
        }
    }

    actual fun flushOutput() {
        if (!isNodeJs()) {
            if (stdoutBuffer.isNotEmpty()) {
                emitBrowserLog(stdoutBuffer.toString(), isErr = false)
                stdoutBuffer.clear()
            }
            if (stderrBuffer.isNotEmpty()) {
                emitBrowserLog(stderrBuffer.toString(), isErr = true)
                stderrBuffer.clear()
            }
        }
    }

    actual fun setNodeExitCode(code: Int) {
        if (isNodeJs()) {
            js("globalThis.process").exitCode = code
        }
    }

    actual fun notifyBrowserComplete(code: Int) {
        flushOutput()
        js(
            "(function(c){" +
                "try {" +
                "  if (typeof globalThis.location !== 'undefined' && globalThis.location.search) {" +
                "    const params = new URLSearchParams(globalThis.location.search);" +
                "    const cb = params.get('kjestCallback') || globalThis.__kjestReportUrl;" +
                "    if (cb && typeof globalThis.fetch === 'function') {" +
                "      const pending = Array.isArray(globalThis.__kjestPendingPosts) ? globalThis.__kjestPendingPosts : [];" +
                "      Promise.allSettled(pending).then(function(){" +
                "        return globalThis.fetch(cb + '/__kjest_done?code=' + c, { method: 'POST', keepalive: true });" +
                "      });" +
                "    }" +
                "  }" +
                "} catch(e) { console.error('[kjest] notifyBrowserComplete failed:', e); }" +
            "})"
        )(code)
    }

    actual fun fsReadText(path: String): String? {
        val fs = resolveNodeModule("fs") ?: return null
        if (!(fs.existsSync(path) as Boolean)) return null
        return fs.readFileSync(path, "utf8") as String
    }

    actual fun fsWriteText(path: String, content: String): Boolean {
        val fs = resolveNodeModule("fs")
        if (fs == null) {
            if (!isNodeJs()) {
                val posted = js(
                    "(function(p, body){" +
                        "try {" +
                        "  if (typeof globalThis.location !== 'undefined' && globalThis.location.search) {" +
                        "    const params = new URLSearchParams(globalThis.location.search);" +
                        "    const cb = params.get('kjestCallback') || globalThis.__kjestReportUrl;" +
                        "    if (cb && typeof globalThis.fetch === 'function') {" +
                        "      if (!Array.isArray(globalThis.__kjestPendingPosts)) globalThis.__kjestPendingPosts = [];" +
                        "      const req = globalThis.fetch(cb + '/__kjest_report?path=' + encodeURIComponent(p), { method: 'POST', body: body, keepalive: true });" +
                        "      globalThis.__kjestPendingPosts.push(req);" +
                        "      return true;" +
                        "    }" +
                        "  }" +
                        "} catch(e) { console.error('[kjest] fsWriteText browser report failed:', e); }" +
                        "return false;" +
                    "})"
                )(path, content) as Boolean
                if (posted) return true
            }
            return false
        }
        val pathMod = resolveNodeModule("path")
        if (pathMod != null) {
            val dir = pathMod.dirname(path)
            fs.mkdirSync(dir, js("({ recursive: true })"))
        }
        fs.writeFileSync(path, content, "utf8")
        return true
    }

    actual fun fsExists(path: String): Boolean? {
        val fs = resolveNodeModule("fs") ?: return null
        return fs.existsSync(path) as Boolean
    }

    actual fun fsDelete(path: String): Boolean? {
        val fs = resolveNodeModule("fs") ?: return null
        if (!(fs.existsSync(path) as Boolean)) return false
        fs.unlinkSync(path)
        return true
    }

    actual fun fsResolveSnapshotPath(testFilePath: String, customDir: String?): String? {
        val pathMod = resolveNodeModule("path") ?: return null
        val normalized = testFilePath.trim().ifEmpty { "default.spec.kt" }
        val fileName = "${pathMod.basename(normalized) as String}.snap"
        val snapDir = if (!customDir.isNullOrBlank()) {
            customDir
        } else {
            pathMod.join(pathMod.dirname(normalized), "__snapshots__")
        }
        return pathMod.join(snapDir, fileName) as String
    }

    actual fun patchGlobalClocks(nowMsFn: () -> Double, perfNowFn: () -> Double): (() -> Unit)? {
        val restore: () -> Unit = js(
            "(function(nowFn, perfFn){" +
                "const origDateNow = Date.now;" +
                "const hasPerf = typeof globalThis.performance !== 'undefined' && typeof globalThis.performance.now === 'function';" +
                "const origPerfNow = hasPerf ? globalThis.performance.now.bind(globalThis.performance) : null;" +
                "Date.now = function(){ return nowFn(); };" +
                "if (hasPerf) { globalThis.performance.now = function(){ return perfFn(); }; }" +
                "return function(){" +
                "  Date.now = origDateNow;" +
                "  if (origPerfNow) { globalThis.performance.now = origPerfNow; }" +
                "};" +
            "})"
        )(nowMsFn, perfNowFn) as () -> Unit
        return restore
    }

    actual fun shouldDeferMainExecution(): Boolean =
        js("typeof globalThis !== 'undefined' && globalThis.__KJEST_DEFER_MAIN_RUNNER__ === true") as Boolean

    private fun drainLines(buf: StringBuilder, isErr: Boolean) {
        while (true) {
            val nl = buf.indexOf('\n')
            if (nl < 0) break
            val line = buf.substring(0, nl)
            buf.deleteRange(0, nl + 1)
            emitBrowserLog(line, isErr)
        }
    }

    private fun emitBrowserLog(line: String, isErr: Boolean) {
        if (isErr) {
            js("console.error")(line)
        } else {
            js("console.log")(line)
        }
        js(
            "(function(msg){" +
                "try {" +
                "  if (typeof globalThis.location !== 'undefined' && globalThis.location.search) {" +
                "    const params = new URLSearchParams(globalThis.location.search);" +
                "    const cb = params.get('kjestCallback') || globalThis.__kjestReportUrl;" +
                "    if (cb && typeof globalThis.fetch === 'function') {" +
                "      globalThis.fetch(cb + '/__kjest_log', { method: 'POST', body: msg + '\\n', keepalive: true });" +
                "    }" +
                "  }" +
                "} catch(e) { console.error('[kjest] emitBrowserLog failed:', e); }" +
            "})"
        )(line)
    }
}
