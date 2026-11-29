package com.nexustools.knode.modules.assert

/**
 * Built-in `node:assert` module entry point providing legacy and `strict` assertion APIs.
 */
object KNodeAssert : KNodeAssertEngine(strictMode = false) {
    val strict: KNodeAssertEngine = KNodeAssertEngine(strictMode = true)
}
