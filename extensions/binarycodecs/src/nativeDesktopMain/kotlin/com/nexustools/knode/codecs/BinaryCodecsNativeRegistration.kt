@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.codecs

import kotlin.native.CName

@CName("knode_ext_binarycodecs_register")
fun knodeExtBinaryCodecsRegister() {
    BinaryCodecRegistry.ensureInitialized()
}
