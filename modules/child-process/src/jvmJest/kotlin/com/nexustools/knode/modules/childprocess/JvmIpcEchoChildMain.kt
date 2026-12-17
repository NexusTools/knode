package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.loop.KNodeEventLoop

object JvmIpcEchoChildMain {
    @JvmStatic
    fun main(args: Array<String>) {
        val loop = KNodeEventLoop()
        val prev = KNodeEventLoop.setCurrent(loop)
        try {
            loop.withCurrent {
                val chan = KNodeChildProcessModuleImpl.openProcessIpcChannel()
                    ?: error("Missing inherited JVM IPC channel")
                chan.onMessage { msg ->
                    chan.send(mapOf("echo" to msg, "argCount" to args.size))
                }
            }
            loop.run()
        } finally {
            KNodeEventLoop.setCurrent(prev)
        }
    }
}
