@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.jest

import com.nexustools.knode.jest.dsl.JestSuiteRegistry
import kotlin.native.CName

@CName("knode_jest_register")
fun knodeJestRegister() {
    JestSuiteRegistry.markNativeRegistered()
}
