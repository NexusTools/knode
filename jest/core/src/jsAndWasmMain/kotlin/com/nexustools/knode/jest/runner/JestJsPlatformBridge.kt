package com.nexustools.knode.jest.runner

internal expect object JestJsPlatformBridge {
    fun isNodeJs(): Boolean
    fun readNodeArgs(): List<String>
    fun readBrowserArgs(): List<String>
    fun getEnv(name: String): String?
    fun cwd(): String
    fun writeStdout(text: String)
    fun writeStderr(text: String)
    fun flushOutput()
    fun setNodeExitCode(code: Int)
    fun notifyBrowserComplete(code: Int)
    fun fsReadText(path: String): String?
    fun fsWriteText(path: String, content: String): Boolean
    fun fsExists(path: String): Boolean?
    fun fsDelete(path: String): Boolean?
    fun fsResolveSnapshotPath(testFilePath: String, customDir: String?): String?
    fun patchGlobalClocks(nowMsFn: () -> Double, perfNowFn: () -> Double): (() -> Unit)?
    fun shouldDeferMainExecution(): Boolean
}
