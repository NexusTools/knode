@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.ipc

import kotlin.native.CName

@CName("knode_ext_ipc_register")
fun knodeExtIpcRegister() {
    IpcExtension.registerProviders()
}
